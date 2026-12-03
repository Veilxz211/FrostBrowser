package app.frost.browser.ui

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.frost.browser.util.Accent
import app.frost.browser.util.GlassLevel
import app.frost.browser.util.Prefs
import app.frost.browser.util.ThemeMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/** Palette shared by all frosted surfaces. */
class FrostPalette(
    val dark: Boolean,
    accentSet: Accent = Accent.Frost,
    val glassLevel: GlassLevel = GlassLevel.Normal,
    val reduceMotion: Boolean = false,
) {
    val content = if (dark) Color(0xFFF5F5F7) else Color(0xFF16161A)
    val secondary = content.copy(alpha = 0.6f)
    val base = if (dark) Color(0xFF0B0F17) else Color(0xFFF3F6FB)
    private val tintAlpha = (0.55f + glassLevel.tintBoost).coerceIn(0.2f, 0.9f)
    val tint = if (dark) Color(0xFF1C1C22).copy(alpha = tintAlpha) else Color.White.copy(alpha = tintAlpha)
    val fallback = if (dark) Color(0xFF1C1C22).copy(alpha = 0.92f) else Color.White.copy(alpha = 0.92f)
    val chip = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)
    val accent = Color(accentSet.a)
    val accent2 = Color(accentSet.b)
    val danger = Color(0xFFFF5A5F)

    /** Deep gradient used behind the tab switcher (Arc-like dusk). */
    val dusk = if (dark) listOf(Color(0xFF0B1630), Color(0xFF12284F), Color(0xFF0E1E3A))
    else listOf(Color(0xFFE6F0FF), Color(0xFFE0F4FF), Color(0xFFEAF0FF))
}

val LocalPalette = staticCompositionLocalOf { FrostPalette(false) }

@Composable
@ReadOnlyComposable
fun palette(): FrostPalette = LocalPalette.current

@Composable
fun rememberPalette(prefs: Prefs): FrostPalette {
    val system = isSystemInDarkTheme()
    val dark = when (prefs.theme) {
        ThemeMode.System -> system
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val accent = prefs.accent
    val glass = prefs.glass
    val reduce = prefs.reduceMotion
    return remember(dark, accent, glass, reduce) { FrostPalette(dark, accent, glass, reduce) }
}

// ------------------------------------------------------------------ motion

/** Springs used everywhere, so the whole app moves with one personality. */
object Motion {
    /** Lively, slightly bouncy: panels, cards, buttons. */
    fun <T> bouncy(p: FrostPalette): FiniteAnimationSpec<T> =
        if (p.reduceMotion) snap() else spring(dampingRatio = 0.72f, stiffness = 420f)

    /** Quick and settled: fades, small state changes. */
    fun <T> snappy(p: FrostPalette): FiniteAnimationSpec<T> =
        if (p.reduceMotion) snap() else spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)

    /** Soft and floaty: big layout moves (opening a tab). */
    fun <T> glide(p: FrostPalette): FiniteAnimationSpec<T> =
        if (p.reduceMotion) snap() else spring(dampingRatio = 0.86f, stiffness = 260f)
}

// ------------------------------------------------------------------ glass

/**
 * Frosted surface: just a real backdrop blur of whatever is behind (Android 12+)
 * with a soft tint – no shine, no rim. On Android < 12 Haze falls back to a
 * solid translucent tint.
 */
fun Modifier.glass(
    state: HazeState?,
    shape: Shape,
    p: FrostPalette,
    blur: Int = 28,
    strong: Boolean = false,
): Modifier {
    val tint = if (strong) p.tint.copy(alpha = (p.tint.alpha + 0.2f).coerceAtMost(1f)) else p.tint
    val style = HazeStyle(
        backgroundColor = p.base,
        tints = listOf(HazeTint(tint)),
        blurRadius = (blur * p.glassLevel.blurScale).dp,
        noiseFactor = 0f,
        fallbackTint = HazeTint(p.fallback),
    )
    return this
        .clip(shape)
        .then(if (state != null) Modifier.hazeEffect(state = state, style = style) else Modifier.background(p.fallback))
}

/**
 * "Levitation": a soft shadow under floating glass, so the bar stays visible on
 * white pages. Only the rim shows – the glass itself is opaque blurred page.
 */
fun Modifier.floating(shape: Shape, p: FrostPalette, elevation: Dp = 16.dp): Modifier =
    this.shadow(
        elevation = elevation,
        shape = shape,
        clip = false,
        ambientColor = Color.Black.copy(alpha = if (p.dark) 0.5f else 0.22f),
        spotColor = Color.Black.copy(alpha = if (p.dark) 0.7f else 0.38f),
    )

// ------------------------------------------------------------------ touch

/**
 * Click without a ripple; instead the element squishes under the finger and
 * springs back – the "alive" feel of Arc's buttons. Haptics are the feedback.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.bouncyClick(
    pressedScale: Float = 0.92f,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val p = palette()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = if (p.reduceMotion) snap() else if (pressed) spring(1f, 1400f) else spring(0.45f, 520f),
        label = "press",
    )
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .combinedClickable(
            interactionSource = source,
            indication = null,
            enabled = enabled,
            onClick = onClick,
            onLongClick = onLongClick,
        )
}

/** clickable without the Material ripple – haptics are our feedback. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.combinedClickableNoRipple(onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier =
    this.combinedClickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onClick,
        onLongClick = onLongClick,
    )
