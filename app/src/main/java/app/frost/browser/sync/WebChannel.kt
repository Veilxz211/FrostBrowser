package app.frost.browser.sync

import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import mozilla.appservices.fxaclient.contentUrl
import mozilla.components.service.fxa.FxaAuthData
import mozilla.components.service.fxa.sync.toSyncEngines
import mozilla.components.service.fxa.toAuthType
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

/**
 * Firefox Accounts "WebChannel": accounts.firefox.com talks to the browser by
 * firing `WebChannelMessageToChrome` DOM events. A tiny built-in extension
 * (assets/extensions/fxawebchannel) forwards them here over native messaging
 * and dispatches our replies back as `WebChannelMessageToContent`.
 *
 * Protocol: https://github.com/mozilla/fxa/blob/main/packages/fxa-content-server/docs/relier-communication-protocols/fx-webchannel.md
 * Mirrors Mozilla's own FxaWebChannelFeature, without the rest of their browser stack.
 */
class WebChannel(private val sync: SyncService) {

    companion object {
        private const val TAG = "FrostWebChannel"
        private const val EXTENSION_ID = "fxa@frost.browser"
        private const val EXTENSION_URL = "resource://android/assets/extensions/fxawebchannel/"
        private const val NATIVE_APP = "frostWebchannel"
        private const val CHANNEL_ID = "account_updates"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var extension: WebExtension? = null
    private val pending = mutableListOf<GeckoSession>()

    fun install(runtime: GeckoRuntime) {
        runtime.webExtensionController.ensureBuiltIn(EXTENSION_URL, EXTENSION_ID).accept(
            { ext ->
                extension = ext
                pending.forEach { attach(it) }
                pending.clear()
            },
            { e -> Log.e(TAG, "Could not install the WebChannel extension", e) },
        )
    }

    /** Must be called for every session, so sign-in works in any tab. */
    fun attach(session: GeckoSession) {
        val ext = extension ?: run { pending += session; return }
        session.webExtensionController.setMessageDelegate(ext, delegate, NATIVE_APP)
    }

    private val delegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, port: WebExtension.Port) = handle(message, port)
                override fun onDisconnect(port: WebExtension.Port) = Unit
            })
        }

        override fun onMessage(nativeApp: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any>? = null
    }

    private fun allowed(port: WebExtension.Port): Boolean {
        val sender = runCatching { Uri.parse(port.sender.url) }.getOrNull() ?: return false
        val expected = Uri.parse(sync.serverConfig.server.contentUrl())
        return sender.scheme == "https" && sender.userInfo.isNullOrEmpty() &&
            sender.host == expected.host && sender.port == expected.port
    }

    private fun handle(message: Any, port: WebExtension.Port) {
        if (!allowed(port)) {
            Log.w(TAG, "Ignoring WebChannel message from ${port.sender.url}")
            return
        }
        val payload = (message as? JSONObject)?.optJSONObject("message") ?: return
        val command = payload.optString("command")
        val messageId = payload.optString("messageId", "")
        val data = payload.optJSONObject("data")
        val manager = sync.manager

        when (command) {
            "fxaccounts:fxa_status" -> {
                val capabilities = JSONObject()
                    .put("engines", JSONArray().apply { SyncService.ENGINES.forEach { put(it.nativeName) } })
                    .put("choose_what_to_sync", true)
                    .put("can_link_account_uid", true)
                val signedIn = manager.authenticatedAccount()?.getSignedInUserForWebChannel()
                reply(
                    port, command, messageId,
                    JSONObject()
                        .put("capabilities", capabilities)
                        .put("signedInUser", signedIn?.let { JSONObject(it) } ?: JSONObject.NULL),
                )
            }

            "fxaccounts:can_link_account" -> {
                val profile = manager.accountProfile()
                val ok = when {
                    profile == null -> true
                    data != null && data.optString("uid").isNotEmpty() -> data.optString("uid") == profile.uid
                    else -> data?.optString("email") == profile.email
                }
                reply(port, command, messageId, JSONObject().put("ok", ok))
            }

            "fxaccounts:login" -> data?.let { d ->
                scope.launch { runCatching { manager.handleWebChannelLogin(d.toString()) } }
            }

            "fxaccounts:oauth_login" -> data?.let { d ->
                val code = d.optString("code")
                val state = d.optString("state")
                if (code.isEmpty() || state.isEmpty()) return
                val declined = d.optJSONArray("declinedSyncEngines")?.let { arr ->
                    List(arr.length()) { arr.optString(it) }.filter { it.isNotEmpty() }
                }
                scope.launch {
                    runCatching {
                        manager.finishAuthentication(
                            FxaAuthData(
                                authType = d.optString("action").toAuthType(),
                                code = code,
                                state = state,
                                declinedEngines = declined?.toSyncEngines(),
                            )
                        )
                    }.onFailure { Log.e(TAG, "finishAuthentication failed", it) }
                }
            }

            "fxaccounts:change_password" -> data?.let { d ->
                scope.launch { runCatching { manager.handleWebChannelPasswordChange(d.toString()) } }
            }

            "fxaccounts:logout", "fxaccounts:delete" -> sync.signOut()

            "fxaccounts:sync_preferences" -> port.postMessage(
                JSONObject().put("id", CHANNEL_ID)
                    .put("message", JSONObject().put("data", JSONObject().put("ok", manager.authenticatedAccount() != null)))
            )

            else -> Log.d(TAG, "Unhandled WebChannel command: $command")
        }
    }

    private fun reply(port: WebExtension.Port, command: String, messageId: String, data: JSONObject) {
        port.postMessage(
            JSONObject()
                .put("id", CHANNEL_ID)
                .put("message", JSONObject().put("messageId", messageId).put("command", command).put("data", data))
        )
    }
}
