package app.zawias.guard

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import app.zawias.R

/** Natychmiastowa zasłona na film, zanim otworzy się bramka. Ma ten sam kolor co bramka, więc przejście nie miga. */
class Curtain(private val service: AccessibilityService) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private var view: FrameLayout? = null
    private var label: TextView? = null
    private var leaving = false

    fun show(query: String?, searching: Boolean = false) {
        val text = if (query != null) "Szukam „$query”" else if (searching) "Otwieram wyszukiwarkę" else ""
        view?.let { v ->
            if (leaving) { leaving = false; v.animate().cancel(); v.alpha = 1f }
            if (text.isNotEmpty() || searching) label?.text = text
            return
        }
        val dp = service.resources.displayMetrics.density
        val box = FrameLayout(service).apply {
            setBackgroundColor(service.getColor(R.color.zaslona))
            isClickable = true  // dotyk nie przechodzi do filmu
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        box.addView(ImageView(service).apply { setImageResource(R.drawable.znak_duzy) },
            FrameLayout.LayoutParams((132 * dp).toInt(), (132 * dp).toInt(), Gravity.CENTER))
        label = TextView(service).apply {
            this.text = text
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(service.getColor(R.color.na_klapce))
            typeface = ResourcesCompat.getFont(service, R.font.gabarito)
            setPadding((32 * dp).toInt(), (200 * dp).toInt(), (32 * dp).toInt(), 0)
        }
        box.addView(label, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        val p = WindowManager.LayoutParams(
            -1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        runCatching { wm.addView(box, p) }.onSuccess { view = box; leaving = false }
    }

    fun hide() {
        val v = view ?: return
        if (leaving) return
        leaving = true
        v.animate().alpha(0f).setDuration(160).withEndAction {
            if (leaving) { runCatching { wm.removeView(v) }; if (view === v) view = null; leaving = false }
        }.start()
    }
}
