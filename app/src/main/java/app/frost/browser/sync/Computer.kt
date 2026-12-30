package app.frost.browser.sync

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.frost.browser.BrowserApp
import app.frost.browser.util.Favorite
import app.frost.browser.util.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.concept.storage.VisitType
import mozilla.components.lib.dataprotect.SecureAbove22Preferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Frost on the user's computer: open tabs, history, favourites, pages and the clipboard, straight over the
 * home network ([Link] is the line itself). It listens only while Frost is on screen, and only once
 * there is a computer to talk to or the user is just about to connect one.
 */
class Computer(private val app: BrowserApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sp = app.getSharedPreferences("frost_computer", Context.MODE_PRIVATE)
    /** The key the two share lies here, sealed by the phone's keystore. */
    private val safe by lazy { SecureAbove22Preferences(app, "frost_computer_key") }
    private var link: Link? = null
    private var visible = false
    private var lock: WifiManager.MulticastLock? = null

    // ---- for the screen
    var peer by mutableStateOf(load()); private set
    var up by mutableStateOf(false); private set
    var seen by mutableStateOf(sp.getLong("seen", 0L)); private set
    var tabs by mutableStateOf(readTabs(sp.getString("tabs", null)?.let { runCatching { JSONArray(it) }.getOrNull() })); private set
    /** Waiting for a computer to find this phone. */
    var waiting by mutableStateOf(false); private set
    /** The computer's name, the digits, and whether they were already confirmed here. */
    var code by mutableStateOf<Triple<String, String, Boolean>?>(null); private set
    var failed by mutableStateOf(false); private set

    // ---- what the two last agreed on
    private var told: Long? = null
    private var rev = 0L
    private var quiet = false
    private var out = JSONArray(sp.getString("out", "[]"))
    private var took = JSONArray(sp.getString("took", "[]"))
    private var local: List<SyncService.LocalTab> = emptyList()
    private var tabsJob: Job? = null
    private var visitsJob: Job? = null

    init { app.favorites.onChange = { if (!quiet) tellFavorites() } }

    private fun load(): Link.Peer? {
        val id = sp.getString("id_pc", null) ?: return null
        val key = runCatching { safe.getString("key") }.getOrNull() ?: return null
        return Link.Peer(id, sp.getString("name_pc", null) ?: "?", key)
    }

    fun onStart() { visible = true; if (peer != null) open() }
    fun onStop() { visible = false; waiting = false; close() }

    private fun open() {
        if (link != null || !visible) return
        val id = sp.getString("id", null) ?: random(8).hex().also { sp.edit().putString("id", it).apply() }
        val name = runCatching { Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()?.ifBlank { null }
            ?: (Build.MANUFACTURER.replaceFirstChar { it.uppercase() } + " " + Build.MODEL)
        // some phones don't let questions asked to everybody through without this
        lock = runCatching { app.getSystemService(WifiManager::class.java).createMulticastLock("frost").apply { setReferenceCounted(false); acquire() } }.getOrNull()
        var mine: Link? = null
        mine = Link(id, name.take(40)) { n -> scope.launch(Dispatchers.Main) { if (link === mine) news(n) } }
        link = mine
        mine.start(peer)
    }
    private fun close() {
        link?.stop(); link = null
        runCatching { lock?.release() }; lock = null
        if (up) { up = false; saw() }
        code = null; told = null
        tabsJob?.cancel(); visitsJob?.cancel()
    }
    private fun saw() { seen = System.currentTimeMillis(); sp.edit().putLong("seen", seen).apply() }

    // ---- meeting

    fun wait(on: Boolean) {
        if (on == waiting) return
        waiting = on; code = null; failed = false
        if (on) open()
        link?.wait(on)
        if (!on && peer == null) close()
    }
    fun answer(yes: Boolean) { link?.answer(yes); code = if (yes) code?.copy(third = true) else null }

    fun disconnect(tell: Boolean = true) {
        if (tell) say(JSONObject().put("k", "forget"))
        // the goodbye goes out first
        val old = link; link = null
        scope.launch { delay(400); old?.stop() }
        close()
        peer = null; tabs = emptyList(); seen = 0L; out = JSONArray(); took = JSONArray()
        val id = sp.getString("id", null)
        sp.edit().clear().putString("id", id).apply()
        runCatching { safe.clear() }
    }

    // ---- what is told

    private fun say(v: JSONObject) { if (up) link?.send(v) }

    /** The open tabs, without private ones. */
    fun publish(all: List<SyncService.LocalTab>) {
        local = all
        if (!up) return
        tabsJob?.cancel()
        tabsJob = scope.launch { delay(500); tellTabs() }
    }
    private fun tellTabs() {
        val list = JSONArray()
        if (app.prefs.shareTabs) local.filter { it.url.startsWith("http") }.sortedByDescending { it.lastUsed }.take(300)
            .forEach { list.put(JSONObject().put("url", it.url).put("title", it.title).put("at", it.lastUsed / 1000)) }
        say(JSONObject().put("k", "tabs").put("tabs", list))
    }

    fun visited() {
        if (!up || visitsJob?.isActive == true) return
        visitsJob = scope.launch { delay(2500); tellVisits() }
    }
    private suspend fun tellVisits() {
        val from = told ?: return
        if (!app.prefs.shareHistory) return
        // the second that is still running may bring more
        val end = System.currentTimeMillis() / 1000
        val chunks = withContext(Dispatchers.IO) {
            runCatching {
                app.sync.history.getDetailedVisits((from + 1) * 1000, end * 1000 - 1, listOf(VisitType.REDIRECT_PERMANENT, VisitType.REDIRECT_TEMPORARY, VisitType.EMBED, VisitType.FRAMED_LINK))
                    .filter { it.url.startsWith("http") && it.url.length < 8000 }
                    .groupBy { it.url }
                    .map { (url, v) -> val last = v.maxBy { it.visitTime }; JSONObject().put("url", url).put("title", last.title.orEmpty().take(300)).put("at", last.visitTime / 1000).put("times", v.size) }
                    .sortedBy { it.getLong("at") }.takeLast(3000).chunked(300)
            }.getOrDefault(emptyList())
        }
        chunks.forEach { say(JSONObject().put("k", "visits").put("list", JSONArray(it))) }
        chunks.lastOrNull()?.lastOrNull()?.let { told = it.getLong("at") }
    }

    private fun tellFavorites() {
        if (!up || !app.prefs.shareFavorites) return
        val list = JSONArray()
        app.favorites.items.forEach { list.put(JSONObject().put("url", it.url).put("title", it.title)) }
        say(JSONObject().put("k", "favs").put("rev", ++rev).put("list", list))
    }

    /** One of the switches in the settings was turned. */
    fun changed() { tellTabs(); tellFavorites(); scope.launch { tellVisits() } }

    /** Something for the computer, kept until it says that it has it. Returns whether it went out right away. */
    private fun give(v: JSONObject): Boolean {
        v.put("id", random(8).hex())
        say(v)
        out.put(v)
        while (out.length() > 50) out.remove(0)
        sp.edit().putString("out", out.toString()).apply()
        return up
    }
    fun sendPage(url: String, title: String): Boolean = give(JSONObject().put("k", "open").put("url", url).put("title", title))
    /** Null: there is no text to send. */
    fun sendClipboard(): Boolean? {
        val text = runCatching { app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(app)?.toString() }.getOrNull()
        if (text.isNullOrBlank() || text.length > 300_000) return null
        return give(JSONObject().put("k", "text").put("text", text))
    }

    // ---- what is heard

    private fun news(n: Link.News) {
        when (n) {
            is Link.News.Code -> { failed = false; code = Triple(n.name, n.code, false) }
            Link.News.NotPaired -> { code = null; failed = true }
            is Link.News.Paired -> {
                runCatching { safe.putString("key", n.peer.key) }
                sp.edit().putString("id_pc", n.peer.id).putString("name_pc", n.peer.name).remove("have").remove("tabs").remove("out").remove("took").apply()
                peer = n.peer; code = null; waiting = false; failed = false
                tabs = emptyList(); out = JSONArray(); took = JSONArray()
            }
            Link.News.Up -> {
                up = true; told = null; saw()
                say(JSONObject().put("k", "me").put("have", sp.getLong("have", 0L)))
                for (i in 0 until out.length()) say(out.getJSONObject(i))
                tellTabs(); tellFavorites()
            }
            Link.News.Down -> { up = false; saw() }
            is Link.News.Msg -> runCatching { heard(n.v) }
        }
    }

    private fun web(u: String) = (u.startsWith("https://") || u.startsWith("http://")) && u.length < 8000

    private fun readTabs(a: JSONArray?): List<RemoteTabItem> = (0 until minOf(a?.length() ?: 0, 300)).mapNotNull { i ->
        val o = a!!.optJSONObject(i) ?: return@mapNotNull null
        val url = o.optString("url")
        if (web(url)) RemoteTabItem(o.optString("title").ifBlank { url }, url, o.optLong("at") * 1000) else null
    }.sortedByDescending { it.lastUsed }

    private fun heard(v: JSONObject) {
        when (val k = v.optString("k")) {
            "me" -> { told = v.optLong("have"); scope.launch { tellVisits() } }
            "tabs" -> { val a = v.getJSONArray("tabs"); tabs = readTabs(a); sp.edit().putString("tabs", a.toString()).apply() }
            "visits" -> takeVisits(v.getJSONArray("list"))
            // (a list from before the last change here would undo it)
            "favs_set" -> if (v.optLong("rev") == rev && app.prefs.shareFavorites) {
                val a = v.getJSONArray("list")
                quiet = true
                app.favorites.replace((0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.takeIf { web(it.optString("url")) }?.let { Favorite(it.getString("url"), it.optString("title")) } })
                quiet = false
                say(JSONObject().put("k", "favs_ok").put("rev", rev))
            }
            "ack" -> {
                val left = JSONArray()
                for (i in 0 until out.length()) out.getJSONObject(i).let { if (it.optString("id") != v.optString("id")) left.put(it) }
                out = left; sp.edit().putString("out", out.toString()).apply()
            }
            "open", "text" -> {
                val id = v.optString("id")
                say(JSONObject().put("k", "ack").put("id", id))
                if (id.isEmpty() || (0 until took.length()).any { took.getString(it) == id }) return
                took.put(id); while (took.length() > 60) took.remove(0)
                sp.edit().putString("took", took.toString()).apply()
                val from = peer?.name.orEmpty()
                if (k == "open") { val url = v.optString("url"); if (web(url)) app.sync.received(listOf(SyncService.ReceivedTab(url, v.optString("title"), from, keep = true))) }
                else {
                    app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Frost", v.optString("text")))
                    Toast.makeText(app, tr("W schowku jest tekst z: %s", from), Toast.LENGTH_SHORT).show()
                }
            }
            "forget" -> { val n = peer?.name.orEmpty(); disconnect(tell = false); Toast.makeText(app, tr("Rozłączono: %s", n), Toast.LENGTH_SHORT).show() }
        }
    }

    private fun takeVisits(a: JSONArray) {
        val all = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { web(it.optString("url")) }
        val now = System.currentTimeMillis() / 1000
        // nobody comes from tomorrow
        val last = all.map { it.optLong("at") }.filter { it < now + 86_400 }.maxOrNull() ?: return
        scope.launch {
            if (app.prefs.shareHistory && app.prefs.recordHistory) withContext(Dispatchers.IO) {
                for (o in all) runCatching { Places.remoteVisit(app.sync.history, o.getString("url"), o.optString("title").ifBlank { null }, minOf(o.optLong("at"), now) * 1000) }
            }
            if (last > sp.getLong("have", 0L)) sp.edit().putLong("have", last).apply()
        }
    }
}
