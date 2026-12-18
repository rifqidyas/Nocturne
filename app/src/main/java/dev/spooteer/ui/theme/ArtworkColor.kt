package dev.spooteer.ui.theme

import android.content.Context
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The main colour of a song's artwork, for gradients that follow the music.
 * Uses a tiny (96 px) copy of the cover from Coil's cache; computed once per cover.
 */
object ArtworkColors {
    private val cache = LruCache<String, Int>(96)

    fun cached(url: String?): Color? = url?.let { cache.get(it) }?.let(::Color)

    suspend fun load(context: Context, url: String): Color? {
        cached(url)?.let { return it }
        val request = ImageRequest.Builder(context).data(url).size(96).allowHardware(false).build()
        val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
        val argb = withContext(Dispatchers.Default) {
            val p = Palette.from(result.image.toBitmap()).maximumColorCount(12).generate()
            val swatch = p.vibrantSwatch ?: p.darkVibrantSwatch ?: p.dominantSwatch ?: p.mutedSwatch
            swatch?.rgb?.let(::balanced)
        } ?: return null
        cache.put(url, argb)
        return Color(argb)
    }

    /** Not too dark or too pale, so the gradient is visible but soft in both themes. */
    private fun balanced(rgb: Int): Int {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(rgb, hsv)
        hsv[1] = hsv[1].coerceIn(0.35f, 0.85f)
        hsv[2] = hsv[2].coerceIn(0.5f, 0.85f)
        return android.graphics.Color.HSVToColor(hsv)
    }
}

/** Artwork colour, animated when the song changes; [fallback] until it's known. */
@Composable
fun rememberArtworkColor(url: String?, fallback: Color): State<Color> {
    val context = LocalContext.current
    var color by remember(url) { mutableStateOf(ArtworkColors.cached(url)) }
    LaunchedEffect(url) {
        if (url != null && color == null) color = runCatching { ArtworkColors.load(context, url) }.getOrNull()
    }
    return animateColorAsState(color?.let(LocalSpColors.current.tone::art) ?: fallback, tween(700), label = "artColor")
}
