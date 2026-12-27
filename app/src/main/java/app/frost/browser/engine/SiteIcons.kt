package app.frost.browser.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.frost.browser.util.Urls
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest

/**
 * Site icons for tabs and favourites, one per host, kept on the phone. The address comes from the
 * page itself (assets/extensions/frostguard), so no third-party icon service ever learns where the
 * user goes. Private tabs load nothing and leave nothing.
 */
class SiteIcons(context: Context, private val runtime: () -> GeckoRuntime) {
    private val dir = File(context.filesDir, "icons").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val memory = mutableStateMapOf<String, ImageBitmap?>()
    private val busy = mutableSetOf<String>()

    private fun host(url: String?) = Urls.displayHost(url).lowercase().replace(Regex("[^a-z0-9.-]"), "_")

    /** Compose state: the icon, or null until it is known. */
    fun of(url: String?): ImageBitmap? {
        val h = host(url)
        if (h.isEmpty()) return null
        memory[h]?.let { return it }
        if (busy.add("read:$h")) scope.launch {
            val f = File(dir, h)
            val bmp = withContext(Dispatchers.IO) { if (f.exists()) runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull() else null }
            if (bmp != null && memory[h] == null) memory[h] = bmp.asImageBitmap()
        }
        return null
    }

    fun cached(url: String?): Bitmap? = memory[host(url)]?.asAndroidBitmap()

    /** The page told us where its icon is. */
    fun learn(page: String, icon: String) {
        val h = host(page)
        if (h.isEmpty() || !icon.startsWith("http")) return
        val f = File(dir, h)
        if (System.currentTimeMillis() - f.lastModified() < 7 * 86_400_000L || !busy.add("load:$h")) return
        val request = runCatching { WebRequest.Builder(icon).build() }.getOrNull() ?: return
        GeckoWebExecutor(runtime()).fetch(request, GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS).accept({ r ->
            val body = r?.body
            if (r == null || body == null || r.statusCode !in 200..299) { busy.remove("load:$h"); return@accept }
            scope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = body.use { it.readNBytesCompat(1_000_000) }
                        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
                        val side = 128
                        val small = if (maxOf(raw.width, raw.height) > side) Bitmap.createScaledBitmap(raw, side, side * raw.height / raw.width.coerceAtLeast(1), true) else raw
                        f.outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        small
                    }.getOrNull()
                }
                busy.remove("load:$h")
                if (bmp != null) memory[h] = bmp.asImageBitmap()
            }
        }, { busy.remove("load:$h") })
    }

    fun clear() {
        memory.clear(); busy.clear()
        scope.launch(Dispatchers.IO) { dir.listFiles()?.forEach { it.delete() } }
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < max) { val n = read(buf); if (n < 0) break; out.write(buf, 0, n) }
        return out.toByteArray()
    }
}
