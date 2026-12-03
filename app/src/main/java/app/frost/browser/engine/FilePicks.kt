package app.frost.browser.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File

/**
 * <input type="file"> support: builds the system picker for what the page accepts (the photo
 * picker for images/videos, the file picker otherwise) and copies the chosen files into the
 * app cache, because Gecko uploads from file:// paths.
 */
object FilePicks {
    private fun dir(context: Context) = File(context.cacheDir, "uploads").apply { mkdirs() }

    /** Turns accept entries (mime types like image/png or extensions like .pdf) into mime types. */
    private fun mimes(accept: List<String>): List<String> = accept
        .flatMap { it.split(',') }
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
        .mapNotNull { if (it.startsWith(".")) MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.drop(1)) else it }
        .distinct()

    fun intent(context: Context, accept: List<String>, multiple: Boolean): Intent {
        // old picks from earlier uploads are not needed any more
        dir(context).listFiles()?.forEach { it.deleteRecursively() }
        val types = mimes(accept)
        val media = types.isNotEmpty() && types.all { it.startsWith("image/") || it.startsWith("video/") }
        if (media && Build.VERSION.SDK_INT >= 33) {
            // the system photo picker: the gallery, no permissions needed
            return Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                when {
                    types.all { it.startsWith("image/") } -> type = "image/*"
                    types.all { it.startsWith("video/") } -> type = "video/*"
                }
                if (multiple) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MediaStore.getPickImagesMaxLimit())
            }
        }
        return Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            when (types.size) {
                0 -> type = "*/*"
                1 -> type = types[0]
                else -> { type = "*/*"; putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray()) }
            }
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
        }
    }

    /** The picked items, from a picker result. */
    fun urisOf(data: Intent?): List<Uri> {
        if (data == null) return emptyList()
        val clip = data.clipData
        if (clip != null) return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        return listOfNotNull(data.data)
    }

    /** Copies a content:// item into the cache and returns its file:// Uri (call off the main thread). */
    fun copyToCache(context: Context, uri: Uri): Uri? = runCatching {
        if (uri.scheme == "file") return@runCatching uri
        val resolver = context.contentResolver
        var name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "plik"
        name = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (!name.contains('.')) resolver.getType(uri)?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }?.let { name += ".$it" }
        val dir = File(dir(context), System.nanoTime().toString()).apply { mkdirs() }
        val out = File(dir, name)
        resolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } } ?: return@runCatching null
        Uri.fromFile(out)
    }.getOrNull()
}
