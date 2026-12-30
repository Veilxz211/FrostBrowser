package app.frost.browser.ui

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.frost.browser.util.Accent
import app.frost.browser.util.GlassLevel
import app.frost.browser.util.Prefs
import app.frost.browser.util.ThemeMode
import app.frost.browser.util.BarSize
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur

/** Palette shared by all frosted surfaces. */
class FrostPalette(
    val dark: Boolean,
    private val accentSet: Accent = Accent.Frost,
    val glassLevel: GlassLevel = GlassLevel.Normal,
    val reduceMotion: Boolean = false,
    val barSize: BarSize = BarSize.Compact,
    /** How much of what is under the bar its colour hides, 0..1. */
    val barFill: Float = 0.7f,
) {
    val accent = Color(accentSet.a)
    val accent2 = Color(accentSet.b)

    // greys with a breath of the chosen colour, so that everything belongs together (the same as on the computer)
    private fun grey(hex: Long, k: Float) = androidx.compose.ui.graphics.lerp(Color(hex), accent, k).let { Color(it.red, it.green, it.blue) }
    val content = if (dark) grey(0xFFEEEFF2, 0.02f) else grey(0xFF18191D, 0.03f)
    val secondary = if (dark) grey(0xFFA0A2AA, 0.05f) else grey(0xFF656871, 0.05f)
    /** Behind everything: the start screen and whole-screen sheets. */
    val base = if (dark) grey(0xFF0E0F12, 0.03f) else grey(0xFFF4F4F6, 0.025f)
    /** Things lying on the base: bars, cards. */
    val surface = if (dark) Color(0xFF1B1E26) else Color.White
    /** Menus, questions and chips: solid, and a step lighter than the rest in the dark so they stand out. */
    val pop = if (dark) grey(0xFF222328, 0.035f) else Color.White
    /** What is chosen lies a little higher than the rest. */
    val raised = if (dark) grey(0xFF3F4047, 0.05f) else Color.White
    val fallback = surface.copy(alpha = 0.96f)
    /** Fill of buttons and fields that lie on a surface. */
    val chip = if (dark) Color.White.copy(alpha = 0.08f) else Color(0xFF10204A).copy(alpha = 0.055f)
    /** Groups of rows on a sheet (settings, library). */
    /** Behind a site's icon: solid, it also lies on pictures. */
    val tile = if (dark) grey(0xFF2C2D32, 0.04f) else grey(0xFFF0F1F4, 0.02f)
    val card = if (dark) Color.White.copy(alpha = 0.055f) else Color.White
    /** Thin line between rows. */
    val divider = content.copy(alpha = if (dark) 0.08f else 0.07f)
    /** Edge of blurred surfaces and tiles: even all the way round, never a highlight. */
    val outline = if (dark) Color.White.copy(alpha = 0.09f) else Color(0xFF10204A).copy(alpha = 0.08f)
    /** The accent for icons and words: lighter on dark, so it can be read. */
    val accentInk = if (dark) androidx.compose.ui.graphics.lerp(accent, Color.White, 0.42f) else accent
    val danger = Color(0xFFFF5A5F)

    /** Height of the bottom bar and of everything that lines up with it (the "+" bubble, the search field). */
    val bar: Dp = barSize.height.dp
    /** Distance from the bar to whatever floats above it. */
    val aboveBar: Dp = bar + BAR_BOTTOM + 10.dp

    /** Same settings, another theme (the private deck is always dark). */
    /** The same look for a dark page under a light theme. */
    fun night() = if (dark) this else FrostPalette(true, accentSet, glassLevel, reduceMotion, barSize, barFill)
    fun asDark() = FrostPalette(true, Accent.Frost, glassLevel, reduceMotion, barSize, barFill)

    // The blur "recipes". Haze compares styles by identity, so they are built once per palette.
    private val frosts = HashMap<Int, HazeBlurStyle>()
    internal fun frost(blur: Int): HazeBlurStyle = frosts.getOrPut(blur) { buildFrost(this, blur) }
}

/** Side and bottom margins of the bar, and the gap between the capsule and the "+" bubble. */
val BAR_SIDE = 12.dp
val BAR_BOTTOM = 8.dp
val BAR_GAP = 8.dp

/** Violet wash over glass that belongs to a private tab. */
val PrivateTint = Color(0xFF5B2BD6).copy(alpha = 0.30f)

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
    val bar = prefs.barSize
    val fill = prefs.barFill
    return remember(dark, accent, glass, reduce, bar, fill) { FrostPalette(dark, accent, glass, reduce, bar, fill / 100f) }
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

    /** A card growing into the page: sets off softly, lands softly, never overshoots. */
    fun expand(p: FrostPalette): FiniteAnimationSpec<Float> =
        if (p.reduceMotion) snap() else tween(360, easing = CubicBezierEasing(0.3f, 0.15f, 0.15f, 1f))

    /** Soft and floaty: big layout moves. */
    fun <T> glide(p: FrostPalette): FiniteAnimationSpec<T> =
        if (p.reduceMotion) snap() else spring(dampingRatio = 0.86f, stiffness = 260f)
}

// ------------------------------------------------------------------ glass

/**
 * Frost: whatever lies underneath, softly blurred. No lens, no shine and no bright rim, so it reads
 * as a calm surface and not as a pane of glass. The blur goes wide, colours come through a touch
 * warmer than plain blur would leave them, and a thin even line closes the shape.
 *
 * Only for the bar and what belongs to it: menus and cards are solid (see [panel] and [PopCard]).
 * Android 11 and older get a solid tint instead of the blur.
 */
fun Modifier.glass(
    state: HazeState?,
    shape: Shape,
    p: FrostPalette,
    blur: Int = 28,
): Modifier {
    if (state == null) return clip(shape).background(p.fallback)
    return clip(shape).hazeBlur(HazeInput.Sources(state), p.frost(blur)).border(0.6.dp, p.outline, shape)
}

private fun buildFrost(p: FrostPalette, blur: Int): HazeBlurStyle {
    val milk = (p.barFill + (if (p.dark) 0.06f else -0.08f) + p.glassLevel.tintBoost).coerceIn(0.05f, 1f)
    val vivid = ColorMatrix().apply { setToSaturation(1.35f) }
    return HazeBlurStyle {
        backgroundColor(p.base)
        blurRadius((blur * 1.1f * p.glassLevel.blurScale).dp)
        noiseFactor(0f)
        colorEffects(
            listOf(
                HazeColorEffect.colorFilter(ColorFilter.colorMatrix(vivid)),
                HazeColorEffect.tint(p.surface.copy(alpha = milk)),
            )
        )
        fallbackColorEffect(HazeColorEffect.tint(p.fallback))
    }
}

/**
 * "Levitation": two soft shadows under floating glass – a wide, faint one that lifts it off the
 * page and a tight one that anchors it – so the bar stays visible on white pages too.
 */
fun Modifier.floating(shape: Shape, p: FrostPalette, elevation: Dp = 16.dp): Modifier = this
    .dropShadow(shape, Shadow(radius = elevation * 1.9f, color = ShadowInk, offset = DpOffset(0.dp, elevation * 0.45f), alpha = if (p.dark) 0.42f else 0.14f))
    .dropShadow(shape, Shadow(radius = 3.dp, color = ShadowInk, offset = DpOffset(0.dp, 1.dp), alpha = if (p.dark) 0.30f else 0.07f))

private val ShadowInk = Color(0xFF05122E)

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
