package de.morgy93.dran.remind

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import de.morgy93.dran.DranApp
import de.morgy93.dran.data.complete
import de.morgy93.dran.data.edit
import de.morgy93.dran.data.postponedTo
import de.morgy93.dran.dran
import de.morgy93.dran.guarded
import de.morgy93.dran.widget.BoardWidget
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.launch

/** Wecker, Neustart, neue Version, umgestellte Uhr: Danach gilt es, alles neu zu stellen. Der Anlass ist dabei egal. */
@SuppressLint("UnsafeProtectedBroadcastReceiver")
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = async(context) {
        val list = tasks.ready()
        reminders.fire()
        reminders.refresh(tasks.value)
        BoardWidget.refresh(this, list)
        wakeAtMidnight(this)
    }

    companion object {
        const val REMIND = "de.morgy93.dran.REMIND"
        private const val MIDNIGHT = "de.morgy93.dran.MIDNIGHT"

        fun pending(context: Context, action: String): PendingIntent =
            PendingIntent.getBroadcast(context, 0, context.intent(AlarmReceiver::class.java, action), IMMUTABLE)

        /** Um Mitternacht rückt „morgen“ auf „heute“. Das muss auch das Widget mitbekommen. */
        fun wakeAtMidnight(context: Context) {
            val midnight = LocalDate.now().plusDays(1).atStartOfDay().plusSeconds(5)
            context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, midnight.millis(), pending(context, MIDNIGHT))
        }
    }
}

/** Die Knöpfe unter einer Benachrichtigung. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.data?.lastPathSegment ?: return
        val action = intent.action
        async(context) {
            val now = LocalDateTime.now()
            val today = now.toLocalDate()
            tasks.update { list ->
                when (action) {
                    DONE -> list.complete(id, now)
                    HOUR -> list.edit(id) { it.copy(reminded = false, snoozed = now.plusHours(1).truncatedTo(ChronoUnit.MINUTES)) }
                    TOMORROW -> list.edit(id) { it.postponedTo(today.plusDays(1), it.time, today) }
                    WEEK -> list.edit(id) { it.postponedTo(today.plusWeeks(1), it.time, today) }
                    else -> list
                }
            }
            reminders.refresh(tasks.value)
        }
    }

    companion object {
        const val DONE = "de.morgy93.dran.DONE"
        const val HOUR = "de.morgy93.dran.HOUR"
        const val TOMORROW = "de.morgy93.dran.TOMORROW"
        const val WEEK = "de.morgy93.dran.WEEK"

        fun pending(context: Context, action: String, id: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            context.intent(ActionReceiver::class.java, action).setData("dran://eintrag/$id".toUri()),
            IMMUTABLE,
        )
    }
}

/** Arbeitet nach [BroadcastReceiver.onReceive] weiter, ohne dass Android den Prozess gleich beendet. */
internal fun BroadcastReceiver.async(context: Context, work: suspend DranApp.() -> Unit) {
    val app = context.dran
    val pending = goAsync()
    app.scope.launch {
        try {
            guarded { app.work() }
        } finally {
            pending.finish()
        }
    }
}
