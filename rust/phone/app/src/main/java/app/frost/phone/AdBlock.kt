package app.frost.phone

import android.os.Handler
import android.os.Looper
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/** uBlock Origin, the signed copy from addons.mozilla.org. It keeps its own lists fresh. */
object AdBlock {
    private const val ID = "uBlock0@raymondhill.net"
    private const val XPI = "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"
    private var wanted = true
    private var tries = 0
    private var busy = false

    fun apply(rt: GeckoRuntime, on: Boolean) {
        wanted = on
        val c = rt.webExtensionController
        c.promptDelegate = object : WebExtensionController.PromptDelegate {
            // nothing else is ever installed
            override fun onInstallPromptRequest(e: WebExtension, a: Array<out String>, b: Array<out String>, d: Array<out String>): GeckoResult<WebExtension.PermissionPromptResponse> = GeckoResult.fromValue(WebExtension.PermissionPromptResponse(e.id == ID, e.id == ID, false))
            override fun onUpdatePrompt(e: WebExtension, a: Array<out String>, b: Array<out String>, d: Array<out String>): GeckoResult<AllowOrDeny> = GeckoResult.fromValue(if (e.id == ID) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
        }
        c.list().accept({ all ->
            val e = all?.firstOrNull { it.id == ID }
            when {
                e == null -> if (on) install(rt)
                on && !e.metaData.enabled -> c.enable(e, WebExtensionController.EnableSource.USER).accept({ it?.let { x -> ready(c, x) } }, {})
                !on && e.metaData.enabled -> c.disable(e, WebExtensionController.EnableSource.USER)
                on -> { ready(c, e); c.update(e).accept({}, {}) }
            }
        }, {})
    }
    private fun ready(c: WebExtensionController, e: WebExtension) { if (!e.metaData.allowedInPrivateBrowsing) c.setAllowedInPrivateBrowsing(e, true) }
    private fun install(rt: GeckoRuntime) {
        if (busy) return
        busy = true
        rt.webExtensionController.install(XPI).accept({ busy = false; it?.let { e -> ready(rt.webExtensionController, e) } }, {
            busy = false
            // right after the start the network often isn't there yet
            if (tries++ < 8) Handler(Looper.getMainLooper()).postDelayed({ if (wanted) install(rt) }, 5000L * tries)
        })
    }
}
