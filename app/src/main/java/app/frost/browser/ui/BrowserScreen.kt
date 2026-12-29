package app.frost.browser.ui

import org.mozilla.geckoview.GeckoSession
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Tune
import app.frost.browser.util.tr

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.snap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.zIndex
import kotlinx.coroutines.flow.first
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import app.frost.browser.util.Urls
import app.frost.browser.engine.PopupGuard
import app.frost.browser.util.BackdropPhoto
import app.frost.browser.util.Backdrop
import app.frost.browser.util.Behind
import app.frost.browser.util.Favorite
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

/** Something from outside: a link, a shortcut, a tapped notification. */
sealed interface Incoming {
    data class Url(val url: String) : Incoming
    data class Search(val private: Boolean) : Incoming
    data class ShowTab(val id: String?) : Incoming
    data object Downloads : Incoming
}

/** How the next page should appear when the selected tab changes. */
private enum class PageEnter { None, FromRight, FromLeft, Pop }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserScreen(
    app: BrowserApp,
    incoming: Incoming?,
    onIncomingHandled: () -> Unit,
    coldStart: Boolean = false,
    /** Shrunk into the little floating window: only the page is drawn. */
    inPip: Boolean = false,
) {
    val tabs = app.tabs
    val prefs = app.prefs
    val haptics = app.haptics
    val p = palette()
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val pageHaze = remember { HazeState() }
    var pageTopColor by remember { mutableStateOf<Color?>(null) }
    var pageGround by remember { mutableStateOf<Color?>(null) }       // what the page is painted on
    var pageFootDark by remember { mutableStateOf<Boolean?>(null) }   // is the page dark at its bottom edge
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
    var pageMenu by remember { mutableStateOf(false) }
    var siteInfo by remember { mutableStateOf(false) }
    var sendTab by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf<app.frost.browser.engine.PressedElement?>(null) }
    var reader by remember { mutableStateOf<app.frost.browser.engine.Article?>(null) }
    var readerAloud by remember { mutableStateOf(false) }
    // find in page: the text, which hit is shown and how many there are
    var find by remember { mutableStateOf<String?>(null) }
    var findAt by remember { mutableStateOf(0 to 0) }
    var fileAsk by remember { mutableStateOf<app.frost.browser.engine.TabManager.FileRequest?>(null) }
    /** The page has the whole screen to itself. */
    val immersive = selected?.fullscreen == true || inPip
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
    var deckMotion by remember { mutableStateOf(SwitcherMotion()) }
    // the switcher left by a card that became the page: it is taken away at once, there is nothing to fade
    var leftByCard by remember { mutableStateOf(false) }
    // the picture of a page that was just opened lies over it until the engine has drawn the real one
    var cover by remember { mutableStateOf<Tab?>(null) }
    val coverAlpha = remember { Animatable(0f) }
    var coverJob by remember { mutableStateOf<Job?>(null) }
    var drawn by remember { mutableStateOf<String?>(null) }   // id of the tab the engine last put on screen
    var coverWait by remember { mutableStateOf(0L) }
    // the page swiped away with the bar: its picture leaves on one side while the new one comes in on the other
    var leaving by remember { mutableStateOf<Tab?>(null) }
    var leavingColor by remember { mutableStateOf(Color.Transparent) }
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

    /** Sharp pictures are for the tabs used last; the others keep a small one, so many tabs stay cheap. */
    fun trimThumbnails() {
        val big = tabs.tabs.filter { (it.thumbnail?.width ?: 0) > 420 }.sortedByDescending { it.lastActive }.drop(8)
        if (big.isEmpty()) return
        scope.launch {
            big.forEach { t ->
                val from = t.thumbnail ?: return@forEach
                val small = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    Bitmap.createScaledBitmap(from.asAndroidBitmap(), 420, from.height * 420 / from.width, true).asImageBitmap()
                }
                if (t.thumbnail === from) t.thumbnail = small
            }
        }
    }

    // what the engine shows until a page has painted for the first time
    fun coverOf(tab: Tab?): Int = (if (tab?.private == true || p.dark) 0xFF0B0F17 else 0xFFFFFFFF).toInt()

    fun capture(tab: Tab?, thumbnail: Boolean = true, sharp: Boolean = false) {
        if (tab == null || container.geckoView.session == null) return
        // nothing but an empty page behind the start screen: the card draws its own picture
        if (tab.url == Urls.HOME && tab.parentId == null) { tab.thumbnail = null; return }
        // the view may still show the page before this one: that would be a picture of the wrong tab
        // (and its colours, which would stay on the status bar until this one has loaded)
        if (drawn != tab.id || (thumbnail && tab != tabs.selected)) return
        val vw = container.width; val vh = container.height
        if (vw <= 0 || vh <= 0) return
        if (thumbnail) {
            // a card-sized copy: the top colour comes from it too
            val w = if (sharp) minOf(vw, 1080) * 4 / 5 else 420
            val h = (vh * (w / vw.toFloat())).toInt().coerceAtLeast(1)
            val bmp = container.snapshot(w, h) ?: return
            if (blank(bmp, coverOf(tab))) { bmp.recycle(); return }
            if (tab == tabs.selected) { setTop(topColorOf(bmp)); pageFootDark = footDark(bmp); pageGround = ClearPage.groundOf(bmp.sample(), pageGround); tab.topColor = pageTopColor; tab.footDark = pageFootDark; tab.ground = pageGround }
            bmp.prepareToDraw()   // on its way to the GPU before the card needs it
            tabs.picture(tab, bmp.asImageBitmap())
            if (sharp) trimThumbnails()
        } else {
            // just the colour at the top of the page (tints the status bar, like Safari): a tiny copy
            val bmp = container.snapshot(24, (24f * vh / vw).toInt().coerceAtLeast(8)) ?: return
            // nothing painted yet: an all-black (or see-through) picture, or the cover, says nothing about the page
            if (tab == tabs.selected && !blank(bmp, coverOf(tab))) { setTop(topColorOf(bmp)); pageFootDark = footDark(bmp); pageGround = ClearPage.groundOf(bmp, pageGround); tab.topColor = pageTopColor; tab.footDark = pageFootDark; tab.ground = pageGround }
            bmp.recycle()
            container.repaint()
        }
    }

    // status-bar colour: sampled once the page stops scrolling (it then glides to the new colour)
    var sampleJob by remember { mutableStateOf<Job?>(null) }
    fun sampleTopLive() {
        sampleJob?.cancel()
        sampleJob = scope.launch {
            delay(180); capture(tabs.selected, thumbnail = false)
            // still nothing painted: look again, or the page would keep the colours of an empty one
            repeat(14) { if (tabs.selected?.topColor == null) { delay(500L + 300L * it); capture(tabs.selected, thumbnail = false) } }
        }
    }

    // a finger on the bar: the picture of the page and everything behind it are made ready now, while
    // nothing moves yet, so the page follows the finger from the very first frame
    var grabbed by remember { mutableStateOf(false) }
    // no pages, no cards: from the start screen there is nothing to pull up
    fun hasCards() = tabs.tabs.any { !it.atHome }
    fun onGrab(down: Boolean) {
        if (down && hasCards() && !showSwitcher && search == null) { capture(tabs.selected, sharp = true); grabbed = true }
        else grabbed = false
    }

    fun onPullDrag(up: Float) {
        if (showSwitcher || !hasCards()) return
        if (pullP.value == 0f && up > 0f && !grabbed) capture(tabs.selected, sharp = true)   // fresh thumbnail for the card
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
            leftByCard = false
            deckMotion = SwitcherMotion(tabs.selected?.private == true)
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
            scope.launch { pullP.animateTo(0f, if (p.reduceMotion) snap() else spring(dampingRatio = 0.72f, stiffness = 380f)) }
        }
    }
    LaunchedEffect(showSwitcher) { if (!showSwitcher) switcherFromBar = false }

    /** A card of the switcher starts to open: its page goes on screen underneath. */
    fun startOpening(tab: Tab) {
        coverJob?.cancel()
        // already on screen: ready. Held by the engine: a moment. Loaded again: until it paints
        coverWait = if (tab == tabs.selected || tab.atHome) 0L else if (tab.alive) 700L else 8000L
        if (tab != tabs.selected) drawn = null
        if (tab.topColor == null) tab.thumbnail?.let { tab.topColor = topColorOf(it.asAndroidBitmap()) }
        tabs.select(tab)
    }

    /** The card has become the page: the switcher goes, its picture stays until the page is really there. */
    fun finishOpening(tab: Tab) {
        val wait = coverWait
        if (!tab.atHome) {
            cover = tab
            coverJob = scope.launch {
                coverAlpha.snapTo(1f)
                if (wait > 0) kotlinx.coroutines.withTimeoutOrNull(wait) { androidx.compose.runtime.snapshotFlow { drawn }.first { it == tab.id } }
                container.repaint()
                repeat(3) { androidx.compose.runtime.withFrameNanos { } }
                coverAlpha.animateTo(0f, tween(if (p.reduceMotion) 0 else 140))
                cover = null
            }
        }
        leftByCard = true
        showSwitcher = false
    }

    /** The last card is gone: the switcher melts into the start screen, the bar stretches out meanwhile. */
    fun leaveEmptyDeck() {
        if (!showSwitcher || tabs.tabs.isNotEmpty() || deckMotion.toStart) return
        val m = deckMotion
        m.toStart = true
        scope.launch {
            repeat(2) { androidx.compose.runtime.withFrameNanos { } }
            m.openT.animateTo(1f, if (p.reduceMotion) snap() else tween(480, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            // (undone in the meantime, or a page was opened: that has taken the switcher away already)
            if (showSwitcher && deckMotion === m) { leftByCard = true; showSwitcher = false; m.toStart = false }
        }
    }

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
                // the open page itself; a private tab is never fetched again behind the user's back
                val page = app.pages.read(tab.session)?.let { Summarizer.pageOf(it) }
                    ?: if (tab.private) error(tr("na tej stronie nie ma tekstu")) else Summarizer.readPage(tab.url)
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
                summary = Summarizer.explain(e).let { SummaryState.Failed(it.text, it.inSettings) }
                haptics.error()
            }
        }
    }

    fun openReader(aloud: Boolean) {
        val tab = tabs.selected ?: return
        scope.launch {
            val a = app.pages.read(tab.session)
            if (a == null || !a.readable) {
                haptics.error()
                Toast.makeText(context, tr("Nie ma tu artykułu do czytania"), Toast.LENGTH_SHORT).show()
            } else { haptics.rise(); readerAloud = aloud; reader = a }
        }
    }

    fun findText(text: String, backwards: Boolean = false) {
        find = text
        val finder = tabs.selected?.session?.finder ?: return
        if (text.isEmpty()) { finder.clear(); findAt = 0 to 0; return }
        finder.displayFlags = GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL
        finder.find(text, if (backwards) GeckoSession.FINDER_FIND_BACKWARDS else GeckoSession.FINDER_FIND_FORWARD).accept(
            { res -> if (find == text) findAt = if (res?.found == true) res.current to res.total else 0 to 0 }, {},
        )
    }

    fun closeFind() {
        find = null
        findAt = 0 to 0
        tabs.selected?.session?.finder?.clear()
    }

    fun closeSummary() {
        summaryJob?.cancel()
        summary = null
    }

    fun submitSearch(target: SearchTarget, text: String, private: Boolean) {
        val url = Urls.fromInput(text)
        // the "https" was ours, not typed
        if (!text.trim().startsWith("https://", ignoreCase = true)) tabs.mayFallBackToHttp(url)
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
    var cameraFile by remember { mutableStateOf<java.io.File?>(null) }
    val camera = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val answer = fileAnswer
        fileAnswer = null
        val shot = cameraFile?.takeIf { res.resultCode == android.app.Activity.RESULT_OK && it.length() > 0 }
        cameraFile = null
        answer?.invoke(shot?.let { listOf(android.net.Uri.fromFile(it)) })
    }
    // Android's own permission dialogs, one at a time
    var permissionAnswer by remember { mutableStateOf<((Map<String, Boolean>) -> Unit)?>(null) }
    val permissions = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { res -> val a = permissionAnswer; permissionAnswer = null; a?.invoke(res) }
    fun askAndroid(wanted: Array<String>, answer: (Map<String, Boolean>) -> Unit) {
        fun has(x: String) = androidx.core.content.ContextCompat.checkSelfPermission(context, x) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (wanted.all { has(it) }) { answer(wanted.associateWith { true }); return }
        permissionAnswer?.invoke(emptyMap())
        permissionAnswer = answer
        permissions.launch(wanted)
    }
    fun openCamera(video: Boolean) {
        askAndroid(arrayOf(android.Manifest.permission.CAMERA)) { res ->
            val (intent, file) = FilePicks.camera(context, video)
            cameraFile = file
            if (!res.values.any { it } || runCatching { camera.launch(intent) }.isFailure) {
                cameraFile = null
                fileAnswer?.invoke(null)
                fileAnswer = null
                haptics.error()
            }
        }
    }
    fun openPicker(request: app.frost.browser.engine.TabManager.FileRequest, anyFile: Boolean) {
        if (runCatching { filePicker.launch(FilePicks.intent(context, request.accept, request.multiple, anyFile)) }.isFailure) {
            fileAnswer?.invoke(null)
            fileAnswer = null
            haptics.error()
        }
    }
    DisposableEffect(tabs) {
        tabs.onFileRequest = { request, answer ->
            fileAnswer?.invoke(null)
            fileAnswer = answer
            when {
                request.capture && FilePicks.wantsMedia(request.accept) -> openCamera(video = !FilePicks.wantsImages(request.accept))
                FilePicks.wantsMedia(request.accept) -> { haptics.rise(); fileAsk = request }
                else -> openPicker(request, anyFile = true)
            }
        }
        tabs.onAndroidPermissions = { wanted, answer -> askAndroid(wanted, answer) }
        tabs.onLongPress = { t, e -> if (t == tabs.selected && !t.fullscreen) { haptics.longPress(); pressed = e } }
        onDispose {
            tabs.onFileRequest = { _, a -> a(null) }
            tabs.onAndroidPermissions = { _, a -> a(emptyMap()) }
            tabs.onLongPress = { _, _ -> }
        }
    }

    // Back from the background: the page's surface was dropped, so wake the session to repaint
    // (without this it stays black until the first touch). Hidden = inactive, which also saves battery.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            val s = container.geckoView.session ?: return@LifecycleEventObserver
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                    // closed from the floating window, or the user wants silence in the background
                    if (!prefs.backgroundPlay) app.media.pause()
                    s.setActive(false)
                }
                androidx.lifecycle.Lifecycle.Event.ON_START -> {
                    scope.launch { delay(150); container.repaint(); delay(700); container.repaint() }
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
            if (!t.canGoBack && t.committedUrl == null && tabs.tabs.size > 1) tabs.close(t, undo = false)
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
            signInTab?.let { if (it in tabs.tabs) tabs.close(it, undo = false) }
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
            drawn = null
            if (gv.session != null) gv.releaseSession()
            // the new page's own colour until it paints, not a white flash
            gv.coverUntilFirstPaint(coverOf(selected))
            if (s != null) { gv.setSession(s); s.setFocused(true); s.setActive(true) }
        }
        collapsed = false
        find = null
        pressed = null
        pageMenu = false
        siteInfo = false
        reader = null

        // slide / pop the new page in
        val w = container.width.toFloat().takeIf { it > 0 } ?: 1000f
        val enter = pageEnter
        if (enter != PageEnter.FromRight && enter != PageEnter.FromLeft) { leaving = null; pageX.snapTo(0f) }
        else pageX.snapTo(if (enter == PageEnter.FromRight) w else -w)
        pageEnter = PageEnter.None
        if (p.reduceMotion || enter == PageEnter.None) return@LaunchedEffect
        when (enter) {
            PageEnter.FromRight, PageEnter.FromLeft -> {
                pageAlpha.snapTo(1f); pageScale.snapTo(1f)
                pageX.animateTo(0f, Motion.expand(p))
                leaving = null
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

    // ---- links opened from other apps, shortcuts, tapped notifications ----
    LaunchedEffect(incoming) {
        val i = incoming ?: return@LaunchedEffect
        showSwitcher = false
        showSettings = false
        showLibrary = false
        reader = null
        search = null
        when (i) {
            is Incoming.Url -> tabs.open(i.url)
            is Incoming.Search -> search = SearchTarget("", true, private = i.private)
            is Incoming.ShowTab -> tabs.tabs.firstOrNull { it.id == i.id }?.let { tabs.select(it) }
            Incoming.Downloads -> showDownloads = true
        }
        onIncomingHandled()
    }

    // ---- tabs sent from Zen or another phone ----
    var arrived by remember { mutableStateOf<List<SyncService.ReceivedTab>>(emptyList()) }
    DisposableEffect(app.sync) {
        app.sync.onTabsReceived = { list -> haptics.magic(); arrived = list }
        onDispose { app.sync.onTabsReceived = {} }
    }
    LaunchedEffect(arrived) { if (arrived.isNotEmpty()) { delay(20_000); arrived = emptyList() } }

    // ---- "closed · undo" ----
    var undo by remember { mutableStateOf<app.frost.browser.engine.ClosedTab?>(null) }
    val lastClosed = tabs.closed.firstOrNull()
    var seenClosed by remember { mutableStateOf(lastClosed) }
    LaunchedEffect(lastClosed) {
        if (lastClosed != null && lastClosed !== seenClosed) { undo = lastClosed; seenClosed = lastClosed; delay(5000); undo = null }
        else if (lastClosed == null) undo = null
    }

    // ---- "this page is in English · translate" ----
    var offerTranslate by remember { mutableStateOf(false) }
    val offered = remember { mutableSetOf<String>() }
    LaunchedEffect(selected?.id, selected?.translateFrom) {
        offerTranslate = false
        val host = Urls.displayHost(selected?.url)
        if (selected?.translateFrom != null && !selected.translated && offered.add(host)) {
            delay(900); offerTranslate = true; delay(8000); offerTranslate = false
        }
    }

    // ---- first launch: straight into search, like Arc Search ----
    LaunchedEffect(Unit) {
        if (tabs.tabs.isEmpty() && incoming == null) search = SearchTarget("", true)
        else if (coldStart && incoming == null) {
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
                drawn = tab.id
                sampleTopLive()
                if (!prefs.collapseBarOnScroll) return
                when {
                    y <= 8 -> setCollapsed(false)
                    dy > 8 -> setCollapsed(true)
                    dy < -16 -> setCollapsed(false)
                }
            }

            override fun onPageStart(tab: Tab) {
                if (tab != tabs.selected) return
                setCollapsed(false)
                find = null
                reader = null
            }

            override fun onShowBar(tab: Tab) { if (tab == tabs.selected) setCollapsed(false) }

            override fun onComposited(tab: Tab) { if (tab == tabs.selected && coverWait < 1000L) drawn = tab.id }

            override fun onPagePainted(tab: Tab) {
                if (tab != tabs.selected) return
                drawn = tab.id
                sampleTopLive()
                // and once more when pictures, styles and the dark look have settled
                scope.launch { delay(1500); if (tab == tabs.selected && !showSwitcher) capture(tab) }
            }

            override fun onPageLoaded(tab: Tab) {
                if (tab != tabs.selected) return
                haptics.softTick()
                scope.launch {
                    delay(450); capture(tab)
                    // the top colour once more, for pages that settle late
                    delay(3000); if (tab == tabs.selected && !showSwitcher) capture(tab, thumbnail = false)
                }
                publishTabs()
            }
        }
        onDispose { tabs.events = null }
    }

    // ---- page gestures (pull to close, pinch to summarize) ----
    SideEffect {
        container.isAtTop = { prefs.pullToClose && tabs.selected?.fullscreen != true && (tabs.selected?.scrollY ?: 0) <= 0 }
        container.isZoomed = { tabs.selected?.zoomed == true }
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

    val isPrivate = selected?.private == true
    /** A private tab is in front and waits for its owner. */
    val locked = isPrivate && app.privateLocked
    fun unlock() { app.activity?.confirmOwner(tr("Karty prywatne")) { ok -> if (ok) { haptics.confirm(); app.privateLocked = false } } }
    fun leavePrivate() { tabs.tabs.filter { !it.private }.maxByOrNull { it.lastActive }?.let { tabs.select(it) } ?: tabs.open(Urls.HOME) }

    // ---- back ----
    val canBack = tabs.hasBack(selected)
    BackHandler(enabled = locked || immersive || pressed != null || fileAsk != null || tabs.askOf(selected) != null || pageMenu || siteInfo || sendTab || reader != null || find != null || showTour || plusMenu || showDownloads || showSettings || showLibrary || showArchive || summary != null || search != null || showSwitcher || canBack) {
        haptics.fall()
        when {
            locked && !showSwitcher && !showSettings -> leavePrivate()
            selected?.fullscreen == true -> selected.session?.exitFullScreen()
            pressed != null -> pressed = null
            fileAsk != null -> { fileAsk = null; fileAnswer?.invoke(null); fileAnswer = null }
            tabs.askOf(selected) != null -> tabs.askOf(selected)?.let { tabs.answerAsk(it, false) }
            sendTab -> sendTab = false
            siteInfo -> siteInfo = false
            pageMenu -> pageMenu = false
            reader != null -> reader = null
            showTour -> { prefs.tourDone = true; showTour = false }
            plusMenu -> plusMenu = false
            showDownloads -> showDownloads = false
            showSettings -> showSettings = false
            showLibrary -> showLibrary = false
            showArchive -> showArchive = false
            summary != null -> closeSummary()
            search != null && tabs.tabs.isNotEmpty() -> search = null
            search != null -> search = null
            showSwitcher -> if (!deckMotion.goBack()) showSwitcher = false
            find != null -> closeFind()
            canBack && selected != null -> tabs.back(selected)
        }
    }

    LaunchedEffect(isPrivate) { app.setPrivateLook(isPrivate) }
    // a window a page opened empty (to fill it in itself) is a page, not the start screen
    val onStart = selected == null || (selected.url == Urls.HOME && selected.parentId == null)

    // the last tab was closed: the start screen comes in, it does not just appear
    val noTab = selected == null
    val hadTab = remember { booleanArrayOf(false) }
    val startIn = remember(noTab) { Animatable(if (noTab && hadTab[0] && !p.reduceMotion) 0f else 1f) }
    SideEffect { if (!noTab) hadTab[0] = true }
    LaunchedEffect(startIn) { startIn.animateTo(1f, tween(480, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }

    // ---- the start screen's own things ----
    var frequent by remember { mutableStateOf<List<Favorite>>(emptyList()) }
    LaunchedEffect(onStart, isPrivate, prefs.showFrequent, app.favorites.items.size) {
        if (!onStart || isPrivate || !prefs.showFrequent) return@LaunchedEffect
        val liked = if (prefs.showFavorites) app.favorites.items.map { Urls.displayHost(it.url) }.toSet() else emptySet()
        // two full rows at most, less when favourites need the room
        frequent = app.sync.frequentSites(16).filter { Urls.displayHost(it.first) !in liked }.take(if (liked.size > 4) 4 else 8)
            .map { (url, title) -> Favorite(url, title?.ifBlank { null } ?: Urls.displayHost(url)) }
    }
    var photo by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(prefs.backdrop, prefs.backdropPhoto) {
        photo = if (prefs.backdrop == Backdrop.Photo) BackdropPhoto.load(context)?.asImageBitmap() else null
    }

    // new tab -> forget the old page's colour until we sample the new one
    LaunchedEffect(selected?.id) {
        // (or start from what this one looked like last time)
        pageTopColor = selected?.topColor; pageFootDark = selected?.footDark; pageGround = selected?.ground
        delay(120); container.repaint()
        // the second look is for pages slow to paint: the first may still see the previous one
        // (a tab the engine held on to does not always say that it is back on screen)
        delay(480); if (drawn == null && selected?.loading == false && selected.progress == 100 && selected.committedUrl != null) drawn = selected.id
        capture(tabs.selected, thumbnail = false)
        delay(1800); capture(tabs.selected, thumbnail = false)
    }

    // the strip behind the clock / wifi / battery icons takes the page's own top colour
    val pageDark = !onStart && !isPrivate && prefs.isDark(remember(selected?.url) { PopupGuard.siteOf(selected?.url ?: "") })
    // (the switcher keeps the look it was opened with until a card has covered it)
    SideEffect { if (!showSwitcher) app.overDarkPage = pageDark || isPrivate }
    val fallbackTop = when {
        isPrivate -> Color(0xFF15122B)
        p.dark -> Color(coverOf(selected))
        pageDark -> Color(0xFF131417)
        else -> Color.White
    }
    val statusColor by animateColorAsState(
        targetValue = if (isPrivate) fallbackTop else pageTopColor ?: fallbackTop,
        animationSpec = tween(320),
        label = "statusColor",
    )

    // dark or light system icons, to match what is behind them
    val view = LocalView.current
    // (the start screen and the tab switcher have their own backdrop, not the page's colour)
    val photoStart = onStart && prefs.backdrop == Backdrop.Photo && prefs.backdropPhoto > 0
    // (search and the full-screen panels lie over both edges)
    val covered = search != null || showSettings || showLibrary || showArchive || showDownloads
    val inDeck = showSwitcher && deckMotion.opening == null && !deckMotion.toStart
    val darkSurface = if (covered) p.dark || isPrivate else if (onStart || inDeck) isPrivate || p.dark || (photoStart && !inDeck) else statusColor.luminance() < 0.45f
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkSurface
        // the three buttons (or the gesture line) lie on the page's bottom edge, not on its header
        val darkFoot = if (covered || onStart || inDeck) darkSurface else pageFootDark ?: (isPrivate || p.dark || pageDark)
        WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !darkFoot
        // private tabs stay out of screenshots and the recents preview
        val secure = isPrivate && prefs.hidePrivate
        if (secure) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    // ---- see-through pages: the wallpaper (or the start screen's backdrop) shows where the page is bare ----
    val clearOn = ClearPage.supported && prefs.pageGlass > 0 && !immersive
    val onWallpaper = clearOn && prefs.behindPages == Behind.Wallpaper
    val behindBlur = with(density) { prefs.behindBlur.dp.roundToPx() }
    SideEffect { (view.context as? android.app.Activity)?.window?.let { ClearPage.window(it, onWallpaper, behindBlur) } }
    // a page that gets another ground is solid for a moment and clears up again
    val clearing = remember { Animatable(0f) }
    // until the page has been looked at, the engine's own plain cover is its ground
    val ground = pageGround ?: if (pageTopColor == null) Color(coverOf(selected)) else null
    LaunchedEffect(ground, clearOn, onStart, showSwitcher) {
        // it comes out of its card solid
        if (showSwitcher) { clearing.snapTo(0f); return@LaunchedEffect }
        if (p.reduceMotion) { clearing.snapTo(1f); return@LaunchedEffect }
        if (ground == null) clearing.snapTo(0f)
        else { if (clearing.value > 0.5f) clearing.snapTo(0f); clearing.animateTo(1f, tween(320)) }
    }
    val lens = remember { ClearPage.Lens() }
    val leavingLens = remember { ClearPage.Lens() }

    // ---- fullscreen video and games: no system bars, turned to fit, the screen stays on ----
    val wide = selected?.fullscreenWide
    DisposableEffect(selected?.fullscreen == true, wide) {
        val activity = view.context as? android.app.Activity
        val window = activity?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        if (selected?.fullscreen == true) {
            bars?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (wide != null) activity?.requestedOrientation =
                if (wide) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
        onDispose {
            bars?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // a question from the page would be invisible behind a fullscreen video: leave it first
    val question = tabs.promptOf(selected) ?: tabs.askOf(selected)
    LaunchedEffect(question) { if (question != null && selected?.fullscreen == true) selected.session?.exitFullScreen() }

    // ---- room for the bar and the keyboard ----
    // Pages learn how much of the bottom the bar covers, so chat boxes, cookie notices and other things
    // stuck to the bottom sit above it, and slide down when it is tucked away.
    val imeHeight = WindowInsets.imeAnimationTarget.getBottom(density)
    val ownKeyboard = search != null || showSettings || showSwitcher || tabs.promptOf(selected) != null
    val pageIme = if (ownKeyboard || immersive) 0 else imeHeight
    val barRoom = if (immersive || pageIme > 0) 0
    else with(density) { (p.bar + BAR_BOTTOM).roundToPx() } + WindowInsets.navigationBars.getBottom(density)
    val barGone = animateFloatAsState(if (collapsed) 1f else 0f, spring(dampingRatio = 1f, stiffness = 240f), label = "barRoom")
    LaunchedEffect(barRoom) {
        container.geckoView.setDynamicToolbarMaxHeight(barRoom)
        androidx.compose.runtime.snapshotFlow { barGone.value }.collect { t -> container.geckoView.setVerticalClipping(-(barRoom * t.coerceIn(0f, 1f)).toInt()) }
    }

    // how far the pull-to-open transition has come (0..1); drives the page -> card morph
    // (read while drawing only, so a finger on the bar moves layers and composes nothing anew)
    fun pullShare() = if (showSwitcher) 0f else ramp(pullP.value, 0f, 1f)
    val pulling by remember { androidx.compose.runtime.derivedStateOf { !showSwitcher && (grabbed || kotlin.math.abs(pullP.value) > 0.003f) } }
    val pullResting by remember { androidx.compose.runtime.derivedStateOf { pullP.value == 0f } }
    val pullLow by remember { androidx.compose.runtime.derivedStateOf { pullP.value < 0.5f } }
    val statusH = WindowInsets.statusBars.getTop(density).toFloat()
    val card = if (rootW > 0f) switcherCardRect(rootW, rootH, statusH) else null

    /**
     * Shrinks the screen (page, start screen and the strip behind the clock in one piece) into the
     * switcher's centre card: evenly, so the picture never stretches. The strip slips away on the way.
     */
    fun Modifier.intoCard(): Modifier = graphicsLayer {
        // (until the slide has started, the new page waits beside the screen)
        translationX = when (pageEnter) { PageEnter.FromRight -> size.width; PageEnter.FromLeft -> -size.width; else -> pageX.value }
        alpha = pageAlpha.value
        var sx = pageScale.value
        var sy = pageScale.value
        val pe = pullShare()
        if (pe > 0f && card != null && size.height > 0f) {
            val s = 1f + (card.width / size.width - 1f) * pe
            sx *= s
            sy *= s
            if (selected == null) alpha *= 1f - pe   // no tab, no card: the start screen just makes way
            // the page's own area travels to the card's place; the layer moves so that it does
            val from = (statusH + size.height) / 2f
            translationY = from + (card.center.y - from) * pe - size.height / 2f - statusH / 2f * s
            clip = true
            shape = InsetRound(statusH * pe, 30.dp.toPx() * pe / s)
        }
        scaleX = sx
        scaleY = sy
        // (on its way to a card the page turns solid, as the cards are)
        renderEffect = if (clearOn && !onStart) lens.of(ground, prefs.pageGlass / 100f * clearing.value * (1f - ramp(pe, 0f, 0.35f)), 6.dp.toPx()) else null
    }

    val homeFace = HomeFace(rootW.toInt(), rootH.toInt(), statusH.toInt()) { priv ->
        StartScreen(
            private = priv,
            favorites = if (prefs.showFavorites) app.favorites.items else emptyList(),
            showGreeting = prefs.showGreeting,
            frequent = if (prefs.showFrequent) frequent else emptyList(),
            backdrop = prefs.backdrop, photo = photo, settled = true,
        )
    }
    CompositionLocalProvider(LocalHomeFace provides homeFace.takeIf { rootW > 0f }) { Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { rootW = it.width.toFloat(); rootH = it.height.toFloat() }
            .then(if (clearOn) Modifier else Modifier.background(statusColor))
    ) {
        if (clearOn && !onWallpaper) StartBackdrop(isPrivate, prefs.backdrop, photo)
        // the switcher's dusk background: there from the start of a pull, the shrinking page uncovers it
        if (pulling) {
            Box(Modifier.fillMaxSize().hazeSource(pageHaze, zIndex = -1f).graphicsLayer { alpha = if (clearOn) ramp(pullShare(), 0f, 0.3f) else 1f }) { DuskBackground(selected, isPrivate) }
        }

        leaving?.let { old ->
            Box(
                Modifier.fillMaxSize().hazeSource(pageHaze, zIndex = -1f).graphicsLayer {
                    val x = when (pageEnter) { PageEnter.FromRight -> size.width; PageEnter.FromLeft -> -size.width; else -> pageX.value }
                    translationX = if (x > 0f) x - size.width else x + size.width
                    alpha = if (x == 0f) 0f else 1f
                    renderEffect = if (clearOn && !old.atHome) leavingLens.of(old.ground, prefs.pageGlass / 100f, 6.dp.toPx()) else null
                }.background(leavingColor).statusBarsPadding()
            ) { CardFace(old, plain = leavingColor) { 1f } }
        }

        // The page (and start screen) is the source the glass blurs.
        Box(
            Modifier
                .fillMaxSize()
                .hazeSource(pageHaze)
                .intoCard()
                // a page that has drawn nothing yet is still a card, not a hole
                .then(
                    if (!pulling && leaving == null) Modifier
                    else {
                        val strip = if (pulling) statusColor else if (isPrivate) fallbackTop else selected?.topColor ?: fallbackTop
                        val unpainted = drawn != selected?.id
                        Modifier.drawBehind {
                            // the page's colour belongs behind the clock only: under a painted page it would
                            // show as a coloured hairline along the card's edges
                            drawRect(strip, size = androidx.compose.ui.geometry.Size(size.width, statusH))
                            if (unpainted) drawRect(fallbackTop, topLeft = Offset(0f, statusH))
                        }
                    }
                )
        ) {
            // the page starts below the status bar, so it never hides the system icons
            AndroidView(
                factory = { container },
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (immersive) Modifier.background(Color.Black) else Modifier.statusBarsPadding())
                    .padding(bottom = with(density) { pageIme.toDp() }),
            )
            // the picture of a page just opened, until the page itself has been drawn
            cover?.takeIf { it == selected }?.let { c ->
                Box(Modifier.fillMaxSize().statusBarsPadding().graphicsLayer { alpha = coverAlpha.value }) { CardFace(c, plain = statusColor) { 1f } }
            }
            if (onStart) Box(Modifier.fillMaxSize()) { androidx.compose.runtime.key(noTab) {
                StartScreen(
                    modifier = Modifier.graphicsLayer {
                        val s = 1f + 0.07f * (1f - startIn.value)
                        scaleX = s; scaleY = s
                        // (under the switcher it is the switcher that fades)
                        alpha = if (deckMotion.toStart) 1f else startIn.value
                    },
                    settled = remember { showSwitcher && !deckMotion.toStart },
                    private = isPrivate,
                    favorites = if (prefs.showFavorites) app.favorites.items else emptyList(),
                    showGreeting = prefs.showGreeting,
                    frequent = if (prefs.showFrequent) frequent else emptyList(),
                    backdrop = prefs.backdrop,
                    photo = photo,
                    onOpenFavorite = { fav ->
                        val t = tabs.selected
                        if (t != null) tabs.load(t, fav.url, typedByUser = true) else tabs.open(fav.url, typedByUser = true)
                    },
                    onRemoveFavorite = { app.favorites.remove(it) },
                )
            } }

            // status bar strip in the page's own colour (changes live as you scroll)
            if (!onStart && !immersive) {
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .windowInsetsTopHeight(WindowInsets.statusBars)
                        .background(statusColor)
                        // a tap by the clock takes the page back to its top
                        .combinedClickableNoRipple { selected?.session?.panZoomController?.scrollToTop(); haptics.tick() }
                )
            }
        }

        // ---- pull-to-open preview: title, neighbour cards, the bow string, the chrome ----
        if (pulling && card != null) {
            PullPreview(
                tabs = tabs.tabs.filter { it.private == isPrivate },
                selected = selected,
                card = card,
                pageTop = statusH,
                progress = { pullShare() },
                armed = pullArmed,
                private = isPrivate,
                lift = { pullLift(pullP.value) },
                haze = pageHaze,
            )
        }

        if (immersive) {
            if (locked && !inPip) PrivateLock(onUnlock = { unlock() }, onLeave = { leavePrivate() })
            return@Box
        }

        PullToReloadIndicator(pull, pageHaze, Modifier.align(Alignment.TopCenter))
        PinchIndicator(pinch, pageHaze, Modifier.align(Alignment.Center))

        // the same goes for a page that is dark by itself, as far as the bar is concerned
        // (pulled up, it leaves the page and belongs to the switcher)
        val day = rememberPalette(prefs)
        val night = remember(day) { day.night() }
        val barDark = isPrivate || pageDark || (!onStart && pageFootDark == true && (showSwitcher || pullLow))
        val barLook = if (barDark) night else if (showSwitcher) day else p
        if (find == null && !inDeck) CompositionLocalProvider(LocalPalette provides barLook) {
            BottomBar(
                tab = selected,
                canBack = canBack,
                collapsed = collapsed && search == null && pullResting,
                haze = pageHaze,
                onBack = { selected?.let { tabs.back(it) } },
                onAddress = {
                    val url = selected?.url
                    val initial = Urls.searchQuery(url) ?: url?.takeIf { it != Urls.HOME } ?: ""
                    val onPage = selected != null && url != null && url != Urls.HOME
                    if (onPage) scope.launch { bookmarked = app.sync.isBookmarked(url) }
                    search = SearchTarget(initial, newTab = selected == null, withActions = onPage)
                },
                onAddressLongPress = {
                    selected?.url?.let { copyText(context, it) }
                },
                onNewTab = { search = SearchTarget("", true, private = selected?.private == true) },
                swipeEnabled = prefs.swipeBarForTabs,
                onSwipeTab = { dir ->
                    val i = tabs.tabs.indexOf(selected)
                    val next = tabs.tabs.getOrNull(i + dir)
                    if (next != null) {
                        if (!grabbed) capture(selected, sharp = true)
                        if (!p.reduceMotion) {
                            leaving = selected; leavingColor = statusColor
                            pageEnter = if (dir > 0) PageEnter.FromRight else PageEnter.FromLeft
                        }
                        // its last picture slides in, the live page takes over once it is drawn
                        startOpening(next); finishOpening(next)
                    } else haptics.error()
                },
                onPullDrag = { onPullDrag(it) },
                onPullEnd = { onPullEnd() },
                onGrab = { onGrab(it) },
                onExpand = { setCollapsed(false) },
                onHide = { setCollapsed(true) },
                onReload = { selected?.let { if (it.loading && it.progress < 100) it.session?.stop() else tabs.reload(it) } },
                pullUp = { if (showSwitcher) 0f else pullLift(pullP.value) },
                // a card is opening: the bar stretches out of the switcher's link pill
                pullShrink = { if (showSwitcher) 1f - deckMotion.openT.value.coerceIn(0f, 1f) else ramp(pullP.value, 0f, 0.7f) },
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
                plusReveal = { plusReveal.value.coerceAtLeast(0f) },
                pullArmed = pullArmed,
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
                modifier = Modifier.zIndex(if (showSwitcher) 1f else 0f).align(Alignment.BottomCenter),
            )
        }

        // ---- the quick menu cranked out of the "+" ----
        val plusOut by remember { androidx.compose.runtime.derivedStateOf { plusReveal.value > 0.001f } }
        if (plusMenu || plusOut) {
            // the page steps back as far as the menu has come out
            Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = (if (p.dark) 0.42f else 0.24f) * plusReveal.value.coerceIn(0f, 1f))) })
            if (plusMenu) Box(Modifier.fillMaxSize().combinedClickableNoRipple { haptics.fall(); plusMenu = false })
            val t = selected
            val onPage = t != null && t.url != Urls.HOME && t.url.startsWith("http")
            fun go(block: () -> Unit): () -> Unit = { plusMenu = false; block() }
            PlusMenu(
                items = plusMenuItems(
                    downloadsRunning = app.downloads.items.count { it.state == DownloadState.Running },
                    onPage = onPage,
                    liked = app.favorites.isFavorite(t?.url),
                    onDownloads = go { showDownloads = true },
                    onLibrary = go { librarySection = 0; showLibrary = true },
                    onHistory = go { librarySection = 2; showLibrary = true },
                    onArchive = go {
                        if (t != null) {
                            haptics.dismiss()
                            tabs.archiveTab(t)
                        }
                    },
                    onLike = {
                        if (t != null) {
                            val now = app.favorites.toggle(t.url, t.title)
                            if (now) haptics.confirm() else haptics.dismiss()
                        }
                    },
                    onPageMenu = go { haptics.rise(); scope.launch { bookmarked = t != null && app.sync.isBookmarked(t.url) }; pageMenu = true },
                    onSettings = go { showSettings = true },
                ),
                reveal = { plusReveal.value },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = BAR_SIDE, bottom = p.aboveBar),
            )
        }

        // ---- find in page ----
        find?.let { q ->
            FindBar(
                q, findAt.first, findAt.second,
                onQuery = { findText(it) }, onNext = { findText(q) }, onPrevious = { findText(q, backwards = true) }, onClose = { closeFind() },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        // ---- translate / tabs that arrived ----
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = p.aboveBar),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val rise = chipIn(p)
            val fall = chipOut(p)
            AnimatedVisibility(arrived.isNotEmpty() && search == null, enter = rise, exit = fall) {
                val first = remember { arrived.first() }
                ActionChip(tr("Z %s: %s", first.from ?: "Zen", first.title.ifBlank { hostOrUrl(first.url) }), tr("Otwórz"), Icons.AutoMirrored.Rounded.ArrowForward) {
                    pageEnter = PageEnter.Pop
                    arrived.forEachIndexed { i, t -> tabs.open(t.url, select = i == 0) }
                    arrived = emptyList()
                }
            }
            AnimatedVisibility((offerTranslate || selected?.translating == true) && search == null, enter = rise, exit = fall) {
                val lang = remember { java.util.Locale.forLanguageTag(selected?.translateFrom ?: "en").getDisplayLanguage(java.util.Locale.forLanguageTag(prefs.language.code)) }
                ActionChip(
                    if (selected?.translating == true) tr("Tłumaczę…") else tr("Język strony: %s", lang), tr("Przetłumacz"), Icons.Rounded.Translate,
                ) { offerTranslate = false; selected?.let { if (!it.translating) tabs.translate(it) } }
            }
        }

        // what the pop-up guard just stopped, with a way to let it through
        val blockedNow = app.popupGuard.blocked?.takeIf { it.tabId == selected?.id && !showSwitcher && search == null }
        var shownBlocked by remember { mutableStateOf<PopupGuard.Blocked?>(null) }
        if (blockedNow != null) shownBlocked = blockedNow
        LaunchedEffect(blockedNow) {
            if (blockedNow != null) { kotlinx.coroutines.delay(7000); if (app.popupGuard.blocked === blockedNow) app.popupGuard.dismiss() }
        }
        AnimatedVisibility(
            visible = blockedNow != null,
            enter = chipIn(p),
            exit = chipOut(p),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = p.aboveBar),
        ) {
            shownBlocked?.let { b ->
                BlockedChip(
                    b,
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

        PopHost(saveLogin) { (login, answer) -> SavePasswordSheet(login) { answer(it); saveLogin = null } }
        PopHost(pickLogin) { (logins, answer) -> PickLoginSheet(logins) { answer(it); pickLogin = null } }

        // dialogs the page asked for (<select>, alert, date picker…), only for the tab in front
        val pagePrompt = tabs.promptOf(selected)
        BackHandler(enabled = pagePrompt != null) { pagePrompt?.let { tabs.answerPrompt(it, it.prompt.dismiss()) } }
        // the last one is still drawn while it goes away, but only the live one may answer
        PopHost(pagePrompt) { pp ->
            val touched = remember { container.touched() }
            PagePromptHost(pp, tabs.tabs.firstOrNull { it.id == pp.tabId }?.url, touched) { response ->
                if (tabs.promptOf(selected) === pp) tabs.answerPrompt(pp, response)
            }
        }

        // ---- cards about the page ----
        val current = selected
        PopHost(current.takeIf { pageMenu }) { t ->
            fun go(block: () -> Unit): () -> Unit = { pageMenu = false; block() }
            PageMenuCard(
                t, bookmarked, dark = prefs.isDark(PopupGuard.siteOf(t.url)), canSend = app.sync.account is AccountState.SignedIn && !t.private,
                actions = PageMenuActions(
                    dark = { PopupGuard.siteOf(t.url)?.let { site -> prefs.flipDark(site); app.pages.refreshLooks(); haptics.confirm() } },
                    forward = go { tabs.goForward(t) },
                    share = go { shareText(context, t.url, t.title) },
                    find = go { find = "" }, reader = go { openReader(false) }, listen = go { openReader(true) },
                    summarize = go { summarize() }, translate = go { tabs.translate(t) },
                    bookmark = { scope.launch { bookmarked = app.sync.toggleBookmark(t.url, t.title); if (bookmarked) haptics.confirm() else haptics.dismiss() } },
                    desktop = go { haptics.confirm(); tabs.setDesktop(t, !t.desktop) },
                    print = go { t.session?.printPageContent() },
                    homeScreen = go { if (!pinToHomeScreen(context, app, t)) haptics.error() },
                    send = go { sendTab = true }, site = go { siteInfo = true },
                ),
            ) { pageMenu = false }
        }
        PopHost(current.takeIf { siteInfo }) { t -> SiteCard(t, app) { siteInfo = false } }
        PopHost(current.takeIf { sendTab }) { t ->
            SendTabCard(app.sync, onPick = { target ->
                sendTab = false
                scope.launch {
                    val ok = app.sync.sendTab(target, t.url, t.title)
                    if (ok) haptics.magic() else haptics.error()
                    Toast.makeText(context, if (ok) tr("Wysłano do: %s", target.name) else tr("Nie udało się wysłać"), Toast.LENGTH_SHORT).show()
                }
            }) { sendTab = false }
        }
        PopHost(pressed) { e ->
            LongPressCard(
                e, remember { container.touched() },
                onOpen = { url, background, private ->
                    val from = tabs.selected
                    val opened = tabs.open(url, select = !background, private = private || from?.private == true)
                    if (opened.private == (from?.private == true)) opened.parentId = from?.id
                    if (background) haptics.confirm() else haptics.newTab()
                },
                onDownload = { url -> app.downloads.fetch(url, tabs.selected?.private == true, tabs.selected?.url) },
            ) { pressed = null }
        }
        PopHost(fileAsk) { req ->
            FileSourceCard(
                req,
                onCamera = { video -> fileAsk = null; openCamera(video) },
                onGallery = { fileAsk = null; openPicker(req, anyFile = false) },
                onFiles = { fileAsk = null; openPicker(req, anyFile = true) },
            ) { fileAsk = null; fileAnswer?.invoke(null); fileAnswer = null }
        }
        PopHost(tabs.askOf(selected)) { ask -> SiteAskCard(ask) { yes -> tabs.answerAsk(ask, yes) } }

        AnimatedVisibility(
            visible = reader != null,
            enter = sheetIn(p),
            exit = sheetOut(p),
        ) {
            var last by remember { mutableStateOf(reader) }
            if (reader != null) last = reader
            last?.let { ReaderSheet(it, selected?.url.orEmpty(), prefs, readerAloud) { reader = null } }
        }

        // the same card from the first word of the summary to the last
        PopHost(summary, id = { Unit }) {
            SummarySheet(state = it, title = summaryTitle, onOpenSettings = { showSettings = true }, onDismiss = { closeSummary() })
        }

        if (locked) PrivateLock(onUnlock = { unlock() }, onLeave = { leavePrivate() })

        if (showSwitcher || !leftByCard) AnimatedVisibility(
            visible = showSwitcher,
            // after a pull the preview already looks like the switcher, so it just takes over
            enter = if (switcherFromBar) EnterTransition.None
            else fadeIn(Motion.snappy(p)) + scaleIn(Motion.bouncy(p), initialScale = 1.12f),
            exit = fadeOut(Motion.snappy(p)),
        ) {
            TabSwitcher(
                allTabs = if (app.privateLocked) tabs.tabs.filter { !it.private } else tabs.tabs,
                selected = selected,
                archiveCount = tabs.archive.size,
                motion = deckMotion,
                haze = pageHaze,
                statusColor = { statusColor },
                onSelect = { finishOpening(it) },
                onClose = { tabs.close(it); leaveEmptyDeck() },
                onNew = { priv -> showSwitcher = false; search = SearchTarget("", true, private = priv) },
                onArchive = { showArchive = true },
                onCloseAll = { priv -> tabs.tabs.filter { it.private == priv }.forEach { tabs.close(it) }; leaveEmptyDeck() },
                onLibrary = { showLibrary = true },
                onSettings = { showSettings = true },
                onPreview = { startOpening(it) },
                dropFromPx = if (switcherFromBar) switcherDrop else 0f,
            )
        }

        AnimatedVisibility(
            visible = showSwitcher && app.privateLocked && tabs.tabs.any { it.private },
            enter = chipIn(p),
            exit = chipOut(p),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = p.aboveBar),
        ) { ActionChip(tr("Karty prywatne są zablokowane"), tr("Odblokuj"), Icons.Rounded.LockOpen) { unlock() } }

        // over the switcher too: that is where most tabs are closed
        val undoLift by androidx.compose.animation.core.animateDpAsState(if (showSwitcher && !deckMotion.toStart) 64.dp else 0.dp, Motion.snappy(p), label = "undoLift")
        AnimatedVisibility(
            visible = undo != null && search == null,
            enter = chipIn(p),
            exit = chipOut(p),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = p.aboveBar + undoLift.coerceAtLeast(0.dp)),
        ) {
            ActionChip(tr("Zamknięto kartę"), tr("Cofnij")) {
                val item = undo
                undo = null
                if (tabs.reopen(item) != null) { pageEnter = PageEnter.Pop; showSwitcher = false }
            }
        }

        PopHost(Unit.takeIf { showArchive }) {
            ArchiveSheet(
                items = tabs.archive,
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
                QuickAction(Icons.Rounded.Tune, tr("Narzędzia"), onClick = act { scope.launch { bookmarked = app.sync.isBookmarked(tab.url) }; pageMenu = true }),
                QuickAction(Icons.Rounded.ContentCopy, tr("Kopiuj"), onClick = act { copyText(context, tab.url) }),
                QuickAction(Icons.Rounded.Share, tr("Udostępnij"), onClick = act { shareText(context, tab.url, tab.title) }),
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
                openTabs = { q, priv ->
                    tabs.tabs.filter { it.private == priv && !(priv && app.privateLocked) && it != tab && it.url.startsWith("http") && (it.title.contains(q, true) || it.url.contains(q, true)) }
                        .take(2).map { it.id to it.title.ifBlank { hostOrUrl(it.url) } }
                },
                onOpenTab = { id -> tabs.tabs.firstOrNull { it.id == id }?.let { pageEnter = PageEnter.Pop; tabs.select(it); showSwitcher = false } },
                onSubmit = { text, priv -> submitSearch(target.value, text, priv) },
                onDismiss = { search = null },
                actions = actions,
                private = target.value.private || (!target.value.newTab && tab?.private == true),
                barLabel = if (target.value.newTab) "" else barLabel(tab),
                barUrl = if (target.value.newTab) null else tab?.url,
                resting = { barLabel(tabs.selected) to tabs.selected?.url },
                barSecure = tab?.secure != false,
                barBack = canBack && !target.value.newTab,
            )
        }

        AnimatedVisibility(
            visible = showLibrary,
            enter = sheetIn(p),
            exit = sheetOut(p),
        ) {
            LibrarySheet(
                initialSection = librarySection,
                sync = app.sync,
                onOpen = { openUrl(it) },
                onSignIn = { signIn() },
                onDismiss = { showLibrary = false },
            )
        }

        AnimatedVisibility(
            visible = showDownloads,
            enter = sheetIn(p),
            exit = sheetOut(p),
        ) {
            DownloadsSheet(downloads = app.downloads) { showDownloads = false }
        }

        AnimatedVisibility(
            visible = showSettings,
            enter = sheetIn(p),
            exit = sheetOut(p),
        ) {
            SettingsSheet(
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
        }
    } }
}

/** Not a single painted pixel: all black, or still the engine's [cover]. */
private fun blank(bmp: Bitmap, cover: Int): Boolean {
    val stepX = maxOf(1, bmp.width / 24); val stepY = maxOf(1, bmp.height / 60)
    var black = true; var covered = true
    for (y in 0 until bmp.height step stepY) for (x in 0 until bmp.width step stepX) {
        val c = bmp.getPixel(x, y)
        if (c and 0xFFFFFF != 0) black = false
        // (a pixel may come back a shade off)
        if ((0..16 step 8).any { abs(((c shr it) and 0xFF) - ((cover shr it) and 0xFF)) > 2 }) covered = false
        if (!black && !covered) return false
    }
    return true
}

/** A handful of a picture's pixels, enough to tell its colours. */
private fun Bitmap.sample(): Bitmap = if (width <= 32) this else Bitmap.createScaledBitmap(this, 24, (24f * height / width).toInt().coerceAtLeast(8), false)

/** Is the page dark along its bottom edge (behind the system's buttons)? */
private fun footDark(bmp: Bitmap): Boolean {
    val y = (bmp.height - 2).coerceAtLeast(0)
    val dark = (1..5).count { i -> Color(bmp.getPixel((bmp.width * i / 6).coerceIn(0, bmp.width - 1), y)).luminance() < 0.45f }
    return dark >= 3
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

/** Stands in front of private tabs until the owner shows up. */
@Composable
private fun PrivateLock(onUnlock: () -> Unit, onLeave: () -> Unit) {
    val p = palette().asDark()
    LaunchedEffect(Unit) { onUnlock() }
    Box(Modifier.fillMaxSize().background(Color(0xFF0D0B1E)).combinedClickableNoRipple { }, contentAlignment = Alignment.Center) {
        Aurora(auroraColors(p, true), intensity = 0.8f)
        Column(Modifier.padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(FrostIcons.Incognito, null, Modifier.size(48.dp), tint = Color.White)
            Text(tr("Karty prywatne są zablokowane"), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides p) {
                PrimaryButton(tr("Odblokuj"), onUnlock)
                Text(tr("Wróć do zwykłych kart"), color = Color.White.copy(alpha = 0.8f), fontSize = 15.sp, modifier = Modifier.bouncyClick(onClick = onLeave).padding(12.dp))
            }
        }
    }
}
