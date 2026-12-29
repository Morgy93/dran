package de.morgy93.dran

import android.app.Application
import android.app.job.JobScheduler
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import de.morgy93.dran.data.Settings
import de.morgy93.dran.data.Stored
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.add
import de.morgy93.dran.data.armed
import de.morgy93.dran.data.complete
import de.morgy93.dran.sync.SyncJob
import de.morgy93.dran.sync.SyncLink
import de.morgy93.dran.sync.SyncState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalTime

/** Wann der Abgleich mit der Textdatei angestoßen wird und dass er danach wieder zur Ruhe kommt. */
@RunWith(RobolectricTestRunner::class)
class SyncLinkTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val jobs = context.getSystemService(JobScheduler::class.java)
    private val scope = CoroutineScope(Dispatchers.IO)
    private val uri = "content://cloud/Dran.txt".toUri()

    private var text = ""
    private var writes = 0
    private var reachable = true

    /** Passiert, während die Datei gerade geschrieben wird. */
    private var meanwhile: suspend () -> Unit = {}

    private lateinit var tasks: Stored<List<Task>>
    private lateinit var settings: Stored<Settings>
    private lateinit var state: Stored<SyncState>
    private lateinit var link: SyncLink

    @Before
    fun setUp() {
        shadowOf(context.contentResolver).run {
            registerInputStreamSupplier(uri) { if (reachable) text.byteInputStream() else throw IOException("offline") }
            registerOutputStreamSupplier(uri) {
                object : ByteArrayOutputStream() {
                    override fun close() {
                        text = toString()
                        writes++
                        runBlocking { meanwhile() }
                    }
                }
            }
        }
        // Wie in der App: Jede Änderung geht noch einmal durch „armed“.
        tasks = Stored(File(folder.root, "aufgaben.json"), ListSerializer(Task.serializer()), emptyList(), scope) { before, after ->
            after.armed(before, Samples.now, LocalTime.of(9, 0))
        }
        settings = Stored(File(folder.root, "einstellungen.json"), Settings.serializer(), Settings(), scope)
        state = Stored(File(folder.root, "abgleich.json"), SyncState.serializer(), SyncState(), scope)
        link = SyncLink(context, tasks, settings, state)
        runBlocking {
            tasks.update { listOf(task("Milch"), task("Zucker")) }
            assertNull(link.connect(uri, isNew = true))
        }
    }

    private fun task(title: String) = Task(id = title, title = title, since = Samples.today)

    /** Jede Änderung geht auch an den Abgleich. */
    private suspend fun change(edit: (List<Task>) -> List<Task>) {
        tasks.update(edit)
        link.onTasksChanged(tasks.value)
    }

    private val planned get() = jobs.getPendingJob(SyncJob.SOON) != null

    /** Was Android tut, wenn der Auftrag an der Reihe ist. */
    private suspend fun runJob(): Boolean {
        assertTrue("Es sollte ein Abgleich anstehen", planned)
        jobs.cancel(SyncJob.SOON)
        return link.run()
    }

    @Test
    fun `nach dem Abgleich ist Ruhe`() = runBlocking {
        assertTrue(text, "[ ] Milch" in text)
        assertFalse("Verbinden stößt keinen weiteren Abgleich an", planned)
        link.onTasksChanged(tasks.value)
        assertFalse("Dieselbe Liste auch nicht", planned)
        link.run()
        assertFalse("Ein Abgleich ohne Änderung auch nicht", planned)
        assertEquals(1, writes)
    }

    @Test
    fun `eine Änderung landet in der Datei`() = runBlocking {
        change { it.add(task("Brot")) }
        assertTrue("Android soll den Auftrag nicht aufschieben", jobs.getPendingJob(SyncJob.SOON)!!.isExpedited)
        assertTrue(runJob())
        assertTrue(text, "[ ] Brot" in text)
        assertFalse(planned)
        assertEquals(2, writes)
    }

    @Test
    fun `ohne Kontingent für dringende Aufträge geht es als gewöhnlicher`() = runBlocking {
        shadowOf(jobs).failExpeditedJob(true)
        change { it.add(task("Brot")) }
        assertTrue(runJob())
        assertTrue(text, "[ ] Brot" in text)
    }

    @Test
    fun `eine Änderung vom Rechner stößt nichts Weiteres an`() = runBlocking {
        text = text.replace("DRAN\n", "DRAN\nKäse\n")
        link.run()
        assertEquals(setOf("Käse", "Milch", "Zucker"), tasks.value.map { it.title }.toSet())
        link.onTasksChanged(tasks.value)
        assertFalse(planned)
    }

    @Test
    fun `was währenddessen dazukommt, geht gleich mit`() = runBlocking {
        change { it.add(task("Brot")) }
        meanwhile = {
            meanwhile = {}
            change { it.add(task("Käse")) }
        }
        assertTrue(runJob())
        assertTrue(text, "[ ] Brot" in text && "[ ] Käse" in text)
        assertFalse("Ein laufender Auftrag darf sich nicht selbst ersetzen", planned)
    }

    @Test
    fun `nach einem Neustart der App zählt, was zuletzt in der Datei stand`() = runBlocking {
        link = SyncLink(context, tasks, settings, state)
        link.onTasksChanged(tasks.value)
        assertFalse(planned)

        tasks.update { it.complete("Milch", Samples.now) }
        link = SyncLink(context, tasks, settings, state)
        link.onTasksChanged(tasks.value)
        assertTrue(runJob())
        assertTrue(text, "[x] Milch" in text)
    }

    @Test
    fun `ohne Netz wird es später nachgeholt`() = runBlocking {
        reachable = false
        change { it.add(task("Brot")) }
        assertFalse("Den Auftrag wiederholt Android von selbst", runJob())
        assertFalse(planned)
        assertNotNull(state.value.problem)

        // Beim Öffnen der App gibt es keinen Auftrag, den Android wiederholen könnte.
        state.update { it.copy(lastSync = null) }
        link.refresh()
        reachable = true
        assertTrue(runJob())
        assertTrue(text, "[ ] Brot" in text)
        assertNull(state.value.problem)
    }
}

/** Dasselbe von außen: Was jemand in der App ändert, wird ein einziger Auftrag. */
@RunWith(RobolectricTestRunner::class)
@Config(application = DranApp::class)
class SyncInAppTest {
    private val app = ApplicationProvider.getApplicationContext<DranApp>()
    private val jobs = app.getSystemService(JobScheduler::class.java)

    @Test
    fun `Änderungen kurz hintereinander sind ein Abgleich`(): Unit = runBlocking {
        val uri = "content://cloud/Dran.txt".toUri()
        var text = ""
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { text.byteInputStream() }
        shadowOf(app.contentResolver).registerOutputStreamSupplier(uri) {
            object : ByteArrayOutputStream() {
                override fun close() { text = toString() }
            }
        }
        assertNull(app.sync.connect(uri, isNew = true))

        listOf("Milch", "Brot", "Käse").forEach { title ->
            app.tasks.update { it.add(Task(id = title, title = title, since = Samples.today)) }
            delay(100)
            assertNull("Erst abwarten, ob noch etwas kommt", jobs.getPendingJob(SyncJob.SOON))
        }
        withTimeout(10_000) { while (jobs.getPendingJob(SyncJob.SOON) == null) delay(50) }
        app.sync.run()
        assertTrue(text, listOf("Milch", "Brot", "Käse").all { "[ ] $it" in text })
    }
}
