package de.morgy93.dran

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import de.morgy93.dran.ui.Chip
import de.morgy93.dran.ui.Desk
import de.morgy93.dran.ui.DranTheme
import de.morgy93.dran.ui.HomeScreen
import de.morgy93.dran.ui.Icons
import de.morgy93.dran.ui.KeepUnsent
import de.morgy93.dran.ui.LocalColors
import de.morgy93.dran.ui.rememberComposerState
import de.morgy93.dran.update.Updater.Step
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val desk by lazy { Desk(dran.tasks, MainScope()) }
    private val askToNotify = registerForActivityResult(RequestPermission()) { }

    /** Eintrag, der beim Öffnen gezeigt werden soll, etwa nach Tipp auf eine Benachrichtigung. */
    private var requested by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) requested = intent.data?.lastPathSegment
        setContent {
            DranTheme {
                val tasks by dran.tasks.flow.collectAsStateWithLifecycle()
                val today by today()
                val loaded by produceState(dran.tasks.isReady) { dran.tasks.ready(); value = true }
                if (!loaded) return@DranTheme
                val composer = rememberComposerState(LocalDateTime::now)
                KeepUnsent(composer, dran.unsent)
                HomeScreen(
                    tasks = tasks,
                    today = today,
                    desk = desk,
                    composer = composer,
                    onSettings = { startActivity(Intent(this, SettingsActivity::class.java)) },
                    requested = requested,
                    onRequestShown = { requested = null },
                    banner = { UpdateBanner() },
                )
                AskToNotify(tasks.any { it.date != null && !it.isDone })
            }
        }
    }

    override fun onStart() {
        super.onStart()
        dran.onOpened()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        requested = intent.data?.lastPathSegment
    }

    /** Fragt erst nach Benachrichtigungen, wenn es den ersten Termin gibt. Dann ist klar, wofür. */
    @Composable
    private fun AskToNotify(needed: Boolean) {
        LaunchedEffect(needed) {
            if (needed && !dran.reminders.allowed && !dran.settings.ready().askedToNotify) {
                dran.settings.update { it.copy(askedToNotify = true) }
                askToNotify.launch(POST_NOTIFICATIONS)
            }
        }
    }

    /** Nur wenn Android für ein Update eine Bestätigung will. Sonst läuft es ohne Zutun. */
    @Composable
    private fun UpdateBanner() {
        val update by dran.updater.state.flow.collectAsStateWithLifecycle()
        val step by dran.updater.step.collectAsStateWithLifecycle()
        val release = update.waiting?.takeIf { it.isNewer } ?: return
        val sheet = LocalColors.current.dran
        val text = when (val now = step) {
            is Step.Searching, is Step.Loading -> "Version ${release.versionName} lädt …"
            is Step.Installing -> "Version ${release.versionName} wird eingespielt …"
            is Step.Failed -> now.message
            else -> "Version ${release.versionName} installieren"
        }
        Row(Modifier.padding(start = 16.dp, bottom = 8.dp)) {
            Chip(text, selected = true, sheet = sheet, icon = Icons.Send, onClick = {
                dran.scope.launch { dran.updater.checkNow() }
            })
        }
    }

    companion object {
        fun pending(context: Context, id: String? = null): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(id?.let { "dran://eintrag/$it".toUri() }),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/** Der heutige Tag. Springt um Mitternacht um und nach jeder Rückkehr in die App. */
@Composable
fun today() = LocalLifecycleOwner.current.lifecycle.let { lifecycle ->
    produceState(LocalDate.now(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = LocalDateTime.now()
                value = now.toLocalDate()
                delay(Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay()).toMillis() + 500)
            }
        }
    }
}
