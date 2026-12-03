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
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import app.frost.browser.engine.Tab
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Urls
import dev.chrisbanes.haze.HazeState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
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

/**
 * The Frost bar: a blurred capsule  ‹ · domain  and a detached "+" bubble.
 *
 *  - tap the domain        -> address sheet (search + page actions)
 *  - long-press the domain -> copy link
 *  - swipe the capsule ←/→ -> previous/next tab
 *  - pull it up and let go -> tab switcher (the screen drives that transition via [pullUp])
 *
 * Scrolling down collapses it like liquid: the capsule flows into the + bubble and is swallowed
 * by it; tapping the bubble brings it back. While a page loads, a colourful halo breathes.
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
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    swipeEnabled: Boolean = true,
    /** Visual lift of the bar while it is being pulled (px, up is positive). */
    pullUp: Float = 0f,
    /** 0..1: how far the pull has turned the capsule into a bare link. */
    pullShrink: Float = 0f,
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
    plusReveal: Float = 0f,
    /** 0 = plain "+", 1 = a download is running, 2 = it just finished. */
    downloadMode: Int = 0,
    /** 0..1, or below 0 when the size is unknown. */
    downloadProgress: Float = -1f,
    onDownloads: () -> Unit = {},
    /** Back arrow dragged to the right: tuck the capsule into the "+" bubble. */
    onHide: () -> Unit = {},
) {
    val p = palette()
    val haptics = LocalHaptics.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val tAnim by animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = if (p.reduceMotion) spring(1f, 10_000f) else spring(dampingRatio = 0.86f, stiffness = 240f),
        label = "collapse",
    )
    // the finger pushing the capsule into the bubble (0..1), before the screen takes over
    val hideDrag = remember { Animatable(0f) }
    // ...and the finger pulling it back out of the bubble (0..1, swipe left from the "+")
    val showDrag = remember { Animatable(0f) }
    LaunchedEffect(collapsed) { if (!collapsed) hideDrag.snapTo(0f) else showDrag.snapTo(0f) }
    val t = minOf(maxOf(tAnim, hideDrag.value.coerceIn(0f, 1f)), 1f - showDrag.value.coerceIn(0f, 1f))
    // jelly: a short squash-and-wobble when the capsule lands in the bubble / pops out of it
    val bubbleJelly = remember { Animatable(0f) }
    val capJelly = remember { Animatable(0f) }
    fun wobble(a: Animatable<Float, *>, kick: Float) {
        if (p.reduceMotion) return
        scope.launch { a.snapTo(0f); a.animateTo(0f, spring(0.32f, 320f), initialVelocity = kick) }
    }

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
    val close = ramp(t, 0f, 0.35f)    // the capsule's right end flows over the gap into the bubble
    val squeeze = ramp(t, 0.2f, 1f)   // ...then the whole capsule drains into it
    val shrink = ramp(t, 0f, 0.4f)    // its contents fade out
    val pull = pullShrink.coerceIn(0f, 1f)

    val labelX = remember { Animatable(0f) }
    val switchPx = with(density) { 84.dp.toPx() }

    val query = Urls.searchQuery(tab?.url)
    val host = query ?: Urls.displayHost(tab?.url)
    val label = barLabel(tab)
    val private = tab?.private == true
    val canBack by animateFloatAsState(if (tab?.canGoBack == true) 1f else 0f, Motion.bouncy(p), label = "back")

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp)
            .padding(bottom = 8.dp)
            .height(54.dp),
    ) {
        val full = maxWidth
        val bubble = 54.dp
        val gap = 8.dp
        val capFull = full - bubble - gap

        // while pulling: become the switcher's link bar (between its ⋯ and +), centred
        val linkPill = (full - 124.dp).coerceAtLeast(96.dp)

        // ---- geometry of the morph (scroll collapse, then pull) ----
        val right: Dp = capFull + (gap + bubble) * close
        val restW: Dp = lerp(right, bubble, squeeze)
        val restX: Dp = right - restW
        val capW: Dp = lerp(restW, linkPill, pull)
        val capX: Dp = lerp(restX, (full + 28.dp - linkPill) / 2 - 14.dp, pull)
        // a little liquid wobble: thinner while it stretches, plump again as it lands
        val capH: Dp = 54.dp - 8.dp * sin(PI.toFloat() * squeeze)
        val capY: Dp = 0.dp
        val capAlpha = 1f - ramp(t, 0.75f, 1f)
        val corner = capH / 2
        val lift = -pullUp

        // left end of the capsule (the back arrow and around it): dragging from there to the right
        // tucks the capsule into the "+" bubble instead of swiping tabs
        val hideZone = with(density) { 104.dp.toPx() }
        val travel = with(density) { (capFull * 0.55f).toPx() }
        val capXPx = rememberUpdatedState(with(density) { capX.toPx() })

        // ---- loading halo, follows the capsule's shape ----
        if (!capsuleHidden && capAlpha > 0.01f) LoadingGlow(
            active = tab?.loading == true && (tab.progress) < 100,
            progress = (tab?.progress ?: 0) / 100f,
            corner = corner,
            modifier = Modifier
                .offset(x = capX, y = capY + (54.dp - capH) / 2)
                .size(capW, capH)
                .graphicsLayer { translationY = lift },
        )

        // ---- the capsule (drains into the "+" bubble when scrolling down) ----
        if (!capsuleHidden && capAlpha > 0.01f) Box(
            Modifier
                .offset(x = capX, y = capY + (54.dp - capH) / 2)
                .size(capW, capH)
                .graphicsLayer {
                    translationY = lift; alpha = capAlpha
                    // stretches sideways and flattens as it pops out, then settles
                    val j = capJelly.value
                    scaleX = 1f + 0.05f * j; scaleY = 1f - 0.08f * j
                    transformOrigin = TransformOrigin(1f, 0.5f)
                }
                .floating(RoundedCornerShape(corner), p, elevation = lerp(18.dp, 10.dp, shrink))
                .glass(haze, RoundedCornerShape(corner), p, blur = 48)
                .then(if (private) Modifier.background(Color(0xFF5B2BD6).copy(alpha = 0.28f), RoundedCornerShape(corner)) else Modifier)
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
                            startAbs = at.x + capXPx.value
                        },
                        onDragCancel = {
                            if (axis == 2) onPullEnd()
                            scope.launch { labelX.animateTo(0f, spring(0.7f, 400f)) }
                            if (axis == 3) scope.launch { hideDrag.animateTo(0f, spring(0.7f, 400f)) }
                        },
                        onDragEnd = {
                            when {
                                axis == 3 && armed -> {
                                    haptics.confirm()
                                    scope.launch {
                                        hideDrag.animateTo(1f, spring(0.9f, 420f))
                                        // the bubble swallows it with a jiggle
                                        haptics.softTick()
                                        wobble(bubbleJelly, 9f)
                                    }
                                    onHide()
                                }
                                axis == 3 -> {
                                    haptics.tick(0.4f)
                                    scope.launch { hideDrag.animateTo(0f, spring(0.7f, 400f)) }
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
                            }
                            if (axis == 3) {
                                // measured on screen: the capsule itself moves under the finger
                                val v = ((change.position.x + capXPx.value - startAbs) / travel).coerceIn(0f, 0.7f)
                                scope.launch { hideDrag.snapTo(v) }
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
            // the side controls fade away when collapsed or while the bar is being pulled
            val sides = (1f - ramp(shrink, 0f, 0.45f)) * (1f - ramp(pull, 0f, 0.5f))

            // domain, always centred in the capsule
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = lerp(lerp(50.dp, 12.dp, shrink), 16.dp, pull))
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
                            translationX = labelX.value + shrink * 28.dp.toPx()
                            alpha = 1f - shrink
                            val s = lerp(1f, 0.84f, shrink)
                            scaleX = s; scaleY = s
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val icon = when {
                        private -> FrostIcons.Incognito
                        host.isEmpty() || query != null -> Icons.Rounded.Search
                        tab?.secure == false -> Icons.Rounded.Warning
                        else -> Icons.Rounded.Lock
                    }
                    Icon(icon, null, Modifier.size(14.dp), tint = if (private) Color(0xFFB79CFF) else p.secondary)
                    Spacer(Modifier.width(6.dp))
                    AnimatedContent(
                        targetState = label,
                        transitionSpec = { fadeIn(Motion.snappy(p)) togetherWith fadeOut(Motion.snappy(p)) },
                        label = "host",
                    ) { l ->
                        Text(
                            l,
                            color = if (host.isEmpty()) p.secondary else p.content,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // back (left) – only when there is somewhere to go
            if (sides > 0.01f && canBack > 0.01f) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 5.dp)
                        .size(44.dp)
                        .graphicsLayer {
                            alpha = sides * canBack
                            val s = 0.6f + 0.4f * canBack
                            scaleX = s; scaleY = s
                        }
                        .clip(CircleShape)
                        .bouncyClick(0.78f, enabled = !collapsed && canBack > 0.5f) { haptics.tap(); onBack() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, tr("Wstecz"), Modifier.size(18.dp).padding(start = 3.dp), tint = p.content)
                }
            }
        }

        // ---- the "+" bubble: stays put, swallows the capsule (a small gulp as it lands), rises when pulled.
        // Collapsed, it is the whole bar: tapping it brings the capsule back out.
        val gulp = sin(PI.toFloat() * ramp(t, 0.55f, 1f))
        Box(
            Modifier
                .offset(x = full - bubble)
                .size(bubble)
                // collapsed: swipe left from the bubble and the capsule follows the finger back out
                .pointerInput(collapsed, travel) {
                    if (!collapsed) return@pointerInput
                    var armed = false
                    var dx = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { armed = false; dx = 0f; haptics.tick(0.35f) },
                        onDragEnd = {
                            if (armed) {
                                haptics.confirm()
                                scope.launch {
                                    showDrag.animateTo(1f, spring(0.9f, 420f))
                                }
                                wobble(capJelly, 7f)
                                onExpand()
                            } else {
                                haptics.tick(0.4f)
                                scope.launch { showDrag.animateTo(0f, spring(0.7f, 400f)) }
                            }
                        },
                        onDragCancel = { scope.launch { showDrag.animateTo(0f, spring(0.7f, 400f)) } },
                        onHorizontalDrag = { change, d ->
                            change.consume()
                            dx += d
                            // rubber band past 85 %: it wants to be let go
                            val raw = (-dx / travel).coerceAtLeast(0f)
                            val v = if (raw < 0.85f) raw else 0.85f + (raw - 0.85f) * 0.25f
                            scope.launch { showDrag.snapTo(v.coerceAtMost(0.97f)) }
                            val nowArmed = v > 0.3f
                            if (nowArmed != armed) { armed = nowArmed; if (armed) haptics.threshold() else haptics.tick() }
                        },
                    )
                }
                .graphicsLayer {
                    val j = bubbleJelly.value
                    // opens up a little as the capsule is pushed towards it…
                    val hungry = if (collapsed) 0f else 0.08f * ramp(hideDrag.value, 0f, 0.7f)
                    // …and is squeezed thin while the capsule is drawn out of it
                    val pulled = 0.1f * sin(PI.toFloat() * showDrag.value.coerceIn(0f, 1f))
                    scaleX = (1f + 0.12f * gulp + hungry - pulled + 0.12f * j) * plusPress
                    scaleY = (1f + 0.12f * gulp + hungry + pulled * 0.5f - 0.12f * j) * plusPress
                    translationY = lift
                }
                .floating(CircleShape, p)
                .glass(haze, CircleShape, p, blur = 48)
                .then(if (private) Modifier.background(Color(0xFF5B2BD6).copy(alpha = 0.28f), CircleShape) else Modifier)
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
            val spin = plusReveal * 405f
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
                        Icon(Icons.Rounded.Download, tr("Pobrane"), Modifier.size(24.dp).graphicsLayer { translationY = y.dp.toPx() }, tint = p.content)
                    }
                    2 -> Icon(Icons.Rounded.DownloadDone, tr("Pobrane"), Modifier.size(26.dp), tint = Color.White)
                    else -> Icon(Icons.Rounded.Add, tr("Nowa karta"), Modifier.size(26.dp).graphicsLayer { rotationZ = spin }, tint = p.content)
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
                    .graphicsLayer { translationY = lift },
            ) {
                val c = center
                val r = size.minDimension / 2 + 4.dp.toPx()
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
