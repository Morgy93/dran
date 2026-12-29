package de.morgy93.dran

import de.morgy93.dran.data.Repeat
import de.morgy93.dran.data.RepeatUnit
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Ein ganz normaler Dienstag. */
object Samples {
    val now: LocalDateTime = LocalDateTime.of(2026, 12, 29, 14, 0)
    val today: LocalDate = now.toLocalDate()

    private var rank = 0L
    private fun task(id: String, title: String, section: Section = Section.DRAN, since: Long = 0, note: String = "", date: LocalDate? = null, time: LocalTime? = null, repeat: Repeat? = null, done: LocalDateTime? = null) =
        Task(id, title, note, section, date, time, repeat, today.minusDays(since), rank++, doneAt = done)

    val tasks = listOf(
        task("post", "Rücksendung zur Post bringen", date = today, time = LocalTime.of(17, 30)),
        task("miete", "Zählerstand ablesen", date = today.minusDays(1), section = Section.SPAETER),
        task("mama", "Geschenk für Mama überlegen", note = "Buch oder Theaterkarten?"),
        task("rechnung", "Rechnung Zahnarzt überweisen", date = today.plusDays(3)),
        task("zalando", "Erstattung Zalando 49,90 €", Section.WARTEN, since = 12, date = today.plusDays(10)),
        task("finanzamt", "Bescheid vom Finanzamt", Section.WARTEN, since = 37),
        task("paket", "Paket von Oma", Section.WARTEN, since = 1),
        task("muell", "Papiertonne rausstellen", Section.SPAETER, date = today.plusDays(1), time = LocalTime.of(19, 0), repeat = Repeat(2, RepeatUnit.WEEK, today.plusDays(1))),
        task("tuev", "TÜV-Termin machen", Section.SPAETER, date = LocalDate.of(2027, 3, 1)),
        task("keller", "Keller aufräumen", Section.SPAETER),
        task("brille", "Neue Brille", Section.WARTEN, since = 9, done = now.minusHours(2)),
        task("brot", "Brot kaufen", done = now.minusDays(1)),
    )
}
