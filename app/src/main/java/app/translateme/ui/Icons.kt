package app.translateme.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The app's own line icons: a 24 by 24 grid, one stroke width, round ends. */
object Icons {
    private const val SPEAKER = "M4 9.5v5h3.5L12 18.5v-13L7.5 9.5Z"

    val Mic = icon("M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3Z M5.5 11a6.5 6.5 0 0 0 13 0 M12 17.5V21")
    val Done = icon("M5 12.5l4.5 4.5L19 7.5")
    val Sound = icon("$SPEAKER M15.5 9a4 4 0 0 1 0 6 M18 6.5a8 8 0 0 1 0 11")
    val Muted = icon("$SPEAKER M16 9.5l5 5 M21 9.5l-5 5")
    val Copy = icon("M10.5 8.5h7a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-7a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2Z M5 15.5a1.5 1.5 0 0 1-.5-1V5.5a2 2 0 0 1 2-2H14a1.5 1.5 0 0 1 1 .5")
    val Edit = icon("M4.5 19.5l1-4.5L16 4.5l3.5 3.5L9 18.5Z M13.5 7l3.5 3.5")
    val Send = icon("M12 19V5.5 M6 11.5l6-6 6 6")
    val Swap = icon("M4 8.5h15 M15.5 5l3.5 3.5-3.5 3.5 M20 15.5H5 M8.5 12L5 15.5 8.5 19")
    val Menu = icon("M4 8h16 M4 16h10")
    val Back = icon("M20 12H4.5 M11 5.5L4.5 12l6.5 6.5")
    val Phone = icon("M6.5 4h2.6l1.6 4.2-2 1.5a11 11 0 0 0 5.6 5.6l1.5-2 4.2 1.6v2.6a2 2 0 0 1-2.2 2A15.5 15.5 0 0 1 4.5 6.2 2 2 0 0 1 6.5 4Z")
    val Close = icon("M6 6l12 12 M18 6L6 18")
    val Down = icon("M6.5 9.5l5.5 5.5 5.5-5.5")
    val Next = icon("M9.5 6l6 6-6 6")
    val Share = icon("M12 15V4 M7.5 8L12 3.5 16.5 8 M5 13v5.5a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V13")
    val Info = icon("M12 3.5a8.5 8.5 0 1 0 0 17a8.5 8.5 0 0 0 0-17Z M12 11v5 M12 7.8v.01")
    val Search = icon("M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 0 0 0-13Z M15.5 15.5L20 20")
    val Key = icon("M8 11.5a4.5 4.5 0 1 0 0 9a4.5 4.5 0 0 0 0-9Z M11.2 12.8L20 4 M16.5 7.5l3 3")
    val Pulse = icon("M3.5 12h4L10 6l4 12 2.5-6h4")

    // Icon() replaces the colour with its tint.
    private fun icon(path: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        .build()
}
