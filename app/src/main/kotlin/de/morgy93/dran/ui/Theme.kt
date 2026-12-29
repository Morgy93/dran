package de.morgy93.dran.ui

import android.content.Context
import androidx.annotation.ColorRes
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import de.morgy93.dran.R
import de.morgy93.dran.data.Section

/** Ein farbiger Bogen: Papier, Schrift darauf und die Farbe der Überschrift. */
@Immutable
data class Sheet(val paper: Color, val ink: Color, val accent: Color, val alarm: Color)

@Immutable
data class DranColors(
    val dran: Sheet,
    val warten: Sheet,
    val spaeter: Sheet,
    val done: Sheet,
    /** Die Eingabeleiste und alles, was obenauf liegt. */
    val bar: Color,
    val onBar: Color,
    val isDark: Boolean,
) {
    operator fun get(section: Section?) = when (section) {
        Section.DRAN -> dran
        Section.WARTEN -> warten
        Section.SPAETER -> spaeter
        null -> done
    }
}

/** Die Farben stehen in den Ressourcen, weil auch Widget und Startbild sie brauchen. */
private fun Context.dranColors(): DranColors {
    fun color(@ColorRes id: Int) = Color(getColor(id))
    fun sheet(@ColorRes paper: Int, @ColorRes accent: Int) =
        Sheet(color(paper), color(R.color.ink), color(accent), color(R.color.alarm))
    return DranColors(
        dran = sheet(R.color.paper_dran, R.color.accent_dran),
        warten = sheet(R.color.paper_warten, R.color.accent_warten),
        spaeter = sheet(R.color.paper_spaeter, R.color.accent_spaeter),
        done = sheet(R.color.paper_done, R.color.accent_done),
        bar = color(R.color.bar),
        onBar = color(R.color.on_bar),
        isDark = resources.configuration.isNightModeActive,
    )
}

val LocalColors = staticCompositionLocalOf<DranColors> { error("DranTheme fehlt") }

@OptIn(ExperimentalTextApi::class)
private fun bricolage(weight: Int, width: Float, optical: Float) = Font(
    R.font.bricolage,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight),
        FontVariation.width(width),
        FontVariation.Setting("opsz", optical),
    ),
)

private val Display = FontFamily(bricolage(800, 88f, 72f))
private val Body = FontFamily(bricolage(500, 100f, 18f), bricolage(700, 100f, 18f))

object Type {
    val hero = TextStyle(fontFamily = Display, fontWeight = FontWeight(800), fontSize = 68.sp, lineHeight = 0.95.em, letterSpacing = (-0.035).em)
    val heading = hero.copy(fontSize = 36.sp, lineHeight = 1.1.em, letterSpacing = (-0.025).em)
    val number = hero.copy(fontSize = 29.sp, lineHeight = 0.9.em, letterSpacing = (-0.02).em)
    val entry = TextStyle(fontFamily = Body, fontWeight = FontWeight(500), fontSize = 19.sp, lineHeight = 1.28.em, letterSpacing = (-0.005).em)
    val input = entry.copy(fontSize = 23.sp, lineHeight = 1.25.em)
    val label = entry.copy(fontSize = 16.sp, fontWeight = FontWeight(700), lineHeight = 1.25.em, letterSpacing = 0.em)
    val small = entry.copy(fontSize = 14.5.sp, lineHeight = 1.35.em, letterSpacing = 0.em)
    val tiny = entry.copy(fontSize = 12.5.sp, fontWeight = FontWeight(700), lineHeight = 1.2.em, letterSpacing = 0.em)
}

@Composable
fun DranTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = remember(LocalConfiguration.current) { context.dranColors() }
    val selection = colors.dran.ink
    CompositionLocalProvider(
        LocalColors provides colors,
        LocalTextSelectionColors provides TextSelectionColors(selection, selection.copy(alpha = 0.25f)),
    ) {
        MaterialTheme(colorScheme = colors.toMaterial(), typography = materialType, content = content)
    }
}

private val materialType = Typography().run {
    fun TextStyle.own(family: FontFamily = Body) = copy(fontFamily = family)
    copy(
        displayLarge = displayLarge.own(Display).copy(fontWeight = FontWeight(800)),
        titleSmall = titleSmall.own(),
        bodyLarge = bodyLarge.own(),
        bodyMedium = bodyMedium.own(),
        bodySmall = bodySmall.own(),
        labelLarge = labelLarge.own().copy(fontWeight = FontWeight(700)),
        labelMedium = labelMedium.own(),
    )
}

/** Nur für die Teile, die von Material kommen: Bögen von unten, Kalender, Uhr und Schalter. */
private fun DranColors.toMaterial() = (if (isDark) darkColorScheme() else lightColorScheme()).copy(
    primary = bar,
    onPrimary = onBar,
    primaryContainer = dran.paper,
    onPrimaryContainer = dran.ink,
    secondaryContainer = if (isDark) Color(0xFF3A3830) else Color(0xFFE6DFCC),
    onSecondaryContainer = done.ink,
    tertiaryContainer = dran.paper,
    onTertiaryContainer = dran.ink,
    background = done.paper,
    onBackground = done.ink,
    surface = done.paper,
    surfaceTint = done.paper,
    onSurface = done.ink,
    surfaceVariant = if (isDark) Color(0xFF302E28) else Color(0xFFE6DFCC),
    onSurfaceVariant = done.ink.copy(alpha = 0.72f),
    surfaceContainerLowest = done.paper,
    surfaceContainerLow = done.paper,
    surfaceContainer = done.paper,
    surfaceContainerHigh = if (isDark) Color(0xFF24231F) else done.paper,
    surfaceContainerHighest = if (isDark) Color(0xFF302E28) else Color(0xFFE6DFCC),
    outline = done.ink.copy(alpha = 0.5f),
    outlineVariant = done.ink.copy(alpha = 0.18f),
)
