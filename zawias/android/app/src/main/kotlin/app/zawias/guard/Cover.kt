package app.zawias.guard

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.zawias.core.Hub
import app.zawias.ui.Back
import app.zawias.ui.CoverScreen

/** Miejsce między górnymi zakładkami a dolnym paskiem TikToka, w pikselach ekranu. */
data class Frame(val left: Int, val top: Int, val width: Int, val height: Int)

/** Leży na filmach „Dla Ciebie”, dopóki ta karta jest otwarta. Dotyk obok niej trafia do TikToka. */
class Cover(private val service: AccessibilityService, private val play: (String) -> Unit) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val sound = Sound(service)
    private var view: Pane? = null
    private var frame: Frame? = null
    val shown get() = view != null

    fun show(f: Frame) {
        view?.let { v ->
            if (f != frame) { frame = f; runCatching { wm.updateViewLayout(v, params(f)) } }
            return
        }
        val v = Pane(service)
        val r = 24 * service.resources.displayMetrics.density
        // Najpierw samo tło, żeby film zniknął od razu; treść dochodzi klatkę później.
        v.background = GradientDrawable().apply { setColor(Back.toArgb()); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
        runCatching { wm.addView(v, params(f)) }.onSuccess { view = v; frame = f; sound.off(); v.postOnAnimation { v.post { if (view === v) v.addView(content()) } } }
    }

    private fun content() = ComposeView(service).apply {
        setContent {
            val db by Hub.db.collectAsStateWithLifecycle()
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Back)) { CoverScreen(db) { hide(); play(it) } }
        }
    }

    fun hide() {
        val v = view ?: return
        view = null; frame = null
        sound.on()
        v.close()
        runCatching { wm.removeViewImmediate(v) }
    }

    /** Usługa mogła zginąć z wyciszonym dźwiękiem. */
    fun recover() = sound.on()

    private fun params(f: Frame) = WindowManager.LayoutParams(
        f.width, f.height, f.left, f.top, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        if (android.os.Build.VERSION.SDK_INT >= 30) { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS; fitInsetsTypes = 0 }
    }

    /** Compose poza aktywnością potrzebuje własnego cyklu życia. */
    private class Pane(c: Context) : FrameLayout(c), SavedStateRegistryOwner {
        override val lifecycle = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

        init {
            saved.performRestore(null)
            lifecycle.currentState = Lifecycle.State.RESUMED
            setViewTreeLifecycleOwner(this)
            setViewTreeSavedStateRegistryOwner(this)
            isClickable = true  // przewijanie nie przechodzi do filmu
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        fun close() { lifecycle.currentState = Lifecycle.State.DESTROYED }
    }
}

/** Film pod zasłoną gra dalej, więc multimedia milkną. Dźwięk wraca razem z odsłonięciem. */
private class Sound(c: Context) {
    private val audio = c.getSystemService(AudioManager::class.java)
    private val memory = c.getSharedPreferences("dzwiek", Context.MODE_PRIVATE)

    fun off() {
        if (audio.isStreamMute(AudioManager.STREAM_MUSIC)) return  // wyciszył użytkownik, więc nie nasza sprawa
        memory.edit().putBoolean("wyciszone", true).apply()
        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0) }
    }

    fun on() {
        if (!memory.getBoolean("wyciszone", false)) return
        memory.edit().putBoolean("wyciszone", false).apply()
        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) }
    }
}
