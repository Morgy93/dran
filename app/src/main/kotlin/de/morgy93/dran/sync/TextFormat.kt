package de.morgy93.dran.sync

import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.clock
import de.morgy93.dran.data.shortName
import de.morgy93.dran.data.text
import de.morgy93.dran.data.toBoard
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Eine Zeile der Textdatei. [id] ist leer, solange sie keinem Eintrag zugeordnet ist. */
@Serializable
data class FileLine(
    val id: String = "",
    /** null unter „Erledigt“. */
    val section: Section?,
    val done: Boolean,
    /** Titel samt Klammer mit den Angaben, ohne Kästchen. */
    val body: String,
    val note: String = "",
)

data class FileText(
    /** Laufende Nummer aus der Kopfzeile. Sagt, auf welchem Stand die Datei bearbeitet wurde. */
    val number: Int?,
    val lines: List<FileLine>,
    /** Alle drei Überschriften sind da. Nur dann gilt eine fehlende Zeile als gelöscht. */
    val complete: Boolean,
)

private const val DONE = "ERLEDIGT"
private const val MAX_DONE = 30
private const val HELP = "Du kannst hier mitschreiben: Neue Zeile = neuer Eintrag. [x] = erledigt. Gelöschte Zeilen landen unter „Erledigt“."

private val stamp = DateTimeFormatter.ofPattern("d.M.yyyy, H:mm")
private val dayFormat = DateTimeFormatter.ofPattern("d.M.yyyy")

private val Section.title get() = when (this) {
    Section.DRAN -> "DRAN"
    Section.WARTEN -> "WARTEN"
    Section.SPAETER -> "SPÄTER"
}

/** Die Liste als Zeilen der Datei, in derselben Reihenfolge wie in der App. */
fun List<Task>.toFileLines(today: LocalDate): List<FileLine> {
    val board = toBoard(today)
    return Section.entries.flatMap { section ->
        board[section].map { FileLine(it.id, section, false, it.body(section, today), it.note.tidy()) }
    } + board.done.take(MAX_DONE).map { FileLine(it.id, null, true, "${it.title.tidy(" ")} (${it.doneAt!!.format(dayFormat)})", it.note.tidy()) }
}

/** So wie der Text auch wieder aus der Datei herauskommt: ohne Leerzeilen und Einrückungen. */
private fun String.tidy(separator: String = "\n") = lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(separator)

private fun Task.body(place: Section, today: LocalDate): String {
    val at = date?.let { "${it.dayOfWeek.shortName} ${it.format(dayFormat)}" + time?.let { time -> " ${time.clock()}" }.orEmpty() }
    val parts = listOfNotNull(
        if (section == Section.WARTEN) "seit ${since.format(dayFormat)}" else null,
        when {
            at == null -> null
            section == Section.WARTEN -> "nachhaken $at"
            place == Section.DRAN && !isDue(today) -> "bis $at"
            else -> at
        },
        repeat?.text(),
    )
    val title = title.tidy(" ")
    return if (parts.isEmpty()) title else "$title (${parts.joinToString(", ")})"
}

fun render(lines: List<FileLine>, number: Int, now: LocalDateTime): String = buildString {
    appendLine("Dran · Stand ${now.format(stamp)} · Nr. $number")
    appendLine()
    appendLine(HELP)
    fun block(title: String, section: Section?) {
        appendLine()
        appendLine(title)
        lines.filter { it.section == section }.forEach { line ->
            appendLine((if (line.done) "[x] " else "[ ] ") + line.body)
            if (line.note.isNotEmpty()) line.note.lines().forEach { appendLine("    $it") }
        }
    }
    Section.entries.forEach { block(it.title, it) }
    if (lines.any { it.section == null }) block(DONE, null)
}

private val NUMBER = Regex("""^\W*Dran\b.*\bNr\. ?(\d+)\s*$""")
private val HEADING = Regex("""^[#*\s]*(dran|warten|später|erledigt)[:*\s]*$""", RegexOption.IGNORE_CASE)
private val BOX = Regex("""^[-*•]?\s*\[\s*([xX✓]?)\s*]\s*""")
private val BULLET = Regex("""^[-*•]\s+""")

/** Liest die Datei, auch wenn jemand sie von Hand verändert hat. */
fun parseFile(text: String): FileText {
    var number: Int? = null
    var section: Section? = Section.DRAN
    val seen = mutableSetOf<String>()
    val lines = mutableListOf<FileLine>()
    text.removePrefix("\uFEFF").lines().forEach { raw ->
        val line = raw.trim()
        val indented = raw.takeWhile { it == ' ' || it == '\t' }.replace("\t", "    ").length >= 3
        if (line.isEmpty()) return@forEach
        if (indented && lines.isNotEmpty()) {
            val last = lines.removeAt(lines.lastIndex)
            lines += last.copy(note = (last.note + "\n" + line).trim())
            return@forEach
        }
        val heading = HEADING.matchEntire(line)?.groupValues?.get(1)?.uppercase()
        val head = NUMBER.matchEntire(line)
        when {
            line == HELP -> Unit
            head != null && number == null -> number = head.groupValues[1].toInt()
            heading != null -> {
                seen += heading
                section = Section.entries.find { it.title == heading }
            }
            else -> {
                val box = BOX.find(line)
                val body = (if (box != null) line.substring(box.range.last + 1) else line.replace(BULLET, "")).trim()
                val done = box?.groupValues?.get(1)?.isNotEmpty() ?: (section == null)
                if (body.isNotEmpty()) lines += FileLine(section = section, done = done, body = body)
            }
        }
    }
    return FileText(number, lines, complete = Section.entries.all { it.title in seen })
}
