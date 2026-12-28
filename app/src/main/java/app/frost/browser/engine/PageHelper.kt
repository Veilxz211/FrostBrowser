package app.frost.browser.engine

import java.util.WeakHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

/** One paragraph, heading or list item of an article. */
data class Block(val tag: String, val text: String)

/** The readable part of a page, as the user sees it (signed in, scripts run). */
data class Article(val title: String, val byline: String, val lang: String, val blocks: List<Block>, val rest: String) {
    val text: String get() = if (blocks.isEmpty()) rest else blocks.joinToString("\n\n") { it.text }
    val readable: Boolean get() = blocks.sumOf { it.text.length } > 500
}

/**
 * Talks to the built-in extension's page half (assets/extensions/frostguard/guard.js): learns the
 * site's icon, and on request gets the page's readable text for the reader, summaries and reading
 * aloud. The text stays on the phone unless the user asks for a summary.
 */
class PageHelper {
    /** page address, icon address, private tab? */
    var onIcon: (GeckoSession, page: String, icon: String) -> Unit = { _, _, _ -> }

    /** How a page (by its address) should look and behave: dark made for it, cookies refused. */
    var lookOf: (url: String) -> Look = { Look(false, false) }

    data class Look(val dark: Boolean, val refuseCookies: Boolean)

    /** Tells the open pages again, after a setting or a site's own choice has changed. */
    fun refreshLooks() = ports.values.toList().forEach { sendLook(it) }

    private fun sendLook(port: WebExtension.Port) {
        val look = lookOf(port.sender.url)
        port.postMessage(JSONObject().put("cmd", "look").put("dark", look.dark).put("refuse", look.refuseCookies))
    }

    private val ports = WeakHashMap<GeckoSession, WebExtension.Port>()
    private val waiting = HashMap<Int, CompletableDeferred<Article?>>()
    private var nextId = 1

    val delegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            val session = port.sender.session ?: return
            if (!port.sender.isTopLevel) return
            ports[session] = port
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                    val m = message as? JSONObject ?: return
                    when (m.optString("k")) {
                        "icon" -> onIcon(session, m.optString("page"), m.optString("url"))
                        "read" -> waiting.remove(m.optInt("id"))?.complete(parse(m))
                    }
                }

                override fun onDisconnect(port: WebExtension.Port) {
                    if (ports[session] === port) ports.remove(session)
                }
            })
            sendLook(port)
        }
    }

    suspend fun read(session: GeckoSession?): Article? {
        val port = ports[session ?: return null] ?: return null
        val id = nextId++
        val answer = CompletableDeferred<Article?>()
        waiting[id] = answer
        port.postMessage(JSONObject().put("cmd", "read").put("id", id))
        return withTimeoutOrNull(4_000) { answer.await() }.also { waiting.remove(id) }
    }

    private fun parse(m: JSONObject): Article {
        val arr = m.optJSONArray("blocks")
        val blocks = if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { Block(it.optString("t"), it.optString("x")) }
        }
        // "Headline – Portal" and then the headline again: keep just the headline, once
        val title = m.optString("title")
        val head = blocks.firstOrNull()?.takeIf { it.tag == "h1" && title.contains(it.text, ignoreCase = true) }
        return Article(head?.text ?: title, m.optString("byline"), m.optString("lang"), if (head != null) blocks.drop(1) else blocks, m.optString("text"))
    }

    companion object { const val NATIVE_APP = "frostPage" }
}
