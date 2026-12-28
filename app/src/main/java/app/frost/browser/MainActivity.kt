package app.frost.browser

import android.app.PictureInPictureParams
import android.app.PendingIntent
import android.app.SearchManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.ui.BrowserScreen
import app.frost.browser.ui.Incoming
import app.frost.browser.ui.LocalPalette
import app.frost.browser.ui.LocalSiteIcons
import app.frost.browser.ui.rememberPalette
import app.frost.browser.util.Urls
import app.frost.browser.util.tr
import org.mozilla.geckoview.GeckoResult

class MainActivity : ComponentActivity() {

    private val app get() = application as BrowserApp
    private val incoming = mutableStateOf<Incoming?>(null)
    private val pip = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // with the three navigation buttons Android would wash out everything behind them
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        app.activity = this
        if (savedInstanceState == null) handle(intent)
        // opened fresh from the launcher (after being swiped away): greet on the start screen
        val coldStart = savedInstanceState == null && intent?.action == Intent.ACTION_MAIN
        val icons: (String?) -> androidx.compose.ui.graphics.ImageBitmap? = { app.icons.of(it) }

        setContent {
            CompositionLocalProvider(
                LocalHaptics provides app.haptics,
                LocalPalette provides rememberPalette(app.prefs),
                LocalSiteIcons provides icons,
            ) {
                BrowserScreen(
                    app = app,
                    incoming = incoming.value,
                    onIncomingHandled = { incoming.value = null },
                    coldStart = coldStart,
                    inPip = pip.value,
                )
            }
        }
        shortcuts()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        app.activity = this
        app.tabs.archiveStale()
        app.sync.checkForTabs()
    }

    override fun onPause() {
        super.onPause()
        app.tabs.persist()
    }

    override fun onStop() {
        super.onStop()
        // the floating window was closed: that means stop, not "play on in secret"
        if (pip.value && !isChangingConfigurations) app.media.pause()
    }

    override fun onDestroy() {
        if (app.activity === this) app.activity = null
        super.onDestroy()
    }

    // ---- picture in picture: leaving a fullscreen video keeps it in a small window ----

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val tab = app.tabs.selected ?: return
        if (!tab.fullscreen || !tab.playing) return
        val shape = if (tab.fullscreenWide == false) Rational(9, 16) else Rational(16, 9)
        runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(shape).build()) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pip.value = isInPictureInPictureMode
        // left while already stopped: the window was closed, not opened back up
        if (!isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) app.media.pause()
    }

    // ---- dialogs the engine starts itself (security keys, passkeys) ----

    private var engineResult: GeckoResult<Intent>? = null
    private val engineLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val r = engineResult ?: return@registerForActivityResult
        engineResult = null
        val data = res.data
        if (res.resultCode == RESULT_OK && data != null) r.complete(data) else r.completeExceptionally(RuntimeException("cancelled"))
    }

    fun startForEngine(intent: PendingIntent): GeckoResult<Intent> {
        engineResult?.completeExceptionally(RuntimeException("replaced"))
        val r = GeckoResult<Intent>()
        engineResult = r
        runCatching { engineLauncher.launch(IntentSenderRequest.Builder(intent.intentSender).build()) }
            .onFailure { engineResult = null; r.completeExceptionally(it) }
        return r
    }

    // ---- what other apps and the launcher send ----

    private fun handle(intent: Intent?) {
        when (intent?.action) {
            // only the web: file:, javascript:, about: and the like are not for other apps to open here
            Intent.ACTION_VIEW -> intent.dataString?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }?.let { incoming.value = Incoming.Url(it) }
            Intent.ACTION_WEB_SEARCH -> searchFor(intent.getStringExtra(SearchManager.QUERY))
            Intent.ACTION_PROCESS_TEXT -> searchFor(intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString())
            Intent.ACTION_SEND -> {
                // apps share "Title https://address": open the address
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                val link = text?.let { Regex("https?://\\S+").find(it)?.value }
                if (link != null) incoming.value = Incoming.Url(link) else searchFor(text)
            }
            ACTION_NEW_TAB -> incoming.value = Incoming.Search(private = false)
            ACTION_PRIVATE_TAB -> incoming.value = Incoming.Search(private = true)
            ACTION_SHOW_TAB -> incoming.value = Incoming.ShowTab(intent.getStringExtra(EXTRA_TAB))
            ACTION_DOWNLOADS -> incoming.value = Incoming.Downloads
            ACTION_SITE_NOTIFICATION -> intent.getStringExtra(EXTRA_KEY)?.let { app.siteNotifications.clicked(it) }
        }
    }

    /** Text from outside: an address opens, but never a javascript: or about: one. */
    private fun searchFor(text: String?) {
        val t = text?.trim()?.take(2000)?.takeIf { it.isNotEmpty() } ?: return
        val address = Urls.addressOf(t)?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        incoming.value = Incoming.Url(address ?: Urls.searchUrl(t))
    }

    /** Long press on the app icon. */
    private fun shortcuts() {
        fun one(id: String, label: String, action: String) = ShortcutInfoCompat.Builder(this, id)
            .setShortLabel(label)
            .setIcon(IconCompat.createWithResource(this, R.mipmap.ic_launcher))
            .setIntent(Intent(this, MainActivity::class.java).setAction(action))
            .build()
        runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(
                this, listOf(one("new", tr("Nowa karta"), ACTION_NEW_TAB), one("private", tr("Karta prywatna"), ACTION_PRIVATE_TAB), one("downloads", tr("Pobrane"), ACTION_DOWNLOADS)),
            )
        }
    }

    companion object {
        const val ACTION_NEW_TAB = "app.frost.browser.NEW_TAB"
        const val ACTION_PRIVATE_TAB = "app.frost.browser.PRIVATE_TAB"
        const val ACTION_SHOW_TAB = "app.frost.browser.SHOW_TAB"
        const val ACTION_DOWNLOADS = "app.frost.browser.DOWNLOADS"
        const val ACTION_SITE_NOTIFICATION = "app.frost.browser.SITE_NOTIFICATION"
        const val EXTRA_TAB = "tab"
        const val EXTRA_KEY = "key"
    }
}
