package app.frost.browser.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.engine.DownloadItem
import app.frost.browser.engine.DownloadState
import app.frost.browser.engine.Downloads
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Favorite
import app.frost.browser.util.Urls
import app.frost.browser.util.tr

class PlusMenuItem(
    val icon: ImageVector,
    val label: String,
    val active: Boolean = false,
    val enabled: Boolean = true,
    val badge: String? = null,
    val onClick: () -> Unit,
)

/**
 * The small menu that is cranked out of the "+" bubble: hold the bubble, then drag up. [reveal]
 * (0..1, driven by the finger and then by a spring) grows the panel out of the bubble's corner
 * and lets its rows click out one by one, closest to the finger first. Read while laying out and
 * drawing only, so it follows the finger without a hitch.
 */
@Composable
fun PlusMenu(items: List<PlusMenuItem>, reveal: () -> Float, modifier: Modifier = Modifier) {
    val p = palette()
    val haptics = LocalHaptics.current
    val n = items.size
    fun open() = reveal().coerceIn(0f, 1f)
    // the panel is a column that rises out of the bubble: as wide as the bubble at
    // first, it widens, then grows taller and uncovers its rows from the bottom up
    Box(
        modifier
            .graphicsLayer {
                val over = (reveal() - 1f).coerceAtLeast(0f)
                // let go hard: it stretches a little past the top and settles
                transformOrigin = TransformOrigin(1f, 1f)
                scaleY = 1f + over * 0.25f
                scaleX = 1f - over * 0.08f
                alpha = ramp(reveal(), 0f, 0.06f)
            }
            .floating(RoundedCornerShape(26.dp), p, elevation = 14.dp)
            .panel(RoundedCornerShape(26.dp), p)
            .layout { measurable, _ ->
                // measured at full size, shown is only the bottom part that has been cranked out
                val wide = 236.dp.roundToPx()
                val full = measurable.measure(androidx.compose.ui.unit.Constraints(minWidth = wide, maxWidth = wide))
                val o = open()
                val w = (p.bar.toPx() + (wide - p.bar.toPx()) * ramp(o, 0f, 0.22f)).toInt()
                val h = (p.bar.toPx() + (full.height - p.bar.toPx()) * ramp(o, 0.08f, 1f)).toInt().coerceAtMost(full.height)
                layout(w, h) { full.place(w - full.width, h - full.height) }
            },
    ) {
    Column(Modifier.width(236.dp).padding(6.dp)) {
        items.forEachIndexed { i, item ->
            // rows click out bottom-up, one per notch of the crank, as the panel uncovers them
            val k = n - 1 - i
            Row(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val rowT = ramp(open() * n, k + 0.1f, k + 0.9f)
                        alpha = rowT * (if (item.enabled) 1f else 0.4f)
                        translationY = (1f - rowT) * 10.dp.toPx()
                    }
                    .clip(RoundedCornerShape(18.dp))
                    .then(if (item.active) Modifier.background(p.accentInk.copy(alpha = if (p.dark) 0.18f else 0.10f)) else Modifier)
                    .bouncyClick(0.96f, enabled = item.enabled) { haptics.tap(); item.onClick() }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(item.icon, null, Modifier.size(20.dp), tint = if (item.active) p.accentInk else p.content)
                Spacer(Modifier.width(12.dp))
                Text(item.label, color = p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                if (item.badge != null) {
                    Text(
                        item.badge, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(p.accent)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
    }
}

/** The usual menu entries, in one place so the screen stays readable. */
fun plusMenuItems(
    downloadsRunning: Int,
    onPage: Boolean,
    liked: Boolean,
    onDownloads: () -> Unit,
    onLibrary: () -> Unit,
    onHistory: () -> Unit,
    onArchive: () -> Unit,
    onLike: () -> Unit,
    onSettings: () -> Unit,
    onPageMenu: () -> Unit = {},
) = listOf(
    PlusMenuItem(Icons.Rounded.Download, tr("Pobrane"), badge = downloadsRunning.takeIf { it > 0 }?.toString(), onClick = onDownloads),
    PlusMenuItem(Icons.Rounded.AutoStories, tr("Biblioteka"), onClick = onLibrary),
    PlusMenuItem(Icons.Rounded.History, tr("Historia"), onClick = onHistory),
    PlusMenuItem(Icons.Rounded.Inventory2, tr("Archiwizuj kartę"), enabled = onPage, onClick = onArchive),
    PlusMenuItem(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (liked) tr("Polubione") else tr("Polub"), active = liked, enabled = onPage, onClick = onLike),
    PlusMenuItem(Icons.Rounded.Tune, tr("Narzędzia strony"), enabled = onPage, onClick = onPageMenu),
    PlusMenuItem(Icons.Rounded.Settings, tr("Ustawienia"), onClick = onSettings),
)

// ------------------------------------------------------------------ downloads

@Composable
fun DownloadsSheet(downloads: Downloads, onDismiss: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    Column(Modifier.fillMaxSize().background(p.base).combinedClickableNoRipple { }.statusBarsPadding()) {
        SheetHead(tr("Pobrane"), modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) { haptics.fall(); onDismiss() }
        if (downloads.items.isEmpty()) Nothing(Icons.Outlined.FileDownload, tr("Nic jeszcze nie pobrano"), tr("Pliki trafiają do folderu Pobrane w telefonie"))
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) {
            itemsIndexed(downloads.items, key = { _, d -> d.id }) { i, d ->
                DownloadRow(
                    d, Modifier.inGroup(i, downloads.items.size),
                    onOpen = { if (d.state == DownloadState.Done) { haptics.tap(); downloads.open(d) } },
                    onCancel = { haptics.dismiss(); downloads.cancel(d) },
                    onRetry = { haptics.confirm(); downloads.retry(d) },
                ) { haptics.dismiss(); downloads.remove(d) }
            }
            item(key = "foot") { GroupNote(tr("Przytrzymaj, aby usunąć z listy (plik zostaje w telefonie)")) }
        }
    }
}

@Composable
private fun DownloadRow(d: DownloadItem, modifier: Modifier, onOpen: () -> Unit, onCancel: () -> Unit, onRetry: () -> Unit, onRemove: () -> Unit) {
    val p = palette()
    val context = LocalContext.current
    val failed = d.state == DownloadState.Failed
    val icon = when {
        failed -> Icons.Outlined.ErrorOutline
        d.mime.startsWith("image/") -> Icons.Outlined.Image
        d.mime.startsWith("video/") -> Icons.Outlined.Movie
        d.mime.startsWith("audio/") -> Icons.Outlined.MusicNote
        d.mime == "application/pdf" -> Icons.Outlined.PictureAsPdf
        else -> Icons.Outlined.Description
    }
    val size = if (d.total > 0) Formatter.formatShortFileSize(context, d.total) else null
    val sub = when (d.state) {
        DownloadState.Running -> (if (size != null) tr("%s z %s", Formatter.formatShortFileSize(context, d.done), size) else tr("Pobieram… %s", Formatter.formatShortFileSize(context, d.done))) + (if (d.speed > 0) " · ${Formatter.formatShortFileSize(context, d.speed)}/s" else "")
        DownloadState.Failed -> tr("Nie udało się")
        DownloadState.Done -> listOfNotNull(size, Urls.displayHost(d.url).ifEmpty { null },
            DateUtils.getRelativeTimeSpanString(d.startedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()).joinToString(" · ")
    }
    Entry(
        d.name, sub, modifier, detailInk = if (failed) p.danger else p.secondary, onLongClick = onRemove, onClick = onOpen,
        end = {
            if (d.state != DownloadState.Done) Spacer(Modifier.width(10.dp))
            when (d.state) {
                DownloadState.Done -> Unit
                DownloadState.Running -> RowButton(Icons.Rounded.Close, tr("Anuluj"), onCancel)
                DownloadState.Failed -> RowButton(Icons.Rounded.Refresh, tr("Spróbuj ponownie"), onRetry)
            }
        },
        below = {
            if (d.state == DownloadState.Running) {
                val f = if (d.total > 0) (d.done.toFloat() / d.total).coerceIn(0f, 1f) else 0.3f
                Box(Modifier.padding(top = 8.dp, bottom = 3.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(p.content.copy(alpha = 0.1f))) {
                    Box(Modifier.fillMaxWidth(f).height(4.dp).clip(CircleShape).background(p.accent))
                }
            }
        },
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(if (failed) p.danger.copy(alpha = 0.14f) else p.chip), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = if (failed) p.danger else p.content.copy(alpha = 0.82f))
        }
    }
}

@Composable
private fun RowButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val p = palette()
    Box(Modifier.size(36.dp).clip(CircleShape).background(p.chip).bouncyClick(0.85f, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(18.dp), tint = p.content)
    }
}

// ------------------------------------------------------------------ favourites on the start screen

/** Rounded site icons in rows of four; tap opens, hold removes. */
@Composable
fun FavoritesGrid(items: List<Favorite>, ink: Color, onOpen: (Favorite) -> Unit, onRemove: (Favorite) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items.take(12).chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { f ->
                    Column(
                        Modifier
                            .width(72.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .bouncyClick(0.88f, onLongClick = { haptics.dismiss(); onRemove(f) }) { haptics.tap(); onOpen(f) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier
                                .size(60.dp)
                                .floating(RoundedCornerShape(19.dp), p, elevation = 5.dp)
                                .clip(RoundedCornerShape(19.dp))
                                .background(p.tile)
                                .border(1.dp, p.outline, RoundedCornerShape(19.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            SiteIcon(f.url, 23f, 0.54f)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            f.title.ifBlank { Urls.displayHost(f.url) }, color = ink, fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
