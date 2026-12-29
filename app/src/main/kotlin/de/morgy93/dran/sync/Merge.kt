package de.morgy93.dran.sync

import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.add
import de.morgy93.dran.data.complete
import de.morgy93.dran.data.edit
import de.morgy93.dran.data.movedTo
import de.morgy93.dran.data.reopen
import de.morgy93.dran.input.Draft
import de.morgy93.dran.input.Schedule
import de.morgy93.dran.input.parseQuick
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Übernimmt, was in der Datei von Hand geändert wurde, in die Liste [current]. [base] ist die Datei,
 * wie die App sie zuletzt unter derselben Nummer kannte: Nur was davon abweicht, ist eine Änderung.
 * Liefert die neue Liste und die gelesenen Zeilen mit ihren Einträgen, als Grundlage fürs nächste Mal.
 */
fun mergeFile(current: List<Task>, base: List<FileLine>?, file: FileText, now: LocalDateTime): Pair<List<Task>, List<FileLine>> {
    val today = now.toLocalDate()
    // Ohne gemeinsamen Stand zählt, was gleich heißt. Dann kommt nur dazu, es verschwindet nichts.
    val known = base ?: current.toFileLines(today)
    val pairs = match(known, file.lines)
    var list = current
    val added = mutableListOf<Task>()

    val seen = file.lines.map { line ->
        val old = pairs[line]
        if (old == null) {
            val task = line.toTask(now).also { added += it }
            line.copy(id = task.id)
        } else {
            if (base != null) list = list.apply(old, line, now)
            line.copy(id = old.id)
        }
    }
    // Von unten nach oben, damit die Reihenfolge der Datei erhalten bleibt.
    added.asReversed().forEach { list = if (it.isDone) list + it else list.add(it) }

    if (base != null && file.complete) {
        val still = seen.mapTo(HashSet()) { it.id }
        val mine = current.toFileLines(today).associateBy { it.id }
        base.filter { !it.done && it.id !in still && mine[it.id]?.body == it.body }.forEach { gone ->
            // Wer eine Wiederholung löscht, will sie nicht nächste Woche wiedersehen.
            list = list.edit(gone.id) { it.copy(repeat = null) }.complete(gone.id, now)
        }
    }
    return list to seen
}

private fun List<Task>.apply(old: FileLine, new: FileLine, now: LocalDateTime): List<Task> {
    val today = now.toLocalDate()
    var list = this
    if (old.body != new.body && !new.done) {
        val before = old.read(now)
        val after = new.read(now)
        list = list.edit(old.id) {
            it.copy(
                title = if (after.title != before.title) after.title else it.title,
                date = if (after.schedule != before.schedule) after.schedule.date else it.date,
                time = if (after.schedule != before.schedule) after.schedule.time else it.time,
                repeat = if (after.schedule != before.schedule) after.schedule.repeat else it.repeat,
                since = if (after.since != before.since) after.since ?: it.since else it.since,
            )
        }
    }
    if (old.note != new.note) list = list.edit(old.id) { it.copy(note = new.note) }
    if (old.section != new.section && new.section != null && !new.done) list = list.edit(old.id) { it.movedTo(new.section, today) }
    val doneNow = new.done || new.section == null && old.section != null
    if (doneNow && !old.done) list = list.complete(old.id, now)
    if (!doneNow && old.done) list = list.reopen(old.id)
    return list
}

private data class Content(val title: String, val schedule: Schedule, val since: LocalDate?)

private val BRACKET = Regex("""^(.+?)\s*\(([^()]+)\)$""")
private val WEEKDAY = Regex("""\b(?:Mo|Di|Mi|Do|Fr|Sa|So)\.?,?\s+(?=\d)""")

/** Liest Titel und Angaben. Eine Klammer, die keine Angaben enthält, gehört zum Titel. */
private fun FileLine.read(now: LocalDateTime): Content {
    val match = BRACKET.matchEntire(body)
    if (match != null) {
        val (title, inside) = match.destructured
        // „Warte auf“ davor, damit auch „seit …“ als Angabe zählt.
        val parsed = parseQuick("Warte auf " + inside.replace(WEEKDAY, ""), now, past = true)
        val understood = parsed.title.replace("nachhaken", "").all { !it.isLetterOrDigit() } || parsed.title.startsWith("Warte auf")
        if (understood && parsed.marks.size > 1) {
            return Content(title, Schedule(parsed.date, parsed.time, parsed.repeat), parsed.since)
        }
    }
    return Content(body, Schedule(), null)
}

/** Eine neue Zeile wird gelesen wie in der App getippt, unter „Warten“ und „Später“ mit diesem Abschnitt. */
private fun FileLine.toTask(now: LocalDateTime): Task {
    val content = read(now)
    if (content.schedule != Schedule() || content.since != null || done) {
        return Task(
            title = content.title,
            note = note,
            section = section ?: Section.DRAN,
            date = content.schedule.date.takeIf { !done },
            time = content.schedule.time.takeIf { !done },
            repeat = content.schedule.repeat.takeIf { !done },
            since = content.since ?: now.toLocalDate(),
            doneAt = if (done) content.schedule.date?.atStartOfDay() ?: now else null,
        )
    }
    return Draft(body, section.takeIf { it != Section.DRAN }).read(now).toTask().copy(note = note)
}

/** Ordnet jeder Zeile der Datei die zu, aus der sie entstanden ist: erst gleiche, dann ähnliche. */
private fun match(base: List<FileLine>, file: List<FileLine>): Map<FileLine, FileLine> {
    val pairs = java.util.IdentityHashMap<FileLine, FileLine>()
    val open = base.toMutableList()
    fun pair(test: (FileLine, FileLine) -> Boolean) = file.filter { it !in pairs }.forEach { line ->
        open.find { test(it, line) }?.let {
            pairs[line] = it
            open.remove(it)
        }
    }
    pair { old, new -> old.body == new.body && old.section == new.section }
    pair { old, new -> old.body == new.body }
    pair { old, new -> old.titleOnly == new.titleOnly }
    file.filter { it !in pairs }
        .flatMap { line -> open.map { Triple(similarity(it.titleOnly, line.titleOnly), it, line) } }
        .filter { it.first >= 0.6 }
        .sortedByDescending { it.first }
        .forEach { (_, old, new) ->
            if (new !in pairs && old in open) {
                pairs[new] = old
                open.remove(old)
            }
        }
    return pairs
}

private val FileLine.titleOnly get() = (BRACKET.matchEntire(body)?.groupValues?.get(1) ?: body).lowercase()

/** 1 für gleich, 0 für völlig verschieden. Beim Tippen länger Gewordenes gilt als ähnlich. */
private fun similarity(a: String, b: String): Double {
    val short = minOf(a.length, b.length)
    if (short >= 2 && (a.startsWith(b) || b.startsWith(a))) return 0.9
    var row = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val next = IntArray(b.length + 1)
        next[0] = i
        for (j in 1..b.length) {
            next[j] = minOf(next[j - 1] + 1, row[j] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        row = next
    }
    return 1 - row[b.length].toDouble() / maxOf(a.length, b.length, 1)
}
