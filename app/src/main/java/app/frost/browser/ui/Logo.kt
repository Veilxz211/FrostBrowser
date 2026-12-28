package app.frost.browser.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val FrostBlue = Color(0xFF2F6BFF)
private val Sky = listOf(Color(0xFF4FC3FF), FrostBlue, Color(0xFF3B2BE0))

/**
 * The Frost mark: a twig of rime shaped like an F, its layers see-through where they overlap, and
 * a snowflake next to it. Same drawing as the app icon. With a transparent [tile] it is just the
 * twig. [grown] (0..1, a little over is fine) lets it freeze into being, branch by branch.
 */
@Composable
fun FrostMark(size: Dp = 72.dp, modifier: Modifier = Modifier, tile: Color = FrostBlue, grown: Float = 1f, ink: Color = Color.White) {
    Canvas(modifier.size(size)) {
        val bare = tile.alpha == 0f
        // a 108 grid like the icon's: the twig alone fills 54 of it, a tile leaves air around it
        val grid = if (bare) 54f else 82f
        val s = this.size.width / grid
        if (!bare) {
            val r = CornerRadius(this.size.width * 0.29f)
            drawRoundRect(if (tile == FrostBlue) Brush.linearGradient(Sky) else Brush.linearGradient(listOf(tile, tile)), cornerRadius = r)
            drawRoundRect(
                Brush.radialGradient(listOf(Color.White.copy(alpha = 0.3f), Color.Transparent), Offset(this.size.width * 0.25f, this.size.height * 0.15f), this.size.width * 0.8f),
                cornerRadius = r,
            )
        }
        fun at(x: Float, y: Float) = Offset((x - 54f + grid / 2f) * s, (y - 54f + grid / 2f) * s)
        fun branch(from: Offset, to: Offset, alpha: Float, start: Float) {
            val t = ((grown - start) / 0.4f).coerceIn(0f, 1f)
            if (t > 0f) drawLine(ink.copy(alpha = alpha), from, from + (to - from) * t, 14f * s, StrokeCap.Round)
        }
        branch(at(43.5f, 75f), at(43.5f, 45f), 0.45f, 0f)
        branch(at(43.5f, 64f), at(58.5f, 55.3f), 0.7f, 0.3f)
        branch(at(43.5f, 45f), at(65.5f, 32.3f), 0.95f, 0.45f)
        val dot = ((grown - 0.75f) / 0.25f).coerceIn(0f, 1.3f)
        if (dot > 0f) drawCircle(ink, 6.6f * s * dot, at(66f, 71.5f))
    }
}
