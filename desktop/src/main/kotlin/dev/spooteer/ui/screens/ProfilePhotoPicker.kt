package dev.spooteer.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import dev.spooteer.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.min

/**
 * Windows: choose a picture file (JPG, PNG, BMP, GIF). It's cropped square and made small
 * (ProfilePhoto.SIZE px JPEG), like on the phone.
 */
@Composable
fun rememberProfilePhotoPicker(onPicked: (ByteArray) -> Unit, onError: (String) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    return {
        val file = pickFile()
        if (file != null) scope.launch {
            val jpeg = withContext(Dispatchers.IO) { runCatching { ProfilePhoto.shrink(ImageIO.read(file)) }.getOrNull() }
            if (jpeg != null) onPicked(jpeg) else onError(tr("Foto ini tidak bisa dibuka (pakai JPG atau PNG)", "Couldn't open this photo (use JPG or PNG)"))
        }
    }
}

private fun pickFile(): File? {
    val dialog = FileDialog(null as Frame?, tr("Pilih foto profil", "Choose a profile photo"), FileDialog.LOAD)
    dialog.file = "*.jpg;*.jpeg;*.png;*.bmp;*.gif"
    dialog.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "bmp", "gif") }
    dialog.isVisible = true
    val name = dialog.file ?: return null
    return File(dialog.directory, name)
}

object ProfilePhoto {
    const val SIZE = 256

    fun shrink(image: BufferedImage?): ByteArray {
        requireNotNull(image) { "not an image" }
        val side = min(image.width, image.height)
        val square = image.getSubimage((image.width - side) / 2, (image.height - side) / 2, side, side)
        // JPEG has no transparency: transparent parts become white.
        val small = BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB)
        small.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            color = java.awt.Color.WHITE
            fillRect(0, 0, SIZE, SIZE)
            drawImage(square, 0, 0, SIZE, SIZE, null)
            dispose()
        }
        for (quality in floatArrayOf(0.85f, 0.7f, 0.55f)) {
            val bytes = jpeg(small, quality)
            if (bytes.size <= 60 * 1024 || quality == 0.55f) return bytes
        }
        error("unreachable")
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
