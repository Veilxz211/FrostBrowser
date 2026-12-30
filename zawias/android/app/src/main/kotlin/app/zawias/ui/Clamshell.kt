package app.zawias.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zawias.R
import app.zawias.core.nowSeconds
import kotlinx.coroutines.delay

/** Klapka konsoli: ciemny ekran, który przy wejściu otwiera się na zawiasie. [open] od 0 do 1. */
@Composable
fun Lid(modifier: Modifier = Modifier, color: Color = Plum, open: () -> Float = { 1f }, content: @Composable BoxScope.() -> Unit) = Box(
    modifier.fillMaxWidth().graphicsLayer {
        val o = open()
        transformOrigin = TransformOrigin(0.5f, 1f)
        cameraDistance = 14f
        rotationX = (1 - o) * -72f
        alpha = (o * 3f).coerceIn(0f, 1f)
    }.clip(RoundedCornerShape(34.dp)).background(color), content = content,
)

/** Czerwony zawias łączący obie połówki. */
@Composable
fun Hinge(modifier: Modifier = Modifier) = Canvas(modifier.fillMaxWidth().height(20.dp)) {
    val w = size.width * 0.46f; val r = CornerRadius(9.dp.toPx())
    val x = (size.width - w) / 2
    drawRoundRect(RedEdge, Offset(x, 2.dp.toPx()), Size(w, size.height - 4.dp.toPx()), r)
    drawRoundRect(Red, Offset(x + w * 0.27f, 2.dp.toPx()), Size(w * 0.46f, size.height - 4.dp.toPx()), r)
}

/** Otwieranie klapki przy wejściu na ekran. */
@Composable
fun rememberOpening(key: Any? = Unit): Animatable<Float, *> {
    val a = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { a.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 210f)) }
    return a
}

@Composable
fun Mark(size: Dp, modifier: Modifier = Modifier) = Image(painterResource(R.drawable.znak_duzy), null, modifier.size(size))

/** Konsola woła telefon: fale rozchodzą się od znaku, dopóki nie przyjdzie sygnał. */
@Composable
fun Signal(modifier: Modifier = Modifier, color: Color = Red, content: @Composable () -> Unit) {
    val t = rememberInfiniteTransition(label = "fale")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart), label = "faza")
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(232.dp)) {
            for (i in 0..2) {
                val p = (phase + i / 3f) % 1f
                val r = size.minDimension / 2 * (0.42f + 0.58f * p)
                val a = (1 - p) * (p * 6).coerceAtMost(1f)
                for (start in listOf(-38f, 142f)) drawArc(color.copy(alpha = a), start, 76f, false, Offset(center.x - r, center.y - r), Size(2 * r, 2 * r),
                    style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        Box(Modifier.padding(2.dp)) { content() }
    }
}

/** Zegar odświeżany co sekundę. */
@Composable
fun rememberNow(): Long {
    val now by produceState(nowSeconds()) { while (true) { value = nowSeconds(); delay(1000 - System.currentTimeMillis() % 1000) } }
    return now
}

fun clockText(seconds: Long): String = "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
