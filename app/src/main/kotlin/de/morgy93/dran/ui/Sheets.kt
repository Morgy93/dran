package de.morgy93.dran.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SheetValue
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.morgy93.dran.input.Schedule
import de.morgy93.dran.input.scheduleOptions
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.Locale

/** Ein Bogen, der von unten kommt. [content] bekommt eine Funktion, die ihn zuklappt und danach etwas tut. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomSheet(sheet: Sheet, onDismiss: () -> Unit, content: @Composable ColumnScope.(close: (then: () -> Unit) -> Unit) -> Unit) {
    val state = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    val paper by animateColorAsState(sheet.paper, label = "paper")
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        containerColor = paper,
        contentColor = sheet.ink,
        scrimColor = Color.Black.copy(alpha = 0.45f),
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(width = 38.dp, height = 5.dp).background(sheet.ink.copy(alpha = 0.25f), CircleShape))
        },
    ) {
        content { then ->
            scope.launch { state.hide() }.invokeOnCompletion {
                onDismiss()
                then()
            }
        }
    }
}

/** Termin mit einem Tipp wählen, zum Verschieben, Nachhaken und beim Eintragen. */
@Composable
fun ScheduleSheet(
    title: String,
    sheet: Sheet,
    now: LocalDateTime,
    waiting: Boolean,
    onPick: (Schedule) -> Unit,
    onDismiss: () -> Unit,
    initial: LocalDate? = null,
) {
    var calendar by remember { mutableStateOf(false) }
    BottomSheet(sheet, onDismiss) { close ->
        fun pick(schedule: Schedule) {
            onPick(schedule)
            close {}
        }
        BasicText(
            title,
            style = Type.heading.copy(color = sheet.accent),
            modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 12.dp).semantics { heading() },
        )
        val options = scheduleOptions(now, waiting).map { Option(it.label, it.detail) { pick(it.schedule) } } +
            Option("Datum …", "im Kalender") { calendar = true } +
            Option(if (waiting) "Gar nicht" else "Irgendwann", if (waiting) "nur warten" else "ohne Termin") { pick(Schedule()) }
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            options.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { OptionButton(it, sheet, Modifier.weight(1f)) }
                    if (pair.size == 1) Box(Modifier.weight(1f))
                }
            }
        }
        if (calendar) {
            val today = now.toLocalDate()
            DateDialog(
                initial = maxOf(initial ?: today.plusDays(1), today),
                allowed = { it >= today },
                onPick = { pick(Schedule(it)) },
                onDismiss = { calendar = false },
            )
        }
    }
}

private class Option(val label: String, val detail: String, val onClick: () -> Unit)

@Composable
private fun OptionButton(option: Option, sheet: Sheet, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(sheet.ink.copy(alpha = 0.09f))
            .clickable(role = Role.Button, onClick = option.onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        BasicText(option.label, style = Type.label.copy(color = sheet.ink))
        BasicText(option.detail, style = Type.small.copy(color = sheet.ink.copy(alpha = 0.7f)), maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateDialog(initial: LocalDate, allowed: (LocalDate) -> Boolean, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val state = remember {
        DatePickerState(
            locale = Locale.GERMANY,
            initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = allowed(utcTimeMillis.toDate())
            },
        )
    }
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            DialogButton("Übernehmen") {
                state.selectedDateMillis?.let { onPick(it.toDate()) }
                onDismiss()
            }
        },
        dismissButton = { DialogButton("Abbrechen", onDismiss) },
    ) {
        DatePicker(state, title = null, headline = null, showModeToggle = false)
    }
}

/** Der Kalender rechnet in Millisekunden seit 1970, immer in Weltzeit. */
private fun Long.toDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(initial: LocalTime, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
    TimePickerDialog(
        title = { BasicText("Uhrzeit", style = Type.label.copy(color = LocalColors.current.done.ink), modifier = Modifier.padding(bottom = 16.dp)) },
        onDismissRequest = onDismiss,
        confirmButton = {
            DialogButton("Übernehmen") {
                onPick(LocalTime.of(state.hour, state.minute))
                onDismiss()
            }
        },
        dismissButton = { DialogButton("Abbrechen", onDismiss) },
    ) {
        TimePicker(state)
    }
}

@Composable
private fun DialogButton(text: String, onClick: () -> Unit) {
    val colors = LocalColors.current
    TextButton(onClick) {
        BasicText(text, style = Type.label.copy(color = if (colors.isDark) colors.dran.accent else colors.done.ink))
    }
}
