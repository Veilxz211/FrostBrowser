package app.frost.browser

import android.app.Application
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
    val downloads by lazy { app.frost.browser.engine.Downloads(this) { runtime } }
    val favorites by lazy { app.frost.browser.util.Favorites(this) }
    /** Frost on the user's computer, in the same network. */
    val computer by lazy { app.frost.browser.sync.Computer(this) }
    val adBlock by lazy { app.frost.browser.engine.AdBlock(prefs) }
    val popupGuard by lazy { app.frost.browser.engine.PopupGuard(prefs, pages) }
    val pages by lazy {
        app.frost.browser.engine.PageHelper().also { it.lookOf = { url -> app.frost.browser.engine.PageHelper.Look(prefs.isDark(app.frost.browser.engine.PopupGuard.siteOf(url)), prefs.refuseCookies) } }
    }
    val media by lazy { app.frost.browser.engine.Media(this) }
    val icons by lazy { app.frost.browser.engine.SiteIcons(this) { runtime } }
    val siteNotifications by lazy { app.frost.browser.engine.SiteNotifications(this, icons) }

    /** Private tabs wait for a fingerprint (see [Prefs.lockPrivate]). */
    var privateLocked by androidx.compose.runtime.mutableStateOf(false)

    /** The page on screen was made dark: a light veil over it would turn muddy, so the app goes dark with it. */
    var overDarkPage by androidx.compose.runtime.mutableStateOf(false)

    /** The screen on display, for things only an activity can start (security keys). */
    var activity: MainActivity? = null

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
            .globalPrivacyControlEnabled(prefs.globalPrivacyControl)
            .webManifest(true)
            .build()
        GeckoRuntime.create(this, settings).also {
            if (sync.available) webChannel.install(it)
            popupGuard.install(it)
            adBlock.start(it)
            applyDns(it.settings)
            applyLinkCleaning(it.settings)
            it.webNotificationDelegate = siteNotifications
            // a tapped web notification may open its page
            it.serviceWorkerDelegate = GeckoRuntime.ServiceWorkerDelegate { url -> org.mozilla.geckoview.GeckoResult.fromValue(tabs.openForWorker(url)) }
            // security keys (USB, NFC) and passkeys need a system dialog
            it.activityDelegate = GeckoRuntime.ActivityDelegate { intent ->
                activity?.startForEngine(intent) ?: org.mozilla.geckoview.GeckoResult.fromException(IllegalStateException("no activity"))
            }
            if (!prefs.permissionsReset) {
                // up to 0.13 every permission was refused, and Gecko remembers refusals for good
                it.storageController.clearData(org.mozilla.geckoview.StorageController.ClearFlags.PERMISSIONS)
                prefs.permissionsReset = true
            }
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
            tm.media = media
            pages.onIcon = { session, page, icon -> if (tm.tabOf(session)?.private == false) icons.learn(page, icon) }
            tm.onVisit = { url, typed -> if (prefs.recordHistory) { sync.recordVisit(url, typed); computer.visited() } }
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
        s.setGlobalPrivacyControl(prefs.globalPrivacyControl)
        applyDns(s)
        applyLinkCleaning(s)
        app.frost.browser.ai.Summarizer.replyLanguage = prefs.language.english
        app.frost.browser.util.I18n.language = prefs.language
    }

    /** Drops the parameters that only follow people around, before the page is even asked for. */
    private fun applyLinkCleaning(s: GeckoRuntimeSettings) {
        Urls.cleanShared = prefs.cleanLinks
        s.contentBlocking
            .setQueryParameterStrippingStripList(*Urls.trackingParams)
            .setQueryParameterStrippingEnabled(prefs.cleanLinks)
            .setQueryParameterStrippingPrivateBrowsingEnabled(prefs.cleanLinks)
    }

    /** Encrypted DNS, so the network (or its operator) can't list the sites visited. Falls back to the system's when it is down. */
    private fun applyDns(s: GeckoRuntimeSettings) {
        val dns = prefs.secureDns
        if (dns.url.isNotEmpty()) s.setTrustedRecursiveResolverUri(dns.url)
        s.setTrustedRecursiveResolverMode(if (dns.url.isEmpty()) GeckoRuntimeSettings.TRR_MODE_OFF else GeckoRuntimeSettings.TRR_MODE_FIRST)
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

    private fun colorScheme(t: ThemeMode) = if (prefs.darkPages) GeckoRuntimeSettings.COLOR_SCHEME_DARK else when (t) {
        ThemeMode.System -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
        ThemeMode.Light -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
        ThemeMode.Dark -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
    }
}
