package app.frost.browser.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.mozilla.geckoview.GeckoSession.SessionState

/**
 * Back/forward history, scroll position and form contents of each tab, one small file per tab,
 * so a tab opened after a restart is where it was left. Private tabs never get here.
 */
private const val PICTURE_W = 540

class SessionStates(context: Context) {
    private val dir = File(context.filesDir, "sessions").apply { mkdirs() }
    // one writer, in order: a delete never overtakes the write before it
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private fun file(id: String) = File(dir, id)

    fun write(id: String, url: String, state: SessionState) {
        val text = url + "\n" + state.toString()
        if (text.length > 2_000_000) return
        io.launch {
            runCatching {
                // whole or not at all, also when the app dies half way
                val tmp = File(dir, "$id.tmp")
                tmp.writeText(text)
                tmp.renameTo(file(id))
            }
        }
    }

    /** The address the state belongs to, and the state. */
    fun read(id: String): Pair<String, SessionState>? = runCatching {
        val text = file(id).takeIf { it.exists() }?.readText() ?: return null
        val state = SessionState.fromString(text.substringAfter('\n')) ?: return null
        text.substringBefore('\n') to state
    }.getOrNull()

    private fun picture(id: String) = File(dir, "$id.webp")

    /** A small picture of the page, so its card is not empty after a restart. */
    fun writePicture(id: String, bmp: Bitmap) {
        io.launch {
            runCatching {
                val w = minOf(PICTURE_W, bmp.width)
                val small = if (w == bmp.width) bmp else Bitmap.createScaledBitmap(bmp, w, (bmp.height * (w / bmp.width.toFloat())).toInt().coerceAtLeast(1), true)
                val tmp = File(dir, "$id.webp.tmp")
                tmp.outputStream().use { small.compress(Bitmap.CompressFormat.WEBP_LOSSY, 82, it) }
                tmp.renameTo(picture(id))
            }
        }
    }

    suspend fun readPicture(id: String): Bitmap? = withContext(io.coroutineContext.minusKey(Job)) {
        picture(id).takeIf { it.exists() }?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
    }

    fun delete(id: String) { io.launch { file(id).delete(); picture(id).delete() } }

    /** Files of tabs that no longer exist. */
    fun keepOnly(ids: Set<String>) {
        io.launch { dir.listFiles()?.forEach { if (it.name.substringBefore('.') !in ids) it.delete() } }
    }
}
