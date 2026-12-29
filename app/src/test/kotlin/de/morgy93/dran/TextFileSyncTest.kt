package de.morgy93.dran

import de.morgy93.dran.data.Stored
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.add
import de.morgy93.dran.data.complete
import de.morgy93.dran.sync.SyncState
import de.morgy93.dran.sync.TextFile
import de.morgy93.dran.sync.TextFileSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class TextFileSyncTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO)

    /** Die Datei beim Anbieter, wie kDrive sie hält. */
    private class Cloud : TextFile {
        var text = ""
        var writes = 0
        var broken = false
        override fun read() = text
        override fun write(text: String) {
            if (broken) throw IOException("offline")
            this.text = text
            writes++
        }
    }

    private inner class Phone(name: String) {
        val tasks = Stored(File(folder.root, "$name.json"), ListSerializer(Task.serializer()), emptyList(), scope)
        val sync = TextFileSync(tasks, Stored(File(folder.root, "$name-abgleich.json"), SyncState.serializer(), SyncState(), scope)) { Samples.now }
        fun titles() = tasks.value.filter { !it.isDone }.map { it.title }.sorted()
    }

    private fun task(title: String) = Task(id = title, title = title, since = Samples.today)

    @Test
    fun `hin und her`() = runBlocking {
        val cloud = Cloud()
        val phone = Phone("a")
        phone.tasks.update { listOf(task("Milch"), task("Brot")) }
        phone.sync.run(cloud)
        assertTrue(cloud.text.contains("Nr. 1") && cloud.text.contains("[ ] Milch"))

        // Nichts geändert, also auch nichts geschrieben.
        phone.sync.run(cloud)
        assertEquals(1, cloud.writes)

        cloud.text = cloud.text.replace("DRAN\n", "DRAN\nKäse\n").replace("[ ] Brot", "[x] Brot")
        phone.sync.run(cloud)
        assertEquals(listOf("Käse", "Milch"), phone.titles())
        assertTrue(cloud.text.contains("Nr. 2") && cloud.text.contains("[ ] Käse") && cloud.text.contains("ERLEDIGT"))
        phone.sync.run(cloud)
        assertEquals(2, cloud.writes)
    }

    @Test
    fun `im Browser ist noch ein alter Stand offen`() = runBlocking {
        val cloud = Cloud()
        val phone = Phone("a")
        phone.tasks.update { listOf(task("Milch"), task("Brot"), task("Wein")) }
        phone.sync.run(cloud)
        val browser = cloud.text

        phone.tasks.update { it.add(task("Handy")).complete("Wein", Samples.now) }
        phone.sync.run(cloud)

        // Der Browser speichert seinen alten Stand samt einer neuen Zeile, erst halb, dann ganz.
        cloud.text = browser.replace("DRAN\n", "DRAN\nKä\n")
        phone.sync.run(cloud)
        cloud.text = browser.replace("DRAN\n", "DRAN\nKäse holen\n")
        phone.sync.run(cloud)
        assertEquals(listOf("Brot", "Handy", "Käse holen", "Milch"), phone.titles())
        assertFalse(cloud.text.contains("[ ] Wein"))
        assertTrue(cloud.text.contains("[ ] Handy"))
    }

    @Test
    fun `ein abgebrochenes Schreiben übernimmt nichts doppelt`() = runBlocking {
        val cloud = Cloud()
        val phone = Phone("a")
        phone.tasks.update { listOf(task("Milch")) }
        phone.sync.run(cloud)
        cloud.text = cloud.text.replace("DRAN\n", "DRAN\nKäse\n")
        cloud.broken = true
        runCatching { phone.sync.run(cloud) }
        cloud.broken = false
        phone.sync.run(cloud)
        assertEquals(listOf("Käse", "Milch"), phone.titles())
        assertTrue(cloud.text.contains("Nr. 3"))
    }

    @Test
    fun `neues Handy an der alten Datei`() = runBlocking {
        val cloud = Cloud()
        val old = Phone("a")
        old.tasks.update { Samples.tasks }
        old.sync.run(cloud)
        val written = cloud.text
        val new = Phone("b")
        new.sync.run(cloud)
        assertEquals(old.titles(), new.titles())
        assertEquals("Ohne Änderung bleibt die Datei, wie sie ist", written, cloud.text)
    }

    @Test
    fun `eine geleerte Datei wird neu geschrieben`() = runBlocking {
        val cloud = Cloud()
        val phone = Phone("a")
        phone.tasks.update { listOf(task("Milch")) }
        phone.sync.run(cloud)
        cloud.text = ""
        phone.sync.run(cloud)
        assertEquals(listOf("Milch"), phone.titles())
        assertTrue(cloud.text.contains("[ ] Milch"))
    }
}
