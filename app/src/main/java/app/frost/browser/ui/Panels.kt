package app.frost.browser.ui

import app.frost.browser.util.tr

import kotlinx.coroutines.launch
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.haptics.LocalHaptics
import dev.chrisbanes.haze.HazeState
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

// ---------------------------------------------------------------- menu

enum class MenuAction { Forward, Reload, Share, Summarize, CopyLink, Archive, Bookmark, Library, NewSearch, Settings }

/** Grid of actions that springs out of the "…" button; buttons cascade in one after another. */
@Composable
fun MenuSheet(
    haze: HazeState,
    canForward: Boolean,
    bookmarked: Boolean,
    onAction: (MenuAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = palette()
    val haptics = LocalHaptics.current
    Box(
        Modifier
            .fillMaxSize()
            .combinedClickableNoRipple { haptics.fall(); onDismiss() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, bottom = 78.dp)
                .fillMaxWidth()
                .glass(haze, RoundedCornerShape(30.dp), p, strong = true)
                .combinedClickableNoRipple { }
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            var i = 0
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MenuButton(i++, Icons.Rounded.AutoAwesome, tr("Streść"), highlight = true) { onAction(MenuAction.Summarize) }
                MenuButton(i++, Icons.Rounded.Refresh, tr("Odśwież")) { onAction(MenuAction.Reload) }
                MenuButton(i++, Icons.AutoMirrored.Rounded.ArrowForward, tr("Dalej"), enabled = canForward) { onAction(MenuAction.Forward) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MenuButton(i++, if (bookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, if (bookmarked) tr("W zakładkach") else tr("Zakładka"), active = bookmarked) {
                    onAction(MenuAction.Bookmark)
                }
                MenuButton(i++, Icons.Rounded.Share, tr("Udostępnij")) { onAction(MenuAction.Share) }
                MenuButton(i++, Icons.Rounded.ContentCopy, tr("Kopiuj link")) { onAction(MenuAction.CopyLink) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MenuButton(i++, Icons.Rounded.AutoStories, tr("Biblioteka")) { onAction(MenuAction.Library) }
                MenuButton(i++, Icons.Rounded.Inventory2, tr("Archiwizuj")) { onAction(MenuAction.Archive) }
                MenuButton(i, Icons.Rounded.Settings, tr("Ustawienia")) { onAction(MenuAction.Settings) }
            }
        }
    }
}

@Composable
private fun RowScope.MenuButton(
    index: Int,
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    highlight: Boolean = false,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val p = palette()
    val haptics = LocalHaptics.current
    // staggered entrance
    val t = remember { Animatable(if (p.reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        delay(index * 22L)
        t.animateTo(1f, Motion.bouncy(p))
    }
    Column(
        Modifier
            .weight(1f)
            .graphicsLayer {
                alpha = t.value.coerceIn(0f, 1f) * (if (enabled) 1f else 0.35f)
                val s = 0.6f + 0.4f * t.value
                scaleX = s; scaleY = s
                translationY = (1f - t.value) * 30.dp.toPx()
            }
            .height(76.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(
                when {
                    highlight -> Brush.linearGradient(listOf(p.accent.copy(alpha = 0.30f), p.accent2.copy(alpha = 0.30f)))
                    active -> SolidColor(p.accent.copy(alpha = 0.22f))
                    else -> SolidColor(p.chip)
                }
            )
            .bouncyClick(0.9f) { if (enabled) { haptics.tap(); onClick() } else haptics.error() },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = if (active) p.accent else p.content)
        Spacer(Modifier.height(6.dp))
        Text(label, color = p.content, fontSize = 12.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 1)
    }
}

// ---------------------------------------------------------------- summary

sealed interface SummaryState {
    data object Reading : SummaryState
    data class Streaming(val text: String, val done: Boolean) : SummaryState
    data class Failed(val message: String) : SummaryState
    data object NeedsKey : SummaryState
}

@Composable
fun SummarySheet(
    state: SummaryState,
    title: String,
    haze: HazeState,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = palette()
    val haptics = LocalHaptics.current
    Box(
        Modifier
            .fillMaxSize()
            .combinedClickableNoRipple { haptics.fall(); onDismiss() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, bottom = 78.dp)
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .glass(haze, RoundedCornerShape(30.dp), p, strong = true)
                .combinedClickableNoRipple { }
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(p.accent, p.accent2))),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(16.dp), tint = Color.White) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(tr("Streszczenie"), color = p.content, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    if (title.isNotBlank()) Text(title, color = p.secondary, fontSize = 12.sp, maxLines = 1)
                }
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(p.chip)
                        .bouncyClick(0.8f) { haptics.fall(); onDismiss() },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Close, null, Modifier.size(16.dp), tint = p.secondary) }
            }
            Spacer(Modifier.height(14.dp))
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when (state) {
                    SummaryState.Reading -> ShimmerLines()
                    is SummaryState.Streaming -> if (state.text.isEmpty()) ShimmerLines() else Text(
                        markdown(state.text, p.content),
                        color = p.content, fontSize = 15.sp, lineHeight = 22.sp,
                    )
                    is SummaryState.Failed -> Text(state.message, color = p.danger, fontSize = 15.sp)
                    SummaryState.NeedsKey -> {
                        Text(
                            tr("Do streszczeń potrzebny jest klucz API. Wybierz w ustawieniach darmowy model (Groq, OpenRouter, Gemini) albo Claude i wklej klucz."),
                            color = p.content, fontSize = 15.sp,
                        )
                        Spacer(Modifier.height(12.dp))
                        PrimaryButton(tr("Otwórz ustawienia")) { haptics.tap(); onOpenSettings() }
                    }
                }
            }
        }
    }
}

/** Placeholder lines with a light sweeping across, while Claude is thinking. */
@Composable
private fun ShimmerLines() {
    val p = palette()
    val sweep = rememberInfiniteTransition(label = "shimmer")
    val x by sweep.animateFloat(
        -1f, 2f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "x",
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(1f, 0.92f, 0.97f, 0.6f).forEach { w ->
            Box(
                Modifier
                    .fillMaxWidth(w)
                    .height(14.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(p.chip, p.accent.copy(alpha = 0.25f), p.chip),
                            start = Offset(x * 800f - 300f, 0f),
                            end = Offset(x * 800f + 300f, 0f),
                        )
                    )
            )
        }
    }
}

/** Tiny Markdown: **bold** and "- " / "* " bullets. Enough for summaries. */
private fun markdown(src: String, color: Color): AnnotatedString = buildAnnotatedString {
    src.lines().forEachIndexed { i, raw ->
        if (i > 0) append('\n')
        var line = raw
        if (line.startsWith("- ") || line.startsWith("* ")) {
            append("•  ")
            line = line.drop(2)
        }
        val parts = line.split("**")
        parts.forEachIndexed { j, part ->
            if (j % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = color)) { append(part) }
            else append(part)
        }
    }
}

// ---------------------------------------------------------------- gesture hints

/** Grows from the top as you pull the page down; the arrow winds up and turns blue when letting go will reload. */
@Composable
fun PullToReloadIndicator(fraction: Float, haze: HazeState, modifier: Modifier = Modifier) {
    if (fraction <= 0.02f) return
    val p = palette()
    val armed = fraction >= 1f
    Column(
        modifier
            .statusBarsPadding()
            .padding(top = 12.dp)
            .graphicsLayer {
                val f = fraction.coerceAtMost(1.15f)
                alpha = (fraction * 1.5f).coerceAtMost(1f)
                scaleX = 0.6f + 0.4f * f
                scaleY = 0.6f + 0.4f * f
                translationY = (f * 40.dp.toPx())
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .glass(haze, CircleShape, p)
                .background(if (armed) p.accent else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Refresh, null,
                Modifier
                    .size(24.dp)
                    .graphicsLayer { rotationZ = fraction.coerceAtMost(1.15f) * 300f },
                tint = if (armed) Color.White else p.content,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            if (armed) tr("Puść, aby odświeżyć") else tr("Ciągnij, aby odświeżyć"),
            color = p.content, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier
                .glass(haze, CircleShape, p, blur = 16)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** Appears while pinching inwards; fills up until a summary is armed. */
@Composable
fun PinchIndicator(fraction: Float, haze: HazeState, modifier: Modifier = Modifier) {
    if (fraction <= 0.05f) return
    val p = palette()
    val armed = fraction >= 1f
    Row(
        modifier
            .graphicsLayer {
                alpha = (fraction * 2f).coerceAtMost(1f)
                val s = 0.8f + 0.25f * fraction.coerceAtMost(1f)
                scaleX = s; scaleY = s
            }
            .glass(haze, CircleShape, p, strong = true)
            .background(
                Brush.horizontalGradient(
                    listOf(p.accent.copy(alpha = 0.35f * fraction.coerceAtMost(1f)), p.accent2.copy(alpha = 0.35f * fraction.coerceAtMost(1f)))
                ),
                CircleShape,
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.AutoAwesome, null,
            Modifier
                .size(20.dp)
                .graphicsLayer { rotationZ = fraction.coerceAtMost(1.3f) * 180f },
            tint = if (armed) p.accent else p.content,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            if (armed) tr("Puść, aby streścić") else tr("Ściśnij, aby streścić"),
            color = p.content, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        )
    }
}

// ---------------------------------------------------------------- start screen
// ---------------------------------------------------------------- start screen

/** Blurred colour blobs drifting slowly behind the logo; violet and quiet when private. */
@Composable
fun StartScreen(
    modifier: Modifier = Modifier,
    private: Boolean = false,
    favorites: List<app.frost.browser.util.Favorite> = emptyList(),
    showGreeting: Boolean = true,
    onOpenFavorite: (app.frost.browser.util.Favorite) -> Unit = {},
    onRemoveFavorite: (app.frost.browser.util.Favorite) -> Unit = {},
) {
    val p = palette()
    val drift = rememberInfiniteTransition(label = "start")
    val t by drift.animateFloat(
        0f, 360f,
        infiniteRepeatable(tween(if (p.reduceMotion) 1_000_000 else 24_000, easing = LinearEasing), RepeatMode.Restart),
        label = "t",
    )
    val pulse by drift.animateFloat(0.96f, 1.04f, infiniteRepeatable(tween(2600), RepeatMode.Reverse), label = "pulse")
    val content = if (private) Color.White else p.content
    Box(
        modifier
            .fillMaxSize()
            .background(if (private) Color(0xFF0D0B1E) else p.base),
        contentAlignment = Alignment.Center,
    ) {
        Aurora(auroraColors(p, private), intensity = if (private) 0.9f else if (p.dark) 0.6f else 0.7f)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (private) {
                Icon(
                    FrostIcons.Incognito, null,
                    Modifier
                        .size(44.dp)
                        .graphicsLayer { scaleX = pulse; scaleY = pulse },
                    tint = content,
                )
                Spacer(Modifier.height(8.dp))
                Text(tr("Prywatnie"), color = content, fontSize = 36.sp, fontWeight = FontWeight.Black)
                Text(tr("Bez historii i ciasteczek"), color = content.copy(alpha = 0.65f), fontSize = 16.sp)
            } else {
                if (showGreeting) Welcome(t)
                else FrostMark(size = 84.dp, tile = Color.Transparent, ink = if (p.dark) Color.White else FrostBlue, spin = t)
            }
            // favourites live on the start screen, always
            if (favorites.isNotEmpty()) {
                Spacer(Modifier.height(40.dp))
                FavoritesGrid(favorites, ink = content, onOpen = onOpenFavorite, onRemove = onRemoveFavorite)
            }
        }
    }
}

private val greetings = listOf(
    "Cześć!", "Co dziś wyszukasz?", "Witaj z powrotem", "Czego dziś szukasz?", "Miło Cię widzieć",
    "Co nowego w sieci?", "Zaczynamy?", "Hej, co słychać?", "Dokąd dziś?", "Odkryj coś nowego",
    "Zapytaj o cokolwiek", "Świat czeka",
)

/** A different line on every visit (and a time-of-day one now and then). */
private fun nextGreeting(context: android.content.Context): String {
    val sp = context.getSharedPreferences("frost_welcome", android.content.Context.MODE_PRIVATE)
    val n = sp.getInt("n", 0)
    sp.edit().putInt("n", n + 1).apply()
    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    if (n % 4 == 3) return when (hour) {
        in 5..11 -> tr("Dzień dobry")
        in 12..17 -> tr("Miłego popołudnia")
        in 18..22 -> tr("Dobry wieczór")
        else -> tr("Nocne szukanie?")
    }
    return tr(greetings[n % greetings.size])
}

/**
 * The welcome: the bare ice crystal spins in (a quick whirl that settles into a slow turn),
 * then the greeting rises underneath it.
 */
@Composable
private fun Welcome(slowSpin: Float) {
    val p = palette()
    val context = androidx.compose.ui.platform.LocalContext.current
    val text = remember { nextGreeting(context) }
    val intro = remember { Animatable(if (p.reduceMotion) 1f else 0f) }
    val words = remember { Animatable(if (p.reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        launch { intro.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 160f)) }
        kotlinx.coroutines.delay(280)
        words.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 200f))
    }
    val ink = if (p.dark) Color.White else FrostBlue
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FrostMark(
            size = 84.dp,
            tile = Color.Transparent,
            ink = ink,
            // one and a half extra turns on the way in, then the slow drift
            spin = slowSpin + (1f - intro.value) * -540f,
            modifier = Modifier.graphicsLayer {
                val i = intro.value
                alpha = i.coerceIn(0f, 1f)
                val sc = 0.3f + 0.7f * i
                scaleX = sc; scaleY = sc
            },
        )
        Spacer(Modifier.height(22.dp))
        Text(
            text,
            color = p.content, fontSize = 28.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.graphicsLayer {
                val w = words.value
                alpha = w.coerceIn(0f, 1f)
                translationY = (1f - w) * 24.dp.toPx()
            },
        )
    }
}
