package de.morgy93.dran

import de.morgy93.dran.data.Section
import de.morgy93.dran.input.Draft
import de.morgy93.dran.input.Schedule
import de.morgy93.dran.input.splitLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class DraftTest {
    private val now = LocalDateTime.of(2026, 12, 29, 14, 0)
    private val today = now.toLocalDate()

    @Test
    fun `von Hand Gewähltes geht vor`() {
        val waiting = Draft("Warte auf Godot lesen")
        assertEquals(Section.WARTEN, waiting.read(now).section)
        assertEquals("Godot lesen", waiting.read(now).title)
        assertEquals("Warte auf Godot lesen", waiting.copy(chosenSection = Section.DRAN).read(now).title)
        assertEquals("Rücksendung", Draft("Warte auf Rücksendung", Section.WARTEN).read(now).title)
        assertEquals(Section.WARTEN, Draft("Paket", Section.WARTEN).read(now).section)

        val friday = Draft("Zahnarzt am Freitag")
        assertEquals(Section.SPAETER, friday.read(now).section)
        assertEquals(Section.DRAN, friday.copy(chosenSection = Section.DRAN).read(now).section)
        val chosen = friday.copy(chosenSchedule = Schedule(today)).read(now)
        assertEquals(Section.DRAN, chosen.section)
        assertEquals(today, chosen.schedule.date)
        assertEquals("Zahnarzt", chosen.title)
    }

    @Test
    fun `ein abgewählter Termin wird wieder Text`() {
        val draft = Draft("Show heute Abend schauen").withoutSchedule(now)
        assertEquals("Show heute Abend schauen", draft.read(now).title)
        assertNull(draft.read(now).schedule.date)
        assertNull(Draft("Paket", chosenSchedule = Schedule(today)).withoutSchedule(now).read(now).schedule.date)
        for (text in listOf("Zahnarzt Freitag, den 15.1. um 9 Uhr", "Handwerker von 8 bis 12 Uhr", "Miete jeden Monat zum 1.")) {
            val plain = Draft(text).withoutSchedule(now).read(now)
            assertEquals(Schedule(), plain.schedule)
            assertEquals(text, plain.title)
        }
    }

    @Test
    fun `mehrere Zeilen werden mehrere Einträge`() {
        val tasks = Draft("Milch\n\nWarte auf Paket\n  Zahnarzt am 15.1.  ").tasks(now)
        assertEquals(listOf("Milch", "Paket", "Zahnarzt"), tasks.map { it.title })
        assertEquals(listOf(Section.DRAN, Section.WARTEN, Section.SPAETER), tasks.map { it.section })
        assertEquals(LocalDate.of(2027, 1, 15), tasks[2].date)
        assertEquals(listOf(Section.WARTEN), Draft("A\nB", Section.WARTEN).tasks(now).map { it.section }.distinct())
        assertEquals(0, Draft("  \n ").tasks(now).size)
    }

    @Test
    fun `Aufzählungszeichen fallen weg`() {
        assertEquals(listOf("Brot", "Käse", "Wein", "Obst"), splitLines("- Brot\n• Käse\n◯ Wein\n- [ ] Obst"))
        assertEquals(listOf("Eins", "Zwei"), splitLines("1. Eins\n2) Zwei"))
        assertEquals(listOf("3. Mahnung prüfen"), splitLines("3. Mahnung prüfen"))
        assertEquals(listOf("Einkauf", "Brot"), splitLines("Einkauf\n○ Brot\nGesendet von Microsoft To Do\nhttps://to-do.live.com/abc"))
    }
}
