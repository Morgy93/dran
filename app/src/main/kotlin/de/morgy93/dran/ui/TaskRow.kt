package de.morgy93.dran.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.details
import de.morgy93.dran.data.figure
import java.time.LocalDate

/** Eine Zeile: Kreis zum Abhaken, Titel mit Einzelheiten und rechts die Zahl, auf die es ankommt. */
@Composable
fun TaskRow(
    task: Task,
    /** Abschnitt, in dem die Zeile steht, null unter „Erledigt“. */
    place: Section?,
    today: LocalDate,
    ticked: Boolean,
    onTick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheet = LocalColors.current[place]
    val strike by animateFloatAsState(if (ticked) 1f else 0f, tween(260, 40), label = "strike")
    val ink = if (place == null) sheet.ink.copy(alpha = 0.62f) else lerp(sheet.ink, sheet.ink.copy(alpha = 0.55f), strike)

    Row(modifier.fillMaxWidth().padding(start = 8.dp, end = 22.dp)) {
        Tick(
            ticked = ticked,
            ink = if (place == null) sheet.ink.copy(alpha = 0.45f) else sheet.ink,
            paper = sheet.paper,
            modifier = Modifier
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onTick)
                .semantics {
                    role = Role.Checkbox
                    contentDescription = task.title
                    toggleableState = if (ticked) ToggleableState.On else ToggleableState.Off
                },
        )
        Column(Modifier.weight(1f).padding(top = 11.dp, bottom = 9.dp)) {
            var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
            BasicText(
                text = task.title,
                style = Type.entry.copy(color = ink),
                onTextLayout = { layout = it },
                modifier = Modifier.drawWithContent {
                    drawContent()
                    layout?.let { strikeThrough(it, strike, ink) }
                },
            )
            val details = task.details(place, today)
            if (details.text.isNotEmpty()) {
                BasicText(
                    text = buildAnnotatedString {
                        append(details.text)
                        details.strong?.let {
                            addStyle(SpanStyle(if (details.overdue) sheet.alarm else ink, fontWeight = FontWeight(700)), 0, it.length)
                        }
                    },
                    style = Type.small.copy(color = ink.copy(alpha = ink.alpha * 0.72f)),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        task.figure(place, today)?.let { (number, unit) ->
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier
                    .padding(start = 14.dp, top = 11.dp, bottom = 7.dp)
                    .clearAndSetSemantics { contentDescription = listOfNotNull(number, unit).joinToString(" ") },
            ) {
                BasicText(number, style = Type.number.copy(color = ink))
                if (unit != null) {
                    BasicText(unit, style = Type.tiny.copy(color = ink.copy(alpha = ink.alpha * 0.72f), textAlign = TextAlign.End))
                }
            }
        }
    }
}

/** Der Kreis. Beim Abhaken läuft er voll und der Haken zeichnet sich. */
@Composable
fun Tick(ticked: Boolean, ink: Color, paper: Color, modifier: Modifier = Modifier) {
    val fill by animateFloatAsState(if (ticked) 1f else 0f, spring(dampingRatio = 0.5f, stiffness = 700f), label = "fill")
    val line by animateFloatAsState(if (ticked) 1f else 0f, tween(if (ticked) 200 else 60, if (ticked) 70 else 0), label = "line")
    Box(modifier.size(width = 52.dp, height = 46.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(26.dp)) {
            val stroke = 2.5.dp.toPx()
            drawCircle(ink, radius = (size.minDimension - stroke) / 2, style = Stroke(stroke))
            if (fill > 0f) drawCircle(ink, radius = size.minDimension / 2 * fill)
            drawTick(line, paper, 2.9.dp.toPx())
        }
    }
}

private fun DrawScope.drawTick(progress: Float, color: Color, stroke: Float) {
    if (progress <= 0f) return
    val a = Offset(size.width * 0.29f, size.height * 0.53f)
    val b = Offset(size.width * 0.44f, size.height * 0.67f)
    val c = Offset(size.width * 0.72f, size.height * 0.35f)
    val first = (progress / 0.35f).coerceAtMost(1f)
    val second = ((progress - 0.35f) / 0.65f).coerceAtLeast(0f)
    drawLine(color, a, a + (b - a) * first, stroke, StrokeCap.Round)
    if (second > 0f) drawLine(color, b, b + (c - b) * second, stroke, StrokeCap.Round)
}

/** Streicht Zeile für Zeile durch, [progress] von 0 bis 1. */
private fun DrawScope.strikeThrough(layout: TextLayoutResult, progress: Float, color: Color) {
    if (progress <= 0f) return
    var rest = progress * (0 until layout.lineCount).sumOf { (layout.getLineRight(it) - layout.getLineLeft(it)).toDouble() }.toFloat()
    for (line in 0 until layout.lineCount) {
        val left = layout.getLineLeft(line)
        val length = (layout.getLineRight(line) - left).coerceAtMost(rest)
        if (length <= 0f) return
        val y = layout.getLineBaseline(line) - layout.layoutInput.style.fontSize.toPx() * 0.27f
        drawLine(color, Offset(left, y), Offset(left + length, y), 2.dp.toPx(), StrokeCap.Round)
        rest -= length
    }
}
