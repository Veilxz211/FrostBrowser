package app.zawias.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zawias.core.Game
import app.zawias.core.Hub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun Label(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Start) =
    BasicText(text, modifier, style.copy(color = color, textAlign = align), maxLines = lines, overflow = TextOverflow.Ellipsis)

/** Jedna duża linia, która zmniejsza się, zamiast łamać słowo. */
@Composable
fun BigLine(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) =
    BasicText(text, modifier, style.copy(color = color), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(24.sp, style.fontSize, 1.sp))

@Composable
fun Glyph(icon: ImageVector, color: Color, size: Dp = 24.dp, modifier: Modifier = Modifier) =
    Image(rememberVectorPainter(icon), null, modifier.size(size), colorFilter = ColorFilter.tint(color))

/**
 * Klawisz jak na konsoli: ma widoczną krawędź i naprawdę się wciska, razem z palcem.
 * [fill] od 0 do 1 pokazuje, ile zostało do odblokowania.
 */
@Composable
fun Key(
    label: String, color: Color, edge: Color, modifier: Modifier = Modifier, icon: ImageVector? = null, ink: Color = Color.White,
    height: Dp = 68.dp, style: TextStyle = Type.key, enabled: Boolean = true, fill: Float = 1f, center: Boolean = false, onClick: () -> Unit,
) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val down by animateFloatAsState(if (pressed) 1f else 0f, spring(stiffness = if (pressed) Spring.StiffnessHigh else Spring.StiffnessMediumLow, dampingRatio = 0.55f), label = "wcisk")
    val haptic = LocalHapticFeedback.current
    val depth = 6.dp
    Box(
        modifier.fillMaxWidth().heightIn(min = height + depth)
            .clickable(touch, null, enabled, role = Role.Button) { haptic.performHapticFeedback(HapticFeedbackType.ContextClick); onClick() }
            .drawBehind {
                val d = depth.toPx(); val r = CornerRadius(22.dp.toPx())
                val s = Size(size.width, size.height - d)
                val soft = lerp(color, edge, 0.35f)
                drawRoundRect(edge, Offset(0f, d), s, r)
                drawRoundRect(if (fill < 1f) soft else color, Offset(0f, d * down), s, r)
                if (fill in 0.001f..0.999f) clipRectTo(size.width * fill) { drawRoundRect(color, Offset(0f, d * down), s, r) }
            }
            .padding(bottom = depth)
            .graphicsLayer { translationY = depth.toPx() * down; alpha = if (enabled) 1f else 0.75f },
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (center) Arrangement.Center else Arrangement.Start) {
            if (icon != null) { Glyph(icon, ink, 30.dp); Spacer(Modifier.width(14.dp)) }
            Label(label, style, ink, lines = 2)
        }
    }
}

private inline fun androidx.compose.ui.graphics.drawscope.DrawScope.clipRectTo(right: Float, block: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    drawContext.canvas.save()
    drawContext.canvas.clipRect(0f, 0f, right, size.height)
    block()
    drawContext.canvas.restore()
}

/** Miękka płyta na grupę treści. */
@Composable
fun Plate(modifier: Modifier = Modifier, color: Color = LocalColors.current.surface, pad: Dp = 18.dp, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(color).padding(pad), content = content)

@Composable
fun Line(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) = Row(
    modifier.fillMaxWidth().then(if (onClick != null) Modifier.clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClick = onClick) else Modifier)
        .heightIn(min = 60.dp).padding(horizontal = 4.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, content = content,
)

/** Przełącznik wygląda jak suwak głośności konsoli. */
@Composable
fun SwitchLine(title: String, sub: String?, on: Boolean, change: (Boolean) -> Unit) {
    val c = LocalColors.current
    val haptic = LocalHapticFeedback.current
    val x by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium), label = "przełącznik")
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).toggleable(on, role = Role.Switch) { haptic.performHapticFeedback(HapticFeedbackType.ContextClick); change(it) }
            .heightIn(min = 60.dp).padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 14.dp)) {
            Label(title, Type.body, c.ink)
            if (sub != null) Label(sub, Type.small, c.soft)
        }
        Canvas(Modifier.size(54.dp, 32.dp)) {
            drawRoundRect(lerp(if (c.dark) Color(0xFF4A4465) else c.edge, Green, x), cornerRadius = CornerRadius(size.height / 2))
            val r = size.height / 2 - 4.dp.toPx()
            drawCircle(Color.White, r, Offset(size.height / 2 + x.coerceIn(-0.05f, 1.05f) * (size.width - size.height), size.height / 2))
        }
    }
}

/** Kilka wartości obok siebie; wybrana jest wciśnięta. */
@Composable
fun <T> Choice(options: List<Pair<T, String>>, value: T, modifier: Modifier = Modifier, change: (T) -> Unit) {
    val c = LocalColors.current
    val haptic = LocalHapticFeedback.current
    val at = options.indexOfFirst { it.first == value }.coerceAtLeast(0)
    val x by animateFloatAsState(at.toFloat(), spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), label = "wybór")
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.field).drawBehind {
            val w = size.width / options.size; val m = 4.dp.toPx()
            drawRoundRect(if (c.dark) PlumUp.copy(alpha = 1f) else Color.White, Offset(x * w + m, m), Size(w - 2 * m, size.height - 2 * m), CornerRadius(14.dp.toPx()))
        },
    ) {
        for ((v, label) in options) Box(
            Modifier.weight(1f).clickable(remember { MutableInteractionSource() }, null, role = Role.RadioButton) {
                if (v != value) { haptic.performHapticFeedback(HapticFeedbackType.ContextClick); change(v) }
            }.heightIn(min = 50.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center,
        ) { Label(label, Type.body, if (v == value) c.ink else c.soft, lines = 1, align = TextAlign.Center) }
    }
}

@Composable
fun Field(
    text: String, hint: String, modifier: Modifier = Modifier, icon: ImageVector? = null, dark: Boolean = LocalColors.current.dark, back: Color = LocalColors.current.field,
    style: TextStyle = Type.body, options: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default, single: Boolean = true, change: (String) -> Unit,
) {
    val ink = if (dark) Shell else Plum
    val soft = if (dark) ShellSoft else Color(0xFF615D77)
    BasicTextField(
        text, change, modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(back), textStyle = style.copy(color = ink), singleLine = single, maxLines = 4,
        cursorBrush = SolidColor(Red), keyboardOptions = options, keyboardActions = actions,
        decorationBox = { inner ->
            Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) { Glyph(icon, soft, 24.dp); Spacer(Modifier.width(12.dp)) }
                Box(Modifier.weight(1f)) {
                    if (text.isEmpty()) Label(hint, style, soft, lines = 1)
                    inner()
                }
            }
        },
    )
}

private val covers = android.util.LruCache<String, ImageBitmap>(80)

/** Okładka gry. Ikony z 3DS mają 48 pikseli, więc zostają ostre, jak na konsoli. */
@Composable
fun Cover(game: Game?, size: Dp, modifier: Modifier = Modifier, empty: ImageVector = Icons.Console, back: Color = PlumUp) {
    val count by Hub.iconCount.collectAsState()
    val image by produceState(game?.let { covers.get(it.id) }, game, count) {
        value = game?.let { covers.get(it.id) }
        if (value == null && game != null) value = withContext(Dispatchers.IO) {
            val f = Hub.iconFile(game.id)
            if (f.exists()) BitmapFactory.decodeFile(f.path)?.asImageBitmap()?.also { covers.put(game.id, it) } else null
        }
    }
    val shape = RoundedCornerShape(size * 0.24f)
    Box(modifier.size(size).clip(shape).background(back), contentAlignment = Alignment.Center) {
        val i = image
        if (i != null) Image(i, null, Modifier.size(size), contentScale = ContentScale.Crop, filterQuality = if (i.width <= 64) FilterQuality.None else FilterQuality.Medium)
        else if (game != null) Label(game.name.first().uppercase(), Type.head.copy(fontSize = Type.head.fontSize * (size.value / 48f)), ShellSoft)
        else Glyph(empty, ShellSoft, size * 0.55f)
    }
}
