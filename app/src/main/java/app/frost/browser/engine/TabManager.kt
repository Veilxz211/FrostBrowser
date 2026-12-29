package app.frost.browser.engine

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.frost.browser.util.Prefs
import app.frost.browser.util.Urls
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.Autocomplete
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission

class Tab(val id: String, url: String, title: String, lastActive: Long, val private: Boolean = false) {
    var url by mutableStateOf(url)
    var title by mutableStateOf(title)
    var progress by mutableIntStateOf(100)
    var loading by mutableStateOf(false)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var secure by mutableStateOf(true)
    var thumbnail by mutableStateOf<ImageBitmap?>(null)
    /** Colour along the page's top edge and whether its bottom is dark, as last seen: known before the page is back on screen. */
    var topColor: androidx.compose.ui.graphics.Color? = null
    var footDark: Boolean? = null
    /** The colour most of the page is painted on; see-through pages let it go. */
    var ground: androidx.compose.ui.graphics.Color? = null
    /** Nothing but the start screen. */
    val atHome get() = url == Urls.HOME && parentId == null
    /** The engine holds the page, so it shows at once (otherwise it is loaded again). */
    val alive get() = session != null
    var lastActive by mutableLongStateOf(lastActive)
    /** The address the engine actually shows (url may run ahead of it while a typed load starts). */
    var committedUrl: String? = null
    /** Showing the desktop version of sites. */
    var desktop by mutableStateOf(false)

    /** Bumped when the tab gets a fresh engine session (after a crash), so the view re-attaches. */
    var sessionGen by mutableIntStateOf(0)

    /** Last vertical scroll offset reported by Gecko (px). */
    var scrollY = 0

    /** When the current page finished loading (0 while loading), for the redirect guard. */
    var loadedAt = 0L

    /** The page fills the whole screen (a video, a game, a presentation). */
    var fullscreen by mutableStateOf(false)
    /** The fullscreen content is wider than tall: turn the phone. Null = unknown. */
    var fullscreenWide by mutableStateOf<Boolean?>(null)

    /** A page is making sound here. */
    var playing by mutableStateOf(false)

    /** The tab that opened this one (target=_blank, window.open); it gets the screen back on close. */
    var parentId: String? = null

    /** What the engine knows about the connection (certificate, host), for the site panel. */
    var security by mutableStateOf<GeckoSession.ProgressDelegate.SecurityInformation?>(null)
    /** Permissions the engine has on record for this page, tracking protection exception included. */
    var permissions by mutableStateOf<List<ContentPermission>>(emptyList())
    /** Trackers and ads the engine stopped on this page. */
    var trackersBlocked by mutableIntStateOf(0)

    /** Web app manifest of the page, if it has one (name, icon and start address for the home screen). */
    var manifest: JSONObject? = null

    /** Language of the page when the engine can translate it to the user's; null = nothing to offer. */
    var translateFrom by mutableStateOf<String?>(null)
    var translated by mutableStateOf(false)
    var translating by mutableStateOf(false)

    /** The page is zoomed in: pinching means zooming out, not a gesture of ours. */
    var zoomed = false
    internal var baseZoom = 0f

    /** Back/forward history, scroll and form contents, so the tab survives a restart. */
    internal var state: GeckoSession.SessionState? = null
    internal var stateUrl: String? = null
    internal var stateDirty = false
    /** Recent crashes of the page's process: a page that keeps crashing is not reloaded for ever. */
    internal val crashes = ArrayDeque<Long>()

    internal var session: GeckoSession? = null
}

/** A tab closed a moment ago, for "undo". */
class ClosedTab internal constructor(
    val url: String, val title: String, val index: Int, val private: Boolean, val desktop: Boolean,
    internal val state: GeckoSession.SessionState?,
)

/** A page wants to use something that needs a yes from the user. */
class SiteAsk(val tabId: String, val site: String, val kind: Kind, internal val answer: (Boolean) -> Unit) {
    enum class Kind { Location, Notifications, Camera, Microphone, CameraAndMicrophone, StorageAccess, LocalNetwork, Vr }
    internal var answered = false
}

/** What is under a long press. */
data class PressedElement(val link: String?, val image: String?, val video: String?, val text: String?)

data class ArchivedTab(val url: String, val title: String, val archivedAt: Long)

/** UI hooks the browser screen listens to. */
interface TabEvents {
    fun onScroll(tab: Tab, dy: Int, y: Int) {}
    fun onPageStart(tab: Tab) {}
    fun onPageLoaded(tab: Tab) {}
    /** The page has drawn something for the first time. */
    fun onPagePainted(tab: Tab) {}
    /** The engine put the page on the screen (again). */
    fun onComposited(tab: Tab) {}
    /** The page scrolled somewhere the bar should be visible again. */
    fun onShowBar(tab: Tab) {}
}

class TabManager(
    private val context: Context,
    private val runtime: GeckoRuntime,
    private val prefs: Prefs,
) {
    val tabs = mutableStateListOf<Tab>()
    val archive = mutableStateListOf<ArchivedTab>()
    var selected by mutableStateOf<Tab?>(null)
        private set

    var events: TabEvents? = null

    // Hooks wired up by BrowserApp (sync / history / sign-in).
    var onSessionCreated: (GeckoSession) -> Unit = {}
    var onVisit: (url: String, typed: Boolean) -> Unit = { _, _ -> }
    var onTitle: (url: String, title: String) -> Unit = { _, _ -> }
    var isVisited: suspend (List<String>) -> List<Boolean> = { urls -> urls.map { false } }

    /** A page wants files (<input type="file">): show a picker, answer with file:// Uris (null/empty = cancelled). */
    var onFileRequest: (request: FileRequest, answer: (List<android.net.Uri>?) -> Unit) -> Unit = { _, a -> a(null) }

    class FileRequest(val accept: List<String>, val multiple: Boolean, val capture: Boolean, val folder: Boolean = false)

    /** Android's own permission dialog (camera, location…): the screen shows it. */
    var onAndroidPermissions: (permissions: Array<String>, answer: (Map<String, Boolean>) -> Unit) -> Unit = { _, a -> a(emptyMap()) }

    /** Long press on a link, an image or a video. */
    var onLongPress: (Tab, PressedElement) -> Unit = { _, _ -> }

    /** Media controls and playback in the background (set by BrowserApp). */
    var media: Media? = null

    /** A link went to an installed app instead of loading here. */
    var onOpenedInApp: (Tab) -> Unit = {}

    /** Pop-up and redirect blocker (set by BrowserApp). */
    var popupGuard: PopupGuard? = null

    /** A response the page can't show (a file): hand it to the downloader. */
    var onDownload: (org.mozilla.geckoview.WebResponse, private: Boolean) -> Unit = { _, _ -> }

    /** Ask the user whether to save a password; call back with their answer. */
    var onLoginSaveRequest: (login: Autocomplete.LoginEntry, answer: (Boolean) -> Unit) -> Unit = { _, a -> a(false) }

    /** Let the user pick one of several saved logins; null = none. */
    var onLoginSelectRequest: (logins: List<Autocomplete.LoginEntry>, answer: (Int?) -> Unit) -> Unit = { _, a -> a(null) }

    /**
     * A page dialog waiting for an answer: a <select> list, alert/confirm/prompt, a date or colour
     * picker, "leave this page?", an HTTP login or a share request. The UI shows it while its tab
     * is in front and answers through [answerPrompt]. Without this Gecko gets no answer and the
     * page silently gives up (dropdowns never open).
     */
    class PagePrompt(val tabId: String, val prompt: GeckoSession.PromptDelegate.BasePrompt) {
        internal val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        internal var answered = false
    }

    private val pagePrompts = mutableStateListOf<PagePrompt>()

    /** The dialog the given tab is waiting on. */
    fun promptOf(tab: Tab?): PagePrompt? = tab?.let { t -> pagePrompts.firstOrNull { it.tabId == t.id } }

    fun answerPrompt(pp: PagePrompt, response: GeckoSession.PromptDelegate.PromptResponse) {
        pagePrompts.remove(pp)
        if (!pp.answered) { pp.answered = true; pp.result.complete(response) }
    }

    private fun ask(tab: Tab, prompt: GeckoSession.PromptDelegate.BasePrompt): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        // one at a time per tab: a newer dialog replaces an unanswered older one
        promptOf(tab)?.let { old -> answerPrompt(old, old.prompt.dismiss()) }
        val pp = PagePrompt(tab.id, prompt)
        // the page can take its own dialog back (e.g. a <select> removed by script)
        prompt.delegate = object : GeckoSession.PromptDelegate.PromptInstanceDelegate {
            override fun onPromptDismiss(p: GeckoSession.PromptDelegate.BasePrompt) {
                pagePrompts.remove(pp)
            }
        }
        pagePrompts.add(pp)
        return pp.result
    }

    // ---- questions about camera, location, notifications… ----

    private val siteAsks = mutableStateListOf<SiteAsk>()

    fun askOf(tab: Tab?): SiteAsk? = tab?.let { t -> siteAsks.firstOrNull { it.tabId == t.id } }

    fun answerAsk(a: SiteAsk, yes: Boolean) {
        siteAsks.remove(a)
        if (!a.answered) { a.answered = true; a.answer(yes) }
    }

    private fun askSite(tab: Tab, uri: String?, kind: SiteAsk.Kind, answer: (Boolean) -> Unit) {
        siteAsks.add(SiteAsk(tab.id, Urls.displayHost(uri).ifEmpty { Urls.displayHost(tab.url) }, kind, answer))
    }

    /** Questions of a tab that is gone or moved to another page are answered "no". */
    private fun dropQuestions(tab: Tab, prompts: Boolean) {
        siteAsks.filter { it.tabId == tab.id }.forEach { answerAsk(it, false) }
        if (prompts) promptOf(tab)?.let { answerPrompt(it, it.prompt.dismiss()) }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** URLs the user typed or picked, so history records them as "typed" visits. */
    private val typed = mutableSetOf<String>()

    /** Tabs closed in this run, newest first. Private ones are kept in memory only. */
    val closed = mutableStateListOf<ClosedTab>()

    private val states = SessionStates(context)

    /** A new picture of the page for its card; a private one never leaves memory. */
    fun picture(tab: Tab, picture: ImageBitmap) {
        tab.thumbnail = picture
        if (!tab.private && tab in tabs) states.writePicture(tab.id, picture.asAndroidBitmap())
    }

    /** Addresses typed without a scheme: https is a guess there, so http may be tried when it fails. */
    private val guessedHttps = mutableSetOf<String>()
    fun mayFallBackToHttp(url: String) { if (url.startsWith("https://")) guessedHttps += url.trimEnd('/') }

    init {
        restore()
        archiveStale()
    }

    // ---- public API -------------------------------------------------------

    fun open(url: String, select: Boolean = true, typedByUser: Boolean = false, private: Boolean = false): Tab {
        if (typedByUser && !private) typed += url
        val tab = Tab(UUID.randomUUID().toString(), url, "", System.currentTimeMillis(), private)
        val index = selected?.let { tabs.indexOf(it) + 1 } ?: tabs.size
        tabs.add(index.coerceIn(0, tabs.size), tab)
        ensureSession(tab) // a new session loads tab.url itself
        if (select) select(tab)
        persist()
        return tab
    }

    fun load(tab: Tab, url: String, typedByUser: Boolean = false) {
        if (typedByUser && !tab.private) typed += url
        tab.url = url
        tab.parentId = tab.parentId.takeIf { url != Urls.HOME }
        val existing = tab.session
        if (existing != null) existing.loadUri(url) else ensureSession(tab)
        persist()
    }

    fun select(tab: Tab?) {
        val before = selected
        selected = tab
        if (before !== tab) {
            // pages in the background stop drawing and give their memory up first
            before?.session?.let { s ->
                s.setFocused(false); s.setActive(false)
                s.setPriorityHint(GeckoSession.PRIORITY_DEFAULT)
            }
            if (before?.fullscreen == true) before.session?.exitFullScreen()
        }
        tab?.let {
            it.lastActive = System.currentTimeMillis()
            ensureSession(it).setPriorityHint(GeckoSession.PRIORITY_HIGH)
        }
        prefs.selectedTabId = tab?.id
    }

    /** Closes a tab; with [undo] it can be brought back with [reopen]. */
    fun close(tab: Tab, undo: Boolean = true) {
        val i = tabs.indexOf(tab)
        if (i < 0) return
        if (undo && tab.url != Urls.HOME) {
            closed.add(0, ClosedTab(tab.url, tab.title, i, tab.private, tab.desktop, tab.state.takeIf { tab.stateUrl == tab.url }))
            while (closed.size > 20) closed.removeAt(closed.lastIndex)
        }
        dropQuestions(tab, prompts = true)
        media?.closed(tab)
        tab.session?.close()
        tab.session = null
        tabs.removeAt(i)
        states.delete(tab.id)
        if (selected == tab) {
            val parent = tab.parentId?.let { id -> tabs.firstOrNull { it.id == id } }
            select(parent ?: tabs.getOrNull(i) ?: tabs.getOrNull(i - 1))
        }
        // the last private tab is gone: so is every trace of them
        if (tab.private && tabs.none { it.private }) closed.removeAll { it.private }
        persist()
    }

    /** Brings back the tab closed last, with its history. */
    fun reopen(item: ClosedTab? = closed.firstOrNull()): Tab? {
        if (item == null || !closed.remove(item)) return null
        val tab = Tab(UUID.randomUUID().toString(), item.url, item.title, System.currentTimeMillis(), item.private)
        tab.desktop = item.desktop
        tab.state = item.state
        tab.stateUrl = item.url
        tab.stateDirty = true
        tabs.add(item.index.coerceIn(0, tabs.size), tab)
        select(tab)
        persist()
        return tab
    }

    fun closeAll() = tabs.toList().forEach { close(it) }

    fun archiveTab(tab: Tab) {
        if (tab.url != Urls.HOME && !tab.private) archive.add(0, ArchivedTab(tab.url, tab.title, System.currentTimeMillis()))
        close(tab, undo = false)
    }

    fun restoreFromArchive(item: ArchivedTab) {
        archive.remove(item)
        open(item.url)
    }

    fun move(from: Int, to: Int) {
        if (from !in tabs.indices || to !in tabs.indices) return
        tabs.add(to, tabs.removeAt(from))
        persist()
    }

    /** Same page in a new tab right next to this one. */
    fun duplicate(tab: Tab): Tab = open(tab.url, private = tab.private).also { it.title = tab.title }

    /** Switches between the mobile and desktop version of sites for this tab and reloads. */
    fun setDesktop(tab: Tab, on: Boolean) {
        tab.desktop = on
        tab.session?.let { s ->
            s.settings.userAgentMode = if (on) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            s.settings.viewportMode = if (on) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
            s.reload()
        }
    }

    fun goBack(tab: Tab) = tab.session?.goBack()
    fun goForward(tab: Tab) = tab.session?.goForward()
    fun reload(tab: Tab) = tab.session?.reload()
    fun stop(tab: Tab) = tab.session?.stop()

    /**
     * Back: the page's own history first; then a tab opened by another page closes and gives the
     * screen back to it. False = nothing to go back to.
     */
    fun back(tab: Tab): Boolean {
        if (tab.canGoBack) { tab.session?.goBack(); return true }
        if (tab.parentId != null && tabs.any { it.id == tab.parentId }) { close(tab); return true }
        return false
    }

    fun hasBack(tab: Tab?): Boolean = tab != null && (tab.canGoBack || (tab.parentId != null && tabs.any { it.id == tab.parentId }))

    /** Session for a tab, opened lazily so restored tabs cost nothing until used. */
    fun ensureSession(tab: Tab): GeckoSession {
        tab.session?.let { return it }
        if (prefs.desktopByDefault) tab.desktop = true
        val s = newSession(tab.private, tab.desktop)
        attachDelegates(tab, s)
        s.open(runtime)
        onSessionCreated(s)
        tab.session = s
        if (tab.state == null && !tab.private) states.read(tab.id)?.let { (url, st) -> tab.state = st; tab.stateUrl = url }
        val state = tab.state?.takeIf { tab.stateUrl == tab.url }
        when {
            tab.url == Urls.HOME -> Unit
            state != null -> s.restoreState(state)
            else -> s.loadUri(tab.url)
        }
        return s
    }

    fun sessionOf(tab: Tab): GeckoSession = ensureSession(tab)

    /** Private sessions keep no history, cookies or cache once the last one closes. */
    private fun newSession(private: Boolean, desktop: Boolean = false) =
        GeckoSession(
            GeckoSessionSettings.Builder()
                .usePrivateMode(private)
                .userAgentMode(if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                .viewportMode(if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
                .build()
        )

    private fun recover(tab: Tab, dead: GeckoSession, crashed: Boolean) {
        if (tab.session !== dead) return
        runCatching { dead.close() }
        tab.session = null
        tab.loading = false
        tab.progress = 100
        tab.fullscreen = false
        tab.playing = false
        media?.closed(tab)
        dropQuestions(tab, prompts = true)
        val now = System.currentTimeMillis()
        if (crashed) {
            tab.crashes.addLast(now)
            while (tab.crashes.isNotEmpty() && now - tab.crashes.first() > 60_000) tab.crashes.removeFirst()
            // a page that takes its process down again and again: drop its state, then stop at the start screen
            if (tab.crashes.size >= 2) { tab.state = null; states.delete(tab.id) }
            if (tab.crashes.size >= 4) { tab.crashes.clear(); tab.url = Urls.HOME }
        }
        tab.sessionGen++
        if (tab == selected) ensureSession(tab)
    }

    /** Opens the browser window a page or a service worker asks for (a tapped web notification). */
    fun openForWorker(url: String): GeckoSession {
        val tab = Tab(UUID.randomUUID().toString(), url, "", System.currentTimeMillis())
        val s = newSession(false)
        attachDelegates(tab, s)
        tab.session = s // Gecko opens it for us
        onSessionCreated(s)
        tabs.add(tab)
        select(tab)
        persist()
        return s
    }

    fun tabOf(session: GeckoSession?): Tab? = session?.let { s -> tabs.firstOrNull { it.session === s } }

    // ---- archive ----------------------------------------------------------

    fun archiveStale() {
        val hours = prefs.archiveAfterHours
        if (hours <= 0) return
        val cutoff = System.currentTimeMillis() - hours * 3_600_000L
        tabs.filter { it != selected && !it.private && it.lastActive < cutoff }.forEach { archiveTab(it) }
        while (archive.size > 200) archive.removeAt(archive.lastIndex)
        persist()
    }

    // ---- delegates --------------------------------------------------------

    private fun attachDelegates(tab: Tab, s: GeckoSession) {
        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                tab.loading = true
                tab.progress = 5
                tab.loadedAt = 0L
                tab.trackersBlocked = 0
                tab.manifest = null
                tab.translateFrom = null
                tab.translated = false
                tab.translating = false
                tab.zoomed = false
                tab.baseZoom = 0f
                dropQuestions(tab, prompts = false)
                events?.onPageStart(tab)
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                tab.loading = false
                tab.progress = 100
                tab.loadedAt = System.currentTimeMillis()
                persist()
                events?.onPageLoaded(tab)
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                tab.progress = progress
            }

            override fun onSecurityChange(session: GeckoSession, securityInfo: GeckoSession.ProgressDelegate.SecurityInformation) {
                tab.secure = securityInfo.isSecure
                tab.security = securityInfo
            }

            override fun onSessionStateChange(session: GeckoSession, sessionState: GeckoSession.SessionState) {
                tab.state = GeckoSession.SessionState(sessionState)
                tab.stateUrl = tab.url
                tab.stateDirty = true
            }
        }

        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                if (url == null) return
                tab.permissions = perms.toList()
                // the empty page every new session starts with, before its real address loads
                if (url == Urls.HOME && tab.committedUrl == null && tab.url != Urls.HOME) return
                tab.url = url
                tab.committedUrl = url
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                tab.canGoBack = canGoBack
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                tab.canGoForward = canGoForward
            }

            /**
             * Links that belong to an app (YouTube, Spotify, maps, tel:, mailto:, intent://) go to
             * that app. Only for things the user did – a tap or a typed address – never for tabs
             * being restored or links other apps sent here, and not while moving around within
             * the same site (browsing youtube.com stays in Frost once you are there).
             */
            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<org.mozilla.geckoview.AllowOrDeny>? {
                val url = request.uri
                val deny = GeckoResult.fromValue(org.mozilla.geckoview.AllowOrDeny.DENY)
                val byUser = request.hasUserGesture || url in typed
                popupGuard?.let { g ->
                    val verdict =
                        if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW) g.onNewWindow(tab, session, request)
                        else if (url !in typed) g.onNavigate(tab, request, tab.loadedAt) else null
                    if (verdict != null) return verdict
                }
                if (!AppLinks.isWebScheme(url)) {
                    if (!byUser && !request.isRedirect) return deny
                    return when (val r = AppLinks.openExternal(context, url)) {
                        is AppLinks.Result.Fallback -> { session.loadUri(r.url); deny }
                        else -> deny
                    }
                }
                if (!prefs.openLinksInApps || !byUser) return null
                if (!url.startsWith("http://") && !url.startsWith("https://")) return null
                val sameSite = url !in typed && AppLinks.hostOf(tab.url) == AppLinks.hostOf(url)
                if (sameSite) return null
                if (AppLinks.openWebLinkInApp(context, url)) {
                    typed.remove(url)
                    // the address was set ahead for a typed load that now won't happen: put it back
                    tab.url = tab.committedUrl ?: Urls.HOME
                    onOpenedInApp(tab)
                    return deny
                }
                return null
            }

            // target=_blank / window.open -> new tab next to this one
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
                val newTab = Tab(UUID.randomUUID().toString(), uri, "", System.currentTimeMillis(), tab.private)
                newTab.desktop = tab.desktop
                newTab.parentId = tab.id
                val ns = newSession(tab.private, tab.desktop)
                attachDelegates(newTab, ns)
                newTab.session = ns // Gecko opens it for us
                onSessionCreated(ns)
                tabs.add((tabs.indexOf(tab) + 1).coerceIn(0, tabs.size), newTab)
                select(newTab)
                persist()
                return GeckoResult.fromValue(ns)
            }

            override fun onLoadError(session: GeckoSession, uri: String?, error: org.mozilla.geckoview.WebRequestError): GeckoResult<String>? {
                val address = uri ?: tab.url
                // "example.com" was typed, https was our guess and nobody answers there: try http
                if (guessedHttps.remove(address.trimEnd('/')) && !prefs.httpsOnly && ErrorPages.canTryHttp(error)) {
                    scope.launch { session.loadUri("http://" + address.removePrefix("https://")) }
                    return null
                }
                return GeckoResult.fromValue(ErrorPages.page(address, error))
            }
        }

        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                tab.title = title ?: ""
                if (!title.isNullOrBlank() && !tab.private) onTitle(tab.url, title)
            }

            override fun onFirstComposite(session: GeckoSession) { events?.onComposited(tab) }

            override fun onFirstContentfulPaint(session: GeckoSession) { events?.onPagePainted(tab) }

            override fun onCloseRequest(session: GeckoSession) {
                close(tab, undo = false)
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                if (!fullScreen) tab.fullscreenWide = null
                tab.fullscreen = fullScreen
            }

            override fun onContextMenu(session: GeckoSession, screenX: Int, screenY: Int, element: GeckoSession.ContentDelegate.ContextElement) {
                val type = element.type
                val src = element.srcUri
                val pressed = PressedElement(
                    link = element.linkUri?.takeIf { it.isNotBlank() },
                    image = src.takeIf { type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE },
                    video = src.takeIf { type == GeckoSession.ContentDelegate.ContextElement.TYPE_VIDEO || type == GeckoSession.ContentDelegate.ContextElement.TYPE_AUDIO },
                    text = element.title ?: element.altText,
                )
                if (pressed.link != null || pressed.image != null || pressed.video != null) onLongPress(tab, pressed)
            }

            override fun onWebAppManifest(session: GeckoSession, manifest: JSONObject) { tab.manifest = manifest }

            override fun onShowDynamicToolbar(session: GeckoSession) { events?.onShowBar(tab) }

            // The page's content process crashed or was killed by Android to free memory: without
            // this the tab would stay blank for good. Start a fresh session on the same address.
            override fun onCrash(session: GeckoSession) = recover(tab, session, crashed = true)
            override fun onKill(session: GeckoSession) = recover(tab, session, crashed = false)

            override fun onExternalResponse(session: GeckoSession, response: org.mozilla.geckoview.WebResponse) {
                onDownload(response, tab.private)
                // the tab was opened for the file alone: nothing will ever show in it
                if (tab.parentId != null && tab.committedUrl == null) scope.launch { close(tab, undo = false) }
            }
        }

        s.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onAndroidPermissionsRequest(
                session: GeckoSession,
                permissions: Array<out String>?,
                callback: GeckoSession.PermissionDelegate.Callback,
            ) {
                val wanted = permissions.orEmpty().toList().toTypedArray()
                if (wanted.isEmpty()) { callback.grant(); return }
                onAndroidPermissions(wanted) { result ->
                    // approximate location is enough for a page that asked for the exact one
                    val location = wanted.all { it.endsWith("_LOCATION") }
                    val ok = if (location) result.values.any { it } else result.isNotEmpty() && result.values.all { it }
                    if (ok) callback.grant() else callback.reject()
                }
            }

            override fun onContentPermissionRequest(session: GeckoSession, perm: ContentPermission): GeckoResult<Int>? {
                val allow = GeckoResult.fromValue(ContentPermission.VALUE_ALLOW)
                val deny = GeckoResult.fromValue(ContentPermission.VALUE_DENY)
                fun ask(kind: SiteAsk.Kind, uri: String? = perm.uri): GeckoResult<Int> {
                    val r = GeckoResult<Int>()
                    askSite(tab, uri, kind) { yes -> r.complete(if (yes) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_DENY) }
                    return r
                }
                return when (perm.permission) {
                    // silent videos may play; ones with sound wait for a tap (if the setting says so)
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE -> allow
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE -> if (prefs.blockAutoplay) deny else allow
                    // protected video (Netflix, Spotify, HBO…) and "please don't evict my data"
                    GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> allow
                    GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE -> if (tab.private) deny else allow
                    GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION -> ask(SiteAsk.Kind.Location)
                    GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION ->
                        if (tab.private) deny else {
                            val r = GeckoResult<Int>()
                            askSite(tab, perm.uri, SiteAsk.Kind.Notifications) { yes ->
                                if (!yes) r.complete(ContentPermission.VALUE_DENY)
                                else if (android.os.Build.VERSION.SDK_INT < 33) r.complete(ContentPermission.VALUE_ALLOW)
                                else onAndroidPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS)) { res ->
                                    r.complete(if (res.values.any { it }) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_DENY)
                                }
                            }
                            r
                        }
                    // "sign in with…" boxes and embedded players that need their own cookies here
                    GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS -> ask(SiteAsk.Kind.StorageAccess, perm.thirdPartyOrigin ?: perm.uri)
                    GeckoSession.PermissionDelegate.PERMISSION_XR -> ask(SiteAsk.Kind.Vr)
                    // a page on the internet reaching for a router, a TV or a printer at home
                    GeckoSession.PermissionDelegate.PERMISSION_LOCAL_DEVICE_ACCESS,
                    GeckoSession.PermissionDelegate.PERMISSION_LOCAL_NETWORK_ACCESS -> ask(SiteAsk.Kind.LocalNetwork)
                    else -> deny
                }
            }

            override fun onMediaPermissionRequest(
                session: GeckoSession,
                uri: String,
                video: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
                audio: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
                callback: GeckoSession.PermissionDelegate.MediaCallback,
            ) {
                // the front camera first: calls and photo checks want the face
                val cam = video?.firstOrNull { it.source == GeckoSession.PermissionDelegate.MediaSource.SOURCE_CAMERA && it.name?.contains("front", true) == true }
                    ?: video?.firstOrNull { it.source == GeckoSession.PermissionDelegate.MediaSource.SOURCE_CAMERA }
                val mic = audio?.firstOrNull { it.source == GeckoSession.PermissionDelegate.MediaSource.SOURCE_MICROPHONE } ?: audio?.firstOrNull()
                val kind = when {
                    cam != null && mic != null -> SiteAsk.Kind.CameraAndMicrophone
                    cam != null -> SiteAsk.Kind.Camera
                    mic != null -> SiteAsk.Kind.Microphone
                    else -> { callback.reject(); return }
                }
                askSite(tab, uri, kind) { yes -> if (yes) callback.grant(cam, mic) else callback.reject() }
            }
        }

        s.mediaSessionDelegate = media?.delegate(tab)

        s.contentBlockingDelegate = object : org.mozilla.geckoview.ContentBlocking.Delegate {
            override fun onContentBlocked(session: GeckoSession, event: org.mozilla.geckoview.ContentBlocking.BlockEvent) {
                tab.trackersBlocked++
                stoppedSinceSave++
            }
        }

        s.translationsSessionDelegate = object : org.mozilla.geckoview.TranslationsController.SessionTranslation.Delegate {
            override fun onOfferTranslate(session: GeckoSession) = Unit
            override fun onExpectedTranslate(session: GeckoSession) = Unit
            override fun onTranslationStateChange(
                session: GeckoSession,
                translationState: org.mozilla.geckoview.TranslationsController.SessionTranslation.TranslationState?,
            ) {
                val detected = translationState?.detectedLanguages
                val from = detected?.docLangTag
                tab.translateFrom = from?.takeIf {
                    detected.isDocLangTagSupported && it.substringBefore('-') != prefs.language.code
                }
                tab.translated = translationState?.requestedTranslationPair != null && translationState.error == null
                if (translationState?.requestedTranslationPair == null || translationState.error != null) tab.translating = false
            }
        }

        s.promptDelegate = object : GeckoSession.PromptDelegate {
            override fun onLoginSave(
                session: GeckoSession,
                request: GeckoSession.PromptDelegate.AutocompleteRequest<Autocomplete.LoginSaveOption>,
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
                val option = request.options.firstOrNull() ?: return null
                if (tab.private) return GeckoResult.fromValue(request.dismiss())
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                onLoginSaveRequest(option.value) { save ->
                    result.complete(if (save) request.confirm(option) else request.dismiss())
                }
                return result
            }

            override fun onFilePrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.FilePrompt,
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                val multiple = prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE
                val folder = prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.FOLDER
                val capture = prompt.capture != GeckoSession.PromptDelegate.FilePrompt.Capture.NONE
                onFileRequest(FileRequest(prompt.mimeTypes?.toList().orEmpty(), multiple, capture, folder)) { uris ->
                    result.complete(
                        if (uris.isNullOrEmpty()) prompt.dismiss()
                        else if (multiple) prompt.confirm(context, uris.toTypedArray())
                        else prompt.confirm(context, uris.first())
                    )
                }
                return result
            }

            // page dialogs: all shown by PagePromptHost in the UI
            override fun onChoicePrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.ChoicePrompt) = ask(tab, prompt)
            override fun onAlertPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.AlertPrompt) = ask(tab, prompt)
            override fun onButtonPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.ButtonPrompt) = ask(tab, prompt)
            override fun onTextPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.TextPrompt) = ask(tab, prompt)
            override fun onDateTimePrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.DateTimePrompt) = ask(tab, prompt)
            override fun onColorPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.ColorPrompt) = ask(tab, prompt)
            override fun onAuthPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.AuthPrompt) = ask(tab, prompt)
            override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.BeforeUnloadPrompt) = ask(tab, prompt)
            override fun onRepostConfirmPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.RepostConfirmPrompt) = ask(tab, prompt)
            override fun onSharePrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.SharePrompt) = ask(tab, prompt)

            override fun onLoginSelect(
                session: GeckoSession,
                request: GeckoSession.PromptDelegate.AutocompleteRequest<Autocomplete.LoginSelectOption>,
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
                val options = request.options.toList()
                if (options.isEmpty()) return null
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                onLoginSelectRequest(options.map { it.value }) { i ->
                    result.complete(if (i == null) request.dismiss() else request.confirm(options[i]))
                }
                return result
            }
        }

        s.historyDelegate = object : GeckoSession.HistoryDelegate {
            override fun onVisited(
                session: GeckoSession,
                url: String,
                lastVisitedURL: String?,
                flags: Int,
            ): GeckoResult<Boolean>? {
                val topLevel = flags and GeckoSession.HistoryDelegate.VISIT_TOP_LEVEL != 0
                val redirect = flags and (GeckoSession.HistoryDelegate.VISIT_REDIRECT_SOURCE or
                    GeckoSession.HistoryDelegate.VISIT_REDIRECT_SOURCE_PERMANENT) != 0
                if (!topLevel || redirect) return GeckoResult.fromValue(false)
                if (!tab.private) onVisit(url, typed.remove(url))
                return GeckoResult.fromValue(true)
            }

            override fun getVisited(session: GeckoSession, urls: Array<out String>): GeckoResult<BooleanArray>? {
                val result = GeckoResult<BooleanArray>()
                scope.launch {
                    val v = runCatching { isVisited(urls.toList()) }.getOrDefault(urls.map { false })
                    result.complete(v.toBooleanArray())
                }
                return result
            }
        }

        s.scrollDelegate = object : GeckoSession.ScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
                val dy = scrollY - tab.scrollY
                tab.scrollY = scrollY
                events?.onScroll(tab, dy, scrollY)
            }
        }

        s.compositorScrollDelegate = object : GeckoSession.CompositorScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, update: GeckoSession.ScrollPositionUpdate) {
                // the smallest zoom seen on this page is its natural size
                if (tab.baseZoom == 0f || update.zoom < tab.baseZoom) tab.baseZoom = update.zoom
                tab.zoomed = update.zoom > tab.baseZoom * 1.03f
            }
        }
    }

    // ---- page tools ------------------------------------------------------

    fun translate(tab: Tab) {
        val from = tab.translateFrom ?: return
        val t = tab.session?.sessionTranslation ?: return
        if (tab.translated) {
            t.restoreOriginalPage().accept({ tab.translated = false }, {})
            return
        }
        tab.translating = true
        t.translate(from, prefs.language.code, null).accept({ tab.translating = false; tab.translated = true }, { tab.translating = false })
    }

    /** Tracking protection for the site in this tab, remembered by the engine. Reloads the page. */
    fun setTrackingProtection(tab: Tab, on: Boolean) {
        val perm = tab.permissions.firstOrNull { it.permission == GeckoSession.PermissionDelegate.PERMISSION_TRACKING } ?: return
        runtime.storageController.setPermission(perm, if (on) ContentPermission.VALUE_DENY else ContentPermission.VALUE_ALLOW)
        tab.session?.reload()
    }

    fun trackingProtected(tab: Tab): Boolean =
        tab.permissions.firstOrNull { it.permission == GeckoSession.PermissionDelegate.PERMISSION_TRACKING }?.value != ContentPermission.VALUE_ALLOW

    // ---- persistence ------------------------------------------------------

    /** Counted here and written with the tabs: a busy page stops hundreds. */
    private var stoppedSinceSave = 0

    fun persist() {
        if (stoppedSinceSave > 0) { prefs.trackersStopped += stoppedSinceSave; stoppedSinceSave = 0 }
        prefs.tabsJson = JSONArray().apply {
            tabs.filter { !it.private }.forEach {
                put(
                    JSONObject().put("id", it.id).put("url", it.url).put("title", it.title).put("last", it.lastActive)
                        .put("parent", it.parentId ?: "").put("desktop", it.desktop)
                )
                val st = it.state
                val at = it.stateUrl
                if (it.stateDirty && st != null && at != null) { it.stateDirty = false; states.write(it.id, at, st) }
            }
        }.toString()
        prefs.archiveJson = JSONArray().apply {
            archive.forEach { put(JSONObject().put("url", it.url).put("title", it.title).put("at", it.archivedAt)) }
        }.toString()
    }

    private fun restore() {
        runCatching {
            val arr = JSONArray(prefs.tabsJson)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                tabs.add(
                    Tab(o.getString("id"), o.getString("url"), o.optString("title"), o.optLong("last")).apply {
                        parentId = o.optString("parent").ifEmpty { null }
                        desktop = o.optBoolean("desktop")
                    }
                )
            }
            states.keepOnly(tabs.map { it.id }.toSet())
            // the cards used last get their pictures back
            val waiting = tabs.filter { !it.private && !it.atHome }.sortedByDescending { it.lastActive }.take(16)
            scope.launch { waiting.forEach { t -> if (t.thumbnail == null) states.readPicture(t.id)?.let { if (t.thumbnail == null) t.thumbnail = it.asImageBitmap() } } }
        }
        runCatching {
            val arr = JSONArray(prefs.archiveJson)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                archive.add(ArchivedTab(o.getString("url"), o.optString("title"), o.optLong("at")))
            }
        }
        val id = prefs.selectedTabId
        selected = tabs.firstOrNull { it.id == id } ?: tabs.lastOrNull()
    }
}
