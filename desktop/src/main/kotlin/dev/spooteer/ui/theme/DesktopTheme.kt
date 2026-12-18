package dev.spooteer.ui.theme

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalContext
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

// ---- Material You: Android only --------------------------------------------------------

fun dynamicColorsSupported(): Boolean = false

@Composable
fun rememberDynamicSpColors(base: SpColors): SpColors = base

// ---- Colour of the playing song's cover ------------------------------------------------

/** The main colour of a song's artwork, for gradients that follow the music. */
object ArtworkColors {
    private val cache = object : LinkedHashMap<String, Int>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?) = size > 96
    }

    fun cached(url: String?): Color? = url?.let { synchronized(cache) { cache[it] } }?.let(::Color)

    suspend fun load(url: String): Color? {
        cached(url)?.let { return it }
        val ctx = PlatformContext.INSTANCE
        val request = ImageRequest.Builder(ctx).data(url).size(64).build()
        val result = SingletonImageLoader.get(ctx).execute(request) as? SuccessResult ?: return null
        val argb = withContext(Dispatchers.Default) { vibrant(result.image.toBitmap()) } ?: return null
        synchronized(cache) { cache[url] = argb }
        return Color(argb)
    }

    /**
     * A small take on Android's Palette "vibrant swatch": colours are grouped into buckets,
     * and the most common bucket wins, weighted towards saturated, mid-bright colours.
     */
    private fun vibrant(bitmap: org.jetbrains.skia.Bitmap): Int? {
        val counts = HashMap<Int, IntArray>() // bucket -> [count, r, g, b]
        val hsb = FloatArray(3)
        for (y in 0 until bitmap.height step 2) for (x in 0 until bitmap.width step 2) {
            val c = bitmap.getColor(x, y)
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            val bucket = (r shr 4 shl 8) or (g shr 4 shl 4) or (b shr 4)
            val e = counts.getOrPut(bucket) { IntArray(4) }
            e[0]++; e[1] += r; e[2] += g; e[3] += b
        }
        var best: Int? = null
        var bestScore = 0.0
        for (e in counts.values) {
            val r = e[1] / e[0]; val g = e[2] / e[0]; val b = e[3] / e[0]
            java.awt.Color.RGBtoHSB(r, g, b, hsb)
            val score = e[0] * (0.25 + hsb[1]) * (1.0 - kotlin.math.abs(hsb[2] - 0.6))
            if (score > bestScore) { bestScore = score; best = (r shl 16) or (g shl 8) or b }
        }
        return best?.let(::balanced)
    }

    /** Not too dark or too pale, so the gradient is visible but soft in both themes. */
    private fun balanced(rgb: Int): Int {
        val hsb = java.awt.Color.RGBtoHSB((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF, null)
        val s = hsb[1].coerceIn(0.35f, 0.85f)
        val v = hsb[2].coerceIn(0.5f, 0.85f)
        return java.awt.Color.HSBtoRGB(hsb[0], s, v) or (0xFF shl 24)
    }
}

@Composable
fun rememberArtworkColor(url: String?, fallback: Color): State<Color> {
    var color by remember(url) { mutableStateOf(ArtworkColors.cached(url)) }
    LaunchedEffect(url) {
        if (url != null && color == null) color = runCatching { ArtworkColors.load(url) }.getOrNull()
    }
    return animateColorAsState(color?.let(LocalSpColors.current.tone::art) ?: fallback, tween(700), label = "artColor")
}

// ---- Your own background picture ---------------------------------------------------------

object CustomBackground {
    const val WIDTH = 1920
    const val HEIGHT = 1080

    private fun file(context: Context) = File(context.filesDir, "background.jpg")

    /** Any picture file -> a 1920×1080 copy (centre-cropped), so it fills the window like a wallpaper. */
    suspend fun saveFile(context: Context, source: File): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val src = ImageIO.read(source) ?: return@runCatching false
            val scale = maxOf(WIDTH.toDouble() / src.width, HEIGHT.toDouble() / src.height)
            val w = (src.width * scale).toInt(); val h = (src.height * scale).toInt()
            val out = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB)
            out.createGraphics().apply {
                setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                drawImage(src, (WIDTH - w) / 2, (HEIGHT - h) / 2, w, h, null)
                dispose()
            }
            val tmp = File(context.filesDir, "background.tmp")
            ImageIO.write(out, "jpg", tmp)
            dev.spooteer.data.local.replaceFile(tmp, file(context))
            true
        }.getOrDefault(false)
    }

    fun clear(context: Context) { file(context).delete() }

    @Composable
    fun remember(version: Long, @Suppress("UNUSED_PARAMETER") lite: Boolean): State<ImageBitmap?> {
        val context = LocalContext.current
        return produceState<ImageBitmap?>(null, version) {
            value = if (version == 0L) null else withContext(Dispatchers.IO) {
                runCatching { ImageIO.read(file(context))?.toComposeImageBitmap() }.getOrNull()
            }
        }
    }
}
