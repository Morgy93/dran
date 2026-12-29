package de.morgy93.dran.data

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Die sortierte Übersicht, wie App, Widget und Textdatei sie zeigen. */
data class Board(
    val dran: List<Task> = emptyList(),
    val warten: List<Task> = emptyList(),
    val spaeter: List<Task> = emptyList(),
    val done: List<Task> = emptyList(),
) {
    operator fun get(section: Section) = when (section) {
        Section.DRAN -> dran
        Section.WARTEN -> warten
        Section.SPAETER -> spaeter
    }
}

fun List<Task>.toBoard(today: LocalDate): Board {
    val (done, open) = partition { it.isDone }
    val bySection = open.groupBy { it.place(today) }
    return Board(
        dran = bySection[Section.DRAN].orEmpty().sortedWith(dranOrder(today)),
        warten = bySection[Section.WARTEN].orEmpty().sortedWith(compareBy({ it.since }, { it.rank })),
        spaeter = bySection[Section.SPAETER].orEmpty().sortedWith(spaeterOrder),
        done = done.sortedByDescending { it.doneAt },
    )
}

/** Heute fällig Gewordenes steht oben, bis es jemand von Hand verschiebt. */
private fun dranOrder(today: LocalDate): Comparator<Task> {
    fun Task.fresh() = isDue(today) && !placed
    return compareBy<Task> { !it.fresh() }
        .thenBy { if (it.fresh()) it.dateTime() else LocalDateTime.MIN }
        .thenBy { it.rank }
}

private val spaeterOrder = compareBy<Task> { it.date == null }
    .thenBy { it.dateTime() }
    .thenBy { it.rank }

private fun Task.dateTime(): LocalDateTime = date?.atTime(time ?: LocalTime.MIN) ?: LocalDateTime.MIN

// Änderungen an der Liste. Alles reine Funktionen, gespeichert wird im TaskStore.

fun List<Task>.add(task: Task): List<Task> = this + task.copy(rank = firstRank())

fun List<Task>.edit(id: String, change: (Task) -> Task): List<Task> =
    map { if (it.id == id) change(it) else it }

fun List<Task>.remove(id: String): List<Task> = filterNot { it.id == id }

/** Hakt ab. Wiederkehrendes rückt auf den nächsten Termin, dazu kommt ein Vermerk unter „Erledigt“. */
fun List<Task>.complete(id: String, now: LocalDateTime): List<Task> {
    val task = find { it.id == id && !it.isDone } ?: return this
    val done = task.copy(doneAt = now, placed = false)
    if (task.repeat == null) return edit(id) { done }
    val next = task.repeat.after(maxOf(task.date ?: now.toLocalDate(), now.toLocalDate()))
    return edit(id) {
        it.copy(
            date = next,
            section = if (it.section == Section.DRAN) Section.SPAETER else it.section,
            since = if (it.section == Section.WARTEN) now.toLocalDate() else it.since,
            placed = false,
        )
    } + done.copy(id = newId(), repeat = null)
}

fun List<Task>.reopen(id: String): List<Task> = edit(id) { it.copy(doneAt = null, rank = firstRank()) }

/** Nimmt genau die Änderung von [before] nach [after] zurück. Was seither sonst geschah, bleibt. */
fun List<Task>.revert(before: List<Task>, after: List<Task>): List<Task> {
    val old = before.associateBy { it.id }
    val new = after.associateBy { it.id }
    val touched = (old.keys + new.keys).filter { old[it] != new[it] }.toSet()
    val kept = mapNotNull { if (it.id in touched) old[it.id] else it }
    val present = kept.mapTo(HashSet()) { it.id }
    return kept + before.filter { it.id in touched && it.id !in present }
}

/**
 * Setzt Erinnerungen für neue und verschobene Termine scharf. Wer etwas mit einer Uhrzeit einträgt,
 * die schon vorbei ist, will nicht sofort daran erinnert werden.
 */
fun List<Task>.armed(before: List<Task>, now: LocalDateTime, morning: LocalTime): List<Task> {
    val old = before.associateBy { it.id }
    return map { task ->
        val previous = old[task.id]
        if (previous != null && previous.date == task.date && previous.time == task.time) return@map task
        val fresh = task.copy(reminded = false, snoozed = null)
        fresh.copy(reminded = fresh.remindAt(morning)?.isAfter(now) == false)
    }
}

/**
 * Legt einen Eintrag in einen anderen Abschnitt. Ein fälliges Datum würde ihn sofort wieder
 * nach „Dran“ holen, deshalb entfällt es dort, wo es im Weg steht.
 */
fun Task.movedTo(section: Section, today: LocalDate): Task {
    if (place(today) == section) return this
    val keepsDate = section == Section.DRAN || !isDue(today)
    return copy(
        section = section,
        date = date.takeIf { keepsDate },
        time = time.takeIf { keepsDate },
        repeat = repeat.takeIf { keepsDate },
        since = if (section == Section.WARTEN && this.section != Section.WARTEN) today else since,
        placed = false,
    )
}

/** Verschiebt den Termin. Was in „Dran“ lag, ruht bis dahin unter „Später“. */
fun Task.postponedTo(date: LocalDate?, time: LocalTime?, today: LocalDate): Task = copy(
    date = date,
    time = time.takeIf { date != null },
    repeat = repeat.takeIf { date != null },
    section = when {
        section == Section.WARTEN -> section
        date == null -> Section.DRAN
        date.isAfter(today) -> Section.SPAETER
        else -> section
    },
    placed = false,
)

/** Übernimmt die Reihenfolge nach dem Ziehen. [ids] ist der Abschnitt von oben nach unten. */
fun List<Task>.arrange(id: String, section: Section, ids: List<String>, today: LocalDate): List<Task> {
    val order = ids.withIndex().associate { (index, value) -> value to index.toLong() }
    return map { task ->
        val moved = if (task.id == id) task.movedTo(section, today) else task
        val rank = order[task.id] ?: return@map moved
        moved.copy(rank = rank, placed = moved.isDue(today))
    }
}

private fun List<Task>.firstRank(): Long = (filterNot { it.isDone }.minOfOrNull { it.rank } ?: 1L) - 1
