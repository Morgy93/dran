package de.morgy93.dran.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.net.toUri
import de.morgy93.dran.data.Settings
import de.morgy93.dran.data.Stored
import de.morgy93.dran.data.Task
import de.morgy93.dran.dran
import de.morgy93.dran.guarded
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Verbindung zur Textdatei bei einem Speicheranbieter, zum Beispiel kDrive. Läuft über Androids
 * Dateiauswahl, die App braucht dafür weder Zugangsdaten noch eine eigene Netzwerkverbindung.
 */
class SyncLink(
    private val context: Context,
    private val tasks: Stored<List<Task>>,
    private val settings: Stored<Settings>,
    val state: Stored<SyncState>,
) {
    private val core = TextFileSync(tasks, state)

    /** Ein laufender Abgleich nimmt neue Änderungen selbst noch mit. */
    @Volatile
    private var running = false

    /**
     * Verbindet mit [uri] und gleicht sofort ab. Liefert eine Meldung, wenn das nicht geht.
     * Eine eben angelegte Datei ([isNew]) darf noch unlesbar sein, sie gilt dann als leer.
     */
    suspend fun connect(uri: Uri, isNew: Boolean): String? = withContext(Dispatchers.IO) {
        val old = settings.ready().textFile
        try {
            context.contentResolver.takePersistableUriPermission(uri, FLAG_GRANT_READ_URI_PERMISSION or FLAG_GRANT_WRITE_URI_PERMISSION)
            val text = Document(uri, isNew).read()
            if (text.isNotBlank() && parseFile(text).number == null) return@withContext "Das ist keine Datei von Dran."
        } catch (e: Exception) {
            return@withContext e.explain()
        }
        if (old != null && old != uri.toString()) release(old)
        state.update { SyncState() }
        settings.update { it.copy(textFile = uri.toString()) }
        SyncJob.regularly(context)
        now(isNew)
        state.value.problem
    }

    suspend fun disconnect() {
        settings.ready().textFile?.let(::release)
        settings.update { it.copy(textFile = null) }
        state.update { SyncState() }
        SyncJob.stop(context)
    }

    /** Gleicht ab. Liefert false, wenn es sich lohnt, es später noch einmal zu versuchen. */
    suspend fun run(isNew: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        try {
            do {
                val uri = settings.ready().textFile ?: return@withContext true
                running = true
                val list = core.run(Document(uri.toUri(), isNew))
                // Erst freigeben, dann nachsehen, damit keine Änderung dazwischen durchrutscht.
                running = false
            } while (tasks.value != list)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Dran", "Abgleich fehlgeschlagen", e)
            state.update { it.copy(problem = e.explain()) }
            e is SecurityException
        } finally {
            running = false
        }
    }

    /** Gleicht sofort ab. Ist die Datei gerade nicht erreichbar, holt Android es nach. */
    suspend fun now(isNew: Boolean = false) {
        if (!run(isNew)) SyncJob.soon(context)
    }

    /** Beim Öffnen der App: holen, was inzwischen am Rechner dazukam. */
    suspend fun refresh() {
        val last = state.ready().lastSync
        if (last == null || last.isBefore(LocalDateTime.now().minusSeconds(20))) now()
    }

    /** Plant einen Abgleich, wenn die Datei jetzt anders aussehen müsste als beim letzten Mal. */
    suspend fun onTasksChanged(list: List<Task>) {
        if (running || settings.ready().textFile == null) return
        val known = state.ready()
        val same = known.problem == null && known.revisions.lastOrNull()?.lines == list.toFileLines(LocalDate.now())
        if (!same) SyncJob.soon(context)
    }

    /** Wo die Datei liegt, etwa „Dran.txt“. */
    suspend fun name(): String = withContext(Dispatchers.IO) {
        val uri = settings.ready().textFile?.toUri() ?: return@withContext ""
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: "Dran.txt"
    }

    private fun release(uri: String) {
        try {
            context.contentResolver.releasePersistableUriPermission(uri.toUri(), FLAG_GRANT_READ_URI_PERMISSION or FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: SecurityException) {
            // War schon entzogen.
        }
    }

    private fun Exception.explain() = when (this) {
        is SecurityException -> "Kein Zugriff mehr auf die Datei. Bitte neu verbinden."
        else -> "Die Datei ist gerade nicht erreichbar."
    }

    private inner class Document(private val uri: Uri, private val isNew: Boolean) : TextFile {
        override fun read(): String {
            val bytes = try {
                (context.contentResolver.openInputStream(uri) ?: throw IOException("nicht lesbar")).use { it.readNBytes(MAX_BYTES + 1) }
            } catch (e: IOException) {
                if (isNew) return "" else throw e
            }
            if (bytes.size > MAX_BYTES) throw IOException("zu groß")
            return bytes.decodeToString()
        }

        override fun write(text: String) {
            (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("nicht schreibbar")).use { it.write(text.toByteArray()) }
        }
    }

    private companion object {
        const val MAX_BYTES = 2_000_000
    }
}

/** Gleicht im Hintergrund ab, sobald Netz da ist: kurz nach jeder Änderung und alle paar Stunden. */
class SyncJob : JobService() {
    /** Beide Aufträge können gleichzeitig laufen, auch in derselben Instanz. */
    private val work = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        work[params.jobId] = dran.scope.launch {
            var done = false
            guarded { done = dran.sync.run() }
            jobFinished(params, !done)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work.remove(params.jobId)?.cancel()
        return true
    }

    companion object {
        const val SOON = 1
        private const val REGULARLY = 2

        /**
         * Läuft sofort, sobald Netz da ist. Als dringend, weil Android gewöhnliche Aufträge sammelt und
         * bis zu einer halben Stunde liegen lässt. Ist das Kontingent dafür verbraucht, geht es eben so.
         */
        fun soon(context: Context) {
            if (!schedule(context, SOON) { setExpedited(true) }) schedule(context, SOON) {}
        }

        /** Ein Neustart des Handys vergisst Aufträge, deshalb gehört das an jeden Start der App. */
        fun regularly(context: Context) {
            if (context.getSystemService(JobScheduler::class.java).getPendingJob(REGULARLY) != null) return
            schedule(context, REGULARLY) { setPeriodic(3 * 60 * 60 * 1000L) }
        }

        fun stop(context: Context) = context.getSystemService(JobScheduler::class.java).run {
            cancel(SOON)
            cancel(REGULARLY)
        }

        private fun schedule(context: Context, id: Int, how: JobInfo.Builder.() -> Unit): Boolean {
            val job = JobInfo.Builder(id, ComponentName(context, SyncJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).apply(how)
            return context.getSystemService(JobScheduler::class.java).schedule(job.build()) == JobScheduler.RESULT_SUCCESS
        }
    }
}
