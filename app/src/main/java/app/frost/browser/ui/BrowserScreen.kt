package app.frost.browser.ui

import app.frost.browser.util.tr

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ControlPointDuplicate
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.luminance
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.snap
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.frost.browser.BrowserApp
import app.frost.browser.ai.AiProvider
import app.frost.browser.ai.Summarizer
import app.frost.browser.engine.GeckoContainer
import app.frost.browser.engine.Tab
import app.frost.browser.engine.FilePicks
import app.frost.browser.engine.DownloadState
import app.frost.browser.engine.TabEvents
import app.frost.browser.util.Urls
import app.frost.browser.sync.AccountState
import app.frost.browser.sync.SyncService
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.mozilla.geckoview.Autocomplete

private data class SearchTarget(
    val initial: String,
    val newTab: Boolean,
    val withActions: Boolean = false,
    val private: Boolean = false,
)

/** How the next page should appear when the selected tab changes. */
private enum class PageEnter { None, FromRight, FromLeft, Pop }

@Composable
fun BrowserScreen(app: BrowserApp, incomingUrl: String?, onIncomingHandled: () -> Unit, coldStart: Boolean = false) {
    val tabs = app.tabs
    val prefs = app.prefs
    val haptics = app.haptics
    val p = palette()
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val pageHaze = remember { HazeState() }
    var pageTopColor by remember { mutableStateOf<Color?>(null) }
    val container = remember { GeckoContainer(context) }
    val selected = tabs.selected

    var collapsed by remember { mutableStateOf(false) }
    var showSwitcher by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showArchive by remember { mutableStateOf(false) }
    var showLibrary by remember { mutableStateOf(false) }
    var librarySection by remember { mutableStateOf(0) }
    var showDownloads by remember { mutableStateOf(false) }
    var plusMenu by remember { mutableStateOf(false) }
    // how far the quick menu is cranked out of the "+" (finger, then spring)
    val plusReveal = remember { Animatable(0f) }
    var plusCranking by remember { mutableStateOf(false) }
    LaunchedEffect(plusMenu) { if (!plusMenu && !plusCranking) plusReveal.animateTo(0f, spring(0.85f, 420f)) }
    // downloads show on the "+" bubble: a ring while running, a flash when done
    val runningDownloads = app.downloads.items.filter { it.state == DownloadState.Running }
    var downloadJustDone by remember { mutableStateOf(false) }
    LaunchedEffect(downloadJustDone) { if (downloadJustDone) { kotlinx.coroutines.delay(4500); downloadJustDone = false } }
    var showTour by remember { mutableStateOf(!prefs.tourDone) }
    var bookmarked by remember { mutableStateOf(false) }
    var signInTab by remember { mutableStateOf<Tab?>(null) }
    var search by remember { mutableStateOf<SearchTarget?>(null) }
    var summary by remember { mutableStateOf<SummaryState?>(null) }
    var summaryTitle by remember { mutableStateOf("") }
    var summaryJob by remember { mutableStateOf<Job?>(null) }
    var pull by remember { mutableFloatStateOf(0f) }
    var pinch by remember { mutableFloatStateOf(0f) }
    val pullPx = with(density) { 110.dp.toPx() }

    // page transitions (the GeckoView is a TextureView, so it can be moved and faded)
    var pageEnter by remember { mutableStateOf(PageEnter.None) }
    val pageX = remember { Animatable(0f) }
    val pageAlpha = remember { Animatable(1f) }
    val pageScale = remember { Animatable(1f) }

    // ---- pull the bar up to open the tab switcher ("drawing a bow") ----
    val pullP = remember { Animatable(0f) }            // 0 = resting, 1 = armed
    var pullArmed by remember { mutableStateOf(false) }
    var switcherFromBar by remember { mutableStateOf(false) }
    var switcherDrop by remember { mutableFloatStateOf(0f) }
    val armPx = with(density) { 120.dp.toPx() }
    fun pullLift(prog: Float): Float {
        val raw = prog * armPx
        return if (prog <= 1f) raw * 0.55f else armPx * 0.55f + (raw - armPx) * 0.18f
    }
    var rootW by remember { mutableFloatStateOf(0f) }
    var rootH by remember { mutableFloatStateOf(0f) }

    fun setCollapsed(v: Boolean) {
        if (collapsed != v) {
            collapsed = v
            haptics.softTick()
        }
    }

    // only a visible change recomposes the screen (sampling runs many times a second while scrolling)
    fun setTop(c: Color) {
        val old = pageTopColor
        if (old == null || abs(old.red - c.red) + abs(old.green - c.green) + abs(old.blue - c.blue) > 0.02f) pageTopColor = c
    }

    fun capture(tab: Tab?, thumbnail: Boolean = true) {
        if (tab == null || container.geckoView.session == null) return
        val vw = container.width; val vh = container.height
        if (vw <= 0 || vh <= 0) return
        if (thumbnail) {
            // a card-sized copy: the top colour comes from it too
            val w = 420
            val h = (vh * (w / vw.toFloat())).toInt().coerceAtLeast(1)
            val bmp = container.snapshot(w, h) ?: return
            if (tab == tabs.selected) setTop(topColorOf(bmp))
            tab.thumbnail = bmp.asImageBitmap()
        } else {
            // just the colour at the top of the page (tints the status bar, like Safari): a tiny copy
            val bmp = container.snapshot(24, (24f * vh / vw).toInt().coerceAtLeast(8)) ?: return
            if (tab == tabs.selected) setTop(topColorOf(bmp))
            bmp.recycle()
        }
    }

    // status-bar colour: sampled once the page stops scrolling (it then glides to the new colour)
    var sampleJob by remember { mutableStateOf<Job?>(null) }
    fun sampleTopLive() {
        sampleJob?.cancel()
        sampleJob = scope.launch { delay(180); capture(tabs.selected, thumbnail = false) }
    }

    fun onPullDrag(up: Float) {
        if (showSwitcher) return
        if (pullP.value == 0f && up > 0f) capture(tabs.selected)   // fresh thumbnail for the card
        val before = pullP.value
        val prog = up / armPx
        // the string tightens: soft ticks, then a firm thump when it is armed
        if (prog >= 1f && before < 1f) { haptics.threshold(); pullArmed = true }
        else if (prog < 1f && before >= 1f) { haptics.tick(); pullArmed = false }
        else if (prog < 1f && (prog * 6).toInt() != (before * 6).toInt()) haptics.tick(0.15f + 0.35f * prog)
        scope.launch { pullP.snapTo(prog) }
    }

    fun onPullEnd() {
        if (pullP.value >= 1f && !showSwitcher) {
            // released armed: the switcher takes over exactly where the preview is
            switcherDrop = pullLift(pullP.value)
            switcherFromBar = true
            showSwitcher = true
            haptics.rise()
            scope.launch {
                androidx.compose.runtime.withFrameNanos { }
                androidx.compose.runtime.withFrameNanos { }
                pullP.snapTo(0f); pullArmed = false
            }
        } else {
            // let go too early: the string twangs back
            pullArmed = false
            scope.launch { pullP.animateTo(0f, if (p.reduceMotion) snap() else spring(dampingRatio = 0.32f, stiffness = 320f)) }
        }
    }
    LaunchedEffect(showSwitcher) { if (!showSwitcher) switcherFromBar = false }

    fun summarize() {
        val tab = tabs.selected
        if (tab == null || !tab.url.startsWith("http")) { haptics.error(); return }
        summaryTitle = tab.title.ifBlank { Urls.displayHost(tab.url) }
        if (!prefs.aiReady()) { summary = SummaryState.NeedsKey; haptics.error(); return }
        val provider = prefs.aiProvider
        haptics.magic()
        summary = SummaryState.Reading
        summaryJob?.cancel()
        summaryJob = scope.launch {
            try {
                val page = Summarizer.readPage(tab.url)
                summary = SummaryState.Streaming("", false)
                var latest = ""
                var lastBuzz = 0
                val onText: (String) -> Unit = { text ->
                    latest = text
                    summary = SummaryState.Streaming(text, false)
                    // a gentle "typing" feel while words stream in
                    if (text.length - lastBuzz > 40) { lastBuzz = text.length; haptics.tick(0.2f) }
                }
                val model = prefs.aiModel.ifBlank { provider.defaultModel }
                when (provider) {
                    AiProvider.Claude -> Summarizer.summarize(prefs.apiKey, tab.url, page, onText)
                    AiProvider.Custom -> Summarizer.summarizeCompatible(prefs.customBaseUrl, prefs.customKey, model, tab.url, page, onText)
                    else -> Summarizer.summarizeCompatible(provider.baseUrl, prefs.aiKey(provider), model, tab.url, page, onText)
                }
                summary = SummaryState.Streaming(latest, true)
                haptics.confirm()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                summary = SummaryState.Failed(tr("Nie udało się streścić strony: %s", e.message ?: e.javaClass.simpleName))
                haptics.error()
            }
        }
    }

    fun closeSummary() {
        summaryJob?.cancel()
        summary = null
    }

    fun submitSearch(target: SearchTarget, text: String, private: Boolean) {
        val url = Urls.fromInput(text)
        val tab = tabs.selected
        // a private search never reuses a normal tab (and vice versa)
        if (target.newTab || tab == null || tab.private != private) {
            pageEnter = PageEnter.Pop
            tabs.open(url, typedByUser = true, private = private)
        } else tabs.load(tab, url, typedByUser = true)
        // the overlay animates itself away and then clears `search`
        showSwitcher = false
        setCollapsed(false)
    }

    fun openUrl(url: String) {
        pageEnter = PageEnter.Pop
        tabs.open(url, typedByUser = true)
        showLibrary = false
        showSwitcher = false
        showSettings = false
        search = null
    }

    fun signIn() {
        scope.launch {
            val url = app.sync.beginSignIn() ?: run { haptics.error(); return@launch }
            showSettings = false
            showLibrary = false
            showSwitcher = false
            signInTab = tabs.open(url)
        }
    }

    // Password prompts coming from pages.
    var saveLogin by remember { mutableStateOf<Pair<Autocomplete.LoginEntry, (Boolean) -> Unit>?>(null) }
    var pickLogin by remember { mutableStateOf<Pair<List<Autocomplete.LoginEntry>, (Int?) -> Unit>?>(null) }
    DisposableEffect(tabs) {
        tabs.onLoginSaveRequest = { login, answer ->
            if (!prefs.savePasswords) answer(false)
            else { haptics.rise(); saveLogin = login to answer }
        }
        tabs.onLoginSelectRequest = { logins, answer -> haptics.rise(); pickLogin = logins to answer }
        onDispose {
            tabs.onLoginSaveRequest = { _, a -> a(false) }
            tabs.onLoginSelectRequest = { _, a -> a(null) }
        }
    }

    // <input type="file">: the system picker (the photo picker for images), files copied for Gecko
    var fileAnswer by remember { mutableStateOf<((List<android.net.Uri>?) -> Unit)?>(null) }
    val filePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val answer = fileAnswer
        fileAnswer = null
        val picked = if (res.resultCode == android.app.Activity.RESULT_OK) FilePicks.urisOf(res.data) else emptyList()
        scope.launch {
            val files = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                picked.mapNotNull { FilePicks.copyToCache(context, it) }
            }
            answer?.invoke(files)
        }
    }
    DisposableEffect(tabs) {
        tabs.onFileRequest = { accept, multiple, answer ->
            fileAnswer?.invoke(null)
            fileAnswer = answer
            val ok = runCatching { filePicker.launch(FilePicks.intent(context, accept, multiple)) }.isSuccess
            if (!ok) { fileAnswer = null; answer(null); haptics.error() }
        }
        onDispose { tabs.onFileRequest = { _, _, a -> a(null) } }
    }

    // Back from the background: the page's surface was dropped, so wake the session to repaint
    // (without this it stays black until the first touch). Hidden = inactive, which also saves battery.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            val s = container.geckoView.session ?: return@LifecycleEventObserver
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> s.setActive(false)
                androidx.lifecycle.Lifecycle.Event.ON_START -> {
                    s.setActive(true)
                    container.geckoView.requestLayout()
                    container.geckoView.invalidate()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    // a link went to its app (e.g. YouTube): a tab opened only for it is not needed any more
    DisposableEffect(tabs) {
        tabs.onOpenedInApp = { t ->
            haptics.rise()
            if (!t.canGoBack && t.committedUrl == null && tabs.tabs.size > 1) tabs.close(t)
        }
        onDispose { tabs.onOpenedInApp = {} }
    }

    DisposableEffect(app.downloads) {
        // the "+" bubble celebrates (and buzzes) by itself
        app.downloads.onFinished = { downloadJustDone = true; if (prefs.openAfterDownload) app.downloads.open(it) }
        onDispose { app.downloads.onFinished = {} }
    }

    // When the account connects: close the sign-in tab and celebrate.
    DisposableEffect(app.sync) {
        app.sync.onSignedIn = {
            signInTab?.let { if (it in tabs.tabs) tabs.close(it) }
            signInTab = null
            haptics.magic()
            Toast.makeText(context, tr("Połączono z kontem Firefox ✨"), Toast.LENGTH_SHORT).show()
        }
        onDispose { app.sync.onSignedIn = null }
    }

    // ---- attach the selected tab's Gecko session to the view ----
    LaunchedEffect(selected?.id, selected?.sessionGen) {
        val gv = container.geckoView
        val s = selected?.let { tabs.sessionOf(it) }
        if (gv.session !== s) {
            if (gv.session != null) gv.releaseSession()
            if (s != null) gv.setSession(s)
        }
        collapsed = false

        // slide / pop the new page in
        val w = container.width.toFloat().takeIf { it > 0 } ?: 1000f
        val enter = pageEnter
        pageEnter = PageEnter.None
        if (p.reduceMotion || enter == PageEnter.None) return@LaunchedEffect
        when (enter) {
            PageEnter.FromRight, PageEnter.FromLeft -> {
                pageX.snapTo(if (enter == PageEnter.FromRight) w * 0.35f else -w * 0.35f)
                pageAlpha.snapTo(0.2f)
                launch { pageAlpha.animateTo(1f, Motion.snappy(p)) }
                pageX.animateTo(0f, Motion.bouncy(p))
            }
            PageEnter.Pop -> {
                pageScale.snapTo(0.9f)
                pageAlpha.snapTo(0f)
                launch { pageAlpha.animateTo(1f, Motion.snappy(p)) }
                pageScale.animateTo(1f, Motion.bouncy(p))
            }
            PageEnter.None -> Unit
        }
    }

    // ---- links opened from other apps ----
    LaunchedEffect(incomingUrl) {
        if (incomingUrl != null) {
            tabs.open(incomingUrl)
            showSwitcher = false
            search = null
            onIncomingHandled()
        }
    }

    // ---- first launch: straight into search, like Arc Search ----
    LaunchedEffect(Unit) {
        if (tabs.tabs.isEmpty() && incomingUrl == null) search = SearchTarget("", true)
        else if (coldStart && incomingUrl == null) {
            // back after being swiped away: start on the welcome screen (reusing an empty tab if there is one)
            val home = tabs.tabs.firstOrNull { !it.private && it.url == Urls.HOME }
            if (home != null) tabs.select(home) else tabs.open(Urls.HOME)
        }
    }

    // ---- open tabs -> other devices (Zen sees them after the debounced upload) ----
    fun publishTabs() {
        if (app.sync.account !is AccountState.SignedIn) return
        app.sync.publishLocalTabs(
            tabs.tabs.filter { !it.private }.map { SyncService.LocalTab(it.url, it.title, it.lastActive) }
        )
    }
    LaunchedEffect(tabs.tabs.size, selected?.id, app.sync.account) { delay(800); publishTabs() }
    LaunchedEffect(showLibrary) { if (showLibrary) app.sync.syncTabsNow() }

    // ---- engine events ----
    DisposableEffect(tabs) {
        tabs.events = object : TabEvents {
            override fun onScroll(tab: Tab, dy: Int, y: Int) {
                if (tab != tabs.selected) return
                sampleTopLive()
                if (!prefs.collapseBarOnScroll) return
                when {
                    y <= 8 -> setCollapsed(false)
                    dy > 8 -> setCollapsed(true)
                    dy < -16 -> setCollapsed(false)
                }
            }

            override fun onPageStart(tab: Tab) {
                if (tab == tabs.selected) setCollapsed(false)
            }

            override fun onPageLoaded(tab: Tab) {
                if (tab != tabs.selected) return
                haptics.softTick()
                scope.launch { delay(450); capture(tab) }
                publishTabs()
            }
        }
        onDispose { tabs.events = null }
    }

    // ---- page gestures (pull to close, pinch to summarize) ----
    SideEffect {
        container.isAtTop = { prefs.pullToClose && (tabs.selected?.scrollY ?: 0) <= 0 }
        container.onTouchDown = { app.popupGuard.lastTouch = System.currentTimeMillis() }
        container.onPull = { d ->
            val f = d / pullPx
            val before = pull
            if (f >= 1f && before < 1f) haptics.threshold()
            else if (f < 1f && before >= 1f) haptics.tick()
            else if ((f * 6).toInt() != (before * 6).toInt() && f < 1f) haptics.tick(0.25f + 0.4f * f)
            pull = f
        }
        container.onPullEnd = { d ->
            if (d / pullPx >= 1f) {
                tabs.selected?.let {
                    haptics.confirm()
                    tabs.reload(it)
                    // re-run the little pop so the reload is felt
                    scope.launch {
                        pageScale.snapTo(0.96f); pageAlpha.snapTo(0.6f)
                        launch { pageAlpha.animateTo(1f, Motion.snappy(p)) }
                        pageScale.animateTo(1f, Motion.bouncy(p))
                    }
                }
            } else if (pull > 0.05f) haptics.tick(0.3f)
            pull = 0f
        }
        container.onPinch = pinch@{ s ->
            if (!prefs.pinchToSummarize) return@pinch
            val f = ((1f - s) / 0.42f).coerceIn(0f, 1.3f)
            val before = pinch
            if (f >= 1f && before < 1f) haptics.threshold()
            else if (f < 1f && before >= 1f) haptics.tick()
            else if (f > 0.15f && (f * 5).toInt() != (before * 5).toInt()) haptics.tick(0.2f + 0.5f * f)
            pinch = f
        }
        container.onPinchEnd = {
            if (pinch >= 1f) summarize()
            pinch = 0f
        }
    }

    // ---- back ----
    val canBack = selected?.canGoBack == true
    BackHandler(enabled = showTour || plusMenu || showDownloads || showSettings || showLibrary || showArchive || summary != null || search != null || showSwitcher || canBack) {
        haptics.fall()
        when {
            showTour -> { prefs.tourDone = true; showTour = false }
            plusMenu -> plusMenu = false
            showDownloads -> showDownloads = false
            showSettings -> showSettings = false
            showLibrary -> showLibrary = false
            showArchive -> showArchive = false
            summary != null -> closeSummary()
            search != null && tabs.tabs.isNotEmpty() -> search = null
            search != null -> search = null
            showSwitcher -> showSwitcher = false
            canBack -> tabs.goBack(selected)
        }
    }

    val isPrivate = selected?.private == true
    LaunchedEffect(isPrivate) { app.setPrivateLook(isPrivate) }
    val onStart = selected == null || selected.url == Urls.HOME

    // new tab -> forget the old page's colour until we sample the new one
    LaunchedEffect(selected?.id) { pageTopColor = null; delay(600); capture(tabs.selected, thumbnail = false) }

    // the strip behind the clock / wifi / battery icons takes the page's own top colour
    val fallbackTop = when {
        isPrivate -> Color(0xFF15122B)
        p.dark -> p.base
        else -> Color.White
    }
    val statusColor by animateColorAsState(
        targetValue = if (isPrivate) fallbackTop else pageTopColor ?: fallbackTop,
        animationSpec = tween(320),
        label = "statusColor",
    )

    // dark or light system icons, to match what is behind them
    val view = LocalView.current
    val darkSurface = statusColor.luminance() < 0.45f
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkSurface
    }

    // how far the pull-to-open transition has come (0..1); drives the page -> card morph
    val pe = if (showSwitcher) 0f else ramp(pullP.value, 0f, 1f)
    val statusH = WindowInsets.statusBars.getTop(density).toFloat()
    val card = if (rootW > 0f) switcherCardRect(rootW, rootH, density.density) else null

    /** Shrinks a full-width layer (top..top+h on screen) into the switcher's centre card. */
    fun Modifier.intoCard(top: Float): Modifier = graphicsLayer {
        translationX = pageX.value
        alpha = pageAlpha.value
        var sx = pageScale.value
        var sy = pageScale.value
        if (pe > 0f && card != null && size.height > 0f) {
            sx *= 1f + (card.width / size.width - 1f) * pe
            sy *= 1f + (card.height / size.height - 1f) * pe
            translationY = (card.center.y - (top + size.height / 2f)) * pe
            clip = true
            val r = 30.dp.toPx() * pe
            shape = RoundedCornerShape(topStart = r / sx, topEnd = r / sx, bottomStart = r / sx, bottomEnd = r / sx)
        }
        scaleX = sx
        scaleY = sy
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { rootW = it.width.toFloat(); rootH = it.height.toFloat() }
            .background(statusColor)
    ) {
        // the switcher's dusk background rises behind the page while the bar is pulled
        if (pe > 0.005f) {
            val bgHaze = remember { HazeState() }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = pe }) { DuskBackground(selected, bgHaze, isPrivate) }
        }

        // The page (and start screen) is the source the glass blurs.
        Box(
            Modifier
                .fillMaxSize()
                .hazeSource(pageHaze)
        ) {
            // the page starts below the status bar, so it never hides the system icons
            AndroidView(
                factory = { container },
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .intoCard(statusH),
            )
            if (onStart) Box(Modifier.fillMaxSize().intoCard(0f)) {
                StartScreen(
                    private = isPrivate,
                    favorites = if (prefs.showFavorites) app.favorites.items else emptyList(),
                    showGreeting = prefs.showGreeting,
                    onOpenFavorite = { fav ->
                        val t = tabs.selected
                        if (t != null) tabs.load(t, fav.url, typedByUser = true) else tabs.open(fav.url, typedByUser = true)
                    },
                    onRemoveFavorite = { app.favorites.remove(it) },
                )
            }
        }

        // status bar strip in the page's own colour (changes live as you scroll)
        if (!onStart) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .windowInsetsTopHeight(WindowInsets.statusBars)
                    .graphicsLayer { alpha = 1f - pe }
                    .background(statusColor)
            )
        }

        // ---- pull-to-open preview: title, neighbour cards, the bow string, the chrome ----
        if (!showSwitcher && kotlin.math.abs(pullP.value) > 0.003f && card != null) {
            PullPreview(
                tabs = tabs.tabs.filter { it.private == isPrivate },
                selected = selected,
                card = card,
                progress = pe,
                armed = pullArmed,
                private = isPrivate,
                lift = pullLift(pullP.value),
                haze = pageHaze,
            )
        }

        PullToReloadIndicator(pull, pageHaze, Modifier.align(Alignment.TopCenter))
        PinchIndicator(pinch, pageHaze, Modifier.align(Alignment.Center))

        BottomBar(
            tab = selected,
            collapsed = collapsed && search == null && pullP.value == 0f,
            haze = pageHaze,
            onBack = { selected?.let { tabs.goBack(it) } },
            onAddress = {
                val url = selected?.url
                val initial = Urls.searchQuery(url) ?: url?.takeIf { it != Urls.HOME } ?: ""
                val onPage = selected != null && url != null && url != Urls.HOME
                if (onPage) scope.launch { bookmarked = app.sync.isBookmarked(url) }
                search = SearchTarget(initial, newTab = selected == null, withActions = onPage)
            },
            onAddressLongPress = {
                selected?.url?.let { copyLink(context, it) }
            },
            onNewTab = { search = SearchTarget("", true, private = selected?.private == true) },
            swipeEnabled = prefs.swipeBarForTabs,
            onSwipeTab = { dir ->
                val i = tabs.tabs.indexOf(selected)
                val next = tabs.tabs.getOrNull(i + dir)
                if (next != null) {
                    capture(selected)
                    pageEnter = if (dir > 0) PageEnter.FromRight else PageEnter.FromLeft
                    tabs.select(next)
                } else haptics.error()
            },
            onPullDrag = { onPullDrag(it) },
            onPullEnd = { onPullEnd() },
            onExpand = { setCollapsed(false) },
            onHide = { setCollapsed(true) },
            pullUp = if (showSwitcher) 0f else pullLift(pullP.value),
            pullShrink = if (showSwitcher) 0f else ramp(pullP.value, 0f, 0.7f),
            // the search field stands in for the capsule while searching
            capsuleHidden = search != null,
            onPlusLongPress = { plusMenu = !plusMenu },
            plusOpen = plusMenu,
            onPlusCrank = { v -> plusCranking = true; scope.launch { plusReveal.snapTo(v) } },
            onPlusCrankEnd = { open ->
                plusCranking = false
                plusMenu = open
                // let go past the notch: the rest springs out (a little past, then back)
                scope.launch { plusReveal.animateTo(if (open) 1f else 0f, if (open) spring(0.55f, 260f) else spring(0.85f, 420f)) }
            },
            plusReveal = plusReveal.value.coerceAtLeast(0f),
            downloadMode = when {
                runningDownloads.isNotEmpty() -> 1
                downloadJustDone -> 2
                else -> 0
            },
            downloadProgress = run {
                val total = runningDownloads.sumOf { it.total }
                if (runningDownloads.any { it.total <= 0 } || total <= 0) -1f
                else runningDownloads.sumOf { it.done }.toFloat() / total
            },
            onDownloads = { downloadJustDone = false; showDownloads = true },
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // ---- the quick menu cranked out of the "+" ----
        if (plusMenu || plusReveal.value > 0.001f) {
            if (plusMenu) Box(Modifier.fillMaxSize().combinedClickableNoRipple { haptics.fall(); plusMenu = false })
            val t = selected
            val onPage = t != null && t.url != Urls.HOME && t.url.startsWith("http")
            fun go(block: () -> Unit): () -> Unit = { plusMenu = false; block() }
            PlusMenu(
                items = plusMenuItems(
                    downloadsRunning = app.downloads.items.count { it.state == DownloadState.Running },
                    onPage = onPage,
                    liked = app.favorites.isFavorite(t?.url),
                    desktop = t?.desktop == true,
                    onDownloads = go { showDownloads = true },
                    onLibrary = go { librarySection = 0; showLibrary = true },
                    onHistory = go { librarySection = 2; showLibrary = true },
                    onArchive = go {
                        if (t != null) {
                            haptics.dismiss()
                            tabs.archiveTab(t)
                            if (tabs.tabs.isEmpty()) search = SearchTarget("", true)
                        }
                    },
                    onLike = {
                        if (t != null) {
                            val now = app.favorites.toggle(t.url, t.title)
                            if (now) haptics.confirm() else haptics.dismiss()
                        }
                    },
                    onDesktop = go { if (t != null) { haptics.confirm(); tabs.setDesktop(t, !t.desktop) } },
                    onSettings = go { showSettings = true },
                ),
                haze = pageHaze,
                reveal = plusReveal.value,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 14.dp, bottom = 8.dp + 54.dp + 10.dp),
            )
        }

        // what the pop-up guard just stopped, with a way to let it through
        val blockedNow = app.popupGuard.blocked?.takeIf { it.tabId == selected?.id && !showSwitcher && search == null }
        var shownBlocked by remember { mutableStateOf<app.frost.browser.engine.PopupGuard.Blocked?>(null) }
        if (blockedNow != null) shownBlocked = blockedNow
        LaunchedEffect(blockedNow) {
            if (blockedNow != null) { kotlinx.coroutines.delay(7000); if (app.popupGuard.blocked === blockedNow) app.popupGuard.dismiss() }
        }
        AnimatedVisibility(
            visible = blockedNow != null,
            enter = fadeIn(Motion.snappy(p)) + slideInVertically(Motion.bouncy(p)) { it / 2 },
            exit = fadeOut(Motion.snappy(p)) + slideOutVertically(Motion.snappy(p)) { it / 2 },
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp + 54.dp + 12.dp),
        ) {
            shownBlocked?.let { b ->
                BlockedChip(
                    b, pageHaze,
                    onOpen = {
                        haptics.confirm()
                        app.popupGuard.dismiss()
                        val t = tabs.tabs.firstOrNull { it.id == b.tabId }
                        if (b.redirect && t != null) tabs.load(t, b.url) else tabs.open(b.url, private = t?.private == true)
                    },
                    onAllowSite = {
                        haptics.confirm()
                        app.popupGuard.dismiss()
                        if (b.site.isNotEmpty()) prefs.allowPopups(b.site, true)
                        val t = tabs.tabs.firstOrNull { it.id == b.tabId }
                        if (b.redirect && t != null) tabs.load(t, b.url) else tabs.open(b.url, private = t?.private == true)
                    },
                    onDismiss = { haptics.dismiss(); app.popupGuard.dismiss() },
                )
            }
        }

        AnimatedVisibility(
            visible = saveLogin != null || pickLogin != null,
            enter = fadeIn(Motion.snappy(p)) + slideInVertically(Motion.bouncy(p)) { it / 3 },
            exit = fadeOut(Motion.snappy(p)) + slideOutVertically(Motion.snappy(p)) { it / 3 },
        ) {
            saveLogin?.let { (login, answer) ->
                SavePasswordSheet(login, pageHaze) { answer(it); saveLogin = null }
            }
            pickLogin?.let { (logins, answer) ->
                PickLoginSheet(logins, pageHaze) { answer(it); pickLogin = null }
            }
        }

        // dialogs the page asked for (<select>, alert, date picker…), only for the tab in front
        val pagePrompt = tabs.pagePrompt?.takeIf { it.tabId == selected?.id }
        var shownPrompt by remember { mutableStateOf<app.frost.browser.engine.TabManager.PagePrompt?>(null) }
        if (pagePrompt != null) shownPrompt = pagePrompt
        BackHandler(enabled = pagePrompt != null) { pagePrompt?.let { tabs.answerPrompt(it.prompt.dismiss()) } }
        AnimatedVisibility(
            visible = pagePrompt != null,
            enter = fadeIn(Motion.snappy(p)) + slideInVertically(Motion.bouncy(p)) { it / 3 },
            exit = fadeOut(Motion.snappy(p)) + slideOutVertically(Motion.snappy(p)) { it / 3 },
        ) {
            // keep drawing the last one while it slides away, but only the live one may answer
            shownPrompt?.let { pp ->
                androidx.compose.runtime.key(pp) {
                    PagePromptHost(pp, pageHaze) { response -> if (tabs.pagePrompt === pp) tabs.answerPrompt(response) }
                }
            }
        }

        AnimatedVisibility(
            visible = summary != null,
            enter = fadeIn(Motion.snappy(p)) + slideInVertically(Motion.bouncy(p)) { it / 3 } +
                scaleIn(Motion.bouncy(p), initialScale = 0.9f, transformOrigin = TransformOrigin(0.5f, 1f)),
            exit = fadeOut(Motion.snappy(p)) + slideOutVertically(Motion.snappy(p)) { it / 3 },
        ) {
            summary?.let {
                SummarySheet(
                    state = it,
                    title = summaryTitle,
                    haze = pageHaze,
                    onOpenSettings = { showSettings = true },
                    onDismiss = { closeSummary() },
                )
            }
        }

        AnimatedVisibility(
            visible = showSwitcher,
            // after a pull the preview already looks like the switcher, so it just takes over
            enter = if (switcherFromBar) EnterTransition.None
            else fadeIn(Motion.snappy(p)) + scaleIn(Motion.bouncy(p), initialScale = 1.12f),
            exit = fadeOut(Motion.snappy(p)),
        ) {
            TabSwitcher(
                allTabs = tabs.tabs,
                selected = selected,
                archiveCount = tabs.archive.size,
                onSelect = { tabs.select(it); showSwitcher = false },
                onClose = { tabs.close(it) },
                onNew = { priv -> showSwitcher = false; search = SearchTarget("", true, private = priv) },
                onArchive = { showArchive = true },
                onCloseAll = { priv -> tabs.tabs.filter { it.private == priv }.forEach { tabs.close(it) } },
                onLibrary = { showLibrary = true },
                onSettings = { showSettings = true },
                onPreview = { tabs.select(it) },
                dropFromPx = if (switcherFromBar) switcherDrop else 0f,
            )
        }

        if (showArchive) {
            ArchiveSheet(
                items = tabs.archive,
                haze = pageHaze,
                onOpen = { tabs.restoreFromArchive(it); showArchive = false; showSwitcher = false },
                onDismiss = { showArchive = false },
            )
        }

        AnimatedVisibility(
            visible = search != null,
            // the overlay animates itself out of / back into the bar, so no extra fades here
            enter = EnterTransition.None,
            exit = ExitTransition.None,
        ) {
            // keep the last target while fading out
            val target = remember { mutableStateOf(SearchTarget("", true)) }
            search?.let { target.value = it }
            val tab = tabs.selected

            // page actions, shown in the address sheet (Frost has no separate "…" menu)
            fun act(block: () -> Unit): () -> Unit = { search = null; block() }
            val actions = if (!target.value.withActions || tab == null) emptyList() else listOf(
                QuickAction(Icons.Rounded.ContentCopy, tr("Kopiuj"), onClick = act { copyLink(context, tab.url) }),
                QuickAction(Icons.AutoMirrored.Rounded.ArrowForward, tr("Dalej"), enabled = tab.canGoForward, onClick = act { tabs.goForward(tab) }),
                QuickAction(Icons.Rounded.AutoAwesome, tr("Streść"), highlight = true, onClick = act { summarize() }),
                QuickAction(Icons.Rounded.ControlPointDuplicate, tr("Powiel kartę"), onClick = act {
                    haptics.newTab()
                    pageEnter = PageEnter.Pop
                    tabs.duplicate(tab)
                }),
            )
            SearchOverlay(
                initial = target.value.initial,
                haze = pageHaze,
                webSuggestions = prefs.searchSuggestions,
                historySuggestions = { q -> if (prefs.historySuggestions) app.sync.historySuggestions(q) else emptyList() },
                onSubmit = { text, priv -> submitSearch(target.value, text, priv) },
                onDismiss = { search = null },
                actions = actions,
                private = target.value.private || (!target.value.newTab && tab?.private == true),
                barLabel = if (target.value.newTab) "" else barLabel(tab),
            )
        }

        AnimatedVisibility(
            visible = showLibrary,
            enter = fadeIn(Motion.snappy(p)) + slideInVertically(Motion.bouncy(p)) { it / 5 },
            exit = fadeOut(Motion.snappy(p)) + slideOutVertically(Motion.snappy(p)) { it / 5 },
        ) {
            LibrarySheet(
                haze = pageHaze,
                initialSection = librarySection,
                sync = app.sync,
                onOpen = { openUrl(it) },
                onSignIn = { signIn() },
                onDismiss = { showLibrary = false },
            )
        }

        AnimatedVisibility(
            visible = showDownloads,
            enter = fadeIn(Motion.snappy(p)) + slideInVertically(Motion.bouncy(p)) { it / 5 },
            exit = fadeOut(Motion.snappy(p)) + slideOutVertically(Motion.snappy(p)) { it / 5 },
        ) {
            DownloadsSheet(haze = pageHaze, downloads = app.downloads) { showDownloads = false }
        }

        AnimatedVisibility(
            visible = showSettings,
            enter = fadeIn(Motion.snappy(p)) + slideInVertically(Motion.bouncy(p)) { it / 5 },
            exit = fadeOut(Motion.snappy(p)) + slideOutVertically(Motion.snappy(p)) { it / 5 },
        ) {
            SettingsSheet(
                haze = pageHaze,
                app = app,
                onSignIn = { signIn() },
                onDismiss = { showSettings = false },
                onShowTour = { showSettings = false; showTour = true },
            )
        }

        // ---- the guided tour (first launch, or from Settings) ----
        AnimatedVisibility(
            visible = showTour,
            enter = fadeIn(Motion.snappy(p)) + scaleIn(Motion.bouncy(p), initialScale = 0.94f),
            exit = fadeOut(Motion.snappy(p)) + scaleOut(Motion.snappy(p), targetScale = 1.06f),
        ) {
            Onboarding(
                language = prefs.language,
                onLanguage = { prefs.language = it; app.applyEngineSettings() },
                onDone = { prefs.tourDone = true; showTour = false },
            )
        }    }
}

/** Average colour of the page's top rows – what the status bar should blend with. */
private fun topColorOf(bmp: Bitmap): Color {
    var r = 0L; var g = 0L; var b = 0L; var n = 0
    // the top ~1% of the page, whatever the bitmap's size
    val rows = listOf(0, (bmp.height / 120), (bmp.height / 60)).distinct().filter { it < bmp.height }
    val cols = minOf(24, bmp.width)
    for (y in rows) {
        for (i in 0 until cols) {
            val x = (bmp.width * (i + 0.5f) / cols).toInt().coerceIn(0, bmp.width - 1)
            val c = bmp.getPixel(x, y)
            r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF; n++
        }
    }
    if (n == 0) return Color.White
    return Color((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
}

private fun copyLink(context: android.content.Context, url: String) {
    val cm = context.getSystemService(ClipboardManager::class.java)
    cm?.setPrimaryClip(ClipData.newPlainText("link", url))
    // Android 13+ shows its own clipboard confirmation
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, tr("Skopiowano link"), Toast.LENGTH_SHORT).show()
}

private fun share(context: android.content.Context, tab: Tab) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, tab.url)
        putExtra(Intent.EXTRA_SUBJECT, tab.title)
    }
    context.startActivity(Intent.createChooser(send, null))
}
