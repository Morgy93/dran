package de.morgy93.dran.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val german = Locale.GERMAN
private val timeFormat = DateTimeFormatter.ofPattern("H:mm", german)
private val longDay = DateTimeFormatter.ofPattern("EEEE, d. MMMM", german)

private val shortDays = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")
private val longDays = listOf("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")
private val shortMonths = listOf("Jan.", "Feb.", "März", "Apr.", "Mai", "Juni", "Juli", "Aug.", "Sept.", "Okt.", "Nov.", "Dez.")

val DayOfWeek.shortName get() = shortDays[ordinal]
val DayOfWeek.longName get() = longDays[ordinal]

fun LocalTime.clock(): String = format(timeFormat)

/** „Dienstag, 29. Dezember“ */
fun LocalDate.headline(): String = format(longDay)

/** „heute“, „morgen“, „Freitag“, „Fr, 8. Jan.“ oder „8. Jan. 2028“ */
fun LocalDate.near(today: LocalDate): String {
    val days = ChronoUnit.DAYS.between(today, this)
    return when {
        days == -2L -> "vorgestern"
        days == -1L -> "gestern"
        days == 0L -> "heute"
        days == 1L -> "morgen"
        days == 2L -> "übermorgen"
        days in 3..6 -> dayOfWeek.longName
        days in -300..300 -> "${dayOfWeek.shortName}, $dayMonth"
        else -> "$dayMonth $year"
    }
}

/** Wie [near], aber mitten im Satz: „morgen“, „am Freitag“, „am Fr, 8. Jan.“ */
fun LocalDate.onDay(today: LocalDate): String =
    if (ChronoUnit.DAYS.between(today, this) in -2..2) near(today) else "am ${near(today)}"

val LocalDate.monthName get() = shortMonths[monthValue - 1]

/** „8. Jan.“ */
val LocalDate.dayMonth get() = "$dayOfMonth. $monthName"

/** Wie lange etwas schon dauert: „12“ und „Tage“. */
data class Span(val count: Long, val unit: String)

fun LocalDate.spanTo(today: LocalDate): Span {
    val days = ChronoUnit.DAYS.between(this, today).coerceAtLeast(0)
    val months = ChronoUnit.MONTHS.between(this, today)
    return when {
        days == 1L -> Span(1, "Tag")
        days < 100 -> Span(days, "Tage")
        months < 24 -> Span(months, "Monate")
        else -> Span(months / 12, "Jahre")
    }
}

/** „seit heute“, „seit gestern“, „seit 12 Tagen“ */
fun LocalDate.sinceText(today: LocalDate): String {
    val (count, unit) = spanTo(today)
    return when {
        unit == "Tag" -> "seit gestern"
        count == 0L -> "seit heute"
        else -> "seit $count ${unit.dative()}"
    }
}

/** „nach 12 Tagen“, für den Moment, in dem etwas ankommt. */
fun LocalDate.afterText(today: LocalDate): String {
    val (count, unit) = spanTo(today)
    return when {
        unit == "Tag" -> "nach einem Tag"
        count == 0L -> "noch am selben Tag"
        else -> "nach $count ${unit.dative()}"
    }
}

/** „morgen“, „Freitag“, danach „in 12 Tagen“, „in 5 Wochen“, „in 3 Monaten“ */
fun LocalDate.untilText(today: LocalDate): String {
    val days = ChronoUnit.DAYS.between(today, this)
    return if (days < 7) near(today) else "in ${distance(today).dative()}"
}

/** „bis Freitag“, danach „noch 12 Tage“, „noch 5 Wochen“ */
fun LocalDate.deadlineText(today: LocalDate): String {
    val days = ChronoUnit.DAYS.between(today, this)
    return if (days < 7) "bis ${near(today)}" else "noch ${distance(today)}"
}

private fun LocalDate.distance(today: LocalDate): String {
    val days = ChronoUnit.DAYS.between(today, this)
    val months = ChronoUnit.MONTHS.between(today, this)
    return when {
        days < 14 -> "$days Tage"
        months < 2 -> "${days / 7} Wochen"
        months < 24 -> "$months Monate"
        else -> "${months / 12} Jahre"
    }
}

private fun String.dative() = if (endsWith("n")) this else this + "n"

/** „jeden Dienstag“, „alle 2 Wochen“, „monatlich“ */
fun Repeat.text(): String = when {
    every == 1 && unit == RepeatUnit.DAY -> "täglich"
    every == 1 && unit == RepeatUnit.WEEK -> "jeden ${anchor.dayOfWeek.longName}"
    every == 1 && unit == RepeatUnit.MONTH -> "monatlich"
    every == 1 -> "jährlich"
    else -> "alle $every " + when (unit) {
        RepeatUnit.DAY -> "Tage"
        RepeatUnit.WEEK -> "Wochen"
        RepeatUnit.MONTH -> "Monate"
        RepeatUnit.YEAR -> "Jahre"
    }
}
