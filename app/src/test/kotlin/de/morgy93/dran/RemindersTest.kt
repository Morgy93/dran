package de.morgy93.dran

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.add
import de.morgy93.dran.data.complete
import de.morgy93.dran.remind.ActionReceiver
import de.morgy93.dran.remind.AlarmReceiver
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Mit der echten App im Hintergrund, nur Wecker und Benachrichtigungen sind nachgebaut. */
@RunWith(RobolectricTestRunner::class)
@Config(application = DranApp::class)
class RemindersTest {
    private val app = ApplicationProvider.getApplicationContext<DranApp>()
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val today = LocalDate.now()
    private val now = LocalDateTime.now()

    @Before
    fun allow() = shadowOf(app as Application).grantPermissions(POST_NOTIFICATIONS)

    @After
    fun clean(): Unit = runBlocking { app.tasks.update { emptyList() } }

    private fun <T> eventually(what: String, expected: T, actual: () -> T) {
        repeat(100) { if (actual() == expected) return; Thread.sleep(20) }
        assertEquals(what, expected, actual())
    }

    private fun nextAlarm() = alarms.scheduledAlarms
        .filter { shadowOf(it.operation).savedIntent.action == AlarmReceiver.REMIND }
        .minOfOrNull { LocalDateTime.ofInstant(Instant.ofEpochMilli(it.triggerAtMs), ZoneId.systemDefault()) }

    private fun shown() = notifications.activeNotifications.map { it.tag }.sorted()

    private fun task(id: String, date: LocalDate?, time: LocalTime? = null, section: Section = Section.SPAETER) =
        Task(id = id, title = "Titel $id", section = section, date = date, time = time, since = today.minusDays(12))

    @Test
    fun `der Wecker steht auf dem nächsten Termin`() = runBlocking {
        app.tasks.update { it.add(task("a", today.plusDays(3))).add(task("b", today.plusDays(1), LocalTime.of(18, 0))) }
        eventually("Wecker", today.plusDays(1).atTime(18, 0)) { nextAlarm() }
        app.tasks.update { it.complete("b", now) }
        eventually("Wecker", today.plusDays(3).atTime(9, 0)) { nextAlarm() }
        app.settings.update { it.copy(morning = LocalTime.of(7, 30)) }
        eventually("Wecker", today.plusDays(3).atTime(7, 30)) { nextAlarm() }
        app.settings.update { it.copy(morning = LocalTime.of(9, 0)) }
        app.tasks.update { it.complete("a", now) }
        eventually("Wecker", null) { nextAlarm() }
    }

    @Test
    fun `erinnert einmal und räumt nach dem Abhaken auf`() = runBlocking {
        val soon = now.plusDays(1).truncatedTo(ChronoUnit.MINUTES)
        app.tasks.update { it.add(task("a", soon.toLocalDate(), soon.toLocalTime())).add(task("w", soon.toLocalDate(), soon.toLocalTime(), Section.WARTEN)) }
        app.reminders.fire(soon.minusMinutes(1))
        assertEquals(emptyList<String>(), shown())
        app.reminders.fire(soon)
        assertEquals(listOf("a", "w"), shown())

        val waiting = notifications.activeNotifications.first { it.tag == "w" }.notification
        assertEquals("Titel w", waiting.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Nachhaken? Wartet seit 12 Tagen.", waiting.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(listOf("Ist da", "In einer Woche", "Morgen"), waiting.actions.map { it.title.toString() })

        notifications.cancelAll()
        app.reminders.fire(soon.plusMinutes(5))
        assertEquals("Nicht zweimal", emptyList<String>(), shown())

        app.tasks.update { list -> list.map { it.copy(reminded = false) } }
        app.reminders.fire(soon)
        app.tasks.update { it.complete("a", now) }
        eventually("Benachrichtigungen", listOf("w")) { shown() }
    }

    @Test
    fun `die Knöpfe an der Benachrichtigung`() = runBlocking {
        app.tasks.update { it.add(task("a", today, LocalTime.MIN)).add(task("b", today, LocalTime.MIN)).add(task("w", today, null, Section.WARTEN)) }
        fun press(action: String, id: String) {
            val intent = shadowOf(ActionReceiver.pending(app, action, id)).savedIntent
            app.sendBroadcast(intent)
            shadowOf(app.mainLooper).idle()
        }
        fun find(id: String) = app.tasks.value.first { it.id == id }

        press(ActionReceiver.DONE, "a")
        eventually("erledigt", true) { find("a").isDone }
        press(ActionReceiver.WEEK, "w")
        eventually("nächste Woche", today.plusWeeks(1)) { find("w").date }
        press(ActionReceiver.HOUR, "b")
        eventually("schlummert", true) { find("b").snoozed != null }
        assertEquals("Der Termin bleibt", today, find("b").date)
        assertTrue(ChronoUnit.MINUTES.between(now, find("b").snoozed) in 58..61)
    }

    @Test
    fun `nach einem Neustart steht der Wecker wieder`() = runBlocking {
        app.tasks.update { it.add(task("a", today.plusDays(3))) }
        eventually("Wecker", today.plusDays(3).atTime(9, 0)) { nextAlarm() }
        alarms.scheduledAlarms.toList().forEach { app.getSystemService(AlarmManager::class.java).cancel(it.operation!!) }
        assertEquals(null, nextAlarm())
        AlarmReceiver().onReceiveForTest(Intent(Intent.ACTION_BOOT_COMPLETED))
        eventually("Wecker", today.plusDays(3).atTime(9, 0)) { nextAlarm() }
    }

    private fun AlarmReceiver.onReceiveForTest(intent: Intent) {
        app.sendBroadcast(intent.setClass(app, AlarmReceiver::class.java))
        shadowOf(app.mainLooper).idle()
    }
}
