package de.morgy93.dran.data

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.temporal.ChronoUnit

@Serializable
enum class RepeatUnit(val chrono: ChronoUnit) {
    DAY(ChronoUnit.DAYS),
    WEEK(ChronoUnit.WEEKS),
    MONTH(ChronoUnit.MONTHS),
    YEAR(ChronoUnit.YEARS),
}

/**
 * Wiederholung, gerechnet ab [anchor]. So bleibt der 31. der 31., auch wenn dazwischen
 * ein kurzer Monat liegt oder ein einzelner Termin verschoben wurde.
 */
@Serializable
data class Repeat(
    val every: Int,
    val unit: RepeatUnit,
    @Serializable(DateSerializer::class) val anchor: LocalDate,
) {
    /** Der erste Termin nach [date]. */
    fun after(date: LocalDate): LocalDate {
        var step = (unit.chrono.between(anchor, date) / every).coerceAtLeast(0)
        while (true) {
            val next = anchor.plus(step * every, unit.chrono)
            if (next.isAfter(date)) return next
            step++
        }
    }
}
