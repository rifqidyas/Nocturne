package dev.spooteer.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import dev.spooteer.i18n.tr
import dev.spooteer.ui.components.PhotoDrawing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * Phone: Android's photo picker (no storage permission needed). What to keep of the photo is
 * chosen in PhotoEditor. Windows has its own ProfilePhotoPicker.kt.
 */
@Composable
fun rememberProfilePhotoPicker(onPicked: (ImageBitmap) -> Unit, onError: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val image = withContext(Dispatchers.IO) {
                runCatching { PhotoDrawing.prepare(ProfilePhoto.decode(context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })!!) }.getOrNull()
            }
            if (image != null) onPicked(image) else onError(tr("Foto ini tidak bisa dibuka", "Couldn't open this photo"))
        }
    }
    return { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}

/** Reading and writing pictures, the part that differs between the phone and Windows. */
object ProfilePhoto {
    /** The finished photo's width and height. */
    const val SIZE = 384
    /** Photos are read at less than twice this length (big camera photos don't fill the memory). */
    private const val READ = 1600

    /** Right way up, also photos from the camera held sideways. null: not a picture. */
    fun decode(bytes: ByteArray): ImageBitmap? = runCatching {
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            // ImageDecoder turns photos the right way up by itself.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                decoder.setTargetSampleSize(sample(info.size.width, info.size.height))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample(bounds.outWidth, bounds.outHeight) })
            upright(raw, bytes)
        }
        bitmap.asImageBitmap()
    }.getOrNull()

    private fun upright(bitmap: Bitmap, bytes: ByteArray): Bitmap {
        val degrees = when (runCatching { ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) }.getOrDefault(0)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
    }

    /** As JPEG, in the best quality that fits in [maxBytes]. */
    fun encode(image: ImageBitmap, maxBytes: Int = 60 * 1024): ByteArray {
        var out = ByteArray(0)
        for (quality in intArrayOf(90, 82, 70, 55, 40)) {
            out = ByteArrayOutputStream().also { image.asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
            if (out.size <= maxBytes) break
        }
        return out
    }

    private fun sample(w: Int, h: Int): Int {
        var k = 1
        while (max(w, h) / (k * 2) >= READ) k *= 2
        return k
    }
}
