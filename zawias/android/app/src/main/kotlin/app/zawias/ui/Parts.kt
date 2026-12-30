package app.zawias.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zawias.R
import app.zawias.core.Game
import app.zawias.core.Hub
import app.zawias.core.nowSeconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun Label(text: String, style: TextStyle, color: Color = Ink, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Start) =
    BasicText(text, modifier, style.copy(color = color, textAlign = align), maxLines = lines, overflow = TextOverflow.Ellipsis)

/** Jedna duża linia, która zmniejsza się, zamiast łamać słowo. */
@Composable
fun BigLine(text: String, style: TextStyle, color: Color = Ink, modifier: Modifier = Modifier) =
    BasicText(text, modifier, style.copy(color = color), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(24.sp, style.fontSize, 1.sp))

@Composable
fun Glyph(icon: ImageVector, color: Color, size: Dp = 24.dp, modifier: Modifier = Modifier) =
    Image(rememberVectorPainter(icon), null, modifier.size(size), colorFilter = ColorFilter.tint(color))

@Composable
fun Mark(size: Dp, modifier: Modifier = Modifier) = Image(painterResource(R.drawable.znak_duzy), null, modifier.size(size))

/** Jeden główny na ekranie, reszta spokojniejsza. */
enum class Weight {
    MAIN, SECOND, QUIET;
    val back get() = when (this) { MAIN -> Blue; SECOND -> Tint; QUIET -> Back }
    val down get() = when (this) { MAIN -> BlueDown; SECOND -> TintDown; QUIET -> Tint }
    val ink get() = when (this) { MAIN -> White; SECOND -> Accent; QUIET -> Soft }
}

/** Płaski przycisk. [fill] od 0 do 1 pokazuje, ile zostało do odblokowania. */
@Composable
fun Key(label: String, weight: Weight, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, fill: Float = 1f, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val back by animateColorAsState(if (pressed) weight.down else weight.back, tween(if (pressed) 0 else 220), label = "tło")
    val haptic = LocalHapticFeedback.current
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(back)
            .drawBehind { if (fill < 1f) drawRect(weight.down, size = Size(size.width * fill, size.height)) }
            .clickable(touch, null, enabled, role = Role.Button) { haptic.performHapticFeedback(HapticFeedbackType.ContextClick); onClick() }
            .heightIn(min = if (weight == Weight.QUIET) 52.dp else 60.dp).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) { Glyph(icon, weight.ink, 22.dp); Spacer(Modifier.width(10.dp)) }
        Label(label, Type.key, weight.ink, lines = 2, align = TextAlign.Center)
    }
}

/** Przewijana treść rozpływa się w tle, zamiast ucinać się nad przyciskiem. */
fun Modifier.softEnd() = drawWithContent {
    drawContent()
    val h = 24.dp.toPx()
    drawRect(Brush.verticalGradient(listOf(Back.copy(alpha = 0f), Back), size.height - h, size.height), Offset(0f, size.height - h), Size(size.width, h))
}

/** Cienka linia między wierszami. */
@Composable
fun Rule(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(Hair))

@Composable
fun Line(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) = Row(
    modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
        .heightIn(min = 60.dp).padding(vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically, content = content,
)

@Composable
fun SwitchLine(title: String, sub: String?, on: Boolean, change: (Boolean) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val x by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium), label = "przełącznik")
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch) { haptic.performHapticFeedback(HapticFeedbackType.ContextClick); change(it) }
            .heightIn(min = 64.dp).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Label(title, Type.body)
            if (sub != null) Label(sub, Type.small, Soft)
        }
        Canvas(Modifier.size(50.dp, 30.dp)) {
            drawRoundRect(lerp(Off, Blue, x), cornerRadius = CornerRadius(size.height / 2))
            drawCircle(White, size.height / 2 - 3.dp.toPx(), Offset(size.height / 2 + x * (size.width - size.height), size.height / 2))
        }
    }
}

/** Kilka wartości obok siebie. */
@Composable
fun <T> Choice(options: List<Pair<T, String>>, value: T, modifier: Modifier = Modifier, change: (T) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val at = options.indexOfFirst { it.first == value }.coerceAtLeast(0)
    val x by animateFloatAsState(at.toFloat(), spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow), label = "wybór")
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Tint).drawBehind {
            val w = size.width / options.size; val m = 4.dp.toPx()
            drawRoundRect(Raised, Offset(x * w + m, m), Size(w - 2 * m, size.height - 2 * m), CornerRadius(10.dp.toPx()))
        },
    ) {
        for ((v, label) in options) Box(
            Modifier.weight(1f).semantics { selected = v == value }.clickable(remember { MutableInteractionSource() }, null, role = Role.RadioButton) {
                if (v != value) { haptic.performHapticFeedback(HapticFeedbackType.ContextClick); change(v) }
            }.heightIn(min = 48.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center,
        ) { Label(label, Type.body, if (v == value) Accent else Soft, lines = 1, align = TextAlign.Center) }
    }
}

@Composable
fun Field(
    text: String, hint: String, modifier: Modifier = Modifier, options: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default,
    single: Boolean = true, end: @Composable (() -> Unit)? = null, change: (String) -> Unit,
) = BasicTextField(
    text, change, modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Tint), textStyle = Type.body.copy(color = Ink), singleLine = single, maxLines = 4,
    cursorBrush = SolidColor(Accent), keyboardOptions = options, keyboardActions = actions,
    decorationBox = { inner ->
        Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).heightIn(min = 60.dp).padding(horizontal = 18.dp, vertical = 14.dp), contentAlignment = Alignment.CenterStart) {
                if (text.isEmpty()) Label(hint, Type.body, Soft, lines = 1)
                inner()
            }
            end?.invoke()
        }
    },
)

private val covers = android.util.LruCache<String, ImageBitmap>(80)

/** Okładka gry. Ikony z 3DS mają 48 pikseli, więc zostają ostre, jak na konsoli. */
@Composable
fun Cover(game: Game?, size: Dp, modifier: Modifier = Modifier, empty: ImageVector = Icons.Console) {
    val count by Hub.iconCount.collectAsState()
    val image by produceState(game?.let { covers.get(it.id) }, game, count) {
        value = game?.let { covers.get(it.id) }
        if (value == null && game != null) value = withContext(Dispatchers.IO) {
            val f = Hub.iconFile(game.id)
            if (f.exists()) BitmapFactory.decodeFile(f.path)?.asImageBitmap()?.also { covers.put(game.id, it) } else null
        }
    }
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.22f)).background(Tint), contentAlignment = Alignment.Center) {
        val i = image
        if (i != null) Image(i, null, Modifier.size(size), contentScale = ContentScale.Crop, filterQuality = if (i.width <= 64) FilterQuality.None else FilterQuality.Medium)
        else if (game != null) Label(game.name.first().uppercase(), Type.head.copy(fontSize = Type.head.fontSize * (size.value / 48f)), Accent)
        else Glyph(empty, Accent, size * 0.5f)
    }
}

/** Cienki pasek, który jedzie w kółko, dopóki na coś czekamy. */
@Composable
fun Progress(modifier: Modifier = Modifier) {
    val phase by rememberInfiniteTransition(label = "czekanie").animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Restart), label = "faza")
    Canvas(modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))) {
        drawRect(Tint)
        val w = size.width * 0.32f
        drawRoundRect(Blue, Offset(-w + phase * (size.width + w), 0f), Size(w, size.height), CornerRadius(size.height / 2))
    }
}

/** Zegar odświeżany co sekundę. */
@Composable
fun rememberNow(): Long {
    val now by produceState(nowSeconds()) { while (true) { value = nowSeconds(); delay(1000 - System.currentTimeMillis() % 1000) } }
    return now
}

fun clockText(seconds: Long): String = "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
