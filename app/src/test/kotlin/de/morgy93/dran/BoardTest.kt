package de.morgy93.dran

import de.morgy93.dran.data.Repeat
import de.morgy93.dran.data.RepeatUnit
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.add
import de.morgy93.dran.data.armed
import de.morgy93.dran.data.arrange
import de.morgy93.dran.data.complete
import de.morgy93.dran.data.edit
import de.morgy93.dran.data.movedTo
import de.morgy93.dran.data.postponedTo
import de.morgy93.dran.data.remove
import de.morgy93.dran.data.reopen
import de.morgy93.dran.data.revert
import de.morgy93.dran.data.toBoard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class BoardTest {
    private val now = LocalDateTime.of(2026, 12, 29, 14, 0)
    private val today: LocalDate = now.toLocalDate()
    private val nine = LocalTime.of(9, 0)

    private fun task(
        id: String,
        section: Section = Section.DRAN,
        date: LocalDate? = null,
        time: LocalTime? = null,
        since: LocalDate = today,
        rank: Long = 0,
        repeat: Repeat? = null,
    ) = Task(id = id, title = id, section = section, date = date, time = time, since = since, rank = rank, repeat = repeat)

    private fun List<Task>.ids() = map { it.id }

    @Test
    fun `fällige Einträge stehen oben unter Dran, egal woher sie kommen`() {
        val board = listOf(
            task("offen", rank = 5),
            task("neu", rank = 1),
            task("heute", Section.SPAETER, today),
            task("überfällig", Section.SPAETER, today.minusDays(2)),
            task("nachhaken", Section.WARTEN, today, LocalTime.of(8, 0)),
            task("morgen", Section.SPAETER, today.plusDays(1)),
        ).toBoard(today)
        assertEquals(listOf("überfällig", "heute", "nachhaken", "neu", "offen"), board.dran.ids())
        assertEquals(listOf("morgen"), board.spaeter.ids())
        assertEquals(emptyList<String>(), board.warten.ids())
    }

    @Test
    fun `am längsten Wartendes steht oben, Später zuerst nach Datum`() {
        val board = listOf(
            task("kurz", Section.WARTEN, since = today.minusDays(2)),
            task("lang", Section.WARTEN, since = today.minusDays(40)),
            task("irgendwann", Section.SPAETER, rank = -9),
            task("März", Section.SPAETER, LocalDate.of(2027, 3, 1)),
            task("Januar", Section.SPAETER, LocalDate.of(2027, 1, 5)),
        ).toBoard(today)
        assertEquals(listOf("lang", "kurz"), board.warten.ids())
        assertEquals(listOf("Januar", "März", "irgendwann"), board.spaeter.ids())
    }

    @Test
    fun `Neues kommt nach oben`() {
        val list = listOf(task("a", rank = 3), task("b", rank = -2)).add(task("c")).add(task("d"))
        assertEquals(listOf("d", "c", "b", "a"), list.toBoard(today).dran.ids())
    }

    @Test
    fun `Abhaken und zurücknehmen`() {
        val before = listOf(task("a"), task("b"))
        val after = before.complete("a", now)
        assertEquals(listOf("a"), after.toBoard(today).done.ids())
        assertEquals(before, after.revert(before, after))
        assertEquals(after, after.complete("a", now.plusHours(1)))

        // Was zwischendurch dazukam, bleibt beim Zurücknehmen erhalten.
        val later = after.add(task("c"))
        assertEquals(setOf("a", "b", "c"), later.revert(before, after).toBoard(today).dran.ids().toSet())

        val removed = before.remove("a")
        assertEquals(before.toSet(), removed.revert(before, removed).toSet())
        assertFalse(after.reopen("a").first { it.id == "a" }.isDone)
    }

    @Test
    fun `Wiederkehrendes rückt weiter und hinterlässt einen Vermerk`() {
        val thursday = LocalDate.of(2026, 12, 24)
        val before = listOf(task("müll", date = thursday, repeat = Repeat(1, RepeatUnit.WEEK, thursday)))
        val after = before.complete("müll", now)
        val board = after.toBoard(today)
        assertEquals(LocalDate.of(2026, 12, 31), board.spaeter.single().date)
        assertEquals("müll", board.spaeter.single().id)
        assertEquals("müll", board.done.single().title)
        assertNull(board.done.single().repeat)
        assertEquals(before, after.revert(before, after))
    }

    @Test
    fun `der 31 bleibt der 31`() {
        val monthly = Repeat(1, RepeatUnit.MONTH, LocalDate.of(2027, 1, 31))
        val dates = generateSequence(LocalDate.of(2027, 1, 31)) { monthly.after(it) }.take(4).toList()
        assertEquals(listOf("2027-01-31", "2027-02-28", "2027-03-31", "2027-04-30"), dates.map { it.toString() })
        val leap = Repeat(1, RepeatUnit.YEAR, LocalDate.of(2028, 2, 29))
        assertEquals("2029-02-28", leap.after(LocalDate.of(2028, 2, 29)).toString())
        assertEquals("2032-02-29", leap.after(LocalDate.of(2031, 3, 1)).toString())
        assertEquals("2027-01-31", monthly.after(LocalDate.of(2026, 5, 1)).toString())
    }

    @Test
    fun `in einen anderen Abschnitt legen`() {
        val due = task("a", Section.SPAETER, today)
        assertNull(due.movedTo(Section.SPAETER, today).date)
        assertEquals(Section.SPAETER, due.movedTo(Section.SPAETER, today).place(today))
        assertEquals(due, due.movedTo(Section.DRAN, today))

        val friday = task("b", Section.SPAETER, today.plusDays(3), since = today.minusDays(9))
        assertEquals(Section.DRAN, friday.movedTo(Section.DRAN, today).place(today))
        assertEquals(friday.date, friday.movedTo(Section.DRAN, today).date)
        assertEquals(today, friday.movedTo(Section.WARTEN, today).since)
    }

    @Test
    fun `verschieben`() {
        val open = task("a")
        assertEquals(Section.SPAETER, open.postponedTo(today.plusDays(1), null, today).place(today))
        assertEquals(Section.DRAN, open.postponedTo(today, LocalTime.of(18, 0), today).place(today))
        val waiting = task("b", Section.WARTEN, today)
        assertEquals(Section.WARTEN, waiting.postponedTo(today.plusWeeks(1), null, today).place(today))
        assertEquals(Section.DRAN, task("c", Section.SPAETER, today).postponedTo(null, null, today).section)
    }

    @Test
    fun `Reihenfolge nach dem Ziehen`() {
        val list = listOf(task("a", rank = 1), task("b", rank = 2), task("heute", Section.SPAETER, today))
        val moved = list.arrange("heute", Section.DRAN, listOf("a", "heute", "b"), today)
        assertEquals(listOf("a", "heute", "b"), moved.toBoard(today).dran.ids())
        val across = moved.arrange("a", Section.WARTEN, listOf("a"), today)
        assertEquals(listOf("a"), across.toBoard(today).warten.ids())
        assertEquals(listOf("heute", "b"), across.toBoard(today).dran.ids())
    }

    @Test
    fun `erinnert wird nur an Termine, die noch kommen`() {
        fun List<Task>.arm(before: List<Task> = emptyList()) = armed(before, now, nine)
        val list = listOf(
            task("heute", date = today),
            task("morgen", date = today.plusDays(1)),
            task("abends", date = today, time = LocalTime.of(18, 0)),
            task("ohne"),
        ).arm()
        assertEquals(
            listOf(null, today.plusDays(1).atTime(9, 0), today.atTime(18, 0), null),
            list.map { it.remindAt(nine) },
        )

        // Ein anderer Titel ändert nichts, ein anderer Termin stellt neu.
        val reminded = list.edit("abends") { it.copy(reminded = true) }
        assertTrue(reminded.edit("abends") { it.copy(title = "neu") }.arm(reminded).first { it.id == "abends" }.reminded)
        val moved = reminded.edit("abends") { it.copy(time = LocalTime.of(20, 0)) }.arm(reminded)
        assertEquals(today.atTime(20, 0), moved.first { it.id == "abends" }.remindAt(nine))

        val snoozed = list.edit("abends") { it.copy(snoozed = today.atTime(19, 0)) }.arm(list)
        assertEquals(today.atTime(19, 0), snoozed.first { it.id == "abends" }.remindAt(nine))
        assertNull(snoozed.complete("abends", now).first { it.id == "abends" }.remindAt(nine))
    }
}
