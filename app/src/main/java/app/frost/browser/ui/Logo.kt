package app.frost.browser.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val FrostBlue = Color(0xFF2F6BFF)

private const val HEX = "M54,35 L70.45,44.5 L70.45,63.5 L54,73 L37.55,63.5 L37.55,44.5 Z"

/**
 * The Frost mark – an ice crystal: a hexagon ring with an icy see-through face
 * and a dot at its heart, on a blue rounded tile. Same drawing as the app icon.
 */
@Composable
fun FrostMark(size: Dp = 72.dp, modifier: Modifier = Modifier, tile: Color = FrostBlue, spin: Float = 0f, ink: Color = Color.White) {
    val hex = remember { PathParser().parsePathString(HEX).toPath() }
    Canvas(modifier.size(size)) {
        val bare = tile.alpha == 0f
        // with a tile: the visible 66x66 part of the 108 icon grid; bare: just the crystal, filling the box
        val grid = if (bare) 42f else 66f
        val s = this.size.width / grid
        if (!bare) drawRoundRect(tile, cornerRadius = CornerRadius(18f * s))
        scale(s, pivot = Offset.Zero) {
            translate(-(54f - grid / 2f), -(54f - grid / 2f)) {
                // the crystal turns; the tile stays put
                rotate(spin, pivot = Offset(54f, 54f)) {
                    drawPath(hex, ink.copy(alpha = 0.22f))
                    drawPath(hex, ink, style = Stroke(width = 5f, join = StrokeJoin.Round))
                }
                drawCircle(ink, radius = 5f, center = Offset(54f, 54f))
            }
        }
    }
}
