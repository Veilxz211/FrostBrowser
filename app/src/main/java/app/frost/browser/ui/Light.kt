package app.frost.browser.ui

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Shader
import android.os.Build
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Shoots a little past 1 and comes back: things that pop into place. */
fun popEase(x: Float): Float {
    val u = x.coerceIn(0f, 1f) - 1f
    return 1f + 2.7f * u * u * u + 1.7f * u * u
}

/** A band of light crossing a surface from one end to the other; [s] from 0 to 1. */
fun DrawScope.drawSheen(s: Float, toRight: Boolean, tint: Color, strength: Float) {
    if (s <= 0.001f || s >= 0.999f) return
    val half = maxOf(size.width * 0.28f, 40.dp.toPx())
    val run = size.width + 2 * half
    val x = -half + run * (if (toRight) s else 1f - s)
    val a = strength * sin(PI.toFloat() * s)
    drawRect(Brush.linearGradient(
        0f to Color.Transparent, 0.28f to tint.copy(alpha = a * 0.5f), 0.5f to lerp(tint, Color.White, 0.6f).copy(alpha = a), 0.72f to tint.copy(alpha = a * 0.5f), 1f to Color.Transparent,
        start = Offset(x - half, 0f), end = Offset(x + half, size.height * 0.6f),
    ))
}
