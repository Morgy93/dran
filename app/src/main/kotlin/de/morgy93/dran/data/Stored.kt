package de.morgy93.dran.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/**
 * Ein Wert, der im Speicher lebt und nach jeder Änderung als JSON abgelegt wird.
 * Bei ein paar hundert Einträgen ist das schneller als eine Datenbank und kommt bei neuen
 * Feldern ohne Umbau aus.
 */
class Stored<T>(
    private val file: File,
    private val serializer: KSerializer<T>,
    private val default: T,
    scope: CoroutineScope,
    /** Letzter Schliff an jeder Änderung, bekommt den Wert vorher und nachher. */
    private val finish: (T, T) -> T = { _, after -> after },
) {
    private val state = MutableStateFlow(default)
    private val loaded = CompletableDeferred<Unit>()
    private val writing = Mutex()
    private var written: T = default

    val flow: StateFlow<T> = state.asStateFlow()
    val value: T get() = state.value
    val isReady: Boolean get() = loaded.isCompleted

    init {
        scope.launch(Dispatchers.IO) {
            state.value = read()
            written = state.value
            loaded.complete(Unit)
        }
    }

    /** Wartet, bis der gespeicherte Stand geladen ist, und liefert ihn. */
    suspend fun ready(): T {
        loaded.await()
        return state.value
    }

    /** Ändert den Wert und kehrt zurück, sobald er sicher auf dem Speicher liegt. */
    suspend fun update(change: (T) -> T): Change<T> {
        ready()
        while (true) {
            val before = state.value
            val after = finish(before, change(before))
            if (!state.compareAndSet(before, after)) continue
            save()
            return Change(before, after)
        }
    }

    class Change<T>(val before: T, val after: T)

    /** Was in [state] schon gilt, kommt auch auf den Speicher, selbst wenn der Auftrag gerade abgebrochen wird. */
    private suspend fun save() = withContext(NonCancellable + Dispatchers.IO) {
        writing.withLock {
            val current = state.value
            if (current == written) return@withLock
            write(current)
            written = current
        }
    }

    /** Fehlt [file], ging das Handy mitten in [write] aus. Dann ist [next] schon vollständig. */
    private fun read(): T = sequenceOf(file, next, backup)
        .filter { it.exists() }
        .firstNotNullOfOrNull { source ->
            runCatching { json.decodeFromString(serializer, source.readText()) }
                .onFailure { source.copyTo(File(source.path + ".defekt"), overwrite = true) }
                .getOrNull()
        }
        ?: default

    /** Erst vollständig daneben schreiben, dann tauschen. So gibt es nie eine halbe Datei. */
    private fun write(value: T) {
        file.parentFile?.mkdirs()
        FileOutputStream(next).use {
            it.write(json.encodeToString(serializer, value).toByteArray())
            it.fd.sync()
        }
        if (file.exists()) Files.move(file.toPath(), backup.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        Files.move(next.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    private val next get() = File(file.path + ".neu")
    private val backup get() = File(file.path + ".alt")

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
