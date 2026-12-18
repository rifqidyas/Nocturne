package dev.spooteer.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import dev.spooteer.i18n.tr
import dev.spooteer.ui.components.PhotoDrawing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/** Windows: choose a picture file (JPG, PNG, WebP, BMP, GIF). What to keep of it is chosen in PhotoEditor. */
@Composable
fun rememberProfilePhotoPicker(onPicked: (ImageBitmap) -> Unit, onError: (String) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    return {
        val file = pickFile()
        if (file != null) scope.launch {
            val image = withContext(Dispatchers.IO) { runCatching { PhotoDrawing.prepare(ProfilePhoto.decode(file.readBytes())!!) }.getOrNull() }
            if (image != null) onPicked(image) else onError(tr("Foto ini tidak bisa dibuka (pakai JPG atau PNG)", "Couldn't open this photo (use JPG or PNG)"))
        }
    }
}

private val TYPES = listOf("jpg", "jpeg", "png", "webp", "bmp", "gif")

private fun pickFile(): File? {
    val dialog = FileDialog(null as Frame?, tr("Pilih foto profil", "Choose a profile photo"), FileDialog.LOAD)
    dialog.file = TYPES.joinToString(";") { "*.$it" }
    dialog.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in TYPES }
    dialog.isVisible = true
    val name = dialog.file ?: return null
    return File(dialog.directory, name)
}

/** Reading and writing pictures, the part that differs between Windows and the phone. */
object ProfilePhoto {
    /** The finished photo's width and height. */
    const val SIZE = 384

    /** Right way up, also photos from a phone's camera held sideways. null: not a picture. */
    fun decode(bytes: ByteArray): ImageBitmap? =
        runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

    /** As JPEG, in the best quality that fits in [maxBytes]. */
    fun encode(image: ImageBitmap, maxBytes: Int = 60 * 1024): ByteArray {
        val awt = image.toAwtImage()
        val rgb = BufferedImage(awt.width, awt.height, BufferedImage.TYPE_INT_RGB).apply { createGraphics().apply { drawImage(awt, 0, 0, null); dispose() } }
        var out = ByteArray(0)
        for (quality in floatArrayOf(0.9f, 0.82f, 0.7f, 0.55f, 0.4f)) {
            out = jpeg(rgb, quality)
            if (out.size <= maxBytes) break
        }
        return out
    }

    private fun jpeg(image: BufferedImage, quality: Float): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpg").next()
        val out = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(out).use { stream ->
            writer.output = stream
            val param = writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = quality }
            writer.write(null, IIOImage(image, null, null), param)
        }
        writer.dispose()
        return out.toByteArray()
    }
}
