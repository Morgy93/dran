package de.morgy93.dran

import de.morgy93.dran.data.Repeat
import de.morgy93.dran.data.RepeatUnit
import de.morgy93.dran.data.Span
import de.morgy93.dran.data.afterText
import de.morgy93.dran.data.clock
import de.morgy93.dran.data.headline
import de.morgy93.dran.data.near
import de.morgy93.dran.data.sinceText
import de.morgy93.dran.data.spanTo
import de.morgy93.dran.data.text
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class DateTextTest {
    private val today = LocalDate.of(2026, 12, 29)

    @Test
    fun `nahe Tage beim Namen, ferne mit Datum`() {
        assertEquals("Dienstag, 29. Dezember", today.headline())
        assertEquals("heute", today.near(today))
        assertEquals("gestern", today.minusDays(1).near(today))
        assertEquals("übermorgen", today.plusDays(2).near(today))
        assertEquals("Freitag", today.plusDays(3).near(today))
        assertEquals("Di, 5. Jan.", today.plusDays(7).near(today))
        assertEquals("So, 20. Dez.", LocalDate.of(2026, 12, 20).near(today))
        assertEquals("1. März 2028", LocalDate.of(2028, 3, 1).near(today))
        assertEquals("7:05", LocalTime.of(7, 5).clock())
    }

    @Test
    fun `Wartezeit`() {
        fun since(days: Long) = today.minusDays(days)
        assertEquals("seit heute", today.sinceText(today))
        assertEquals("seit gestern", since(1).sinceText(today))
        assertEquals("seit 12 Tagen", since(12).sinceText(today))
        assertEquals("nach einem Tag", since(1).afterText(today))
        assertEquals("nach 12 Tagen", since(12).afterText(today))
        assertEquals("noch am selben Tag", today.afterText(today))
        assertEquals(Span(1, "Tag"), since(1).spanTo(today))
        assertEquals(Span(99, "Tage"), since(99).spanTo(today))
        assertEquals("seit 6 Monaten", LocalDate.of(2026, 6, 10).sinceText(today))
        assertEquals("nach 2 Jahren", LocalDate.of(2024, 6, 10).afterText(today))
        // Ein Datum in der Zukunft darf nichts durcheinanderbringen.
        assertEquals("seit heute", today.plusDays(3).sinceText(today))
    }

    @Test
    fun `Wiederholung in Worten`() {
        assertEquals("jeden Dienstag", Repeat(1, RepeatUnit.WEEK, today).text())
        assertEquals("alle 2 Wochen", Repeat(2, RepeatUnit.WEEK, today).text())
        assertEquals("täglich", Repeat(1, RepeatUnit.DAY, today).text())
        assertEquals("alle 3 Monate", Repeat(3, RepeatUnit.MONTH, today).text())
        assertEquals("jährlich", Repeat(1, RepeatUnit.YEAR, today).text())
    }
}
