package app.frost.browser.engine

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.frost.browser.util.Prefs
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/**
 * Ad blocking with uBlock Origin. It is not bundled: on first start Frost installs the
 * signed copy from addons.mozilla.org (the same file Firefox users get), keeps it on in
 * private tabs too, and checks for a newer version once a day. uBlock keeps its own
 * filter lists fresh. Turning the setting off only disables it, so turning it back on
 * is instant and offline.
 */
class AdBlock(private val prefs: Prefs) {

    enum class Status { Off, Installing, Active, Failed }

    var status by mutableStateOf(Status.Off)
        private set

    /** uBlock's own dashboard (filter lists, "my filters", allow-list). */
    var optionsUrl by mutableStateOf<String?>(null)
        private set

    private var runtime: GeckoRuntime? = null
    private var installing = false
    private var retries = 0
    private val main = Handler(Looper.getMainLooper())

    fun start(runtime: GeckoRuntime) {
        this.runtime = runtime
        runtime.webExtensionController.promptDelegate = object : WebExtensionController.PromptDelegate {
            // Only uBlock is ever installed this way; anything else is refused.
            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<out String>,
                origins: Array<out String>,
                dataCollectionPermissions: Array<out String>,
            ): GeckoResult<WebExtension.PermissionPromptResponse> {
                val ours = extension.id == ID
                return GeckoResult.fromValue(WebExtension.PermissionPromptResponse(ours, ours, false))
            }

            override fun onUpdatePrompt(
                extension: WebExtension,
                newPermissions: Array<out String>,
                newOrigins: Array<out String>,
                newDataCollectionPermissions: Array<out String>,
            ): GeckoResult<AllowOrDeny> =
                GeckoResult.fromValue(if (extension.id == ID) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
        }
        apply()
    }

    /** Brings the extension in line with the setting (called on start and when it changes). */
    fun apply() {
        val rt = runtime ?: return
        rt.webExtensionController.list().accept(
            { list -> onListed(list?.firstOrNull { it.id == ID }) },
            { e -> Log.w(TAG, "Could not list extensions", e); status = Status.Failed },
        )
    }

    private fun onListed(ext: WebExtension?) {
        val c = runtime?.webExtensionController ?: return
        when {
            !prefs.blockAds -> {
                status = Status.Off
                if (ext != null && ext.metaData.enabled) c.disable(ext, WebExtensionController.EnableSource.USER)
            }
            ext == null -> install()
            !ext.metaData.enabled -> c.enable(ext, WebExtensionController.EnableSource.USER).accept(
                { e -> if (e != null) ready(e) },
                { status = Status.Failed },
            )
            else -> ready(ext)
        }
    }

    private fun install() {
        val c = runtime?.webExtensionController ?: return
        if (installing) return
        installing = true
        status = Status.Installing
        c.install(XPI).accept(
            { ext ->
                installing = false
                retries = 0
                Log.i(TAG, "uBlock Origin ${ext?.metaData?.version} installed")
                if (ext != null) ready(ext) else status = Status.Failed
            },
            { e ->
                installing = false
                status = Status.Failed
                Log.w(TAG, "uBlock Origin install failed", e)
                // Right after start Gecko's network often isn't up yet (unknown host): try again soon.
                if (retries++ < 8) main.postDelayed({ if (prefs.blockAds && status == Status.Failed) apply() }, 5_000L * retries)
            },
        )
    }

    private fun ready(ext: WebExtension) {
        val c = runtime?.webExtensionController ?: return
        status = Status.Active
        optionsUrl = ext.metaData.optionsPageUrl
        if (!ext.metaData.allowedInPrivateBrowsing) c.setAllowedInPrivateBrowsing(ext, true)
        val now = System.currentTimeMillis()
        if (now - prefs.adBlockChecked > 24 * 3_600_000L) {
            prefs.adBlockChecked = now
            c.update(ext).accept({ e -> e?.let { optionsUrl = it.metaData.optionsPageUrl } }, { })
        }
    }

    /** Try again now (e.g. the user opened settings after an offline first start). */
    fun retry() {
        if (status == Status.Failed) { retries = 0; apply() }
    }

    companion object {
        private const val TAG = "FrostAdBlock"
        const val ID = "uBlock0@raymondhill.net"
        private const val XPI = "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"
    }
}
