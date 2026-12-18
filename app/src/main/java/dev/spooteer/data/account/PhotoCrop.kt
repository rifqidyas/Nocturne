package dev.spooteer.data.account

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

/**
 * The part of a photo that is your profile photo, as chosen in PhotoEditor. Lengths are in
 * frame widths (the frame is square), so it is the same on every screen size.
 */
@Serializable
data class PhotoCrop(
    /** 1 = the photo just fills the frame; less = more of it, down to all of it ([minZoom]). */
    val zoom: Float = 1f,
    /** Where the photo's middle is, from the frame's middle. */
    val x: Float = 0f,
    val y: Float = 0f,
    /** Quarter turns clockwise, 0..3. */
    val turns: Int = 0,
) {
    /** The turned photo's size in frame widths, for a photo of [w] × [h]. */
    fun size(w: Int, h: Int): Pair<Float, Float> {
        val (a, b) = if (turns % 2 == 0) w to h else h to w
        val short = min(a, b).coerceAtLeast(1).toFloat()
        return a / short * zoom to b / short * zoom
    }

    /** Within the limits: the frame is always full, except in a direction where the whole photo fits in it. */
    fun limited(w: Int, h: Int): PhotoCrop {
        val z = copy(zoom = zoom.coerceIn(minZoom(w, h), MAX_ZOOM), turns = turns.mod(4))
        val (sw, sh) = z.size(w, h)
        val mx = max(0f, (sw - 1) / 2); val my = max(0f, (sh - 1) / 2)
        // (+ 0f: a turn makes "minus zero" of zero, which counts as another number.)
        return z.copy(x = z.x.coerceIn(-mx, mx) + 0f, y = z.y.coerceIn(-my, my) + 0f)
    }

    fun moved(dx: Float, dy: Float, w: Int, h: Int): PhotoCrop = copy(x = x + dx, y = y + dy).limited(w, h)

    /** Zoomed by [factor] around a point of the frame: what is under the fingers (or the mouse) stays there. */
    fun zoomed(factor: Float, atX: Float, atY: Float, w: Int, h: Int): PhotoCrop {
        val to = (zoom * factor).coerceIn(minZoom(w, h), MAX_ZOOM)
        val by = to / zoom
        return copy(zoom = to, x = atX - (atX - x) * by, y = atY - (atY - y) * by).limited(w, h)
    }

    /** A quarter turn clockwise; the same spot stays in the middle. */
    fun turned(w: Int, h: Int): PhotoCrop = copy(turns = (turns + 1).mod(4), x = -y, y = x).limited(w, h)

    companion object {
        const val MAX_ZOOM = 5f

        /** The whole photo in the frame. */
        fun minZoom(w: Int, h: Int): Float = min(w, h).toFloat() / max(w, h).coerceAtLeast(1)
    }
}

/** The photo a profile photo was cut from, kept on this device so it can be adjusted later. */
class PhotoSource(val jpeg: ByteArray, val crop: PhotoCrop)
