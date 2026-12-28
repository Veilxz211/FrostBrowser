package app.frost.browser.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The user's own picture behind the start screen: a copy in Frost's private folder, no bigger than the screen needs. */
object BackdropPhoto {
    private const val MAX = 2400
    private fun file(context: Context) = File(context.filesDir, "backdrop.jpg")

    suspend fun save(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val bmp = decode(context, uri)
            val part = File(context.filesDir, "backdrop.part")
            part.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            part.renameTo(file(context))
        }.getOrDefault(false)
    }

    suspend fun load(context: Context): Bitmap? = withContext(Dispatchers.IO) {
        runCatching { BitmapFactory.decodeFile(file(context).path) }.getOrNull()
    }

    private fun decode(context: Context, uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val big = maxOf(info.size.width, info.size.height)
            if (big > MAX) d.setTargetSize(maxOf(1, info.size.width * MAX / big), maxOf(1, info.size.height * MAX / big))
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        var step = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (step * 2) >= MAX) step *= 2
        return context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = step })!! }
    }
}
