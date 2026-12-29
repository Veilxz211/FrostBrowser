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

/**
 * Makes whatever a layer draws run together like liquid: it is blurred, and then only what is dense
 * enough is kept, with a sharp edge again. Shapes that come close grow a bridge, one that is pulled
 * apart thins out to a thread and tears. Needs Android 12; older ones see the plain shapes.
 */
fun gooEffect(radiusPx: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val keep = ColorMatrix(floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 20f, -20f * 0.47f * 255f,
    ))
    return android.graphics.RenderEffect.createChainEffect(
        android.graphics.RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(keep)),
        android.graphics.RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.DECAL),
    ).asComposeRenderEffect()
}

/** How much each bead of the stream thins out on the way: a thread with two swells in it and a heavy last drop. */
private val Thin = floatArrayOf(0.30f, 0.42f, 0.60f, 0.66f, 0.44f, 0.62f, 0.70f, 0.56f, 0.30f)
private val BEADS = Thin.size

/**
 * The bar as a liquid that is poured into the bubble at [c] (radius [r]). At rest it fills the capsule
 * from [left] to [right]; with [t] going to 1 its near end runs over first, the rest is drawn after it,
 * gets thinner and tears into drops, and the tail arrives last.
 *
 * In a hand (`even`) it is stretched between the bubble and the finger instead: the tail is exactly where the
 * finger has taken it ([t] of the way), a little up or down with it ([sag] px), and the rest in between.
 */
class Stream(val left: Float, val right: Float, val r: Float, val c: Offset) {
    private val rest = (right - left - 2 * r) / (BEADS - 1)
    private val path = Path()
    private fun u(i: Int, t: Float, even: Boolean) = if (even) t else ramp(t, i * 0.052f, 0.52f + i * 0.058f)   // 0 = the end next to the bubble
    /** In a hand it is still the bar at first, and only then begins to run. */
    private fun soft(t: Float, even: Boolean) = if (even) ramp(t, 0.08f, 0.38f) else 1f
    private fun x(i: Int, t: Float, even: Boolean): Float { val from = right - r - rest * i; return from + (c.x - from) * u(i, t, even) }
    /** Every bead bobs a little on the way, each a beat behind the one before. */
    private fun y(i: Int, t: Float, even: Boolean, sag: Float): Float {
        val v = u(i, t, even); val mid = sin(PI.toFloat() * v)
        val hand = if (even) sag.coerceIn(-r, r) * 0.6f * mid * i / (BEADS - 1) else 0f
        return c.y + r * 0.30f * mid * soft(t, even) * sin(v * 5.2f - i * 0.62f) + hand
    }
    private fun radius(i: Int, t: Float, even: Boolean): Float = r * (1f - Thin[i] * soft(t, even) * sin(PI.toFloat() * u(i, t, even)).coerceAtLeast(0f).pow(0.8f))

    /** [body] is the colour of the bar; it turns into [ink] from the bubble's side on. [deep] is its shaded underside. */
    fun draw(scope: DrawScope, t: Float, body: Color, ink: Color, deep: Color, even: Boolean, sag: Float) = with(scope) {
        path.rewind()
        for (i in BEADS - 1 downTo 0) {
            val ax = x(i, t, even); val ay = y(i, t, even, sag); val ra = radius(i, t, even)
            path.addOval(Rect(ax - ra, ay - ra, ax + ra, ay + ra))
            // to the bead ahead; the first one reaches for the bubble
            val bx = if (i == 0) c.x else x(i - 1, t, even); val by = if (i == 0) c.y else y(i - 1, t, even, sag)
            val rb = if (i == 0) r else radius(i - 1, t, even)
            val dx = bx - ax; val dy = by - ay
            val far = sqrt(dx * dx + dy * dy)
            if (far < 1f) continue
            val hold = if (i == 0) ramp(t, 0f, 0.16f) else 1f - 0.45f * ramp(far / rest, 1f, 1.9f) - 0.55f * ramp(far / rest, 1.75f, 2.15f)
            if (hold < 0.02f) continue
            val nx = -dy / far * hold; val ny = dx / far * hold
            path.moveTo(ax + nx * ra, ay + ny * ra)
            path.lineTo(bx + nx * rb, by + ny * rb)
            path.lineTo(bx - nx * rb, by - ny * rb)
            path.lineTo(ax - nx * ra, ay - ny * ra)
            path.close()
        }
        val stops = Array(7) { k ->
            val at = k / 6f
            at to lerp(body, ink, ramp(t + 0.30f * at, 0.18f, 0.50f))
        }
        drawPath(path, Brush.horizontalGradient(*stops, startX = left, endX = right))
        // lit from above, shaded below: it has a body
        val lit = ramp(t, 0.05f, 0.4f)
        val top = c.y - r; val h = 2 * r
        drawPath(path, Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.36f * lit), 0.42f to Color.White.copy(alpha = 0f),
            0.43f to deep.copy(alpha = 0f), 1f to deep.copy(alpha = 0.62f * lit), startY = top, endY = top + h,
        ))
    }

    /** The light the stream gives off while it runs. */
    fun glow(scope: DrawScope, t: Float, ink: Color, even: Boolean, sag: Float) = with(scope) {
        val a = 0.34f * sin(PI.toFloat() * ramp(t, 0.02f, 0.98f))
        for (i in 0 until BEADS step 2) drawHalo(Offset(x(i, t, even), y(i, t, even, sag)), radius(i, t, even), 20.dp.toPx(), ink, a * sin(PI.toFloat() * u(i, t, even)).coerceAtLeast(0f))
    }
}

/** Drops thrown out of a round thing that fall back into it: drawn on a [gooEffect] layer they tear off and melt in again. */
fun DrawScope.drawDrops(c: Offset, r: Float, b: Float, n: Int, ink: Color) {
    if (n == 0 || b <= 0.001f || b >= 0.999f) return
    for (i in 0 until n) {
        val at = (172f + i * 106f / (n - 1).coerceAtLeast(1)) * PI.toFloat() / 180f
        // some are quicker and fly further
        val v = (b * (1f + 0.35f * ((i * 3) % 4) / 3f)).coerceAtMost(1f)
        val far = r * 0.7f + (26f + 16f * ((i * 5) % 3) / 2f).dp.toPx() * sin(PI.toFloat() * v)
        drawCircle(ink, (8.5f - 1.6f * ((i * 2) % 3)).dp.toPx() * (1f - 0.35f * v), Offset(c.x + cos(at) * far, c.y + sin(at) * far))
    }
}

/** Soft light around a round thing; no blur, so it costs next to nothing. */
fun DrawScope.drawHalo(c: Offset, inner: Float, reach: Float, color: Color, alpha: Float) {
    if (alpha <= 0.005f) return
    val r = inner + reach
    drawCircle(
        Brush.radialGradient(
            0f to color.copy(alpha = alpha), (inner * 0.85f / r) to color.copy(alpha = alpha),
            ((inner + reach * 0.35f) / r) to color.copy(alpha = alpha * 0.38f), 1f to Color.Transparent,
            center = c, radius = r,
        ), r, c,
    )
}

/**
 * A splash of light from a round thing: a ring that runs outwards, and with [drops] small beads that
 * fly off and shrink. [b] goes from 0 to 1.
 */
fun DrawScope.drawSplash(c: Offset, r: Float, b: Float, a1: Color, a2: Color, drops: Int, power: Float) {
    if (b <= 0.001f || b >= 0.999f) return
    val e = 1f - (1f - b) * (1f - b) * (1f - b)
    val left = 1f - b
    drawCircle(
        Brush.linearGradient(listOf(a2, a1), Offset(c.x - r, c.y - r), Offset(c.x + r, c.y + r)),
        r + 24.dp.toPx() * e * power, c, alpha = left * left * 0.8f * power.coerceAtMost(1f), style = Stroke(3.5.dp.toPx() * left + 0.5f),
    )
    for (i in 0 until drops) {
        // towards the left and up: there is no room on the other sides
        val at = (165f + i * 120f / (drops - 1).coerceAtLeast(1)) * PI.toFloat() / 180f
        val far = r + (16f + 20f * ((i * 7) % 5) / 4f).dp.toPx() * e * power
        drawCircle(if (i % 2 == 0) a2 else a1, (3.4f - (i % 3) * 0.7f).dp.toPx() * left, Offset(c.x + cos(at) * far, c.y + sin(at) * far + 10.dp.toPx() * b * b), alpha = left.coerceIn(0f, 1f))
    }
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
