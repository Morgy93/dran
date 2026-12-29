package de.morgy93.dran

import de.morgy93.dran.data.Task
import de.morgy93.dran.input.Shared
import de.morgy93.dran.input.link
import de.morgy93.dran.input.linkName
import de.morgy93.dran.input.readShared
import org.junit.Assert.assertEquals
import org.junit.Test

class SharedTest {
    private val parcel = "https://www.dhl.de/de/privatkunden/dhl-sendungsverfolgung.html?piececode=00340434"

    @Test
    fun `ein Link kommt in die Notiz`() {
        assertEquals(Shared("Lampe reduziert | Laden", "https://laden.de/lampe"), readShared("https://laden.de/lampe", "Lampe reduziert | Laden"))
        assertEquals(Shared("Verfolge deine Sendung", parcel), readShared("Verfolge deine Sendung: $parcel"))
        assertEquals(Shared("Verfolge deine Sendung", parcel), readShared("Verfolge deine Sendung:\n$parcel\n", "Paket"))
        assertEquals(Shared("dhl.de", parcel), readShared(parcel))
        assertEquals(Shared("Schau mal", "https://a.de/x"), readShared("Schau mal https://a.de/x"))
    }

    @Test
    fun `anderer Text bleibt, wie er ist`() {
        assertEquals(Shared("Milch kaufen"), readShared(" Milch kaufen\n", "Notiz"))
        val list = "Einkauf\n◯ Milch\n◯ Brot https://a.de/brot"
        assertEquals(Shared(list), readShared(list))
        assertEquals(Shared("https://a.de/1 https://a.de/2"), readShared("https://a.de/1 https://a.de/2"))
    }

    @Test
    fun `Links im Eintrag`() {
        fun link(note: String, title: String = "x") = Task(title = title, note = note, since = Samples.today).link
        assertEquals(parcel, link("Nummer steht hier: $parcel."))
        assertEquals("https://www.dhl.de/a", link("", title = "Paket (www.dhl.de/a)"))
        assertEquals(null, link("kein Link, z.B. keiner"))
        assertEquals("dhl.de", linkName(parcel))
        assertEquals("shop.beispiel.de", linkName("http://shop.beispiel.de/a?b=c|d"))
    }
}
