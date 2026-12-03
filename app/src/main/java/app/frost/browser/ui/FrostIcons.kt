package app.frost.browser.ui


import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Frost's own icons (the stock set has no good "private browsing" glyph). */
object FrostIcons {

    /** Private browsing: a hat with a brim over two round glasses. Tinted like any icon. */
    val Incognito: ImageVector by lazy {
        ImageVector.Builder("Incognito", 24.dp, 24.dp, 24f, 24f).apply {
            // hat crown
            addPath(
                PathParser().parsePathString("M7.2,4.2 C7.4,3.5 8,3.2 8.7,3.4 L12,4.4 L15.3,3.4 C16,3.2 16.6,3.5 16.8,4.2 L18.4,10 L5.6,10 Z").toNodes(),
                fill = SolidColor(Color.Black),
            )
            // brim
            addPath(
                PathParser().parsePathString("M2.5,11.6 L21.5,11.6").toNodes(),
                stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round,
            )
            // glasses + bridge
            addPath(
                PathParser().parsePathString(
                    "M7.2,16.8 m-3,0 a3,3 0 1,0 6,0 a3,3 0 1,0 -6,0 " +
                        "M16.8,16.8 m-3,0 a3,3 0 1,0 6,0 a3,3 0 1,0 -6,0 " +
                        "M10.2,16.4 C11.2,15.6 12.8,15.6 13.8,16.4"
                ).toNodes(),
                stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }.build()
    }
}
