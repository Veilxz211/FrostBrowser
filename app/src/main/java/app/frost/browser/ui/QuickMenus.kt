package app.frost.browser.ui

import app.frost.browser.util.tr

import android.text.format.DateUtils
import android.text.format.Formatter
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Constraints
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import app.frost.browser.engine.DownloadItem
import app.frost.browser.engine.DownloadState
import app.frost.browser.engine.Downloads
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Favorite
import app.frost.browser.util.Urls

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
 * and lets its rows jump out one by one, closest to the finger first, with light running along
 * its edge. Read while laying out and drawing only, so it follows the finger without a hitch.
 */
@Composable
fun PlusMenu(items: List<PlusMenuItem>, reveal: () -> Float, modifier: Modifier = Modifier) {
    val p = palette()
    val haptics = LocalHaptics.current
    val n = items.size
    fun open() = reveal().coerceIn(0f, 1f)
    val shape = RoundedCornerShape(26.dp)
    // all the way out: one band of light crosses the panel
    val shine = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (p.reduceMotion) return@LaunchedEffect
        snapshotFlow { reveal() }.first { it > 0.96f }
        shine.animateTo(1f, tween(760, easing = LinearEasing))
    }
    Box(
        modifier
            .graphicsLayer {
                // let go hard: it stretches a little past the top and settles
                val over = (reveal() - 1f).coerceAtLeast(0f)
                transformOrigin = TransformOrigin(1f, 1f)
                scaleY = 1f + over * 0.25f
                scaleX = 1f - over * 0.08f
                alpha = ramp(reveal(), 0f, 0.06f)
            }
            .floating(shape, p, elevation = 14.dp)
            .panel(shape, p)
            .drawWithContent {
                drawContent()
                drawSheen(shine.value, true, p.accent2, if (p.dark) 0.16f else 0.4f)
                // the edge glows while the menu is on the move, brightest at its top
                val o = open()
                val glow = (sin(PI.toFloat() * o.coerceIn(0.04f, 1f)) * 0.95f).coerceIn(0f, 1f)
                if (glow > 0.01f) drawRoundRect(
                    Brush.verticalGradient(listOf(p.accent2.copy(alpha = glow), p.accent.copy(alpha = glow * 0.55f), Color.Transparent), 0f, size.height),
                    cornerRadius = CornerRadius(26.dp.toPx()), style = Stroke(4.dp.toPx()),
                )
            }
            // a column that rises out of the bubble: as wide as the bubble at first, it widens, then grows
            // taller and uncovers its rows from the bottom up
            .layout { measurable, _ ->
                // measured at full size, shown is only the bottom part that has been cranked out
                val wide = 236.dp.roundToPx()
                val full = measurable.measure(Constraints(minWidth = wide, maxWidth = wide))
                val o = open()
                val w = (p.bar.toPx() + (wide - p.bar.toPx()) * ramp(o, 0f, 0.22f)).toInt()
                val h = (p.bar.toPx() + (full.height - p.bar.toPx()) * ramp(o, 0.08f, 1f)).toInt().coerceAtMost(full.height)
                layout(w, h) { full.place(w - full.width, h - full.height) }
            },
    ) {
        Column(Modifier.width(236.dp).padding(6.dp)) {
            items.forEachIndexed { i, item ->
                // rows jump out bottom-up, one per notch of the crank, as the panel uncovers them
                val k = n - 1 - i
                fun rowT() = ((open() * (n + 0.6f) - k - 0.1f) / 1.3f).coerceIn(0f, 1f)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val t = rowT(); val e = popEase(t)
                            transformOrigin = TransformOrigin(1f, 1f)
                            alpha = ramp(t, 0f, 0.5f) * (if (item.enabled) 1f else 0.4f)
                            translationX = (1f - e) * 54.dp.toPx()
                            translationY = (1f - e) * 16.dp.toPx()
                            rotationZ = (1f - e) * 9f
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .bouncyClick(0.95f, enabled = item.enabled) { haptics.tap(); item.onClick() }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RowIcon(item) { rowT() }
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
                        Spacer(Modifier.width(6.dp))
                    }
                }
            }
        }
    }
}

/** The icon of a row in its round badge: it rolls in with the row, and bursts when it is switched on (a page liked). */
@Composable
private fun RowIcon(item: PlusMenuItem, t: () -> Float) {
    val p = palette()
    val burst = remember { Animatable(0f) }
    val pop = remember { Animatable(0f) }
    var was by remember { mutableStateOf(item.active) }
    LaunchedEffect(item.active) {
        val on = item.active && !was
        was = item.active
        if (!on || p.reduceMotion) return@LaunchedEffect
        launch { pop.animateTo(0f, spring(0.3f, 320f), initialVelocity = 9f) }
        burst.snapTo(0f); burst.animateTo(1f, tween(620, easing = LinearEasing)); burst.snapTo(0f)
    }
    val lit = item.active
    Box(
        Modifier
            .size(36.dp)
            .graphicsLayer { val e = popEase(ramp(t(), 0.25f, 1f)); scaleX = e; scaleY = e; rotationZ = (1f - e) * 120f }
            .drawBehind {
                if (lit) drawCircle(Brush.linearGradient(listOf(Hearts, HeartsDeep))) else drawCircle(p.accentInk.copy(alpha = if (p.dark) 0.15f else 0.10f))
                val b = burst.value
                if (b > 0.001f && b < 0.999f) {
                    val e = 1f - (1f - b) * (1f - b)
                    for (i in 0 until 9) {
                        val a = i * 2f * PI.toFloat() / 9
                        val far = size.width / 2 * (0.9f + 0.75f * e)
                        drawCircle(if (i % 2 == 0) Hearts else p.accent2, 2.8.dp.toPx() * (1f - b), center + Offset(kotlin.math.cos(a) * far, sin(a) * far))
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(item.icon, null, Modifier.size(20.dp).graphicsLayer { val s = 1f + 0.5f * pop.value; scaleX = s; scaleY = s }, tint = if (lit) Color.White else p.accentInk)
    }
}

private val Hearts = Color(0xFFFF6B8A)
private val HeartsDeep = Color(0xFFF0386B)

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
    val context = LocalContext.current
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
                Text(tr("Pobrane"), color = p.content, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                RoundButton(Icons.Rounded.Close, tr("Zamknij")) { haptics.fall(); onDismiss() }
            }
            if (downloads.items.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.Download, null, Modifier.size(40.dp), tint = p.secondary)
                        Spacer(Modifier.height(10.dp))
                        Text(tr("Nic jeszcze nie pobrano"), color = p.content, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(tr("Pliki trafiają do folderu Pobrane w telefonie"), color = p.secondary, fontSize = 13.sp)
                    }
                }
            } else LazyColumn(
                contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 40.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.navigationBarsPadding(),
            ) {
                items(downloads.items, key = { it.id }) { d ->
                    DownloadRow(
                        d,
                        onOpen = { if (d.state == DownloadState.Done) { haptics.tap(); downloads.open(d) } },
                        onCancel = { haptics.dismiss(); downloads.cancel(d) },
                        onRetry = { haptics.confirm(); downloads.retry(d) },
                    ) {
                        haptics.dismiss(); downloads.remove(d)
                    }
                }
                item(key = "clear") {
                    Text(
                        tr("Przytrzymaj, aby usunąć z listy (plik zostaje w telefonie)"),
                        color = p.secondary, fontSize = 12.sp,
                        modifier = Modifier.padding(start = 8.dp, top = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(d: DownloadItem, onOpen: () -> Unit, onCancel: () -> Unit, onRetry: () -> Unit, onRemove: () -> Unit) {
    val p = palette()
    val context = LocalContext.current
    val icon = when {
        d.state == DownloadState.Failed -> Icons.Rounded.ErrorOutline
        d.mime.startsWith("image/") -> Icons.Rounded.Image
        d.mime.startsWith("video/") -> Icons.Rounded.Movie
        d.mime.startsWith("audio/") -> Icons.Rounded.MusicNote
        d.mime == "application/pdf" -> Icons.Rounded.PictureAsPdf
        else -> Icons.Rounded.Description
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(p.card)
            .bouncyClick(0.97f, onLongClick = onRemove, onClick = onOpen)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(
                    if (d.state == DownloadState.Failed) Brush.linearGradient(listOf(p.danger, p.danger))
                    else Brush.linearGradient(listOf(p.accent, p.accent2))
                ),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, Modifier.size(22.dp), tint = Color.White) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(d.name, color = p.content, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val size = if (d.total > 0) Formatter.formatShortFileSize(context, d.total) else null
            val sub = when (d.state) {
                DownloadState.Running -> (if (size != null) tr("%s z %s", Formatter.formatShortFileSize(context, d.done), size) else tr("Pobieram… %s", Formatter.formatShortFileSize(context, d.done))) + (if (d.speed > 0) " · ${Formatter.formatShortFileSize(context, d.speed)}/s" else "")
                DownloadState.Failed -> tr("Nie udało się")
                DownloadState.Done -> listOfNotNull(size, Urls.displayHost(d.url).ifEmpty { null },
                    DateUtils.getRelativeTimeSpanString(d.startedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()).joinToString(" · ")
            }
            Text(sub, color = if (d.state == DownloadState.Failed) p.danger else p.secondary, fontSize = 12.sp, maxLines = 1)
            if (d.state == DownloadState.Running) {
                Spacer(Modifier.height(6.dp))
                val f = if (d.total > 0) (d.done.toFloat() / d.total).coerceIn(0f, 1f) else 0.3f
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(p.content.copy(alpha = 0.1f))) {
                    Box(Modifier.fillMaxWidth(f).height(4.dp).clip(CircleShape).background(Brush.horizontalGradient(listOf(p.accent, p.accent2))))
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        when (d.state) {
            DownloadState.Done -> Icon(Icons.Rounded.CheckCircle, null, Modifier.size(20.dp), tint = p.accent)
            DownloadState.Running -> RowButton(Icons.Rounded.Close, tr("Anuluj"), onCancel)
            DownloadState.Failed -> RowButton(Icons.Rounded.Refresh, tr("Spróbuj ponownie"), onRetry)
        }
    }
}

@Composable
private fun RowButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val p = palette()
    Box(Modifier.size(40.dp).clip(CircleShape).background(p.chip).bouncyClick(0.8f, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(20.dp), tint = p.content)
    }
}

// ------------------------------------------------------------------ favourites on the start screen

/** Rounded site icons in rows of four; tap opens, hold removes. */
@Composable
fun FavoritesGrid(items: List<Favorite>, ink: Color, onOpen: (Favorite) -> Unit, onRemove: (Favorite) -> Unit, /** They pop in one by one. */ arrive: Boolean = false, after: Int = 0) {
    val p = palette()
    val haptics = LocalHaptics.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items.take(12).chunked(4).forEachIndexed { line, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEachIndexed { col, f ->
                    val pop = remember { Animatable(if (arrive && !p.reduceMotion) 0f else 1f) }
                    LaunchedEffect(Unit) { if (pop.value < 1f) { delay(280L + 55L * (after + line * 4 + col)); pop.animateTo(1f, spring(0.55f, 260f)) } }
                    Column(
                        Modifier
                            .graphicsLayer {
                                val v = pop.value
                                alpha = v.coerceIn(0f, 1f); translationY = (1f - v) * 30.dp.toPx()
                                val s = 0.5f + 0.5f * v; scaleX = s; scaleY = s
                            }
                            .width(72.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .bouncyClick(0.88f, onLongClick = { haptics.dismiss(); onRemove(f) }) { haptics.tap(); onOpen(f) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier
                                .size(56.dp)
                                .floating(RoundedCornerShape(19.dp), p, elevation = 6.dp)
                                .clip(RoundedCornerShape(19.dp))
                                .background(Brush.linearGradient(listOf(p.accent, p.accent2))),
                            contentAlignment = Alignment.Center,
                        ) {
                            SiteIcon(f.url, 23f)
                        }
                        Spacer(Modifier.height(6.dp))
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
