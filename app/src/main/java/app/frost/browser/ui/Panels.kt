package app.frost.browser.ui

import app.frost.browser.util.tr

import kotlinx.coroutines.launch
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.haptics.LocalHaptics
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay

// ---------------------------------------------------------------- summary

sealed interface SummaryState {
    data object Reading : SummaryState
    data class Streaming(val text: String, val done: Boolean) : SummaryState
    data class Failed(val message: String, val inSettings: Boolean = false) : SummaryState
    data object NeedsKey : SummaryState
}

@Composable
fun SummarySheet(
    state: SummaryState,
    title: String,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = palette()
    val haptics = LocalHaptics.current
    PopCard(Spot.Bar(), 480.dp, onOutside = { haptics.fall(); onDismiss() }) {
        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(20.dp)) {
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
                    is SummaryState.Failed -> {
                        Text(state.message, color = p.content, fontSize = 15.sp, lineHeight = 22.sp)
                        if (state.inSettings) {
                            Spacer(Modifier.height(12.dp))
                            PrimaryButton(tr("Otwórz ustawienia")) { haptics.tap(); onOpenSettings() }
                        }
                    }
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
            .panel(CircleShape, p)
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

/** What lies behind the start screen: the accent's soft lights, a photo or just the plain colour. */
@Composable
fun StartBackdrop(private: Boolean, backdrop: app.frost.browser.util.Backdrop, photo: androidx.compose.ui.graphics.ImageBitmap?) {
    val p = palette()
    val onPhoto = !private && backdrop == app.frost.browser.util.Backdrop.Photo && photo != null
    Box(Modifier.fillMaxSize().background(if (private) Color(0xFF0D0B1E) else p.base)) {
        if (onPhoto) {
            androidx.compose.foundation.Image(photo!!, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            // enough shade for the clock and the words to read on any picture
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.42f), Color.Black.copy(alpha = 0.22f), Color.Black.copy(alpha = 0.36f)))))
        } else if (private || backdrop != app.frost.browser.util.Backdrop.Plain) Aurora(auroraColors(p, private), intensity = if (private) 0.8f else if (p.dark) 0.42f else 0.5f)
    }
}

/** Blurred colour blobs drifting slowly behind the logo; violet and quiet when private. */
@Composable
fun StartScreen(
    modifier: Modifier = Modifier,
    private: Boolean = false,
    favorites: List<app.frost.browser.util.Favorite> = emptyList(),
    showGreeting: Boolean = true,
    /** Sites from history the user keeps coming back to. */
    frequent: List<app.frost.browser.util.Favorite> = emptyList(),
    backdrop: app.frost.browser.util.Backdrop = app.frost.browser.util.Backdrop.Aurora,
    photo: androidx.compose.ui.graphics.ImageBitmap? = null,
    /** Already there (a card of the tab switcher, or opened from one): the welcome is not played again. */
    settled: Boolean = false,
    onOpenFavorite: (app.frost.browser.util.Favorite) -> Unit = {},
    onRemoveFavorite: (app.frost.browser.util.Favorite) -> Unit = {},
) {
    val p = palette()
    val turns by rememberTurns(5200, still = p.reduceMotion)
    fun pulse() = 1f - 0.04f * kotlin.math.cos((turns % 1.0) * 2 * Math.PI).toFloat()   // read while drawing only
    val onPhoto = !private && backdrop == app.frost.browser.util.Backdrop.Photo && photo != null
    val content = if (private || onPhoto) Color.White else p.content
    Box(
        modifier
            .fillMaxSize()
            .background(if (private) Color(0xFF0D0B1E) else p.base),
        contentAlignment = Alignment.Center,
    ) {
        StartBackdrop(private, backdrop, photo)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (private) {
                Icon(
                    FrostIcons.Incognito, null,
                    Modifier
                        .size(44.dp)
                        .graphicsLayer { val s = pulse(); scaleX = s; scaleY = s },
                    tint = content,
                )
                Spacer(Modifier.height(8.dp))
                Text(tr("Prywatnie"), color = content, fontSize = 36.sp, fontWeight = FontWeight.Black)
                Text(tr("Bez historii i ciasteczek"), color = content.copy(alpha = 0.65f), fontSize = 16.sp)
            } else {
                if (showGreeting) Welcome(content, onPhoto, settled)
                else FrostMark(size = 84.dp, tile = Color.Transparent, ink = if (p.dark || onPhoto) Color.White else FrostBlue)
            }
            // the sites come up after the greeting
            val sites = remember { Animatable(if (p.reduceMotion || settled) 1f else 0f) }
            LaunchedEffect(Unit) { if (sites.value < 1f) { kotlinx.coroutines.delay(260); sites.animateTo(1f, spring(dampingRatio = 0.82f, stiffness = 170f)) } }
            Column(
                Modifier.graphicsLayer { alpha = sites.value.coerceIn(0f, 1f) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
            // favourites live on the start screen, always
            if (favorites.isNotEmpty()) {
                Spacer(Modifier.height(40.dp))
                FavoritesGrid(favorites, ink = content, onOpen = onOpenFavorite, onRemove = onRemoveFavorite, arrive = !settled)
            }
            if (!private && frequent.isNotEmpty()) {
                Spacer(Modifier.height(if (favorites.isEmpty()) 40.dp else 26.dp))
                Text(tr("Często odwiedzane"), color = content.copy(alpha = 0.7f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                FavoritesGrid(frequent, ink = content, onOpen = onOpenFavorite, onRemove = {}, arrive = !settled, after = favorites.size.coerceAtMost(12))
            }
            }
        }
    }
}

private val greetings = listOf(
    "Cześć!", "Co dziś wyszukasz?", "Witaj z powrotem", "Czego dziś szukasz?", "Miło Cię widzieć",
    "Co nowego w sieci?", "Zaczynamy?", "Hej, co słychać?", "Dokąd dziś?", "Odkryj coś nowego",
    "Zapytaj o cokolwiek", "Świat czeka",
)

/** What the start screen says right now, so its card in the switcher says the same. */
private var lastGreeting: String? = null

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
 * The welcome: the Frost mark freezes into being, branch by branch,
 * then the greeting rises underneath it.
 */
@Composable
private fun Welcome(textInk: Color, onPhoto: Boolean, settled: Boolean) {
    val p = palette()
    val context = androidx.compose.ui.platform.LocalContext.current
    val text = remember { lastGreeting?.takeIf { settled } ?: nextGreeting(context).also { lastGreeting = it } }
    val intro = remember { Animatable(if (p.reduceMotion || settled) 1f else 0f) }
    val words = remember { Animatable(if (p.reduceMotion || settled) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (settled) return@LaunchedEffect
        launch { intro.animateTo(1f, tween(800)) }
        kotlinx.coroutines.delay(420)
        words.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 200f))
    }
    val ink = if (p.dark || onPhoto) Color.White else FrostBlue
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FrostMark(
            size = 84.dp,
            tile = Color.Transparent,
            ink = ink,
            grown = intro.value,
        )
        Spacer(Modifier.height(22.dp))
        Text(
            text,
            color = textInk, fontSize = 30.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.graphicsLayer {
                val w = words.value
                alpha = w.coerceIn(0f, 1f)
                translationY = (1f - w) * 24.dp.toPx()
            },
        )
    }
}
