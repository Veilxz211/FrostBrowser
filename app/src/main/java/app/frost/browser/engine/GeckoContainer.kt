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

/**
 * Hosts the GeckoView and *observes* touches (never steals them) to add
 * Arc-style gestures on top of the page:
 *  - pull down while the page is at the top  -> close tab
 *  - pinch inwards (two fingers together)    -> summarize page
 */
@SuppressLint("ViewConstructor")
class GeckoContainer(context: Context) : FrameLayout(context) {

    val geckoView = GeckoView(context).apply {
        // TextureView lets the frosted-glass bar blur the page underneath it.
        setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
    }

    var isAtTop: () -> Boolean = { false }
    var onPull: (Float) -> Unit = {}
    var onPullEnd: (Float) -> Unit = {}
    var onPinch: (Float) -> Unit = {}
    var onPinchEnd: (Float) -> Unit = {}

    private val slop = ViewConfiguration.get(context).scaledTouchSlop * 2f
    private var downX = 0f
    private var downY = 0f
    private var topAtDown = false
    private var pulling = false
    private var multiTouch = false
    private var pinchScale = 1f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            pinchScale = 1f
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            pinchScale *= detector.scaleFactor
            onPinch(pinchScale)
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            onPinchEnd(pinchScale)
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

    init {
        addView(geckoView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y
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
                if (!pulling && dy > slop && dy > dx * 1.5f) pulling = true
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
