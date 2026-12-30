package app.frost.browser.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.tr

/*
 * What the whole-screen sheets (settings, library, downloads) are made of. Quiet on purpose: rows lie
 * in groups with hairlines between them, and only what is switched on carries the accent.
 */

/** Space at the sides of a row in a group. */
private val ROW = 18.dp
private val GROUP = RoundedCornerShape(22.dp)

/** The name of the sheet with the way back and the way out. */
@Composable
fun SheetHead(title: String, large: Boolean = true, onBack: (() -> Unit)? = null, modifier: Modifier = Modifier, onClose: () -> Unit) {
    val p = palette()
    Row(modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            Box(Modifier.size(44.dp).clip(CircleShape).bouncyClick(0.86f, onClick = onBack), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, tr("Wstecz"), Modifier.size(23.dp), tint = p.content)
            }
            Spacer(Modifier.width(6.dp))
        } else Spacer(Modifier.width(6.dp))
        Text(
            title, color = p.content, fontSize = if (large) 30.sp else 21.sp, lineHeight = if (large) 36.sp else 26.sp, letterSpacing = if (large) (-0.4).sp else (-0.1).sp,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        RoundButton(Icons.Rounded.Close, tr("Zamknij"), size = 40.dp, onClick = onClose)
    }
}

/** Rows on one card; each child is a row, with a hairline above all but the first. */
@Composable
fun Group(title: String? = null, note: String? = null, content: @Composable () -> Unit) {
    val p = palette()
    Column(Modifier.fillMaxWidth()) {
        if (title != null) Text(title, color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = ROW, end = ROW, top = 6.dp, bottom = 8.dp))
        var lines by remember { mutableStateOf(emptyList<Int>()) }
        Layout(
            content,
            Modifier.fillMaxWidth().clip(GROUP).background(p.card).drawBehind {
                val x = ROW.toPx()
                lines.forEach { y -> drawRect(p.divider, Offset(x, y.toFloat()), Size(size.width - 2 * x, 1.dp.toPx().coerceAtMost(2f))) }
            },
        ) { rows, c ->
            val all = rows.map { it.measure(Constraints(minWidth = c.maxWidth, maxWidth = c.maxWidth)) }
            val at = ArrayList<Int>()
            var y = 0
            all.forEach { at += y; y += it.height }
            val drawn = all.indices.filter { at[it] > 0 && all[it].height > 0 }.map { at[it] }
            if (drawn != lines) lines = drawn
            layout(c.maxWidth, y) { all.forEachIndexed { i, r -> r.place(0, at[i]) } }
        }
        if (note != null) Text(note, color = p.secondary, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = ROW, end = ROW, top = 9.dp))
    }
}

/** Any other content as a row of a group. */
@Composable
fun Plain(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = ROW, vertical = 16.dp), content = content)

/** The common shape of a row: words, and something at the end. Lights up softly under the finger. */
@Composable
fun Line(
    title: String, detail: String? = null, icon: ImageVector? = null, ink: Color = palette().content, enabled: Boolean = true,
    modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, onClick: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {},
) {
    val p = palette()
    val touch = remember { MutableInteractionSource() }
    val down by touch.collectIsPressedAsState()
    val lit by animateFloatAsState(if (down) 1f else 0f, Motion.snappy(p), label = "row")
    Row(
        modifier
            .fillMaxWidth()
            .drawBehind { if (lit > 0f) drawRect(p.content.copy(alpha = 0.05f * lit)) }
            .then(if (onClick != null) Modifier.combinedClickable(touch, null, enabled, onLongClick = onLongClick, onClick = onClick) else Modifier)
            .heightIn(min = 56.dp)
            .padding(horizontal = ROW, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(22.dp), tint = if (ink == p.content) p.content.copy(alpha = 0.82f) else ink)
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = ink, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
            if (!detail.isNullOrBlank()) Text(detail, color = p.secondary, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 1.dp))
        }
        end()
    }
}

/** A row that leads somewhere, with what is set there. */
@Composable
fun Way(title: String, value: String = "", icon: ImageVector? = null, detail: String? = null, onClick: () -> Unit) {
    val p = palette()
    Line(title, detail, icon, onClick = onClick) {
        if (value.isNotBlank()) Text(value, color = p.secondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp))
        Spacer(Modifier.width(6.dp))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(19.dp), tint = p.secondary.copy(alpha = 0.55f))
    }
}

/** A switch with its name; the whole row takes the tap. */
@Composable
fun Toggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val haptics = LocalHaptics.current
    Line(
        title, subtitle, onClick = { onChange(!checked); haptics.tick() },
        modifier = Modifier.semantics { role = Role.Switch; toggleableState = if (checked) ToggleableState.On else ToggleableState.Off },
    ) { Spacer(Modifier.width(16.dp)); Knob(checked) }
}

/** The switch alone. */
@Composable
fun Knob(on: Boolean) {
    val p = palette()
    val t by animateFloatAsState(if (on) 1f else 0f, Motion.snappy(p), label = "knob")
    val off = if (p.dark) Color.White.copy(alpha = 0.17f) else Color(0xFF10204A).copy(alpha = 0.16f)
    Canvas(Modifier.size(46.dp, 28.dp)) {
        val r = size.height / 2
        drawRoundRect(lerp(off, p.accent, t.coerceIn(0f, 1f)), cornerRadius = CornerRadius(r))
        val x = r + (size.width - 2 * r) * t
        drawCircle(Color.Black.copy(alpha = 0.14f), r - 2.5.dp.toPx(), Offset(x, r + 1.dp.toPx()))
        drawCircle(Color.White, r - 3.dp.toPx(), Offset(x, r))
    }
}

/** One of a few, side by side: the raised piece glides to the chosen one. */
@Composable
fun <T> Pick(title: String?, options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) = Plain {
    if (title != null) Text(title, color = palette().content, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 12.dp))
    Segments(options, selected, label, onSelect)
}

@Composable
fun <T> Segments(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    val p = palette()
    val index = options.indexOf(selected).coerceAtLeast(0)
    val at by animateFloatAsState(index.toFloat(), Motion.snappy(p), label = "segment")
    val round = 11.dp
    Row(
        Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(round + 3.dp))
            .background(p.chip)
            .padding(3.dp)
            .drawBehind {
                val w = size.width / options.size
                val r = CornerRadius(round.toPx())
                val shade = Color.Black.copy(alpha = if (p.dark) 0.20f else 0.07f)
                drawRoundRect(shade, Offset(at * w, 1.dp.toPx()), Size(w, size.height), r)
                drawRoundRect(p.raised, Offset(at * w, 0f), Size(w, size.height), r)
            },
    ) {
        options.forEachIndexed { i, o ->
            val ink by animateColorAsState(if (i == index) p.content else p.secondary, Motion.snappy(p), label = "segmentInk")
            Box(Modifier.weight(1f).fillMaxSize().bouncyClick(0.94f) { if (o != selected) onSelect(o) }, contentAlignment = Alignment.Center) {
                Text(label(o), color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** One of many: loose pieces that wrap, so none of them hides beyond the edge. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Pieces(title: String?, options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) = Plain {
    val p = palette()
    if (title != null) Text(title, color = p.content, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 12.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o ->
            val t by animateFloatAsState(if (o == selected) 1f else 0f, Motion.snappy(p), label = "piece")
            val shape = RoundedCornerShape(12.dp)
            Box(
                Modifier
                    .bouncyClick(0.94f) { if (o != selected) onSelect(o) }
                    .clip(shape)
                    .background(lerp(p.chip, p.accentInk.copy(alpha = if (p.dark) 0.18f else 0.10f), t))
                    .border(1.dp, p.accentInk.copy(alpha = 0.55f * t.coerceIn(0f, 1f)), shape)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            ) { Text(label(o), color = lerp(p.content, p.accentInk, t), fontSize = 14.sp, fontWeight = FontWeight.Medium) }
        }
    }
}

/** A value picked by dragging along a line, with its name and what it is now. */
@Composable
fun Slide(title: String, value: Int, range: IntRange, step: Int, label: (Int) -> String, onChange: (Int) -> Unit) = Column(Modifier.fillMaxWidth().padding(start = ROW, end = ROW, top = 16.dp, bottom = 6.dp)) {
    val p = palette()
    val haptics = LocalHaptics.current
    val now by rememberUpdatedState(value)
    val set by rememberUpdatedState(onChange)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = p.content, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Text(label(value), color = p.secondary, fontSize = 14.sp)
    }
    val at by animateFloatAsState((value - range.first) / (range.last - range.first).toFloat(), Motion.snappy(p), label = "slide")
    Canvas(
        Modifier.fillMaxWidth().height(44.dp).pointerInput(range, step) {
            val r = 12.dp.toPx()
            fun pick(x: Float) {
                val t = ((x - r) / (size.width - 2 * r)).coerceIn(0f, 1f)
                val v = (range.first + kotlin.math.round(t * (range.last - range.first) / step).toInt() * step).coerceIn(range)
                if (v != now) { set(v); haptics.tick(0.4f) }
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                // up or down is the page scrolling, not this
                val go = awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() }
                if (go == null) { if (currentEvent.changes.all { !it.pressed && !it.isConsumed }) pick(down.position.x); return@awaitEachGesture }
                pick(go.position.x)
                horizontalDrag(go.id) { pick(it.position.x); it.consume() }
            }
        },
    ) {
        val r = 11.dp.toPx(); val h = 4.dp.toPx(); val y = size.height / 2
        val x = r + (size.width - 2 * r) * at
        val round = CornerRadius(h / 2)
        drawRoundRect(p.content.copy(alpha = 0.12f), Offset(0f, y - h / 2), Size(size.width, h), round)
        drawRoundRect(p.accent, Offset(0f, y - h / 2), Size(x, h), round)
        drawCircle(Color.Black.copy(alpha = if (p.dark) 0.25f else 0.10f), r + 1.dp.toPx(), Offset(x, y + 1.dp.toPx()))
        drawCircle(Color.White, r, Offset(x, y))
    }
}

/** Single-line text field; saves on every change. */
@Composable
fun Field(value: String, hint: String, secret: Boolean = false, onChange: (String) -> Unit) {
    val p = palette()
    var text by remember { mutableStateOf(value) }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(p.chip).padding(horizontal = 14.dp, vertical = 13.dp)) {
        if (text.isEmpty()) Text(hint, color = p.secondary, fontSize = 15.sp, maxLines = 1)
        BasicTextField(
            value = text,
            onValueChange = { text = it; onChange(it) },
            singleLine = true,
            visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            textStyle = TextStyle(color = p.content, fontSize = 15.sp),
            cursorBrush = SolidColor(p.accent),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** The field that looks through a sheet. */
@Composable
fun Finder(query: String, hint: String, onQuery: (String) -> Unit) {
    val p = palette()
    Row(
        Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(15.dp)).background(p.chip).padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, Modifier.size(20.dp), tint = p.secondary)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(hint, color = p.secondary, fontSize = 16.sp, maxLines = 1)
            BasicTextField(
                query, onQuery, singleLine = true, textStyle = TextStyle(color = p.content, fontSize = 16.sp),
                cursorBrush = SolidColor(p.accent), modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) Box(Modifier.size(36.dp).combinedClickableNoRipple { onQuery("") }, contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Close, tr("Wyczyść"), Modifier.size(18.dp), tint = p.secondary)
        }
    }
}

/** The button that is meant to be pressed. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit) = WideButton(text, palette().accent, Color.White, onClick)

/** The other one. */
@Composable
fun SoftButton(text: String, onClick: () -> Unit) = WideButton(text, palette().chip, palette().content, onClick)

@Composable
private fun WideButton(text: String, fill: Color, ink: Color, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().bouncyClick(0.97f, onClick = onClick).clip(RoundedCornerShape(15.dp)).background(fill).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
}

/** A small button at the end of a row. */
@Composable
fun SmallButton(text: String, onClick: () -> Unit) {
    val p = palette()
    Box(
        Modifier.padding(start = 12.dp).bouncyClick(0.93f, onClick = onClick).clip(RoundedCornerShape(12.dp)).background(p.chip).padding(horizontal = 15.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = p.content, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

/** Nothing here yet. */
@Composable
fun Nothing(icon: ImageVector, title: String, text: String = "") {
    val p = palette()
    Column(Modifier.fillMaxSize().padding(horizontal = 40.dp).padding(bottom = 60.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(38.dp), tint = p.secondary.copy(alpha = 0.7f))
        Spacer(Modifier.height(14.dp))
        Text(title, color = p.content, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (text.isNotBlank()) Text(text, color = p.secondary, fontSize = 14.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 5.dp))
    }
}

/** Room for whatever a row shows at its left: keeps pictures and icons in one column. */
val ROW_SIDE: Dp get() = ROW

/** For long lists: row [i] of [n] in a group, drawn on its own so the list can stay lazy. */
@Composable
fun Modifier.inGroup(i: Int, n: Int): Modifier {
    val p = palette()
    val top = if (i == 0) 22.dp else 0.dp
    val foot = if (i == n - 1) 22.dp else 0.dp
    return clip(RoundedCornerShape(top, top, foot, foot)).background(p.card).drawBehind {
        if (i > 0) drawRect(p.divider, Offset(LIST_WORDS.toPx(), 0f), Size(size.width - LIST_WORDS.toPx() - ROW.toPx(), 1.dp.toPx().coerceAtMost(2f)))
    }
}

/** Where the words of a list with pictures begin; its hairlines start there too. */
private val LIST_WORDS = 66.dp

/** A row of such a list: a picture, a name, something about it. */
@Composable
fun Entry(title: String, detail: String, modifier: Modifier = Modifier, detailInk: Color = palette().secondary, onLongClick: (() -> Unit)? = null, onClick: () -> Unit, end: @Composable RowScope.() -> Unit = {}, below: @Composable () -> Unit = {}, picture: @Composable () -> Unit) {
    val p = palette()
    val touch = remember { MutableInteractionSource() }
    val down by touch.collectIsPressedAsState()
    val lit by animateFloatAsState(if (down) 1f else 0f, Motion.snappy(p), label = "row")
    Row(
        modifier
            .fillMaxWidth()
            .drawBehind { if (lit > 0f) drawRect(p.content.copy(alpha = 0.05f * lit)) }
            .combinedClickable(touch, null, onLongClick = onLongClick, onClick = onClick)
            .heightIn(min = 62.dp)
            .padding(start = 16.dp, end = ROW, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { picture() }
        Spacer(Modifier.width(LIST_WORDS - 52.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = p.content, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, color = detailInk, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            below()
        }
        end()
    }
}

/** The words above a group in a lazy list. */
@Composable
fun GroupTitle(text: String) = Text(text, color = palette().secondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = ROW, end = ROW, top = 18.dp, bottom = 8.dp))

/** A small remark at the foot of a list. */
@Composable
fun GroupNote(text: String) = Text(text, color = palette().secondary, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = ROW, end = ROW, top = 10.dp))
