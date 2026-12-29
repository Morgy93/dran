package de.morgy93.dran.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Die paar Symbole, die die App braucht, alle mit derselben runden Linie. */
object Icons {
    val Check by icon("M5 12.8 L9.8 17.4 L19 7")
    val Plus by icon("M12 5 V19", "M5 12 H19")
    val Close by icon("M6.5 6.5 L17.5 17.5", "M17.5 6.5 L6.5 17.5")
    val Send by icon("M12 19 V5.5", "M6 11.2 L12 5.2 L18 11.2")
    val Clock by icon("M12 3.5 A8.5 8.5 0 1 1 11.99 3.5 Z", "M12 7.5 V12 L15 14")
    val Calendar by icon("M6.5 5 H17.5 A2.5 2.5 0 0 1 20 7.5 V17.5 A2.5 2.5 0 0 1 17.5 20 H6.5 A2.5 2.5 0 0 1 4 17.5 V7.5 A2.5 2.5 0 0 1 6.5 5 Z", "M4 10 H20", "M8.5 3 V6.5", "M15.5 3 V6.5")
    val Repeat by icon("M5 11 V10 A4 4 0 0 1 9 6 H18.5", "M15.5 3 L18.5 6 L15.5 9", "M19 13 V14 A4 4 0 0 1 15 18 H5.5", "M8.5 21 L5.5 18 L8.5 15")
    val Trash by icon("M4.5 7 H19.5", "M9.5 7 V4.5 H14.5 V7", "M6.5 7 L7.4 18 A2 2 0 0 0 9.4 20 H14.6 A2 2 0 0 0 16.6 18 L17.5 7")
    val Down by icon("M6 9.5 L12 15.5 L18 9.5")
    val Undo by icon("M8.5 5 L4.5 9 L8.5 13", "M4.5 9 H14 A5 5 0 0 1 14 19 H9")
    val Sliders by icon("M4 8 H12", "M18 8 H20", "M15 5.5 A2.5 2.5 0 1 1 14.99 5.5 Z", "M4 16 H6", "M12 16 H20", "M9 13.5 A2.5 2.5 0 1 1 8.99 13.5 Z")
    val Link by icon("M10 5.5 H7.5 A2.5 2.5 0 0 0 5 8 V16.5 A2.5 2.5 0 0 0 7.5 19 H16 A2.5 2.5 0 0 0 18.5 16.5 V14", "M13.5 4.5 H19.5 V10.5", "M19.5 4.5 L11.5 12.5")
    val Back by icon("M19.5 12 H5", "M11 5.5 L4.5 12 L11 18.5")

    private fun icon(vararg lines: String) = lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
            lines.forEach {
                addPath(
                    pathData = addPathNodes(it),
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = 2.3f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
    }
}
