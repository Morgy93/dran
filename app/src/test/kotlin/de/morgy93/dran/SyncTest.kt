package de.morgy93.dran

import de.morgy93.dran.data.Repeat
import de.morgy93.dran.data.RepeatUnit
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.add
import de.morgy93.dran.data.edit
import de.morgy93.dran.data.remove
import de.morgy93.dran.data.shortName
import de.morgy93.dran.data.toBoard
import de.morgy93.dran.sync.FileLine
import de.morgy93.dran.sync.mergeFile
import de.morgy93.dran.sync.parseFile
import de.morgy93.dran.sync.render
import de.morgy93.dran.sync.toFileLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import kotlin.random.Random

class SyncTest {
    private val now = Samples.now
    private val today = Samples.today
    private val tasks = Samples.tasks
    private val base = tasks.toFileLines(today)
    private val text = render(base, 7, now)

    /** Ändert den Dateitext und liefert die Liste danach. */
    private fun after(list: List<Task> = tasks, from: List<FileLine>? = base, change: (String) -> String): List<Task> {
        val edited = change(text)
        assertTrue("Die Änderung hat nichts getroffen", edited != text)
        return mergeFile(list, from, parseFile(edited), now).first
    }

    private fun List<Task>.titled(title: String) = single { it.title == title }

    @Test
    fun `die Datei ist lesbar`() = assertEquals(
        """
        Dran · Stand 29.12.2026, 14:00 · Nr. 7

        Du kannst hier mitschreiben: Neue Zeile = neuer Eintrag. [x] = erledigt. Gelöschte Zeilen landen unter „Erledigt“.

        DRAN
        [ ] Zählerstand ablesen (Mo 28.12.2026)
        [ ] Rücksendung zur Post bringen (Di 29.12.2026 17:30)
        [ ] Geschenk für Mama überlegen
            Buch oder Theaterkarten?
        [ ] Rechnung Zahnarzt überweisen (bis Fr 1.1.2027)

        WARTEN
        [ ] Bescheid vom Finanzamt (seit 22.11.2026)
        [ ] Erstattung Zalando 49,90 € (seit 17.12.2026, nachhaken Fr 8.1.2027)
        [ ] Paket von Oma (seit 28.12.2026)

        SPÄTER
        [ ] Papiertonne rausstellen (Mi 30.12.2026 19:00, alle 2 Wochen)
        [ ] TÜV-Termin machen (Mo 1.3.2027)
        [ ] Keller aufräumen

        ERLEDIGT
        [x] Neue Brille (29.12.2026)
        [x] Brot kaufen (28.12.2026)

        """.trimIndent(),
        text,
    )

    @Test
    fun `unverändert gelesen ändert sich nichts`() {
        val file = parseFile(text)
        assertEquals(7, file.number)
        assertTrue(file.complete)
        assertEquals(base, mergeFile(tasks, base, file, now).second)
        assertEquals(tasks, mergeFile(tasks, base, file, now).first)
        val windows = parseFile("\uFEFF" + text.replace("\n", "\r\n"))
        assertEquals(tasks, mergeFile(tasks, base, windows, now).first)
    }

    @Test
    fun `neue Zeilen werden gelesen wie getippt`() {
        val list = after { it.replace("DRAN\n", "DRAN\nMilch kaufen\n- Zahnarzt am 15.1. um 9 Uhr\nWarte auf Rückruf\n").replace("WARTEN\n", "WARTEN\nGutschrift Bahn\n") }
        assertEquals(tasks.size + 4, list.size)
        assertEquals(Section.DRAN, list.titled("Milch kaufen").section)
        assertEquals(LocalDate.of(2027, 1, 15), list.titled("Zahnarzt").date)
        assertEquals(LocalTime.of(9, 0), list.titled("Zahnarzt").time)
        assertEquals(Section.WARTEN, list.titled("Rückruf").section)
        assertEquals(Section.WARTEN, list.titled("Gutschrift Bahn").section)
    }

    @Test
    fun `abhaken, wieder öffnen, löschen`() {
        assertTrue(after { it.replace("[ ] Paket", "[x] Paket") }.first { it.id == "paket" }.isDone)
        assertFalse(after { it.replace("[x] Brot", "[ ] Brot") }.first { it.id == "brot" }.isDone)
        assertTrue(after { it.replace("[ ] Keller aufräumen\n", "") }.first { it.id == "keller" }.isDone)
        // Eine gelöschte Wiederholung kommt nicht wieder.
        val bin = after { it.replace("[ ] Papiertonne rausstellen (Mi 30.12.2026 19:00, alle 2 Wochen)\n", "") }
        assertTrue(bin.single { it.title == "Papiertonne rausstellen" }.isDone)
        // Aus „Erledigt“ gelöscht heißt nicht, dass etwas wieder offen ist.
        assertEquals(tasks, after { it.replace("[x] Brot kaufen (28.12.2026)\n", "") })
    }

    @Test
    fun `umschreiben und verschieben behält den Eintrag`() {
        assertEquals("Geschenk für Mama kaufen", after { it.replace("Mama überlegen", "Mama kaufen") }.first { it.id == "mama" }.title)
        assertEquals("Theater!", after { it.replace("Buch oder Theaterkarten?", "Theater!") }.first { it.id == "mama" }.note)

        val moved = after { it.replace("[ ] Keller aufräumen\n", "").replace("DRAN\n", "DRAN\n[ ] Keller aufräumen\n") }
        assertEquals(Section.DRAN, moved.first { it.id == "keller" }.section)
        assertEquals(tasks.size, moved.size)

        val waiting = after { it.replace("(seit 17.12.2026, nachhaken Fr 8.1.2027)", "(seit 1.12.2026, nachhaken 15.1.2027)") }.first { it.id == "zalando" }
        assertEquals(LocalDate.of(2026, 12, 1), waiting.since)
        assertEquals(LocalDate.of(2027, 1, 15), waiting.date)
        assertEquals("Erstattung Zalando 49,90 €", waiting.title)

        val weekly = after { it.replace("(Mi 30.12.2026 19:00, alle 2 Wochen)", "(Do 31.12.2026 20:00, wöchentlich)") }.first { it.id == "muell" }
        assertEquals(RepeatUnit.WEEK, weekly.repeat?.unit)
        assertEquals(1, weekly.repeat?.every)
        assertEquals(LocalTime.of(20, 0), weekly.time)
        assertEquals(LocalDate.of(2026, 12, 31), weekly.date)
    }

    @Test
    fun `was sich am Handy getan hat, bleibt`() {
        val phone = tasks.add(Task(id = "neu", title = "Am Handy", since = today)).edit("mama") { it.copy(title = "Geschenk Mama") }.remove("tuev")
        val list = after(phone) { it.replace("[ ] Paket", "[x] Paket").replace("DRAN\n", "DRAN\nAm Rechner\n") }
        assertEquals("Geschenk Mama", list.first { it.id == "mama" }.title)
        assertTrue(list.any { it.title == "Am Handy" } && list.any { it.title == "Am Rechner" })
        assertFalse(list.any { it.id == "tuev" })
        assertTrue(list.first { it.id == "paket" }.isDone)

        // Am Rechner gelöscht, am Handy inzwischen geändert: Die Änderung gewinnt.
        val changed = tasks.edit("keller") { it.copy(title = "Keller und Dachboden") }
        assertFalse(after(changed) { it.replace("[ ] Keller aufräumen\n", "") }.first { it.id == "keller" }.isDone)
    }

    @Test
    fun `beim Tippen zwischengespeichert gibt es keine Doppelten`() {
        val first = text.replace("DRAN\n", "DRAN\nMil\n")
        val (list, seen) = mergeFile(tasks, base, parseFile(first), now)
        assertEquals("Mil", list.first { it.id == seen[0].id }.title)
        val second = text.replace("DRAN\n", "DRAN\nMilch und Brot\n")
        val (final, _) = mergeFile(list, seen, parseFile(second), now)
        assertEquals(tasks.size + 1, final.size)
        assertEquals("Milch und Brot", final.first { it.id == seen[0].id }.title)
    }

    @Test
    fun `eine leere oder fremde Datei löscht nichts`() {
        assertEquals(tasks, mergeFile(tasks, base, parseFile(""), now).first)
        assertEquals(tasks, mergeFile(tasks, base, parseFile("\n\n"), now).first)
        val foreign = mergeFile(tasks, base, parseFile("Einkaufszettel\nMilch"), now).first
        assertEquals(tasks.size + 2, foreign.size)
        assertEquals(tasks.count { it.isDone }, foreign.count { it.isDone })
    }

    @Test
    fun `auf einem neuen Handy kommt alles aus der Datei`() {
        val list = mergeFile(emptyList(), null, parseFile(text), now).first
        val old = tasks.toBoard(today)
        val new = list.toBoard(today)
        assertEquals(old.dran.map { it.title }.toSet(), new.dran.map { it.title }.toSet())
        assertEquals(old.warten.map { it.title to it.since }, new.warten.map { it.title to it.since })
        assertEquals(old.warten.map { it.date }, new.warten.map { it.date })
        assertEquals(old.spaeter.map { Triple(it.title, it.date, it.time) }, new.spaeter.map { Triple(it.title, it.date, it.time) })
        assertEquals(old.done.map { it.title }, new.done.map { it.title })
        assertEquals("Buch oder Theaterkarten?", list.titled("Geschenk für Mama überlegen").note)
        // Noch einmal verbunden kommt nichts doppelt dazu.
        assertEquals(list, mergeFile(list, null, parseFile(text), now).first)
    }

    @Test
    fun `eine Wiederholung behält ihren Termin`() {
        val bin = Task(id = "müll", title = "Müll raus", since = today, date = today, time = LocalTime.of(9, 0), repeat = Repeat(1, RepeatUnit.WEEK, today))
        val lines = listOf(bin).toFileLines(today)
        val file = render(lines, 1, now)
        assertTrue(file, "Müll raus (${today.dayOfWeek.shortName} 29.12.2026 9:00, jeden Dienstag)" in file)
        // Neues Handy
        val new = mergeFile(emptyList(), null, parseFile(file), now).first.single()
        assertEquals(bin.copy(id = new.id, rank = new.rank), new)
        // Am Rechner nur die Uhrzeit geändert
        val later = mergeFile(listOf(bin), lines, parseFile(file.replace(" 9:00, jeden", " 18:00, jeden")), now).first.single()
        assertEquals(bin.copy(time = LocalTime.of(18, 0)), later)
    }

    @Test
    fun `eine Klammer ohne Termin gehört zum Titel`() {
        val list = after { it.replace("DRAN\n", "DRAN\n[ ] Milch (laktosefrei)\n") }
        assertEquals("Milch (laktosefrei)", list.first { it.title.startsWith("Milch") }.title)
    }

    /** Tausend zufällige Listen mit unbequemen Texten: Lesen, was geschrieben wurde, ändert nie etwas. */
    @Test
    fun `Schreiben und Lesen ist verlustfrei`() {
        val random = Random(42)
        val titles = listOf(
            "Milch", "- Strich vorn", "• Punkt", "[x] Kästchen", "Warten", "DRAN", "Dran · Stand · Nr. 5", "3. Mahnung", "Party (Silvester)",
            "Anruf (heute)", "Müll (31.12.2026)", "a  b", "Ümläute & 🎉", "(nur Klammer)", "morgen um 8 Uhr", "Warte auf Godot", "x", "# Raute", "Zeile\nzwei",
        )
        val notes = listOf("", "", "eine Zeile", "zwei\n\nmit Lücke", "  eingerückt\n\tTab", "Warten", "[ ] Kästchen", "ERLEDIGT\nDran · Nr. 99")
        repeat(1000) { round ->
            val list = List(random.nextInt(12)) { n ->
                val date = if (random.nextBoolean()) today.plusDays(random.nextLong(-40, 400)) else null
                Task(
                    id = "$n",
                    title = titles.random(random),
                    note = notes.random(random),
                    section = Section.entries.random(random),
                    date = date,
                    time = if (date != null && random.nextBoolean()) LocalTime.of(random.nextInt(24), random.nextInt(60)) else null,
                    repeat = if (date != null && random.nextInt(4) == 0) Repeat(random.nextInt(1, 4), RepeatUnit.entries.random(random), date) else null,
                    since = today.minusDays(random.nextLong(0, 500)),
                    rank = random.nextLong(20),
                    doneAt = if (random.nextInt(4) == 0) now.minusHours(random.nextLong(900)) else null,
                )
            }
            val lines = list.toFileLines(today)
            val file = parseFile(render(lines, round, now))
            assertEquals(round, file.number)
            assertEquals(lines.map { it.copy(id = "") }, file.lines)
            assertEquals(list, mergeFile(list, lines, file, now).first)
        }
    }
}
