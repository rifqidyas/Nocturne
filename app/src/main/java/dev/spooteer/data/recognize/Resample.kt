package dev.spooteer.data.recognize

/**
 * Any PCM 16-bit audio -> 16 kHz mono (what the fingerprint needs). Used when the
 * phone's microphone can't record at 16 kHz directly. A simple box low-pass before
 * linear interpolation is enough here: the fingerprint only looks at peaks below 5.5 kHz.
 */
object Resample {
    fun toMono16k(input: ShortArray, length: Int, sampleRate: Int, channels: Int): ShortArray {
        val frames = length / channels
        val mono = DoubleArray(frames) { f ->
            var s = 0.0
            for (c in 0 until channels) s += input[f * channels + c]
            s / channels
        }
        if (sampleRate == SignatureGenerator.SAMPLE_RATE) return ShortArray(frames) { mono[it].toInt().toShort() }
        val ratio = sampleRate.toDouble() / SignatureGenerator.SAMPLE_RATE
        // Average over ~one output period to remove content above 8 kHz.
        val window = ratio.toInt().coerceAtLeast(1)
        val smooth = if (window > 1) {
            val out = DoubleArray(frames)
            var acc = 0.0
            for (i in 0 until frames) {
                acc += mono[i]
                if (i >= window) acc -= mono[i - window]
                out[i] = acc / minOf(i + 1, window)
            }
            out
        } else mono
        val outLen = (frames / ratio).toInt()
        return ShortArray(outLen) { i ->
            val pos = i * ratio
            val a = pos.toInt().coerceAtMost(frames - 1)
            val b = (a + 1).coerceAtMost(frames - 1)
            val t = pos - a
            (smooth[a] * (1 - t) + smooth[b] * t).toInt().coerceIn(-32768, 32767).toShort()
        }
    }
}
