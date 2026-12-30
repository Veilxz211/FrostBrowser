package app.zawias.ui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.zawias.R

/** Biel, jeden niebieski i granatowy tekst. Innych kolorów w aplikacji nie ma. */
val White = Color.White
val Blue = Color(0xFF1A66F5)        // to, co najważniejsze na ekranie
val BlueDown = Color(0xFF1250C8)    // wciśnięte
val BlueLight = Color(0xFFB9D0FC)   // słupki w tle
val Tint = Color(0xFFEEF4FF)        // pola i drugie przyciski
val TintDown = Color(0xFFDAE7FF)
val Ink = Color(0xFF0B1B3A)
val Soft = Color(0xFF5A6A88)
val Hair = Color(0xFFE6ECF5)

val Onest = FontFamily(
    Font(R.font.onest_400, FontWeight.Normal), Font(R.font.onest_500, FontWeight.Medium), Font(R.font.onest_600, FontWeight.SemiBold),
)

object Type {
    private fun style(size: Int, line: Int, weight: FontWeight, spacing: Double = 0.0) =
        TextStyle(fontFamily = Onest, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = spacing.em)
    val huge = style(46, 52, FontWeight.SemiBold, -0.03)
    val big = style(40, 46, FontWeight.SemiBold, -0.03)
    val title = style(28, 34, FontWeight.SemiBold, -0.02)
    val head = style(18, 24, FontWeight.SemiBold, -0.01)
    val key = style(18, 24, FontWeight.Medium)
    val body = style(16, 23, FontWeight.Normal)
    val small = style(14, 20, FontWeight.Normal)
    val timer = huge.copy(fontFeatureSettings = "tnum")
}
