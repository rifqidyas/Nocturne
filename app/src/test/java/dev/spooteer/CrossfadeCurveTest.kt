package dev.spooteer

import dev.spooteer.audio.CrossfadeCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10
import kotlin.math.sqrt

class CrossfadeCurveTest {
    private fun db(v: Double) = 20 * log10(v)

    @Test fun startsAndEndsAtFullAndSilence() {
        assertEquals(1.0, CrossfadeCurve.out(0.0), 1e-9)
        assertEquals(0.0, CrossfadeCurve.out(1.0), 1e-9)
        assertEquals(0.0, CrossfadeCurve.`in`(0.0), 1e-9)
        assertEquals(1.0, CrossfadeCurve.`in`(1.0), 1e-9)
        // Outside 0..1 (a late timer tick) stays in range.
        assertEquals(0.0, CrossfadeCurve.out(1.2), 1e-9)
        assertEquals(1.0, CrossfadeCurve.out(-0.1), 1e-9)
    }

    @Test fun theEndingSongIsQuietBeforeTheFadeEnds() {
        // Halfway -6 dB, with a quarter left -17 dB, near the end below -30 dB.
        assertEquals(-6.0, db(CrossfadeCurve.out(0.5)), 0.1)
        assertTrue(db(CrossfadeCurve.out(0.75)) < -16)
        assertTrue(db(CrossfadeCurve.out(0.9)) < -30)
    }

    @Test fun bothSongsTogetherStayAboutAsLoudAsOne() {
        for (i in 0..100) {
            val t = i / 100.0
            val power = sqrt(CrossfadeCurve.out(t).let { it * it } + CrossfadeCurve.`in`(t).let { it * it })
            assertTrue("t=$t: ${db(power)} dB", db(power) > -1.5)
        }
    }
}
