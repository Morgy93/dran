package de.morgy93.dran.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Hält Inhalt im Querformat von Kamera und Systemleisten fern. */
@Composable
fun Modifier.besideCutout(): Modifier = windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))

/** Leere Stellen lassen Tipps sonst durch, und die landen bei dem, was darunter liegt. */
fun Modifier.catchTaps(): Modifier = pointerInput(Unit) {}

@Composable
fun Symbol(icon: ImageVector, color: Color, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Image(icon, contentDescription = null, colorFilter = ColorFilter.tint(color), modifier = modifier.size(size))
}

/** Runder Knopf nur mit Symbol. */
@Composable
fun RoundButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    color: Color,
    modifier: Modifier = Modifier,
    background: Color = Color.Transparent,
    size: Dp = 48.dp,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(background)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
    ) {
        Symbol(icon, color)
    }
}

/** Auswahl zum Antippen, gefüllt, wenn sie gilt. Mit [onClear] gibt es ein Kreuz dahinter. */
@Composable
fun Chip(
    text: String,
    selected: Boolean,
    sheet: Sheet,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onClear: (() -> Unit)? = null,
) {
    val back by animateColorAsState(if (selected) sheet.ink else sheet.ink.copy(alpha = 0.1f), label = "back")
    val front by animateColorAsState(if (selected) sheet.paper else sheet.ink, label = "front")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(back)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(start = if (icon == null) 17.dp else 13.dp, end = if (onClear == null) 17.dp else 6.dp),
    ) {
        if (icon != null) Symbol(icon, front, size = 20.dp)
        BasicText(text, style = Type.label.copy(color = front), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (onClear != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClear)
                    .semantics { contentDescription = "$text entfernen" },
            ) { Symbol(Icons.Close, front, size = 18.dp) }
        }
    }
}
