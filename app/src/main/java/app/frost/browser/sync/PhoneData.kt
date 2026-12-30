package app.frost.browser.sync

import android.content.Context
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.storage.sync.PlacesBookmarksStorage
import mozilla.components.browser.storage.sync.PlacesHistoryStorage
import mozilla.components.concept.storage.BookmarkNode
import mozilla.components.concept.storage.BookmarkNodeType
import mozilla.components.concept.storage.PageObservation
import mozilla.components.concept.storage.PageVisit
import mozilla.components.concept.storage.VisitInfo
import mozilla.components.concept.storage.VisitType
import mozilla.components.lib.dataprotect.SecureAbove22Preferences
import mozilla.components.service.sync.logins.GlobalLoginsDependencyProvider
import mozilla.components.service.sync.logins.SyncableLoginsStorage
import java.io.File

/**
 * What Frost keeps on this phone: history, bookmarks and passwords, in the databases Firefox uses too.
 * Nothing here talks to a server; a computer at home gets its share over [Computer].
 */
class PhoneData(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val history: PlacesHistoryStorage by lazy { PlacesHistoryStorage(context) }
    val bookmarks: PlacesBookmarksStorage by lazy { PlacesBookmarksStorage(context) }

    /** Encrypted passwords; the key lies in preferences sealed by the phone's keystore. */
    private val securePrefs = lazy { SecureAbove22Preferences(context, "frost_logins") }
    val logins: Lazy<SyncableLoginsStorage> = lazy { SyncableLoginsStorage(context, securePrefs) }

    suspend fun passwordCount(): Long = withContext(Dispatchers.IO) { runCatching { logins.value.count() }.getOrDefault(0L) }

    fun start() {
        GlobalLoginsDependencyProvider.initialize(logins)
        scope.launch(Dispatchers.IO) {
            runCatching { leaveAccount() }
            runCatching { history.warmUp() }
        }
    }

    /**
     * Up to 0.19 Frost could sign in to a Firefox account. What is left of that goes away: its keys, the
     * list of other devices and the hourly job. Passwords, bookmarks and history that came that way stay.
     */
    private fun leaveAccount() {
        val left = File(context.dataDir, "shared_prefs").list().orEmpty().map { it.removeSuffix(".xml") }
            .filter { it.startsWith("fxa", true) || it.startsWith("sync", true) }
        if (left.isEmpty()) return
        WorkManager.getInstance(context).cancelAllWork()
        left.forEach { context.deleteSharedPreferences(it) }
        for (dir in listOfNotNull(context.filesDir, context.getDatabasePath("x").parentFile))
            dir.listFiles { f -> f.name.startsWith("tabs.sqlite") }.orEmpty().forEach { it.delete() }
    }

    // ---- history ----

    fun recordVisit(url: String, typed: Boolean = false) {
        if (!url.startsWith("http")) return
        scope.launch(Dispatchers.IO) {
            runCatching { history.recordVisit(url, PageVisit(if (typed) VisitType.TYPED else VisitType.LINK)) }
        }
    }

    suspend fun deleteVisits(url: String) = withContext(Dispatchers.IO) { runCatching { history.deleteVisitsFor(url) }; Unit }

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

    // ---- pages sent here ----

    /** [keep]: it opens in the background right away, so it can't get lost. */
    data class ReceivedTab(val url: String, val title: String, val from: String?, val keep: Boolean = false)

    /** Pages the computer sent here. */
    var onTabsReceived: ((List<ReceivedTab>) -> Unit)? = null
        set(v) { field = v; if (v != null && early.isNotEmpty()) { val l = early.toList(); early.clear(); v(l) } }
    /** What came before there was a screen to show it on. */
    private val early = mutableListOf<ReceivedTab>()
    fun received(list: List<ReceivedTab>) { onTabsReceived?.invoke(list) ?: early.addAll(list) }
}

/** An open tab as the computer should see it. */
data class LocalTab(val url: String, val title: String, val lastUsed: Long)
/** A tab that is open on the computer. */
data class RemoteTabItem(val title: String, val url: String, val lastUsed: Long)

// Places' well-known bookmark roots.
private const val ROOT_GUID = "root________"
private const val MOBILE_GUID = "mobile______"
