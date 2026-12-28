package app.frost.browser.engine

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.max
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.PanZoomController

/**
 * Hosts the GeckoView and *observes* touches (never steals them) to add
 * Arc-style gestures on top of the page:
 *  - pull down while the page is at the top  -> reload
 *  - pinch inwards (two fingers together)    -> summarize page
 */
@SuppressLint("ViewConstructor")
class GeckoContainer(context: Context) : FrameLayout(context) {

    /**
     * Whether the content under the finger was at its very top when the touch started,
     * as Gecko's APZ reports it. Window scrollY alone is not enough: many sites scroll an
     * inner container while the window stays at 0, and the pull used to fire mid-page.
     */
    private var contentAtTop = false
    private var downGen = 0

    val geckoView = object : GeckoView(context) {
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked != MotionEvent.ACTION_DOWN || session == null) return super.onTouchEvent(event)
            contentAtTop = false
            val gen = ++downGen
            onTouchEventForDetailResult(event).accept { d ->
                if (gen == downGen && d != null) {
                    contentAtTop = d.handledResult() != PanZoomController.INPUT_RESULT_HANDLED_CONTENT &&
                        (d.scrollableDirections() and PanZoomController.SCROLLABLE_FLAG_TOP) == 0 &&
                        (d.overscrollDirections() and PanZoomController.OVERSCROLL_FLAG_VERTICAL) != 0
                }
            }
            return true
        }
    }.apply {
        // TextureView lets the frosted-glass bar blur the page underneath it.
        setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
        // printing and "save as PDF" need a window to show the system's dialog in
        setActivityContextDelegate { context }
    }

    /** The page is zoomed in: two fingers coming together zoom it back out and mean nothing else. */
    var isZoomed: () -> Boolean = { false }
    var isAtTop: () -> Boolean = { false }
    var onTouchDown: () -> Unit = {}
    var onPull: (Float) -> Unit = {}
    var onPullEnd: (Float) -> Unit = {}
    var onPinch: (Float) -> Unit = {}
    var onPinchEnd: (Float) -> Unit = {}

    private val slop = ViewConfiguration.get(context).scaledTouchSlop * 2f
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L

    /** Where the page was touched last, in pixels of the window; null when that was a while ago. */
    fun touched(): androidx.compose.ui.geometry.Offset? {
        if (android.os.SystemClock.uptimeMillis() - downAt > 5000) return null
        val at = IntArray(2).also { getLocationInWindow(it) }
        return androidx.compose.ui.geometry.Offset(at[0] + downX, at[1] + downY)
    }

    private var topAtDown = false
    private var pulling = false
    private var multiTouch = false
    private var pinchScale = 1f
    private var wasZoomed = false

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            pinchScale = 1f
            wasZoomed = isZoomed()
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            pinchScale *= detector.scaleFactor
            // spread first: this is a zoom, whatever comes after
            if (pinchScale > 1.04f) wasZoomed = true
            if (!wasZoomed) onPinch(pinchScale)
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            if (!wasZoomed) onPinchEnd(pinchScale) else onPinchEnd(1f)
            pinchScale = 1f
        }
    })

    private fun findTexture(v: android.view.View): android.view.TextureView? = when (v) {
        is android.view.TextureView -> v
        is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { findTexture(v.getChildAt(it)) }
        else -> null
    }

    /**
     * A small copy of what the page shows right now, scaled down on the GPU. Much cheaper than
     * GeckoView's capturePixels (no full-size readback), so it can run while scrolling.
     */
    fun snapshot(width: Int, height: Int): android.graphics.Bitmap? {
        val tv = findTexture(geckoView) ?: return null
        if (!tv.isAvailable || tv.width == 0) return null
        return runCatching { tv.getBitmap(width, height) }.getOrNull()
    }

    /** Shows the page's latest picture: after a tab change or a break the view can keep an old, black one. */
    fun repaint() {
        findTexture(geckoView)?.invalidate()
        geckoView.invalidate()
        invalidate()
    }

    init {
        addView(geckoView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; downAt = ev.eventTime
                onTouchDown()
                topAtDown = isAtTop()
                pulling = false
                multiTouch = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTouch = true
                if (pulling) { pulling = false; onPullEnd(0f) }
            }
            MotionEvent.ACTION_MOVE -> if (!multiTouch && topAtDown) {
                val dy = ev.y - downY
                val dx = abs(ev.x - downX)
                if (!pulling && dy > slop && dy > dx * 1.5f && contentAtTop) pulling = true
                if (pulling) onPull(max(0f, dy - slop))
            }
            MotionEvent.ACTION_UP -> if (pulling) {
                pulling = false
                onPullEnd(max(0f, ev.y - downY - slop))
            }
            MotionEvent.ACTION_CANCEL -> if (pulling) {
                pulling = false
                onPullEnd(0f)
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}
