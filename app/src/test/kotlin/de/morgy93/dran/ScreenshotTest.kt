package de.morgy93.dran

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import com.github.takahirom.roborazzi.captureScreenRoboImage
import de.morgy93.dran.data.Settings
import de.morgy93.dran.sync.SyncState
import de.morgy93.dran.ui.SettingsActions
import de.morgy93.dran.ui.SettingsContent
import de.morgy93.dran.ui.SettingsView
import de.morgy93.dran.update.Release
import de.morgy93.dran.update.Updater
import org.junit.Test
import org.robolectric.annotation.Config

/** Bilder der Oberfläche, zum Anschauen. */
class ScreenshotTest : ScreenTest() {
    private fun shoot(name: String) {
        compose.waitForIdle()
        captureScreenRoboImage("build/bilder/$name.png")
    }

    @Test
    fun light() { home(); shoot("home") }

    @Test
    fun dark() { home(dark = true); shoot("home-dark") }

    @Test
    fun empty() { home(emptyList()); shoot("home-empty") }

    @Test
    fun scrolled() {
        home()
        compose.onNode(hasScrollToKeyAction()).performScrollToIndex(12)
        compose.onNodeWithText("Erledigt").performClick()
        compose.onNode(hasScrollToKeyAction()).performScrollToIndex(15)
        shoot("home-scrolled")
    }

    @Test
    fun composerEmpty() {
        home(keyboard = true)
        compose.onNodeWithText("Was steht an?").performClick()
        shoot("composer-empty")
    }

    @Test
    fun composerWaiting() {
        home(keyboard = true)
        type("Warte auf Erstattung Zalando, nachhaken in 2 Wochen")
        shoot("composer-waiting")
    }

    @Test
    fun composerDark() {
        home(dark = true, keyboard = true)
        type("Zahnarzt am Freitag um 9")
        shoot("composer-dark")
    }

    @Test
    fun detail() {
        home()
        compose.onNodeWithText("Erstattung Zalando 49,90 €").performClick()
        shoot("detail")
    }

    @Test
    fun detailRepeat() {
        home(dark = true)
        compose.onNodeWithText("Papiertonne rausstellen").performClick()
        shoot("detail-repeat")
    }

    @Test
    fun postpone() {
        home()
        compose.onNodeWithText("Geschenk für Mama überlegen").performTouchInput { swipeLeft() }
        shoot("postpone")
    }

    private val connected = SettingsView(
        settings = Settings(textFile = "content://kdrive/1"),
        notifications = false,
        sync = SyncState(lastSync = Samples.now.minusMinutes(3)),
        step = Updater.Step.Loading(Release(2, "1.1.0", ""), 0.4f),
        done = 12,
        now = Samples.now,
    )

    @Test
    fun settings() { show { SettingsContent(SettingsView(), object : SettingsActions {}, {}) }; shoot("settings") }

    @Test
    fun settingsConnected() { show(dark = true) { SettingsContent(connected, object : SettingsActions {}, {}) }; shoot("settings-dark") }

    @Test
    fun settingsProblem() {
        show { SettingsContent(connected.copy(sync = SyncState(problem = "Die Datei ist gerade nicht erreichbar.")), object : SettingsActions {}, {}) }
        shoot("settings-problem")
    }

    @Test
    fun timePicker() {
        show { SettingsContent(SettingsView(), object : SettingsActions {}, {}) }
        compose.onNodeWithText("9:00").performClick()
        shoot("uhrzeit")
    }

    @Test
    fun datePicker() {
        home()
        compose.onNodeWithText("Geschenk für Mama überlegen").performTouchInput { swipeLeft() }
        compose.onNodeWithText("Datum …").performClick()
        shoot("kalender")
    }

    @Test
    fun settingsEnd() {
        show { SettingsContent(connected.copy(canInstall = false, step = Updater.Step.Idle, waiting = Release(2, "1.1.0", "", "Jetzt mit mehr Farbe.")), object : SettingsActions {}, {}) }
        compose.onNodeWithText("Lizenzen").performScrollTo()
        shoot("settings-ende")
    }

    @Test
    fun licenses() {
        show { SettingsContent(SettingsView(), object : SettingsActions {}, {}) }
        compose.onNodeWithText("Lizenzen").performScrollTo().performClick()
        shoot("lizenzen")
    }

    @Test
    fun link() {
        home(Samples.tasks.map { if (it.id == "paket") it.copy(note = "https://www.dhl.de/sendung?nr=0034") else it })
        compose.onNodeWithText("Paket von Oma").performClick()
        shoot("detail-link")
    }

    @Test
    @Config(qualifiers = "w946dp-h425dp-land-420dpi")
    fun landscape() { home(); shoot("quer") }

    @Test
    fun ziehen() {
        home()
        compose.onNodeWithText("Geschenk für Mama überlegen").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(20) { moveBy(Offset(0f, 13f), 24) }
        }
        compose.mainClock.advanceTimeBy(500)
        shoot("ziehen")
    }

    @Test
    fun zurueck() = undo("zurueck", dark = false)

    @Test
    fun zurueckDunkel() = undo("zurueck-dunkel", dark = true)

    private fun undo(name: String, dark: Boolean) {
        home(dark = dark)
        compose.onNode(hasScrollToKeyAction()).performScrollToIndex(5)
        compose.onNodeWithText("Bescheid vom Finanzamt").performTouchInput { swipeRight() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_500)
        shoot(name)
    }
}
