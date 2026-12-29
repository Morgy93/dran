package de.morgy93.dran.sync

import de.morgy93.dran.data.DateTimeSerializer
import de.morgy93.dran.data.Stored
import de.morgy93.dran.data.Task
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.time.LocalDateTime

@Serializable
data class SyncState(
    val number: Int = 0,
    /** Die letzten Stände der Datei. Im Browser kann noch ein älterer offen sein. */
    val revisions: List<Revision> = emptyList(),
    @Serializable(DateTimeSerializer::class) val lastSync: LocalDateTime? = null,
    val problem: String? = null,
) {
    fun with(number: Int, lines: List<FileLine>) = copy(
        number = maxOf(number, this.number),
        revisions = (revisions.filterNot { it.number == number } + Revision(number, lines)).takeLast(20),
    )
}

@Serializable
data class Revision(val number: Int, val lines: List<FileLine>)

/** Zugriff auf die Datei, egal bei welchem Anbieter sie liegt. */
interface TextFile {
    fun read(): String
    fun write(text: String)
}

/**
 * Hält Liste und Textdatei auf demselben Stand. Erst lesen und übernehmen, was dort geändert wurde,
 * dann den neuen Stand schreiben, falls er sich von der Datei unterscheidet.
 */
class TextFileSync(
    private val tasks: Stored<List<Task>>,
    private val state: Stored<SyncState>,
    private val clock: () -> LocalDateTime = LocalDateTime::now,
) {
    private val busy = Mutex()

    /** Liefert die Liste, die danach auf beiden Seiten steht. */
    suspend fun run(file: TextFile): List<Task> = busy.withLock {
        val now = clock()
        val known = state.ready()
        val text = file.read()
        val found = parseFile(text)
        val base = known.revisions.find { it.number == found.number }?.lines

        var seen = emptyList<FileLine>()
        val list = tasks.update { current ->
            val (merged, lines) = mergeFile(current, base, found, now)
            seen = lines
            merged
        }.after
        // Sofort merken: Bricht das Schreiben ab, darf nichts ein zweites Mal übernommen werden.
        if (found.number != null) state.update { it.with(found.number, seen) }

        val lines = list.toFileLines(now.toLocalDate())
        val next = maxOf(state.value.number, found.number ?: 0) + 1
        val written = render(lines, next, now)
        val same = found.number != null && written.withoutHead() == text.withoutHead()
        if (!same) {
            state.update { it.with(next, lines) }
            file.write(written)
        }
        state.update { it.with(if (same) found.number else next, lines).copy(lastSync = now, problem = null) }
        list
    }
}

/** Alles außer Kopfzeile und unsichtbaren Unterschieden wie Zeilenenden. */
private fun String.withoutHead() = removePrefix("\uFEFF").lines().drop(1).joinToString("\n") { it.trimEnd() }.trim()
