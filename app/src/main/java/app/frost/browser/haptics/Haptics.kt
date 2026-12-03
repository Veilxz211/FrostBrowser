package app.frost.browser.haptics

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.staticCompositionLocalOf
import app.frost.browser.util.Prefs

val LocalHaptics = staticCompositionLocalOf<Haptics> { error("Haptics not provided") }

/**
 * Rich haptics built from Android's vibration primitives (Android 11+),
 * with predefined-effect / one-shot fallbacks for older or simpler motors.
 */
class Haptics(context: Context, private val prefs: Prefs) {

    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    private val supported = HashMap<Int, Boolean>()
    private var lastTickAt = 0L

    private data class Step(val primitive: Int, val scale: Float, val delayMs: Int = 0)

    private fun ok(): Boolean = prefs.hapticsEnabled && vibrator?.hasVibrator() == true

    private fun primitiveSupported(p: Int): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        return supported.getOrPut(p) { vibrator?.areAllPrimitivesSupported(p) == true }
    }

    private fun play(steps: List<Step>, fallback: Int, fallbackMs: Long = 12) {
        if (!ok()) return
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= 30 && steps.all { primitiveSupported(it.primitive) }) {
            val c = VibrationEffect.startComposition()
            val k = prefs.hapticStrength.scale
            steps.forEach { c.addPrimitive(it.primitive, (it.scale * k).coerceIn(0.05f, 1f), it.delayMs) }
            v.vibrate(c.compose())
            return
        }
        if (Build.VERSION.SDK_INT >= 29) {
            v.vibrate(VibrationEffect.createPredefined(fallback))
        } else {
            v.vibrate(VibrationEffect.createOneShot(fallbackMs, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    // Primitives added in API 31 – fall back to API 30 ones when missing.
    private val lowTick get() = if (Build.VERSION.SDK_INT >= 31) Composition.PRIMITIVE_LOW_TICK else Composition.PRIMITIVE_TICK
    private val thud get() = if (Build.VERSION.SDK_INT >= 31) Composition.PRIMITIVE_THUD else Composition.PRIMITIVE_CLICK
    private val spin get() = if (Build.VERSION.SDK_INT >= 31) Composition.PRIMITIVE_SPIN else Composition.PRIMITIVE_SLOW_RISE

    /** Standard button press. */
    fun tap() = play(listOf(Step(Composition.PRIMITIVE_CLICK, 0.55f)), VibrationEffect.EFFECT_CLICK)

    /** Tiny tick for continuous gestures; rate-limited so drags don't buzz. */
    fun tick(strength: Float = 0.6f) {
        val now = SystemClock.uptimeMillis()
        if (now - lastTickAt < 35) return
        lastTickAt = now
        play(listOf(Step(Composition.PRIMITIVE_TICK, strength)), VibrationEffect.EFFECT_TICK, 6)
    }

    /** Even softer – page finished loading, bar collapse/expand. */
    fun softTick() = play(listOf(Step(lowTick, 0.45f)), VibrationEffect.EFFECT_TICK, 5)

    /** A gesture crossed its threshold (release now to act). */
    fun threshold() = play(listOf(Step(thud, 0.9f)), VibrationEffect.EFFECT_HEAVY_CLICK, 25)

    /** Action committed (tab switched, search submitted). */
    fun confirm() = play(
        listOf(Step(Composition.PRIMITIVE_CLICK, 0.7f), Step(Composition.PRIMITIVE_TICK, 0.9f, 50)),
        VibrationEffect.EFFECT_CLICK
    )

    /** Something got closed / thrown away. */
    fun dismiss() = play(
        listOf(Step(Composition.PRIMITIVE_QUICK_FALL, 0.8f), Step(thud, 0.6f, 10)),
        VibrationEffect.EFFECT_HEAVY_CLICK, 20
    )

    /** A panel opens (tab switcher, menu, search). */
    fun rise() = play(
        listOf(Step(Composition.PRIMITIVE_QUICK_RISE, 0.7f), Step(Composition.PRIMITIVE_CLICK, 0.5f, 20)),
        VibrationEffect.EFFECT_CLICK
    )

    /** A panel closes. */
    fun fall() = play(listOf(Step(Composition.PRIMITIVE_QUICK_FALL, 0.6f)), VibrationEffect.EFFECT_TICK)

    fun longPress() = play(
        listOf(Step(Composition.PRIMITIVE_SLOW_RISE, 0.5f), Step(Composition.PRIMITIVE_CLICK, 1f, 0)),
        VibrationEffect.EFFECT_HEAVY_CLICK, 30
    )

    /** New tab: a cheerful double pop. */
    fun newTab() = play(
        listOf(Step(Composition.PRIMITIVE_CLICK, 0.6f), Step(Composition.PRIMITIVE_CLICK, 0.9f, 70)),
        VibrationEffect.EFFECT_DOUBLE_CLICK
    )

    /** AI is working – a little sparkle. */
    fun magic() = play(
        listOf(
            Step(spin, 0.4f),
            Step(Composition.PRIMITIVE_TICK, 0.6f, 60),
            Step(Composition.PRIMITIVE_TICK, 0.8f, 50),
            Step(Composition.PRIMITIVE_CLICK, 1f, 50),
        ),
        VibrationEffect.EFFECT_DOUBLE_CLICK
    )

    fun error() = play(
        listOf(Step(Composition.PRIMITIVE_CLICK, 0.9f), Step(Composition.PRIMITIVE_CLICK, 0.9f, 90)),
        VibrationEffect.EFFECT_DOUBLE_CLICK
    )
}
