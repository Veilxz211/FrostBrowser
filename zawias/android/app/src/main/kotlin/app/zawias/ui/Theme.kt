package app.zawias.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.zawias.R
import app.zawias.core.Hub

/** Jeden niebieski i dwie wersje tła: biała i granatowa. Innych kolorów w aplikacji nie ma. */
object Night {
    /** Ustawia to [Hub]; każdy ekran i zasłona zmieniają się same. */
    var on by mutableStateOf(false)
}

private fun pick(light: Long, dark: Long) = Color(if (Night.on) dark else light)

val White = Color.White                               // na niebieskim
val Blue = Color(0xFF1A66F5)                          // główny przycisk i słupki
val BlueDown = Color(0xFF1250C8)                      // wciśnięte
val Back get() = pick(0xFFFFFFFF, 0xFF0B1220)
val Accent get() = pick(0xFF1A66F5, 0xFF7DACFF)       // niebieski tekst i ikony
val BlueLight get() = pick(0xFFB9D0FC, 0xFF23417A)    // słupki w tle
val Tint get() = pick(0xFFEEF4FF, 0xFF16213A)         // pola i drugie przyciski
val TintDown get() = pick(0xFFDAE7FF, 0xFF203056)
val Raised get() = pick(0xFFFFFFFF, 0xFF2A3D69)       // wybrana wartość na polu
val Off get() = pick(0xFFC6D1E3, 0xFF34425F)          // wyłączony przełącznik
val Ink get() = pick(0xFF0B1B3A, 0xFFE9EFFB)
val Soft get() = pick(0xFF5A6A88, 0xFF94A3BF)
val Hair get() = pick(0xFFE6ECF5, 0xFF1D2942)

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
