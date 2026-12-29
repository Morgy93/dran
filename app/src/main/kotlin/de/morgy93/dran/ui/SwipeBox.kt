package de.morgy93.dran.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Wischt eine Zeile zur Seite: nach rechts [onRight], nach links [onLeft]. Das Symbol dahinter
 * füllt sich, sobald Loslassen etwas auslöst, und das Handy tippt kurz an.
 */
@Composable
fun SwipeBox(
    sheet: Sheet,
    right: ImageVector,
    left: ImageVector,
    onRight: () -> Unit,
    onLeft: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val threshold = with(LocalDensity.current) { 84.dp.toPx() }
    var pull by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableIntStateOf(0) }
    val back = remember { Animatable(0f) }
    val goRight by rememberUpdatedState(onRight)
    val goLeft by rememberUpdatedState(onLeft)

    val drag = rememberDraggableState { delta ->
        pull += delta
        val now = if (abs(pull) > threshold) pull.sign.toInt() else 0
        if (now != armed) {
            armed = now
            haptics.performHapticFeedback(
                if (now != 0) HapticFeedbackType.GestureThresholdActivate else HapticFeedbackType.SegmentTick,
            )
        }
    }

    Box(
        modifier.draggable(
            state = drag,
            orientation = Orientation.Horizontal,
            enabled = enabled,
            onDragStopped = { velocity ->
                val action = armed
                val from = resist(pull, threshold)
                armed = 0
                scope.launch {
                    back.snapTo(from)
                    pull = 0f
                    back.animateTo(0f, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow), velocity.coerceIn(-3000f, 3000f))
                }
                if (action > 0) goRight() else if (action < 0) goLeft()
            },
        ),
    ) {
        val shift = { if (pull != 0f) resist(pull, threshold) else back.value }
        val moving by remember { derivedStateOf { shift() != 0f } }
        if (moving) {
            Hint(right, sheet, armed > 0, { shift() / threshold }, Modifier.matchParentSize(), Alignment.CenterStart)
            Hint(left, sheet, armed < 0, { -shift() / threshold }, Modifier.matchParentSize(), Alignment.CenterEnd)
        }
        Box(Modifier.offset { IntOffset(shift().roundToInt(), 0) }) { content() }
    }
}

/** Ab der Schwelle wird das Ziehen zäher. */
private fun resist(pull: Float, threshold: Float): Float =
    if (abs(pull) <= threshold) pull else pull.sign * (threshold + (abs(pull) - threshold) * 0.35f)

@Composable
private fun Hint(icon: ImageVector, sheet: Sheet, armed: Boolean, progress: () -> Float, modifier: Modifier, side: Alignment) {
    val pop by animateFloatAsState(if (armed) 1f else 0f, spring(0.5f, 900f), label = "pop")
    Box(modifier.padding(horizontal = 16.dp), contentAlignment = side) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .graphicsLayer {
                    val shown = progress().coerceIn(0f, 1f)
                    alpha = (shown * 1.6f - 0.3f).coerceIn(0f, 1f)
                    val scale = 0.6f + 0.3f * shown + 0.15f * pop
                    scaleX = scale
                    scaleY = scale
                }
                .size(40.dp)
                .background(sheet.ink.copy(alpha = pop.coerceIn(0f, 1f)), CircleShape),
        ) {
            Symbol(icon, if (pop > 0.5f) sheet.paper else sheet.ink)
        }
    }
}
