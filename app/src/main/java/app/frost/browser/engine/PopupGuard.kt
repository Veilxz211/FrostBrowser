package app.frost.browser.engine

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.frost.browser.util.Prefs
import java.util.WeakHashMap
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.NavigationDelegate.LoadRequest
import org.mozilla.geckoview.WebExtension

/**
 * Pop-up and redirect blocker, on top of uBlock and Gecko's own "no window.open without a tap".
 *
 *  - A new window on the same site, or for the exact link / button the user tapped, opens.
 *  - A new window on another site that the tap was not for (a tap anywhere on the page that a
 *    script turns into an ad tab, the "pop-under") is blocked.
 *  - A page that sends the tab to another site on its own, long after it loaded and without
 *    the user touching it, is stopped.
 *
 * What was blocked is shown in a small chip with "Open" and "Always allow on this site".
 * Taps are reported by the tiny built-in extension in assets/extensions/frostguard; nothing
 * is stored except the allow-list of sites in settings.
 */
class PopupGuard(private val prefs: Prefs, private val pages: PageHelper) {

    class Blocked(val tabId: String, val url: String, val site: String, val redirect: Boolean, val count: Int)

    /** The latest thing blocked, for the chip. */
    var blocked by mutableStateOf<Blocked?>(null)
        private set

    private class Tap(val url: String?, val button: Boolean, val at: Long)

    private val taps = WeakHashMap<GeckoSession, Tap>()
    private var extension: WebExtension? = null
    private val pending = mutableListOf<GeckoSession>()
    private val main = Handler(Looper.getMainLooper())

    /** When the user last touched the page at all (from the view, not the page). */
    var lastTouch = 0L

    fun install(runtime: GeckoRuntime) {
        runtime.webExtensionController.ensureBuiltIn(URL, ID).accept(
            { ext ->
                extension = ext
                ext?.let { runtime.webExtensionController.setAllowedInPrivateBrowsing(it, true) }
                pending.forEach { attach(it) }
                pending.clear()
            },
            { e -> Log.e(TAG, "Could not install the pop-up guard", e) },
        )
    }

    fun attach(session: GeckoSession) {
        val ext = extension ?: run { pending += session; return }
        session.webExtensionController.setMessageDelegate(ext, delegate, NATIVE_APP)
        session.webExtensionController.setMessageDelegate(ext, pages.delegate, PageHelper.NATIVE_APP)
    }

    private val delegate = object : WebExtension.MessageDelegate {
        override fun onMessage(nativeApp: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any>? {
            val s = sender.session ?: return null
            val m = message as? JSONObject ?: return null
            val kind = m.optString("k")
            taps[s] = Tap(m.optString("url").takeIf { kind == "link" && it.isNotEmpty() }, kind == "button", System.currentTimeMillis())
            return null
        }
    }

    fun dismiss() { blocked = null }

    // ---- decisions (called from TabManager.onLoadRequest) -------------------------------

    /** A page wants a new window. Null = no opinion (let it open). */
    fun onNewWindow(tab: Tab, session: GeckoSession, request: LoadRequest): GeckoResult<AllowOrDeny>? {
        if (!prefs.blockPopups) return null
        val url = request.uri
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val from = siteOf(tab.url)
        if (from != null && from in prefs.popupSites) return null
        if (from != null && siteOf(url) == from) return null
        if (!request.hasUserGesture) return block(tab, url, redirect = false)

        // The tap message and the load request race each other a little: wait briefly for it.
        val result = GeckoResult<AllowOrDeny>()
        val started = System.currentTimeMillis()
        fun decide() {
            val tap = taps[session]
            val fresh = tap != null && tap.at >= started - 1_500
            when {
                fresh && (tap!!.button || same(tap.url, url)) -> result.complete(AllowOrDeny.ALLOW)
                fresh || System.currentTimeMillis() - started >= 350 -> {
                    record(tab, url, redirect = false)
                    result.complete(AllowOrDeny.DENY)
                }
                else -> main.postDelayed({ decide() }, 40)
            }
        }
        decide()
        return result
    }

    /** The page is sending this tab somewhere. Null = fine. */
    fun onNavigate(tab: Tab, request: LoadRequest, loadedAt: Long): GeckoResult<AllowOrDeny>? {
        if (!prefs.blockPopups) return null
        if (request.hasUserGesture || request.isRedirect || request.isDirectNavigation) return null
        val url = request.uri
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val from = siteOf(tab.committedUrl ?: return null) ?: return null
        if (from in prefs.popupSites || siteOf(url) == from) return null
        val now = System.currentTimeMillis()
        // Pages that forward you while loading (link shorteners, sign-in) are normal.
        if (loadedAt == 0L || now - loadedAt < 4_000) return null
        // So is a page reacting to something you just did (a payment, a form).
        if (now - lastTouch < 10_000) return null
        return block(tab, url, redirect = true)
    }

    private fun block(tab: Tab, url: String, redirect: Boolean): GeckoResult<AllowOrDeny> {
        record(tab, url, redirect)
        return GeckoResult.fromValue(AllowOrDeny.DENY)
    }

    private fun record(tab: Tab, url: String, redirect: Boolean) {
        val prev = blocked?.takeIf { it.tabId == tab.id }
        blocked = Blocked(tab.id, url, siteOf(tab.url) ?: "", redirect, (prev?.count ?: 0) + 1)
        Log.i(TAG, "Blocked ${if (redirect) "redirect" else "pop-up"} to $url")
    }

    private fun same(a: String?, b: String): Boolean =
        a != null && a.substringBefore('#').trimEnd('/') == b.substringBefore('#').trimEnd('/')

    companion object {
        private const val TAG = "FrostGuard"
        private const val ID = "guard@frost.browser"
        private const val URL = "resource://android/assets/extensions/frostguard/"
        private const val NATIVE_APP = "frostGuard"

        /** "news.bbc.co.uk" -> "bbc.co.uk", "m.example.com" -> "example.com". Good enough for same-site checks. */
        fun siteOf(url: String): String? {
            val host = runCatching { android.net.Uri.parse(url).host }.getOrNull()?.lowercase()?.removePrefix("www.") ?: return null
            if (host.isEmpty()) return null
            if (host.all { it.isDigit() || it == '.' } || ':' in host) return host
            val parts = host.split('.')
            if (parts.size <= 2) return host
            val second = parts[parts.size - 2]
            val tld = parts.last()
            val takeThree = tld.length == 2 && (second.length <= 3 || second in setOf("gov", "org", "net", "edu", "com", "co"))
            return parts.takeLast(if (takeThree) 3 else 2).joinToString(".")
        }
    }
}
