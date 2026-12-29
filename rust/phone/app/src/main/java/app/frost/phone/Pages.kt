package app.frost.phone

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.InputType
import android.view.Surface
import android.webkit.MimeTypeMap
import android.widget.EditText
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.*
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PromptDelegate.*

/** The pages: does what Rust asks for and tells it what happens. */
class Pages(val host: MainActivity) {
    private class Page(val session: GeckoSession, val private: Boolean) {
        var display: GeckoDisplay? = null; var surface: Surface? = null; var size = 0 to 0
        var url = ""; var y = 0; var failed = false; var dark = false; var media: MediaSession? = null; var port: WebExtension.Port? = null
    }

    lateinit var screen: Screen
    /** Where pages lie: left, top, width, height in pixels. */
    var area = intArrayOf(0, 0, 1, 1)
    private val all = HashMap<Int, Page>()
    private var chosen: Int? = null
    private var ground = -1
    private val waiting = HashMap<Long, (Any?) -> Unit>()
    private var token = 1L
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newCachedThreadPool()
    private var prefs = JSONObject(Native.prefs())
    val runtime: GeckoRuntime = engine ?: make().also { engine = it }

    fun current(): GeckoSession? = chosen?.let { all[it] }?.session?.takeIf { it.isOpen }

    // ---------------------------------------------------------------- talking to Rust

    /** A page says it has painted a little before its picture gets here, and the one that is here may be the white of an empty page. */
    private fun painted(id: Int, since: Int = screen.pictures[id]?.frames ?: 0, tries: Int = 0) {
        if (all[id]?.failed != false) return
        if ((screen.pictures[id]?.frames ?: 0) > since || tries >= 20) tell("Painted", id) else main.postDelayed({ painted(id, since, tries + 1) }, 16)
    }
    private fun tell(kind: String, id: Int? = null, vararg more: Pair<String, Any?>) {
        val o = JSONObject()
        if (id != null) o.put("id", id)
        for ((k, v) in more) o.put(k, v ?: JSONObject.NULL)
        Native.event(JSONObject().put(kind, o).toString())
        screen.requestRender()
    }
    private fun wait(then: (Any?) -> Unit): Long { waiting[++token] = then; return token }
    private fun answer(t: Long, a: Any?) { waiting.remove(t)?.invoke(a) }
    private fun toast(text: String) = tell("Toast", null, "text" to text)

    /** After every picture: what Rust wants done, and which pages are in sight. */
    fun obey(o: JSONObject) {
        val a = o.getJSONArray("area")
        val was = area
        area = IntArray(4) { a.getInt(it) }
        val copied = o.getJSONArray("copied"); for (i in 0 until copied.length()) copy(copied.getString(i))
        val cmds = o.getJSONArray("cmds")
        for (i in 0 until cmds.length()) when (val c = cmds.get(i)) {
            is String -> run(c, JSONObject())
            is JSONObject -> { val k = c.keys().next(); run(k, c.optJSONObject(k) ?: JSONObject().put("v", c.get(k))) }
        }
        val seen = o.getJSONArray("pages").let { p -> (0 until p.length()).map { p.getInt(it) }.toSet() }
        for ((id, p) in all) show(id, p, id in seen)
        if (!was.contentEquals(area)) for (p in all.values) p.display?.screenOriginChanged(area[0], area[1])
        ground = o.getInt("base") or (255 shl 24)
        host.wallpaper(if (o.getBoolean("clear")) o.getInt("blur") else -1)
        host.bars(o.getBoolean("dark"), o.getInt("base"), o.getBoolean("foot"))
    }

    /** A page draws only while it can be seen. */
    private fun show(id: Int, p: Page, on: Boolean) {
        val want = area[2] to area[3]
        if (!p.session.isOpen && p.display == null) return
        if (on && want.first > 1) {
            val d = p.display ?: p.session.acquireDisplay().also { p.display = it }
            if (p.surface == null || p.size != want) {
                val pic = screen.pictures[id]?.takeIf { !it.gone && p.surface != null } ?: screen.news(id).also { p.surface?.release(); p.surface = Surface(it.source) }
                pic.source.setDefaultBufferSize(want.first, want.second)
                p.size = want
                d.surfaceChanged(GeckoDisplay.SurfaceInfo.Builder(p.surface!!).size(want.first, want.second).build())
                d.screenOriginChanged(area[0], area[1])
                p.session.setActive(true)
            }
        } else if (!on && p.surface != null) hide(id, p)
    }
    private fun hide(id: Int, p: Page) {
        p.display?.let { it.surfaceDestroyed(); if (p.session.isOpen) p.session.releaseDisplay(it) }
        p.display = null
        p.surface?.release(); p.surface = null
        screen.pictures[id]?.gone = true
        // what plays goes on playing
        if (p.media == null) p.session.setActive(false)
        screen.requestRender()
    }

    private fun run(k: String, c: JSONObject) {
        val id = c.optInt("id", -1)
        val p = all[id]
        val s = p?.session
        when (k) {
            "Open" -> { val n = create(id, c.getBoolean("private")); n.open(runtime); n.loadUri(c.getString("url")) }
            "Adopt" -> answer(c.getLong("token"), create(id, c.getBoolean("private")))
            "Close" -> all.remove(id)?.let { hide(id, it); it.session.close(); if (chosen == id) chosen = null }
            "Go" -> if (s != null) { awake(s); p.failed = false; s.loadUri(c.getString("url")) }
            "Back" -> s?.goBack()
            "Forward" -> s?.goForward()
            "Reload" -> if (s != null) { if (!s.isOpen || p.failed) { awake(s); p.failed = false; s.loadUri(p.url) } else s.reload(if (c.optBoolean("hard")) GeckoSession.LOAD_FLAGS_BYPASS_CACHE else GeckoSession.LOAD_FLAGS_NONE) }
            "Stop" -> s?.stop()
            "Select" -> choose(if (c.isNull("id")) null else id)
            "Find" -> if (s != null) {
                val back = c.optInt("step") < 0
                val find = s.finder.apply { displayFlags = GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL }.find(c.getString("text"), if (back) GeckoSession.FINDER_FIND_BACKWARDS else 0)
                find.accept { r -> // Gecko finds the word first and counts later: no number is better than a wrong one
                    if (r != null && (!r.found || r.total > 0)) tell("Found", id, "at" to maxOf(r.current, 0), "of" to maxOf(r.total, 0)) }
            }
            "FindEnd" -> s?.finder?.clear()
            "Zoom" -> if (s != null) {
                val by = c.getDouble("by")
                val z = if (by == 0.0) 1f else (runtime.settings.fontSizeFactor + if (by > 0) .1f else -.1f).coerceIn(.5f, 3f)
                runtime.settings.setFontSizeFactor(z); tell("Zoomed", id, "factor" to z.toDouble())
            }
            "Print" -> s?.printPageContent()
            "SavePdf" -> s?.saveAsPdf()?.accept({ i -> if (i != null) save(i, (p.url.toUri().host ?: "Frost") + ".pdf", "application/pdf", p.url, 0, p.private) }, { toast(tr("Nie udało się zapisać", "Couldn't save it")) })
            "Mute" -> p?.media?.muteAudio(c.getBoolean("on"))
            "DarkPage" -> if (p != null) { p.dark = c.getBoolean("on"); look(p) }
            "Pip" -> host.pip()
            "ForgetBrowsing" -> runtime.storageController.clearData(StorageController.ClearFlags.ALL)
            "ForgetPermits" -> runtime.storageController.clearData(StorageController.ClearFlags.PERMISSIONS)
            "Suggest" -> { val turn = c.getLong("turn"); val u = c.getString("url"); work.execute { runCatching { val a = JSONArray(fetch(u)!!.toString(Charsets.UTF_8)).getJSONArray(1); main.post { tell("Suggestions", null, "turn" to turn, "words" to JSONArray((0 until minOf(a.length(), 6)).map { a.getString(it) })) } } } }
            "MenuPick" -> answer(c.getLong("token"), c.getInt("item"))
            "MenuDismiss", "LoginCancel" -> answer(c.getLong("token"), null)
            "Permit" -> answer(c.getLong("token"), c.getBoolean("allow"))
            "Login" -> answer(c.getLong("token"), c.getString("name") to c.getString("password"))
            "PopupAllow" -> answer(c.getLong("token"), true)
            "PopupDrop" -> answer(c.getLong("token"), false)
            "CancelDownload" -> synchronized(stopped) { stopped.add(c.getLong("id")) }
            "OpenFile" -> host.view(c.getString("path").toUri())
            "ShowFile" -> runCatching { host.startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)) }
            "CopyText" -> copy(c.getString("v"))
            "PrefsChanged" -> { prefs = JSONObject(Native.prefs()); apply(runtime.settings); AdBlock.apply(runtime, prefs.optBoolean("block_ads", true)); all.values.forEach(::look) }
            "MakeDefault" -> host.makeDefault()
            "Fullscreen" -> { val on = c.getBoolean("v"); host.fullscreen(on); if (!on) current()?.exitFullScreen() }
            "Tick" -> host.tick(c.getDouble("v").toFloat())
        }
    }
    private fun awake(s: GeckoSession) { if (!s.isOpen) { s.open(runtime); s.setActive(true) } }
    private fun choose(id: Int?) {
        if (id == chosen) return
        current()?.let { it.setFocused(false); it.textInput.view = null }
        chosen = id
        current()?.let { it.textInput.view = screen; it.setFocused(true) }
    }
    fun pause(on: Boolean) { val p = chosen?.let { all[it] } ?: return; if (p.media == null && p.session.isOpen) p.session.setActive(!on) }

    // ---------------------------------------------------------------- one page

    private fun create(id: Int, private: Boolean): GeckoSession {
        val s = GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(private).useTrackingProtection(true).build())
        val p = Page(s, private)
        all[id] = p
        // until the page has painted, its place has the colour of what is around it, not white
        s.compositorController.setClearColor(ground)
        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) = tell("Title", id, "title" to (title ?: ""))
            override fun onFirstContentfulPaint(session: GeckoSession) = painted(id)
            override fun onCloseRequest(session: GeckoSession) = tell("Closed", id)
            override fun onFullScreen(session: GeckoSession, on: Boolean) = tell("Fullscreen", id, "on" to on)
            override fun onCrash(session: GeckoSession) = tell("Crashed", id)
            // Android took the memory back: the page loads again when it is looked at
            override fun onKill(session: GeckoSession) = if (id == chosen) { awake(s); s.loadUri(p.url) } else tell("Crashed", id)
            override fun onContextMenu(session: GeckoSession, x: Int, y: Int, e: GeckoSession.ContentDelegate.ContextElement) = menu(id, p, x, y, e)
            override fun onExternalResponse(session: GeckoSession, r: WebResponse) {
                val body = r.body ?: return
                val type = r.headers.entries.firstOrNull { it.key.equals("content-type", true) }?.value?.substringBefore(';') ?: "application/octet-stream"
                val how = r.headers.entries.firstOrNull { it.key.equals("content-disposition", true) }?.value
                val size = r.headers.entries.firstOrNull { it.key.equals("content-length", true) }?.value?.toLongOrNull() ?: 0
                save(body, android.webkit.URLUtil.guessFileName(r.uri, how, type), type, r.uri, size, private)
                // the tab was there for the file alone
                if (p.url.isEmpty()) tell("Closed", id)
            }
        }
        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(session: GeckoSession, url: String?, perms: MutableList<ContentPermission>, gesture: Boolean) { if (url != null && url != "about:blank") { p.url = url; tell("Url", id, "url" to url) } }
            private var back = false; private var forward = false
            override fun onCanGoBack(session: GeckoSession, can: Boolean) { back = can; tell("History", id, "back" to back, "forward" to forward) }
            override fun onCanGoForward(session: GeckoSession, can: Boolean) { forward = can; tell("History", id, "back" to back, "forward" to forward) }
            override fun onLoadRequest(session: GeckoSession, r: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
                val scheme = r.uri.toUri().scheme?.lowercase()
                // a link that downloads comes without an address
                if (scheme == null || scheme in OWN) return GeckoResult.allow()
                outside(id, p, r.uri)
                return GeckoResult.deny()
            }
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
                val out = GeckoResult<GeckoSession>()
                tell("NewTab", null, "from" to id, "token" to wait { out.complete(it as? GeckoSession) }, "background" to false)
                return out
            }
            override fun onLoadError(session: GeckoSession, uri: String?, e: WebRequestError): GeckoResult<String>? {
                p.failed = true
                if (uri != null) { p.url = uri; tell("Url", id, "url" to uri) }
                tell("Finished", id, "error" to reason(e))
                return null
            }
        }
        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            // every session begins with an empty page of its own, which is nobody's business
            var empty = true
            override fun onPageStart(session: GeckoSession, url: String) { empty = url == "about:blank"; if (!empty) { p.failed = false; tell("Started", id) } }
            override fun onPageStop(session: GeckoSession, ok: Boolean) {
                if (p.failed || empty) return
                tell("Finished", id, "error" to null)
                // a page may move to another process at first, and what it leaves behind is white
                if (ok) painted(id)
            }
        }
        s.scrollDelegate = object : GeckoSession.ScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, x: Int, y: Int) { tell("Scrolled", id, "by" to y - p.y, "y" to y); p.y = y }
        }
        s.mediaSessionDelegate = object : MediaSession.Delegate {
            override fun onActivated(session: GeckoSession, m: MediaSession) { p.media = m }
            override fun onDeactivated(session: GeckoSession, m: MediaSession) { p.media = null; tell("Audio", id, "playing" to false) }
            override fun onPlay(session: GeckoSession, m: MediaSession) { p.media = m; tell("Audio", id, "playing" to true) }
            override fun onPause(session: GeckoSession, m: MediaSession) = tell("Audio", id, "playing" to false)
            override fun onStop(session: GeckoSession, m: MediaSession) = tell("Audio", id, "playing" to false)
        }
        s.permissionDelegate = Permits(id)
        s.promptDelegate = Prompts(id)
        s.selectionActionDelegate = BasicSelectionActionDelegate(host)
        helper(s, id, p)
        return s
    }

    private fun reason(e: WebRequestError) = when (e.code) {
        WebRequestError.ERROR_OFFLINE -> "Offline"
        WebRequestError.ERROR_UNKNOWN_HOST -> "NotFound"
        WebRequestError.ERROR_CONNECTION_REFUSED, WebRequestError.ERROR_NET_RESET, WebRequestError.ERROR_NET_INTERRUPT -> "Refused"
        WebRequestError.ERROR_NET_TIMEOUT -> "TimedOut"
        WebRequestError.ERROR_SECURITY_BAD_CERT, WebRequestError.ERROR_SECURITY_SSL, WebRequestError.ERROR_BAD_HSTS_CERT -> "Unsafe"
        else -> "Other"
    }

    /** A link for another app: opened only after a yes. */
    private fun outside(id: Int, p: Page, uri: String) {
        val intent = runCatching { Intent.parseUri(uri, Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return
        // a page may name an app's address, never one of its hidden doors
        intent.addCategory(Intent.CATEGORY_BROWSABLE); intent.component = null; intent.selector = null; intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val t = wait { yes ->
            if (yes == true) runCatching { host.startActivity(intent) }.onFailure {
                val other = intent.getStringExtra("browser_fallback_url")
                if (other != null && other.startsWith("https://")) p.session.loadUri(other) else toast(tr("Nie ma aplikacji do tego linku", "No app opens this link"))
            }
        }
        tell("AskPermit", id, "token" to t, "origin" to origin(p.url), "kind" to "app")
    }

    private fun menu(id: Int, p: Page, x: Int, y: Int, e: GeckoSession.ContentDelegate.ContextElement) {
        val link = e.linkUri?.takeIf { it.startsWith("http") }
        val src = e.srcUri?.takeIf { it.startsWith("http") }
        val items = JSONArray()
        fun add(n: Int, label: String) { items.put(JSONObject().put("id", n).put("label", label).put("enabled", true)) }
        if (link != null) { add(1, tr("Otwórz w nowej karcie", "Open in new tab")); if (!p.private) add(2, tr("Otwórz w karcie prywatnej", "Open in private tab")); add(3, tr("Kopiuj link", "Copy link")); add(4, tr("Udostępnij link", "Share link")) }
        if (src != null) { if (link != null) items.put(JSONObject().put("line", true)); add(5, tr("Otwórz w nowej karcie obraz lub film", "Open media in new tab")); add(6, tr("Zapisz", "Save")); add(7, tr("Kopiuj adres pliku", "Copy media address")) }
        if (items.length() == 0) return
        val t = wait {
            when (it) {
                1 -> tell("OpenUrl", null, "url" to link)
                2 -> tell("OpenPrivate", null, "url" to link)
                3 -> copy(link!!)
                4 -> host.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), null))
                5 -> tell("OpenUrl", null, "url" to src)
                6 -> GeckoWebExecutor(runtime).fetch(WebRequest.Builder(src!!).referrer(p.url).build(), if (p.private) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else 0).accept({ r -> if (r?.body != null) p.session.contentDelegate?.onExternalResponse(p.session, r) }, { toast(tr("Nie udało się zapisać", "Couldn't save it")) })
                7 -> copy(src!!)
            }
        }
        val at = IntArray(2).also(screen::getLocationOnScreen)
        val d = screen.resources.displayMetrics.density
        host.tick(1f)
        tell("Menu", id, "token" to t, "at" to JSONArray().put(((x - at[0]) / d).toDouble()).put(((y - at[1]) / d).toDouble()), "items" to items)
    }

    // ---------------------------------------------------------------- what pages ask for

    private inner class Permits(val id: Int) : GeckoSession.PermissionDelegate {
        private fun ask(uri: String?, kind: String, then: (Boolean) -> Unit) = tell("AskPermit", id, "token" to wait { then(it == true) }, "origin" to origin(uri ?: ""), "kind" to kind)
        override fun onContentPermissionRequest(session: GeckoSession, perm: ContentPermission): GeckoResult<Int> {
            val kind = when (perm.permission) {
                GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION -> "location"
                GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION -> return GeckoResult.fromValue(ContentPermission.VALUE_DENY)
                GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE -> return GeckoResult.fromValue(ContentPermission.VALUE_DENY)
                GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE, GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS, GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE -> return GeckoResult.fromValue(ContentPermission.VALUE_ALLOW)
                GeckoSession.PermissionDelegate.PERMISSION_TRACKING -> return GeckoResult.fromValue(ContentPermission.VALUE_DENY)
                GeckoSession.PermissionDelegate.PERMISSION_XR -> return GeckoResult.fromValue(ContentPermission.VALUE_DENY)
                else -> "other"
            }
            return GeckoResult<Int>().also { r -> ask(perm.uri, kind) { r.complete(if (it) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_DENY) } }
        }
        override fun onAndroidPermissionsRequest(session: GeckoSession, perms: Array<out String>?, cb: GeckoSession.PermissionDelegate.Callback) = host.ask(perms ?: emptyArray()) { if (it) cb.grant() else cb.reject() }
        override fun onMediaPermissionRequest(session: GeckoSession, uri: String, video: Array<out GeckoSession.PermissionDelegate.MediaSource>?, audio: Array<out GeckoSession.PermissionDelegate.MediaSource>?, cb: GeckoSession.PermissionDelegate.MediaCallback) {
            val v = video?.firstOrNull(); val a = audio?.firstOrNull()
            fun sound() { if (a == null) cb.grant(v, null) else ask(uri, "microphone") { if (it) cb.grant(v, a) else cb.reject() } }
            if (v == null) sound() else ask(uri, "camera") { if (it) sound() else cb.reject() }
        }
    }

    /** Questions of the page itself, in Android's own windows. */
    private inner class Prompts(val id: Int) : GeckoSession.PromptDelegate {
        private fun window(title: String?, text: String?, p: BasePrompt, r: GeckoResult<PromptResponse>, more: AlertDialog.Builder.((PromptResponse) -> Unit) -> Unit): GeckoResult<PromptResponse> {
            var done = false
            val end = { x: PromptResponse -> if (!done) { done = true; r.complete(x) } }
            AlertDialog.Builder(host).setTitle(title?.takeIf { it.isNotBlank() }).setMessage(text?.takeIf { it.isNotBlank() }).apply { more(end) }.setOnDismissListener { end(p.dismiss()) }.show()
            return r
        }
        private val ok get() = tr("OK", "OK")
        private val no get() = tr("Anuluj", "Cancel")
        override fun onAlertPrompt(s: GeckoSession, p: AlertPrompt) = window(p.title, p.message, p, GeckoResult()) { end -> setPositiveButton(ok) { _, _ -> end(p.dismiss()) } }
        override fun onButtonPrompt(s: GeckoSession, p: ButtonPrompt) = window(p.title, p.message, p, GeckoResult()) { end ->
            setPositiveButton(ok) { _, _ -> end(p.confirm(ButtonPrompt.Type.POSITIVE)) }; setNegativeButton(no) { _, _ -> end(p.confirm(ButtonPrompt.Type.NEGATIVE)) }
        }
        override fun onTextPrompt(s: GeckoSession, p: TextPrompt): GeckoResult<PromptResponse> {
            val field = EditText(host).apply { setText(p.defaultValue); inputType = InputType.TYPE_CLASS_TEXT }
            return window(p.title, p.message, p, GeckoResult()) { end -> setView(field); setPositiveButton(ok) { _, _ -> end(p.confirm(field.text.toString())) }; setNegativeButton(no, null) }
        }
        override fun onBeforeUnloadPrompt(s: GeckoSession, p: BeforeUnloadPrompt) = window(tr("Opuścić stronę?", "Leave the page?"), tr("To, co wpisane, może przepaść.", "What was typed may be lost."), p, GeckoResult()) { end ->
            setPositiveButton(tr("Opuść", "Leave")) { _, _ -> end(p.confirm(AllowOrDeny.ALLOW)) }; setNegativeButton(tr("Zostań", "Stay")) { _, _ -> end(p.confirm(AllowOrDeny.DENY)) }
        }
        override fun onRepostConfirmPrompt(s: GeckoSession, p: RepostConfirmPrompt) = window(tr("Wysłać formularz jeszcze raz?", "Send the form again?"), null, p, GeckoResult()) { end ->
            setPositiveButton(tr("Wyślij", "Send")) { _, _ -> end(p.confirm(AllowOrDeny.ALLOW)) }; setNegativeButton(no) { _, _ -> end(p.confirm(AllowOrDeny.DENY)) }
        }
        override fun onChoicePrompt(s: GeckoSession, p: ChoicePrompt): GeckoResult<PromptResponse> {
            val flat = ArrayList<ChoicePrompt.Choice>()
            fun walk(c: Array<ChoicePrompt.Choice>) { for (x in c) if (x.items != null) walk(x.items!!) else if (!x.separator && !x.disabled) flat.add(x) }
            walk(p.choices)
            val names = flat.map { it.label }.toTypedArray()
            return window(p.title, null, p, GeckoResult()) { end ->
                if (p.type == ChoicePrompt.Type.MULTIPLE) {
                    val on = BooleanArray(flat.size) { flat[it].selected }
                    setMultiChoiceItems(names, on) { _, i, b -> on[i] = b }
                    setPositiveButton(ok) { _, _ -> end(p.confirm(flat.filterIndexed { i, _ -> on[i] }.toTypedArray())) }
                } else setSingleChoiceItems(names, flat.indexOfFirst { it.selected }) { d, i -> end(p.confirm(flat[i])); d.dismiss() }
            }
        }
        override fun onColorPrompt(s: GeckoSession, p: ColorPrompt): GeckoResult<PromptResponse> {
            val some = p.predefinedValues?.takeIf { it.isNotEmpty() } ?: arrayOf("#000000", "#ffffff", "#e53935", "#fb8c00", "#fdd835", "#43a047", "#1e88e5", "#5e35b1", "#d81b60", "#6d4c41")
            return window(tr("Kolor", "Colour"), null, p, GeckoResult()) { end ->
                setItems(some.map { c -> android.text.SpannableString("███  $c").apply { runCatching { setSpan(android.text.style.ForegroundColorSpan(android.graphics.Color.parseColor(c)), 0, 3, 0) } } }.toTypedArray<CharSequence>()) { _, i -> end(p.confirm(some[i])) }
            }
        }
        override fun onDateTimePrompt(s: GeckoSession, p: DateTimePrompt): GeckoResult<PromptResponse> {
            val r = GeckoResult<PromptResponse>()
            var done = false
            fun end(x: PromptResponse) { if (!done) { done = true; r.complete(x) } }
            val now = java.time.LocalDateTime.now()
            val v = p.defaultValue ?: ""
            fun time(then: (String) -> Unit) {
                val t = Regex("(\\d\\d):(\\d\\d)").find(v)?.destructured?.let { (a, b) -> a.toInt() to b.toInt() } ?: (now.hour to now.minute)
                android.app.TimePickerDialog(host, { _, a, b -> then("%02d:%02d".format(a, b)) }, t.first, t.second, true).apply { setOnDismissListener { main.post { end(p.dismiss()) } } }.show()
            }
            fun date(then: (java.time.LocalDate) -> Unit) {
                val d = Regex("(\\d{4})-(\\d\\d)(?:-(\\d\\d))?").find(v)?.let { m -> runCatching { java.time.LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].ifEmpty { "1" }.toInt()) }.getOrNull() } ?: now.toLocalDate()
                var going = false
                android.app.DatePickerDialog(host, { _, a, b, c -> going = true; then(java.time.LocalDate.of(a, b + 1, c)) }, d.year, d.monthValue - 1, d.dayOfMonth).apply { setOnDismissListener { main.post { if (!going) end(p.dismiss()) } } }.show()
            }
            when (p.type) {
                DateTimePrompt.Type.TIME -> time { end(p.confirm(it)) }
                DateTimePrompt.Type.DATETIME_LOCAL -> date { d -> time { end(p.confirm("${d}T$it")) } }
                DateTimePrompt.Type.MONTH -> date { end(p.confirm(it.toString().take(7))) }
                DateTimePrompt.Type.WEEK -> date { val w = java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR; end(p.confirm("%d-W%02d".format(it.get(java.time.temporal.IsoFields.WEEK_BASED_YEAR), it.get(w)))) }
                else -> date { end(p.confirm(it.toString())) }
            }
            return r
        }
        override fun onFilePrompt(s: GeckoSession, p: FilePrompt): GeckoResult<PromptResponse> {
            val r = GeckoResult<PromptResponse>()
            val types = p.mimeTypes.orEmpty().flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { if (it.startsWith(".")) MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.drop(1)) else it }.distinct()
            val i = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(types.singleOrNull() ?: "*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.type == FilePrompt.Type.MULTIPLE)
            if (types.size > 1) i.putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
            host.pick(i) { uris -> if (uris.isEmpty()) r.complete(p.dismiss()) else work.execute { val f = uris.mapNotNull(::local); main.post { r.complete(if (f.isEmpty()) p.dismiss() else p.confirm(host, f.toTypedArray())) } } }
            return r
        }
        override fun onAuthPrompt(s: GeckoSession, p: AuthPrompt): GeckoResult<PromptResponse> {
            val r = GeckoResult<PromptResponse>()
            val t = wait { a -> @Suppress("UNCHECKED_CAST") val x = a as? Pair<String, String>; r.complete(if (x == null) p.dismiss() else if (p.authOptions.flags and AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD != 0) p.confirm(x.second) else p.confirm(x.first, x.second)) }
            tell("AskLogin", id, "token" to t, "host" to (p.authOptions.uri?.toUri()?.host ?: ""))
            return r
        }
        override fun onPopupPrompt(s: GeckoSession, p: PopupPrompt): GeckoResult<PromptResponse> {
            if (!prefs.optBoolean("block_popups", true)) return GeckoResult.fromValue(p.confirm(AllowOrDeny.ALLOW))
            val r = GeckoResult<PromptResponse>()
            tell("PopupBlocked", null, "from" to id, "token" to wait { r.complete(p.confirm(if (it == true) AllowOrDeny.ALLOW else AllowOrDeny.DENY)) }, "url" to (p.targetUri ?: ""))
            return r
        }
        override fun onSharePrompt(s: GeckoSession, p: SharePrompt): GeckoResult<PromptResponse> {
            host.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, listOfNotNull(p.text, p.uri).joinToString("\n")), p.title))
            return GeckoResult.fromValue(p.confirm(SharePrompt.Result.SUCCESS))
        }
    }
    /** Gecko uploads only from files of its own app. */
    private fun local(uri: Uri): Uri? = runCatching {
        var name = host.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "plik"
        name = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val root = File(host.cacheDir, "uploads")
        root.listFiles()?.forEach { if (it.lastModified() < System.currentTimeMillis() - 86_400_000) it.deleteRecursively() }
        val f = File(File(root, System.nanoTime().toString()).apply { mkdirs() }, name)
        host.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        Uri.fromFile(f)
    }.getOrNull()

    // ---------------------------------------------------------------- the helper inside pages: icon, dark look, cookies

    private fun helper(s: GeckoSession, id: Int, p: Page) = runtime.webExtensionController.ensureBuiltIn("resource://android/assets/extensions/frostguard/", "guard@frost.browser").accept { ext ->
        if (ext == null) return@accept
        s.webExtensionController.setMessageDelegate(ext, object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                if (!port.sender.isTopLevel) return
                p.port = port
                port.setDelegate(object : WebExtension.PortDelegate {
                    override fun onPortMessage(m: Any, port: WebExtension.Port) { if (m is JSONObject && m.optString("k") == "icon" && !p.private) icon(id, m.optString("page"), m.optString("url")) }
                    override fun onDisconnect(port: WebExtension.Port) { if (p.port === port) p.port = null }
                })
                look(p)
            }
        }, "frostPage")
    }
    private fun look(p: Page) { p.port?.postMessage(JSONObject().put("cmd", "look").put("dark", p.dark || (prefs.optBoolean("dark_pages") && screen.dark)).put("refuse", prefs.optBoolean("refuse_cookies", true))) }
    private fun icon(id: Int, page: String, url: String) = work.execute {
        val b = runCatching { fetch(url)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull() ?: return@execute
        val small = Bitmap.createScaledBitmap(b, 96, 96, true).copy(Bitmap.Config.ARGB_8888, false)
        val px = ByteBuffer.allocate(96 * 96 * 4); small.copyPixelsToBuffer(px)
        Native.icon(id, page, 96, 96, px.array()); screen.requestRender()
    }
    private fun fetch(url: String): ByteArray? {
        if (!url.startsWith("http")) return null
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000; c.setRequestProperty("User-Agent", "Mozilla/5.0")
        return try { if (c.responseCode == 200) c.inputStream.use { i -> i.readNBytesCompat(2_000_000) } else null } finally { c.disconnect() }
    }

    // ---------------------------------------------------------------- files

    private val stopped = HashSet<Long>()
    private fun save(from: InputStream, name: String, type: String, url: String, size: Long, private: Boolean) {
        val id = System.currentTimeMillis()
        fun news(path: String, got: Long, state: String) = main.post {
            Native.event(JSONObject().put("Download", JSONObject().put("id", id).put("name", name).put("path", path).put("url", if (private) "" else url).put("got", got).put("total", if (state == "Done") got else size).put("state", state).put("at", id / 1000).put("private", private)).toString())
            screen.requestRender()
        }
        work.execute {
            var got = 0L; var place: Uri? = null
            val cr = host.contentResolver
            try {
                news("", 0, "Running")
                place = if (Build.VERSION.SDK_INT >= 29) cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, type); put(MediaStore.Downloads.IS_PENDING, 1) })
                    else androidx.core.content.FileProvider.getUriForFile(host, host.packageName + ".files", File(host.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), name))
                val out = cr.openOutputStream(place!!)!!
                var told = 0L
                from.use { i -> out.use { o ->
                    val b = ByteArray(1 shl 16)
                    while (true) {
                        val n = i.read(b); if (n < 0) break
                        o.write(b, 0, n); got += n
                        if (synchronized(stopped) { stopped.remove(id) }) throw InterruptedException()
                        val now = System.currentTimeMillis(); if (now - told > 120) { told = now; news("", got, "Running") }
                    }
                } }
                if (size > 0 && got < size) throw java.io.EOFException()
                if (Build.VERSION.SDK_INT >= 29) cr.update(place, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                news(place.toString(), got, "Done")
            } catch (e: Exception) { place?.let { runCatching { cr.delete(it, null, null) } }; news("", got, "Failed") }
        }
    }

    private fun copy(text: String) { host.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text)) }

    // ---------------------------------------------------------------- the engine

    private fun make(): GeckoRuntime {
        val s = GeckoRuntimeSettings.Builder()
            .contentBlocking(ContentBlocking.Settings.Builder().antiTracking(ContentBlocking.AntiTracking.STRICT).enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.STRICT).safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT).build())
            .automaticFontSizeAdjustment(false).globalPrivacyControlEnabled(true).webManifest(true).build()
        return GeckoRuntime.create(host.applicationContext, s).also { apply(it.settings); AdBlock.apply(it, prefs.optBoolean("block_ads", true)) }
    }
    private fun apply(s: GeckoRuntimeSettings) {
        s.setPreferredColorScheme(when (prefs.optString("theme")) { "Light" -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT; "Dark" -> GeckoRuntimeSettings.COLOR_SCHEME_DARK; else -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM })
        val clean = prefs.optBoolean("clean_links", true)
        val list = prefs.optJSONArray("strip")?.let { a -> Array(a.length()) { a.getString(it) } } ?: emptyArray()
        s.contentBlocking.setQueryParameterStrippingStripList(*list).setQueryParameterStrippingEnabled(clean).setQueryParameterStrippingPrivateBrowsingEnabled(clean)
        s.setLocales(arrayOf(if (tr("pl", "en") == "pl") "pl-PL" else "en-US", "en-US"))
    }

    companion object {
        /** One engine for as long as the app lives. */
        private var engine: GeckoRuntime? = null
        private val OWN = setOf("http", "https", "about", "data", "blob", "resource", "moz-extension", "javascript", "file", "view-source", "wss", "ws")
        fun tr(pl: String, en: String) = if (java.util.Locale.getDefault().language == "pl") pl else en
        fun clip(c: Context): String? = c.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(c)?.toString()
        private fun String.toUri() = Uri.parse(this)
        private fun origin(u: String) = Uri.parse(u).let { if (it.host == null) u else "${it.scheme}://${it.authority}" }
        private fun InputStream.readNBytesCompat(most: Int): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(16384); while (o.size() < most) { val n = read(b); if (n < 0) break; o.write(b, 0, n) }; return o.toByteArray() }
    }
}
