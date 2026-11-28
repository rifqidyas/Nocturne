package dev.spooteer.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * "Latar belakang": your own picture behind every tab (and Search), saved once as a
 * 1080×2400 JPEG (center-cropped, like a phone wallpaper) so drawing it later is cheap.
 */
object CustomBackground {
    const val WIDTH = 1080
    const val HEIGHT = 2400

    private fun file(context: Context) = File(context.filesDir, "background.jpg")

    /** Crops and scales the picked image to 1080×2400; false if it can't be read. */
    suspend fun save(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            // First pass: size only, so huge photos are decoded at a fraction of their size.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= WIDTH && bounds.outHeight / (sample * 2) >= HEIGHT) sample *= 2
            val src = context.contentResolver.openInputStream(uri)!!.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return@runCatching false
            val rotated = rotateByExif(context, uri, src)
            val out = centerCrop(rotated, WIDTH, HEIGHT)
            val tmp = File(context.filesDir, "background.tmp")
            tmp.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            if (rotated !== src) rotated.recycle()
            src.recycle(); out.recycle()
            tmp.renameTo(file(context))
        }.getOrDefault(false)
    }

    fun clear(context: Context) { file(context).delete() }

    private fun centerCrop(src: Bitmap, w: Int, h: Int): Bitmap {
        val scale = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val m = Matrix().apply {
            postScale(scale, scale)
            postTranslate((w - src.width * scale) / 2f, (h - src.height * scale) / 2f)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** Camera photos are often stored sideways with an EXIF rotation tag. */
    private fun rotateByExif(context: Context, uri: Uri, src: Bitmap): Bitmap {
        val degrees = runCatching {
            context.contentResolver.openInputStream(uri)!!.use {
                val exif = android.media.ExifInterface(it)
                when (exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }
        }.getOrDefault(0f)
        if (degrees == 0f) return src
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(degrees) }, true)
    }

    /** The saved picture ([version] changes when a new one is chosen); null when there's none. */
    @Composable
    fun remember(version: Long, lite: Boolean): State<ImageBitmap?> {
        val context = LocalContext.current
        return produceState<ImageBitmap?>(null, version, lite) {
            value = if (version == 0L) null else withContext(Dispatchers.IO) {
                runCatching {
                    // Lite mode: half the memory (RGB_565 has no alpha, fine for a photo).
                    val opts = BitmapFactory.Options().apply { if (lite) inPreferredConfig = Bitmap.Config.RGB_565 }
                    BitmapFactory.decodeFile(file(context).path, opts)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
}
