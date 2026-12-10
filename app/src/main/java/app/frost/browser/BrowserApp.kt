package app.frost.browser

import android.app.Application
import android.os.Build
import app.frost.browser.engine.TabManager
import app.frost.browser.haptics.Haptics
import app.frost.browser.sync.PasswordStorageDelegate
import app.frost.browser.sync.SyncService
import app.frost.browser.sync.WebChannel
import app.frost.browser.util.Prefs
import app.frost.browser.util.ThemeMode
import app.frost.browser.util.Tracking
import app.frost.browser.util.Urls
import mozilla.components.lib.fetch.httpurlconnection.HttpURLConnectionClient
import mozilla.components.support.AppServicesInitializer
import mozilla.components.support.rusthttp.RustHttpConfig
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings

class BrowserApp : Application() {

    val prefs by lazy { Prefs(this) }
    val haptics by lazy { Haptics(this, prefs) }
    val sync by lazy { SyncService(this) }
    val webChannel by lazy { WebChannel(sync) }
    val downloads by lazy { app.frost.browser.engine.Downloads(this) }
    val favorites by lazy { app.frost.browser.util.Favorites(this) }
    val adBlock by lazy { app.frost.browser.engine.AdBlock(prefs) }
    val popupGuard by lazy { app.frost.browser.engine.PopupGuard(prefs) }

    // Created lazily: Gecko content processes also run Application.onCreate,
    // and only the main process may own the runtime.
    val runtime: GeckoRuntime by lazy {
        val settings = GeckoRuntimeSettings.Builder()
            .consoleOutput(false)
            .aboutConfigEnabled(true)
            .contentBlocking(
                ContentBlocking.Settings.Builder()
                    .antiTracking(antiTracking(prefs.tracking))
                    .enhancedTrackingProtectionLevel(etpLevel(prefs.tracking))
                    .safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)
                    .build()
            )
            .allowInsecureConnections(if (prefs.httpsOnly) GeckoRuntimeSettings.HTTPS_ONLY else GeckoRuntimeSettings.ALLOW_ALL)
            .preferredColorScheme(colorScheme(prefs.theme))
            .loginAutofillEnabled(true)
            .locales(prefs.language.tags)
            .automaticFontSizeAdjustment(false)
            .fontSizeFactor(prefs.textSize.factor)
            .forceUserScalableEnabled(prefs.forceZoom)
            .javaScriptEnabled(prefs.javaScript)
            .build()
        GeckoRuntime.create(this, settings).also {
            if (sync.available) webChannel.install(it)
            popupGuard.install(it)
            adBlock.start(it)
            it.autocompleteStorageDelegate = PasswordStorageDelegate(sync.logins) { prefs.savePasswords }
        }
    }

    val tabs: TabManager by lazy {
        TabManager(this, runtime, prefs).also { tm ->
            tm.onSessionCreated = {
                if (sync.available) webChannel.attach(it)
                popupGuard.attach(it)
            }
            tm.popupGuard = popupGuard
            tm.onVisit = { url, typed -> if (prefs.recordHistory) sync.recordVisit(url, typed) }
            tm.onTitle = { url, title -> if (prefs.recordHistory) sync.recordTitle(url, title) }
            tm.isVisited = { urls -> sync.history.getVisited(urls) }
            tm.onDownload = { response, private -> downloads.start(response, private) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!isMainProcess()) return
        Urls.engine = prefs.searchEngine
        app.frost.browser.ai.Summarizer.replyLanguage = prefs.language.english
        app.frost.browser.util.I18n.language = prefs.language
        // Must run before any Rust (application-services) call: FxA, places, tabs.
        AppServicesInitializer.init(AppServicesInitializer.Config(crashReporting = null))
        RustHttpConfig.setClient(lazy { HttpURLConnectionClient() })
        sync.start()
    }

    private fun isMainProcess(): Boolean =
        if (Build.VERSION.SDK_INT >= 28) getProcessName() == packageName else true

    /** Re-applies settings the engine already has (called when they change). */
    fun applyEngineSettings() {
        Urls.engine = prefs.searchEngine
        val s = runtime.settings
        s.contentBlocking.setAntiTracking(antiTracking(prefs.tracking))
        s.contentBlocking.setEnhancedTrackingProtectionLevel(etpLevel(prefs.tracking))
        s.setAllowInsecureConnections(if (prefs.httpsOnly) GeckoRuntimeSettings.HTTPS_ONLY else GeckoRuntimeSettings.ALLOW_ALL)
        s.setPreferredColorScheme(colorScheme(prefs.theme))
        s.setLocales(prefs.language.tags)
        s.setFontSizeFactor(prefs.textSize.factor)
        s.setForceUserScalableEnabled(prefs.forceZoom)
        s.setJavaScriptEnabled(prefs.javaScript)
        app.frost.browser.ai.Summarizer.replyLanguage = prefs.language.english
        app.frost.browser.util.I18n.language = prefs.language
    }


    /** While a private tab is on screen, pages are asked for their dark look (prefers-color-scheme: dark). */
    fun setPrivateLook(private: Boolean) {
        runtime.settings.setPreferredColorScheme(
            if (private) GeckoRuntimeSettings.COLOR_SCHEME_DARK else colorScheme(prefs.theme)
        )
    }

    private fun antiTracking(t: Tracking) =
        if (t == Tracking.Strict) ContentBlocking.AntiTracking.STRICT else ContentBlocking.AntiTracking.DEFAULT

    private fun etpLevel(t: Tracking) =
        if (t == Tracking.Strict) ContentBlocking.EtpLevel.STRICT else ContentBlocking.EtpLevel.DEFAULT

    private fun colorScheme(t: ThemeMode) = when (t) {
        ThemeMode.System -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
        ThemeMode.Light -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
        ThemeMode.Dark -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
    }
}
