package de.morgy93.dran.data

import java.time.LocalDate

/** Die Zahl rechts in der Zeile: Uhrzeit, Wartetage oder der Tag im Kalender. */
data class Figure(val number: String, val unit: String? = null)

/** Der kleine Text unter dem Titel. [strong] fällt auf, bei [overdue] in Warnfarbe. */
data class Details(val strong: String?, val overdue: Boolean, val rest: List<String>) {
    val text get() = (listOfNotNull(strong) + rest).joinToString(" · ")
}

/** [place] ist der Abschnitt, in dem die Zeile steht, null unter „Erledigt“. */
fun Task.figure(place: Section?, today: LocalDate): Figure? = when {
    place == null -> null
    section == Section.WARTEN -> since.spanTo(today).let { Figure("${it.count}", it.unit) }
    date == null -> null
    date.isAfter(today) -> Figure("${date.dayOfMonth}", date.monthName)
    date == today && time != null -> Figure(time.clock())
    else -> null
}

fun Task.details(place: Section?, today: LocalDate): Details {
    val at = time?.let { ", ${it.clock()}" }.orEmpty()
    val remark = note.lineSequence().firstOrNull { it.isNotBlank() }
    val overdue = place != null && section != Section.WARTEN && date?.isBefore(today) == true
    val due = section == Section.WARTEN && isDue(today)
    val strong = when {
        place == null -> null
        overdue -> "seit ${date.near(today)}"
        due -> "nachhaken"
        else -> null
    }
    val rest = when {
        place == null -> listOf(
            doneAt?.toLocalDate()?.near(today),
            if (section == Section.WARTEN) "da ${since.afterText(doneAt?.toLocalDate() ?: today)}" else null,
        )
        date == null || overdue || due -> emptyList()
        section == Section.WARTEN -> listOf("nachhaken ${date.onDay(today)}$at")
        date == today -> listOf(if (time == null) "heute" else null)
        place == Section.DRAN -> listOf(date.deadlineText(today) + at)
        repeat != null -> listOf(repeat.text() + at)
        else -> listOf(date.untilText(today) + at)
    }
    val rhythm = repeat?.text().takeIf { place == Section.DRAN }
    return Details(strong, overdue, (rest + rhythm + remark).filterNotNull())
}
