package de.morgy93.dran.input

import de.morgy93.dran.data.Repeat
import de.morgy93.dran.data.RepeatUnit
import de.morgy93.dran.data.Section
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters.firstDayOfNextMonth
import java.time.temporal.TemporalAdjusters.firstDayOfNextYear
import java.time.temporal.TemporalAdjusters.lastDayOfMonth
import java.time.temporal.TemporalAdjusters.lastDayOfYear
import java.time.temporal.TemporalAdjusters.next
import java.time.temporal.TemporalAdjusters.nextOrSame
import java.time.temporal.TemporalAdjusters.previous

/** Was in einer schnell getippten oder diktierten Zeile steckt. */
data class Parsed(
    val title: String,
    val section: Section? = null,
    val date: LocalDate? = null,
    val time: LocalTime? = null,
    val repeat: Repeat? = null,
    val since: LocalDate? = null,
    /** „bis Freitag“ soll schon vorher unter „Dran“ stehen, „am Freitag“ erst dann. */
    val deadline: Boolean = false,
    /** Erkannte Stellen im Text, zum Hervorheben und Abwählen. */
    val marks: List<Mark> = emptyList(),
) {
    /** Abschnitt, in den der Eintrag gehört, wenn niemand etwas anderes wählt. */
    fun sectionOn(today: LocalDate): Section = section ?: when {
        date != null && date.isAfter(today) && !deadline -> Section.SPAETER
        else -> Section.DRAN
    }
}

data class Mark(val range: IntRange, val text: String, val kind: Kind) {
    enum class Kind { SECTION, WHEN, SINCE }
}

/**
 * Liest Abschnitt, Datum, Uhrzeit und Wiederholung aus einer deutschen Zeile, zum Beispiel
 * „Warte auf Erstattung, nachhaken in 2 Wochen“ oder „Müll raus jeden Dienstag um sieben“.
 *
 * Stellen aus [ignore] bleiben normaler Text, so lässt sich eine falsche Erkennung abwählen.
 * Mit [sections] = false bleibt auch „warte auf“ stehen.
 */
fun parseQuick(
    text: String,
    now: LocalDateTime,
    ignore: Set<String> = emptySet(),
    sections: Boolean = true,
): Parsed = QuickReader(text, now, ignore).read(sections)

private class QuickReader(
    private val text: String,
    private val now: LocalDateTime,
    private val ignore: Set<String>,
) {
    private val today = now.toLocalDate()
    private val marks = mutableListOf<Mark>()

    /** Der Text, in dem schon Verstandenes überdeckt ist. */
    private val open = StringBuilder(text)

    private var section: Section? = null
    private var date: LocalDate? = null
    private var time: LocalTime? = null
    private var timeStyle = TimeStyle.EXACT
    private var dayPart: LocalTime? = null
    private var repeat: Repeat? = null
    private var since: LocalDate? = null
    private var deadline = false
    private var remindMe = false

    private enum class TimeStyle { EXACT, CLOCK, LOOSE }

    fun read(sections: Boolean): Parsed {
        if (sections) readSection()
        if (section == Section.WARTEN) readSince()
        readTime()
        val fixed = readRepeat()
        if (!fixed && (date == null || repeat != null)) readDate()
        resolveTime()
        return Parsed(
            title = title().ifBlank { text.trim() },
            section = section,
            date = date,
            time = time,
            repeat = repeat,
            since = since,
            deadline = deadline,
            marks = marks.sortedBy { it.range.first },
        )
    }

    // Abschnitt

    private fun readSection() {
        when {
            take(WAIT_START, Mark.Kind.SECTION) { true } -> section = Section.WARTEN
            take(LATER_START, Mark.Kind.SECTION) { true } -> section = Section.SPAETER
            take(LATER_END, Mark.Kind.SECTION) { true } -> section = Section.SPAETER
            take(REMIND_ME, Mark.Kind.WHEN) { true } -> remindMe = true
            WAIT_AROUND.containsMatchIn(open) -> {
                // „Auf Rücksendung warten“
                take(AROUND_FIRST, Mark.Kind.SECTION) { true }
                take(AROUND_LAST, Mark.Kind.SECTION) { true }
                section = Section.WARTEN
            }
        }
    }

    private fun readSince() {
        val _ = take(SINCE_DAY, Mark.Kind.SINCE) {
            since = when (it[1].lowercase()) {
                "heute" -> today
                "gestern" -> today.minusDays(1)
                else -> today.minusDays(2)
            }
            true
        } || take(SINCE_WEEKDAY, Mark.Kind.SINCE) {
            since = today.with(previous(weekday(it[1])))
            true
        } || take(SINCE_SPAN, Mark.Kind.SINCE) {
            since = today.minus(number(it[1]), spanUnit(it[2]))
            true
        } || take(SINCE_NUMERIC, Mark.Kind.SINCE) {
            since = pastDate(it[1].toInt(), it[2].toInt(), it[3])
            since != null
        } || take(SINCE_NAMED, Mark.Kind.SINCE) {
            since = pastDate(it[1].toInt(), month(it[2]), it[3])
            since != null
        }
    }

    // Uhrzeit

    private fun readTime() {
        val instant = take(IN_HALF_HOUR, Mark.Kind.WHEN) { inMinutes(30) } ||
            take(IN_CLOCK_SPAN, Mark.Kind.WHEN) {
                inMinutes(number(it[1]) * if (it[2].startsWith("m", true)) 1 else 60)
            }
        if (instant) return

        val _ = take(CLOCK, Mark.Kind.WHEN) { clock(it[1], it[2], it[3].ifEmpty { it[4] }, TimeStyle.CLOCK) } ||
            take(CLOCK_DIGITS, Mark.Kind.WHEN) { clock(it[1], it[2], it[3], TimeStyle.EXACT) } ||
            take(CLOCK_AROUND, Mark.Kind.WHEN) { looseClock(it[1], it[2], it[3]) } ||
            take(CLOCK_AT, Mark.Kind.WHEN) { looseClock(it[1], "", it[2]) }

        take(DAY_PART_ADVERB, Mark.Kind.WHEN) {
            dayPart = partTime(it[1])
            true
        }
    }

    private fun inMinutes(minutes: Long): Boolean {
        val target = now.plusMinutes(minutes).truncatedTo(ChronoUnit.MINUTES)
        date = target.toLocalDate()
        time = target.toLocalTime()
        return true
    }

    private fun clock(limit: String, hour: String, minute: String, style: TimeStyle): Boolean {
        val h = number(hour).toInt()
        val m = minute.ifEmpty { "0" }.toInt()
        if (h > 24 || m > 59) return false
        time = LocalTime.of(h % 24, m)
        timeStyle = style
        noteDeadline(limit)
        return true
    }

    private fun looseClock(limit: String, fraction: String, hour: String): Boolean {
        val h = number(hour).toInt()
        if (h !in 1..24) return false
        val full = LocalTime.of(h % 24, 0)
        val word = fraction.lowercase()
        time = when {
            word.startsWith("halb") -> full.minusMinutes(30)
            word.startsWith("dreiviertel") -> full.minusMinutes(15)
            word.endsWith("vor") -> full.minusMinutes(15)
            word.endsWith("nach") -> full.plusMinutes(15)
            else -> full
        }
        timeStyle = TimeStyle.LOOSE
        noteDeadline(limit)
        return true
    }

    /** „um acht“ lässt offen, welche Hälfte des Tages gemeint ist. */
    private fun resolveTime() {
        val part = dayPart
        val given = time
        if (given == null) {
            time = part
        } else if (given.hour < 12) {
            val passed = (date ?: today) == today && !given.isAfter(now.toLocalTime())
            val afternoon = when {
                part != null && part.hour >= 22 -> given.hour >= 6
                part != null -> part.hour >= 12
                timeStyle == TimeStyle.LOOSE -> given.hour <= 6 || passed
                timeStyle == TimeStyle.CLOCK -> given.hour in 1..5 || passed
                else -> false
            }
            if (afternoon) time = given.plusHours(12)
        }
        val resolved = time ?: return
        if (date == null) date = if (resolved.isAfter(now.toLocalTime())) today else today.plusDays(1)
    }

    // Wiederholung

    /** Liefert true, wenn damit auch der erste Termin feststeht. */
    private fun readRepeat(): Boolean {
        val onWeekday = take(EVERY_WEEKDAY, Mark.Kind.WHEN) {
            if (it[3].isNotEmpty()) dayPart = partTime(it[3])
            every(if (it[1].isEmpty()) 1 else 2, RepeatUnit.WEEK, today.with(next(weekday(it[2]))))
        } || take(WEEKDAY_ADVERB, Mark.Kind.WHEN) {
            every(1, RepeatUnit.WEEK, today.with(next(weekday(it[1]))))
        }
        if (onWeekday) return true

        val _ = take(EVERY_DAY_PART, Mark.Kind.WHEN) {
            dayPart = partTime(it[1])
            every(1, RepeatUnit.DAY, today)
        } || take(EVERY_N, Mark.Kind.WHEN) {
            val chrono = spanUnit(it[2])
            every(number(it[1]).toInt(), RepeatUnit.entries.first { unit -> unit.chrono == chrono }, today)
        } || take(EVERY_ONE, Mark.Kind.WHEN) {
            val word = it[1].lowercase()
            val unit = when {
                "tag" in word || "täglich" in word -> RepeatUnit.DAY
                "woche" in word || "wöchentlich" in word -> RepeatUnit.WEEK
                "monat" in word -> RepeatUnit.MONTH
                else -> RepeatUnit.YEAR
            }
            every(1, unit, today)
        }
        return false
    }

    private fun every(count: Int, unit: RepeatUnit, first: LocalDate): Boolean {
        if (count < 1) return false
        repeat = Repeat(count, unit, first)
        date = first
        return true
    }

    // Datum

    private fun readDate() {
        val found = take(ISO, Mark.Kind.WHEN) {
            on(it[1], validDate(it[2].toInt(), it[3].toInt(), it[4].toInt()))
        } || take(NUMERIC, Mark.Kind.WHEN) {
            on(it[1], futureDate(it[2].toInt(), it[3].toInt(), it[4]))
        } || take(NAMED, Mark.Kind.WHEN) {
            on(it[1], futureDate(it[2].toInt(), month(it[3]), it[4]))
        } || take(MONTH_PART, Mark.Kind.WHEN) {
            on(it[1], if (it[1].isEmpty() && it[2].isEmpty()) null else monthPart(it[2].lowercase(), month(it[3]), it[4]))
        } || take(IN_SPAN, Mark.Kind.WHEN) {
            on(it[1], today.plus(number(it[2]), spanUnit(it[3])))
        } || take(WEEK_PART, Mark.Kind.WHEN) {
            on(it[1], weekPart(it[2].lowercase(), nextWeek = it[3].isNotEmpty()))
        } || take(MONTH_END, Mark.Kind.WHEN) {
            on(it[1], today.with(if (it[2].contains("monat", true)) lastDayOfMonth() else lastDayOfYear()))
        } || take(NEXT_WEEK_DAY, Mark.Kind.WHEN) {
            on(it[1], monday(1).with(nextOrSame(weekday(it[2]))))
        } || take(NEXT_UNIT, Mark.Kind.WHEN) {
            on(it[1], nextUnit(it[2].lowercase(), it[3].lowercase()))
        } || take(WEEKEND, Mark.Kind.WHEN) {
            on(it[1], if (today.dayOfWeek >= DayOfWeek.SATURDAY) today else today.with(next(DayOfWeek.SATURDAY)))
        } || take(WEEKDAY, Mark.Kind.WHEN) {
            if (it[4].isNotEmpty()) dayPart = partTime(it[4])
            on(it[1], today.with(next(weekday(it[3]))).plusWeeks(if (it[2].startsWith("ü", true)) 1 else 0))
        } || take(WEEKDAY_SHORT, Mark.Kind.WHEN) {
            on(it[1], today.with(next(DayOfWeek.of(SHORT_DAYS.indexOf(it[2].lowercase()) + 1))))
        } || take(RELATIVE, Mark.Kind.WHEN) {
            if (it[3].isNotEmpty()) dayPart = partTime(it[3])
            on(it[1], today.plusDays(when (it[2].lowercase()) { "morgen" -> 1; "übermorgen" -> 2; else -> 0 }))
        } || take(DAY_ONLY, Mark.Kind.WHEN) {
            on(it[1], nextDayOfMonth(it[2].toInt()))
        }
        if (found) repeat = repeat?.copy(anchor = date!!)
    }

    private fun on(limit: String, day: LocalDate?): Boolean {
        if (day == null) return false
        date = day
        noteDeadline(limit)
        return true
    }

    private fun noteDeadline(limit: String) {
        if (limit.isNotEmpty()) deadline = true
    }

    private fun monday(weeks: Long) = today.with(nextOrSame(DayOfWeek.MONDAY)).let {
        if (it == today) it.plusWeeks(weeks) else it.plusWeeks(weeks - 1)
    }

    private fun weekPart(part: String, nextWeek: Boolean): LocalDate {
        val day = when (part) {
            "anfang" -> DayOfWeek.MONDAY
            "mitte" -> DayOfWeek.WEDNESDAY
            else -> DayOfWeek.FRIDAY
        }
        return if (nextWeek) monday(1).with(nextOrSame(day)) else today.with(nextOrSame(day))
    }

    private fun nextUnit(which: String, unit: String): LocalDate {
        val skip = if (which.startsWith("ü")) 1L else 0L
        return when (unit) {
            "woche" -> monday(1 + skip)
            "monat" -> today.with(firstDayOfNextMonth()).plusMonths(skip)
            else -> today.with(firstDayOfNextYear()).plusYears(skip)
        }
    }

    private fun monthPart(part: String, month: Int, year: String): LocalDate? {
        val day = if (part == "mitte") 15 else 1
        if (part != "ende") return futureDate(day, month, year)
        val end = validDate(if (year.isEmpty()) today.year else fullYear(year), month, 1)?.with(lastDayOfMonth())
        return if (year.isEmpty() && end?.isBefore(today) == true) end.plusYears(1).with(lastDayOfMonth()) else end
    }

    private fun futureDate(day: Int, month: Int, year: String): LocalDate? {
        if (year.isNotEmpty()) return validDate(fullYear(year), month, day)
        // Der 29. Februar darf auf das nächste Schaltjahr warten.
        return (today.year..today.year + 8).firstNotNullOfOrNull { candidate ->
            validDate(candidate, month, day)?.takeUnless { it.isBefore(today) }
        }
    }

    private fun pastDate(day: Int, month: Int, year: String): LocalDate? {
        if (year.isNotEmpty()) return validDate(fullYear(year), month, day)
        return validDate(today.year, month, day)?.let { if (it.isAfter(today)) it.minusYears(1) else it }
    }

    private fun nextDayOfMonth(day: Int): LocalDate? = (0L..12L).firstNotNullOfOrNull { ahead ->
        val month = YearMonth.from(today).plusMonths(ahead)
        validDate(month.year, month.monthValue, day)?.takeIf { it.isAfter(today) }
    }

    // Werkzeug

    /**
     * Sucht [regex] im noch offenen Text. Sagt [use] ja, ist die Stelle verstanden und wird überdeckt.
     * [use] bekommt die Gruppen des Treffers.
     */
    private fun take(regex: Regex, kind: Mark.Kind, use: (List<String>) -> Boolean): Boolean {
        val match = regex.findAll(open).firstOrNull { cut(it.range).lowercase() !in ignore } ?: return false
        if (!use(match.groupValues)) return false
        val range = trim(match.range)
        marks += Mark(range, text.substring(range), kind)
        for (index in range) open[index] = TAKEN
        return true
    }

    private fun cut(range: IntRange) = text.substring(trim(range))

    private fun trim(range: IntRange): IntRange {
        var (first, last) = range.first to range.last
        while (first < last && text[first] in EDGE) first++
        while (last > first && text[last] in EDGE) last--
        return first..last
    }

    private fun title(): String {
        var title = open.toString().replace(TAKEN_RUN, " ").replace(SPACE_BEFORE_COMMA, ",").trim(*EDGE)
        if (section == Section.WARTEN) title = title.replace(LEADING_ON, "")
        if (remindMe) title = title.replace(LEADING_THAT, "")
        return title.trim(*EDGE).replaceFirstChar { it.uppercaseChar() }
    }
}

private const val TAKEN = '\u0001'
private val EDGE = charArrayOf(' ', ',', ';', ':', '-', '–', '\t', '\n')
private val SHORT_DAYS = listOf("mo", "di", "mi", "do", "fr", "sa", "so")

private fun validDate(year: Int, month: Int, day: Int): LocalDate? =
    if (month in 1..12 && day in 1..YearMonth.of(year, month).lengthOfMonth()) LocalDate.of(year, month, day) else null

private fun fullYear(year: String): Int = year.toInt().let { if (it < 100) 2000 + it else it }

private fun number(word: String): Long = word.toLongOrNull() ?: when (val w = word.lowercase()) {
    "zwei" -> 2
    "drei", "paar", "ein paar" -> 3
    "vier" -> 4
    "fünf" -> 5
    "sechs" -> 6
    "sieben" -> 7
    "acht" -> 8
    "neun" -> 9
    "zehn" -> 10
    "elf" -> 11
    "zwölf" -> 12
    else -> if (w.startsWith("ein")) 1 else 0
}

private fun spanUnit(word: String): ChronoUnit = when (word.first().lowercaseChar()) {
    't' -> ChronoUnit.DAYS
    'w' -> ChronoUnit.WEEKS
    'm' -> ChronoUnit.MONTHS
    else -> ChronoUnit.YEARS
}

private fun weekday(word: String): DayOfWeek = when (word.lowercase().take(3)) {
    "mon" -> DayOfWeek.MONDAY
    "die" -> DayOfWeek.TUESDAY
    "mit" -> DayOfWeek.WEDNESDAY
    "don" -> DayOfWeek.THURSDAY
    "fre" -> DayOfWeek.FRIDAY
    "sam" -> DayOfWeek.SATURDAY
    else -> if (word.startsWith("sonna", true)) DayOfWeek.SATURDAY else DayOfWeek.SUNDAY
}

private fun month(word: String): Int = when (word.lowercase().take(3)) {
    "jan", "jän" -> 1
    "feb" -> 2
    "mär", "mrz" -> 3
    "apr" -> 4
    "mai" -> 5
    "jun" -> 6
    "jul" -> 7
    "aug" -> 8
    "sep" -> 9
    "okt" -> 10
    "nov" -> 11
    else -> 12
}

private fun partTime(word: String): LocalTime = LocalTime.of(
    when (word.lowercase().removeSuffix("s")) {
        "früh", "morgen" -> 8
        "vormittag" -> 10
        "mittag" -> 12
        "nachmittag" -> 15
        "abend" -> 19
        else -> 22
    },
    0,
)

// Muster. A und Z sind Wortgrenzen, für die auch Umlaute Buchstaben sind.

private const val A = """(?<![\p{L}\p{N}])"""
private const val Z = """(?![\p{L}\p{N}])"""
private const val COUNT =
    """(\d{1,3}|ein paar|paar|ein(?:e[mnrs]?)?|zwei|drei|vier|fünf|sechs|sieben|acht|neun|zehn|elf|zwölf)"""
private const val HOUR = """(\d{1,2}|eins?|zwei|drei|vier|fünf|sechs|sieben|acht|neun|zehn|elf|zwölf)"""
private const val SPAN = """(tage?n?|wochen?|monate?n?|jahre?n?)"""
private const val DAY = """(montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonnabend|sonntag)"""
private const val PART = """(früh|morgen|vormittag|mittag|nachmittag|abend|nacht)"""
private const val MONTH =
    """(januar|jänner|februar|märz|april|mai|juni|juli|august|september|oktober|november|dezember|jan|feb|mär|mrz|apr|jun|jul|aug|sept|sep|okt|nov|dez)"""

/** „nachhaken bis spätestens …“ verschwindet mit dem Datum. Gruppe 1 ist nur bei einer Frist gefüllt. */
private const val LIMIT =
    """(?:(?:und\s+)?(?:dann\s+)?(?:nachhaken|nachfragen|nachfassen|erinnern)\s+)?(?:(bis\s+spätestens|spätestens\s+bis|spätestens|bis)\s+)?"""
private const val PRE = """$LIMIT(?:(?:zum|am|ab|den|dem)\s+)*"""

private fun rx(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

private val TAKEN_RUN = Regex("""[\s$TAKEN]+""")
private val SPACE_BEFORE_COMMA = Regex(""" (?=,)""")
private val LEADING_ON = rx("""^auf\s+""")
private val LEADING_THAT = rx("""^(?:daran|an|dass\s+ich)\s*,?\s+""")

private val WAIT_START = rx("""^\s*(?:ich\s+)?(?:warten?|wartet)(?:\s+(?:immer\s+)?noch)?(?:\s+auf)?$Z""")
private val WAIT_AROUND = rx("""^\s*(?:noch\s+)?auf\s.+\swarten$Z""")
private val AROUND_FIRST = rx("""^\s*(?:noch\s+)?auf$Z""")
private val AROUND_LAST = rx("""${A}warten$Z""")
private val LATER_START = rx("""^\s*(?:irgendwann(?:\s+mal)?|später(?:\s+mal)?|eines\s+tages|bei\s+gelegenheit)$Z""")
private val LATER_END = rx("""$A(?:irgendwann(?:\s+mal)?|später\s+mal|bei\s+gelegenheit)\s*$""")
private val REMIND_ME = rx("""^\s*(?:bitte\s+)?erinnere?\s+mich(?:\s+bitte)?$Z""")

private val SINCE_DAY = rx("""${A}seit\s+(heute|vorgestern|gestern)$Z""")
private val SINCE_WEEKDAY = rx("""${A}seit\s+(?:letzte[mn]\s+|dem\s+)?$DAY$Z""")
private val SINCE_SPAN = rx("""${A}seit\s+$COUNT\s+$SPAN$Z""")
private val SINCE_NUMERIC = rx("""${A}seit\s+(?:dem\s+)?(\d{1,2})\.\s?(\d{1,2})\.?(\d{4}|\d{2})?$Z""")
private val SINCE_NAMED = rx("""${A}seit\s+(?:dem\s+)?(\d{1,2})\.?\s+$MONTH\.?(?:\s+(\d{4}))?$Z""")

private const val NO_UNIT =
    """(?!\s*(?:euro|€|%|prozent|grad|kg|km|cm|mm|meter|liter|stück|cent|minuten|stunden|tage|wochen|monate|jahre)$Z)"""
private const val AT = """(?:(bis\s+spätestens|spätestens|bis)\s+)?(?:(?:um|gegen|ab|ca\.?|circa|punkt)\s+)*"""
private val IN_HALF_HOUR = rx("""${A}in\s+(?:einer\s+|'?ner\s+)?halben\s+stunde$Z""")
private val IN_CLOCK_SPAN = rx("""${A}in\s+$COUNT\s*(minuten?|min|stunden?|std|h)$Z""")
private val CLOCK = rx("""$A$AT$HOUR(?:[:.](\d{2}))?\s*uhr(?:\s+(\d{2}))?$Z""")
private val CLOCK_DIGITS = rx("""$A$AT(\d{1,2}):(\d{2})(?![\p{L}\p{N}:])""")
private val CLOCK_AROUND = rx("""$A$AT(viertel\s+vor|viertel\s+nach|dreiviertel|halb)\s+$HOUR$Z""")
private val CLOCK_AT = rx("""$A(?:(bis\s+spätestens|spätestens|bis)\s+)?(?:um|gegen)\s+(?:punkt\s+)?$HOUR(?![\p{L}\p{N}]|[.,:]\d)$NO_UNIT""")
private val DAY_PART_ADVERB = rx("""$A(morgens|vormittags|mittags|nachmittags|abends|nachts)$Z""")

private val EVERY_WEEKDAY = rx("""${A}jeden\s+(?:(zweiten|2\.)\s+)?$DAY\s*$PART?$Z""")
private val WEEKDAY_ADVERB = rx("""${A}(montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonnabend|sonntag)s$Z""")
private val EVERY_DAY_PART = rx("""${A}jeden\s+$PART$Z""")
private val EVERY_N = rx("""${A}alle\s+$COUNT\s+$SPAN$Z""")
private val EVERY_ONE =
    rx("""${A}(jeden\s+tag|täglich|jede\s+woche|wöchentlich|jeden\s+monat|monatlich|jedes\s+jahr|jährlich)$Z""")

private val ISO = rx("""$A$PRE(\d{4})-(\d{2})-(\d{2})$Z""")
private val NUMERIC = rx("""$A$PRE(\d{1,2})\.\s?(\d{1,2})\.(?:\s?(\d{4}|\d{2}))?$Z""")
private val NAMED = rx("""$A$PRE(\d{1,2})\.?\s+$MONTH\.?(?:\s+(\d{4}))?$Z""")
private val MONTH_PART = rx("""$A$LIMIT(?:(anfang|mitte|ende|im)\s+)?$MONTH(?:\s+(\d{4}))?$Z""")
private val IN_SPAN = rx("""$A$LIMIT(?:in|nach)\s+$COUNT\s+$SPAN$Z""")
private val WEEK_PART = rx("""$A$LIMIT(anfang|mitte|ende)\s+(?:(nächster|kommender)\s+|(?:der|dieser)\s+)?woche$Z""")
private val MONTH_END = rx("""$A$PRE(ende\s+(?:des|dieses)\s+(?:monats|jahres)|monatsende|jahresende)$Z""")
private val NEXT_WEEK_DAY = rx("""$A$LIMIT(?:nächste|kommende)\s+woche\s+(?:am\s+)?$DAY$Z""")
private val NEXT_UNIT = rx("""$A$LIMIT(nächste[nrs]?|kommende[nrs]?|übernächste[nrs]?)\s+(woche|monat|jahr)$Z""")
private val WEEKEND = rx("""$A$LIMIT(?:(?:am|zum|übers|dieses|nächstes|kommendes)\s+)*wochenende$Z""")

/** „für Freitag“ oder „von Montag“ beschreibt eher die Sache als den Termin. */
private const val NOT_ABOUT = """(?<!für )(?<!für den )(?<!vom )(?<!von )(?<!letzten )(?<!seit )"""
private val WEEKDAY = rx("""$NOT_ABOUT$A$PRE(?:(nächste[nr]?|kommenden?|diesen?|übernächste[nr]?)\s+)?$DAY\s*$PART?$Z""")
private val WEEKDAY_SHORT = rx("""$A(?:(bis)\s+|(?:am|ab)\s+)(mo|di|mi|do|fr|sa|so(?=\.?\s*(?:$|[,;\u0001])))\.?$Z""")
private val RELATIVE = rx("""(?<!guten )(?<!jeden )(?<!am )$NOT_ABOUT$A$LIMIT(?:ab\s+)?(heute|heut|übermorgen|morgen)(?:\s+$PART)?$Z""")
private val DAY_ONLY =
    rx("""$A$LIMIT(?:am|zum|ab\s+dem)\s+(\d{1,2})\.(?!\s?\d)(?!\s*(?:advent|geburtstag|stock|platz|klasse|mal|etage)$Z)""")
