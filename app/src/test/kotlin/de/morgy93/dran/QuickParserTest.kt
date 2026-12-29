package de.morgy93.dran

import de.morgy93.dran.data.RepeatUnit
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Section.DRAN
import de.morgy93.dran.data.Section.SPAETER
import de.morgy93.dran.data.Section.WARTEN
import de.morgy93.dran.input.Parsed
import de.morgy93.dran.input.parseQuick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class QuickParserTest {
    // Ein Dienstag, 14:00 Uhr
    private val now = LocalDateTime.of(2026, 12, 29, 14, 0)
    private val today = now.toLocalDate()

    private fun read(text: String) = parseQuick(text, now)

    /** [date] als Tag.Monat.Jahr oder null, [time] als HH:mm oder null. */
    private fun check(text: String, title: String, section: Section, date: String? = null, time: String? = null): Parsed {
        val parsed = read(text)
        assertEquals("Titel von „$text“", title, parsed.title)
        assertEquals("Datum von „$text“", date, parsed.date?.let { "${it.dayOfMonth}.${it.monthValue}.${it.year}" })
        assertEquals("Uhrzeit von „$text“", time, parsed.time?.toString())
        assertEquals("Abschnitt von „$text“", section, parsed.sectionOn(today))
        return parsed
    }

    @Test
    fun `einfache Einträge bleiben, wie sie sind`() {
        check("Milch kaufen", "Milch kaufen", DRAN)
        check("  Milch kaufen ", "Milch kaufen", DRAN)
        check("3. Mahnung prüfen", "3. Mahnung prüfen", DRAN)
        check("Preis um 8 Euro senken", "Preis um 8 Euro senken", DRAN)
        check("Guten Morgen sagen", "Guten Morgen sagen", DRAN)
        check("Geschenk für Freitag kaufen", "Geschenk für Freitag kaufen", DRAN)
        check("Do it yourself Regal", "Do it yourself Regal", DRAN)
        check("Sofa so lassen", "Sofa so lassen", DRAN)
        check("Wartung Auto", "Wartung Auto", DRAN)
        check("Maibaum aufstellen", "Maibaum aufstellen", DRAN)
        check("Datei Version 2.1 laden", "Datei Version 2.1 laden", DRAN)
        check("Halbe Stunde lüften", "Halbe Stunde lüften", DRAN)
    }

    @Test
    fun `warten auf wird erkannt`() {
        check("Warte auf Erstattung Zalando", "Erstattung Zalando", WARTEN)
        check("ich warte noch auf die Rücksendung", "Die Rücksendung", WARTEN)
        check("Warten auf Schreiben vom Finanzamt", "Schreiben vom Finanzamt", WARTEN)
        check("Auf Rücksendung von DHL warten", "Rücksendung von DHL", WARTEN)
        check("warte bis Freitag auf Antwort", "Antwort", WARTEN, "1.1.2027")
        check("Warte auf Erstattung, nachhaken in 2 Wochen", "Erstattung", WARTEN, "12.1.2027")
        check("Warte auf Paket, nachfragen am 5.1.", "Paket", WARTEN, "5.1.2027")
    }

    @Test
    fun `seit gilt nur bei Wartendem`() {
        assertEquals(LocalDate.of(2026, 12, 12), read("Warte auf Geld seit 12.12.").since)
        assertEquals(LocalDate.of(2026, 12, 28), read("Warte seit gestern auf Rückruf").since)
        assertEquals(LocalDate.of(2026, 12, 28), read("Warte seit Montag auf Rückruf").since)
        assertEquals(LocalDate.of(2026, 12, 8), read("Warte seit drei Wochen auf den Bescheid").since)
        assertEquals("Den Bescheid", read("Warte seit drei Wochen auf den Bescheid").title)
        assertEquals("Rückruf", read("Warte seit gestern auf Rückruf").title)
        check("Rücken tut weh seit Montag", "Rücken tut weh seit Montag", DRAN)
    }

    @Test
    fun `später und irgendwann`() {
        check("Irgendwann Keller aufräumen", "Keller aufräumen", SPAETER)
        check("Keller aufräumen irgendwann", "Keller aufräumen", SPAETER)
        check("Bei Gelegenheit Fotos sortieren", "Fotos sortieren", SPAETER)
    }

    @Test
    fun `nahe Tage`() {
        check("Müll rausbringen heute", "Müll rausbringen", DRAN, "29.12.2026")
        check("Müll rausbringen morgen", "Müll rausbringen", SPAETER, "30.12.2026")
        check("morgen früh Müll rausbringen", "Müll rausbringen", SPAETER, "30.12.2026", "08:00")
        check("Übermorgen Zahnarzt", "Zahnarzt", SPAETER, "31.12.2026")
        check("heute Abend Pizza", "Pizza", DRAN, "29.12.2026", "19:00")
        check("Einkaufen am Wochenende", "Einkaufen", SPAETER, "2.1.2027")
    }

    @Test
    fun `Wochentage`() {
        check("Zahnarzt am Freitag", "Zahnarzt", SPAETER, "1.1.2027")
        check("Zahnarzt Freitagnachmittag", "Zahnarzt", SPAETER, "1.1.2027", "15:00")
        check("Dienstag Sport", "Sport", SPAETER, "5.1.2027")
        check("nächsten Mittwoch anrufen", "Anrufen", SPAETER, "30.12.2026")
        check("übernächsten Mittwoch anrufen", "Anrufen", SPAETER, "6.1.2027")
        check("nächste Woche Donnerstag Friseur", "Friseur", SPAETER, "7.1.2027")
        check("Bericht bis Do.", "Bericht", DRAN, "31.12.2026")
        check("Treffen am Sa", "Treffen", SPAETER, "2.1.2027")
    }

    @Test
    fun `eine Frist steht schon vorher unter Dran`() {
        assertTrue(check("Rechnung zahlen bis Freitag", "Rechnung zahlen", DRAN, "1.1.2027").deadline)
        assertTrue(check("Steuer bis spätestens 31.7.", "Steuer", DRAN, "31.7.2027").deadline)
        assertTrue(check("Vertrag kündigen bis Ende März", "Vertrag kündigen", DRAN, "31.3.2027").deadline)
        assertTrue(check("Anmelden bis zum 15.", "Anmelden", DRAN, "15.1.2027").deadline)
        assertFalse(check("Vertrag ab Freitag", "Vertrag", SPAETER, "1.1.2027").deadline)
    }

    @Test
    fun `Zeitspannen`() {
        check("Reifen wechseln in 3 Monaten", "Reifen wechseln", SPAETER, "29.3.2027")
        check("In zwei Wochen Blumen", "Blumen", SPAETER, "12.1.2027")
        check("in einer Woche nachsehen", "Nachsehen", SPAETER, "5.1.2027")
        check("in ein paar Tagen melden", "Melden", SPAETER, "1.1.2027")
        check("Ofen aus in 20 Minuten", "Ofen aus", DRAN, "29.12.2026", "14:20")
        check("in einer halben Stunde Wäsche", "Wäsche", DRAN, "29.12.2026", "14:30")
        check("in 12 Stunden Tablette", "Tablette", SPAETER, "30.12.2026", "02:00")
    }

    @Test
    fun `Datumsangaben`() {
        check("Zahnarzt 15.1.", "Zahnarzt", SPAETER, "15.1.2027")
        check("Zahnarzt am 15.01.2028", "Zahnarzt", SPAETER, "15.1.2028")
        check("Zahnarzt 15.1.28 um 9 Uhr", "Zahnarzt", SPAETER, "15.1.2028", "09:00")
        check("Zahnarzt 15.1. 18:30", "Zahnarzt", SPAETER, "15.1.2027", "18:30")
        check("Zahnarzt am 15. Januar um 9:30 Uhr", "Zahnarzt", SPAETER, "15.1.2027", "09:30")
        check("TÜV im März", "TÜV", SPAETER, "1.3.2027")
        check("Urlaub planen Mitte Februar", "Urlaub planen", SPAETER, "15.2.2027")
        check("Miete am 3.", "Miete", SPAETER, "3.1.2027")
        check("Ablesen Ende des Monats", "Ablesen", SPAETER, "31.12.2026")
        check("Kochen am 31.2.", "Kochen am 31.2.", DRAN)
        check("Schalttag 29.2.", "Schalttag", SPAETER, "29.2.2028")
        check("Umzug nächsten Monat", "Umzug", SPAETER, "1.1.2027")
        check("Zählerstand 2027-01-04", "Zählerstand", SPAETER, "4.1.2027")
    }

    @Test
    fun `Uhrzeiten`() {
        check("Anruf 18 Uhr", "Anruf", DRAN, "29.12.2026", "18:00")
        check("Anruf 18 Uhr 30", "Anruf", DRAN, "29.12.2026", "18:30")
        check("Anruf 18.30 Uhr", "Anruf", DRAN, "29.12.2026", "18:30")
        check("Anruf 9:15", "Anruf", SPAETER, "30.12.2026", "09:15")
        check("morgen um acht Müll", "Müll", SPAETER, "30.12.2026", "08:00")
        check("morgen um 8 Uhr abends Müll", "Müll", SPAETER, "30.12.2026", "20:00")
        check("heute Abend um 8 Film", "Film", DRAN, "29.12.2026", "20:00")
        check("um halb acht Abendessen", "Abendessen", DRAN, "29.12.2026", "19:30")
        check("morgen viertel vor drei Kaffee", "Kaffee", SPAETER, "30.12.2026", "14:45")
        check("Freitag gegen elf Brunch", "Brunch", SPAETER, "1.1.2027", "11:00")
        check("um drei Uhr Zahnarzt", "Zahnarzt", DRAN, "29.12.2026", "15:00")
        check("morgen mittags essen", "Essen", SPAETER, "30.12.2026", "12:00")
    }

    @Test
    fun `Wiederholungen`() {
        val weekly = check("Müll raus jeden Donnerstag um 7 Uhr", "Müll raus", SPAETER, "31.12.2026", "07:00")
        assertEquals(RepeatUnit.WEEK, weekly.repeat?.unit)
        assertEquals(LocalDate.of(2026, 12, 31), weekly.repeat?.anchor)

        val every14 = check("Papiertonne alle zwei Wochen ab Montag", "Papiertonne", SPAETER, "4.1.2027")
        assertEquals(2, every14.repeat?.every)
        assertEquals(LocalDate.of(2027, 1, 4), every14.repeat?.anchor)

        assertEquals(RepeatUnit.MONTH, check("Miete prüfen jeden Monat am 3.", "Miete prüfen", SPAETER, "3.1.2027").repeat?.unit)
        assertEquals(RepeatUnit.DAY, check("Täglich abends Tabletten", "Tabletten", DRAN, "29.12.2026", "19:00").repeat?.unit)
        assertEquals(RepeatUnit.WEEK, check("Montags Blumen gießen", "Blumen gießen", SPAETER, "4.1.2027").repeat?.unit)
        assertEquals(RepeatUnit.YEAR, check("Geburtstag Mama jedes Jahr am 4. Mai", "Geburtstag Mama", SPAETER, "4.5.2027").repeat?.unit)
    }

    @Test
    fun `diktierte Bitten`() {
        check("Erinnere mich morgen um acht daran, den Müll rauszubringen", "Den Müll rauszubringen", SPAETER, "30.12.2026", "08:00")
        check("Erinner mich an Zahnarzt am Freitag", "Zahnarzt", SPAETER, "1.1.2027")
    }

    @Test
    fun `Erkanntes lässt sich abwählen`() {
        val parsed = parseQuick("Heute Show schauen", now, ignore = setOf("heute"))
        assertEquals("Heute Show schauen", parsed.title)
        assertNull(parsed.date)

        val plain = parseQuick("Warte auf Godot lesen", now, sections = false)
        assertEquals("Warte auf Godot lesen", plain.title)
        assertNull(plain.section)
    }

    @Test
    fun `Markierungen zeigen auf den Originaltext`() {
        val text = "Warte auf Geld, nachhaken in 2 Wochen"
        val marks = read(text).marks
        assertEquals(listOf("Warte auf", "nachhaken in 2 Wochen"), marks.map { text.substring(it.range) })
    }

    @Test
    fun `nur ein Datum ist auch ein Titel`() {
        val parsed = read("Freitag")
        assertEquals("Freitag", parsed.title)
        assertEquals(LocalDate.of(2027, 1, 1), parsed.date)
        assertEquals("", read("").title)
        assertEquals(LocalTime.of(8, 0), read("morgen früh").time)
    }
}
