package app.frost.browser.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import app.frost.browser.haptics.LocalHaptics
import kotlin.math.max

/*
 * Every menu, question and card of the app is one and the same thing: a solid sheet of "paper" that
 * unfolds from the place it belongs to. It never slides across the screen and never blurs anything.
 */

/** Where a pop-up sits, which is also what it unfolds from. */
sealed interface Spot {
    /** The middle of the screen: questions that need an answer. */
    data object Middle : Spot

    /** Right above the bar; [side] 0 is the left end of the bar, 1 the right one. */
    data class Bar(val side: Float = 0.5f) : Spot

    /** By the place the finger touched (in window pixels): below it, or above when there is no room. */
    data class At(val point: Offset) : Spot
}

/** How far the pop-up around has come (0 away, 1 in place), and whether it still takes touches. */
private class Pop(val t: () -> Float, val live: Boolean)

private val LocalPop = compositionLocalOf { Pop({ 1f }, true) }

private val Unfolding = CubicBezierEasing(0.2f, 0.75f, 0.2f, 1f)

/** Shows [content] while [value] is there, and keeps drawing the last one while it goes away. */
@Composable
fun <T : Any> PopHost(value: T?, id: (T) -> Any = { it }, content: @Composable (T) -> Unit) {
    val p = palette()
    var last by remember { mutableStateOf(value) }
    if (value != null) last = value
    val t = remember { Animatable(0f) }
    val live = value != null
    LaunchedEffect(live) {
        if (live) {
            if (p.reduceMotion) t.snapTo(1f) else t.animateTo(1f, tween(300, easing = Unfolding))
        } else {
            if (p.reduceMotion) t.snapTo(0f) else t.animateTo(0f, tween(130, easing = FastOutLinearInEasing))
            last = null
        }
    }
    val pop = remember(live) { Pop({ t.value }, live) }
    last?.let { v -> key(id(v)) { CompositionLocalProvider(LocalPop provides pop) { content(v) } } }
}

private val POP_RADIUS = 26.dp

/** The part of the sheet that has unfolded so far. */
private fun unfolded(size: Size, t: Float, from: Offset, start: Size, radius: Float): RoundRect {
    val w = size.width * lerp(start.width, 1f, t)
    val h = size.height * lerp(start.height, 1f, t)
    val x = (size.width - w) * from.x
    val y = (size.height - h) * from.y
    return RoundRect(x, y, x + w, y + h, CornerRadius(minOf(radius, h / 2, w / 2)))
}

/**
 * The sheet itself. [width] is how wide it would like to be (always at most the screen);
 * [onOutside] is a tap next to it, null when that must not do anything but wait for an answer.
 */
@Composable
fun PopCard(spot: Spot, width: Dp, onOutside: (() -> Unit)?, content: @Composable () -> Unit) {
    val p = palette()
    val pop = LocalPop.current
    val density = LocalDensity.current
    val top = WindowInsets.statusBars.getTop(density)
    val nav = WindowInsets.navigationBars.getBottom(density)
    val ime = WindowInsets.ime.getBottom(density)
    // set while laying out, read while drawing
    var from by remember { mutableStateOf(Offset(0.5f, 0.5f)) }
    // mostly in height: words must not be cut off at the sides on the way
    val start = when (spot) {
        Spot.Middle -> Size(0.9f, 0.5f)
        is Spot.Bar -> Size(0.88f, 0.2f)
        is Spot.At -> Size(0.84f, 0.1f)
    }
    val dim = when (spot) {
        Spot.Middle -> if (p.dark) 0.55f else 0.34f
        is Spot.Bar -> if (p.dark) 0.42f else 0.24f
        is Spot.At -> if (p.dark) 0.32f else 0.14f
    }
    Layout(
        content = {
            Box(
                Modifier
                    .graphicsLayer {
                        val t = pop.t()
                        // coming: the sheet unfolds; going: it only gives way a little and fades
                        val k = if (pop.live) t else 1f - (1f - t) * 0.12f
                        val origin = from
                        val r = POP_RADIUS.toPx()
                        shape = object : Shape {
                            override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
                                Outline.Rounded(unfolded(size, k, origin, start, r))
                        }
                        clip = true
                        alpha = if (pop.live) (t * 6f).coerceAtMost(1f) else t
                        shadowElevation = 18.dp.toPx()
                        ambientShadowColor = PopShadow
                        spotShadowColor = PopShadow
                    }
                    .background(p.pop)
                    .drawWithContent {
                        drawContent()
                        val t = pop.t()
                        val r = unfolded(size, if (pop.live) t else 1f - (1f - t) * 0.12f, from, start, POP_RADIUS.toPx())
                        drawRoundRect(p.outline, Offset(r.left, r.top), Size(r.width, r.height), r.topLeftCornerRadius, Stroke(1.dp.toPx()))
                    }
                    .then(
                        // on its way out: nothing on it can be tapped a second time
                        if (pop.live) Modifier.combinedClickableNoRipple { }
                        else Modifier.pointerInput(Unit) {
                            awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
                        }
                    ),
            ) {
                // what is written on it stays where it is and only comes to light
                Box(Modifier.graphicsLayer { alpha = if (pop.live) ((pop.t() - 0.25f) / 0.5f).coerceIn(0f, 1f) else 1f }) { content() }
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .drawBehind { drawRect(Color.Black.copy(alpha = dim * pop.t().coerceIn(0f, 1f))) }
            .then(if (pop.live) Modifier.combinedClickableNoRipple { onOutside?.invoke() } else Modifier),
    ) { measurables, c ->
        val side = 12.dp.roundToPx()
        val w = minOf(width.roundToPx(), c.maxWidth - 2 * side)
        val high = top + 8.dp.roundToPx()
        val low = c.maxHeight - when (spot) {
            Spot.Middle -> max(nav, ime) + 16.dp.roundToPx()
            else -> max(nav + p.aboveBar.roundToPx(), ime + 8.dp.roundToPx())
        }
        val room = (low - high).coerceAtLeast(0)
        val most = if (spot is Spot.At) minOf(room, (c.maxHeight * 0.62f).toInt()) else room
        val card = measurables.first().measure(Constraints(minWidth = w, maxWidth = w, minHeight = 0, maxHeight = most))
        val x: Int
        val y: Int
        when (spot) {
            Spot.Middle -> {
                x = (c.maxWidth - w) / 2
                y = high + (room - card.height) / 2
                from = Offset(0.5f, 0.5f)
            }
            is Spot.Bar -> {
                x = side + ((c.maxWidth - 2 * side - w) * spot.side).toInt()
                y = low - card.height
                from = Offset(spot.side, 1f)
            }
            is Spot.At -> {
                val gap = 22.dp.roundToPx()
                val below = spot.point.y.toInt() + gap
                val above = spot.point.y.toInt() - gap - card.height
                x = (spot.point.x.toInt() - w / 2).coerceIn(side, max(side, c.maxWidth - side - w))
                y = if (below + card.height <= low) below else if (above >= high) above
                else (if (low - below > above + card.height - high) low - card.height else high)
                from = Offset(
                    ((spot.point.x - x) / w).coerceIn(0f, 1f),
                    ((spot.point.y - y) / card.height.coerceAtLeast(1)).coerceIn(0f, 1f),
                )
            }
        }
        layout(c.maxWidth, c.maxHeight) { card.place(x, y) }
    }
}

private val PopShadow = Color(0xFF05122E)

/** Solid surface of things that float over the page (menus, chips, the find bar). */
fun Modifier.panel(shape: Shape, p: FrostPalette): Modifier = clip(shape).background(p.pop).border(1.dp, p.outline, shape)

// ------------------------------------------------------------------ the pieces pop-ups are made of

/** Icon on a tinted tile. */
@Composable
fun Badge(icon: ImageVector, size: Dp = 44.dp, danger: Boolean = false) {
    val p = palette()
    val ink = if (danger) p.danger else p.accentInk
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.34f)).background(ink.copy(alpha = if (p.dark) 0.20f else 0.12f)),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(size * 0.52f), tint = ink) }
}

/** Who is asking: the icon and the name of the site. */
@Composable
fun AskingSite(url: String?, name: String) {
    val p = palette()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Favicon(url, 22.dp)
        Spacer(Modifier.width(9.dp))
        Text(name, color = p.secondary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The answers, side by side; the one that goes on is filled. */
@Composable
fun PopButtons(ok: String, cancel: String?, danger: Boolean = false, enabled: Boolean = true, modifier: Modifier = Modifier, onOk: () -> Unit, onCancel: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    Row(modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (cancel != null) PopButton(cancel, p.chip, p.content, Modifier.weight(1f)) { haptics.fall(); onCancel() }
        PopButton(
            ok, (if (danger) p.danger else p.accent).copy(alpha = if (enabled) 1f else 0.4f), Color.White, Modifier.weight(1f),
        ) { if (enabled) { haptics.confirm(); onOk() } else haptics.error() }
    }
}

@Composable
private fun PopButton(text: String, fill: Color, ink: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .bouncyClick(0.96f, onClick = onClick)
            .clip(RoundedCornerShape(16.dp))
            .background(fill)
            .heightIn(min = 50.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = ink, fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis) }
}

/** A round button lying flat on a sheet. */
@Composable
fun RoundButton(icon: ImageVector, label: String? = null, size: Dp = 44.dp, onClick: () -> Unit) {
    val p = palette()
    Box(
        Modifier.size(size).clip(RoundedCornerShape(50)).background(p.chip).bouncyClick(0.85f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(size * 0.46f), tint = p.content) }
}

// ------------------------------------------------------------------ the same manner for the rest

/** Short messages above the bar: they swell up in place. */
fun chipIn(p: FrostPalette): EnterTransition = if (p.reduceMotion) EnterTransition.None
else fadeIn(tween(120)) + scaleIn(tween(280, easing = Unfolding), 0.86f, TransformOrigin(0.5f, 1f))

fun chipOut(p: FrostPalette): ExitTransition = if (p.reduceMotion) ExitTransition.None
else fadeOut(tween(120)) + scaleOut(tween(130), 0.95f, TransformOrigin(0.5f, 1f))

/** Whole-screen sheets: a short step towards you. */
fun sheetIn(p: FrostPalette): EnterTransition = if (p.reduceMotion) EnterTransition.None
else fadeIn(tween(140)) + scaleIn(tween(320, easing = Unfolding), 0.93f)

fun sheetOut(p: FrostPalette): ExitTransition = if (p.reduceMotion) ExitTransition.None
else fadeOut(tween(150)) + scaleOut(tween(170, easing = FastOutLinearInEasing), 0.96f)
