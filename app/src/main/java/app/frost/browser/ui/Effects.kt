package app.frost.browser.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * How many times [periodMs] has passed, off the system's clock. Everything drawn with the same period
 * is in step, so a background can be handed from one part of the screen to another without a jump.
 */
@Composable
fun rememberTurns(periodMs: Int, still: Boolean = false): androidx.compose.runtime.State<Double> {
    val turns = remember(periodMs) { androidx.compose.runtime.mutableDoubleStateOf(if (still) 0.0 else System.nanoTime() / 1e6 / periodMs) }
    androidx.compose.runtime.LaunchedEffect(periodMs, still) {
        if (!still) while (true) androidx.compose.animation.core.withInfiniteAnimationFrameNanos { turns.doubleValue = it / 1e6 / periodMs }
    }
    return turns
}

/** Colours for the drifting background blobs. */
fun auroraColors(p: FrostPalette, private: Boolean): List<Color> =
    if (private) listOf(Color(0xFF5B2BD6), Color(0xFF1F1A4A), Color(0xFF9B3FD1), Color(0xFF2A2F7A))
    else listOf(p.accent, p.accent2, Color(0xFF7DD3FC), Color(0xFF6C8CFF))

/**
 * Soft, blurred colour blobs slowly drifting around – a living gradient.
 * Cheap: a few radial gradients on one canvas, blurred once (Android 12+).
 */
@Composable
fun Aurora(
    colors: List<Color>,
    modifier: Modifier = Modifier,
    intensity: Float = 1f,
    periodMs: Int = 20_000,
) {
    val p = palette()
    val turns by rememberTurns(periodMs, still = p.reduceMotion)
    Box(modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .fillMaxSize()
                .blur(60.dp)
        ) {
            val w = size.width
            val h = size.height
            // all speeds are whole hundredths, so the pattern repeats without a jump after 100 turns
            val t = ((turns % 100.0) * 2 * Math.PI).toFloat()
            colors.forEachIndexed { i, c ->
                val phase = i * 1.7f
                val speed = 1f + i * 0.23f
                val cx = w * (0.5f + 0.38f * cos(t * speed + phase))
                val cy = h * (0.5f + 0.36f * sin(t * (1.25f - i * 0.15f) + phase * 1.3f))
                val r = w * (0.55f + 0.15f * sin(t + i))
                drawCircle(
                    Brush.radialGradient(
                        listOf(c.copy(alpha = (0.75f * intensity).coerceAtMost(1f)), Color.Transparent),
                        Offset(cx, cy), r,
                    ),
                    radius = r,
                    center = Offset(cx, cy),
                )
            }
        }
    }
}

/** How far a page has come: a thin line that fills along the lower edge of the bar. */
@Composable
fun LoadingLine(active: Boolean, progress: Float, modifier: Modifier = Modifier) {
    val p = palette()
    val on by animateFloatAsState(if (active) 1f else 0f, tween(if (active) 160 else 320), label = "lineOn")
    if (on <= 0.01f) return
    val far by animateFloatAsState(if (active) progress.coerceIn(0.06f, 1f) else 1f, tween(320), label = "line")
    Canvas(modifier.height(5.dp)) {
        val h = 2.5.dp.toPx()
        drawRoundRect(p.accent, size = androidx.compose.ui.geometry.Size(size.width * far, h), cornerRadius = CornerRadius(h / 2), alpha = on)
    }
}
