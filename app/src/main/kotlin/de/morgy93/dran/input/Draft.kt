package de.morgy93.dran.input

import de.morgy93.dran.data.Repeat
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Ein Termin, so wie er gewählt oder erkannt wurde. */
data class Schedule(val date: LocalDate? = null, val time: LocalTime? = null, val repeat: Repeat? = null)

/** Ein Eintrag im Entstehen: der getippte Text und alles, was von Hand dazu gewählt wurde. */
data class Draft(
    val text: String = "",
    val chosenSection: Section? = null,
    val chosenSchedule: Schedule? = null,
    /** Erkannte Stellen, die doch nur Text sein sollen. */
    val ignore: Set<String> = emptySet(),
) {
    /** Liest den Text. Eine von Hand gewählte Angabe geht immer vor. */
    fun read(now: LocalDateTime): Reading {
        val today = now.toLocalDate()
        var parsed = parseQuick(text, now, ignore)
        // „Warte auf Godot lesen“ unter „Dran“: Dann gehört „Warte auf“ zum Titel.
        if (chosenSection != null && parsed.section != null && parsed.section != chosenSection) {
            parsed = parseQuick(text, now, ignore, sections = false)
        }
        val schedule = chosenSchedule ?: Schedule(parsed.date, parsed.time, parsed.repeat)
        return Reading(
            title = parsed.title,
            section = chosenSection ?: parsed.copy(date = schedule.date).sectionOn(today),
            schedule = schedule,
            since = parsed.since ?: today,
            marks = parsed.marks,
        )
    }

    /** Nimmt den erkannten oder gewählten Termin wieder heraus. */
    fun withoutSchedule(now: LocalDateTime): Draft {
        val draft = copy(chosenSchedule = null)
        val found = draft.read(now).marks.filter { it.kind == Mark.Kind.WHEN }.map { it.text.lowercase() }
        // In „Freitag, den 15.1.“ steckt danach immer noch ein Freitag.
        return if (found.isEmpty()) draft else draft.copy(ignore = ignore + found).withoutSchedule(now)
    }

    /** Alle Einträge aus dem Text, bei mehreren Zeilen einer je Zeile. */
    fun tasks(now: LocalDateTime): List<Task> {
        val lines = splitLines(text)
        val drafts = if (lines.size < 2) listOf(this) else lines.map { copy(text = it) }
        return drafts.map { it.read(now) }.filter { it.title.isNotBlank() }.map { it.toTask() }
    }
}

data class Reading(
    val title: String,
    val section: Section,
    val schedule: Schedule,
    val since: LocalDate,
    val marks: List<Mark>,
) {
    fun toTask() = Task(
        title = title,
        section = section,
        date = schedule.date,
        time = schedule.time,
        repeat = schedule.repeat,
        since = since,
    )
}
