package app.frost.browser.engine

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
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

    internal var session: GeckoSession? = null
}

data class ArchivedTab(val url: String, val title: String, val archivedAt: Long)

/** UI hooks the browser screen listens to. */
interface TabEvents {
    fun onScroll(tab: Tab, dy: Int, y: Int) {}
    fun onPageStart(tab: Tab) {}
    fun onPageLoaded(tab: Tab) {}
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
    var onFileRequest: (accept: List<String>, multiple: Boolean, answer: (List<android.net.Uri>?) -> Unit) -> Unit = { _, _, a -> a(null) }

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

    var pagePrompt by mutableStateOf<PagePrompt?>(null)
        private set

    fun answerPrompt(response: GeckoSession.PromptDelegate.PromptResponse) {
        val pp = pagePrompt ?: return
        pagePrompt = null
        if (!pp.answered) { pp.answered = true; pp.result.complete(response) }
    }

    private fun ask(tab: Tab, prompt: GeckoSession.PromptDelegate.BasePrompt): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        // one at a time: a newer dialog replaces an unanswered older one
        pagePrompt?.let { old -> answerPrompt(old.prompt.dismiss()) }
        val pp = PagePrompt(tab.id, prompt)
        // the page can take its own dialog back (e.g. a <select> removed by script)
        prompt.delegate = object : GeckoSession.PromptDelegate.PromptInstanceDelegate {
            override fun onPromptDismiss(p: GeckoSession.PromptDelegate.BasePrompt) {
                if (pagePrompt === pp) pagePrompt = null
            }
        }
        pagePrompt = pp
        return pp.result
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** URLs the user typed or picked, so history records them as "typed" visits. */
    private val typed = mutableSetOf<String>()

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
        val existing = tab.session
        if (existing != null) existing.loadUri(url) else ensureSession(tab)
        persist()
    }

    fun select(tab: Tab?) {
        selected = tab
        tab?.let {
            it.lastActive = System.currentTimeMillis()
            ensureSession(it)
        }
        prefs.selectedTabId = tab?.id
    }

    fun close(tab: Tab) {
        val i = tabs.indexOf(tab)
        if (i < 0) return
        tab.session?.close()
        tab.session = null
        tabs.removeAt(i)
        if (selected == tab) select(tabs.getOrNull(i) ?: tabs.getOrNull(i - 1))
        persist()
    }

    fun closeAll() {
        tabs.toList().forEach { it.session?.close() }
        tabs.clear()
        select(null)
        persist()
    }

    fun archiveTab(tab: Tab) {
        if (tab.url != Urls.HOME && !tab.private) archive.add(0, ArchivedTab(tab.url, tab.title, System.currentTimeMillis()))
        close(tab)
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

    /** Session for a tab, opened lazily so restored tabs cost nothing until used. */
    fun ensureSession(tab: Tab): GeckoSession {
        tab.session?.let { return it }
        if (prefs.desktopByDefault) tab.desktop = true
        val s = newSession(tab.private, tab.desktop)
        attachDelegates(tab, s)
        s.open(runtime)
        onSessionCreated(s)
        tab.session = s
        if (tab.url != Urls.HOME) s.loadUri(tab.url)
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

    private fun recover(tab: Tab, dead: GeckoSession) {
        if (tab.session !== dead) return
        runCatching { dead.close() }
        tab.session = null
        tab.loading = false
        tab.progress = 100
        tab.sessionGen++
        if (tab == selected) ensureSession(tab)
    }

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
            }
        }

        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                if (url != null) { tab.url = url; tab.committedUrl = url }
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
                val ns = newSession(tab.private, tab.desktop)
                attachDelegates(newTab, ns)
                newTab.session = ns // Gecko opens it for us
                onSessionCreated(ns)
                tabs.add((tabs.indexOf(tab) + 1).coerceIn(0, tabs.size), newTab)
                select(newTab)
                persist()
                return GeckoResult.fromValue(ns)
            }
        }

        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                tab.title = title ?: ""
                if (!title.isNullOrBlank() && !tab.private) onTitle(tab.url, title)
            }

            override fun onCloseRequest(session: GeckoSession) {
                close(tab)
            }

            // The page's content process crashed or was killed by Android to free memory: without
            // this the tab would stay blank for good. Start a fresh session on the same address.
            override fun onCrash(session: GeckoSession) = recover(tab, session)
            override fun onKill(session: GeckoSession) = recover(tab, session)

            override fun onExternalResponse(session: GeckoSession, response: org.mozilla.geckoview.WebResponse) {
                onDownload(response, tab.private)
            }
        }

        s.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onContentPermissionRequest(session: GeckoSession, perm: ContentPermission): GeckoResult<Int>? {
                return when (perm.permission) {
                    // silent videos may play; ones with sound wait for a tap (if the setting says so)
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE -> GeckoResult.fromValue(ContentPermission.VALUE_ALLOW)
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE -> GeckoResult.fromValue(
                        if (prefs.blockAutoplay) ContentPermission.VALUE_DENY else ContentPermission.VALUE_ALLOW
                    )
                    // as before this delegate existed: everything else is declined
                    else -> GeckoResult.fromValue(ContentPermission.VALUE_DENY)
                }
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
                onFileRequest(prompt.mimeTypes?.toList().orEmpty(), multiple) { uris ->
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
    }

    // ---- persistence ------------------------------------------------------

    fun persist() {
        prefs.tabsJson = JSONArray().apply {
            tabs.filter { !it.private }.forEach {
                put(JSONObject().put("id", it.id).put("url", it.url).put("title", it.title).put("last", it.lastActive))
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
                tabs.add(Tab(o.getString("id"), o.getString("url"), o.optString("title"), o.optLong("last")))
            }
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
