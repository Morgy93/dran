package de.morgy93.dran

import de.morgy93.dran.data.Figure
import de.morgy93.dran.data.Repeat
import de.morgy93.dran.data.RepeatUnit
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.details
import de.morgy93.dran.data.figure
import de.morgy93.dran.input.scheduleOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Was neben und unter einem Eintrag steht. Heute ist Dienstag, der 29. Dezember 2026. */
class DescribeTest {
    private val today = Samples.today

    private fun task(section: Section, day: LocalDate? = null, time: String? = null, since: LocalDate = today, repeat: Repeat? = null) =
        Task(title = "x", section = section, date = day, time = time?.let(LocalTime::parse), since = since, repeat = repeat)

    private fun Task.shown(): String {
        val place = if (isDone) null else place(today)
        return listOfNotNull(figure(place, today)?.run { listOfNotNull(number, unit).joinToString(" ") }, details(place, today).text.ifEmpty { null }).joinToString(" | ")
    }

    @Test
    fun `unter Dran`() {
        assertEquals("", task(Section.DRAN).shown())
        assertEquals("heute", task(Section.SPAETER, today).shown())
        assertEquals("17:30", task(Section.DRAN, today, "17:30").shown())
        assertEquals("seit gestern", task(Section.DRAN, today.minusDays(1)).shown())
        assertTrue(task(Section.DRAN, today.minusDays(1)).details(Section.DRAN, today).overdue)
        // Eine Frist steht schon vorher da.
        assertEquals("30 Dez. | bis morgen", task(Section.DRAN, today.plusDays(1)).shown())
        assertEquals("1 Jan. | bis Freitag", task(Section.DRAN, today.plusDays(3)).shown())
        assertEquals("10 Jan. | noch 12 Tage", task(Section.DRAN, today.plusDays(12)).shown())
        assertEquals("2 Feb. | noch 5 Wochen, 8:00", task(Section.DRAN, today.plusDays(35), "08:00").shown())
        assertEquals("29 Juni | noch 6 Monate", task(Section.DRAN, today.plusMonths(6)).shown())
    }

    @Test
    fun `unter Warten`() {
        assertEquals("0 Tage", task(Section.WARTEN).shown())
        assertEquals("1 Tag", task(Section.WARTEN, since = today.minusDays(1)).shown())
        assertEquals("12 Tage | nachhaken am Freitag", task(Section.WARTEN, today.plusDays(3), since = today.minusDays(12)).shown())
        assertEquals("12 Tage | nachhaken morgen, 9:00", task(Section.WARTEN, today.plusDays(1), "09:00", today.minusDays(12)).shown())
        assertEquals("12 Tage | nachhaken", task(Section.WARTEN, today, since = today.minusDays(12)).shown())
        assertEquals("5 Monate", task(Section.WARTEN, since = today.minusMonths(5)).shown())
    }

    @Test
    fun `unter Später und Erledigt`() {
        assertEquals("30 Dez. | morgen, 19:00", task(Section.SPAETER, today.plusDays(1), "19:00").shown())
        assertEquals("1 März | in 2 Monaten", task(Section.SPAETER, LocalDate.of(2027, 3, 1)).shown())
        assertEquals("12 Jan. | in 2 Wochen", task(Section.SPAETER, today.plusWeeks(2)).shown())
        val weekly = Repeat(1, RepeatUnit.WEEK, today.plusDays(1))
        assertEquals("30 Dez. | jeden Mittwoch, 19:00", task(Section.SPAETER, today.plusDays(1), "19:00", repeat = weekly).shown())
        assertEquals("heute | jeden Mittwoch", task(Section.SPAETER, today, repeat = weekly).shown().replace(" · ", " | "))
        val arrived = task(Section.WARTEN, since = today.minusDays(9)).copy(doneAt = Samples.now.minusDays(1))
        assertEquals("gestern · da nach 8 Tagen", arrived.shown())
        assertEquals(null, arrived.figure(null, today) as Figure?)
    }

    @Test
    fun `Vorschläge für Termine`() {
        fun labels(now: LocalDateTime, waiting: Boolean = false) = scheduleOptions(now, waiting).map { it.label }
        assertEquals(listOf("Heute Abend", "Morgen", "Wochenende", "Nächste Woche", "In zwei Wochen", "In einem Monat"), labels(Samples.now))
        assertEquals("Morgen", labels(today.atTime(18, 45)).first())
        // Freitag und Sonntag: Was morgen ohnehin wäre, steht nicht doppelt da.
        assertEquals(listOf("Morgen", "Nächste Woche", "In zwei Wochen", "In einem Monat"), labels(LocalDate.of(2027, 1, 1).atTime(20, 0)))
        assertEquals(listOf("Morgen", "In zwei Wochen", "In einem Monat"), labels(LocalDate.of(2027, 1, 3).atTime(20, 0)))
        assertEquals(listOf("Morgen", "In drei Tagen", "In einer Woche", "In zwei Wochen", "In einem Monat"), labels(Samples.now, waiting = true))
        assertTrue(scheduleOptions(Samples.now, false).all { it.schedule.date!! >= today })
    }
}
