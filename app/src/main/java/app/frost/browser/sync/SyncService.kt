package app.frost.browser.sync

import app.frost.browser.util.tr

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.appservices.fxaclient.FxaServer
import mozilla.components.browser.storage.sync.PlacesBookmarksStorage
import mozilla.components.browser.storage.sync.PlacesHistoryStorage
import mozilla.components.browser.storage.sync.RemoteTabsStorage
import mozilla.components.concept.base.crash.Breadcrumb
import mozilla.components.concept.base.crash.CrashReporting
import mozilla.components.concept.storage.BookmarkNode
import mozilla.components.concept.storage.BookmarkNodeType
import mozilla.components.concept.storage.PageObservation
import mozilla.components.concept.storage.PageVisit
import mozilla.components.concept.storage.VisitInfo
import mozilla.components.concept.storage.VisitType
import mozilla.components.concept.sync.AccountObserver
import mozilla.components.concept.sync.AuthType
import mozilla.components.concept.sync.DeviceCapability
import mozilla.components.concept.sync.DeviceConfig
import mozilla.components.concept.sync.DeviceType
import mozilla.components.concept.sync.FxAEntryPoint
import mozilla.components.concept.sync.OAuthAccount
import mozilla.components.concept.sync.PeriodicSyncConfig
import mozilla.components.concept.sync.Profile
import mozilla.components.concept.sync.SyncConfig
import mozilla.components.concept.sync.SyncEngine
import mozilla.components.service.fxa.FxaService
import mozilla.components.service.fxa.ServerConfig
import mozilla.components.service.fxa.manager.FxaAccountManager
import mozilla.components.service.fxa.manager.SCOPE_SYNC
import mozilla.components.service.fxa.manager.SyncEnginesStorage
import mozilla.components.service.fxa.sync.GlobalSyncableStoreProvider
import mozilla.components.service.fxa.sync.SyncReason
import mozilla.components.service.fxa.sync.SyncStatusObserver
import mozilla.components.lib.dataprotect.SecureAbove22Preferences
import mozilla.components.service.sync.logins.GlobalLoginsDependencyProvider
import mozilla.components.service.sync.logins.SyncableLoginsStorage

/** Where the Firefox account stands, for the settings screen. */
sealed interface AccountState {
    data object Starting : AccountState
    data object SignedOut : AccountState
    data object SigningIn : AccountState
    data class SignedIn(val email: String?, val name: String?) : AccountState
    data object NeedsReauth : AccountState
}

/** Tabs open on one of the user's other devices (e.g. Zen on the PC). */
data class DeviceTabs(val id: String, val deviceName: String, val desktop: Boolean, val tabs: List<RemoteTabItem>) {
    val lastUsed: Long get() = tabs.maxOfOrNull { it.lastUsed } ?: 0L
}
data class RemoteTabItem(val title: String, val url: String, val lastUsed: Long)

/**
 * Firefox Account + Sync (history, bookmarks, open tabs), so Frost shares
 * data with Firefox-based browsers on other devices, e.g. Zen on a PC.
 *
 * Sign-in runs on accounts.firefox.com inside a normal tab; the page talks to
 * us over Mozilla's "WebChannel" protocol (see [WebChannel]).
 */
class SyncService(private val context: Context) {

    companion object {
        /**
         * OAuth client ID, per edition (app/build.gradle.kts). The personal edition uses Firefox
         * for Android's ID – own use only. The public edition has none unless Mozilla issues
         * Frost its own (gradle property frost.fxaClientId); without it there is no account at all.
         */
        val CLIENT_ID: String = app.frost.browser.BuildConfig.FXA_CLIENT_ID
        const val REDIRECT_URL = "urn:ietf:wg:oauth:2.0:oob:oauth-redirect-webchannel"

        val ENGINES = setOf(SyncEngine.History, SyncEngine.Bookmarks, SyncEngine.Tabs, SyncEngine.Passwords)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Is there a Firefox account to sync with in this edition? Without it everything stays on the phone. */
    val available: Boolean = CLIENT_ID.isNotEmpty()

    val serverConfig: ServerConfig = ServerConfig(FxaServer.Release, CLIENT_ID, REDIRECT_URL, null)

    // ---- storages (Rust "places" + "tabs" databases from application-services) ----
    val history: PlacesHistoryStorage by lazy { PlacesHistoryStorage(context) }
    val bookmarks: PlacesBookmarksStorage by lazy { PlacesBookmarksStorage(context) }
    val remoteTabs: RemoteTabsStorage by lazy { RemoteTabsStorage(context, NoCrashReporting) }

    /** Encrypted passwords; the key lives in the Android Keystore-backed prefs. */
    private val securePrefs = lazy { SecureAbove22Preferences(context, "frost_logins") }
    val logins: Lazy<SyncableLoginsStorage> = lazy { SyncableLoginsStorage(context, securePrefs) }

    suspend fun passwordCount(): Long = withContext(Dispatchers.IO) { runCatching { logins.value.count() }.getOrDefault(0L) }

    // ---- UI state ----
    var account by mutableStateOf<AccountState>(AccountState.Starting)
        private set
    var syncing by mutableStateOf(false)
        private set
    var lastSyncedAt by mutableLongStateOf(0L)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set
    val engines = mutableStateMapOf<SyncEngine, Boolean>()

    /** Called on the main thread once sign-in completes (to close the sign-in tab). */
    var onSignedIn: (() -> Unit)? = null

    private val deviceName =
        "Frost · ${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"

    val manager: FxaAccountManager by lazy {
        FxaAccountManager(
            context,
            serverConfig,
            DeviceConfig(
                name = deviceName,
                type = DeviceType.MOBILE,
                capabilities = setOf(DeviceCapability.SEND_TAB),
            ),
            SyncConfig(ENGINES, PeriodicSyncConfig(periodMinutes = 60, initialDelayMinutes = 1)),
            setOf(SCOPE_SYNC),
        )
    }

    private object FrostEntryPoint : FxAEntryPoint {
        override val entryName = "frost-settings"
    }

    fun start() {
        // Workers spawned by the sync manager look the stores up here.
        GlobalSyncableStoreProvider.configureStore(SyncEngine.History to lazy { history })
        GlobalSyncableStoreProvider.configureStore(SyncEngine.Bookmarks to lazy { bookmarks })
        GlobalSyncableStoreProvider.configureStore(SyncEngine.Tabs to lazy { remoteTabs })
        GlobalSyncableStoreProvider.configureStore(
            storePair = SyncEngine.Passwords to logins,
            keyProvider = lazy { logins.value.crypto },
        )
        GlobalLoginsDependencyProvider.initialize(logins)
        refreshEngines()
        if (!available) {
            account = AccountState.SignedOut
            scope.launch { runCatching { history.warmUp() } }
            return
        }

        manager.register(object : AccountObserver {
            override fun onReady(authenticatedAccount: OAuthAccount?) = post {
                account = if (authenticatedAccount != null) signedIn(manager.accountProfile()) else AccountState.SignedOut
            }

            override fun onAuthenticated(account: OAuthAccount, authType: AuthType) = post {
                this@SyncService.account = signedIn(manager.accountProfile())
                lastError = null
                onSignedIn?.invoke()
                syncNow()
            }

            override fun onProfileUpdated(profile: Profile) = post { account = signedIn(profile) }
            override fun onLoggedOut() = post { account = AccountState.SignedOut }
            override fun onAuthenticationProblems() = post { account = AccountState.NeedsReauth }
        })

        // "Send tab" from Zen or Firefox: commands arrive with the account's events
        manager.registerForAccountEvents(
            object : mozilla.components.concept.sync.AccountEventsObserver {
                override fun onEvents(events: List<mozilla.components.concept.sync.AccountEvent>) {
                    val received = events.filterIsInstance<mozilla.components.concept.sync.AccountEvent.DeviceCommandIncoming>()
                        .mapNotNull { it.command as? mozilla.components.concept.sync.DeviceCommandIncoming.TabReceived }
                        .flatMap { c -> c.entries.map { ReceivedTab(it.url, it.title, c.from?.displayName) } }
                        .filter { it.url.startsWith("http://") || it.url.startsWith("https://") }
                    if (received.isNotEmpty()) post { received(received) }
                }
            },
            ProcessLifecycleOwner.get(),
            false,
        )

        manager.registerForSyncEvents(
            object : SyncStatusObserver {
                override fun onStarted() = post { syncing = true }
                override fun onIdle() = post {
                    syncing = false
                    lastSyncedAt = System.currentTimeMillis()
                    lastError = null
                }

                override fun onError(error: Exception?) = post {
                    syncing = false
                    lastError = error?.message ?: tr("Nieznany błąd synchronizacji")
                }
            },
            ProcessLifecycleOwner.get(),
            false,
        )

        scope.launch {
            runCatching { history.warmUp() }
            manager.start()
            if (account == AccountState.Starting) {
                account = if (manager.authenticatedAccount() != null) signedIn(manager.accountProfile()) else AccountState.SignedOut
            }
        }
    }

    private fun signedIn(profile: Profile?) = AccountState.SignedIn(profile?.email, profile?.displayName)

    private fun post(block: () -> Unit) {
        scope.launch { block() }
    }

    /** Returns the accounts.firefox.com URL to open in a tab, or null on failure. */
    suspend fun beginSignIn(): String? {
        if (!available) return null
        account = AccountState.SigningIn
        lastError = null
        val result = runCatching {
            manager.beginAuthentication(entrypoint = FrostEntryPoint, service = FxaService.Sync.identifier)
        }
        val url = result.getOrNull()
        if (url == null) {
            val why = result.exceptionOrNull()
            Log.e("FrostSync", "beginAuthentication failed", why)
            account = AccountState.SignedOut
            lastError = tr("Nie udało się połączyć z kontem Firefox") +
                (why?.let { ": ${it.message ?: it.javaClass.simpleName}" } ?: tr(". Sprawdź internet i spróbuj ponownie."))
        }
        return url
    }

    fun signOut(): Job = scope.launch { if (available) manager.logout() }

    fun syncNow(): Job = scope.launch {
        if (available && manager.authenticatedAccount() != null) manager.syncNow(SyncReason.User)
    }

    // ---- engines ----

    private fun refreshEngines() {
        val stored = SyncEnginesStorage(context).getStatus()
        ENGINES.forEach { engines[it] = stored[it] ?: true }
    }

    /** Same storage FxaAccountManager reads (its own setter is internal). */
    fun setEngine(engine: SyncEngine, enabled: Boolean) {
        context.getSharedPreferences(SyncEnginesStorage.SYNC_ENGINES_KEY, Context.MODE_PRIVATE)
            .edit { putBoolean(engine.nativeName, enabled) }
        engines[engine] = enabled
        scope.launch {
            if (available && manager.authenticatedAccount() != null) manager.syncNow(SyncReason.EngineChange)
        }
    }

    // ---- history ----

    fun recordVisit(url: String, typed: Boolean = false) {
        if (!url.startsWith("http")) return
        scope.launch(Dispatchers.IO) {
            runCatching { history.recordVisit(url, PageVisit(if (typed) VisitType.TYPED else VisitType.LINK)) }
        }
    }

    fun recordTitle(url: String, title: String) {
        if (!url.startsWith("http") || title.isBlank()) return
        scope.launch(Dispatchers.IO) {
            runCatching { history.recordObservation(url, PageObservation(title = title)) }
        }
    }

    suspend fun recentHistory(days: Int = 30): List<VisitInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val now = System.currentTimeMillis()
            history.getDetailedVisits(now - days * 86_400_000L, now, listOf(VisitType.REDIRECT_PERMANENT, VisitType.REDIRECT_TEMPORARY, VisitType.EMBED))
                .sortedByDescending { it.visitTime }
                .distinctBy { it.url }
        }.getOrDefault(emptyList())
    }

    suspend fun historySuggestions(query: String, limit: Int = 4): List<Pair<String, String?>> = withContext(Dispatchers.IO) {
        if (query.length < 2) return@withContext emptyList()
        runCatching { history.getSuggestions(query, limit).map { it.url to it.title } }.getOrDefault(emptyList())
    }

    /** The pages visited most, one per site; search results are not a place people return to. */
    suspend fun frequentSites(limit: Int = 8): List<Pair<String, String?>> = withContext(Dispatchers.IO) {
        runCatching {
            history.getTopFrecentSites(40, mozilla.components.concept.storage.FrecencyThresholdOption.SKIP_ONE_TIME_PAGES)
                .filter { it.url.startsWith("http") && app.frost.browser.util.Urls.searchQuery(it.url) == null }
                .distinctBy { app.frost.browser.util.Urls.displayHost(it.url) }
                .take(limit).map { it.url to it.title }
        }.getOrDefault(emptyList())
    }

    suspend fun clearHistory() = withContext(Dispatchers.IO) { runCatching { history.deleteEverything() } }

    // ---- bookmarks ----

    suspend fun allBookmarks(): List<BookmarkNode> = withContext(Dispatchers.IO) {
        runCatching {
            val root = bookmarks.getTree(ROOT_GUID, recursive = true).getOrNull()
            flatten(root).sortedByDescending { it.dateAdded }
        }.getOrDefault(emptyList())
    }

    suspend fun isBookmarked(url: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { bookmarks.getBookmarksWithUrl(url).getOrNull().orEmpty().isNotEmpty() }.getOrDefault(false)
    }

    /** Adds the page to "Mobile bookmarks", or removes it if already bookmarked. Returns the new state. */
    suspend fun toggleBookmark(url: String, title: String): Boolean = withContext(Dispatchers.IO) {
        val existing = runCatching { bookmarks.getBookmarksWithUrl(url).getOrNull().orEmpty() }.getOrDefault(emptyList())
        if (existing.isNotEmpty()) {
            existing.forEach { runCatching { bookmarks.deleteNode(it.guid) } }
            false
        } else {
            runCatching { bookmarks.addItem(MOBILE_GUID, url, title.ifBlank { url }, null) }
            true
        }
    }

    suspend fun deleteBookmark(guid: String) = withContext(Dispatchers.IO) { runCatching { bookmarks.deleteNode(guid) } }

    private fun flatten(node: BookmarkNode?): List<BookmarkNode> {
        if (node == null) return emptyList()
        val own = if (node.type == BookmarkNodeType.ITEM && !node.url.isNullOrBlank()) listOf(node) else emptyList()
        return own + node.children.orEmpty().flatMap { flatten(it) }
    }

    // ---- tabs from other devices ----

    suspend fun otherDevicesTabs(): List<DeviceTabs> = withContext(Dispatchers.IO) {
        // the device list is only known after a refresh – without it every device would be filtered out
        if (!available) return@withContext emptyList()
        val constellation = runCatching { manager.authenticatedAccount()?.deviceConstellation() }.getOrNull()
        if (constellation != null && constellation.state()?.otherDevices.isNullOrEmpty()) {
            runCatching { constellation.refreshDevices() }
        }
        val devices = runCatching { constellation?.state()?.otherDevices }.getOrNull().orEmpty()
        val all = runCatching { remoteTabs.getAll() }.getOrDefault(emptyMap())
        all.mapNotNull { (client, tabs) ->
            // only devices still on the account (stale sync clients linger for weeks) and never this phone;
            // if the list could not be fetched, show everything rather than nothing
            val device = devices.firstOrNull { it.id == client.id }
            if (device == null && devices.isNotEmpty()) return@mapNotNull null
            if (device?.isCurrentDevice == true) return@mapNotNull null
            val items = tabs.filter { !it.inactive }.mapNotNull { t ->
                val e = runCatching { t.active() }.getOrNull() ?: return@mapNotNull null
                if (!e.url.startsWith("http")) null else RemoteTabItem(e.title.ifBlank { e.url }, e.url, t.lastUsed)
            }
                .sortedByDescending { it.lastUsed }
                .distinctBy { it.url.substringBefore('#') }
            if (items.isEmpty()) null
            else DeviceTabs(client.id, device?.displayName ?: tr("Inne urządzenie"), device?.deviceType == DeviceType.DESKTOP, items)
        }
            // computers first, then the most recently used
            .sortedWith(compareByDescending<DeviceTabs> { it.desktop }.thenByDescending { it.lastUsed })
    }

    /** A local tab as other devices should see it. */
    data class LocalTab(val url: String, val title: String, val lastUsed: Long)

    /**
     * Tell other devices which tabs are open here, then upload soon. The sync manager
     * debounces, so calling this on every tab change is fine.
     */
    fun publishLocalTabs(tabs: List<LocalTab>) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                remoteTabs.store(
                    tabs.filter { it.url.startsWith("http") }.map { t ->
                        mozilla.components.browser.storage.sync.Tab(
                            history = listOf(mozilla.components.browser.storage.sync.TabEntry(t.title.ifBlank { t.url }, t.url, null)),
                            active = 0,
                            lastUsed = t.lastUsed,
                            inactive = false,
                        )
                    }
                )
            }
            if (available && manager.authenticatedAccount() != null && engines[SyncEngine.Tabs] != false) {
                runCatching { manager.syncNow(SyncReason.User, debounce = true, customEngineSubset = listOf(SyncEngine.Tabs)) }
            }
        }
    }

    // ---- "send tab" ----

    /** [keep]: it opens in the background right away, so it can't get lost. */
    data class ReceivedTab(val url: String, val title: String, val from: String?, val keep: Boolean = false)

    /** Tabs another device sent here. */
    var onTabsReceived: ((List<ReceivedTab>) -> Unit)? = null
        set(v) { field = v; if (v != null && early.isNotEmpty()) { val l = early.toList(); early.clear(); v(l) } }
    /** What came before there was a screen to show it on. */
    private val early = mutableListOf<ReceivedTab>()
    fun received(list: List<ReceivedTab>) { onTabsReceived?.invoke(list) ?: early.addAll(list) }

    /** A device that can take a tab. */
    data class Target(val id: String, val name: String, val desktop: Boolean)

    /** Asks the account whether something was sent here (there is no push service in Frost, so on every return to it). */
    fun checkForTabs(): Job = scope.launch {
        if (!available) return@launch
        runCatching { manager.authenticatedAccount()?.deviceConstellation()?.pollForCommands() }
    }

    suspend fun sendTargets(): List<Target> {
        val c = manager.takeIf { available }?.authenticatedAccount()?.deviceConstellation() ?: return emptyList()
        runCatching { c.refreshDevices() }
        return c.state()?.otherDevices.orEmpty()
            .filter { DeviceCapability.SEND_TAB in it.capabilities }
            .map { Target(it.id, it.displayName, it.deviceType == DeviceType.DESKTOP) }
            .sortedByDescending { it.desktop }
    }

    suspend fun sendTab(target: Target, url: String, title: String): Boolean {
        val c = manager.takeIf { available }?.authenticatedAccount()?.deviceConstellation() ?: return false
        return runCatching {
            c.sendCommandToDevice(target.id, mozilla.components.concept.sync.DeviceCommandOutgoing.SendTab(title.ifBlank { url }, url, privacy = mozilla.components.concept.sync.TabPrivacy.Normal))
        }.getOrDefault(false)
    }

    /** Fetch the latest tabs from other devices right away (opening the library). */
    fun syncTabsNow(): Job = scope.launch {
        if (available && manager.authenticatedAccount() != null) {
            runCatching { manager.syncNow(SyncReason.User, customEngineSubset = listOf(SyncEngine.Tabs)) }
        }
    }
}

// Places' well-known bookmark roots.
private const val ROOT_GUID = "root________"
private const val MOBILE_GUID = "mobile______"

private object NoCrashReporting : CrashReporting {
    override fun submitCaughtException(throwable: Throwable): Job = Job().apply { complete() }
    override fun recordCrashBreadcrumb(breadcrumb: Breadcrumb) = Unit
}
