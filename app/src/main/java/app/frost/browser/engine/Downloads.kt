package app.frost.browser.engine

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.WebResponse
import app.frost.browser.util.tr

enum class DownloadState { Running, Done, Failed }

class DownloadItem(
    val id: String,
    val name: String,
    val url: String,
    val mime: String,
    val startedAt: Long,
    total: Long,
    uri: String? = null,
    state: DownloadState = DownloadState.Running,
) {
    var total by mutableLongStateOf(total)
    var done by mutableLongStateOf(0L)
    var state by mutableStateOf(state)
    /** Bytes per second, smoothed; 0 = not known yet. */
    var speed by mutableLongStateOf(0L)
    /** Came from a private tab: works as usual but is not remembered in the list after a restart. */
    var private = false
    @Volatile internal var cancelled = false
    internal var stream: java.io.InputStream? = null
    /** Where the finished file lives (content:// on Android 10+, file path below). */
    var uri by mutableStateOf(uri)
}

/**
 * Saves files the engine hands over (GeckoView's onExternalResponse) into the phone's
 * Download folder and keeps a small list of them for the "Pobrane" sheet.
 */
class Downloads(private val context: Context, private val runtime: () -> org.mozilla.geckoview.GeckoRuntime) {
    val items = mutableStateListOf<DownloadItem>()
    /** Called when a file finishes (the screen may open it, depending on settings). */
    var onFinished: (DownloadItem) -> Unit = {}

    private val sp = context.getSharedPreferences("frost_downloads", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    init { restore() }

    /** Set by the service while it runs. */
    internal var onChange: (() -> Unit)? = null

    /** Downloads an address directly (long press on a link or an image, "try again"). */
    fun fetch(url: String, private: Boolean, referrer: String? = null) {
        if (url.startsWith("data:")) { saveInline(url, private); return }
        val request = runCatching {
            org.mozilla.geckoview.WebRequest.Builder(url).apply { if (referrer != null) referrer(referrer) }.build()
        }.getOrNull() ?: run { toast(tr("Tego nie da się pobrać")); return }
        val flags = org.mozilla.geckoview.GeckoWebExecutor.FETCH_FLAGS_NONE or
            if (private) org.mozilla.geckoview.GeckoWebExecutor.FETCH_FLAGS_PRIVATE else 0
        org.mozilla.geckoview.GeckoWebExecutor(runtime()).fetch(request, flags).accept(
            { r -> if (r != null && r.statusCode in 200..299) start(r, private) else toast(tr("Nie udało się pobrać: %s", URLUtil.guessFileName(url, null, null))) },
            { toast(tr("Nie udało się pobrać: %s", URLUtil.guessFileName(url, null, null))) },
        )
    }

    /** A picture written into the page itself (data:image/png;base64,…). */
    private fun saveInline(url: String, private: Boolean) {
        val head = url.substringAfter("data:").substringBefore(',')
        val bytes = runCatching {
            val body = url.substringAfter(',')
            if (head.endsWith(";base64", true)) android.util.Base64.decode(Uri.decode(body), android.util.Base64.DEFAULT) else Uri.decode(body).toByteArray()
        }.getOrNull() ?: run { toast(tr("Tego nie da się pobrać")); return }
        val mime = head.substringBefore(';').ifBlank { "text/plain" }
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
        start(
            WebResponse.Builder("https://frost.invalid/obraz.$ext").statusCode(200)
                .header("content-type", mime).header("content-length", bytes.size.toString())
                .body(bytes.inputStream()).build(),
            private,
        )
    }

    fun cancel(item: DownloadItem) {
        if (item.state != DownloadState.Running) return
        item.cancelled = true
        // a read that waits for the network wakes up with an error
        scope.launch(Dispatchers.IO) { runCatching { item.stream?.close() } }
        items.remove(item)
        persist()
        onChange?.invoke()
    }

    fun retry(item: DownloadItem) {
        if (item.state != DownloadState.Failed) return
        items.remove(item)
        fetch(item.url, item.private)
    }

    private fun keepAlive() {
        val listener = onChange
        if (listener != null) listener()
        else runCatching { context.startForegroundService(Intent(context, DownloadService::class.java)) }
    }

    fun start(response: WebResponse, private: Boolean) {
        val headers = response.headers.mapKeys { it.key.lowercase() }
        val disposition = headers["content-disposition"]
        val mimeRaw = headers["content-type"]?.substringBefore(';')?.trim().orEmpty()
        val mime = mimeRaw.ifEmpty { "application/octet-stream" }
        val name = fileName(response.uri, disposition, mime)
        val total = headers["content-length"]?.toLongOrNull() ?: -1L
        val body = response.body
        val item = DownloadItem(UUID.randomUUID().toString(), name, response.uri, mime, System.currentTimeMillis(), total)
        item.private = private
        item.stream = body
        items.add(0, item)
        toast(tr("Pobieram: %s", name))
        if (body == null) { item.state = DownloadState.Failed; persist(); return }
        // a slow server is not a broken one: wait longer than Gecko's half a minute
        runCatching { response.setReadTimeoutMillis(120_000) }
        keepAlive()

        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                var target: Target? = null
                runCatching {
                    val t = open(name, mime).also { target = it }
                    t.out.use { o ->
                        body.use { input ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var shownAt = System.currentTimeMillis()
                            var shown = 0L
                            while (!item.cancelled) {
                                val n = input.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n)
                                done += n
                                // progress a few times a second, so the UI isn't flooded
                                val now = System.currentTimeMillis()
                                if (now - shownAt > 250) {
                                    val rate = (done - shown) * 1000 / (now - shownAt)
                                    shownAt = now; shown = done
                                    withContext(Dispatchers.Main) {
                                        item.done = done
                                        item.speed = if (item.speed == 0L) rate else (item.speed * 3 + rate) / 4
                                        onChange?.invoke()
                                    }
                                }
                            }
                            if (item.cancelled) error("cancelled")
                            // the length in the header counts compressed bytes when the server compresses, so it
                            // only proves a cut-off file when nothing was encoded
                            if (total > 0 && done < total && headers["content-encoding"].isNullOrBlank()) error("cut off")
                            withContext(Dispatchers.Main) { item.done = done; item.total = done }
                        }
                    }
                    t.finish()
                    t.uri
                }.onFailure { target?.let { t -> runCatching { t.discard() } } }.getOrNull()
            }
            item.stream = null
            if (item.cancelled) { onChange?.invoke(); return@launch }
            if (ok != null) {
                item.uri = ok.toString()
                item.state = DownloadState.Done
                toast(tr("Pobrano: %s", name))
                onFinished(item)
            } else {
                item.state = DownloadState.Failed
                toast(tr("Nie udało się pobrać: %s", name))
            }
            persist()
            onChange?.invoke()
        }
    }

    /** Opens a finished file in a matching app. */
    fun open(item: DownloadItem) {
        val u = item.uri ?: return
        val uri = if (u.startsWith("content://")) Uri.parse(u)
        else FileProvider.getUriForFile(context, context.packageName + ".files", File(u))
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(Intent.createChooser(view, item.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { toast(tr("Brak aplikacji do otwarcia tego pliku")) }
    }

    fun remove(item: DownloadItem) { if (item.state == DownloadState.Running) { cancel(item); return }; items.remove(item); persist() }
    fun clear() { items.removeAll { it.state != DownloadState.Running }; persist() }

    // ---- files ----

    private class Target(val out: OutputStream, val uri: Any, val finish: () -> Unit, val discard: () -> Unit)

    private fun open(name: String, mime: String): Target {
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("insert failed")
            val out = resolver.openOutputStream(uri) ?: error("no stream")
            return Target(
                out, uri,
                finish = { resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) },
                discard = { resolver.delete(uri, null, null) },
            )
        }
        // Android 8–9: the app's own Download folder (no storage permission needed)
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        var f = File(dir, name)
        var i = 1
        while (f.exists()) { f = File(dir, name.substringBeforeLast('.') + " ($i)." + name.substringAfterLast('.', "bin")); i++ }
        return Target(f.outputStream(), f.absolutePath, finish = {}, discard = { f.delete() })
    }

    private fun fileName(url: String, disposition: String?, mime: String): String {
        // RFC 5987 filename*=UTF-8''… first, then the plain filename=
        val star = disposition?.let { Regex("filename\\*=(?:UTF-8|utf-8)''([^;]+)").find(it)?.groupValues?.get(1) }
            ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }
        var name = star ?: URLUtil.guessFileName(url, disposition, mime)
        name = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "plik" }
        if (!name.contains('.')) MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { name += ".$it" }
        return name
    }

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    // ---- list ----

    private fun persist() {
        val arr = JSONArray()
        items.filter { it.state != DownloadState.Running && !it.private }.take(100).forEach {
            arr.put(
                JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("mime", it.mime)
                    .put("at", it.startedAt).put("total", it.total).put("uri", it.uri ?: "").put("state", it.state.name)
            )
        }
        sp.edit().putString("items", arr.toString()).apply()
    }

    private fun restore() {
        runCatching {
            val arr = JSONArray(sp.getString("items", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                items.add(
                    DownloadItem(
                        o.getString("id"), o.getString("name"), o.optString("url"), o.optString("mime"),
                        o.optLong("at"), o.optLong("total"), o.optString("uri").ifEmpty { null },
                        runCatching { DownloadState.valueOf(o.optString("state")) }.getOrDefault(DownloadState.Done),
                    ).also { it.done = it.total }
                )
            }
        }
    }
}
