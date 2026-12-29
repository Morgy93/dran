package de.morgy93.dran.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.morgy93.dran.data.Repeat
import de.morgy93.dran.data.RepeatUnit
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.clock
import de.morgy93.dran.data.dayMonth
import de.morgy93.dran.data.movedTo
import de.morgy93.dran.data.near
import de.morgy93.dran.data.postponedTo
import de.morgy93.dran.data.sinceText
import de.morgy93.dran.input.link
import de.morgy93.dran.input.linkName
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import java.time.LocalDate
import java.time.LocalTime

private enum class Picking { SCHEDULE, TIME, SINCE }

/** Alles zu einem Eintrag. Jede Änderung gilt sofort, einen Speichern-Knopf gibt es nicht. */
@Composable
fun DetailSheet(task: Task, today: LocalDate, desk: Desk, onComplete: (Task) -> Unit, onDismiss: () -> Unit) {
    val sheet = LocalColors.current[if (task.isDone) null else task.place(today)]
    var picking by remember { mutableStateOf<Picking?>(null) }

    BottomSheet(sheet, onDismiss) { close ->
        Column(
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 20.dp),
        ) {
            Column(Modifier.padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SavedField(task.title, "Titel", Type.input, sheet, maxLines = 8) { text ->
                    if (text.isNotBlank()) desk.edit(task.id) { it.copy(title = text.trim()) }
                }
                SavedField(task.note, "Notiz", Type.entry.copy(fontSize = Type.label.fontSize), sheet, maxLines = 12) { text ->
                    desk.edit(task.id) { it.copy(note = text.trim()) }
                }
            }

            val link = task.link
            if (link != null) {
                val browser = LocalUriHandler.current
                ChipRow {
                    Chip("${linkName(link)} öffnen", selected = false, sheet = sheet, icon = Icons.Link, onClick = {
                        try {
                            browser.openUri(link)
                        } catch (_: IllegalArgumentException) {
                            // Kein Browser da.
                        }
                    })
                }
            }

            if (!task.isDone) {
                ChipRow {
                    Section.entries.forEach { section ->
                        Chip(section.label, selected = task.place(today) == section, sheet = sheet, onClick = {
                            desk.edit(task.id) { it.movedTo(section, today) }
                        })
                    }
                }
                Group(if (task.section == Section.WARTEN) "Nachhaken" else "Termin", sheet) {
                    val date = task.date
                    if (date == null) {
                        Chip("Datum wählen", selected = false, sheet = sheet, icon = Icons.Calendar, onClick = { picking = Picking.SCHEDULE })
                    } else {
                        Chip(
                            date.near(today).replaceFirstChar(Char::uppercase),
                            selected = false,
                            sheet = sheet,
                            icon = Icons.Calendar,
                            onClick = { picking = Picking.SCHEDULE },
                            onClear = { desk.edit(task.id) { it.unscheduled(today) } },
                        )
                        Chip(
                            task.time?.clock() ?: "Uhrzeit",
                            selected = false,
                            sheet = sheet,
                            icon = Icons.Clock,
                            onClick = { picking = Picking.TIME },
                            onClear = if (task.time == null) null else ({ desk.edit(task.id) { it.copy(time = null) } }),
                        )
                    }
                }
                if (task.date != null) {
                    Group("Wiederholen", sheet) {
                        repeats.forEach { (label, every, unit) ->
                            val selected = if (unit == null) task.repeat == null else task.repeat?.every == every && task.repeat.unit == unit
                            Chip(label, selected, sheet, onClick = {
                                desk.edit(task.id) { it.copy(repeat = if (unit == null || it.date == null) null else Repeat(every, unit, it.date)) }
                            })
                        }
                    }
                }
                if (task.section == Section.WARTEN) {
                    Group("Wartet", sheet) {
                        Chip(
                            "${task.since.sinceText(today)} (${task.since.dayMonth})",
                            selected = false,
                            sheet = sheet,
                            icon = Icons.Calendar,
                            onClick = { picking = Picking.SINCE },
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 16.dp)) {
                RoundButton(Icons.Trash, "Löschen", onClick = { close { desk.remove(task) } }, color = sheet.ink)
                Spacer(Modifier.weight(1f))
                Chip(
                    text = when {
                        task.isDone -> "Wieder öffnen"
                        task.section == Section.WARTEN -> "Ist da"
                        else -> "Erledigt"
                    },
                    selected = true,
                    sheet = sheet,
                    icon = if (task.isDone) Icons.Undo else Icons.Check,
                    onClick = { close { if (task.isDone) desk.reopen(task) else onComplete(task) } },
                )
            }
        }
    }

    val done = { picking = null }
    when (picking) {
        Picking.SCHEDULE -> ScheduleSheet(
            title = "Wann?",
            sheet = sheet,
            now = desk.now(),
            waiting = task.section == Section.WARTEN,
            initial = task.date,
            onPick = { schedule ->
                desk.edit(task.id) {
                    if (schedule.date == null) it.unscheduled(today)
                    // Hier ist die ganze Reihe gemeint, nicht nur der nächste Termin.
                    else it.postponedTo(schedule.date, schedule.time ?: it.time, today).copy(repeat = it.repeat?.copy(anchor = schedule.date))
                }
            },
            onDismiss = done,
        )
        Picking.TIME -> TimeDialog(task.time ?: LocalTime.of(9, 0), onPick = { time -> desk.edit(task.id) { it.copy(time = time) } }, onDismiss = done)
        Picking.SINCE -> DateDialog(
            initial = task.since,
            allowed = { it <= today },
            onPick = { day -> desk.edit(task.id) { it.copy(since = day) } },
            onDismiss = done,
        )
        null -> Unit
    }
}

/** Nimmt den Termin heraus. Der Eintrag bleibt, wo er gerade steht. */
private fun Task.unscheduled(today: LocalDate) =
    copy(date = null, time = null, repeat = null, section = if (section == Section.WARTEN) section else place(today))

private val repeats = listOf(
    Triple("Nie", 0, null),
    Triple("Täglich", 1, RepeatUnit.DAY),
    Triple("Wöchentlich", 1, RepeatUnit.WEEK),
    Triple("Alle 2 Wochen", 2, RepeatUnit.WEEK),
    Triple("Monatlich", 1, RepeatUnit.MONTH),
    Triple("Jährlich", 1, RepeatUnit.YEAR),
)

@Composable
private fun Group(title: String, sheet: Sheet, chips: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicText(title, style = Type.small.copy(color = sheet.ink.copy(alpha = 0.7f)), modifier = Modifier.padding(horizontal = 22.dp))
        ChipRow(chips)
    }
}

@Composable
private fun ChipRow(chips: @Composable () -> Unit) {
    val edge: Dp = 16.dp
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = edge),
    ) { chips() }
}

/** Textfeld, das kurz nach dem letzten Tastendruck und beim Schließen speichert. */
@OptIn(FlowPreview::class)
@Composable
private fun SavedField(value: String, hint: String, style: TextStyle, sheet: Sheet, maxLines: Int, onSave: (String) -> Unit) {
    val field = rememberTextFieldState(value)
    var saved by remember { mutableStateOf(value) }
    fun save(text: String) {
        if (text == saved) return
        saved = text
        onSave(text)
    }
    LaunchedEffect(field) { snapshotFlow { field.text.toString() }.debounce(400).collect(::save) }
    DisposableEffect(field) { onDispose { save(field.text.toString()) } }
    BasicTextField(
        state = field,
        textStyle = style.copy(color = sheet.ink),
        cursorBrush = SolidColor(sheet.ink),
        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = maxLines),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        decorator = { inner ->
            Box {
                if (field.text.isEmpty()) BasicText(hint, style = style.copy(color = sheet.ink.copy(alpha = 0.45f)))
                inner()
            }
        },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
    )
}
