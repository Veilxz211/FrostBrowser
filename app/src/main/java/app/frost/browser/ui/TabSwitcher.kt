package app.frost.browser.ui

import app.frost.browser.util.tr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import app.frost.browser.engine.ArchivedTab
import app.frost.browser.engine.Tab
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Urls
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlin.math.abs
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch


/**
 * What the tab switcher and the screen under it share. A card does not fade into the page: it grows until
 * it lies exactly where the page is, the real bar stretches out of the link pill meanwhile, and then the
 * switcher is simply gone. All of that runs on [openT].
 */
@androidx.compose.runtime.Stable
class SwitcherMotion(private: Boolean = false) {
    /** 0 = regular deck on screen, 1 = private deck (it sits above and slides down). */
    val deck = Animatable(if (private) 1f else 0f)
    /** The card that is turning into the page, and how far it got. */
    var opening by mutableStateOf<Tab?>(null)
    val openT = Animatable(0f)
    /** Goes back to the tab the switcher was opened from, the same way a tapped card opens. */
    internal var back: (() -> Unit)? = null
    fun goBack(): Boolean = back?.let { it(); true } ?: false
}

/** The start screen at full size, for the cards of tabs that show nothing else ([top] = height of the status bar). */
class HomeFace(val width: Int, val height: Int, val top: Int, val content: @Composable (private: Boolean) -> Unit)

val LocalHomeFace = androidx.compose.runtime.staticCompositionLocalOf<HomeFace?> { null }

/**
 * Tab switcher: big cards in a horizontal carousel over a dusky gradient.
 *  - swipe sideways        -> browse tabs (a soft tick on every card)
 *  - swipe a card up       -> close it (it flies away)
 *  - tap a card            -> it zooms up to fill the screen and opens
 *  - swipe down (middle)   -> the private deck, which lives above the regular one
 *  - swipe up (empty area) -> back to the regular deck
 * At the bottom: ⋯ (left), the link of the centre card, + (right).
 */
@Composable
fun TabSwitcher(
    allTabs: List<Tab>,
    selected: Tab?,
    archiveCount: Int,
    motion: SwitcherMotion,
    haze: HazeState,
    /** Colour of the strip behind the clock on the page that is opening. */
    statusColor: () -> Color,
    onSelect: (Tab) -> Unit,
    onClose: (Tab) -> Unit,
    onNew: (private: Boolean) -> Unit,
    onArchive: () -> Unit,
    onCloseAll: (private: Boolean) -> Unit,
    onLibrary: () -> Unit,
    onSettings: () -> Unit,
    onPreview: (Tab) -> Unit = {},
    /** Opened by pulling the bar up: how high (px) the bar was lifted – it drops back from there. */
    dropFromPx: Float = 0f,
) {
    val base = palette()
    val dark = remember(base) { base.asDark() }
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val statusH = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()

    val normal = allTabs.filter { !it.private }
    val privateTabs = allTabs.filter { it.private }
    val normalPager = rememberPagerState(initialPage = normal.indexOf(selected).coerceAtLeast(0)) { normal.size }
    val privatePager = rememberPagerState(initialPage = privateTabs.indexOf(selected).coerceAtLeast(0)) { privateTabs.size }

    val deck = motion.deck
    val inPrivate = deck.value > 0.5f


    var screen by remember { mutableStateOf(Rect.Zero) }
    val opening = motion.opening
    val openT = motion.openT
    // read while drawing only: opening a card moves layers, it does not compose anything anew
    val opened = { openT.value.coerceIn(0f, 1f) }
    // the backdrop keeps the page it was opened from until the card covers it
    var tintTab by remember { mutableStateOf(selected) }
    if (opening == null && tintTab != selected) tintTab = selected

    var leaving by remember { mutableStateOf(false) }
    fun open(tab: Tab) {
        if (leaving) return
        leaving = true
        haptics.confirm()
        scope.launch {
            // going back while looking at another card: slide to it first
            val target = if (tab.private) 1f else 0f
            val pager = if (tab.private) privatePager else normalPager
            val at = (if (tab.private) privateTabs else normal).indexOf(tab)
            if (deck.value != target) runCatching { deck.animateTo(target, Motion.snappy(base)) }
            if (at >= 0 && (at != pager.currentPage || pager.currentPageOffsetFraction != 0f)) runCatching { pager.animateScrollToPage(at) }
            coroutineContext.ensureActive()   // a finger may stop the slide, but not the opening
            motion.opening = tab
            // the page underneath is swapped now; that takes the main thread a moment, so move only after it
            val swap = tab != selected
            onPreview(tab)
            if (swap) repeat(2) { androidx.compose.runtime.withFrameNanos { } }
            openT.animateTo(1f, Motion.expand(base))
            onSelect(tab)
        }
    }
    androidx.compose.runtime.SideEffect { motion.back = selected?.takeIf { it in allTabs }?.let { t -> { open(t) } } }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { motion.back = null } }

    // ---- moving between the decks ----
    var deckFrom by remember { mutableStateOf(0f) }
    var deckDragging by remember { mutableStateOf(false) }
    fun deckDrag(dy: Float) {
        if (!deckDragging) { deckFrom = deck.value; deckDragging = true }
        val h = screen.height.takeIf { it > 0f } ?: 2000f
        val raw = deck.value + dy / h * 1.2f
        val v = raw.coerceIn(0f, 1f)
        val mid = if (deckFrom < 0.5f) 0.25f else 0.75f
        if ((deck.value < mid) != (v < mid)) haptics.threshold()
        scope.launch { deck.snapTo(v) }
    }
    fun deckDragEnd() {
        deckDragging = false
        val mid = if (deckFrom < 0.5f) 0.25f else 0.75f
        val target = if (deck.value > mid) 1f else 0f
        if (target != deckFrom) haptics.confirm()
        scope.launch { deck.animateTo(target, Motion.bouncy(base)) }
    }

    val activeTabs = if (inPrivate) privateTabs else normal
    val activePager = if (inPrivate) privatePager else normalPager
    val current = activeTabs.getOrNull(activePager.currentPage)

    // A gentle tick as each card snaps into the centre.
    LaunchedEffect(normalPager) { snapshotFlow { normalPager.currentPage }.distinctUntilChanged().collect { haptics.tick(0.35f) } }
    LaunchedEffect(privatePager) { snapshotFlow { privatePager.currentPage }.distinctUntilChanged().collect { haptics.tick(0.35f) } }

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { screen = it.boundsInRoot() }
            // vertical drags that no card took: switch decks
            .pointerInput(privateTabs.isEmpty()) {
                detectVerticalDragGestures(
                    onDragStart = { deckFrom = deck.value; deckDragging = true },
                    onVerticalDrag = { c, dy -> c.consume(); deckDrag(dy) },
                    onDragEnd = { deckDragEnd() },
                    onDragCancel = { deckDragEnd() },
                )
            }
    ) {
        // everything around the card is out of the way before the card gets there
        val chromeAlpha = { 1f - ramp(opened(), 0f, 0.35f) }
        val h = screen.height

        // the glass on top blurs the backdrop and the cards alike
        Box(Modifier.fillMaxSize().hazeSource(haze, zIndex = 1f)) {
        // backgrounds: the private dusk fades in as its deck comes down
        if (deck.value < 0.999f) DuskBackground(tintTab, false)
        if (deck.value > 0.001f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = deck.value.coerceIn(0f, 1f) }) { DuskBackground(tintTab, true) }

        // ---- the two decks ----
        Deck(
            tabs = normal, pager = normalPager, private = false,
            offsetY = deck.value * h, statusH = statusH, opening = opening, openT = opened, chromeAlpha = chromeAlpha, statusColor = statusColor,
            onOpen = { open(it) }, onClose = onClose,
            onDeckDrag = { deckDrag(it) }, onDeckDragEnd = { deckDragEnd() },
        )
        if (deck.value > 0.001f || privateTabs.isNotEmpty()) CompositionLocalProvider(LocalPalette provides dark) {
            Deck(
                tabs = privateTabs, pager = privatePager, private = true,
                offsetY = (deck.value - 1f) * h, statusH = statusH, opening = opening, openT = opened, chromeAlpha = chromeAlpha, statusColor = statusColor,
                onOpen = { open(it) }, onClose = onClose,
                onDeckDrag = { deckDrag(it) }, onDeckDragEnd = { deckDragEnd() },
            )
        }

        }

        // which deck is on screen: a small pill whose highlight rides along with the decks,
        // and a chevron that points the way to the other one
        val arrive = remember { Animatable(0f) }
        LaunchedEffect(Unit) { arrive.animateTo(1f, Motion.snappy(base)) }
        run {
            DeckIndicator(
                deck = deck.value,
                haze = haze,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 14.dp)
                    .graphicsLayer {
                        alpha = arrive.value.coerceIn(0f, 1f) * (1f - ramp(opened(), 0f, 0.2f))
                        translationY = -(1f - arrive.value) * 16.dp.toPx() - opened() * 40.dp.toPx()
                    },
            ) { toPrivate ->
                val target = if (toPrivate) 1f else 0f
                if (target != deck.value) { haptics.confirm(); scope.launch { deck.animateTo(target, Motion.bouncy(base)) } }
            }
        }
        CompositionLocalProvider(LocalPalette provides if (inPrivate) dark else base) {
            val p = palette()
            // ---------------- bottom: ⋯ (left) · link (middle) · + (right), all 54dp tall
            var more by remember { mutableStateOf(false) }
            val drop = remember { Animatable(-dropFromPx) }
            LaunchedEffect(Unit) {
                if (dropFromPx > 1f) {
                    drop.animateTo(0f, if (p.reduceMotion) snap() else spring(dampingRatio = 0.85f, stiffness = 420f))
                    haptics.tap()
                }
            }

            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .padding(start = BAR_SIDE, bottom = BAR_BOTTOM)
                    .graphicsLayer {
                        // makes room for the bar that stretches over its place
                        alpha = 1f - ramp(opened(), 0f, 0.3f); translationY = drop.value
                        translationX = -opened() * 60.dp.toPx()
                    }
                    .size(base.bar)
                    .floating(CircleShape, base, elevation = 14.dp)
                    .glass(haze, CircleShape, base, blur = 30)
                    .background(Color(0xFF5B2BD6).copy(alpha = 0.30f * deck.value.coerceIn(0f, 1f)), CircleShape)
                    .bouncyClick(0.85f) { haptics.rise(); more = !more },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.MoreHoriz, tr("Więcej"), Modifier.size(22.dp), tint = base.content) }

            // while a card opens, the real bar (with its own "+") is already in place of these two
            if (opening == null) Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = BAR_SIDE, bottom = BAR_BOTTOM)
                    .graphicsLayer { translationY = drop.value }
                    .size(base.bar)
                    .floating(CircleShape, base, elevation = 14.dp)
                    .background(plusBrush(base, false), CircleShape)
                    .background(plusBrush(base, true), CircleShape, alpha = deck.value.coerceIn(0f, 1f))
                    .bouncyClick(0.8f) { haptics.newTab(); onNew(inPrivate) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Add, tr("Nowa karta"), Modifier.size(28.dp), tint = Color.White)
            }

            // the link bar: the pulled-up bar lands here and scrolls with the cards; it has the exact shape
            // the real bar has when it is pulled up, so one takes over from the other unseen
            val context = androidx.compose.ui.platform.LocalContext.current
            var linkMenu by remember { mutableStateOf(false) }
            if (activeTabs.isNotEmpty() && opening == null) BoxWithConstraints(
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = BAR_SIDE + base.bar + BAR_GAP, end = BAR_SIDE + base.bar + BAR_GAP, bottom = BAR_BOTTOM)
                    .fillMaxWidth()
                    .height(base.bar)
                    .graphicsLayer { translationY = drop.value }
                    .floating(CircleShape, base, elevation = 14.dp)
                    .glass(haze, CircleShape, base, blur = 30)
                    // the same violet wash the bar has on a private tab, fading in with the deck
                    .background(Color(0xFF5B2BD6).copy(alpha = 0.30f * deck.value.coerceIn(0f, 1f)), CircleShape)
                    .clip(CircleShape)
                    .bouncyClick(
                        0.95f,
                        onLongClick = { if (current != null) { haptics.longPress(); linkMenu = true } },
                    ) { current?.let { open(it) } },
            ) {
                val wPx = constraints.maxWidth.toFloat()
                run {
                    // two tapes of links, stacked like the decks: the private one sits above and
                    // slides down into the bar as its deck comes down
                    val hPx = constraints.maxHeight.toFloat()
                    val dv = deck.value
                    listOf(normal to normalPager, privateTabs to privatePager).forEachIndexed { k, (list, pg) ->
                        val dy = if (k == 0) dv * hPx else (dv - 1f) * hPx
                        if (list.isEmpty() || abs(dy) >= hPx) return@forEachIndexed
                        val pos = pg.currentPage + pg.currentPageOffsetFraction
                        val first = (pos.toInt() - 1).coerceAtLeast(0)
                        for (i in first..(pos.toInt() + 2).coerceAtMost(list.lastIndex)) {
                            LinkLabel(
                                list[i], base,
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val d = i - pos
                                        translationX = d * wPx
                                        translationY = dy
                                        alpha = (1f - abs(d) * 1.4f).coerceIn(0f, 1f) * (1f - abs(dy) / hPx * 1.2f).coerceIn(0f, 1f)
                                    },
                            )
                        }
                    }
                }
            }

            // long-press menu for the link
            if (linkMenu) Box(Modifier.fillMaxSize().combinedClickableNoRipple { haptics.fall(); linkMenu = false })
            androidx.compose.animation.AnimatedVisibility(
                visible = linkMenu && current != null,
                enter = fadeIn(Motion.snappy(p)) + scaleIn(Motion.bouncy(p), 0.5f, TransformOrigin(0.5f, 1f)),
                exit = fadeOut(Motion.snappy(p)) + scaleOut(Motion.snappy(p), 0.7f, TransformOrigin(0.5f, 1f)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = base.aboveBar),
            ) {
                val t = current
                Column(
                    Modifier
                        .width(250.dp)
                        .glass(haze, RoundedCornerShape(24.dp), p, strong = true)
                        .padding(6.dp),
                ) {
                    if (t != null) {
                        Text(
                            Urls.displayHost(t.url).ifEmpty { tr("Nowa karta") }, color = p.secondary, fontSize = 12.sp, maxLines = 1,
                            modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 4.dp),
                        )
                        MoreItem(Icons.Rounded.Share, tr("Udostępnij")) {
                            linkMenu = false
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, t.url); putExtra(android.content.Intent.EXTRA_SUBJECT, t.title)
                            }
                            context.startActivity(android.content.Intent.createChooser(send, null))
                        }
                        MoreItem(Icons.Rounded.ContentCopy, tr("Kopiuj link")) {
                            linkMenu = false
                            context.getSystemService(android.content.ClipboardManager::class.java)
                                ?.setPrimaryClip(android.content.ClipData.newPlainText("link", t.url))
                            haptics.confirm()
                        }
                        MoreItem(Icons.Rounded.Close, tr("Zamknij kartę"), danger = true) {
                            linkMenu = false
                            haptics.dismiss()
                            onClose(t)
                        }
                    }
                }
            }

            // small "more" menu above the ⋯ button
            if (more) Box(Modifier.fillMaxSize().combinedClickableNoRipple { haptics.fall(); more = false })
            androidx.compose.animation.AnimatedVisibility(
                visible = more,
                enter = fadeIn(Motion.snappy(p)) + scaleIn(Motion.bouncy(p), 0.5f, TransformOrigin(0f, 1f)),
                exit = fadeOut(Motion.snappy(p)) + scaleOut(Motion.snappy(p), 0.7f, TransformOrigin(0f, 1f)),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .padding(start = BAR_SIDE, bottom = base.aboveBar),
            ) {
                Column(
                    Modifier
                        .width(240.dp)
                        .glass(haze, RoundedCornerShape(24.dp), p, strong = true)
                        .padding(6.dp),
                ) {
                    MoreItem(Icons.Rounded.AutoStories, tr("Biblioteka")) { more = false; onLibrary() }
                    MoreItem(Icons.Rounded.Inventory2, if (archiveCount > 0) tr("Archiwum · %d", archiveCount) else tr("Archiwum")) { more = false; onArchive() }
                    MoreItem(Icons.Rounded.Settings, tr("Ustawienia")) { more = false; onSettings() }
                    if (activeTabs.isNotEmpty()) {
                        var armed by remember { mutableStateOf(false) }
                        MoreItem(
                            Icons.Rounded.DeleteSweep,
                            if (armed) tr("Na pewno? Stuknij ponownie") else if (inPrivate) tr("Zamknij prywatne (%d)", activeTabs.size) else tr("Zamknij wszystkie (%d)", activeTabs.size),
                            danger = true,
                        ) {
                            if (armed) { haptics.dismiss(); more = false; onCloseAll(inPrivate) } else { haptics.threshold(); armed = true }
                        }
                    }
                }
            }
        }
    }
}

/** The link of a tab, the way the bottom bar shows it. */
@Composable
private fun LinkLabel(t: Tab, p: FrostPalette, modifier: Modifier) {
    Row(
        modifier.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        BarSymbol(t)
        Spacer(Modifier.width(9.dp))
        Text(
            barLabel(t),
            color = if (Urls.displayHost(t.url).isEmpty() && Urls.searchQuery(t.url) == null) p.secondary else p.content, fontSize = BAR_TEXT, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** One deck of cards (regular or private), moved up/down as a whole by [offsetY]. */
@Composable
private fun Deck(
    tabs: List<Tab>,
    pager: androidx.compose.foundation.pager.PagerState,
    private: Boolean,
    offsetY: Float,
    statusH: Float,
    opening: Tab?,
    openT: () -> Float,
    chromeAlpha: () -> Float,
    statusColor: () -> Color,
    onOpen: (Tab) -> Unit,
    onClose: (Tab) -> Unit,
    onDeckDrag: (Float) -> Unit,
    onDeckDragEnd: () -> Unit,
) {
    val p = palette()
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    // When a card is thrown away, its neighbours glide into the gap.
    val gapShift = remember { Animatable(0f) }
    var gapIndex by remember { mutableIntStateOf(-1) }
    var gapFromRight by remember { mutableStateOf(true) }

    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { translationY = offsetY }) {
        val rect = switcherCardRect(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), statusH)
        val pageRect = Rect(0f, statusH, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val cardW: Dp = with(LocalDensity.current) { rect.width.toDp() }
        val cardH: Dp = with(LocalDensity.current) { rect.height.toDp() }
        val sidePad = (maxWidth - cardW) / 2

        if (tabs.isEmpty()) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .graphicsLayer { alpha = chromeAlpha() },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (private) {
                    Icon(FrostIcons.Incognito, null, Modifier.size(40.dp), tint = Color.White.copy(alpha = 0.8f))
                    Spacer(Modifier.height(10.dp))
                    Text(tr("Brak kart prywatnych"), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(tr("Stuknij +, aby otworzyć prywatną kartę"), color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp)
                } else {
                    Text("✦", color = p.content.copy(alpha = 0.7f), fontSize = 40.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(tr("Brak otwartych kart"), color = p.content, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(tr("Stuknij +, aby zacząć"), color = p.secondary, fontSize = 14.sp)
                }
            }
        }

        HorizontalPager(
            state = pager,
            pageSize = PageSize.Fixed(cardW),
            contentPadding = PaddingValues(horizontal = sidePad),
            pageSpacing = 16.dp,
            key = { tabs.getOrNull(it)?.id ?: it },
            userScrollEnabled = opening == null,
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) { page ->
            val tab = tabs.getOrNull(page) ?: return@HorizontalPager
            val offset = (pager.currentPage - page) + pager.currentPageOffsetFraction
            val shifted = gapIndex >= 0 && (if (gapFromRight) page >= gapIndex else page <= gapIndex)
            TabCard(
                tab = tab,
                pageOffset = offset,
                cardHeight = cardH,
                slideX = if (shifted) (if (gapFromRight) gapShift.value else -gapShift.value) else 0f,
                opening = opening == tab,
                openProgress = if (opening == tab) openT else AtRest,
                othersFade = if (opening != null && opening != tab) chromeAlpha else Shown,
                pageRect = pageRect,
                // the neighbours step aside for the card that opens
                aside = if (opening == null || opening == tab) 0f else if (page < pager.currentPage) -1f else 1f,
                motionShare = openT,
                statusColor = statusColor,
                onClick = {
                    if (page == pager.currentPage) onOpen(tab)
                    else scope.launch { haptics.tap(); pager.animateScrollToPage(page) }
                },
                onClose = {
                    val wasLast = page == tabs.lastIndex
                    onClose(tab)
                    // cards to the right slide left into the gap; if it was the last card,
                    // the one on the left slides right into the centre
                    gapFromRight = !wasLast
                    gapIndex = if (wasLast) page - 1 else page
                    scope.launch {
                        gapShift.snapTo(1f)
                        gapShift.animateTo(0f, Motion.bouncy(p))
                        gapIndex = -1
                    }
                },
                closeDown = private,
                onDeckDrag = onDeckDrag,
                onDeckDragEnd = onDeckDragEnd,
            )
        }
    }
}

@Composable
private fun MoreItem(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .bouncyClick(0.96f) { haptics.tap(); onClick() }
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (danger) p.danger else p.content)
        Spacer(Modifier.width(12.dp))
        Text(label, color = if (danger) p.danger else p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** Blurred colour blobs drifting around, tinted by the current page; deep violet when private. */
@Composable
fun DuskBackground(selected: Tab?, privateMode: Boolean) {
    val p = palette()
    Box(
        Modifier
            .fillMaxSize()
            .background(if (privateMode) Color(0xFF0D0B1E) else p.base)
    ) {
        Aurora(auroraColors(p, privateMode), intensity = if (privateMode) 0.9f else if (p.dark) 0.7f else 0.55f)
        if (!privateMode) selected?.thumbnail?.let {
            Image(
                it, null,
                Modifier
                    .fillMaxSize()
                    .blur(80.dp)
                    .graphicsLayer { alpha = 0.22f },
                contentScale = ContentScale.Crop,
            )
        }
        // soft vignette so cards pop
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = if (p.dark) 0.25f else 0.06f))))
        )
    }
}

/** "Karty | Prywatne" pill with a sliding highlight. */
/**
 * Where the centre card sits in the switcher (px, in screen coordinates). The pull-to-open
 * preview lands the page exactly here, so handing over to the real switcher is seamless.
 * A card is the page made smaller, nothing cut and nothing stretched: it has the shape of the page's
 * area, which starts below the status bar ([top] px high).
 */
/** Card size in the switcher, as a share of the screen width / height. */
private const val CARD_W = 0.80f
private const val CARD_MAX_H = 0.66f

fun switcherCardRect(w: Float, h: Float, top: Float): Rect {
    val aspect = (h - top) / w
    var cw = w * CARD_W
    var ch = cw * aspect
    val maxH = h * CARD_MAX_H
    if (ch > maxH) { ch = maxH; cw = ch / aspect }
    val cy = h / 2f
    return Rect(w / 2f - cw / 2f, cy - ch / 2f, w / 2f + cw / 2f, cy + ch / 2f)
}

private val AtRest = { 0f }
private val Shown = { 1f }

@Composable
private fun TabCard(
    tab: Tab,
    pageOffset: Float,
    cardHeight: Dp,
    slideX: Float,
    opening: Boolean,
    openProgress: () -> Float,
    othersFade: () -> Float,
    /** Where the page is on screen: an opening card ends up exactly there. */
    pageRect: Rect,
    /** -1 or 1: another card opens, and this one steps off to that side as it does. */
    aside: Float,
    motionShare: () -> Float,
    /** Colour behind the clock on the page this card turns into. */
    statusColor: () -> Color,
    onClick: () -> Unit,
    onClose: () -> Unit,
    /** Private cards are thrown away downwards (their deck sits above), regular ones upwards. */
    closeDown: Boolean = false,
    /** Drags the other way move between the decks. */
    onDeckDrag: (Float) -> Unit = {},
    onDeckDragEnd: () -> Unit = {},
) {
    val p = palette()
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dragY = remember { Animatable(0f) }
    val closePx = with(density) { 140.dp.toPx() }
    val dir = if (closeDown) 1f else -1f
    // slideX is in "pages": while closing a neighbour, this card still sits where it was
    val dist = abs(slideX - pageOffset).coerceAtMost(1.5f)   // visual position relative to the centre

    Box(
        Modifier
            .fillMaxWidth()
            .height(cardHeight)
            .graphicsLayer {
                val open = openProgress()
                // step aside just as fast as the opening card needs the room
                translationX = slideX * (size.width + 16.dp.toPx()) + (if (aside == 0f) 0f else aside * motionShare() * size.width * 0.6f)
                // an opening card also grows the part of the page that lies behind the clock
                shape = InsetRound(-pageRect.top * size.width / pageRect.width * open, (30f * (1f - open)).coerceAtLeast(0f).dp.toPx())
                clip = true
                // neighbours sit a little smaller and dimmer, like a deck
                val deckScale = lerp(1f, 0.86f, dist.coerceAtMost(1f))
                alpha = lerp(1f, 0.55f, dist.coerceAtMost(1f)) * othersFade()

                // swipe to close
                val away = (dragY.value * dir).coerceAtLeast(0f)
                translationY = dragY.value
                val shrink = 1f - (away / (closePx * 4f)).coerceIn(0f, 0.25f)
                rotationZ = dragY.value / closePx * 2f * dir

                // zoom into the page
                if (opening && size.width > 0f) {
                    scaleX = lerp(deckScale, pageRect.width / size.width, open)
                    scaleY = lerp(deckScale, pageRect.height / size.height, open)
                    // it opens from the centre of the screen (cards are centred), the page lies below the clock
                    translationX = 0f
                    translationY = (pageRect.center.y - pageRect.bottom / 2f) * open
                } else {
                    scaleX = shrink * deckScale; scaleY = shrink * deckScale
                }
            }
            .pointerInput(tab.id, closeDown) {
                var armed = false
                // 0 = undecided, 1 = closing this card, 2 = handing over to the decks
                var mode = 0
                detectVerticalDragGestures(
                    onDragStart = { armed = false; mode = 0 },
                    onDragEnd = {
                        if (mode == 2) { onDeckDragEnd(); return@detectVerticalDragGestures }
                        scope.launch {
                            if (armed) {
                                haptics.dismiss()
                                dragY.animateTo(dir * size.height * 1.6f, spring(1f, 700f))
                                onClose()
                            } else dragY.animateTo(0f, spring(0.55f, 450f))
                        }
                    },
                    onDragCancel = { if (mode == 2) onDeckDragEnd() else scope.launch { dragY.animateTo(0f, spring(0.55f, 450f)) } },
                    onVerticalDrag = { change, dy ->
                        change.consume()
                        if (mode == 0) mode = if (dy * dir > 0f) 1 else 2
                        if (mode == 2) { onDeckDrag(dy); return@detectVerticalDragGestures }
                        val next = dragY.value + dy
                        // resist the wrong way, glide freely the closing way
                        val v = if (next * dir < 0f) next * 0.3f else next
                        scope.launch { dragY.snapTo(v) }
                        val nowArmed = v * dir > closePx
                        if (nowArmed != armed) { armed = nowArmed; if (armed) haptics.threshold() else haptics.tick() }
                    },
                )
            }
            .drawBehind {
                if (opening && !tab.atHome) {
                    val h = pageRect.top * size.width / pageRect.width
                    drawRect(statusColor(), Offset(0f, -h), androidx.compose.ui.geometry.Size(size.width, h + 1f))
                }
            }
            .background(if (p.dark) Color(0xFF1E1E24) else Color.White)
            .bouncyClick(0.97f, onClick = onClick),
    ) {
        CardFace(tab, plain = if (opening) statusColor() else Color.Transparent) { if (opening) openProgress() else 0f }
        // the site's icon tucked into the top-left corner, concentric with the card's rounding
        CornerFavicon(
            tab,
            Modifier
                .align(Alignment.TopStart)
                .graphicsLayer { alpha = (1f - openProgress() * 3f).coerceIn(0f, 1f) },
        )
        if (tab.loading) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth(tab.progress / 100f)
                    .height(3.dp)
                    .background(Brush.horizontalGradient(listOf(p.accent, p.accent2)))
            )
        }
    }
}

/** Thumbnail of the page, or a big initial on the accent gradient. */
@Composable
fun CardFace(
    tab: Tab,
    /** Without a picture, the letter melts into this colour as [asPage] goes to 1 (the card becomes the page). */
    plain: Color = Color.Transparent,
    asPage: () -> Float = { 0f },
) {
    val p = palette()
    val thumb = tab.thumbnail
    val home = LocalHomeFace.current
    if (tab.atHome && home != null) {
        // the start screen itself, laid out at full size and drawn small
        Box(
            Modifier
                .fillMaxSize()   // (the card clips it; its top, behind the clock, shows when the card opens)
                .clearAndSetSemantics { }
                .layout { m, c ->
                    val s = c.maxWidth / home.width.toFloat()
                    val placed = m.measure(Constraints.fixed(home.width, home.height))
                    layout(c.maxWidth, c.maxHeight) {
                        placed.placeWithLayer(0, 0) {
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = s; scaleY = s; translationY = -home.top * s
                        }
                    }
                },
        ) { home.content(tab.private) }
        // touches belong to the card, not to the shortcuts on it
        Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } })
    } else if (thumb != null) {
        Image(thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
    } else {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.linearGradient(listOf(p.accent.copy(alpha = 0.45f), p.accent2.copy(alpha = 0.45f)))),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                Urls.displayHost(tab.url).take(1).uppercase().ifEmpty { "✦" },
                color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Black,
            )
            Box(Modifier.fillMaxSize().drawBehind { drawRect(plain, alpha = asPage().coerceIn(0f, 1f)) })
        }
    }
}

/**
 * A round favicon in a card's corner: 40dp circle inset 10dp, so its curve is concentric
 * with the card's 30dp corner.
 */
@Composable
fun CornerFavicon(tab: Tab, modifier: Modifier = Modifier) {
    val p = palette()
    Box(
        modifier
            .padding(10.dp)
            .size(40.dp)
            .shadow(6.dp, CircleShape, clip = false, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.35f))
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(p.accent, p.accent2))),
        contentAlignment = Alignment.Center,
    ) {
        SiteIcon(tab.url, 19f)
    }
}

/** A rounded rectangle that leaves out the layer's first [top] px (or reaches that much above it, if negative). */
class InsetRound(private val top: Float, private val radius: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
        androidx.compose.ui.graphics.Outline.Rounded(androidx.compose.ui.geometry.RoundRect(0f, top, size.width, size.height, androidx.compose.ui.geometry.CornerRadius(radius)))
}

/** Where site icons come from (compose state: null until the icon is known). */
val LocalSiteIcons = androidx.compose.runtime.staticCompositionLocalOf<(String?) -> androidx.compose.ui.graphics.ImageBitmap?> { { null } }

/** The site's own icon on white, or its initial while there is none. Fills the badge around it. */
@Composable
fun SiteIcon(url: String?, letterSize: Float) {
    val icon = LocalSiteIcons.current(url)
    if (icon != null) Box(Modifier.fillMaxSize().background(Color.White), contentAlignment = Alignment.Center) {
        Image(icon, null, Modifier.fillMaxSize(0.68f), contentScale = ContentScale.Fit, filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
    } else Text(
        Urls.displayHost(url).take(1).uppercase().ifEmpty { "✦" },
        color = Color.White, fontSize = letterSize.sp, fontWeight = FontWeight.Bold,
    )
}

@Composable
fun Favicon(tab: Tab, size: Dp = 18.dp) = Favicon(tab.url, size)

@Composable
fun Favicon(url: String?, size: Dp = 18.dp) {
    val p = palette()
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.3f))
            .background(Brush.linearGradient(listOf(p.accent, p.accent2))),
        contentAlignment = Alignment.Center,
    ) {
        SiteIcon(url, size.value * 0.55f)
    }
}

@Composable
fun RoundGlassButton(
    haze: HazeState,
    icon: ImageVector,
    size: Dp = 48.dp,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val p = palette()
    Box(
        Modifier
            .size(size)
            .floating(CircleShape, p, elevation = 10.dp)
            .glass(haze, CircleShape, p, blur = 30)
            .bouncyClick(0.85f, onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(22.dp), tint = p.content) }
}


@Composable
fun ArchiveSheet(
    items: List<ArchivedTab>,
    haze: HazeState,
    onOpen: (ArchivedTab) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = palette()
    val haptics = LocalHaptics.current
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.25f))
            .combinedClickableNoRipple { haptics.fall(); onDismiss() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .navigationBarsPadding()
                .padding(12.dp)
                .fillMaxWidth()
                .height(520.dp)
                .glass(haze, RoundedCornerShape(30.dp), p, strong = true)
                .combinedClickableNoRipple { }
                .padding(18.dp),
        ) {
            Text(tr("Archiwum"), color = p.content, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                tr("Karty nieużywane przez dłuższy czas trafiają tutaj automatycznie."),
                color = p.secondary, fontSize = 13.sp,
            )
            Spacer(Modifier.height(12.dp))
            if (items.isEmpty()) {
                Text(tr("Pusto ✨"), color = p.secondary, modifier = Modifier.padding(top = 24.dp))
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(items) { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .bouncyClick(0.97f) { haptics.confirm(); onOpen(item) }
                            .padding(vertical = 10.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Favicon(item.url, 28.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.title.ifBlank { item.url }, color = p.content, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(Urls.displayHost(item.url), color = p.secondary, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** Regular · Private pill; the highlight slides with [deck] (0..1), the chevron shows the way. */
@Composable
private fun DeckIndicator(deck: Float, haze: HazeState, modifier: Modifier = Modifier, onPick: (private: Boolean) -> Unit) {
    val p = palette()
    val d = deck.coerceIn(0f, 1f)
    val bob by rememberInfiniteTransition(label = "bob").animateFloat(
        0f, 1f, infiniteRepeatable(tween(if (p.reduceMotion) 1_000_000 else 900), RepeatMode.Reverse), label = "b",
    )
    val ink = androidx.compose.ui.graphics.lerp(p.content, Color.White, d)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .width(96.dp)
                .height(40.dp)
                .floating(CircleShape, p, elevation = 8.dp)
                .glass(haze, CircleShape, p, blur = 28)
                .background(Color(0xFF5B2BD6).copy(alpha = 0.30f * d), CircleShape)
                .padding(4.dp),
        ) {
            // the sliding highlight, blue-ish chip on the regular side, violet on the private side
            Box(
                Modifier
                    .graphicsLayer { translationX = d * 44.dp.toPx() }
                    .size(44.dp, 32.dp)
                    .clip(CircleShape)
                    .background(androidx.compose.ui.graphics.lerp(p.content.copy(alpha = 0.12f), Color(0xFF6B3FE0), d))
            )
            Row(Modifier.fillMaxSize()) {
                listOf(false to Icons.Rounded.Tab, true to FrostIcons.Incognito).forEach { (priv, icon) ->
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .bouncyClick(0.85f) { onPick(priv) },
                        contentAlignment = Alignment.Center,
                    ) {
                        val on = if (priv) d else 1f - d
                        Icon(icon, if (priv) tr("Karty prywatne") else tr("Karty"), Modifier.size(18.dp), tint = ink.copy(alpha = 0.45f + 0.55f * on))
                    }
                }
            }
        }
        // ↓ to the private deck, ↑ back to the regular one
        Icon(
            Icons.Rounded.KeyboardArrowDown, null,
            Modifier
                .padding(top = 2.dp)
                .size(22.dp)
                .graphicsLayer {
                    rotationZ = d * 180f
                    translationY = (bob - 0.5f) * 5.dp.toPx() * (1f - 2f * d)
                },
            tint = ink.copy(alpha = 0.6f),
        )
    }
}
