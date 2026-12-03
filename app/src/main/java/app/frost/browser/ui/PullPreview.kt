package app.frost.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.engine.Tab
import app.frost.browser.util.Accent
import app.frost.browser.util.Urls
import dev.chrisbanes.haze.HazeState
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What you see while pulling the bar up ("drawing the bow"): the page has already been
 * shrunk into the centre card by the screen; this adds its title, the neighbouring cards
 * sliding in from the sides, the glowing string, and – the moment it is armed – the ⋯
 * button snapping in. Everything sits exactly where the
 * real switcher draws it, so letting go hands over without a jump.
 */
@Composable
fun PullPreview(
    tabs: List<Tab>,
    selected: Tab?,
    card: Rect,
    progress: Float,
    armed: Boolean,
    private: Boolean,
    /** How high the bar is lifted right now (px) – the ⋯ button rides along with it. */
    lift: Float,
    /** The page's haze, so the ⋯ glass blurs the page like the bar does. */
    haze: HazeState,
) {
    val base = palette()
    val pal = if (private) remember(base) { FrostPalette(true, Accent.Frost, base.glassLevel, base.reduceMotion) } else base
    CompositionLocalProvider(LocalPalette provides pal) {
        val p = palette()
        val density = LocalDensity.current
        val e = progress.coerceIn(0f, 1f)
        val stepPx = card.width + with(density) { 16.dp.toPx() }

        Box(Modifier.fillMaxSize()) {
            val screenW = card.center.x * 2f

            // ---- neighbours slide in from the sides ----
            val i = tabs.indexOf(selected)
            listOf(-1, 1).forEach { side ->
                val t = tabs.getOrNull(i + side) ?: return@forEach
                val target = card.center.x + side * stepPx
                val start = card.center.x + side * (screenW / 2f + card.width * 0.75f)
                val cx = start + (target - start) * e
                PreviewCard(
                    tab = t,
                    card = card,
                    modifier = Modifier
                        .offset { IntOffset((cx - card.width / 2f).roundToInt(), card.top.roundToInt()) }
                        .graphicsLayer { scaleX = 0.86f; scaleY = 0.86f; alpha = 0.55f * e },
                )
            }

            // ---- the centre card's icon fades into its corner as the page settles into the card ----
            if (selected != null) {
                CornerFavicon(
                    selected,
                    Modifier
                        .offset { IntOffset(card.left.roundToInt(), card.top.roundToInt()) }
                        .graphicsLayer { alpha = ramp(e, 0.7f, 1f) },
                )
            }

            // ---- the moment the pull is armed, ⋯ snaps in from the side ----
            val snapIn = spring<IntOffset>(dampingRatio = 0.55f, stiffness = 900f)
            AnimatedVisibility(
                visible = armed,
                enter = slideInHorizontally(snapIn) { it } + scaleIn(spring(0.55f, 900f), 0.3f) + fadeIn(spring(stiffness = 1500f)),
                exit = slideOutHorizontally(snapIn) { it } + scaleOut(spring(stiffness = 1500f), 0.3f) + fadeOut(spring(stiffness = 1500f)),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .padding(start = 14.dp, bottom = 8.dp)
                    .graphicsLayer { translationY = -lift },
            ) {
                RoundGlassButton(haze, Icons.Rounded.MoreHoriz, size = 54.dp) { }
            }
        }
    }
}

@Composable
private fun PreviewCard(tab: Tab, card: Rect, modifier: Modifier) {
    val p = palette()
    val density = LocalDensity.current
    val w = with(density) { card.width.toDp() }
    val h = with(density) { card.height.toDp() }
    Box(
        modifier
            .size(w, h)
            .clip(RoundedCornerShape(30.dp))
            .background(if (p.dark) Color(0xFF1E1E24) else Color.White),
    ) {
        CardFace(tab)
        CornerFavicon(tab, Modifier.align(Alignment.TopStart))
    }
}