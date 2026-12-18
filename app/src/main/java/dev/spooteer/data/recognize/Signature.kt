package dev.spooteer.data.recognize

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

/**
 * Audio fingerprint ("signature") in the format Shazam's recognition service reads,
 * built from 16 kHz mono 16-bit samples. Same algorithm as the open-source SongRec
 * project: short FFTs, spectral peaks spread in time and frequency, the strongest
 * local peaks kept per frequency band. Only these peaks leave the phone, never audio.
 */
class SignatureGenerator {
    private val samples = ShortArray(2048)
    private var samplesPos = 0

    private val fftOutputs = Array(256) { DoubleArray(1025) }
    private var fftPos = 0
    private var fftWritten = 0

    private val spreadOutputs = Array(256) { DoubleArray(1025) }
    private var spreadPos = 0
    private var spreadWritten = 0

    private var numberSamples = 0
    /** Band -> peaks (fft pass, magnitude, corrected frequency bin). */
    private val peaks = sortedMapOf<Int, MutableList<IntArray>>()

    /** The start of a step of 128 samples whose rest comes with the next [feed]. */
    private val step = ShortArray(128)
    private var stepLength = 0

    /** Feed 16 kHz mono samples; any length, also bit by bit: the pieces are joined without a gap. */
    fun feed(input: ShortArray, length: Int = input.size) {
        var i = 0
        while (i < length) {
            val n = minOf(128 - stepLength, length - i)
            System.arraycopy(input, i, step, stepLength, n)
            stepLength += n
            i += n
            if (stepLength < 128) return
            stepLength = 0
            numberSamples += 128
            doFft(step, 0)
            doPeakSpreadingAndRecognition()
        }
    }

    val seconds: Double get() = numberSamples / SAMPLE_RATE.toDouble()
    val peakCount: Int get() = peaks.values.sumOf { it.size }

    private fun doFft(input: ShortArray, offset: Int) {
        System.arraycopy(input, offset, samples, samplesPos, 128)
        samplesPos = (samplesPos + 128) % 2048
        // Oldest -> newest, windowed.
        val re = DoubleArray(2048)
        for (k in 0 until 2048) re[k] = samples[(samplesPos + k) % 2048] * HANNING[k]
        val out = fftOutputs[fftPos]
        powerSpectrum(re, out)
        fftPos = (fftPos + 1) % 256
        fftWritten++
    }

    private fun doPeakSpreadingAndRecognition() {
        doPeakSpreading()
        if (spreadWritten >= 46) doPeakRecognition()
    }

    private fun doPeakSpreading() {
        val origin = fftOutputs[(fftPos - 1 + 256) % 256]
        val spread = origin.copyOf()
        for (p in 0 until 1025) {
            // Frequency-domain spreading (in place, like the reference).
            if (p < 1023) spread[p] = max(spread[p], max(spread[p + 1], spread[p + 2]))
            // Time-domain spreading into earlier passes.
            var maxValue = spread[p]
            for (former in intArrayOf(-1, -3, -6)) {
                val f = spreadOutputs[((spreadPos + former) % 256 + 256) % 256]
                maxValue = max(f[p], maxValue)
                f[p] = maxValue
            }
        }
        System.arraycopy(spread, 0, spreadOutputs[spreadPos], 0, 1025)
        spreadPos = (spreadPos + 1) % 256
        spreadWritten++
    }

    private fun doPeakRecognition() {
        val fft46 = fftOutputs[((fftPos - 46) % 256 + 256) % 256]
        val spread49 = spreadOutputs[((spreadPos - 49) % 256 + 256) % 256]
        for (bin in 10 until 1015) {
            val v = fft46[bin]
            if (v < 1.0 / 64 || v < spread49[bin - 1]) continue
            var maxNeighbor = 0.0
            for (o in NEIGHBOR_OFFSETS) maxNeighbor = max(spread49[bin + o], maxNeighbor)
            if (v <= maxNeighbor) continue
            var maxOther = maxNeighbor
            for (o in OTHER_OFFSETS) maxOther = max(spreadOutputs[((spreadPos + o) % 256 + 256) % 256][bin - 1], maxOther)
            if (v <= maxOther) continue

            val fftNumber = spreadWritten - 46
            val mag = ln(max(1.0 / 64, v)) * 1477.3 + 6144
            val before = ln(max(1.0 / 64, fft46[bin - 1])) * 1477.3 + 6144
            val after = ln(max(1.0 / 64, fft46[bin + 1])) * 1477.3 + 6144
            val variation1 = mag * 2 - before - after
            if (variation1 <= 0) continue
            val variation2 = (after - before) * 32 / variation1
            val correctedBin = bin * 64 + variation2
            val hz = correctedBin * (SAMPLE_RATE / 2.0 / 1024 / 64)
            val band = when {
                hz > 250 && hz < 520 -> 0
                hz > 520 && hz < 1450 -> 1
                hz > 1450 && hz < 3500 -> 2
                hz > 3500 && hz <= 5500 -> 3
                else -> continue
            }
            peaks.getOrPut(band) { mutableListOf() } += intArrayOf(fftNumber, mag.toInt(), correctedBin.toInt())
        }
    }

    /** The binary signature, as Shazam expects it. */
    fun encode(): ByteArray {
        val contents = ByteArrayOutputStream()
        for ((band, list) in peaks) {
            val p = ByteArrayOutputStream()
            var pass = 0
            for ((fftNumber, magnitude, bin) in list.map { Triple(it[0], it[1], it[2]) }) {
                if (fftNumber - pass >= 255) {
                    p.write(0xff)
                    p.writeLe32(fftNumber)
                    pass = fftNumber
                }
                p.write(fftNumber - pass)
                p.writeLe16(magnitude)
                p.writeLe16(bin)
                pass = fftNumber
            }
            val bytes = p.toByteArray()
            contents.writeLe32(0x60030040 + band)
            contents.writeLe32(bytes.size)
            contents.write(bytes)
            repeat((4 - bytes.size % 4) % 4) { contents.write(0) }
        }
        val body = contents.toByteArray()
        val out = ByteArrayOutputStream()
        // Header (48 bytes); CRC filled in below.
        out.writeLe32(0xcafe2580.toInt())
        out.writeLe32(0) // crc32
        out.writeLe32(body.size + 8)
        out.writeLe32(0x94119c00.toInt())
        repeat(3) { out.writeLe32(0) }
        out.writeLe32(3 shl 27) // sample rate id 3 = 16 kHz
        repeat(2) { out.writeLe32(0) }
        out.writeLe32((numberSamples + SAMPLE_RATE * 0.24).toInt())
        out.writeLe32((15 shl 19) + 0x40000)
        out.writeLe32(0x40000000)
        out.writeLe32(body.size + 8)
        out.write(body)
        val all = out.toByteArray()
        val crc = CRC32().apply { update(all, 8, all.size - 8) }.value.toInt()
        all[4] = crc.toByte(); all[5] = (crc shr 8).toByte(); all[6] = (crc shr 16).toByte(); all[7] = (crc shr 24).toByte()
        return all
    }

    fun uri(): String = "data:audio/vnd.shazam.sig;base64," + Base64.getEncoder().encodeToString(encode())

    companion object {
        const val SAMPLE_RATE = 16000
        private val NEIGHBOR_OFFSETS = intArrayOf(-10, -7, -4, -3, 1, 2, 5, 8)
        private val OTHER_OFFSETS = intArrayOf(-53, -45) + (165 until 201 step 7).toList() + (214 until 250 step 7).toList()

        /** np.hanning(2050)[1:-1] */
        private val HANNING = DoubleArray(2048) { k -> 0.5 - 0.5 * cos(2 * PI * (k + 1) / 2049) }

        // Precomputed twiddles for the 2048-point FFT.
        private val COS = DoubleArray(1024) { cos(-2 * PI * it / 2048) }
        private val SIN = DoubleArray(1024) { sin(-2 * PI * it / 2048) }

        /** |FFT|² / 2^17 of 2048 real samples -> 1025 bins (minimum 1e-10). */
        private fun powerSpectrum(input: DoubleArray, out: DoubleArray) {
            val n = 2048
            val re = input.copyOf()
            val im = DoubleArray(n)
            // Bit-reversal permutation.
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
            }
            // Iterative radix-2 Cooley-Tukey.
            var len = 2
            while (len <= n) {
                val half = len / 2
                val step = n / len
                var i = 0
                while (i < n) {
                    for (k in 0 until half) {
                        val wr = COS[k * step]
                        val wi = SIN[k * step]
                        val a = i + k
                        val b = a + half
                        val tr = re[b] * wr - im[b] * wi
                        val ti = re[b] * wi + im[b] * wr
                        re[b] = re[a] - tr; im[b] = im[a] - ti
                        re[a] += tr; im[a] += ti
                    }
                    i += len
                }
                len = len shl 1
            }
            for (k in 0..1024) out[k] = max((re[k] * re[k] + im[k] * im[k]) / (1 shl 17), 1e-10)
        }

        private fun ByteArrayOutputStream.writeLe32(v: Int) {
            write(v and 0xff); write((v shr 8) and 0xff); write((v shr 16) and 0xff); write((v shr 24) and 0xff)
        }

        private fun ByteArrayOutputStream.writeLe16(v: Int) {
            write(v and 0xff); write((v shr 8) and 0xff)
        }
    }
}
