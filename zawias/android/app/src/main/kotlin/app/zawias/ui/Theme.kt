package app.zawias.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import app.zawias.R
import app.zawias.core.Look

/** Kolory przycisków konsoli. Każdy ma jedno znaczenie w całej aplikacji. */
val Red = Color(0xFFE5364B)      // A: gram, potwierdzam
val RedEdge = Color(0xFFA81E33)
val Yellow = Color(0xFFF6B820)   // B: uwaga
val Blue = Color(0xFF3E7CFF)     // X: szukam, komputer
val BlueEdge = Color(0xFF2452BD)
val Green = Color(0xFF26B27A)    // Y: połączone, gotowe
val Plum = Color(0xFF1D1B2A)
val PlumLow = Color(0xFF14121F)
val PlumUp = Color(0xFF2B2740)
val Shell = Color(0xFFF1EFF8)
val ShellSoft = Color(0xFFA8A2C0)

@Immutable
class Colors(val dark: Boolean, val back: Color, val surface: Color, val edge: Color, val field: Color, val ink: Color, val soft: Color, val good: Color, val warn: Color)

private val LightColors = Colors(false, Color(0xFFE9E7F1), Color(0xFFFBFAFE), Color(0xFFCFCBDF), Color(0xFFEFEDF6), Plum, Color(0xFF615D77), Color(0xFF137A51), Color(0xFF8A5B00))
private val DarkColors = Colors(true, PlumLow, Color(0xFF242136), Color(0xFF0D0B15), Color(0xFF171524), Shell, ShellSoft, Color(0xFF4FD19C), Yellow)

val LocalColors = staticCompositionLocalOf { LightColors }

@OptIn(ExperimentalTextApi::class)
val Gabarito = FontFamily(listOf(400, 500, 600, 700, 800).map {
    Font(R.font.gabarito, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})

object Type {
    private fun style(size: Int, line: Int, weight: Int) = TextStyle(fontFamily = Gabarito, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight))
    val huge = style(52, 54, 700)
    val title = style(32, 36, 700)
    val head = style(22, 27, 700)
    val key = style(22, 26, 700)
    val body = style(17, 23, 500)
    val small = style(15, 20, 500)
    val timer = huge.copy(fontFeatureSettings = "tnum")
}

@Composable
fun ZawiasTheme(look: Look, content: @Composable () -> Unit) {
    val dark = when (look) { Look.AUTO -> isSystemInDarkTheme(); Look.DARK -> true; Look.LIGHT -> false }
    val view = LocalView.current
    LaunchedEffect(dark) {
        (view.context as? Activity)?.window?.let {
            WindowCompat.getInsetsController(it, view).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
        }
    }
    CompositionLocalProvider(LocalColors provides if (dark) DarkColors else LightColors, content = content)
}
