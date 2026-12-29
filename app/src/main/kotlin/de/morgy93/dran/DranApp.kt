package de.morgy93.dran

import android.app.Application
import android.content.Context
import android.util.Log
import de.morgy93.dran.data.Settings
import de.morgy93.dran.data.Stored
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.armed
import de.morgy93.dran.input.parseQuick
import de.morgy93.dran.remind.AlarmReceiver
import de.morgy93.dran.remind.Reminders
import de.morgy93.dran.sync.SyncJob
import de.morgy93.dran.sync.SyncLink
import de.morgy93.dran.sync.SyncState
import de.morgy93.dran.update.UpdateJob
import de.morgy93.dran.update.UpdateState
import de.morgy93.dran.update.Updater
import de.morgy93.dran.widget.BoardWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.time.LocalDateTime

class DranApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var settings: Stored<Settings>
        private set
    lateinit var tasks: Stored<List<Task>>
        private set
    lateinit var reminders: Reminders
        private set
    lateinit var sync: SyncLink
        private set
    lateinit var updater: Updater
        private set

    /** Angefangener Text, einmal aus der App und einmal aus dem Eingabefenster über anderen Apps. */
    lateinit var unsent: Stored<String>
        private set
    lateinit var unsentQuick: Stored<String>
        private set

    override fun onCreate() {
        super.onCreate()
        settings = store("einstellungen", Settings.serializer(), Settings())
        tasks = store("aufgaben", ListSerializer(Task.serializer()), emptyList()) { before, after ->
            after.armed(before, LocalDateTime.now(), settings.value.morning)
        }
        unsent = store("angefangen", String.serializer(), "")
        unsentQuick = store("angefangen-schnell", String.serializer(), "")
        reminders = Reminders(this, tasks, settings)
        sync = SyncLink(this, tasks, settings, store("abgleich", SyncState.serializer(), SyncState()))
        updater = Updater(this, scope, settings, store("update", UpdateState.serializer(), UpdateState()))

        // Alles, was sich nach der Liste richtet, zieht nach jeder Änderung nach.
        scope.launch {
            settings.ready()
            tasks.ready()
            val changes = combine(tasks.flow, settings.flow) { list, _ -> list }
            // Die Textdatei erst, wenn gerade nichts mehr dazukommt: Drei Haken hintereinander sind ein Abgleich.
            launch {
                changes.collectLatest { list ->
                    delay(2_000)
                    guarded { sync.onTasksChanged(list) }
                }
            }
            changes.collect { list ->
                guarded { reminders.refresh(list) }
                guarded { BoardWidget.refresh(this@DranApp, list) }
            }
        }
        // Die Suchmuster der Eingabe entstehen beim ersten Lesen. Das soll nicht erst beim Öffnen der Eingabe passieren.
        scope.launch { guarded { parseQuick("Warte auf Antwort bis Freitag", LocalDateTime.now()) } }
        scope.launch {
            guarded { AlarmReceiver.wakeAtMidnight(this@DranApp) }
            guarded { UpdateJob.daily(this@DranApp) }
            guarded { if (settings.ready().textFile != null) SyncJob.regularly(this@DranApp) }
        }
    }

    /** Beim Öffnen der App: Änderungen vom Rechner holen und nach einer neuen Version sehen. */
    fun onOpened() {
        scope.launch { guarded { sync.refresh() } }
        scope.launch { guarded { updater.checkQuietly() } }
    }

    private fun <T> store(name: String, serializer: KSerializer<T>, default: T, finish: (T, T) -> T = { _, after -> after }) =
        Stored(File(filesDir, "$name.json"), serializer, default, scope, finish)
}

val Context.dran get() = applicationContext as DranApp

/** Für Nebensachen. Ein Fehler dort darf nie die App mitreißen, sonst käme auch das Update nicht mehr an, das ihn behebt. */
inline fun guarded(work: () -> Unit) {
    try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e("Dran", "Fehler im Hintergrund", e)
    }
}
