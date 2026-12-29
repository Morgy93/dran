package de.morgy93.dran.input

import de.morgy93.dran.data.clock
import de.morgy93.dran.data.dayMonth
import de.morgy93.dran.data.longName
import de.morgy93.dran.data.near
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters.next

data class ScheduleOption(val label: String, val detail: String, val schedule: Schedule)

/** Die Termine, die sich mit einem Tipp wählen lassen. Bei Wartendem geht es ums Nachhaken. */
fun scheduleOptions(now: LocalDateTime, waiting: Boolean): List<ScheduleOption> {
    val today = now.toLocalDate()
    fun on(label: String, date: LocalDate) = ScheduleOption(label, date.near(today).withWeekday(date, today), Schedule(date))
    if (waiting) {
        return listOf(
            on("Morgen", today.plusDays(1)),
            on("In drei Tagen", today.plusDays(3)),
            on("In einer Woche", today.plusWeeks(1)),
            on("In zwei Wochen", today.plusWeeks(2)),
            on("In einem Monat", today.plusMonths(1)),
        )
    }
    val evening = LocalTime.of(19, 0)
    val monday = today.with(next(DayOfWeek.MONDAY))
    return buildList {
        if (now.toLocalTime().isBefore(evening.minusMinutes(30))) {
            add(ScheduleOption("Heute Abend", evening.clock(), Schedule(today, evening)))
        }
        add(on("Morgen", today.plusDays(1)))
        if (today.dayOfWeek < DayOfWeek.FRIDAY) add(on("Wochenende", today.with(next(DayOfWeek.SATURDAY))))
        if (monday != today.plusDays(1)) add(on("Nächste Woche", monday))
        add(on("In zwei Wochen", today.plusWeeks(2)))
        add(on("In einem Monat", today.plusMonths(1)))
    }
}

/** „morgen“ steht schon auf dem Knopf, darunter hilft der Wochentag mehr. */
private fun String.withWeekday(date: LocalDate, today: LocalDate) =
    if (date <= today.plusDays(6)) "${date.dayOfWeek.longName}, ${date.dayMonth}" else this
