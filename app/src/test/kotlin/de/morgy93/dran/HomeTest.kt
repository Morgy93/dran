package de.morgy93.dran

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.Lifecycle
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.toBoard
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.time.LocalTime

/** Was beim Tippen, Wischen und Ziehen passiert. */
class HomeTest : ScreenTest() {
    private fun find(id: String): Task = store.value.first { it.id == id }
    private fun open(section: Section) = store.value.toBoard(Samples.today)[section].map { it.title }

    /** Wartet, bis die Änderung gespeichert und angezeigt ist, höchstens drei Sekunden der Testuhr. */
    private fun eventually(what: String, test: () -> Boolean) {
        repeat(150) {
            compose.waitForIdle()
            if (test()) return
            compose.mainClock.advanceTimeBy(20)
            Thread.sleep(5)
        }
        throw AssertionError("nicht eingetreten: $what")
    }

    /** Die Meldung mit dem Knopf erscheint erst, wenn die Änderung gespeichert ist. */
    private fun undo() {
        eventually("Meldung") { compose.onAllNodes(hasText("Zurück")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Zurück").performClick()
    }

    private fun tick(title: String) = compose.onNode(
        hasContentDescription(title) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox),
    )

    @Test
    fun `mehrere Einträge hintereinander tippen`() {
        home(emptyList())
        type("Milch kaufen")
        compose.onNodeWithContentDescription("Neuer Eintrag").performImeAction()
        eventually("erster Eintrag") { open(Section.DRAN) == listOf("Milch kaufen") }
        // Die Eingabe bleibt offen und leer.
        compose.onNodeWithContentDescription("Neuer Eintrag").performTextInput("Warte auf Paket")
        compose.onNodeWithContentDescription("Eintragen").performClick()
        eventually("zweiter Eintrag") { open(Section.WARTEN) == listOf("Paket") }
        compose.onNodeWithContentDescription("Neuer Eintrag").performTextInput("Zahnarzt am Freitag um 9")
        compose.onNodeWithText("Freitag, 9:00").assertIsDisplayed()
        compose.onNodeWithContentDescription("Freitag, 9:00 entfernen").performClick()
        compose.onNodeWithContentDescription("Eintragen").performClick()
        eventually("Datum abgewählt") { "Zahnarzt am Freitag um 9" in open(Section.DRAN) }
    }

    @Test
    fun `mehrere Zeilen werden mehrere Einträge`() {
        home(emptyList())
        type("Brot\nMilch\nKäse")
        compose.onNodeWithText("3 Einträge").performClick()
        eventually("drei Einträge") { open(Section.DRAN) == listOf("Brot", "Milch", "Käse") }
    }

    @Test
    fun `abhaken und zurücknehmen`() {
        home()
        tick("Zählerstand ablesen").performClick()
        eventually("abgehakt") { find("miete").isDone }
        eventually("Zeile weg") { compose.onAllNodes(hasText("Zählerstand ablesen")).fetchSemanticsNodes().isEmpty() }
        undo()
        eventually("wieder da") { !find("miete").isDone }
        compose.onNodeWithText("Zählerstand ablesen").assertIsDisplayed()
        assertEquals(Samples.tasks, store.value.sortedBy { it.rank })
    }

    @Test
    fun `nach rechts wischen erledigt, nach links verschiebt`() {
        home()
        compose.onNodeWithText("Geschenk für Mama überlegen").performTouchInput { swipeRight() }
        eventually("erledigt") { find("mama").isDone }

        compose.onNodeWithText("Rechnung Zahnarzt überweisen").performTouchInput { swipeLeft() }
        compose.onNodeWithText("Wann wieder?").assertIsDisplayed()
        compose.onNodeWithText("Nächste Woche").performClick()
        eventually("verschoben") { find("rechnung").date == Samples.today.plusDays(6) }
        assertEquals(Section.SPAETER, find("rechnung").section)
        eventually("Meldung") { compose.onAllNodes(hasText("Kommt am Montag wieder")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `ein kurzer Wisch löst nichts aus`() {
        home()
        compose.onNodeWithText("Geschenk für Mama überlegen").performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(12f, 0f)) }
            up()
        }
        compose.waitForIdle()
        assertFalse(find("mama").isDone)
    }

    @Test
    fun `lang drücken und in einen anderen Abschnitt ziehen`() {
        home()
        // Vom Ende von „Dran“ über das ganze „Warten“ hinweg nach „Später“
        val from = compose.onNodeWithText("Geschenk für Mama überlegen").fetchSemanticsNode().boundsInRoot
        val to = compose.onNodeWithText("Papiertonne rausstellen").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("Geschenk für Mama überlegen").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            val way = to.center.y - from.center.y + 40
            repeat(60) { moveBy(Offset(0f, way / 60), 24) }
            advanceEventTime(300)
            up()
        }
        eventually("verschoben") { find("mama").section == Section.SPAETER }
        assertTrue("Geschenk für Mama überlegen" in open(Section.SPAETER))
    }

    @Test
    fun `in der Detailansicht ändern und löschen`() {
        home()
        compose.onNodeWithText("Bescheid vom Finanzamt").performClick()
        compose.onNodeWithContentDescription("Titel").performTextReplacement("Steuerbescheid")
        eventually("Titel gespeichert") { find("finanzamt").title == "Steuerbescheid" }
        compose.onNodeWithText("Datum wählen").performClick()
        compose.onNodeWithText("In einer Woche").performClick()
        eventually("nachhaken") { find("finanzamt").date == Samples.today.plusWeeks(1) }
        compose.onNodeWithText("Uhrzeit").performScrollTo().performClick()
        compose.onNodeWithText("Übernehmen").performClick()
        eventually("Uhrzeit") { find("finanzamt").time == LocalTime.of(9, 0) }
        compose.onNodeWithContentDescription("Löschen").performScrollTo().performClick()
        eventually("gelöscht") { store.value.none { it.id == "finanzamt" } }
        undo()
        eventually("zurückgeholt") { store.value.any { it.id == "finanzamt" } }
        compose.onNodeWithContentDescription("Titel").assertDoesNotExist()
    }

    @Test
    fun `angekommen, aus der Detailansicht`() {
        home()
        compose.onNodeWithText("Paket von Oma").performClick()
        compose.onNodeWithText("Ist da").performScrollTo().performClick()
        eventually("erledigt") { find("paket").isDone }
        eventually("Meldung") { compose.onAllNodes(hasText("Da nach einem Tag")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `ein Link in der Notiz lässt sich öffnen`() {
        home(listOf(Task(id = "a", title = "Paket", note = "https://www.dhl.de/x?y=1", since = Samples.today)))
        compose.onNodeWithText("Paket").performClick()
        compose.onNodeWithText("dhl.de öffnen").assertIsDisplayed()
    }

    @Test
    fun `Erledigtes aufklappen und wieder öffnen`() {
        home(Samples.tasks.filter { it.section != Section.SPAETER })
        compose.onNodeWithText("Brot kaufen").assertDoesNotExist()
        compose.onNodeWithText("Erledigt").performScrollTo().performClick()
        compose.waitForIdle()
        tick("Brot kaufen").performScrollTo().performClick()
        eventually("wieder offen") { !find("brot").isDone }
        assertEquals("Brot kaufen", store.value.filter { !it.isDone }.minBy { it.rank }.title)
    }

    @Test
    fun `nach einer längeren Pause steht das Wichtigste wieder oben`() {
        home(Samples.tasks + List(40) { Task(id = "v$it", title = "Eintrag $it", since = Samples.today) })
        compose.onNodeWithText("Zählerstand ablesen").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(30)

        fun comeBackAfter(pause: Duration) {
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            ShadowSystemClock.advanceBy(pause)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            compose.waitForIdle()
        }
        comeBackAfter(Duration.ofMinutes(2))
        compose.onNodeWithText("Zählerstand ablesen").assertDoesNotExist()
        comeBackAfter(Duration.ofMinutes(20))
        compose.onNodeWithText("Zählerstand ablesen").assertIsDisplayed()
    }

    @Test
    fun `der Rand unten hat die Farbe des Bogens dahinter`() {
        home(emptyList())
        compose.waitForIdle()
        runBlocking { store.update { List(30) { Task("t$it", "Eintrag $it", since = Samples.today) } } }
        eventually("viele Einträge") { compose.onAllNodes(hasText("Eintrag", substring = true)).fetchSemanticsNodes().size > 5 }
        compose.mainClock.advanceTimeBy(2_000)
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        assertEquals(Color(0xFFFFD54A), pixels[8, pixels.height - 8])
    }
}
