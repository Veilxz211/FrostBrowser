package app.frost.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.frost.browser.engine.Tab
import dev.chrisbanes.haze.HazeState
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
    /** Where the page starts at rest: below the status bar. */
    pageTop: Float,
    progress: () -> Float,
    armed: Boolean,
    private: Boolean,
    /** How high the bar is lifted right now (px) – the ⋯ button rides along with it. */
    lift: () -> Float,
    /** The page's haze, so the ⋯ glass blurs the page like the bar does. */
    haze: HazeState,
) {
    val base = palette()
    val pal = if (private) remember(base) { base.asDark() } else base
    CompositionLocalProvider(LocalPalette provides pal) {
        val p = palette()
        val density = LocalDensity.current
        fun e() = progress().coerceIn(0f, 1f)   // read while placing and drawing only
        val stepPx = card.width + with(density) { 16.dp.toPx() }

        Box(Modifier.fillMaxSize()) {
            val screenW = card.center.x * 2f

            // ---- neighbours slide in from the sides ----
            val i = tabs.indexOf(selected)
            listOf(-1, 1).forEach { side ->
                val t = tabs.getOrNull(i + side) ?: return@forEach
                val target = card.center.x + side * stepPx
                val start = card.center.x + side * (screenW / 2f + card.width * 0.75f)
                PreviewCard(
                    tab = t,
                    card = card,
                    modifier = Modifier
                        .offset { IntOffset((start + (target - start) * e() - card.width / 2f).roundToInt(), card.top.roundToInt()) }
                        .graphicsLayer { scaleX = 0.86f; scaleY = 0.86f; alpha = 0.55f * e() },
                )
            }

            // ---- the centre card's icon appears in its corner and rides there with the shrinking page ----
            if (selected != null) {
                CornerFavicon(
                    selected,
                    Modifier
                        .offset { IntOffset((card.left * e()).roundToInt(), (pageTop + (card.top - pageTop) * e()).roundToInt()) }
                        .graphicsLayer { alpha = ramp(e(), 0.6f, 1f) },
                )
            }

            // ---- the moment the pull is armed, ⋯ snaps in from the side ----
            val snapIn = spring<IntOffset>(dampingRatio = 0.75f, stiffness = 700f)
            AnimatedVisibility(
                visible = armed,
                enter = slideInHorizontally(snapIn) { it } + scaleIn(spring(0.75f, 700f), 0.3f) + fadeIn(spring(stiffness = 1500f)),
                exit = slideOutHorizontally(snapIn) { it } + scaleOut(spring(stiffness = 1500f), 0.3f) + fadeOut(spring(stiffness = 1500f)),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .padding(start = BAR_SIDE, bottom = BAR_BOTTOM)
                    .graphicsLayer { translationY = -lift() },
            ) {
                RoundGlassButton(haze, Icons.Rounded.MoreHoriz, size = p.bar) { }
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