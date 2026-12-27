package app.frost.browser.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Urls
import app.frost.browser.util.tr
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay

/** Corner radius of the floating cards. */
private val CARD = RoundedCornerShape(30.dp)

/** A glass card that floats above the bar; tapping outside closes it. */
@Composable
fun FloatingCard(haze: HazeState, onDismiss: () -> Unit, dim: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = if (!dim) 0f else if (p.dark) 0.35f else 0.16f))
            .combinedClickableNoRipple { haptics.fall(); onDismiss() }
            .imePadding(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, bottom = p.aboveBar)
                .fillMaxWidth()
                .floating(CARD, p, elevation = 18.dp)
                .glass(haze, CARD, p, blur = 40, strong = true)
                .combinedClickableNoRipple { }
                .heightIn(max = 620.dp)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) { content() }
    }
}

/** Icon, name and address of what the card is about. */
@Composable
fun SiteHeader(url: String?, title: String, subtitle: String, trailing: @Composable () -> Unit = {}) {
    val p = palette()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Favicon(url, 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = p.content, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, color = p.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

/** Tiles in rows of four that pop in one after another. */
@Composable
fun ActionTiles(actions: List<QuickAction>) {
    val p = palette()
    val haptics = LocalHaptics.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.chunked(4).forEachIndexed { row, chunk ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chunk.forEachIndexed { col, a ->
                    val t = remember { Animatable(if (p.reduceMotion) 1f else 0f) }
                    LaunchedEffect(Unit) {
                        delay((row * 4 + col) * 16L)
                        t.animateTo(1f, Motion.bouncy(p))
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .graphicsLayer {
                                alpha = t.value.coerceIn(0f, 1f) * (if (a.enabled) 1f else 0.35f)
                                val s = 0.7f + 0.3f * t.value
                                scaleX = s; scaleY = s
                            }
                            .height(74.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                when {
                                    a.highlight -> Brush.linearGradient(listOf(p.accent, p.accent2))
                                    a.active -> SolidColor(p.accent.copy(alpha = 0.24f))
                                    else -> SolidColor(p.chip)
                                }
                            )
                            .border(0.7.dp, p.hairline, RoundedCornerShape(20.dp))
                            .bouncyClick(0.88f) { if (a.enabled) { haptics.tap(); a.onClick() } else haptics.error() }
                            .padding(horizontal = 4.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(a.icon, null, Modifier.size(21.dp), tint = if (a.highlight) Color.White else if (a.active) p.accent else p.content)
                        Spacer(Modifier.height(5.dp))
                        Text(
                            a.label, color = if (a.highlight) Color.White else p.content, fontSize = 11.sp, lineHeight = 12.sp,
                            fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                repeat(4 - chunk.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** One line of a menu: icon, words, tap. */
@Composable
fun MenuLine(icon: ImageVector, label: String, detail: String? = null, danger: Boolean = false, onClick: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .bouncyClick(0.97f) { haptics.tap(); onClick() }
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (danger) p.danger else p.content)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = if (danger) p.danger else p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (detail != null) Text(detail, color = p.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A question with "no" and "yes". */
@Composable
fun AskCard(haze: HazeState, icon: ImageVector, title: String, text: String, yes: String, no: String, onAnswer: (Boolean) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    LaunchedEffect(Unit) { haptics.rise() }
    // a tap outside does nothing: a stray touch must not decide about the camera
    FloatingCard(haze, onDismiss = {}) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(Brush.linearGradient(listOf(p.accent, p.accent2))),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, Modifier.size(22.dp), tint = Color.White) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = p.content, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(text, color = p.secondary, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.weight(1f).height(48.dp).clip(CircleShape).background(p.chip).bouncyClick(0.94f) { haptics.fall(); onAnswer(false) },
                contentAlignment = Alignment.Center,
            ) { Text(no, color = p.content, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            Box(Modifier.weight(1f)) { PrimaryButton(yes) { haptics.confirm(); onAnswer(true) } }
        }
    }
}

/** Search inside the page; takes the bar's place at the bottom and rides up with the keyboard. */
@Composable
fun FindBar(
    haze: HazeState,
    query: String,
    current: Int,
    total: Int,
    onQuery: (String) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = palette()
    val haptics = LocalHaptics.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val shape = RoundedCornerShape(25.dp)
    Row(
        modifier
            .fillMaxWidth()
            .imePadding()
            .navigationBarsPadding()
            .padding(start = BAR_SIDE, end = BAR_SIDE, bottom = BAR_BOTTOM)
            .height(50.dp)
            .floating(shape, p)
            .glass(haze, shape, p, strong = true)
            .combinedClickableNoRipple { }
            .padding(start = 18.dp, end = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(tr("Znajdź na stronie"), color = p.secondary, fontSize = 16.sp, maxLines = 1)
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = TextStyle(color = p.content, fontSize = 16.sp),
                cursorBrush = SolidColor(p.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onNext() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        if (query.isNotEmpty()) Text(
            if (total == 0) tr("Brak") else "$current/$total",
            color = if (total == 0) p.danger else p.secondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 8.dp),
        )
        listOf<Triple<ImageVector, String, () -> Unit>>(
            Triple(Icons.Rounded.KeyboardArrowUp, tr("Poprzedni"), onPrevious),
            Triple(Icons.Rounded.KeyboardArrowDown, tr("Następny"), onNext),
            Triple(Icons.Rounded.Close, tr("Zamknij"), onClose),
        ).forEach { (icon, label, act) ->
            Box(Modifier.size(40.dp).clip(CircleShape).bouncyClick(0.8f) { haptics.tick(); act() }, contentAlignment = Alignment.Center) {
                Icon(icon, label, Modifier.size(22.dp), tint = p.content)
            }
        }
    }
}

/** A short message with one action ("Tab closed · Undo"). */
@Composable
fun ActionChip(haze: HazeState, text: String, action: String, icon: ImageVector = Icons.AutoMirrored.Rounded.Undo, modifier: Modifier = Modifier, onAction: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    Row(
        modifier
            .padding(horizontal = 24.dp)
            .floating(CircleShape, p, elevation = 12.dp)
            .glass(haze, CircleShape, p, strong = true)
            .padding(start = 18.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = p.content, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(12.dp))
        Row(
            Modifier
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(p.accent, p.accent2)))
                .bouncyClick(0.9f) { haptics.confirm(); onAction() }
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, Modifier.size(16.dp), tint = Color.White)
            Spacer(Modifier.width(6.dp))
            Text(action, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Host for headers: "example.com", or the whole address when it has none. */
fun hostOrUrl(url: String) = Urls.displayHost(url).ifEmpty { url }
