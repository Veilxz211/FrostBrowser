package app.frost.browser.ui

import app.frost.browser.util.tr

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.engine.Tab
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Urls
import dev.chrisbanes.haze.HazeState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Smooth 0..1 ramp between [a] and [b]. */
fun ramp(x: Float, a: Float, b: Float): Float {
    val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

/** The label the bar shows for a tab: the search query or the bare domain. */
fun barLabel(tab: Tab?): String {
    val q = Urls.searchQuery(tab?.url)
    return (q ?: Urls.displayHost(tab?.url)).ifEmpty { tr("Szukaj lub wpisz adres") }
}

val BAR_TEXT = 16.sp

/** Fill of the "+" bubble: the accent, or violet when it belongs to a private tab. */
fun plusBrush(p: FrostPalette, private: Boolean): Brush =
    Brush.linearGradient(if (private) listOf(Color(0xFF8B6CF6), Color(0xFF5B2BD6)) else listOf(p.accent2, p.accent))

/** What stands before the address: the site's icon, or a sign that says more (private, not encrypted, a search). */
@Composable
fun BarSymbol(tab: Tab?) = BarSymbol(tab?.url, tab?.private == true, tab?.secure != false)

@Composable
fun BarSymbol(url: String?, private: Boolean, secure: Boolean = true) {
    val p = palette()
    val icon = when {
        private -> FrostIcons.Incognito
        Urls.displayHost(url).isEmpty() || Urls.searchQuery(url) != null -> Icons.Rounded.Search
        !secure -> Icons.Rounded.Warning
        else -> null
    }
    if (icon != null) Icon(
        icon, null, Modifier.size(19.dp),
        tint = when { private -> Color(0xFFB79CFF); icon == Icons.Rounded.Warning -> p.danger; else -> p.secondary },
    )
    else Favicon(url, 22.dp)
}

/**
 * The Frost bar: a blurred capsule  ‹ · domain · ↻  and a detached "+" bubble in the accent colour.
 *
 *  - tap the domain        -> address sheet (search + page actions)
 *  - long-press the domain -> copy link
 *  - swipe the capsule ←/→ -> previous/next tab
 *  - pull it up and let go -> tab switcher (the screen drives that transition via [pullUp])
 *
 * Scrolling down collapses it: the capsule flows over the gap into the + bubble, which swallows it;
 * tapping the bubble brings it back. While a page loads, a colourful halo breathes behind it.
 *
 * Everything that moves is read while laying out or drawing, never while composing.
 */
@Composable
fun BottomBar(
    tab: Tab?,
    collapsed: Boolean,
    haze: HazeState,
    onBack: () -> Unit,
    onAddress: () -> Unit,
    onAddressLongPress: () -> Unit,
    onNewTab: () -> Unit,
    onSwipeTab: (direction: Int) -> Unit,
    onPullDrag: (upPx: Float) -> Unit,
    onPullEnd: () -> Unit,
    /** A finger is on the capsule (true) or has left it: time to get ready before anything moves. */
    onGrab: (Boolean) -> Unit = {},
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    canBack: Boolean = tab?.canGoBack == true,
    swipeEnabled: Boolean = true,
    /** Visual lift of the bar while it is being pulled (px, up is positive). */
    pullUp: () -> Float = { 0f },
    /** 0..1: how far the pull has turned the capsule into a bare link. */
    pullShrink: () -> Float = { 0f },
    /** The search field is standing in for the capsule. */
    capsuleHidden: Boolean = false,
    /** Tap on "+" while the quick menu is open: close it. */
    onPlusLongPress: () -> Unit = {},
    /** The quick menu is open. */
    plusOpen: Boolean = false,
    /** Hold "+" and drag up: how far the menu has been cranked out (0..1+). */
    onPlusCrank: (Float) -> Unit = {},
    /** The finger let go of the crank: open the menu or let it fall back. */
    onPlusCrankEnd: (open: Boolean) -> Unit = {},
    /** How far the menu is out (0..1): turns the "+" into a "×". */
    plusReveal: () -> Float = { 0f },
    /** 0 = plain "+", 1 = a download is running, 2 = it just finished. */
    downloadMode: Int = 0,
    /** 0..1, or below 0 when the size is unknown. */
    downloadProgress: Float = -1f,
    onDownloads: () -> Unit = {},
    /** Back arrow dragged to the right: tuck the capsule into the "+" bubble. */
    onHide: () -> Unit = {},
    /** The button at the right end of the capsule: reload, or stop while loading. */
    onReload: () -> Unit = {},
) {
    val p = palette()
    val haptics = LocalHaptics.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val tAnim = animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = if (p.reduceMotion) spring(1f, 10_000f) else spring(dampingRatio = 0.86f, stiffness = 240f),
        label = "collapse",
    )
    // a finger has hold of the bar's end: it goes where the finger goes, into the bubble or out of it
    // (0 = all out, 1 = all in), and once let go runs on from there. [held] lasts until it has come to rest.
    val grip = remember { Animatable(0f) }
    var held by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    fun t(): Float = (if (held) grip.value else tAnim.value).coerceIn(0f, 1f)
    LaunchedEffect(held, dragging, collapsed) {
        if (!held || dragging) return@LaunchedEffect
        val rest = if (collapsed) 1f else 0f
        if (p.reduceMotion) grip.snapTo(rest) else grip.animateTo(rest, spring(dampingRatio = 0.9f, stiffness = 300f))
        kotlinx.coroutines.withTimeoutOrNull(2000) { snapshotFlow { tAnim.value }.first { it == rest } }
        held = false
    }
    /** The end of the bar is now at [at] (0..1). */
    fun follow(at: Float) { scope.launch { grip.snapTo(at.coerceIn(0f, 1f)) } }
    fun take() { val from = t(); scope.launch { grip.snapTo(from); held = true }; dragging = true }
    // jelly: a short squash-and-wobble when the capsule lands in the bubble / pops out of it
    val bubbleJelly = remember { Animatable(0f) }
    val capJelly = remember { Animatable(0f) }
    fun wobble(a: Animatable<Float, *>, kick: Float) {
        if (p.reduceMotion) return
        scope.launch { a.snapTo(0f); a.animateTo(0f, spring(0.32f, 320f), initialVelocity = kick) }
    }

    // the bubble opens up a little for a capsule that a finger pushes towards it
    val hungry by animateFloatAsState(if (dragging && !collapsed) 1f else 0f, spring(0.8f, 400f), label = "hungry")

    // the "+" bubble's press, and its download moments
    var plusPressed by remember { mutableStateOf(false) }
    val plusPress by animateFloatAsState(
        if (plusPressed) 0.84f else 1f,
        if (p.reduceMotion) spring(1f, 10_000f) else if (plusPressed) spring(1f, 1400f) else spring(0.45f, 520f),
        label = "plusPress",
    )
    val burst = remember { Animatable(0f) }
    val doneTint by animateFloatAsState(if (downloadMode == 2) 1f else 0f, tween(if (downloadMode == 2) 260 else 600), label = "doneTint")
    var lastMode by remember { mutableIntStateOf(downloadMode) }
    LaunchedEffect(downloadMode) {
        val was = lastMode
        lastMode = downloadMode
        when {
            // the file drops into the bubble: it gulps it down
            downloadMode == 1 && was == 0 -> { haptics.fall(); wobble(bubbleJelly, 10f) }
            // done: a flash, a jiggle, a little celebration
            downloadMode == 2 -> {
                haptics.magic()
                wobble(bubbleJelly, 12f)
                if (!p.reduceMotion) { burst.snapTo(0f); burst.animateTo(1f, tween(750)); burst.snapTo(0f) }
            }
        }
    }
    // its right end flows over the gap into the bubble, then the whole capsule drains into it
    fun close() = ramp(t(), 0f, 0.35f)
    fun squeeze() = ramp(t(), 0.04f, 1f)
    // how far its contents have faded out
    fun shrink() = ramp(t(), 0f, 0.4f)
    fun pull() = pullShrink().coerceIn(0f, 1f)
    // the side controls fade away when collapsed or while the bar is being pulled
    fun sides() = (1f - ramp(shrink(), 0f, 0.45f)) * (1f - ramp(pull(), 0f, 0.5f))
    val capsuleOut by remember { derivedStateOf { held || t() < 0.985f } }
    val sidesOut by remember(pullShrink) { derivedStateOf { sides() > 0.01f } }

    val labelX = remember { Animatable(0f) }
    val switchPx = with(density) { 84.dp.toPx() }

    val query = Urls.searchQuery(tab?.url)
    val host = query ?: Urls.displayHost(tab?.url)
    val label = barLabel(tab)
    val private = tab?.private == true
    val onPage = tab != null && host.isNotEmpty()
    val loading = tab?.loading == true && tab.progress < 100
    val reloadShown by animateFloatAsState(if (onPage) 1f else 0f, Motion.bouncy(p), label = "reload")
    val backShown by animateFloatAsState(if (canBack) 1f else 0f, Motion.bouncy(p), label = "back")

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = BAR_SIDE)
            .padding(bottom = BAR_BOTTOM)
            .height(p.bar),
    ) {
        val full = maxWidth
        val bubble = p.bar
        val gap = BAR_GAP
        val capFull = full - bubble - gap

        // while pulling: become the switcher's link bar (between its ⋯ and +), centred
        val linkPill = (full - (p.bar + BAR_GAP) * 2).coerceAtLeast(96.dp)

        // ---- geometry of the morph (scroll collapse, then pull), all in px ----
        val fullPx = with(density) { full.toPx() }
        val barPx = with(density) { p.bar.toPx() }
        val gapPx = with(density) { gap.toPx() }
        val capFullPx = fullPx - barPx - gapPx
        val linkPx = with(density) { linkPill.toPx() }
        // where the end of the bar (at [rest] before) belongs when a finger that took hold at [from] is at [finger]:
        // it keeps its distance at first and slips right under the finger on the way
        val near = with(density) { 120.dp.toPx() }
        fun under(finger: Float, from: Float, rest: Float) = finger - (from - rest) * (1f - ramp(abs(finger - from), 0f, near))
        val travel = fullPx - barPx
        fun right(t: Float) = capFullPx + (gapPx + barPx) * ramp(t, 0f, 0.35f)
        fun left(t: Float) = (right(t) - barPx) * ramp(t, 0.04f, 1f)
        /** How far along the capsule is when its left end lies at [x]: that end is what a finger holds. */
        fun along(x: Float): Float {
            var a = 0f; var b = 1f
            repeat(14) { val m = (a + b) / 2f; if (left(m) < x) a = m else b = m }
            return if (x <= 0f) 0f else if (x >= travel) 1f else (a + b) / 2f
        }
        fun left() = left(t())
        fun right() = right(t())
        fun capW() = lerp((right() - left()).coerceAtLeast(barPx), linkPx, pull())
        // thinner while it stretches, plump again as it lands
        fun capH() = barPx - with(density) { 7.dp.toPx() } * sin(PI.toFloat() * squeeze())
        fun capX() = lerp(left(), (fullPx - linkPx) / 2f, pull())
        fun lift() = -pullUp()
        val morph = Modifier.layout { m, _ ->
            val w = capW().roundToInt().coerceAtLeast(1); val h = capH().roundToInt()
            val placed = m.measure(Constraints.fixed(w, h))
            layout(w, barPx.roundToInt()) { placed.place(capX().roundToInt(), ((barPx - h) / 2f).roundToInt()) }
        }
        fun solid() = 1f - ramp(t(), 0.75f, 0.985f)

        // left end of the capsule (the back arrow and around it): dragging from there to the right
        // tucks the capsule into the "+" bubble instead of swiping tabs
        val hideZone = with(density) { 104.dp.toPx() }
        val capXPx = rememberUpdatedState({ capX() })

        // ---- loading halo, follows the capsule's shape ----
        if (!capsuleHidden && capsuleOut) LoadingGlow(
            active = loading,
            progress = (tab?.progress ?: 0) / 100f,
            corner = p.bar / 2,
            modifier = morph.graphicsLayer { translationY = lift(); alpha = solid(); compositingStrategy = CompositingStrategy.ModulateAlpha },
        )

        // ---- the capsule (drains into the "+" bubble when scrolling down) ----
        if (!capsuleHidden && capsuleOut) Box(
            morph
                .graphicsLayer {
                    translationY = lift(); alpha = solid()
                    // fades with its shadow: a layer of its own would cut that off at the edges
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    // stretches sideways and flattens as it pops out, then settles
                    val j = capJelly.value
                    scaleX = 1f + 0.05f * j; scaleY = 1f - 0.08f * j
                    transformOrigin = TransformOrigin(1f, 0.5f)
                }
                .floating(CircleShape, p, elevation = 14.dp)
                .glass(haze, CircleShape, p, blur = 30)
                .then(if (private) Modifier.background(PrivateTint) else Modifier)
                .pointerInput(collapsed) {
                    if (collapsed) return@pointerInput
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        onGrab(true)
                        try { while (awaitPointerEvent().changes.any { it.pressed }) Unit } finally { onGrab(false) }
                    }
                }
                .pointerInput(tab?.id, swipeEnabled, collapsed, hideZone, travel) {
                    if (collapsed) return@pointerInput
                    // axis: 1 = swipe tabs, 2 = pull up, 3 = hide (started at the left end, by the back arrow)
                    var axis = 0
                    var total = Offset.Zero
                    var armed = false
                    var fromLeft = false
                    var startAbs = 0f
                    detectDragGestures(
                        onDragStart = { at ->
                            axis = 0; total = Offset.Zero; armed = false
                            fromLeft = at.x < hideZone
                            startAbs = at.x + capXPx.value()
                        },
                        onDragCancel = {
                            if (axis == 2) onPullEnd()
                            scope.launch { labelX.animateTo(0f, spring(0.7f, 400f)) }
                            dragging = false
                        },
                        onDragEnd = {
                            when {
                                axis == 3 && armed -> {
                                    haptics.confirm()
                                    onHide()
                                    dragging = false
                                    // the bubble swallows it with a jiggle
                                    scope.launch {
                                        kotlinx.coroutines.withTimeoutOrNull(1500) { snapshotFlow { t() }.first { it > 0.93f } } ?: return@launch
                                        haptics.softTick(); wobble(bubbleJelly, 7f)
                                    }
                                }
                                axis == 3 -> {
                                    haptics.tick(0.4f)
                                    dragging = false
                                }
                                axis == 1 && armed -> {
                                    val dir = if (total.x < 0) 1 else -1
                                    haptics.confirm()
                                    onSwipeTab(dir)
                                    scope.launch {
                                        labelX.snapTo(-labelX.value * 0.6f)
                                        labelX.animateTo(0f, spring(0.75f, 380f))
                                    }
                                }
                                axis == 2 -> onPullEnd()
                                else -> {
                                    if (axis != 0) haptics.tick(0.4f)
                                    scope.launch { labelX.animateTo(0f, spring(0.7f, 400f)) }
                                }
                            }
                        },
                        onDrag = { change, drag ->
                            change.consume()
                            total += drag
                            if (axis == 0 && total.getDistance() > 6f) {
                                val horizontal = abs(total.x) > abs(total.y)
                                axis = when {
                                    horizontal && fromLeft -> 3   // the link stays put
                                    horizontal && swipeEnabled -> 1
                                    else -> 2
                                }
                                haptics.tick(0.35f)
                                if (axis == 3) take()
                            }
                            if (axis == 3) {
                                // measured on screen: the capsule itself moves under the finger
                                val finger = change.position.x + capXPx.value()
                                val x = under(finger, startAbs, barPx / 2f) - barPx / 2f
                                val v = x / travel
                                follow(along(x))
                                val nowArmed = v > 0.3f
                                if (nowArmed != armed) { armed = nowArmed; if (armed) haptics.threshold() else haptics.tick() }
                            } else if (axis == 1) {
                                val x = total.x
                                val damped = if (abs(x) < switchPx) x else
                                    (switchPx + (abs(x) - switchPx) * 0.35f) * (if (x < 0) -1 else 1)
                                scope.launch { labelX.snapTo(damped) }
                                val nowArmed = abs(x) > switchPx
                                if (nowArmed != armed) { armed = nowArmed; if (armed) haptics.threshold() else haptics.tick() }
                            } else if (axis == 2) {
                                onPullDrag((-total.y).coerceAtLeast(0f))
                            }
                        },
                    )
                }
                ,
        ) {
            // domain, always centred in the capsule
            Box(
                Modifier
                    .fillMaxSize()
                    // the words keep the room they have at rest: they are not laid out again on the way
                    .layout { m, c ->
                        val w = lerp(capFullPx - 2 * (barPx - 2.dp.toPx()), linkPx - 32.dp.toPx(), pull()).roundToInt().coerceAtLeast(0)
                        val placed = m.measure(Constraints(minWidth = w, maxWidth = w, minHeight = c.maxHeight, maxHeight = c.maxHeight))
                        layout(c.maxWidth, c.maxHeight) { placed.place((c.maxWidth - w) / 2, 0) }
                    }
                    .then(
                        if (!collapsed) Modifier
                            .clip(CircleShape)
                            .bouncyClick(0.94f, onLongClick = { haptics.longPress(); onAddressLongPress() }) {
                                haptics.rise(); onAddress()
                            }
                        else Modifier
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier
                        .graphicsLayer {
                            // drifts towards the bubble as it drains, slides back out as it returns
                            val gone = shrink()
                            translationX = labelX.value + gone * 28.dp.toPx()
                            alpha = 1f - gone
                            val s = lerp(1f, 0.84f, gone)
                            scaleX = s; scaleY = s
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BarSymbol(tab)
                    Spacer(Modifier.width(9.dp))
                    AnimatedContent(
                        targetState = label,
                        transitionSpec = { fadeIn(Motion.snappy(p)) togetherWith fadeOut(Motion.snappy(p)) },
                        label = "host",
                    ) { l ->
                        Text(
                            l,
                            color = if (host.isEmpty()) p.secondary else p.content,
                            fontSize = BAR_TEXT,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // reload / stop (right)
            if (sidesOut && reloadShown > 0.01f) {
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .size(p.bar)
                        .graphicsLayer {
                            alpha = sides() * reloadShown
                            val s = 0.6f + 0.4f * reloadShown
                            scaleX = s; scaleY = s
                        }
                        .clip(CircleShape)
                        .bouncyClick(0.78f, enabled = !collapsed && reloadShown > 0.5f) {
                            haptics.tap(); onReload()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        loading,
                        transitionSpec = { (scaleIn(Motion.bouncy(p), 0.5f) + fadeIn(Motion.snappy(p))) togetherWith (scaleOut(Motion.snappy(p), 0.5f) + fadeOut(Motion.snappy(p))) },
                        label = "reloadIcon",
                    ) { busy ->
                        Icon(if (busy) Icons.Rounded.Close else Icons.Rounded.Refresh, if (busy) tr("Zatrzymaj") else tr("Odśwież"), Modifier.size(22.dp), tint = p.secondary)
                    }
                }
            }

            // back (left) – only when there is somewhere to go
            if (sidesOut && backShown > 0.01f) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .size(p.bar)
                        .graphicsLayer {
                            alpha = sides() * backShown
                            val s = 0.6f + 0.4f * backShown
                            scaleX = s; scaleY = s
                        }
                        .clip(CircleShape)
                        .bouncyClick(0.78f, enabled = !collapsed && backShown > 0.5f) { haptics.tap(); onBack() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, tr("Wstecz"), Modifier.size(19.dp).padding(start = 4.dp), tint = p.content)
                }
            }
        }

        // ---- the "+" bubble: stays put, swallows the capsule (a small gulp as it lands), rises when pulled.
        // Collapsed, it is the whole bar: tapping it brings the capsule back out.
        Box(
            Modifier
                .offset(x = full - bubble)
                .size(bubble)
                // collapsed: swipe left from the bubble and the capsule follows the finger back out
                .pointerInput(collapsed, travel) {
                    if (!collapsed) return@pointerInput
                    var armed = false
                    var startX = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { armed = false; startX = it.x; haptics.tick(0.35f); take() },
                        onDragEnd = {
                            if (armed) {
                                haptics.confirm()
                                wobble(capJelly, 6f)
                                onExpand()
                            } else {
                                haptics.tick(0.4f)
                            }
                            dragging = false
                        },
                        onDragCancel = { dragging = false },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            // the end of the bar sticks to the finger
                            val out = barPx / 2f - under(change.position.x, startX, barPx / 2f)
                            val v = out / travel
                            follow(along(travel - out))
                            val nowArmed = v > 0.3f
                            if (nowArmed != armed) { armed = nowArmed; if (armed) haptics.threshold() else haptics.tick() }
                        },
                    )
                }
                .graphicsLayer {
                    val j = bubbleJelly.value
                    val gulp = 0.12f * sin(PI.toFloat() * ramp(t(), 0.55f, 1f)) + 0.08f * hungry * ramp(t(), 0f, 0.7f)
                    scaleX = (1f + gulp + 0.12f * j) * plusPress
                    scaleY = (1f + gulp - 0.12f * j) * plusPress
                    translationY = lift()
                }
                .floating(CircleShape, p, elevation = 14.dp)
                .background(plusBrush(p, private), CircleShape)
                // finished download: the bubble turns green for a moment
                .then(if (doneTint > 0.01f) Modifier.background(Brush.linearGradient(listOf(DoneA, DoneB)), CircleShape, alpha = doneTint) else Modifier)
                // tap = new tab (or expand / close the menu / open downloads);
                // drag up = wind the menu out like a crank, a click per row
                .pointerInput(collapsed, plusOpen, downloadMode) {
                    val crankPx = 170.dp.toPx()
                    val notches = 7
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        plusPressed = true
                        // 0 = lifted (a tap), 1 = moved sideways / taken by another gesture, 2 = dragged up (crank)
                        var outcome: Int
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            if (c == null) { outcome = 1; break }
                            if (c.changedToUp()) { outcome = 0; break }
                            if (c.isConsumed) { outcome = 1; break }
                            val d = c.position - down.position
                            if (d.getDistance() > viewConfiguration.touchSlop) {
                                outcome = if (-d.y > abs(d.x) && !plusOpen) 2 else 1
                                break
                            }
                        }
                        when (outcome) {
                            0 -> {
                                plusPressed = false
                                when {
                                    plusOpen -> { haptics.fall(); onPlusLongPress() }
                                    downloadMode != 0 -> { haptics.rise(); onDownloads() }
                                    collapsed -> { haptics.tap(); onExpand() }
                                    else -> { haptics.newTab(); onNewTab() }
                                }
                            }
                            1 -> plusPressed = false
                            else -> {
                                // dragged up: the crank is engaged straight away
                                plusPressed = false
                                onPlusCrank(0.04f)
                                var notch = 0
                                var armed = false
                                var prog = 0.04f
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (c.changedToUp()) break
                                    c.consume()
                                    val up = (down.position.y - c.position.y).coerceAtLeast(0f) / crankPx
                                    // past the top it gets stiff, like a crank at its stop
                                    prog = (if (up < 1f) up else 1f + (up - 1f) * 0.15f).coerceAtLeast(0.04f)
                                    onPlusCrank(prog)
                                    // a detent per row, a little firmer each time
                                    val nowNotch = (prog.coerceAtMost(1f) * notches).toInt()
                                    if (nowNotch != notch) {
                                        if (nowNotch > notch) haptics.tick(0.45f + 0.5f * nowNotch / notches) else haptics.softTick()
                                        notch = nowNotch
                                    }
                                    val nowArmed = prog > 0.35f
                                    if (nowArmed && !armed) haptics.threshold()
                                    armed = nowArmed
                                }
                                if (armed) haptics.confirm() else haptics.fall()
                                onPlusCrankEnd(armed)
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // the crank turns the "+" — a full whirl and a bit more lands it as a "×"
            AnimatedContent(
                targetState = downloadMode,
                transitionSpec = {
                    if (targetState == 1 && initialState == 0) {
                        // the download drops into the bubble from above, the "+" spins away
                        (slideInVertically(Motion.bouncy(p)) { -it * 2 } + fadeIn(Motion.snappy(p))) togetherWith
                            (scaleOut(Motion.snappy(p), 0.3f) + fadeOut(Motion.snappy(p)))
                    } else {
                        (scaleIn(Motion.bouncy(p), 0.3f) + fadeIn(Motion.snappy(p))) togetherWith
                            (scaleOut(Motion.snappy(p), 0.3f) + fadeOut(Motion.snappy(p)))
                    }
                },
                label = "plusIcon",
            ) { mode ->
                when (mode) {
                    1 -> {
                        // a gentle bob while it loads
                        val bob = rememberInfiniteTransition(label = "bob")
                        val y by bob.animateFloat(-2f, 2f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "bobY")
                        Icon(Icons.Rounded.Download, tr("Pobrane"), Modifier.size(24.dp).graphicsLayer { translationY = y.dp.toPx() }, tint = Color.White)
                    }
                    2 -> Icon(Icons.Rounded.DownloadDone, tr("Pobrane"), Modifier.size(22.dp), tint = Color.White)
                    else -> Icon(Icons.Rounded.Add, tr("Nowa karta"), Modifier.size(28.dp).graphicsLayer { rotationZ = plusReveal() * 405f }, tint = Color.White)
                }
            }
        }

        // ---- around the bubble: the download's progress ring and the burst when it's done ----
        if (downloadMode != 0 || burst.value in 0.001f..0.999f) {
            val ring by animateFloatAsState(downloadProgress.coerceIn(0f, 1f), Motion.glide(p), label = "ring")
            val spinT = rememberInfiniteTransition(label = "ringSpin")
            val turn by spinT.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "turn")
            val accent = p.accent
            val accent2 = p.accent2
            val track = p.content.copy(alpha = 0.12f)
            Canvas(
                Modifier
                    .offset(x = full - bubble)
                    .size(bubble)
                    .graphicsLayer { translationY = lift() },
            ) {
                val c = center
                val r = size.minDimension / 2 + 3.dp.toPx()
                val stroke = 3.dp.toPx()
                val box = androidx.compose.ui.geometry.Size(r * 2, r * 2)
                val tl = Offset(c.x - r, c.y - r)
                if (downloadMode == 1) {
                    drawCircle(track, r, c, style = Stroke(stroke))
                    val brush = Brush.sweepGradient(listOf(accent, accent2, accent), c)
                    if (downloadProgress < 0f) {
                        // size unknown: a chasing arc
                        drawArc(brush, turn - 90f, 100f, false, tl, box, style = Stroke(stroke, cap = StrokeCap.Round))
                    } else {
                        drawArc(brush, -90f, 360f * ring.coerceAtLeast(0.02f), false, tl, box, style = Stroke(stroke, cap = StrokeCap.Round))
                    }
                }
                // the flash: a ring that blows out and fades, with sparks shooting off
                val b = burst.value
                if (b in 0.001f..0.999f) {
                    val e = 1f - (1f - b) * (1f - b)
                    drawCircle(DoneB.copy(alpha = (1f - b) * 0.9f), r + 26.dp.toPx() * e, c, style = Stroke(stroke * (1.6f - b)))
                    drawCircle(Color.White.copy(alpha = (1f - b) * 0.35f), size.minDimension / 2 * (1f + 0.3f * e), c)
                    val sparks = 10
                    for (i in 0 until sparks) {
                        val a = (i * 360f / sparks + 18f) * (PI.toFloat() / 180f)
                        val dir = Offset(kotlin.math.cos(a), kotlin.math.sin(a))
                        val from = r + 6.dp.toPx() + 18.dp.toPx() * e
                        val len = 12.dp.toPx() * (1f - b)
                        drawLine(
                            (if (i % 2 == 0) DoneA else accent2).copy(alpha = 1f - b),
                            c + dir * from, c + dir * (from + len), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }
    }
}

private val DoneA = Color(0xFF22C55E)
private val DoneB = Color(0xFF14B8A6)

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
