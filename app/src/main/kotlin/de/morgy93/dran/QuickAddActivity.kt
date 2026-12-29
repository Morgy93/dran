package de.morgy93.dran

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.add
import de.morgy93.dran.input.Shared
import de.morgy93.dran.input.readShared
import de.morgy93.dran.ui.CloseWithKeyboard
import de.morgy93.dran.ui.Composer
import de.morgy93.dran.ui.DranTheme
import de.morgy93.dran.ui.LocalColors
import de.morgy93.dran.ui.ScheduleSheet
import de.morgy93.dran.ui.label
import de.morgy93.dran.ui.rememberComposerState
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Nur die Eingabe, über allem anderen. Kommt über Kachel, Widget, App-Kurzbefehle, „Teilen“
 * und das Menü für markierten Text.
 */
class QuickAddActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        val shared = (intent.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT))?.let {
            readShared(it.toString(), intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString().orEmpty())
        }
        val start = shared ?: Shared(dran.unsent)
        val section = if (intent.action == WAITING) Section.WARTEN else null

        setContent {
            DranTheme {
                val composer = rememberComposerState(LocalDateTime::now, start, section)
                val shown = remember { MutableTransitionState(false).apply { targetState = true } }
                var picking by remember { mutableStateOf(false) }
                LaunchedEffect(shown.isIdle) { if (shown.isIdle && !shown.currentState) finish() }
                CloseWithKeyboard(!picking && composer.field.text.isEmpty()) { shown.targetState = false }
                LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (shared == null) dran.unsent = composer.field.text.toString() }

                Box(Modifier.fillMaxSize()) {
                    AnimatedVisibility(shown, enter = fadeIn(), exit = fadeOut()) {
                        Spacer(
                            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).pointerInput(Unit) {
                                detectTapGestures { shown.targetState = false }
                            },
                        )
                    }
                    AnimatedVisibility(
                        visibleState = shown,
                        enter = slideInVertically { it },
                        exit = slideOutVertically { it },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    ) {
                        Composer(
                            state = composer,
                            today = LocalDate.now(),
                            onAdd = { tasks ->
                                save(tasks)
                                shown.targetState = false
                            },
                            onPickSchedule = { picking = true },
                        )
                    }
                }
                if (picking) {
                    ScheduleSheet(
                        title = "Wann?",
                        sheet = LocalColors.current[composer.reading.section],
                        now = LocalDateTime.now(),
                        waiting = composer.reading.section == Section.WARTEN,
                        onPick = { composer.schedule = it },
                        onDismiss = { picking = false; composer.refocus() },
                    )
                }
            }
        }
    }

    private fun save(tasks: List<Task>) {
        dran.scope.launch { dran.tasks.update { list -> tasks.asReversed().fold(list) { all, task -> all.add(task) } } }
        val where = tasks.map { it.place(LocalDate.now()) }.distinct().singleOrNull()
        val message = if (tasks.size > 1) "${tasks.size} Einträge gespeichert" else "Steht unter „${where?.label}“"
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val NEW = "de.morgy93.dran.NEW"
        const val WAITING = "de.morgy93.dran.WAITING"

        fun pending(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, QuickAddActivity::class.java).setAction(NEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
