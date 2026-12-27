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
import androidx.compose.ui.draw.dropShadow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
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
import dev.chrisbanes.haze.glass.GlassOptics
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.RefractionProfile
import dev.chrisbanes.haze.glass.hazeGlass

/** Palette shared by all frosted surfaces. */
class FrostPalette(
    val dark: Boolean,
    accentSet: Accent = Accent.Frost,
    val glassLevel: GlassLevel = GlassLevel.Normal,
    val reduceMotion: Boolean = false,
    val barSize: BarSize = BarSize.Compact,
) {
    val content = if (dark) Color(0xFFF5F5F7) else Color(0xFF16161A)
    val secondary = content.copy(alpha = 0.62f)
    val base = if (dark) Color(0xFF0B0F17) else Color(0xFFF3F6FB)
    val fallback = if (dark) Color(0xFF1C1C22).copy(alpha = 0.92f) else Color.White.copy(alpha = 0.92f)
    val chip = if (dark) Color.White.copy(alpha = 0.10f) else Color(0xFF0B1B3A).copy(alpha = 0.06f)
    /** Hairline that catches the light around cards and chips lying on glass. */
    val hairline = if (dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.55f)
    val accent = Color(accentSet.a)
    val accent2 = Color(accentSet.b)
    val danger = Color(0xFFFF5A5F)

    /** Height of the bottom bar and of everything that lines up with it (the "+" bubble, the search field). */
    val bar: Dp = barSize.height.dp
    /** Distance from the bar to whatever floats above it. */
    val aboveBar: Dp = bar + BAR_BOTTOM + 10.dp

    /** Same settings, another theme (the private deck is always dark). */
    fun asDark() = FrostPalette(true, Accent.Frost, glassLevel, reduceMotion, barSize)

    // The glass "recipes". Haze compares styles by identity, so they are built once per palette.
    private val materials = HashMap<Int, GlassStyle>()
    private val shaped = HashMap<Pair<Int, RoundedCornerShape>, GlassStyle>()
    private val sheets = HashMap<Int, HazeBlurStyle>()

    internal fun material(shape: RoundedCornerShape, blur: Int, strong: Boolean): GlassStyle {
        val key = blur * 2 + if (strong) 1 else 0
        // a morphing capsule asks for a new shape every frame: keep the cache small
        if (shaped.size > 48) shaped.clear()
        return shaped.getOrPut(key to shape) {
            materials.getOrPut(key) { buildMaterial(this, blur, strong) }.then { shape(shape) }
        }
    }

    internal fun sheet(blur: Int): HazeBlurStyle = sheets.getOrPut(blur) { buildSheet(this, blur) }
}

/** Side and bottom margins of the bar, and the gap between the capsule and the "+" bubble. */
val BAR_SIDE = 14.dp
val BAR_BOTTOM = 6.dp
val BAR_GAP = 7.dp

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
    return remember(dark, accent, glass, reduce, bar) { FrostPalette(dark, accent, glass, reduce, bar) }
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
 * Frosted glass. Panels, pills and bubbles are a real optical material: the page behind them is
 * blurred, its colours are pushed up (so the glass glows with what is underneath instead of going
 * grey), bent along the rounded edge like in a thick pane, and finished with a bright rim and a
 * soft light from above. Under a finger the glass lights up a little.
 *
 * Whole-screen sheets (square corners) have no edge to bend, so they get a cheaper deep blur with
 * a fine grain.
 *
 * Android 13+ draws all of it, 12 the blur without the bending, older versions a solid tint.
 */
fun Modifier.glass(
    state: HazeState?,
    shape: Shape,
    p: FrostPalette,
    blur: Int = 28,
    strong: Boolean = false,
): Modifier {
    if (state == null || shape !is RoundedCornerShape) return clip(shape).background(p.fallback)
    if (shape == SHEET) return clip(shape).hazeBlur(HazeInput.Sources(state), p.sheet(blur))
    // glass first, clip second: the rim is drawn right on the edge and the clip would shave it off
    return hazeGlass(HazeInput.Sources(state), p.material(shape, blur, strong)).clip(shape)
}

/** The shape of a sheet that covers the whole screen. */
private val SHEET = RoundedCornerShape(0.dp)

private fun buildMaterial(p: FrostPalette, blur: Int, strong: Boolean): GlassStyle {
    val dark = p.dark
    val level = p.glassLevel
    val radius = (blur * 0.62f * level.blurScale).dp
    // how milky the pane is: enough for the text on it to read on any page, no more
    val milk = ((if (strong) 0.58f else 0.36f) + level.tintBoost + if (dark) 0.10f else 0f).coerceIn(0.12f, 0.9f)
    val pane = if (dark) Color(0xFF14161E) else Color.White
    return GlassStyle {
        optics(
            GlassOptics.regular.copy(
                blurRadius = OpticalSizeValue.Fixed(radius),
                depth = OpticalSizeValue.Fixed(1f),
                refractionStrength = 0.8f,
                refractionDisplacement = if (strong) 26.dp else 34.dp,
                refractionProfile = RefractionProfile.Edge(if (strong) 14.dp else 16.dp),
            )
        )
        backgroundColor(p.base)
        tint(pane.copy(alpha = milk))
        fallbackColor(p.fallback)
        chromaMultiplier(if (dark) 1.7f else 1.8f)
        contrast(if (dark) -0.12f else 0f)
        whitePoint(if (dark) -0.12f else 0.22f)
        chromaticAberrationStrength(if (strong) 0f else 0.10f)
        lightPosition(Alignment.TopCenter)
        specularIntensity(if (dark) 0.42f else 0.62f)
        ambientResponse(if (dark) 0.10f else 0.18f)
        edgeSoftness(1.dp)
        edgeShadow(Color.Black.copy(alpha = if (dark) 0.30f else 0.08f))
        edgeOutline(Color.Black.copy(alpha = if (dark) 0.45f else 0.10f), 0.6.dp, topAndBottomStrength = 0.6f)
        rimHighlight(if (dark) 0.34f else 0.95f, 1.dp, 0.45f)
        if (!p.reduceMotion) pressed {
            animate(spring(1f, 1400f), spring(0.7f, 300f)) {
                lightingIntensity(0.55f)
                refractionMultiplier(1.35f)
            }
        }
    }
}

private fun buildSheet(p: FrostPalette, blur: Int): HazeBlurStyle {
    val milk = ((if (p.dark) 0.66f else 0.60f) + p.glassLevel.tintBoost).coerceIn(0.3f, 0.92f)
    val pane = if (p.dark) Color(0xFF12141B) else Color(0xFFF7F9FD)
    val vivid = ColorMatrix().apply { setToSaturation(if (p.dark) 1.7f else 1.9f) }
    return HazeBlurStyle {
        backgroundColor(p.base)
        blurRadius((blur * 1.2f * p.glassLevel.blurScale).dp)
        noiseFactor(0.05f)
        colorEffects(
            listOf(
                HazeColorEffect.colorFilter(ColorFilter.colorMatrix(vivid)),
                HazeColorEffect.tint(pane.copy(alpha = milk)),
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
    .dropShadow(shape, Shadow(radius = elevation * 1.6f, color = ShadowInk, offset = DpOffset(0.dp, elevation * 0.45f), alpha = if (p.dark) 0.50f else 0.20f))
    .dropShadow(shape, Shadow(radius = 3.dp, color = ShadowInk, offset = DpOffset(0.dp, 1.dp), alpha = if (p.dark) 0.40f else 0.12f))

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
