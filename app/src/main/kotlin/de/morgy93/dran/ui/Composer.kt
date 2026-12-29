package de.morgy93.dran.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Stored
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.clock
import de.morgy93.dran.data.near
import de.morgy93.dran.data.text
import de.morgy93.dran.guarded
import de.morgy93.dran.input.Draft
import de.morgy93.dran.input.Schedule
import de.morgy93.dran.input.Shared
import de.morgy93.dran.input.linkName
import de.morgy93.dran.input.splitLines
import java.time.LocalDate
import java.time.LocalDateTime

val Section.label get() = when (this) {
    Section.DRAN -> "Dran"
    Section.WARTEN -> "Warten"
    Section.SPAETER -> "Später"
}

/** Was gerade eingetippt wird, samt allem, was darin erkannt oder von Hand gewählt wurde. */
@Stable
class ComposerState(val field: TextFieldState, section: Section?, private val clock: () -> LocalDateTime) {
    /** Von Hand gewählt. Gilt auch für die nächsten Einträge, bis die Eingabe zugeht. */
    var section by mutableStateOf(section)
    var schedule by mutableStateOf<Schedule?>(null)

    /** Geteilter Link, landet in der Notiz. */
    var link by mutableStateOf("")
    private var ignore by mutableStateOf(emptySet<String>())
    internal val focus = FocusRequester()

    private val draft get() = Draft(field.text.toString(), section, schedule, ignore)
    val reading by derivedStateOf { draft.read(clock()) }
    val count by derivedStateOf { splitLines(field.text.toString()).size }

    fun dropSchedule() {
        val next = draft.withoutSchedule(clock())
        schedule = next.chosenSchedule
        ignore = next.ignore
    }

    fun refocus() {
        focus.requestFocus()
    }

    /** Liefert die fertigen Einträge und macht Platz für den nächsten. */
    fun take(): List<Task> {
        val tasks = draft.tasks(clock()).map { it.copy(note = link) }
        field.clearText()
        link = ""
        schedule = null
        ignore = emptySet()
        return tasks
    }
}

@Composable
fun rememberComposerState(clock: () -> LocalDateTime, shared: Shared = Shared(""), section: Section? = null): ComposerState {
    val field = rememberTextFieldState(shared.text)
    return remember(field) { ComposerState(field, section, clock).apply { link = shared.link } }
}

/** Merkt sich Angefangenes laufend. So übersteht es auch ein Update und das Wegwischen der App. */
@Composable
fun KeepUnsent(composer: ComposerState, unsent: Stored<String>) {
    LaunchedEffect(composer, unsent) {
        val before = unsent.ready()
        if (composer.field.text.isEmpty()) composer.field.setTextAndPlaceCursorAtEnd(before)
        snapshotFlow { composer.field.text.toString() }.collect { text ->
            guarded { unsent.update { text } }
        }
    }
}

private val examples = listOf(
    "Warte auf Erstattung, nachhaken in 2 Wochen",
    "Rücksendung morgen zur Post",
    "Müll raus jeden Dienstag um 19 Uhr",
    "Rechnung zahlen bis Freitag",
    "Irgendwann Keller aufräumen",
    "Mama anrufen um 18 Uhr",
)

/** Die Eingabe. Ihre Farbe zeigt schon beim Tippen, wo der Eintrag landet. */
@Composable
fun Composer(
    state: ComposerState,
    today: LocalDate,
    onAdd: (List<Task>) -> Unit,
    onPickSchedule: () -> Unit,
    modifier: Modifier = Modifier,
    example: String = remember { examples.random() },
) {
    val colors = LocalColors.current
    val haptics = LocalHapticFeedback.current
    val keyboard = LocalSoftwareKeyboardController.current
    val reading = state.reading
    val sheet = colors[reading.section]
    val paper by animateColorAsState(sheet.paper, label = "paper")
    val ink = sheet.ink
    val empty = state.field.text.isBlank()

    LaunchedEffect(Unit) {
        state.refocus()
        keyboard?.show()
    }

    fun add() {
        val tasks = state.take()
        if (tasks.isEmpty()) return
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        onAdd(tasks)
    }

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
            .background(paper)
            .catchTaps()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(top = 22.dp, bottom = 12.dp),
    ) {
        BasicTextField(
            state = state.field,
            textStyle = Type.input.copy(color = ink),
            cursorBrush = SolidColor(ink),
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
            onKeyboardAction = { add() },
            outputTransformation = OutputTransformation {
                val length = length
                state.reading.marks.forEach {
                    if (it.range.last < length) {
                        addStyle(SpanStyle(background = ink.copy(alpha = 0.13f)), it.range.first, it.range.last + 1)
                    }
                }
            },
            decorator = { field ->
                Box {
                    if (state.field.text.isEmpty()) BasicText(example, style = Type.input.copy(color = ink.copy(alpha = 0.42f)))
                    field()
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .focusRequester(state.focus)
                .semantics { contentDescription = "Neuer Eintrag" },
        )

        val when_ = scheduleText(reading.schedule, today)
        AnimatedVisibility(
            visible = when_ != null || state.count > 1 || state.link.isNotEmpty(),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 14.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            ) {
                if (state.count > 1) {
                    Chip("${state.count} Einträge", selected = false, sheet = sheet, onClick = ::add)
                } else if (when_ != null) {
                    Chip(when_, selected = false, sheet = sheet, onClick = onPickSchedule, icon = Icons.Calendar, onClear = state::dropSchedule)
                }
                if (state.link.isNotEmpty()) {
                    val drop = { state.link = "" }
                    Chip(linkName(state.link), selected = false, sheet = sheet, onClick = drop, icon = Icons.Link, onClear = drop)
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 14.dp, top = 14.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            ) {
                Section.entries.forEach { section ->
                    Chip(section.label, selected = reading.section == section, sheet = sheet, onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        state.section = section
                    })
                }
                if (reading.schedule.date == null) {
                    RoundButton(Icons.Calendar, "Termin wählen", onPickSchedule, ink, size = 44.dp)
                }
            }
            RoundButton(
                icon = Icons.Send,
                label = "Eintragen",
                onClick = ::add,
                color = sheet.paper,
                background = ink,
                size = 52.dp,
                modifier = Modifier.padding(start = 8.dp).alpha(if (empty) 0.3f else 1f),
            )
        }
    }
}

/** „morgen, 9:00“ oder „jeden Dienstag, 19:00“ */
fun scheduleText(schedule: Schedule, today: LocalDate): String? {
    val date = schedule.date ?: return null
    val time = schedule.time?.let { ", ${it.clock()}" }.orEmpty()
    val repeat = schedule.repeat ?: return date.near(today).replaceFirstChar(Char::uppercase) + time
    return repeat.text().replaceFirstChar(Char::uppercase) + time
}
