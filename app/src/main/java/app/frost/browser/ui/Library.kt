package app.frost.browser.ui

import app.frost.browser.util.tr

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.sync.AccountState
import app.frost.browser.sync.DeviceTabs
import app.frost.browser.sync.SyncService
import app.frost.browser.util.Urls
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.concept.storage.BookmarkNode
import mozilla.components.concept.storage.VisitInfo

private val sections = listOf("Inne urządzenia", "Zakładki", "Historia")

/** Bookmarks, history and the tabs open on other devices (e.g. Zen on the PC). */
@Composable
fun LibrarySheet(
    sync: SyncService,
    computer: app.frost.browser.sync.Computer,
    initialSection: Int = 0,
    onOpen: (String) -> Unit,
    onSignIn: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = palette()
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    // without a Firefox account (public edition) there are no other devices to show
    val ids = if (sync.available || computer.peer != null) listOf(0, 1, 2) else listOf(1, 2)
    var section by remember { mutableIntStateOf(if (initialSection in ids) initialSection else ids.first()) }
    var devices by remember { mutableStateOf<List<DeviceTabs>?>(null) }
    var bookmarks by remember { mutableStateOf<List<BookmarkNode>?>(null) }
    var history by remember { mutableStateOf<List<VisitInfo>?>(null) }

    LaunchedEffect(section, sync.lastSyncedAt, computer.tabs) {
        when (section) {
            0 -> {
                // the computer at home first; what comes through the account takes longer
                val here = computer.peer?.takeIf { computer.tabs.isNotEmpty() }?.let { listOf(DeviceTabs("computer", it.name, true, computer.tabs)) }.orEmpty()
                if (here.isNotEmpty() && devices == null) devices = here
                devices = here + sync.otherDevicesTabs()
            }
            1 -> bookmarks = sync.allBookmarks()
            else -> history = sync.recentHistory()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(p.base)
            .combinedClickableNoRipple { },
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("Biblioteka"), color = p.content, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                RoundButton(Icons.Rounded.Close, tr("Zamknij")) { haptics.fall(); onDismiss() }
            }
            Box(Modifier.padding(horizontal = 16.dp)) {
                SegmentTabs(ids.map { tr(sections[it]) }, ids.indexOf(section)) { section = ids[it]; haptics.tick() }
            }
            Spacer(Modifier.height(8.dp))

            AnimatedContent(
                section,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(Motion.bouncy(p)) { it / 4 * dir } + fadeIn(Motion.snappy(p))) togetherWith
                        (slideOutHorizontally(Motion.bouncy(p)) { -it / 4 * dir } + fadeOut(Motion.snappy(p)))
                },
                label = "library",
                modifier = Modifier.weight(1f),
            ) { s ->
                val signedIn = sync.account is AccountState.SignedIn
                when (s) {
                    0 -> when {
                        devices.isNullOrEmpty() && !signedIn && computer.peer != null -> Empty(tr("Brak kart z komputera. Pojawią się, gdy otworzysz na nim Frosta."))
                        devices.isNullOrEmpty() && !signedIn -> Empty(tr("Zaloguj się kontem Mozilla, żeby zobaczyć karty otwarte w Zen na komputerze."), tr("Zaloguj się"), onSignIn)
                        devices == null -> Empty(tr("Wczytuję…"))
                        devices!!.isEmpty() -> Empty(
                            if (sync.syncing) tr("Synchronizuję…") else tr("Brak kart z innych urządzeń. Otwórz coś w Zen i zsynchronizuj."),
                            tr("Synchronizuj teraz"),
                        ) { sync.syncNow() }
                        else -> {
                            // one device at a time (the computer first); only the tabs that are in use right now
                            // (touched within 12 h of that device's latest activity – discarded/forgotten tabs keep
                            // their old timestamps), everything else on demand
                            val list = devices!!
                            var pick by remember { mutableStateOf(list.first().id) }
                            var showAll by remember(pick) { mutableStateOf(false) }
                            val d = list.firstOrNull { it.id == pick } ?: list.first()
                            val activeSince = d.lastUsed - 12L * 3_600_000L
                            val recent = d.tabs.filter { it.lastUsed == 0L || it.lastUsed >= activeSince }
                                .ifEmpty { d.tabs.take(5) }
                            val shown = if (showAll) d.tabs else recent
                            LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 40.dp)) {
                                if (list.size > 1) item(key = "devices") {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                                        items(list, key = { it.id }) { dev ->
                                            val on = dev.id == d.id
                                            Row(
                                                Modifier
                                                    .clip(CircleShape)
                                                    .background(if (on) p.accent else p.chip)
                                                    .bouncyClick(0.92f) { if (!on) { pick = dev.id; haptics.tick() } }
                                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Icon(if (dev.desktop) Icons.Rounded.Computer else Icons.Rounded.PhoneAndroid, null, Modifier.size(16.dp), tint = if (on) androidx.compose.ui.graphics.Color.White else p.content)
                                                Spacer(Modifier.width(6.dp))
                                                Text(dev.deviceName, color = if (on) androidx.compose.ui.graphics.Color.White else p.content, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                            }
                                        }
                                    }
                                }
                                item(key = "head-${d.id}") {
                                    Row(Modifier.padding(top = 8.dp, bottom = 6.dp, start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(if (d.desktop) Icons.Rounded.Computer else Icons.Rounded.PhoneAndroid, null, Modifier.size(16.dp), tint = p.secondary)
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            d.deviceName + if (!showAll && d.tabs.size > shown.size) tr(" · aktywne") else "",
                                            color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                itemsIndexed(shown, key = { i, _ -> "t${d.id}-$i" }) { i, t ->
                                    Entry(i, t.url, t.title, ago(t.lastUsed)) { onOpen(t.url) }
                                }
                                if (!showAll && d.tabs.size > shown.size) item(key = "more-${d.id}") {
                                    Box(Modifier.padding(top = 12.dp)) {
                                        PrimaryButton(tr("Pokaż wszystkie (%d)", d.tabs.size)) { haptics.tap(); showAll = true }
                                    }
                                }
                            }
                        }
                    }

                    1 -> when {
                        bookmarks == null -> Empty(tr("Wczytuję…"))
                        bookmarks!!.isEmpty() -> Empty(tr("Brak zakładek. Dodasz je w narzędziach strony."))
                        else -> LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 40.dp)) {
                            itemsIndexed(bookmarks!!, key = { _, b -> b.guid }) { i, b ->
                                Entry(
                                    i, b.url ?: "", b.title?.ifBlank { null } ?: b.url ?: "", Urls.displayHost(b.url),
                                    onLongClick = {
                                        haptics.dismiss()
                                        scope.launch { sync.deleteBookmark(b.guid); bookmarks = sync.allBookmarks() }
                                    },
                                ) { onOpen(b.url ?: return@Entry) }
                            }
                        }
                    }

                    else -> when {
                        history == null -> Empty(tr("Wczytuję…"))
                        history!!.isEmpty() -> Empty(tr("Historia jest pusta."))
                        else -> LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 40.dp)) {
                            itemsIndexed(history!!, key = { _, v -> v.url + v.visitTime }) { i, v ->
                                Entry(i, v.url, v.title?.ifBlank { null } ?: v.url, ago(v.visitTime) + if (v.isRemote) tr(" · z innego urządzenia") else "") {
                                    onOpen(v.url)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun ago(t: Long): String =
    if (t <= 0) "" else DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

@Composable
private fun Entry(index: Int, url: String, title: String, subtitle: String, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    // rows cascade in
    val t = remember { Animatable(if (p.reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        delay((index.coerceAtMost(12)) * 18L)
        t.animateTo(1f, Motion.bouncy(p))
    }
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = t.value.coerceIn(0f, 1f)
                translationY = (1f - t.value) * 24.dp.toPx()
            }
            .clip(RoundedCornerShape(18.dp))
            .bouncyClick(0.97f, onLongClick = onLongClick) { haptics.confirm(); onClick() }
            .padding(vertical = 10.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Favicon(url, 32.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(Urls.displayHost(url), subtitle).filter { it.isNotBlank() }.distinct().joinToString(" · "),
                color = p.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Empty(text: String, action: String? = null, onAction: () -> Unit = {}) {
    val p = palette()
    Column(
        Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, color = p.secondary, fontSize = 15.sp, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(16.dp))
            Box(Modifier.width(240.dp)) { PrimaryButton(action, onAction) }
        }
    }
}

@Composable
private fun SegmentTabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val p = palette()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(p.chip)
            .padding(4.dp),
    ) {
        labels.forEachIndexed { i, l ->
            val on = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(if (on) p.accent else p.chip.copy(alpha = 0f))
                    .bouncyClick(0.92f) { if (!on) onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(l, color = if (on) androidx.compose.ui.graphics.Color.White else p.content, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}
