package app.frost.browser.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Language
import app.frost.browser.util.tr
import kotlin.math.abs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private class TourPage(
    val title: String,
    val body: String,
    /** The user has to do the gesture on the miniature before moving on. */
    val practice: Boolean = false,
    val art: @Composable BoxScope.(onDone: () -> Unit) -> Unit,
)

/**
 * The guided tour. Every gesture page is a small working copy of Frost: the user does the
 * gesture themselves (a ghost finger shows how until they touch it), and once it works the
 * page celebrates and moves on. Shown on first launch and from Settings. The language can be
 * picked on the first page – the tour switches live.
 */
@Composable
fun Onboarding(language: Language, onLanguage: (Language) -> Unit, onDone: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()

    val pages = listOf(
        TourPage(tr("Witaj we Froście"), tr("Szybka przeglądarka z jednym paskiem i gestami. W minutę pokażę Ci, jak z niej korzystać.")) { WelcomeArt() },
        TourPage(tr("Pasek na dole"), tr("Przesuń pasek w bok, aby przejść do sąsiedniej karty. Spróbuj!"), practice = true) { BarSwipePractice(it) },
        TourPage(tr("Wszystkie karty"), tr("Naciągnij pasek w górę i puść – strona zamieni się w karty. Spróbuj!"), practice = true) { PullPractice(it) },
        TourPage(tr("Karty prywatne"), tr("Przesuń palcem w dół, aby przejść do kart prywatnych. Nie zostawiają historii. Spróbuj!"), practice = true) { PrivatePractice(it) },
        TourPage(tr("Menu pod plusem"), tr("Stuknięcie + otwiera nową kartę. Pociągnij + w górę, aby wykręcić menu. Spróbuj!"), practice = true) { CrankPractice(it) },
        TourPage(tr("Schowaj pasek"), tr("Przeciągnij strzałkę w prawo, a pasek schowa się w +. Przeciągnij od + w lewo, aby go wysunąć."), practice = true) { HidePractice(it) },
        TourPage(tr("Gesty na stronie"), tr("Pociągnij stronę w dół, aby ją odświeżyć, a potem ściśnij ją dwoma palcami, aby AI ją streściło."), practice = true) { PageGesturesPractice(it) },
        TourPage(tr("Gotowe!"), tr("Miłego przeglądania. Samouczek znajdziesz zawsze w Ustawieniach.")) { DoneArt() },
    )
    val pager = rememberPagerState { pages.size }
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.distinctUntilChanged().collect { haptics.tick(0.5f) } }
    val last = pager.currentPage == pages.lastIndex
    // pages whose gesture the user has already done
    val done = remember { mutableStateListOf<Int>() }
    val cur = pager.currentPage
    val locked = pages[cur].practice && cur !in done
    // "Dalej" pressed too early: the picture gives a little shake
    val shake = remember { Animatable(0f) }
    fun finished(i: Int) {
        if (i in done) return
        done.add(i)
        haptics.magic()
        scope.launch {
            delay(1300)
            if (pager.currentPage == i && i < pages.lastIndex) pager.animateScrollToPage(i + 1, animationSpec = spring(0.85f, 180f))
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(p.base)
            .combinedClickableNoRipple { },
    ) {
        Aurora(auroraColors(p, false), intensity = if (p.dark) 0.55f else 0.6f)

        HorizontalPager(state = pager, userScrollEnabled = !locked, modifier = Modifier.fillMaxSize()) { i ->
            val page = pages[i]
            val off = (pager.currentPage - i) + pager.currentPageOffsetFraction
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(top = 40.dp, bottom = 150.dp, start = 28.dp, end = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                // the picture drifts slower than the page (parallax) and fades at the edges
                Box(
                    Modifier
                        .size(300.dp)
                        .graphicsLayer {
                            translationX = off * size.width * 0.35f + (if (i == cur) shake.value * 10.dp.toPx() else 0f)
                            alpha = (1f - abs(off) * 1.3f).coerceIn(0f, 1f)
                            val s = 1f - abs(off).coerceAtMost(1f) * 0.12f
                            scaleX = s; scaleY = s
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (abs(off) < 1f) page.art(this) { finished(i) }
                    // done: a green tick pops up in the corner
                    val ok by animateFloatAsState(if (i in done) 1f else 0f, spring(0.45f, 300f), label = "ok")
                    if (ok > 0.01f) Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .graphicsLayer { scaleX = ok; scaleY = ok; rotationZ = (1f - ok) * -90f }
                            .size(40.dp)
                            .shadow(10.dp, CircleShape)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Color(0xFF22C55E), Color(0xFF14B8A6)))),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.Check, null, Modifier.size(24.dp), tint = Color.White) }
                }
                Spacer(Modifier.height(28.dp))
                Text(
                    page.title, color = p.content, fontSize = 28.sp, letterSpacing = (-0.4).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    modifier = Modifier.graphicsLayer { translationX = off * 60.dp.toPx(); alpha = (1f - abs(off) * 1.6f).coerceIn(0f, 1f) },
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    page.body, color = p.secondary, fontSize = 16.sp, textAlign = TextAlign.Center, lineHeight = 22.sp,
                    modifier = Modifier.graphicsLayer { translationX = off * 110.dp.toPx(); alpha = (1f - abs(off) * 1.8f).coerceIn(0f, 1f) },
                )
                // last page: a gentle word about tips, never in the way
                if (i == pages.lastIndex && supportLink().isNotBlank()) {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    Spacer(Modifier.height(18.dp))
                    Text(
                        tr("Frost jest darmowy i open source. Napiwek możesz zostawić na GitHub Sponsors."),
                        color = p.secondary, fontSize = 13.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.graphicsLayer { alpha = (1f - abs(off) * 1.8f).coerceIn(0f, 1f) },
                    )
                    Spacer(Modifier.height(10.dp))
                    SponsorButton(compact = true) { haptics.confirm(); openLink(context, supportLink()) }
                }
                if (i == 0) {
                    Spacer(Modifier.height(22.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(Language.entries) { l ->
                            val on = l == language
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(if (on) p.accent else p.chip)
                                    .bouncyClick(0.9f) { if (!on) { haptics.tick(); onLanguage(l) } }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                            ) { Text(l.label, color = if (on) Color.White else p.content, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                        }
                    }
                }
            }
        }

        // ---- bottom: dots, skip, next ----
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                pages.indices.forEach { i ->
                    val on = i == pager.currentPage
                    val w by animateDpAsState(if (on) 22.dp else 7.dp, Motion.bouncy(p), label = "dot")
                    Box(
                        Modifier
                            .height(7.dp)
                            .width(w)
                            .clip(CircleShape)
                            .background(if (on) Brush.horizontalGradient(listOf(p.accent, p.accent2)) else Brush.linearGradient(listOf(p.content.copy(alpha = 0.2f), p.content.copy(alpha = 0.2f))))
                    )
                }
            }
            Spacer(Modifier.height(22.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (!last) Text(
                        tr("Pomiń"), color = p.secondary, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(CircleShape)
                            .bouncyClick(0.9f) { haptics.fall(); onDone() }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
                val wide by animateDpAsState(if (last) 220.dp else 132.dp, Motion.bouncy(p), label = "next")
                val dim by animateFloatAsState(if (locked) 0.5f else 1f, tween(250), label = "dim")
                Box(
                    Modifier
                        .width(wide)
                        .height(52.dp)
                        .graphicsLayer { alpha = dim }
                        .floating(CircleShape, p, elevation = 10.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(p.accent, p.accent2)))
                        .bouncyClick(0.94f) {
                            when {
                                last -> { haptics.magic(); onDone() }
                                locked -> {
                                    // not yet: try the gesture first
                                    haptics.error()
                                    scope.launch { shake.snapTo(0f); shake.animateTo(0f, spring(0.2f, 900f), initialVelocity = 14f) }
                                }
                                else -> scope.launch { haptics.tap(); pager.animateScrollToPage(pager.currentPage + 1) }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (last) tr("Zaczynamy") else if (locked) tr("Zrób gest") else tr("Dalej"), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                if (last) Spacer(Modifier.weight(1f))
            }
        }
    }
}

// ------------------------------------------------------------------ animation helpers

/** 0..1 repeating every [ms]. */
@Composable
private fun loop(ms: Int): Float {
    val p = palette()
    val t by rememberInfiniteTransition(label = "tour").animateFloat(
        0f, 1f, infiniteRepeatable(tween(if (p.reduceMotion) ms * 3 else ms, easing = LinearEasing), RepeatMode.Restart), label = "t",
    )
    return t
}

private fun seg(t: Float, a: Float, b: Float) = ramp(t, a, b)
private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

/** A fingertip: soft white dot with a ring that grows while "holding". */
@Composable
private fun Finger(x: Float, y: Float, alpha: Float, hold: Float = 0f, modifier: Modifier = Modifier) {
    Box(
        modifier
            .graphicsLayer { translationX = x.dp.toPx(); translationY = y.dp.toPx(); this.alpha = alpha.coerceIn(0f, 1f) }
            .size(56.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (hold > 0f) Box(
            Modifier
                .size((30 + 26 * hold).dp)
                .border(2.dp, Color.White.copy(alpha = 0.8f * (1f - hold * 0.5f)), CircleShape)
        )
        Box(
            Modifier
                .size(30.dp)
                .shadow(8.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.92f))
        )
    }
}

@Composable
private fun surface(): Color = if (palette().dark) Color.White.copy(alpha = 0.13f) else Color.White.copy(alpha = 0.85f)

/** A miniature web page: coloured header and a few grey text lines. */
@Composable
private fun MiniPage(modifier: Modifier, tint: Color = palette().accent, dark: Boolean = false) {
    val line = if (dark) Color.White.copy(alpha = 0.14f) else Color(0xFFE3E7EF)
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (dark) Color(0xFF1C1830) else Color.White)
            .padding(10.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(10.dp)).background(Brush.linearGradient(listOf(tint, tint.copy(alpha = 0.6f)))))
        Spacer(Modifier.height(10.dp))
        listOf(1f, 0.85f, 0.95f, 0.6f, 0.9f, 0.7f).forEach {
            Box(Modifier.fillMaxWidth(it).height(8.dp).clip(CircleShape).background(line))
            Spacer(Modifier.height(7.dp))
        }
    }
}

/** The bar as Frost draws it: capsule with a domain + the "+" bubble. */
@Composable
private fun MiniBar(label: @Composable BoxScope.() -> Unit, modifier: Modifier = Modifier, capsuleWidth: Float = 200f, plusRotation: Float = 0f, plusPress: Float = 0f) {
    val p = palette()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(capsuleWidth.dp)
                .height(44.dp)
                .shadow(10.dp, CircleShape)
                .clip(CircleShape)
                .background(surface()),
            contentAlignment = Alignment.Center,
            content = label,
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(44.dp)
                .graphicsLayer { val s = 1f - 0.12f * plusPress; scaleX = s; scaleY = s }
                .shadow(10.dp, CircleShape)
                .clip(CircleShape)
                .background(plusBrush(p, false)),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Add, null, Modifier.size(22.dp).graphicsLayer { rotationZ = plusRotation }, tint = Color.White) }
    }
}

@Composable
private fun Domain(text: String, modifier: Modifier = Modifier) {
    val p = palette()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Lock, null, Modifier.size(12.dp), tint = p.secondary)
        Spacer(Modifier.width(5.dp))
        Text(text, color = p.content, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

// ------------------------------------------------------------------ the pictures

@Composable
private fun WelcomeArt() {
    val p = palette()
    val intro = remember { Animatable(0f) }
    LaunchedEffect(Unit) { intro.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 120f)) }
    val grown = remember { Animatable(if (p.reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) { grown.animateTo(1f, tween(900)) }
    val t = loop(24_000)
    val pulse = loop(3000)
    Box(contentAlignment = Alignment.Center) {
        // soft glow rings breathing behind the mark
        listOf(0f, 0.5f).forEach { o ->
            val k = (pulse + o) % 1f
            Box(
                Modifier
                    .size(150.dp)
                    .graphicsLayer { val s = 0.8f + k * 0.8f; scaleX = s; scaleY = s; alpha = (1f - k) * 0.5f * intro.value }
                    .border(2.dp, p.accent.copy(alpha = 0.6f), CircleShape)
            )
        }
        FrostMark(
            size = 120.dp,
            tile = Color.Transparent,
            ink = if (p.dark) Color.White else FrostBlue,
            grown = grown.value,
            modifier = Modifier.graphicsLayer { translationY = kotlin.math.sin(t * 8f * Math.PI.toFloat()) * 4.dp.toPx() },
        )
    }
}

@Composable
private fun DoneArt() {
    val p = palette()
    val intro = remember { Animatable(0f) }
    LaunchedEffect(Unit) { intro.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 140f)) }
    val t = loop(2600)
    Box(contentAlignment = Alignment.Center) {
        // a little burst of ice sparks around the mark
        (0 until 8).forEach { i ->
            val a = i / 8f * 2f * Math.PI.toFloat()
            val r = 70f + 18f * kotlin.math.sin((t * 2f * Math.PI + i).toFloat())
            Box(
                Modifier
                    .graphicsLayer {
                        translationX = kotlin.math.cos(a) * r.dp.toPx() * intro.value
                        translationY = kotlin.math.sin(a) * r.dp.toPx() * intro.value
                        alpha = intro.value.coerceIn(0f, 1f) * 0.8f
                        rotationZ = t * 360f
                    }
                    .size(if (i % 2 == 0) 10.dp else 7.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (i % 2 == 0) p.accent else p.accent2)
            )
        }
        FrostMark(
            size = 96.dp,
            tile = Color.Transparent,
            ink = if (p.dark) Color.White else FrostBlue,
            modifier = Modifier.graphicsLayer { val s = 0.3f + 0.7f * intro.value; scaleX = s; scaleY = s },
        )
    }
}

// ------------------------------------------------------------------ practice: the user does the gesture

/** The ghost finger: shows the gesture until the user touches the miniature. */
@Composable
private fun Hint(visible: Boolean, content: @Composable BoxScope.() -> Unit) {
    val a by animateFloatAsState(if (visible) 1f else 0f, tween(260), label = "hint")
    if (a > 0.01f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = a }, contentAlignment = Alignment.Center, content = content)
}

/** A small label above the miniature saying what to do next (multi-step pages). */
@Composable
private fun BoxScope.StepChip(text: String) {
    val p = palette()
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            (fadeIn(Motion.snappy(p)) + slideInVertically(Motion.bouncy(p)) { it / 2 }) togetherWith
                (fadeOut(Motion.snappy(p)) + slideOutVertically(Motion.snappy(p)) { -it / 2 })
        },
        modifier = Modifier.align(Alignment.TopCenter),
        label = "step",
    ) { t ->
        Text(
            t, color = p.content, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .shadow(6.dp, CircleShape)
                .clip(CircleShape)
                .background(surface())
                .padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

/** Swipe the bar sideways: the domain slides out and the next tab's one slides in. */
@Composable
private fun BarSwipePractice(onDone: () -> Unit) {
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val sites = listOf(
        "wikipedia.org" to Color(0xFF3B82F6), "youtube.com" to Color(0xFFEF4444),
        "github.com" to Color(0xFF22C55E), "frost.app" to Color(0xFF8B5CF6),
    )
    var idx by remember { mutableIntStateOf(0) }
    val dx = remember { Animatable(0f) }
    var touching by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val w = with(density) { 190.dp.toPx() }
    val arm = with(density) { 64.dp.toPx() }
    val t = loop(3000)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val f = (dx.value / w).coerceIn(-1f, 1f)
        val next = if (f < 0) (idx + 1) % sites.size else (idx - 1 + sites.size) % sites.size
        MiniPage(
            Modifier.width(200.dp).height(250.dp).graphicsLayer {
                translationY = (-30).dp.toPx(); translationX = f * 36.dp.toPx(); rotationY = -f * 8f
            },
            tint = lerpColor(sites[idx].second, sites[next].second, abs(f)),
        )
        MiniBar(
            label = {
                Domain(sites[idx].first, Modifier.graphicsLayer { translationX = dx.value; alpha = 1f - abs(f) })
                if (abs(f) > 0.01f) Domain(
                    sites[next].first,
                    Modifier.graphicsLayer { translationX = dx.value + (if (f < 0) w else -w); alpha = abs(f) },
                )
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 14.dp)
                .pointerInput(Unit) {
                    var acc = 0f
                    var armed = false
                    detectHorizontalDragGestures(
                        onDragStart = { touching = true; acc = 0f; armed = false; haptics.tick(0.35f) },
                        onDragEnd = {
                            touching = false
                            if (armed) {
                                val dir = if (acc < 0) -1f else 1f
                                haptics.confirm()
                                scope.launch {
                                    dx.animateTo(dir * w, spring(0.9f, 600f))
                                    idx = if (dir < 0) (idx + 1) % sites.size else (idx - 1 + sites.size) % sites.size
                                    dx.snapTo(0f)
                                }
                                if (!done) { done = true; onDone() }
                            } else {
                                haptics.tick(0.4f)
                                scope.launch { dx.animateTo(0f, spring(0.55f, 420f)) }
                            }
                        },
                        onDragCancel = { touching = false; scope.launch { dx.animateTo(0f) } },
                        onHorizontalDrag = { c, d ->
                            c.consume()
                            acc += d
                            val damped = if (abs(acc) < w) acc else (w + (abs(acc) - w) * 0.25f) * (if (acc < 0) -1 else 1)
                            scope.launch { dx.snapTo(damped) }
                            val now = abs(acc) > arm
                            if (now != armed) { armed = now; if (now) haptics.threshold() else haptics.tick() }
                        },
                    )
                },
        )
        Hint(!touching && !done) {
            val s = seg(t, 0.25f, 0.6f)
            Finger(x = mix(55f, -75f, s), y = 112f, alpha = seg(t, 0.1f, 0.2f) * (1f - seg(t, 0.62f, 0.72f)))
        }
    }
}

/** Pull the bar up and let go: the page shrinks into a card and its neighbours slide in. */
@Composable
private fun PullPractice(onDone: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val pull = remember { Animatable(0f) }
    val cards = remember { Animatable(0f) }
    var touching by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val reach = with(density) { 90.dp.toPx() }
    val t = loop(3400)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val pl = pull.value.coerceIn(0f, 1.3f)
        val k = maxOf(pl.coerceAtMost(1f) * 0.6f, cards.value)
        val side = maxOf(ramp(pl, 0.5f, 1f) * 0.6f, cards.value)
        listOf(-1, 1).forEach { d ->
            MiniPage(
                Modifier
                    .width(200.dp).height(250.dp)
                    .graphicsLayer {
                        translationY = (-30).dp.toPx()
                        translationX = d * mix(260f, 160f, side).dp.toPx()
                        scaleX = 0.66f; scaleY = 0.66f; alpha = 0.7f * side
                    },
                tint = if (d < 0) Color(0xFFFF7A59) else Color(0xFF22C55E),
            )
        }
        MiniPage(
            Modifier
                .width(200.dp).height(250.dp)
                .graphicsLayer {
                    translationY = (-30).dp.toPx() - k * 10.dp.toPx()
                    val sc = mix(1f, 0.7f, k); scaleX = sc; scaleY = sc
                }
                // a card again: tap it to open the page and try once more
                .bouncyClick(0.96f, enabled = cards.value > 0.9f) { haptics.rise(); scope.launch { cards.animateTo(0f, Motion.bouncy(p)) } },
        )
        MiniBar(
            label = { Domain("frost.app", Modifier.graphicsLayer { alpha = 1f - ramp(pl, 0.6f, 1f) * 0.5f }) },
            capsuleWidth = mix(200f, 140f, pl.coerceAtMost(1f)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 14.dp)
                .graphicsLayer { translationY = -pl * 55.dp.toPx() }
                .pointerInput(Unit) {
                    var acc = 0f
                    var armed = false
                    detectVerticalDragGestures(
                        onDragStart = { touching = true; acc = 0f; armed = false; haptics.tick(0.35f) },
                        onDragEnd = {
                            touching = false
                            if (armed) {
                                haptics.confirm()
                                scope.launch { cards.animateTo(1f, Motion.bouncy(p)) }
                                if (!done) { done = true; onDone() }
                            } else haptics.fall()
                            scope.launch { pull.animateTo(0f, spring(0.42f, 420f)) }
                        },
                        onDragCancel = { touching = false; scope.launch { pull.animateTo(0f) } },
                        onVerticalDrag = { c, d ->
                            c.consume()
                            acc = (acc - d).coerceAtLeast(0f)
                            val v = acc / reach
                            scope.launch { pull.snapTo(if (v < 1f) v else 1f + (v - 1f) * 0.2f) }
                            val now = v > 0.65f
                            if (now != armed) { armed = now; if (now) haptics.threshold() else haptics.tick() }
                        },
                    )
                },
        )
        Hint(!touching && !done && cards.value < 0.1f) {
            val up = seg(t, 0.2f, 0.55f)
            Finger(x = -24f, y = 112f - up * 70f, alpha = seg(t, 0.08f, 0.18f) * (1f - seg(t, 0.6f, 0.7f)))
        }
    }
}

/** Drag down: the regular deck slides away and the private one comes down from above. */
@Composable
private fun PrivatePractice(onDone: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val deck = remember { Animatable(0f) }
    var touching by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val reach = with(density) { 220.dp.toPx() }
    val violet = Color(0xFF6B3FE0)
    val t = loop(3000)
    Box(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(36.dp))
            .background(lerpColor(Color.Transparent, Color(0xFF15122B).copy(alpha = 0.85f), deck.value.coerceIn(0f, 1f)))
            .pointerInput(Unit) {
                var from = 0f
                var acc = 0f
                detectVerticalDragGestures(
                    onDragStart = { touching = true; from = deck.value; acc = 0f; haptics.tick(0.35f) },
                    onDragEnd = {
                        touching = false
                        val mid = if (from < 0.5f) 0.3f else 0.7f
                        val target = if (deck.value > mid) 1f else 0f
                        if (target != from) haptics.confirm() else haptics.tick(0.4f)
                        scope.launch { deck.animateTo(target, Motion.bouncy(p)) }
                        if (target == 1f && !done) { done = true; onDone() }
                    },
                    onDragCancel = { touching = false; scope.launch { deck.animateTo(if (deck.value > 0.5f) 1f else 0f) } },
                    onVerticalDrag = { c, d ->
                        c.consume()
                        val before = deck.value
                        acc += d
                        val v = (from + acc / reach).coerceIn(0f, 1f)
                        val mid = if (from < 0.5f) 0.3f else 0.7f
                        if ((before < mid) != (v < mid)) haptics.threshold()
                        scope.launch { deck.snapTo(v) }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val d = deck.value
        MiniPage(Modifier.width(150.dp).height(200.dp).graphicsLayer { translationY = d * 320.dp.toPx(); alpha = 1f - d * 0.6f })
        MiniPage(
            Modifier.width(150.dp).height(200.dp).graphicsLayer { translationY = (d - 1f) * 320.dp.toPx() },
            tint = violet, dark = true,
        )
        // the deck indicator, its highlight riding along
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp)
                .width(76.dp).height(30.dp)
                .clip(CircleShape)
                .background(surface())
                .padding(3.dp),
        ) {
            Box(
                Modifier
                    .graphicsLayer { translationX = d * 35.dp.toPx() }
                    .size(35.dp, 24.dp)
                    .clip(CircleShape)
                    .background(lerpColor(p.content.copy(alpha = 0.15f), violet, d.coerceIn(0f, 1f)))
            )
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(11.dp, 9.dp).border(1.5.dp, p.content.copy(alpha = 0.7f), RoundedCornerShape(2.dp)))
                }
                Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(FrostIcons.Incognito, null, Modifier.size(13.dp), tint = lerpColor(p.content.copy(alpha = 0.6f), Color.White, d.coerceIn(0f, 1f)))
                }
            }
        }
        Hint(!touching && !done) {
            val down = seg(t, 0.2f, 0.55f)
            Finger(x = 0f, y = mix(-70f, 70f, down), alpha = seg(t, 0.08f, 0.18f) * (1f - seg(t, 0.6f, 0.7f)))
        }
    }
}

/** Drag up from "+": the menu is wound out of the bubble, a click per row. */
@Composable
private fun CrankPractice(onDone: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val reveal = remember { Animatable(0f) }
    var touching by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    val crankPx = with(density) { 150.dp.toPx() }
    val t = loop(3000)
    val rows = listOf(
        Icons.Rounded.Download to tr("Pobrane"),
        Icons.Rounded.AutoStories to tr("Biblioteka"),
        Icons.Rounded.History to tr("Historia"),
        Icons.Rounded.FavoriteBorder to tr("Polub"),
        Icons.Rounded.Settings to tr("Ustawienia"),
    )
    Box(Modifier.fillMaxSize()) {
        val r = reveal.value.coerceAtLeast(0f)
        val o = r.coerceAtMost(1f)
        MiniPage(Modifier.align(Alignment.TopCenter).padding(top = 8.dp).width(200.dp).height(200.dp).graphicsLayer { alpha = 1f - o * 0.4f })
        // the glass column rising out of the bubble, uncovering its rows from the bottom
        if (r > 0.005f) Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 24.dp, bottom = 66.dp)
                .width(mix(44f, 170f, ramp(o, 0f, 0.22f)).dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(1f, 1f)
                    val over = (r - 1f).coerceAtLeast(0f)
                    scaleY = 1f + over * 0.25f; scaleX = 1f - over * 0.08f
                    alpha = ramp(r, 0f, 0.06f)
                }
                .shadow(12.dp, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp))
                .background(if (p.dark) Color(0xFF23232B) else Color.White)
                .layout { m, c ->
                    val full = m.measure(c.copy(minWidth = 170.dp.roundToPx(), maxWidth = 170.dp.roundToPx(), minHeight = 0))
                    val minH = 44.dp.toPx()
                    val shown = (minH + (full.height - minH) * ramp(o, 0.08f, 1f)).toInt().coerceAtMost(full.height)
                    val w = c.maxWidth
                    layout(w, shown) { full.place(w - full.width, shown - full.height) }
                },
        ) {
            Column(Modifier.width(170.dp).padding(6.dp)) {
                rows.forEachIndexed { i, (icon, label) ->
                    val k = rows.size - 1 - i
                    val rowT = ramp(o * rows.size, k + 0.1f, k + 0.9f)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .graphicsLayer { alpha = rowT; translationY = (1f - rowT) * 8.dp.toPx() }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(icon, null, Modifier.size(16.dp), tint = p.content)
                        Spacer(Modifier.width(10.dp))
                        Text(label, color = p.content, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    }
                }
            }
        }
        MiniBar(
            label = { Domain("frost.app") },
            plusRotation = r * 405f,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
        )
        // the "+" bubble's touch area
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 4.dp)
                .size(64.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        touching = true
                        var crank = false
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (c.changedToUp()) break
                            val d = c.position - down.position
                            if (!crank && d.getDistance() > viewConfiguration.touchSlop) {
                                if (-d.y > abs(d.x) && !open) crank = true else break
                            }
                            if (crank) {
                                c.consume()
                                val up = (-d.y).coerceAtLeast(0f) / crankPx
                                val v = if (up < 1f) up else 1f + (up - 1f) * 0.15f
                                val before = (reveal.value.coerceIn(0f, 1f) * rows.size).toInt()
                                val now = (v.coerceAtMost(1f) * rows.size).toInt()
                                if (now > before) haptics.tick(0.45f + 0.5f * now / rows.size) else if (now < before) haptics.softTick()
                                if ((reveal.value <= 0.35f) && v > 0.35f) haptics.threshold()
                                scope.launch { reveal.snapTo(v) }
                            }
                        }
                        touching = false
                        if (crank) {
                            if (reveal.value > 0.35f) {
                                haptics.confirm(); open = true
                                scope.launch { reveal.animateTo(1f, spring(0.55f, 260f)) }
                                if (!done) { done = true; onDone() }
                            } else {
                                haptics.fall()
                                scope.launch { reveal.animateTo(0f, spring(0.85f, 420f)) }
                            }
                        } else if (open) {
                            // tap while open: fold it back
                            haptics.fall(); open = false
                            scope.launch { reveal.animateTo(0f, spring(0.85f, 420f)) }
                        } else haptics.tap()
                    }
                },
        )
        Hint(!touching && !done) {
            val up = seg(t, 0.2f, 0.6f)
            Finger(
                x = 0f, y = -up * 110f,
                alpha = seg(t, 0.06f, 0.16f) * (1f - seg(t, 0.66f, 0.76f)),
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 8.dp),
            )
        }
    }
}

/** Drag the arrow right: the capsule flows into "+". Then drag left from "+" to bring it back. */
@Composable
private fun HidePractice(onDone: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val hide = remember { Animatable(0f) }
    val jelly = remember { Animatable(0f) }
    var step by remember { mutableIntStateOf(0) }   // 0 = hide it, 1 = bring it back, 2 = done
    var touching by remember { mutableStateOf(false) }
    val travel = with(density) { 150.dp.toPx() }
    val t = loop(3000)
    fun wobble(kick: Float) = scope.launch { jelly.snapTo(0f); jelly.animateTo(0f, spring(0.32f, 320f), initialVelocity = kick) }
    Box(Modifier.fillMaxSize()) {
        StepChip(
            when (step) {
                0 -> tr("Przeciągnij strzałkę w prawo")
                1 -> tr("Teraz przeciągnij od + w lewo")
                else -> tr("Świetnie!")
            }
        )
        MiniPage(Modifier.align(Alignment.Center).width(200.dp).height(190.dp))
        val h = hide.value.coerceIn(0f, 1f)
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 14.dp)
                .width(252.dp)
                .height(44.dp)
                .pointerInput(Unit) {
                    var mode = 0   // 1 = hiding, 2 = showing
                    var acc = 0f
                    var armed = false
                    detectHorizontalDragGestures(
                        onDragStart = { at ->
                            acc = 0f; armed = false
                            mode = when {
                                hide.value < 0.5f && at.x < 110.dp.toPx() -> 1
                                hide.value > 0.5f && at.x > 196.dp.toPx() -> 2
                                else -> 0
                            }
                            touching = mode != 0
                            if (mode != 0) haptics.tick(0.35f)
                        },
                        onDragEnd = {
                            touching = false
                            when (mode) {
                                1 -> if (armed) {
                                    haptics.confirm()
                                    scope.launch { hide.animateTo(1f, spring(0.9f, 420f)); haptics.softTick(); wobble(10f) }
                                    if (step == 0) step = 1
                                } else scope.launch { hide.animateTo(0f, spring(0.7f, 400f)) }
                                2 -> if (armed) {
                                    haptics.confirm()
                                    scope.launch { hide.animateTo(0f, spring(0.62f, 300f)) }
                                    wobble(7f)
                                    if (step == 1) { step = 2; onDone() }
                                } else scope.launch { hide.animateTo(1f, spring(0.7f, 400f)) }
                            }
                        },
                        onDragCancel = { touching = false; scope.launch { hide.animateTo(if (hide.value > 0.5f) 1f else 0f) } },
                        onHorizontalDrag = { c, d ->
                            if (mode == 0) return@detectHorizontalDragGestures
                            c.consume()
                            acc += d
                            val v = if (mode == 1) (acc / travel).coerceIn(0f, 0.75f) else (1f + acc / travel).coerceIn(0.25f, 1f)
                            scope.launch { hide.snapTo(v) }
                            val now = if (mode == 1) v > 0.3f else v < 0.7f
                            if (now != armed) { armed = now; if (now) haptics.threshold() else haptics.tick() }
                        },
                    )
                },
        ) {
            // the capsule drains to the right into the bubble
            val fade = 1f - ramp(h, 0f, 0.4f)
            Box(
                Modifier
                    .graphicsLayer { translationX = mix(0f, 208f, ramp(h, 0.15f, 1f)).dp.toPx(); alpha = 1f - ramp(h, 0.75f, 1f) }
                    .width(mix(200f, 44f, h).dp)
                    .height(44.dp)
                    .shadow(10.dp, CircleShape)
                    .clip(CircleShape)
                    .background(surface()),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBackIos, null,
                    Modifier.align(Alignment.CenterStart).padding(start = 14.dp).size(14.dp).graphicsLayer { alpha = fade },
                    tint = p.content,
                )
                Domain("frost.app", Modifier.graphicsLayer { alpha = fade; translationX = h * 28.dp.toPx() })
            }
            val gulp = kotlin.math.sin(Math.PI.toFloat() * ramp(h, 0.55f, 1f))
            Box(
                Modifier
                    .graphicsLayer {
                        translationX = 208.dp.toPx()
                        val j = jelly.value
                        scaleX = 1f + 0.12f * gulp + 0.12f * j; scaleY = 1f + 0.12f * gulp - 0.12f * j
                    }
                    .size(44.dp)
                    .shadow(10.dp, CircleShape)
                    .clip(CircleShape)
                    .background(plusBrush(p, false)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Add, null, Modifier.size(22.dp), tint = Color.White) }
        }
        Hint(!touching && step < 2) {
            val s = seg(t, 0.2f, 0.6f)
            val a = seg(t, 0.06f, 0.16f) * (1f - seg(t, 0.66f, 0.76f))
            if (step == 0) Finger(x = mix(-100f, 20f, s), y = 112f, alpha = a)
            else Finger(x = mix(104f, 0f, s), y = 112f, alpha = a)
        }
    }
}

/** Pull the page down to reload, then pinch it with two fingers for a summary. */
@Composable
private fun PageGesturesPractice(onDone: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val pull = remember { Animatable(0f) }
    val spin = remember { Animatable(0f) }
    val pinch = remember { Animatable(0f) }
    val chip = remember { Animatable(0f) }
    var step by remember { mutableIntStateOf(0) }   // 0 = reload, 1 = pinch, 2 = done
    var touching by remember { mutableStateOf(false) }
    val reach = with(density) { 90.dp.toPx() }
    val t = loop(3000)
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val first = awaitFirstDown()
                    touching = true
                    var startDist = 0f
                    var twoFingers = false
                    var armed = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val pressed = ev.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2) {
                            twoFingers = true
                            val d = (pressed[0].position - pressed[1].position).getDistance()
                            if (startDist == 0f) startDist = d
                            val v = ((1f - d / startDist) / 0.4f).coerceIn(0f, 1f)
                            scope.launch { pinch.snapTo(v) }
                            if (v >= 1f && chip.value == 0f && step >= 1) {
                                haptics.magic()
                                scope.launch { chip.animateTo(1f, spring(0.5f, 300f)) }
                                if (step == 1) { step = 2; onDone() }
                            }
                            ev.changes.forEach { it.consume() }
                        } else if (!twoFingers) {
                            val dy = pressed[0].position.y - first.position.y
                            val v = (dy / reach).coerceAtLeast(0f)
                            scope.launch { pull.snapTo(if (v < 1f) v else 1f + (v - 1f) * 0.2f) }
                            val now = v >= 1f
                            if (now != armed) { armed = now; if (now) haptics.threshold() else haptics.tick() }
                            pressed[0].consume()
                        }
                    }
                    touching = false
                    if (armed && !twoFingers) {
                        haptics.confirm()
                        scope.launch { spin.snapTo(0f); spin.animateTo(1f, tween(700)) }
                        if (step == 0) step = 1
                    }
                    scope.launch { pull.animateTo(0f, spring(0.6f, 380f)) }
                    scope.launch { pinch.animateTo(0f, spring(0.5f, 380f)) }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        StepChip(
            when (step) {
                0 -> tr("Pociągnij stronę w dół")
                1 -> tr("Teraz ściśnij dwoma palcami")
                else -> tr("Świetnie!")
            }
        )
        val pl = pull.value
        MiniPage(
            Modifier.width(210.dp).height(240.dp).graphicsLayer {
                translationY = 18.dp.toPx() + pl * 34.dp.toPx()
                val s = 1f - pinch.value * 0.08f; scaleX = s; scaleY = s
            }
        )
        // reload bubble: comes down with the page, spins once when let go past the notch
        val showReload = maxOf((pl * 1.5f).coerceIn(0f, 1f), if (spin.value in 0.001f..0.999f) 1f else 0f)
        if (showReload > 0.01f) Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 44.dp)
                .size(40.dp)
                .graphicsLayer { alpha = showReload; val s = 0.6f + 0.4f * showReload; scaleX = s; scaleY = s }
                .shadow(8.dp, CircleShape)
                .clip(CircleShape)
                .background(if (pl >= 1f || spin.value > 0f) p.accent else surface()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Refresh, null,
                Modifier.size(20.dp).graphicsLayer { rotationZ = pl * 300f + spin.value * 360f },
                tint = if (pl >= 1f || spin.value > 0f) Color.White else p.content,
            )
        }
        // the summary chip blooms in the middle
        val c = chip.value
        if (c > 0.01f) Row(
            Modifier
                .graphicsLayer { val s = 0.5f + 0.5f * c; scaleX = s; scaleY = s; alpha = c.coerceIn(0f, 1f) }
                .shadow(10.dp, CircleShape)
                .clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(p.accent, p.accent2)))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(16.dp).graphicsLayer { rotationZ = c * 180f }, tint = Color.White)
            Spacer(Modifier.width(6.dp))
            Text(tr("Streść"), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Hint(!touching && step < 2) {
            if (step == 0) {
                val d = seg(t, 0.2f, 0.6f)
                Finger(x = 0f, y = mix(-70f, 30f, d), alpha = seg(t, 0.08f, 0.18f) * (1f - seg(t, 0.66f, 0.76f)))
            } else {
                val k = seg(t, 0.2f, 0.6f)
                listOf(-1f, 1f).forEach { d ->
                    Finger(x = d * mix(80f, 22f, k), y = d * mix(60f, 16f, k), alpha = seg(t, 0.08f, 0.18f) * (1f - seg(t, 0.66f, 0.76f)))
                }
            }
        }
    }
}
