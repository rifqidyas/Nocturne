package dev.spooteer.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Volume curves of a crossfade (t = 0..1 over the fade), the same on Android and Windows.
 *
 * The next song rises on a sine. The ending song falls on cos², faster than the classic
 * equal-power cos: on cos it was still at -8 dB with a quarter of the fade left and stayed
 * clearly audible behind the new song. On cos² it is at -6 dB halfway, -17 dB at three
 * quarters and almost silent at the end, while both songs together dip only about 1 dB.
 */
object CrossfadeCurve {
    /** Volume of the song that is ending, 1 -> 0. */
    fun out(t: Double): Double {
        val c = cos(t.coerceIn(0.0, 1.0) * PI / 2)
        return c * c
    }

    /** Volume of the song that starts, 0 -> 1. */
    fun `in`(t: Double): Double = sin(t.coerceIn(0.0, 1.0) * PI / 2)
}
