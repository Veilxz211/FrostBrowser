package app.frost.phone

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import java.util.concurrent.ConcurrentHashMap
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import org.json.JSONObject

/** The whole window: one picture, drawn by Rust. Touches go to Rust or to the page under the finger. */
class Screen(context: Context, private val pages: Pages) : GLSurfaceView(context), GLSurfaceView.Renderer {
    /** A page's picture, as Gecko hands it over. Lives on the drawing thread, except for its making. */
    class Picture(val source: SurfaceTexture) { var tex = 0; @Volatile var fresh = false; @Volatile var frames = 0; @Volatile var gone = false; val turn = FloatArray(16) }

    val pictures = ConcurrentHashMap<Int, Picture>()
    @Volatile var top = 0f
    @Volatile var bottom = 0f
    @Volatile var dark = false
    private val main = Handler(Looper.getMainLooper())
    private val wake = Runnable { requestRender() }
    private var typing = false
    private var toPage = false
    private var offsetX = 0f
    private var offsetY = 0f
    private var w = 1
    private var h = 1

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        // see-through pages show the wallpaper
        holder.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
        isFocusable = true
        isFocusableInTouchMode = true
        requestFocus()
    }

    // ---- drawing thread ----
    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // the graphics chip forgot everything: starting over brings the tabs back in a moment
        if (!Native.surface()) main.post { pages.host.startOver() }
    }
    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) { w = width; h = height }

    override fun onDrawFrame(gl: GL10?) {
        for ((id, p) in pictures) {
            if (p.gone) {
                pictures.remove(id, p)
                if (pictures[id] == null) Native.page(id, 0, p.turn)
                if (p.tex != 0) { runCatching { p.source.detachFromGLContext() }; p.tex = 0 }
                p.source.release()
                continue
            }
            if (!p.fresh) continue
            p.fresh = false
            runCatching {
                if (p.tex == 0) { val t = IntArray(1); GLES30.glGenTextures(1, t, 0); p.source.attachToGLContext(t[0]); p.tex = t[0] }
                p.source.updateTexImage()
                p.source.getTransformMatrix(p.turn)
                Native.page(id, p.tex, p.turn)
            }
        }
        val answer = Native.frame(w, h, resources.displayMetrics.density, top, bottom, dark) ?: return
        val o = JSONObject(answer)
        val next = o.getDouble("next")
        main.removeCallbacks(wake)
        if (next == 0.0) requestRender() else if (next > 0) main.postDelayed(wake, (next * 1000).toLong() + 1)
        main.post { pages.obey(o); keyboard(o.getBoolean("typing")) }
    }

    fun news(id: Int): Picture {
        pictures[id]?.gone = true
        val p = Picture(SurfaceTexture(false))
        p.source.setOnFrameAvailableListener({ p.fresh = true; p.frames++; requestRender() }, main)
        pictures[id] = p
        return p
    }

    // ---- fingers ----
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            toPage = !Native.takes(e.x, e.y) && pages.current() != null
            if (toPage) { requestFocus(); pages.area.let { offsetX = -it[0].toFloat(); offsetY = -it[1].toFloat() } }
        }
        if (toPage) {
            val copy = MotionEvent.obtain(e)
            copy.offsetLocation(offsetX, offsetY)
            pages.current()?.panZoomController?.onTouchEvent(copy)
            copy.recycle()
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> Native.touch(0, e.x, e.y)
            MotionEvent.ACTION_UP -> Native.touch(1, e.x, e.y)
            MotionEvent.ACTION_CANCEL -> Native.touch(3, e.x, e.y)
            MotionEvent.ACTION_MOVE -> Native.touch(2, e.x, e.y)
        }
        requestRender()
        return true
    }

    // ---- keyboard ----
    private fun keyboard(on: Boolean) {
        if (on == typing) return
        typing = on
        val m = context.getSystemService(InputMethodManager::class.java)
        requestFocus()
        m.restartInput(this)
        if (on) m.showSoftInput(this, 0) else m.hideSoftInputFromWindow(windowToken, 0)
    }
    override fun onCheckIsTextEditor() = typing || pages.current() != null
    override fun onCreateInputConnection(info: EditorInfo): InputConnection? {
        if (!typing) return pages.current()?.textInput?.onCreateInputConnection(info)
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        info.imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return Writing()
    }
    private inner class Writing : BaseInputConnection(this, false) {
        private var half = ""
        private fun tell(what: Int, text: String = "", n: Int = 1): Boolean { Native.write(what, text, n); requestRender(); return true }
        override fun commitText(text: CharSequence, at: Int): Boolean { half = ""; return if (text.toString() == "\n") tell(3) else tell(0, text.toString()) }
        override fun setComposingText(text: CharSequence, at: Int): Boolean { half = text.toString(); return tell(1, half) }
        override fun finishComposingText(): Boolean { if (half.isNotEmpty()) { tell(0, half); half = "" }; return true }
        override fun deleteSurroundingText(before: Int, after: Int): Boolean { if (before > 0) tell(2, n = before); if (after > 0) tell(4, n = after); return true }
        override fun performEditorAction(action: Int) = tell(3)
        override fun performContextMenuAction(id: Int): Boolean { if (id == android.R.id.paste) { Pages.clip(context)?.let { Native.paste(it); requestRender() } }; return true }
        override fun sendKeyEvent(e: KeyEvent): Boolean = own(e)
    }
    private fun own(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN) return true
        when (e.keyCode) {
            KeyEvent.KEYCODE_DEL -> Native.write(2, "", 1)
            KeyEvent.KEYCODE_FORWARD_DEL -> Native.write(4, "", 1)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> Native.write(3, "", 1)
            else -> { val c = e.unicodeChar; if (c == 0) return false; Native.write(0, String(Character.toChars(c)), 1) }
        }
        requestRender()
        return true
    }
    override fun onKeyPreIme(code: Int, e: KeyEvent) = (!typing && pages.current()?.textInput?.onKeyPreIme(code, e) == true) || super.onKeyPreIme(code, e)
    override fun onKeyDown(code: Int, e: KeyEvent) = (if (typing) code != KeyEvent.KEYCODE_BACK && own(e) else pages.current()?.textInput?.onKeyDown(code, e) == true) || super.onKeyDown(code, e)
    override fun onKeyUp(code: Int, e: KeyEvent) = (!typing && pages.current()?.textInput?.onKeyUp(code, e) == true) || super.onKeyUp(code, e)
}
