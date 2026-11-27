package dev.spooteer.data.recognize

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Listens to the microphone and builds the fingerprint as audio comes in. Tries a
 * recognition after 4, 7 and 11 seconds (each with everything heard so far), and
 * stops as soon as a song is found. Audio stays in memory only; nothing is saved.
 */
class MicListener(private val recognizer: Recognizer) {
    sealed interface Result {
        data class Found(val song: RecognizedSong) : Result
        data object NotFound : Result
    }

    /** [onProgress]: seconds heard so far (0..12). Must have RECORD_AUDIO permission. */
    @SuppressLint("MissingPermission")
    suspend fun listen(onProgress: (Float) -> Unit): Result = withContext(Dispatchers.IO) {
        val (record, rate) = open() ?: throw IllegalStateException("mic")
        val generator = SignatureGenerator()
        val attempts = ArrayDeque(listOf(4.0, 7.0, 11.0))
        val buf = ShortArray(rate / 10) // 100 ms
        try {
            record.startRecording()
            var lastError: Exception? = null
            while (attempts.isNotEmpty()) {
                coroutineContext.ensureActive()
                val n = record.read(buf, 0, buf.size)
                if (n <= 0) continue
                val pcm = if (rate == SignatureGenerator.SAMPLE_RATE) buf.copyOf(n) else Resample.toMono16k(buf, n, rate, 1)
                generator.feed(pcm, pcm.size)
                withContext(Dispatchers.Main) { onProgress(generator.seconds.toFloat()) }
                if (generator.seconds >= attempts.first()) {
                    attempts.removeFirst()
                    // Keep listening if this attempt fails because of the network; report it only at the end.
                    val song = try { recognizer.recognize(generator) } catch (e: Exception) { lastError = e; null }
                    if (song != null) return@withContext Result.Found(song)
                }
            }
            lastError?.let { throw it }
            Result.NotFound
        } finally {
            runCatching { record.stop() }
            record.release()
        }
    }

    /** 16 kHz mono if the phone supports it, otherwise 44.1 kHz (resampled). */
    @SuppressLint("MissingPermission")
    private fun open(): Pair<AudioRecord, Int>? {
        for (rate in intArrayOf(SignatureGenerator.SAMPLE_RATE, 44100, 48000)) {
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) continue
            val r = runCatching {
                AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate))
            }.getOrNull() ?: continue
            if (r.state == AudioRecord.STATE_INITIALIZED) return r to rate
            r.release()
        }
        return null
    }
}
