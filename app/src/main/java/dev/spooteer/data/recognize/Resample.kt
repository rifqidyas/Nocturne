package dev.spooteer.data.recognize

/**
 * Mono PCM 16-bit at [sampleRate] -> 16 kHz (what the fingerprint needs), piece by piece: for
 * microphones that can't record at 16 kHz directly. Where one piece ends the next goes on. A
 * simple box low-pass before linear interpolation is enough here: the fingerprint only looks at
 * peaks below 5.5 kHz.
 */
class Resampler(sampleRate: Int) {
    private val ratio = sampleRate.toDouble() / SignatureGenerator.SAMPLE_RATE
    /** About one output sample long: removes what is above 8 kHz. */
    private val window = DoubleArray(ratio.toInt().coerceAtLeast(1))
    private var windowAt = 0
    private var sum = 0.0
    private var before = 0.0
    /** Input samples so far, and where the next output sample lies among them. */
    private var count = 0L
    private var next = 0.0

    fun feed(input: ShortArray, length: Int = input.size): ShortArray {
        val out = ShortArray((length / ratio).toInt() + 2)
        var n = 0
        for (i in 0 until length) {
            sum += input[i] - window[windowAt]
            window[windowAt] = input[i].toDouble()
            windowAt = (windowAt + 1) % window.size
            val now = sum / window.size
            // Between the sample before (count - 1) and this one (count).
            while (next <= count) {
                val t = (next - (count - 1)).coerceIn(0.0, 1.0)
                out[n++] = (before * (1 - t) + now * t).toInt().coerceIn(-32768, 32767).toShort()
                next += ratio
            }
            before = now
            count++
        }
        return out.copyOf(n)
    }

    companion object {
        /** A whole clip at once, any number of channels. */
        fun toMono16k(input: ShortArray, length: Int, sampleRate: Int, channels: Int): ShortArray {
            val mono = ShortArray(length / channels) { f ->
                var s = 0
                for (c in 0 until channels) s += input[f * channels + c]
                (s / channels).toShort()
            }
            return if (sampleRate == SignatureGenerator.SAMPLE_RATE) mono else Resampler(sampleRate).feed(mono)
        }
    }
}
