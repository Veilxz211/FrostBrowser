package app.frost.browser.ui

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.sync.PhoneData
import app.frost.browser.util.I18n
import app.frost.browser.util.Urls
import app.frost.browser.util.tr
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import mozilla.components.concept.storage.BookmarkNode
import mozilla.components.concept.storage.VisitInfo

private val sections = listOf("Komputer", "Zakładki", "Historia")

/** Bookmarks, history and the tabs open on the computer. */
@Composable
fun LibrarySheet(
    data: PhoneData,
    computer: app.frost.browser.sync.Computer,
    initialSection: Int = 0,
    onOpen: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = palette()
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val ids = if (computer.peer != null) listOf(0, 1, 2) else listOf(1, 2)
    var section by remember { mutableIntStateOf(if (initialSection in ids) initialSection else ids.first()) }
    var bookmarks by remember { mutableStateOf<List<BookmarkNode>?>(null) }
    var history by remember { mutableStateOf<List<VisitInfo>?>(null) }

    LaunchedEffect(section) {
        when (section) {
            0 -> Unit
            1 -> bookmarks = data.allBookmarks()
            else -> history = data.recentHistory()
        }
    }

    LibraryView(
        ids, section, onSection = { section = it; haptics.tick() }, computer.peer?.name.orEmpty(), computer.tabs.map { Found(it.url, it.title, it.lastUsed) },
        bookmarks?.mapNotNull { b -> b.url?.let { Found(it, b.title.orEmpty(), 0L, b.guid) } },
        history?.map { Found(it.url, it.title.orEmpty(), it.visitTime) },
        onRemove = { f ->
            haptics.dismiss()
            scope.launch {
                if (section == 1) { data.deleteBookmark(f.id); bookmarks = data.allBookmarks() } else { data.deleteVisits(f.url); history = data.recentHistory() }
            }
        },
        onOpen = { haptics.confirm(); onOpen(it) },
    ) { haptics.fall(); onDismiss() }
}

/** A page in the library. */
class Found(val url: String, val title: String, val time: Long, val id: String = "")

/** What the library shows; it knows nothing of where that comes from. */
@Composable
fun LibraryView(
    ids: List<Int>, section: Int, onSection: (Int) -> Unit, computer: String, tabs: List<Found>, bookmarks: List<Found>?, history: List<Found>?,
    onRemove: (Found) -> Unit, onOpen: (String) -> Unit, onDismiss: () -> Unit,
) {
    val p = palette()
    var query by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().background(p.base).combinedClickableNoRipple { }.statusBarsPadding()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SheetHead(tr("Biblioteka"), onClose = onDismiss)
            Segments(ids, section, { tr(sections[it]) }) { onSection(it) }
            Finder(query, tr("Szukaj w bibliotece")) { query = it }
        }
        AnimatedContent(section, transitionSpec = { fadeIn(Motion.snappy(p)) togetherWith fadeOut(Motion.snappy(p)) }, label = "library", modifier = Modifier.weight(1f)) { s ->
            val all = when (s) { 0 -> tabs; 1 -> bookmarks; else -> history }
            val q = query.trim()
            val shown = remember(all, q) { all?.filter { q.isEmpty() || it.title.contains(q, true) || it.url.contains(q, true) } }
            // the same page once a day is enough
            val groups = remember(shown, s) {
                if (s == 2) shown.orEmpty().groupBy { dayOf(it.time) }.map { (d, l) -> dayName(d) to l.distinctBy { it.url } }
                else listOf((if (s == 0) computer else "") to shown.orEmpty())
            }
            when {
                shown == null -> Box(Modifier.fillMaxSize())
                shown.isEmpty() -> when {
                    q.isNotEmpty() -> Nothing(Icons.Outlined.SearchOff, tr("Nic nie pasuje"))
                    s == 0 -> Nothing(Icons.Outlined.Computer, tr("Brak kart z komputera"), tr("Pojawią się, gdy otworzysz na nim Frosta."))
                    s == 1 -> Nothing(Icons.Outlined.BookmarkBorder, tr("Brak zakładek"), tr("Dodasz je w narzędziach strony."))
                    else -> Nothing(Icons.Outlined.History, tr("Historia jest pusta."))
                }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) {
                    groups.forEachIndexed { g, (name, list) ->
                        if (name.isNotEmpty()) item(key = "g$g") { GroupTitle(name) }
                        itemsIndexed(list, key = { i, _ -> "$g/$i" }) { i, f ->
                            val site = Urls.displayHost(f.url)
                            Entry(
                                f.title.ifBlank { site }, listOf(site, if (s == 0) ago(f.time) else if (s == 2) clock(f.time) else "").filter { it.isNotBlank() }.joinToString(" · "),
                                Modifier.inGroup(i, list.size), onLongClick = if (s == 0) null else ({ onRemove(f) }), onClick = { onOpen(f.url) },
                            ) { Favicon(f.url, 34.dp) }
                        }
                    }
                    if (s != 0) item(key = "foot") { GroupNote(tr("Przytrzymaj, aby usunąć")) }
                }
            }
        }
    }
}

private fun ago(t: Long): String =
    if (t <= 0) "" else DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

private fun at(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault())
private fun dayOf(t: Long): LocalDate = at(t).toLocalDate()
private fun clock(t: Long): String = if (t <= 0) "" else at(t).format(DateTimeFormatter.ofPattern("H:mm", Locale.ROOT))
private fun dayName(d: LocalDate): String = when (d) {
    LocalDate.now() -> tr("Dzisiaj")
    LocalDate.now().minusDays(1) -> tr("Wczoraj")
    else -> d.format(DateTimeFormatter.ofPattern(if (d.year == LocalDate.now().year) "EEEE, d MMMM" else "d MMMM yyyy", Locale.forLanguageTag(I18n.language.tags.first())))
        .replaceFirstChar { it.uppercase() }
}
