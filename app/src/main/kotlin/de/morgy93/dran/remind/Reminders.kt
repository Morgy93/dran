package de.morgy93.dran.remind

import android.Manifest.permission.POST_NOTIFICATIONS
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.graphics.drawable.Icon
import de.morgy93.dran.MainActivity
import de.morgy93.dran.R
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Settings
import de.morgy93.dran.data.Stored
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.clock
import de.morgy93.dran.data.near
import de.morgy93.dran.data.sinceText
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Erinnert an Termine. Es ist immer nur ein Wecker gestellt, nämlich für den nächsten Termin.
 * Klingelt er, kommen alle fälligen Erinnerungen auf einmal und der nächste wird gestellt.
 */
class Reminders(
    private val context: Context,
    private val tasks: Stored<List<Task>>,
    private val settings: Stored<Settings>,
) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    init {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Erinnerungen", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Wenn etwas ansteht oder du nachhaken wolltest"
            },
        )
    }

    val allowed get() = context.checkSelfPermission(POST_NOTIFICATIONS) == PERMISSION_GRANTED && notifications.areNotificationsEnabled()

    /** Stellt den Wecker neu und räumt Benachrichtigungen weg, die sich erledigt haben. */
    @SuppressLint("MissingPermission") // USE_EXACT_ALARM steht im Manifest und gilt ohne Nachfrage.
    fun refresh(list: List<Task>) {
        val morning = settings.value.morning
        val next = list.mapNotNull { it.remindAt(morning) }.minOrNull()
        val alarm = AlarmReceiver.pending(context, AlarmReceiver.REMIND)
        if (next == null) {
            alarms.cancel(alarm)
        } else {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.millis(), alarm)
        }

        val open = list.filter { !it.isDone && it.reminded }.mapTo(HashSet()) { it.id }
        notifications.activeNotifications
            .filter { it.notification.channelId == CHANNEL && it.tag != null && it.tag !in open }
            .forEach { notifications.cancel(it.tag, it.id) }
    }

    /** Zeigt alle fälligen Erinnerungen und merkt sich, dass sie draußen sind. */
    suspend fun fire(now: LocalDateTime = LocalDateTime.now()) {
        val morning = settings.ready().morning
        val step = tasks.update { list ->
            list.map { if (it.remindAt(morning)?.isAfter(now) == false) it.copy(reminded = true, snoozed = null) else it }
        }
        val before = step.before.associateBy { it.id }
        step.after.filter { it.reminded && before[it.id]?.reminded == false }.forEach(::show)
    }

    private fun show(task: Task) {
        if (!allowed) return
        val waiting = task.section == Section.WARTEN
        val today = LocalDateTime.now().toLocalDate()
        val text = listOfNotNull(
            if (waiting) "Nachhaken? Wartet ${task.since.sinceText(today)}." else null,
            if (!waiting && task.time != null) task.time.clock() else null,
            task.date?.takeIf { !waiting && it.isBefore(today) }?.let { "seit ${it.near(today)}" },
            task.note.ifBlank { null },
        ).joinToString(" · ")

        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_tick)
            .setColor(context.getColor(R.color.brand))
            .setContentTitle(task.title)
            .setContentText(text.ifEmpty { null })
            .setStyle(Notification.BigTextStyle().bigText(text.ifEmpty { null }))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(MainActivity.pending(context, task.id))
            .addAction(action(if (waiting) "Ist da" else "Erledigt", ActionReceiver.DONE, task))
            .addAction(if (waiting) action("In einer Woche", ActionReceiver.WEEK, task) else action("1 Stunde später", ActionReceiver.HOUR, task))
            .addAction(action("Morgen", ActionReceiver.TOMORROW, task))
            .build()
        notifications.notify(task.id, 1, notification)
    }

    private fun action(label: String, action: String, task: Task) =
        Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_tick), label, ActionReceiver.pending(context, action, task.id)).build()

    private companion object {
        const val CHANNEL = "erinnerungen"
    }
}

internal fun LocalDateTime.millis() = atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

internal const val IMMUTABLE = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

internal fun Context.intent(target: Class<*>, action: String) = Intent(this, target).setAction(action)
