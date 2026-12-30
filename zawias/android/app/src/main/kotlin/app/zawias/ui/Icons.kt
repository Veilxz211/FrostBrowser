package app.zawias.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Własne ikony, jedna kreska 2,2 na siatce 24. Wypełnienia są osobnym napisem. */
object Icons {
    private fun icon(name: String, lines: String, fill: String = ""): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            if (lines.isNotEmpty()) addPath(PathParser().parsePathString(lines).toNodes(), stroke = SolidColor(Color.Black), strokeLineWidth = 2.2f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            if (fill.isNotEmpty()) addPath(PathParser().parsePathString(fill).toNodes(), fill = SolidColor(Color.Black))
        }.build()

    private fun dot(x: Double, y: Double, r: Double) = "M${x - r},${y}a$r,$r 0 1,0 ${2 * r},0a$r,$r 0 1,0 ${-2 * r},0z"

    val Console = icon("konsola",
        "M6,3h12a1.8,1.8 0 0 1 1.8,1.8v4.4a1.8,1.8 0 0 1 -1.8,1.8h-12a1.8,1.8 0 0 1 -1.8,-1.8v-4.4a1.8,1.8 0 0 1 1.8,-1.8z" +
            "M6,13.6h12a1.8,1.8 0 0 1 1.8,1.8v3.8a1.8,1.8 0 0 1 -1.8,1.8h-12a1.8,1.8 0 0 1 -1.8,-1.8v-3.8a1.8,1.8 0 0 1 1.8,-1.8z",
        dot(8.0, 17.3, 1.4) + dot(16.0, 17.3, 1.4))
    val Pc = icon("komputer", "M4.5,4h15a1.8,1.8 0 0 1 1.8,1.8v8.4a1.8,1.8 0 0 1 -1.8,1.8h-15a1.8,1.8 0 0 1 -1.8,-1.8v-8.4a1.8,1.8 0 0 1 1.8,-1.8zM8.5,20.2h7M12,16v4")
    val Journal = icon("dziennik", "M7,3.4h10.5a1.6,1.6 0 0 1 1.6,1.6v14a1.6,1.6 0 0 1 -1.6,1.6h-10.5a2.4,2.4 0 0 1 -2.4,-2.4v-12.4a2.4,2.4 0 0 1 2.4,-2.4zM9,8h6M9,12h4")
    val Sliders = icon("ustawienia", "M4,7h7M17,7h3M4,17h3M13,17h7M14,4.8a2.2,2.2 0 1,0 0.01,0zM10,14.8a2.2,2.2 0 1,0 0.01,0z")
    val Search = icon("szukaj", "M10.8,4a6.8,6.8 0 1,0 0.01,0zM16,16l4.4,4.4")
    val Check = icon("gotowe", "M5,12.6l4.6,4.6l9.6,-10.4")
    val Back = icon("wroc", "M10,5.4l-6.4,6.6l6.4,6.6M4,12h16.4")
    val Moon = icon("noc", "M19.6,14.4a8,8 0 1,1 -10,-10a6.4,6.4 0 0 0 10,10z")
    val Trash = icon("usun", "M4.6,7h14.8M9.4,7v-2.6h5.2v2.6M6.6,7l0.9,12.4h9l0.9,-12.4M10.4,11v4.6M13.6,11v4.6")
    val Chevron = icon("dalej", "M9,5.4l6.4,6.6l-6.4,6.6")
    val Warn = icon("uwaga", "M12,4.4l8.6,14.8h-17.2zM12,10v4", dot(12.0, 16.6, 1.1))
    val Plus = icon("dodaj", "M12,5v14M5,12h14")
    val Shield = icon("blokada", "M12,3.4l7.4,2.8v5.4c0,4.6 -3.2,7.6 -7.4,9c-4.2,-1.4 -7.4,-4.4 -7.4,-9v-5.4z")
    val Browser = icon("przegladarka", "M12,3.4a8.6,8.6 0 1,0 0.01,0zM3.6,12h16.8M12,3.6c-4.6,5 -4.6,11.800 0,16.8M12,3.6c4.6,5 4.6,11.8 0,16.8")
}
