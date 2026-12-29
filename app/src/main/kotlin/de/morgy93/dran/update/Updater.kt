package de.morgy93.dran.update

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageInstaller.SessionParams
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import de.morgy93.dran.BuildConfig
import de.morgy93.dran.MainActivity
import de.morgy93.dran.R
import de.morgy93.dran.data.DateTimeSerializer
import de.morgy93.dran.data.Settings
import de.morgy93.dran.data.Stored
import de.morgy93.dran.dran
import de.morgy93.dran.guarded
import de.morgy93.dran.remind.async
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.time.LocalDateTime

/** Inhalt von update.json, das neben der APK in jedem Release liegt. */
@Serializable
data class Release(val versionCode: Int, val versionName: String, val sha256: String, val notes: String = "") {
    val isNewer get() = versionCode > BuildConfig.VERSION_CODE
}

@Serializable
data class UpdateState(
    @Serializable(DateTimeSerializer::class) val lastCheck: LocalDateTime? = null,
    /** Liegt bereit, aber Android will dafür eine Bestätigung. */
    val waiting: Release? = null,
    /** Auf Knopfdruck eingespielt. Danach zeigt eine Benachrichtigung den Weg zurück in die App. */
    val requested: Int? = null,
)

/**
 * Holt neue Versionen aus den GitHub-Releases und spielt sie ein. Android nimmt sie nur an, wenn sie
 * mit demselben Schlüssel signiert sind wie die installierte App.
 */
class Updater(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: Stored<Settings>,
    val state: Stored<UpdateState>,
) {
    sealed interface Step {
        data object Idle : Step
        data object Searching : Step
        data object Current : Step
        data class Loading(val release: Release, val progress: Float) : Step
        /** Geladen und geprüft, wird eingespielt, sobald eine Weile niemand in der App war. */
        data class Ready(val release: Release) : Step
        data class Installing(val release: Release) : Step
        data class Failed(val message: String) : Step
    }

    private val current = MutableStateFlow<Step>(Step.Idle)
    val step: StateFlow<Step> = current.asStateFlow()
    private val installer = context.packageManager.packageInstaller
    private val busy = Mutex()
    private var later: Job? = null

    /** Wann zuletzt etwas von der App zu sehen war. Leer, wenn sie seit ihrem Start nur im Hintergrund lief. */
    @Volatile
    private var leftAt: Long? = null

    init {
        process.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) leftAt = SystemClock.elapsedRealtime()
        })
    }

    /** Ob die Rückfrage von Android gleich gezeigt werden darf, weil jemand darauf wartet. */
    private var attended = false

    /** Erst mit dieser Erlaubnis („Unbekannte Apps installieren“) laufen Updates ohne Rückfrage. */
    val allowed get() = context.packageManager.canRequestPackageInstalls()

    /** Von selbst, höchstens alle paar Stunden. */
    suspend fun checkQuietly() {
        val last = state.ready().lastCheck
        val fresh = last != null && last.isAfter(LocalDateTime.now().minusHours(6))
        if (!fresh) runQuietly()
    }

    /** Von selbst, ohne Rücksicht auf die letzte Suche. */
    suspend fun runQuietly() {
        if (settings.ready().autoUpdate) run(attended = false)
    }

    /** Auf Knopfdruck: suchen, laden und sofort einspielen. */
    suspend fun checkNow() = run(attended = true)

    private suspend fun run(attended: Boolean) {
        if (!busy.tryLock()) return
        try {
            later?.cancel()
            this.attended = attended
            current.value = Step.Searching
            withContext(Dispatchers.IO) {
                val release = json.decodeFromString<Release>(open("update.json").inputStream.use { it.readBytes().decodeToString() })
                state.update { it.copy(lastCheck = LocalDateTime.now(), waiting = it.waiting?.takeIf { old -> old.isNewer }) }
                if (!release.isNewer) {
                    current.value = Step.Current
                } else if (!attended && !allowed) {
                    current.value = Step.Idle
                    state.update { it.copy(waiting = release) }
                } else {
                    val session = prepare(load(release))
                    if (attended || isAway) {
                        commit(session, release)
                    } else {
                        current.value = Step.Ready(release)
                        later = scope.launch {
                            process.currentStateFlow.first { isHidden }
                            UpdateJob.afterPause(context)
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            current.value = Step.Idle
            throw e
        } catch (e: Exception) {
            Log.w("Dran", "Update fehlgeschlagen", e)
            current.value = when {
                !attended -> Step.Idle
                e is Damaged -> Step.Failed("Die geladene Datei ist beschädigt.")
                else -> Step.Failed("Gerade nicht erreichbar.")
            }
        } finally {
            busy.unlock()
        }
    }

    private val process get() = ProcessLifecycleOwner.get().lifecycle
    private val isHidden get() = !process.currentState.isAtLeast(Lifecycle.State.STARTED)

    /** Android beendet die App fürs Einspielen. Wer sie nur kurz verlassen hat, soll davon nichts merken. */
    private val isAway get() = isHidden && leftAt.let { it == null || SystemClock.elapsedRealtime() - it >= BuildConfig.UPDATE_PAUSE }

    private class Damaged : IOException()

    private fun load(release: Release): File {
        val folder = File(context.cacheDir, "update").apply { mkdirs() }
        val apk = File(folder, "Dran-${release.versionCode}.apk")
        folder.listFiles()?.filter { it != apk }?.forEach { it.delete() }
        if (apk.exists() && apk.sha256() == release.sha256.lowercase()) return apk

        current.value = Step.Loading(release, 0f)
        val connection = open("Dran.apk")
        val size = connection.contentLengthLong
        connection.inputStream.use { source ->
            apk.outputStream().use { target ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    target.write(buffer, 0, count)
                    done += count
                    if (size > 0) current.value = Step.Loading(release, done.toFloat() / size)
                }
            }
        }
        if (apk.sha256() != release.sha256.lowercase()) {
            apk.delete()
            throw Damaged()
        }
        return apk
    }

    /** Übergibt die Datei schon einmal an Android. Eingespielt wird erst mit [commit]. */
    private fun prepare(apk: File): Int {
        installer.mySessions.forEach { installer.abandonSession(it.sessionId) }
        val id = installer.createSession(
            SessionParams(SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(apk.length())
                setRequireUserAction(SessionParams.USER_ACTION_NOT_REQUIRED)
            },
        )
        installer.openSession(id).use { session ->
            session.openWrite("Dran.apk", 0, apk.length()).use { target ->
                apk.inputStream().use { it.copyTo(target) }
                session.fsync(target)
            }
        }
        return id
    }

    private suspend fun commit(session: Int, release: Release) {
        current.value = Step.Installing(release)
        if (attended) state.update { it.copy(requested = release.versionCode) }
        val report = PendingIntent.getBroadcast(
            context,
            session,
            Intent(context, InstallReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        try {
            installer.openSession(session).use { it.commit(report.intentSender) }
        } catch (e: Exception) {
            Log.w("Dran", "Update nicht übergeben", e)
            current.value = Step.Failed("Das Update ließ sich nicht einspielen.")
        }
    }

    /** Antwort von Android auf [commit]. Klappt es, endet die App hier und startet neu. */
    internal suspend fun onReport(intent: Intent) {
        val release = (current.value as? Step.Installing)?.release
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                if (release != null) state.update { it.copy(waiting = release) }
                current.value = Step.Idle
                val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                if (attended && confirm != null) context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> current.value = Step.Idle
            else -> {
                Log.w("Dran", "Update abgelehnt: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                current.value = Step.Failed("Android hat das Update abgelehnt.")
            }
        }
    }

    /** Die neue Version läuft zum ersten Mal. Wer sie selbst angestoßen hat, will jetzt weitermachen. */
    internal suspend fun onReplaced() {
        val requested = state.ready().requested
        state.update { it.copy(requested = null, waiting = null) }
        if (requested != BuildConfig.VERSION_CODE || context.checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Updates", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )
        notifications.notify(
            CHANNEL,
            1,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_tick)
                .setColor(context.getColor(R.color.brand))
                .setContentTitle("Dran ${BuildConfig.VERSION_NAME} ist da")
                .setContentText("Tippen, um weiterzumachen.")
                .setContentIntent(MainActivity.pending(context))
                .setAutoCancel(true)
                .setTimeoutAfter(5 * 60_000)
                .build(),
        )
    }

    private fun open(name: String): HttpURLConnection {
        val connection = URI("${BuildConfig.UPDATE_URL}/$name").toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.useCaches = false
        connection.setRequestProperty("User-Agent", "Dran/${BuildConfig.VERSION_NAME}")
        if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
        return connection
    }

    private companion object {
        const val CHANNEL = "updates"
        val json = Json { ignoreUnknownKeys = true }
    }
}

private fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { source ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = source.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Meldet, wie die Installation ausgegangen ist, und danach den ersten Start der neuen Version. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = async(context) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) updater.onReplaced() else updater.onReport(intent)
    }
}

/** Schaut einmal am Tag nach, auch wenn die App länger nicht offen war, und holt Aufgeschobenes nach. */
class UpdateJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = dran.scope.launch {
            guarded { if (params.jobId == AFTER_PAUSE) dran.updater.runQuietly() else dran.updater.checkQuietly() }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    companion object {
        private const val DAILY = 3
        private const val AFTER_PAUSE = 4

        /** Ein neuer Aufruf ersetzt den vorigen, die Zeit läuft dann von vorn. */
        fun afterPause(context: Context) {
            context.getSystemService(JobScheduler::class.java).schedule(
                JobInfo.Builder(AFTER_PAUSE, ComponentName(context, UpdateJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(BuildConfig.UPDATE_PAUSE)
                    .build(),
            )
        }

        fun daily(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(DAILY) != null) return
            scheduler.schedule(
                JobInfo.Builder(DAILY, ComponentName(context, UpdateJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setRequiresBatteryNotLow(true)
                    .setPeriodic(24 * 60 * 60 * 1000L)
                    .build(),
            )
        }
    }
}
