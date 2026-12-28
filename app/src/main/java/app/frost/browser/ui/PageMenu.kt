package app.frost.browser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Urls
import app.frost.browser.util.tr

/** A menu or a card about something; tapping outside closes it. */
@Composable
fun FloatingCard(onDismiss: () -> Unit, spot: Spot = Spot.Bar(), width: Dp = 480.dp, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    val haptics = LocalHaptics.current
    PopCard(spot, width, onOutside = { haptics.fall(); onDismiss() }) {
        Column(Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState()).padding(padding)) { content() }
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

/** Tiles in rows of four. */
@Composable
fun ActionTiles(actions: List<QuickAction>) {
    val p = palette()
    val haptics = LocalHaptics.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.chunked(4).forEach { chunk ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chunk.forEach { a ->
                    Column(
                        Modifier
                            .weight(1f)
                            .graphicsLayer { alpha = if (a.enabled) 1f else 0.35f }
                            .height(76.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                when {
                                    a.highlight -> Brush.linearGradient(listOf(p.accent, p.accent2))
                                    a.active -> SolidColor(p.accentInk.copy(alpha = if (p.dark) 0.20f else 0.12f))
                                    else -> SolidColor(p.chip)
                                }
                            )
                            .bouncyClick(0.88f) { if (a.enabled) { haptics.tap(); a.onClick() } else haptics.error() }
                            .padding(horizontal = 4.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(a.icon, null, Modifier.size(21.dp), tint = if (a.highlight) Color.White else if (a.active) p.accentInk else p.content)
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
            .padding(horizontal = 13.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(21.dp), tint = if (danger) p.danger else p.content)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = if (danger) p.danger else p.content, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (detail != null) Text(detail, color = p.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A question with "no" and "yes". */
@Composable
fun AskCard(icon: ImageVector, title: String, text: String, yes: String, no: String, onAnswer: (Boolean) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    LaunchedEffect(Unit) { haptics.rise() }
    // a tap outside does nothing: a stray touch must not decide about the camera
    QuestionCard(onOutside = null) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Badge(icon, 56.dp)
            Spacer(Modifier.height(16.dp))
            Text(title, color = p.content, fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(text, color = p.secondary, fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center)
        }
        PopButtons(yes, no, onOk = { onAnswer(true) }, onCancel = { onAnswer(false) })
    }
}

/** Search inside the page; takes the bar's place at the bottom and rides up with the keyboard. */
@Composable
fun FindBar(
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
    val shape = CircleShape
    Row(
        modifier
            .fillMaxWidth()
            .imePadding()
            .navigationBarsPadding()
            .padding(start = BAR_SIDE, end = BAR_SIDE, bottom = BAR_BOTTOM)
            .height(maxOf(p.bar, 50.dp))
            .floating(shape, p)
            .panel(shape, p)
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
fun ActionChip(text: String, action: String, icon: ImageVector = Icons.AutoMirrored.Rounded.Undo, modifier: Modifier = Modifier, onAction: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    Row(
        modifier
            .padding(horizontal = 24.dp)
            .floating(CircleShape, p, elevation = 12.dp)
            .panel(CircleShape, p)
            .padding(start = 18.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = p.content, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(12.dp))
        Row(
            Modifier
                .clip(CircleShape)
                .background(p.accent)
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
