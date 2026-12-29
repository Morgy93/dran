package de.morgy93.dran

import de.morgy93.dran.data.Repeat
import de.morgy93.dran.data.RepeatUnit
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Stored
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.add
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class StoredTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val today = LocalDate.of(2026, 12, 29)
    private val file by lazy { File(folder.root, "aufgaben.json") }

    private fun open() = Stored(file, ListSerializer(Task.serializer()), emptyList(), CoroutineScope(Dispatchers.IO))
    private fun stored() = runBlocking { open().ready() }

    private val full = Task(
        id = "abc",
        title = "Erstattung „Zalando“ 49,90 €",
        note = "Nr. 123\nzweite Zeile",
        section = Section.WARTEN,
        date = today.plusDays(3),
        time = LocalTime.of(9, 30),
        repeat = Repeat(2, RepeatUnit.WEEK, today),
        since = today.minusDays(4),
        rank = -3,
        placed = true,
        reminded = true,
        snoozed = LocalDateTime.of(2026, 12, 30, 7, 15),
        doneAt = LocalDateTime.of(2026, 12, 29, 14, 3, 7),
    )

    @Test
    fun `alles übersteht Speichern und Laden`() = runBlocking {
        open().update { listOf(full) }
        assertEquals(listOf(full), stored())
    }

    @Test
    fun `gleichzeitige Änderungen gehen nicht verloren`() = runBlocking {
        val store = open()
        withContext(Dispatchers.Default) {
            repeat(200) { n -> launch { store.update { it.add(Task(id = "$n", title = "$n", since = today)) } } }
        }
        assertEquals(200, stored().map { it.id }.toSet().size)
        assertEquals(200, stored().map { it.rank }.toSet().size)
    }

    @Test
    fun `ein abgebrochener Auftrag wird trotzdem gespeichert`() = runBlocking {
        val store = open()
        // Der Abbruch kommt genau zwischen Ändern und Speichern.
        launch { store.update { cancel(); listOf(full) } }.join()
        assertEquals(listOf(full), store.value)
        assertEquals(listOf(full), stored())
    }

    @Test
    fun `eine kaputte Datei fällt auf die vorige zurück und bleibt als Kopie liegen`() = runBlocking {
        val store = open()
        store.update { listOf(full) }
        store.update { it.add(Task(id = "neu", title = "neu", since = today)) }
        file.writeText("[{\"id\"")
        assertEquals(listOf(full), stored())
        assertTrue(File(file.path + ".defekt").exists())
    }

    @Test
    fun `geht das Handy mitten im Tauschen aus, gilt der neue Stand`() = runBlocking {
        val store = open()
        store.update { listOf(full) }
        store.update { it.add(Task(id = "neu", title = "neu", since = today)) }
        // So liegt es da, wenn der letzte Schritt fehlt: neuer Stand fertig, alter schon beiseite.
        file.renameTo(File(file.path + ".neu"))
        assertEquals(setOf("abc", "neu"), stored().map { it.id }.toSet())
    }

    @Test
    fun `unbekannte Felder einer neueren Version stören nicht`() {
        file.writeText("""[{"id":"a","title":"A","since":"2026-12-29","farbe":"rot"}]""")
        assertEquals("A", stored().single().title)
    }

    @Test
    fun `ohne Datei ist die Liste leer`() = assertEquals(emptyList<Task>(), stored())
}
