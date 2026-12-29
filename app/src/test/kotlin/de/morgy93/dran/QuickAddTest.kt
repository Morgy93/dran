package de.morgy93.dran

import android.content.Context
import android.content.Intent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Stored
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Das Eingabefenster über anderen Apps, mit der echten App dahinter. */
@RunWith(RobolectricTestRunner::class)
@Config(application = DranApp::class)
class QuickAddTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<DranApp>()
    private val field get() = compose.onNodeWithContentDescription("Neuer Eintrag")
    private val typed get() = field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun open(action: String = "de.morgy93.dran.NEW", how: Intent.() -> Unit = {}): ActivityScenario<QuickAddActivity> =
        ActivityScenario.launch(Intent(app as Context, QuickAddActivity::class.java).setAction(action).apply(how))

    private fun ActivityScenario<QuickAddActivity>.waitForClose() {
        compose.waitForIdle()
        compose.waitUntil(5000) {
            var closing = false
            onActivity { closing = it.isFinishing }
            closing
        }
        close()
    }

    @Test
    fun `eintippen und eintragen`() {
        val window = open()
        field.performTextInput("Warte auf Paket")
        compose.onNodeWithContentDescription("Eintragen").performClick()
        window.waitForClose()
        compose.waitUntil(5000) { app.tasks.value.size == 1 }
        assertEquals("Paket" to Section.WARTEN, app.tasks.value.single().let { it.title to it.section })
        open()
        assertEquals("", typed)
    }

    @Test
    fun `ein Tipp neben die Knöpfe schließt nichts`() {
        val window = open()
        field.performTextInput("Halber Satz")
        val box = field.fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithContentDescription("Eintragen").fetchSemanticsNode().boundsInRoot
        // Zwischen Text und Knöpfen, und unter den Knöpfen, wo gleich die Tastatur aufgeht.
        for (y in listOf((box.bottom + button.top) / 2, button.bottom + 10)) {
            compose.onRoot().performTouchInput { down(Offset(box.center.x, y)); up() }
            compose.waitForIdle()
        }
        assertEquals(Lifecycle.State.RESUMED, window.state)
        assertEquals("Halber Satz", typed)
    }

    @Test
    fun `Angefangenes ist beim nächsten Mal noch da`() {
        val window = open()
        field.performTextInput("Halber Satz")
        compose.onRoot().performTouchInput { down(Offset(300f, 300f)); up() }
        window.waitForClose()
        assertTrue(app.tasks.value.isEmpty())

        open(Intent.ACTION_SEND) { putExtra(Intent.EXTRA_TEXT, "Geteilt") }.use { assertEquals("Geteilt", typed) }
        open()
        assertEquals("Halber Satz", typed)
    }

    @Test
    fun `Angefangenes liegt auf dem Speicher und übersteht so ein Update`() {
        open()
        field.performTextInput("Halber Satz")
        eventually { saved("angefangen-schnell") == "Halber Satz" }
        compose.onNodeWithContentDescription("Eintragen").performClick()
        eventually { saved("angefangen-schnell") == "" }
    }

    @Test
    fun `in der App steht Angefangenes in der Eingabeleiste`() {
        runBlocking { app.settings.update { it.copy(autoUpdate = false) } }
        fun main(work: () -> Unit) = ActivityScenario.launch(MainActivity::class.java).use { work() }
        main {
            compose.onNodeWithText("Was steht an?").performClick()
            field.performTextInput("Halber Satz\nund noch einer")
            eventually { saved("angefangen").startsWith("Halber") }
        }
        // Ein neues Fenster ohne gemerkten Zustand, wie nach einem Update oder dem Wegwischen.
        main {
            eventually { compose.onAllNodes(hasText("Halber Satz …")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Halber Satz …").performClick()
            assertEquals("Halber Satz\nund noch einer", typed)
            compose.onNodeWithText("2 Einträge").performClick()
            eventually { app.tasks.value.size == 2 && saved("angefangen") == "" }
        }
        main { compose.onNodeWithText("Was steht an?").assertIsDisplayed() }
    }

    /** Lässt dabei auch laufen, was im Hauptthread noch ansteht. */
    private fun eventually(test: () -> Boolean) = compose.waitUntil(5000) { compose.waitForIdle(); test() }

    /** Was ein neu gestartetes Dran vorfindet. */
    private fun saved(name: String) = runBlocking {
        Stored(File(app.filesDir, "$name.json"), String.serializer(), "", CoroutineScope(Dispatchers.IO)).ready()
    }
}
