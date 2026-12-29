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
import java.time.temporal.TemporalAdjusters.previousOrSame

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
 * Mit [sections] = false bleibt auch „warte auf“ stehen. Ein vergangenes Datum zählt nur mit [past]:
 * „Rechnung 15.11.2026 bezahlen“ meint keinen Termin, „(15.11.2026)“ in der Textdatei schon.
 */
fun parseQuick(
    text: String,
    now: LocalDateTime,
    ignore: Set<String> = emptySet(),
    sections: Boolean = true,
    past: Boolean = false,
): Parsed = QuickReader(text, now, ignore, past).read(sections)

private class QuickReader(
    private val text: String,
    private val now: LocalDateTime,
    private val ignore: Set<String>,
    private val past: Boolean,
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

    /** Nennt die Wiederholung ihren Tag selbst wie bei „jeden Dienstag“ oder „jeden 1.“, fehlt kein Datum mehr. */
    private var repeatNamesDay = false

    /** Der Tag aus „jeden Dienstag“. */
    private var repeatDay: DayOfWeek? = null

    /** Der erste Termin der Wiederholung, falls es für heute schon zu spät ist. */
    private var restart: LocalDate? = null

    /** Der Termin steht ausdrücklich im Text und ergibt sich nicht nur aus der Wiederholung. */
    private var dated = false
    private var since: LocalDate? = null
    private var deadline = false
    private var remindMe = false

    /** „heute um 24 Uhr“ und „heute Nacht um 2“ gehören schon zum Tag danach. */
    private var nextDay = false

    /** Wie sehr offenbleibt, ob vormittags oder nachmittags: „9:00“, „von 9 bis 10 Uhr“, „9 Uhr“, „um neun“. */
    private enum class TimeStyle { EXACT, START, CLOCK, LOOSE }

    fun read(sections: Boolean): Parsed {
        PLAIN_TEXT.forEach(::keep)
        if (sections) readSection()
        if (section == Section.WARTEN) readSince()
        readTime()
        readRepeat()
        if (repeatNamesDay) readStart() else if (date == null || repeat != null) readDate()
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
        val instant = take(IN_PART_HOURS, Mark.Kind.WHEN) {
            inMinutes(
                when (it[1].lowercase()) {
                    "viertel" -> 15
                    "halben" -> 30
                    "dreiviertel" -> 45
                    "zweieinhalb" -> 150
                    else -> 90
                },
            )
        } || take(IN_CLOCK_SPAN, Mark.Kind.WHEN) {
            inMinutes(number(it[1]) * if (it[2].startsWith("m", true)) 1 else 60)
        }
        if (instant) return

        val fromTo = take(FROM_TO, Mark.Kind.WHEN, keep = true) {
            // „von 5 bis 14 Uhr“ fängt morgens an, „von 3 bis 5 Uhr“ eher am Nachmittag.
            val exact = number(it[3]) > 12 || number(it[3]) <= number(it[1])
            clock("", it[1], it[2], if (exact) TimeStyle.EXACT else TimeStyle.START)
        }
        keep(FROM_TO)

        val _ = fromTo ||
            take(CLOCK_OFFSET, Mark.Kind.WHEN) { offsetClock(it[1], it[2], it[3], it[4], it[5]) } ||
            take(CLOCK, Mark.Kind.WHEN) { clock(it[1], it[2], it[3].ifEmpty { it[4] }, TimeStyle.CLOCK) } ||
            take(CLOCK_DIGITS, Mark.Kind.WHEN) { clock(it[1], it[2], it[3], TimeStyle.EXACT) } ||
            take(CLOCK_DOT, Mark.Kind.WHEN) { clock(it[1], it[2], it[3], TimeStyle.CLOCK) } ||
            take(CLOCK_AROUND, Mark.Kind.WHEN) { looseClock(it[1], it[2], it[3]) } ||
            take(CLOCK_AT, Mark.Kind.WHEN) { looseClock(it[1], "", it[2]) }

        take(DAY_PART_ADVERB, Mark.Kind.WHEN) {
            dayPart = partTime(it[1].ifEmpty { it[2] })
            true
        }
    }

    private fun inMinutes(minutes: Long): Boolean {
        val target = now.plusMinutes(minutes).truncatedTo(ChronoUnit.MINUTES)
        date = target.toLocalDate()
        time = target.toLocalTime()
        dated = true
        return true
    }

    private fun clock(limit: String, hour: String, minute: String, style: TimeStyle): Boolean {
        val h = number(hour).toInt()
        val m = minute.ifEmpty { "0" }.toInt()
        if (h > 24 || m > 59) return false
        time = LocalTime.of(h % 24, m)
        nextDay = h == 24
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

    /** „um 5 vor 12“ */
    private fun offsetClock(limit: String, minutes: String, side: String, fraction: String, hour: String): Boolean {
        if (!looseClock(limit, fraction, hour)) return false
        time = time?.plusMinutes(if (side.equals("vor", true)) -number(minutes) else number(minutes))
        return true
    }

    /** „um acht“ lässt offen, welche Hälfte des Tages gemeint ist. */
    private fun resolveTime() {
        val part = dayPart
        val given = time
        if (given == null) {
            time = part
        } else if (given.hour in 1..11) {
            // „Jeden Tag um 8“ heißt auch dann morgens, wenn es für heute schon zu spät ist.
            val passed = repeat == null && (date ?: today) == today && !given.isAfter(now.toLocalTime())
            val afternoon = when {
                part != null && part.hour >= 22 -> given.hour >= 6
                part != null -> part.hour >= 12
                timeStyle == TimeStyle.LOOSE -> given.hour <= 6 || passed
                timeStyle == TimeStyle.CLOCK -> given.hour in 1..5 || passed
                timeStyle == TimeStyle.START -> given.hour in 1..5
                else -> false
            }
            if (afternoon) time = given.plusHours(12) else if (part != null && part.hour >= 22) nextDay = true
        }
        val resolved = time ?: return
        val passed = !resolved.isAfter(now.toLocalTime())
        val later = restart
        if (nextDay) {
            date = (date ?: today).plusDays(1)
        } else if (date == null) {
            date = if (passed) today.plusDays(1) else today
        } else if (passed && date == today && !dated && later != null) {
            date = later
            repeat = repeat?.copy(anchor = later)
        }
    }

    // Wiederholung

    private fun readRepeat() {
        val _ = take(EVERY_N_WEEKDAY, Mark.Kind.WHEN) {
            everyWeekday(number(it[1]).toInt(), weekday(it[2]))
        } || take(EVERY_WEEKDAY, Mark.Kind.WHEN) {
            if (it[3].isNotEmpty()) dayPart = partTime(it[3])
            everyWeekday(if (it[1].isEmpty()) 1 else 2, weekday(it[2]))
        } || take(WEEKDAY_ADVERB, Mark.Kind.WHEN) {
            everyWeekday(1, weekday(it[1]))
        } || take(EVERY_WEEKEND, Mark.Kind.WHEN) {
            everyWeekday(1, DayOfWeek.SATURDAY)
        } || take(EVERY_MONTH_DAY, Mark.Kind.WHEN) {
            // Eine der drei Gruppen ist gefüllt, „jeden Ersten“ ohne Ziffer.
            everyMonthDay((it[1] + it[2] + it[3]).removeSuffix(".").toIntOrNull() ?: 1)
        } || take(EVERY_DAY_PART, Mark.Kind.WHEN) {
            dayPart = partTime(it[1])
            every(1, RepeatUnit.DAY)
        } || take(EVERY_N, Mark.Kind.WHEN) {
            every(number(it[1]).toInt(), repeatUnit(it[2]))
        } || take(EVERY_OTHER, Mark.Kind.WHEN) {
            every(2, repeatUnit(it[1]))
        } || take(EVERY_ONE, Mark.Kind.WHEN) {
            val word = it[1].lowercase()
            when {
                "viertel" in word || "quartal" in word -> every(3, RepeatUnit.MONTH)
                "halb" in word -> every(6, RepeatUnit.MONTH)
                "tag" in word || "täglich" in word -> every(1, RepeatUnit.DAY)
                "woche" in word || "wöchentlich" in word -> every(1, RepeatUnit.WEEK)
                "monat" in word -> every(1, RepeatUnit.MONTH)
                else -> every(1, RepeatUnit.YEAR)
            }
        }
    }

    private fun everyWeekday(count: Int, day: DayOfWeek): Boolean {
        repeatDay = day
        repeatNamesDay = true
        return every(count, RepeatUnit.WEEK, today.with(nextOrSame(day)), today.with(next(day)))
    }

    private fun everyMonthDay(day: Int): Boolean {
        val following = nextDayOfMonth(day) ?: return false
        repeatNamesDay = true
        return every(1, RepeatUnit.MONTH, if (day == today.dayOfMonth) today else following, following)
    }

    /** Fängt mit [first] an. Ist es dafür heute schon zu spät, mit [second]. */
    private fun every(count: Int, unit: RepeatUnit, first: LocalDate = today, second: LocalDate = today.plusDays(1)): Boolean {
        if (count < 1) return false
        repeat = Repeat(count, unit, first)
        date = first
        restart = second
        return true
    }

    // Datum

    private fun readCalendarDate() = take(ISO, Mark.Kind.WHEN) {
        on(it[1], validDate(it[2].toInt(), it[3].toInt(), it[4].toInt()))
    } || take(NUMERIC, Mark.Kind.WHEN) {
        on(it[1], futureDate(it[2].toInt(), it[3].toInt(), it[4]))
    } || take(NAMED, Mark.Kind.WHEN) {
        on(it[1], futureDate(it[2].toInt(), month(it[3]), it[4]))
    }

    /** „jeden Dienstag ab dem 10.1.“ fängt am ersten Dienstag an. Ohne „ab“ gilt genau dieser Tag, so schreibt es die Textdatei. */
    private fun readStart() {
        dated = readCalendarDate()
        val given = date
        if (!dated || given == null) return
        val day = repeatDay
        val first = if (day != null && FROM.containsMatchIn(marks.last().text)) given.with(nextOrSame(day)) else given
        date = first
        repeat = repeat?.copy(anchor = if (day != null) first.with(previousOrSame(day)) else first)
    }

    private fun readDate() {
        dated = readCalendarDate() || take(MONTH_PART, Mark.Kind.WHEN) {
            on(it[1], if (it[1].isEmpty() && it[2].isEmpty()) null else monthPart(it[2].lowercase(), month(it[3]), it[4]))
        } || take(PART_OF_MONTH, Mark.Kind.WHEN) {
            on(it[1], partOfMonth(it[2].lowercase(), if (it[3].isEmpty()) today else today.with(firstDayOfNextMonth())))
        } || take(DAY_IN_SPAN, Mark.Kind.WHEN) {
            on(it[1], day(it[2]).plus(number(it[3]), spanUnit(it[4])))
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
        } || take(EITHER_DAY, Mark.Kind.WHEN) {
            on(it[1], day(it[2]))
        } || take(WEEKDAY, Mark.Kind.WHEN) {
            if (it[4].isNotEmpty()) dayPart = partTime(it[4])
            on(it[1], today.with(next(weekday(it[3]))).plusWeeks(if (it[2].startsWith("ü", true)) 1 else 0))
        } || take(WEEKDAY_SHORT, Mark.Kind.WHEN) {
            on(it[1], today.with(next(shortWeekday(it[2]))))
        } || take(WEEKDAY_SHORT_AND_TIME, Mark.Kind.WHEN) {
            on("", today.with(next(shortWeekday(it[1]))))
        } || take(RELATIVE, Mark.Kind.WHEN) {
            if (it[3].isNotEmpty()) dayPart = partTime(it[3])
            on(it[1], day(it[2]))
        } || take(DAY_ONLY, Mark.Kind.WHEN) {
            on(it[1], nextDayOfMonth(it[2].toInt()))
        }
        if (dated) repeat = repeat?.copy(anchor = date!!)
    }

    private fun on(limit: String, day: LocalDate?): Boolean {
        if (day == null || day.isBefore(today) && !past) return false
        date = day
        noteDeadline(limit)
        return true
    }

    private fun noteDeadline(limit: String) {
        if (limit.isNotEmpty()) deadline = true
    }

    /** „heute“, „morgen“, „übermorgen“ oder ein Wochentag. */
    private fun day(word: String): LocalDate = when {
        word.startsWith("heut", true) -> today
        word.equals("morgen", true) -> today.plusDays(1)
        word.equals("übermorgen", true) -> today.plusDays(2)
        else -> today.with(next(weekday(word)))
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

    private fun partOfMonth(part: String, within: LocalDate): LocalDate {
        if (part == "ende") return within.with(lastDayOfMonth())
        val day = within.withDayOfMonth(if (part == "mitte") 15 else 1)
        return if (day.isBefore(today)) day.plusMonths(1) else day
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
     * [use] bekommt die Gruppen des Treffers. Mit [keep] steht sie trotzdem weiter im Titel.
     */
    private fun take(regex: Regex, kind: Mark.Kind, keep: Boolean = false, use: (List<String>) -> Boolean): Boolean {
        val match = regex.findAll(open).firstOrNull { cut(it.range).lowercase() !in ignore } ?: return false
        if (!use(match.groupValues)) return false
        val range = trim(match.range)
        marks += Mark(range, text.substring(range), kind)
        cover(range, if (keep) KEPT else TAKEN)
        return true
    }

    /** Nimmt [regex] von der Suche aus, im Titel bleibt die Stelle stehen. */
    private fun keep(regex: Regex) = regex.findAll(open.toString()).forEach { cover(it.range, KEPT) }

    private fun cover(range: IntRange, with: Char) {
        for (index in range) open[index] = with
    }

    private fun cut(range: IntRange) = text.substring(trim(range))

    private fun trim(range: IntRange): IntRange {
        var (first, last) = range.first to range.last
        while (first < last && text[first] in EDGE) first++
        while (last > first && text[last] in EDGE) last--
        return first..last
    }

    private fun title(): String {
        val left = open.mapIndexed { index, char -> if (char == KEPT) text[index] else char }.joinToString("")
        var title = left.replace(TAKEN_RUN, " ").replace(SPACE_BEFORE_COMMA, ",").trim(*EDGE)
        if (section == Section.WARTEN) title = title.replace(LEADING_ON, "")
        if (remindMe) title = title.replace(LEADING_THAT, "")
        return title.trim(*EDGE).replaceFirstChar { it.uppercaseChar() }
    }
}

private const val TAKEN = '\u0001'
private const val KEPT = '\u0002'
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
    "zwanzig" -> 20
    else -> if (w.startsWith("ein")) 1 else 0
}

private fun spanUnit(word: String): ChronoUnit = repeatUnit(word).chrono

private fun repeatUnit(word: String): RepeatUnit = when (word.first().lowercaseChar()) {
    't' -> RepeatUnit.DAY
    'w' -> RepeatUnit.WEEK
    'm' -> RepeatUnit.MONTH
    else -> RepeatUnit.YEAR
}

private fun shortWeekday(word: String): DayOfWeek = DayOfWeek.of(SHORT_DAYS.indexOf(word.lowercase()) + 1)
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
private const val DAYS = "montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonnabend|sonntag"
private const val DAY = "($DAYS)"
private const val PART = """(früh|morgen|vormittag|mittag|nachmittag|abend|nacht)"""
private const val MONTHS =
    "januar|jänner|februar|märz|april|mai|juni|juli|august|september|oktober|november|dezember|jan|feb|mär|mrz|apr|jun|jul|aug|sept|sep|okt|nov|dez"
private const val MONTH = "($MONTHS)"

/** „nachhaken bis spätestens …“ verschwindet mit dem Datum. Gruppe 1 ist nur bei einer Frist gefüllt. */
private const val LIMIT =
    """(?:(?:und\s+)?(?:dann\s+)?(?:nachhaken|nachfragen|nachfassen|erinnern)\s+)?(?:(bis\s+spätestens|spätestens\s+bis|spätestens|bis)\s+)?"""
private const val PRE = """$LIMIT(?:(?:zum|am|ab|den|dem)\s+)*"""

/** „für Freitag“, „von Montag“ oder „vom 3.12.“ beschreibt eher die Sache als den Termin. */
private const val NOT_ABOUT =
    "(?<!für )(?<!für den )(?<!vom )(?<!von )(?<!vor )(?<!vor dem )(?<!nach )(?<!nach dem )(?<!letzten )(?<!seit )(?<!frau )(?<!herr )(?<!herrn )"

private fun rx(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

private const val ANY_DATE =
    """\d{1,2}\.(?:\s?\d{1,2}\.(?:\d{4}|\d{2}|\s\d{4})?|\s?(?:$MONTHS)\.?(?:\s+\d{4})?)?"""

/** Klingt nach Termin, gehört aber zur Sache oder lässt sich so nicht wiederholen. */
private val PLAIN_TEXT = listOf(
    // „vom 3.5. bis 17.5.“, „3.–17. Mai“, „am 1. und 15.“
    rx("""$A(?:vom\s+)?$ANY_DATE\s*(?:bis(?:\s+zum)?|und|oder|-|–|/)\s*$ANY_DATE$Z"""),
    // „im Oktober und April“
    rx("""$A(?:(?:von|im|ab)\s+)?(?:$MONTHS)\s*(?:bis|und|oder|-|–|/)\s*(?:im\s+)?(?:$MONTHS)$Z"""),
    // „von Freitag bis Sonntag“, „montags und mittwochs“
    rx("""$A(?:(?:von|jeden)\s+)?(?:$DAYS)s?(?:\s*(?:,|\+|&|/|-|–|und|bis)\s*(?:jeden\s+)?(?:$DAYS)s?)+$Z"""),
    // „jeden ersten Montag im Monat“
    rx("""$A(?:(?:jeden|am|den)\s+)?(?:ersten|zweiten|dritten|vierten|letzten|\d\.)\s+(?:$DAYS)\s+(?:im|des|eines)\s+(?:(?:jeden\s+)?monats?|$MONTHS)$Z"""),
)

private val TAKEN_RUN = Regex("""[\s$TAKEN]+""")
private val SPACE_BEFORE_COMMA = Regex(""" (?=,)""")
private val LEADING_ON = rx("""^auf\s+""")
private val LEADING_THAT = rx("""^(?:(?:dran|daran|an)\s*,?\s+)?(?:dass\s+ich\s+)?""")

private val WAIT_START = rx("""^\s*(?:ich\s+)?(?:noch\s+)?(?:wartet|(?:er)?warten?)(?:\s+(?:immer\s+)?noch)?(?:\s+auf)?$Z""")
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
    """(?!\s*(?:euro|€|cent|%|prozent|punkte?|grad|kg|kilo(?:gramm)?|g|gramm|pfund|km|kilometer|m|meter|cm|zentimeter|mm|millimeter|l|liter|stück|mal|seiten?|stufen?|nummern?|größen?|plätze|sekunden?|minuten?|stunden?|tage?|wochen?|monate?|jahre?)$Z)"""
private const val AT = """(?:(bis\s+spätestens|spätestens|bis)\s+)?(?:(?:um|gegen|ab|ca\.?|circa|punkt)\s+)*"""
private val IN_PART_HOURS = rx("""${A}in\s+(?:einer\s+|'?ner\s+)?(viertel|halben|dreiviertel|anderthalb|eineinhalb|zweieinhalb)\s*stunden?$Z""")
private val IN_CLOCK_SPAN = rx("""${A}in\s+$COUNT\s*(minuten?|min|stunden?|std|h)$Z""")
private val FROM_TO =
    rx("""$A(?:(?:von|zwischen)\s+)?$HOUR(?:[:.](\d{2}))?(?:\s*uhr)?\s*(?:bis|und|-|–)\s*$HOUR(?:(?:[:.]\d{2})?\s*uhr|:\d{2})$Z(?!:)""")
private val CLOCK = rx("""$A$AT$HOUR(?:[:.](\d{2}))?\s*uhr(?:\s+(\d{2}))?$Z""")
private val CLOCK_DIGITS = rx("""$A$AT(\d{1,2}):(\d{2})(?![\p{L}\p{N}:])""")
private val CLOCK_DOT =
    rx("""$A(?:(bis\s+spätestens|spätestens|bis)\s+)?(?:um|gegen)\s+(\d{1,2})\.(\d{2})(?![\p{L}\p{N}:]|\.\d)$NO_UNIT""")
private val CLOCK_OFFSET =
    rx("""$A(?:(bis\s+spätestens|spätestens|bis)\s+)?(?:um|gegen)\s+(\d{1,2}|fünf|zehn|zwanzig)\s+(vor|nach)\s+(halb\s+)?$HOUR(?:\s*uhr)?$Z""")
private val CLOCK_AROUND = rx("""$A$AT(viertel\s+vor|viertel\s+nach|dreiviertel|halb)\s+$HOUR$Z""")
private val CLOCK_AT = rx("""$A(?:(bis\s+spätestens|spätestens|bis)\s+)?(?:um|gegen)\s+(?:punkt\s+)?$HOUR(?![\p{L}\p{N}]|[.,:]\d)$NO_UNIT""")
private val DAY_PART_ADVERB =
    rx("""$A(?:(morgens|vormittags|mittags|nachmittags|abends|nachts)|am\s+(morgen|vormittag|mittag|nachmittag|abend))$Z""")

private val EVERY_N_WEEKDAY = rx("""${A}alle\s+$COUNT\s+wochen\s+(?:(?:am|immer)\s+)?${DAY}s?$Z""")
private val EVERY_WEEKDAY = rx("""${A}(?:jeden|jede\s+woche(?:\s+am)?)\s+(?:(zweiten|2\.)\s+)?$DAY\s*$PART?$Z""")
private val WEEKDAY_ADVERB = rx("""$A(?:immer\s+)?${DAY}s$Z""")
private val EVERY_WEEKEND = rx("""${A}jedes\s+wochenende$Z""")

/** „am 1. jeden Monats“, „immer am 1.“, „jeden 1. im Monat“ */
private val EVERY_MONTH_DAY = rx(
    """$A(?:(?:am|zum)\s+(\d{1,2})\.\s+(?:eines\s+)?jede[ns]\s+monats""" +
        """|immer\s+(?:am|zum)\s+(\d{1,2})\.(?!\s?\d|\s?(?:$MONTHS)$Z)""" +
        """|jeden\s+(\d{1,2}\.|ersten)(?!\s?(?:\d|(?:$MONTHS|\p{L}*tag|monat|abend|morgen)$Z))(?:\s+(?:im|des)\s+monats?)?)$Z""",
)
private val EVERY_DAY_PART = rx("""${A}jeden\s+$PART$Z""")
private val EVERY_N = rx("""${A}alle\s+$COUNT\s+$SPAN$Z""")
private val EVERY_OTHER = rx("""${A}jede[ns]?\s+(?:zweite[ns]?|2\.)\s+(tag|woche|monat|jahr)$Z""")

/** „jeden“ allein nur in „jeden 4. Mai“. */
private val EVERY_ONE = rx(
    """$A(jeden\s+tag|täglich|jede\s+woche|wöchentlich|jeden\s+monat|monatlich|jedes\s+jahr|jährlich""" +
        """|vierteljährlich|quartalsweise|jedes\s+quartal|halbjährlich|(?:alle|jedes)\s+halben?\s+jahre?""" +
        """|jeden(?=\s+\d{1,2}\.\s?(?:$MONTHS)$Z))$Z""",
)

private val FROM = rx("""${A}ab$Z""")

/** In „Freitag, den 15.1.“ sagt der Wochentag nichts Neues. */
private const val DATED =
    """$NOT_ABOUT$A$PRE(?:(?:$DAYS)\s*,?\s+(?:(?:den|dem|am)\s+)?|(?:mo|di|mi|do|fr|sa|so)\.?,?\s+(?=\d))?"""
private val ISO = rx("""$DATED(\d{4})-(\d{2})-(\d{2})$Z""")
private val NUMERIC = rx("""$DATED(\d{1,2})\.\s?(\d{1,2})\.(?:\s?(\d{4}|\d{2}))?$Z""")
private val NAMED = rx("""$DATED(\d{1,2})\.?\s+$MONTH\.?(?:\s+(\d{4}))?$Z""")
private val MONTH_PART = rx("""$A$LIMIT(?:(anfang|mitte|ende|im|ab)\s+)?$MONTH(?:\s+(\d{4}))?$Z""")
private val PART_OF_MONTH =
    rx("""$A$PRE(anfang|mitte|ende)\s+(?:(?:des|dieses)|(nächsten|kommenden))\s+monats$Z""")
private val DAY_IN_SPAN = rx("""$NOT_ABOUT$A$PRE(heute|morgen|übermorgen|$DAYS)\s+in\s+$COUNT\s+(tagen?|wochen?)$Z""")
private val IN_SPAN = rx("""$A$LIMIT(?:in|nach)\s+$COUNT\s+$SPAN$Z""")
private val WEEK_PART = rx("""$A$LIMIT(anfang|mitte|ende)\s+(?:(nächster|kommender)\s+|(?:der|dieser)\s+)?woche$Z""")
private val MONTH_END = rx("""$A$PRE(ende\s+(?:des|dieses)\s+(?:monats|jahres)|monatsende|jahresende)$Z""")
private val NEXT_WEEK_DAY = rx("""$A$LIMIT(?:nächste|kommende)\s+woche\s+(?:am\s+)?$DAY$Z""")
private val NEXT_UNIT =
    rx("""$A$LIMIT(?:(?:ab|im|in\s+der)\s+)?(nächste[mnrs]?|kommende[mnrs]?|übernächste[mnrs]?)\s+(woche|monat|jahr)$Z""")
private val WEEKEND = rx("""$A$LIMIT(?:(?:am|zum|übers|dieses|nächstes|kommendes)\s+)*wochenende$Z""")

private val EITHER_DAY =
    rx("""$NOT_ABOUT$A$PRE(heute|morgen|übermorgen|$DAYS)\s+oder\s+(?:erst\s+)?(?:morgen|übermorgen|$DAYS)$Z""")
private val WEEKDAY = rx("""$NOT_ABOUT$A$PRE(?:(nächste[nr]?|kommenden?|diesen?|übernächste[nr]?)\s+)?$DAY\s*$PART?$Z""")
private val WEEKDAY_SHORT = rx("""$A(?:(bis)\s+|(?:am|ab)\s+)(mo|di|mi|do|fr|sa|so(?=\.?\s*(?:$|[,;\u0001])))\.?$Z""")
private val WEEKDAY_SHORT_AND_TIME = rx("""$A(mo|di|mi|do|fr|sa|(?-i:So))\.?,?(?=\s+[$TAKEN$KEPT])""")
private val RELATIVE = rx("""(?<!guten )(?<!jeden )(?<!am )$NOT_ABOUT$A$LIMIT(?:ab\s+)?(heute(?:\s+noch)?|heut|übermorgen|morgen)(?:\s+$PART)?$Z""")
private val DAY_ONLY =
    rx("""$A$LIMIT(?:am|zum|ab\s+dem)\s+(\d{1,2})\.(?!\s?\d)(?!\s*(?:\p{L}*tag|woche|monat|quartal|halbjahr|semester|advent|abend|stock|etage|platz|klasse|mal|versuch|teil)$Z)""")
