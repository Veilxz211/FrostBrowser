package app.frost.browser.ui

import app.frost.browser.util.tr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.background
import androidx.compose.material.icons.rounded.History
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Urls
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay


import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.rounded.Calculate
import app.frost.browser.util.Sums
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned

/** The label the bar will show once [text] has been submitted. */
private fun labelAfter(text: String): String {
    val url = Urls.fromInput(text)
    return (Urls.searchQuery(url) ?: Urls.displayHost(url)).ifEmpty { text }
}

/**
 * Full-screen frosted search. The field lives exactly where the bottom bar's capsule is:
 * opening, it grows out of the capsule (the domain label melts into the text field) and
 * rides up with the keyboard; on submit or dismiss the keyboard drops, the field rides
 * down with it, narrows back into the capsule and its text melts back into the domain
 * label – so when the real bar takes over, nothing moves.
 *
 * The mask button in the field switches this search to a private tab.
 */
@Composable
fun SearchOverlay(
    initial: String,
    haze: HazeState,
    webSuggestions: Boolean,
    historySuggestions: suspend (String) -> List<Pair<String, String?>>,
    openTabs: (query: String, private: Boolean) -> List<Pair<String, String>> = { _, _ -> emptyList() },
    onOpenTab: (id: String) -> Unit = {},
    onSubmit: (text: String, private: Boolean) -> Unit,
    onDismiss: () -> Unit,
    actions: List<QuickAction> = emptyList(),
    private: Boolean = false,
    /** What the bar shows right now – the field starts and ends as this label. */
    barLabel: String = "",
    /** The page that label belongs to, for its icon. */
    barUrl: String? = null,
    /** The bar as it will be once the search is gone. */
    resting: () -> Pair<String, String?> = { barLabel to barUrl },
    barSecure: Boolean = true,
    /** The bar has a back arrow. */
    barBack: Boolean = false,
) {
    val p = palette()
    val context = androidx.compose.ui.platform.LocalContext.current
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    var suggestions by remember { mutableStateOf(emptyList<String>()) }
    var visited by remember { mutableStateOf(emptyList<Pair<String, String?>>()) }
    var leaving by remember { mutableStateOf(false) }
    var privateSel by remember { mutableStateOf(private) }
    var homeUrl by remember { mutableStateOf(barUrl) }
    var homeLoads by remember { mutableStateOf(false) }   // a typed address is on its way: the bar shows "stop"
    var homeLabel by remember { mutableStateOf(barLabel.ifEmpty { tr("Szukaj lub wpisz adres") }) }

    // 0 = shaped exactly like the bar's capsule, 1 = the full search field
    val morph = remember { Animatable(if (p.reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        morph.animateTo(1f, Motion.bouncy(p))
    }

    fun leave(label: String) {
        if (leaving) return
        leaving = true
        homeLabel = label.ifEmpty { tr("Szukaj lub wpisz adres") }
        value = value.copy(selection = TextRange.Zero)   // or the text jumps to its end while it leaves
        focusManager.clearFocus()
        keyboard?.hide()
        scope.launch {
            // the keyboard slides away and the field rides down with it (imePadding follows the insets)
            morph.animateTo(0f, if (p.reduceMotion) snap() else spring(dampingRatio = 0.9f, stiffness = 230f))
            onDismiss()
        }
    }
    fun leaveToBar() {
        val (label, url) = resting()
        if (!leaving) homeUrl = url
        leave(label)
    }
    BackHandler(enabled = !leaving) { haptics.fall(); leaveToBar() }

    // Opened on the current page and not edited yet: show page actions instead of suggestions.
    val showActions = actions.isNotEmpty() && value.text == initial

    // switching to a tab that is already open beats opening the page twice
    val typedNow = value.text.trim()
    val open = if (showActions || typedNow.length < 2) emptyList() else remember(typedNow, privateSel) { openTabs(typedNow, privateSel) }

    LaunchedEffect(value.text, privateSel) {
        if (showActions) { suggestions = emptyList(); visited = emptyList(); return@LaunchedEffect }
        delay(120)
        val h = historySuggestions(value.text.trim())
        val s = if (webSuggestions && !privateSel) Urls.suggestions(value.text) else emptyList()
        if ((s.isNotEmpty() && s != suggestions) || (h.isNotEmpty() && h != visited)) haptics.tick(0.25f)
        visited = h
        suggestions = s.filter { q -> h.none { it.first == q } }.take(6 - h.size.coerceAtMost(3))
    }

    fun submit(text: String) {
        if (text.isBlank()) { haptics.error(); return }
        if (leaving) return
        haptics.confirm()
        onSubmit(text, privateSel)   // start loading right away; the field animates home meanwhile
        homeUrl = Urls.fromInput(text)
        homeLoads = true
        leave(labelAfter(text))
    }

    val voice = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { res -> res.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { submit(it) } }

    val m = morph.value
    // private: the field takes a violet tint, smoothly
    val violet = Color(0xFF5B2BD6)
    val tint by animateColorAsState(if (privateSel) violet.copy(alpha = 0.30f) else violet.copy(alpha = 0f), Motion.snappy(p), label = "privTint")
    val maskSpin by animateFloatAsState(if (privateSel) 1f else 0f, Motion.bouncy(p), label = "mask")

    // the private wave: a violet flood with two bright rings that rolls out from the mask across the screen
    var maskCenter by remember { mutableStateOf(Offset.Zero) }
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }
    val wave = remember { Animatable(1f) }
    var waveToPrivate by remember { mutableStateOf(true) }
    fun rollWave(toPrivate: Boolean) {
        waveToPrivate = toPrivate
        if (p.reduceMotion) return
        scope.launch {
            wave.snapTo(0f)
            wave.animateTo(1f, tween(1100, easing = FastOutSlowInEasing))
        }
    }
    val privateWash by animateColorAsState(
        if (privateSel) violet.copy(alpha = 0.22f) else violet.copy(alpha = 0f), tween(700), label = "wash",
    )

    Box(Modifier.fillMaxSize()) {
        // the backdrop fades with the morph
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = m.coerceIn(0f, 1f) }
                .background(p.base)
                .background(privateWash)
                .combinedClickableNoRipple { haptics.fall(); leaveToBar() },
        )

        // the wave itself
        if (wave.value < 1f) Canvas(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { overlayOrigin = it.boundsInRoot().topLeft },
        ) {
            val c = maskCenter - overlayOrigin
            val far = listOf(Offset.Zero, Offset(size.width, 0f), Offset(0f, size.height), Offset(size.width, size.height))
                .maxOf { (it - c).getDistance() }
            val t = wave.value
            val base = if (waveToPrivate) Color(0xFF6B3FE0) else p.accent
            // flood
            drawCircle(base.copy(alpha = 0.32f * (1f - t)), radius = far * t, center = c)
            // leading ring
            drawCircle(
                Brush.radialGradient(
                    listOf(Color.Transparent, base.copy(alpha = 0.75f * (1f - t)), Color.White.copy(alpha = 0.55f * (1f - t)), Color.Transparent),
                    center = c, radius = (far * t).coerceAtLeast(1f),
                ),
                radius = far * t, center = c,
            )
            // trailing ring
            val t2 = ((t - 0.18f) / 0.82f).coerceIn(0f, 1f)
            if (t2 > 0f) drawCircle(
                base.copy(alpha = 0.6f * (1f - t2)), radius = far * t2, center = c,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 14.dp.toPx() * (1f - t2) + 2f),
            )
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(start = BAR_SIDE, end = BAR_SIDE, bottom = BAR_BOTTOM),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val typed = value.text.trim()
            val looksLikeUrl = !showActions && typed.isNotEmpty() && !typed.contains(' ') && Urls.fromInput(typed) != Urls.searchUrl(typed)

            Column(
                Modifier.graphicsLayer {
                    val c = ((m - 0.45f) / 0.55f).coerceIn(0f, 1f)
                    alpha = c
                    translationY = (1f - c) * 40.dp.toPx()
                },
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (showActions) ActionGrid(actions)

                // bottom-up order, so the best match sits right above the field
                val rows = buildList {
                    suggestions.forEach { add(Triple(Icons.Rounded.Search, it, it)) }
                    visited.forEach { (url, title) -> add(Triple(Icons.Rounded.History, title?.ifBlank { null } ?: Urls.displayHost(url), url)) }
                }
                rows.asReversed().forEachIndexed { i, (icon, label, target) ->
                    key(target) {
                        SuggestionRow(rows.size - 1 - i, icon, label) { submit(target) }
                    }
                }
                open.forEach { (id, title) ->
                    key("tab$id") { SuggestionRow(0, Icons.Rounded.Tab, tr("Karta: %s", title)) { haptics.confirm(); onOpenTab(id); leaveToBar() } }
                }
                val sum = remember(typed) { if (showActions) null else Sums.solve(typed) }
                if (sum != null) key("sum") {
                    SuggestionRow(0, Icons.Rounded.Calculate, "= $sum", accent = true) { haptics.confirm(); copyText(context, sum, tr("Skopiowano wynik")) }
                }
                if (looksLikeUrl && sum == null) {
                    key("typed-url") { SuggestionRow(0, Icons.Rounded.Public, typed, accent = true) { submit(typed) } }
                }
                Spacer(Modifier.height(4.dp))
            }

            // the field: the capsule's exact size and spot; its right edge leaves room for the "+" bubble when m -> 0
            Box(
                Modifier
                    .padding(end = ((p.bar + BAR_GAP).value * (1f - m)).coerceAtLeast(0f).dp)
                    .fillMaxWidth()
                    // the capsule's height at rest, a comfortable field while typing
                    .height(androidx.compose.ui.unit.lerp(p.bar, maxOf(p.bar, 54.dp), m.coerceIn(0f, 1f)))
                    .floating(CircleShape, p)
                    .glass(haze, CircleShape, p)
                    // the sheet behind is solid, so the page must not shine through the field alone
                    .background(p.surface.copy(alpha = m.coerceIn(0f, 1f)), CircleShape)
                    .background(tint, CircleShape)
                    .combinedClickableNoRipple { },
            ) {
                // the bar's label, shown while the field is (almost) the capsule
                // (its buttons too, so that nothing appears when the real bar takes over)
                val labelAlpha = 1f - ramp(m, 0.05f, 0.6f)
                if (labelAlpha > 0.01f && homeUrl != null && homeUrl != Urls.HOME) Box(
                    Modifier.align(Alignment.CenterEnd).size(p.bar).graphicsLayer { alpha = 1f - ramp(m, 0f, 0.35f) }, contentAlignment = Alignment.Center,
                ) { Icon(if (homeLoads) Icons.Rounded.Close else Icons.Rounded.Refresh, null, Modifier.size(22.dp), tint = p.secondary) }
                if (labelAlpha > 0.01f && barBack) Box(
                    Modifier.align(Alignment.CenterStart).size(p.bar).graphicsLayer { alpha = 1f - ramp(m, 0f, 0.35f) }, contentAlignment = Alignment.Center,
                ) { Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, null, Modifier.size(19.dp).padding(start = 4.dp), tint = p.content) }
                if (labelAlpha > 0.01f) Row(
                    Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = p.bar - 2.dp)
                        .graphicsLayer { alpha = labelAlpha },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BarSymbol(homeUrl, privateSel, barSecure || homeUrl != barUrl)
                    Spacer(Modifier.width(9.dp))
                    Text(homeLabel, color = if (homeUrl == null || homeUrl == Urls.HOME) p.secondary else p.content, fontSize = BAR_TEXT, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                // the real field
                Row(
                    Modifier
                        .fillMaxSize()
                        .padding(start = 18.dp, end = 6.dp)
                        .graphicsLayer { alpha = ramp(m, 0.25f, 0.8f) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnimatedContent(
                        privateSel,
                        transitionSpec = { (scaleIn(Motion.bouncy(p), 0.4f) + fadeIn()) togetherWith (scaleOut(Motion.snappy(p), 0.4f) + fadeOut()) },
                        label = "fieldIcon",
                    ) { priv ->
                        Icon(
                            if (priv) FrostIcons.Incognito else Icons.Rounded.Search, null,
                            Modifier.size(20.dp),
                            tint = if (priv) Color(0xFFB79CFF) else p.secondary,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) {
                        if (value.text.isEmpty()) {
                            AnimatedContent(
                                privateSel,
                                transitionSpec = { fadeIn(Motion.snappy(p)) togetherWith fadeOut(Motion.snappy(p)) },
                                label = "hint",
                            ) { priv ->
                                Text(if (priv) tr("Szukaj prywatnie") else tr("Szukaj lub wpisz adres"), color = p.secondary, fontSize = 17.sp, maxLines = 1)
                            }
                        }
                        BasicTextField(
                            value = value,
                            onValueChange = { value = it },
                            singleLine = true,
                            textStyle = TextStyle(color = p.content, fontSize = 17.sp),
                            cursorBrush = SolidColor(if (privateSel) Color(0xFF9B7CFF) else p.accent),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { submit(value.text) }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focus),
                        )
                    }
                    if (value.text.isNotEmpty()) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .bouncyClick(0.8f) { haptics.tick(); value = TextFieldValue("") },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Rounded.Close, null, Modifier.size(18.dp), tint = p.secondary) }
                    }
                    // voice, while there is nothing to clear
                    if (value.text.isEmpty()) {
                        val ask = remember {
                            android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
                        }
                        Box(
                            Modifier.size(40.dp).bouncyClick(0.8f) {
                                haptics.rise()
                                if (runCatching { voice.launch(ask) }.isFailure) haptics.error()
                            },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Rounded.Mic, tr("Szukaj głosem"), Modifier.size(20.dp), tint = p.secondary) }
                    }
                    // incognito switch: the mask flips and the field turns violet
                    Box(
                        Modifier
                            .size(38.dp)
                            .onGloballyPositioned { maskCenter = it.boundsInRoot().center }
                            .clip(CircleShape)
                            .background(if (privateSel) violet.copy(alpha = 0.85f) else p.chip, CircleShape)
                            .bouncyClick(0.75f) {
                                privateSel = !privateSel
                                rollWave(privateSel)
                                if (privateSel) haptics.magic() else haptics.fall()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            FrostIcons.Incognito, if (privateSel) tr("Wyłącz tryb prywatny") else tr("Szukaj prywatnie"),
                            Modifier
                                .size(20.dp)
                                .graphicsLayer {
                                    rotationY = maskSpin * 180f
                                    val s = 1f + 0.25f * kotlin.math.sin(maskSpin * Math.PI.toFloat())
                                    scaleX = s; scaleY = s
                                },
                            tint = if (privateSel) Color.White else p.secondary,
                        )
                    }
                }
            }
        }
    }
}
/** A page action shown in the address sheet. */
data class QuickAction(
    val icon: ImageVector,
    val label: String,
    val highlight: Boolean = false,
    val active: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/** Round icon buttons in rows of five; they pop in one after another. */
@Composable
private fun ActionGrid(actions: List<QuickAction>) {
    val p = palette()
    val haptics = LocalHaptics.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        actions.chunked(5).forEachIndexed { row, chunk ->
            Row(Modifier.fillMaxWidth()) {
                chunk.forEachIndexed { col, a ->
                    val t = remember { Animatable(if (p.reduceMotion) 1f else 0f) }
                    LaunchedEffect(Unit) {
                        delay((row * 5 + col) * 24L)
                        t.animateTo(1f, Motion.bouncy(p))
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .graphicsLayer {
                                alpha = t.value.coerceIn(0f, 1f) * (if (a.enabled) 1f else 0.35f)
                                val s = 0.5f + 0.5f * t.value
                                scaleX = s; scaleY = s
                                translationY = (1f - t.value) * 24.dp.toPx()
                            }
                            .bouncyClick(0.85f) { if (a.enabled) { haptics.tap(); a.onClick() } else haptics.error() },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        a.highlight -> Brush.linearGradient(listOf(p.accent, p.accent2))
                                        a.active -> SolidColor(p.accent.copy(alpha = 0.3f))
                                        else -> SolidColor(p.chip)
                                    }
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(a.icon, null, Modifier.size(22.dp), tint = if (a.highlight) Color.White else if (a.active) p.accent else p.content)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(a.label, color = p.content, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                repeat(5 - chunk.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun SuggestionRow(
    distance: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    val p = palette()
    // rows float up one after another, nearest to the field first
    val t = remember { Animatable(if (p.reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        delay(distance * 28L)
        t.animateTo(1f, Motion.bouncy(p))
    }
    Row(
        Modifier
            .graphicsLayer {
                alpha = t.value.coerceIn(0f, 1f)
                translationY = (1f - t.value) * 18.dp.toPx()
            }
            .fillMaxWidth()
            .height(48.dp)
            .background(if (accent) p.accent.copy(alpha = 0.14f) else Color.Transparent, RoundedCornerShape(18.dp))
            .bouncyClick(0.96f, onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = if (accent) p.accent else p.secondary)
        Spacer(Modifier.width(12.dp))
        Text(
            text, color = p.content, fontSize = 16.sp, fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(16.dp), tint = p.secondary)
    }
}
