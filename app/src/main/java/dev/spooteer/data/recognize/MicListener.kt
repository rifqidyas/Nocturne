package dev.spooteer.data.recognize

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Hears a song through the phone's microphone (see [SongHearing]). */
class MicListener(private val recognizer: Recognizer) {
    /** [onProgress]: seconds heard so far. Must have RECORD_AUDIO permission. */
    suspend fun listen(onProgress: (Float) -> Unit): SongHearing.Result = withContext(Dispatchers.IO) {
        val mic = MicSource.open() ?: throw MicUnavailable()
        try {
            SongHearing(mic.rate, read = mic::read, ask = recognizer::recognize)
                .listen { s -> withContext(Dispatchers.Main) { onProgress(s) } }
        } finally {
            mic.close()
        }
    }
}

/** The microphone, already recording. */
class MicSource private constructor(private val record: AudioRecord, override val rate: Int) : SoundSource {
    override fun read(into: ShortArray): Int = record.read(into, 0, into.size)
    override fun close() {
        runCatching { record.stop() }
        record.release()
    }

    companion object {
        /** Null when it can't be used. Must have RECORD_AUDIO permission. */
        fun open(): MicSource? {
            val (record, rate) = find() ?: return null
            val mic = MicSource(record, rate)
            val works = runCatching { record.startRecording(); record.recordingState == AudioRecord.RECORDSTATE_RECORDING }.getOrDefault(false)
            if (!works) mic.close()
            return mic.takeIf { works }
        }

        /**
         * 16 kHz mono if the phone supports it, otherwise 44.1 or 48 kHz (resampled). "Voice
         * recognition" is the microphone without noise suppression and automatic volume, which are
         * made for speech and take music for noise; the plain microphone where that isn't there.
         */
        @SuppressLint("MissingPermission")
        private fun find(): Pair<AudioRecord, Int>? {
            for (source in intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
                for (rate in intArrayOf(SignatureGenerator.SAMPLE_RATE, 44100, 48000)) {
                    val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    if (min <= 0) continue
                    // Two seconds (2 bytes a sample): a busy phone doesn't lose sound.
                    val r = runCatching {
                        AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate * 4))
                    }.getOrNull() ?: continue
                    if (r.state == AudioRecord.STATE_INITIALIZED) return r to rate
                    r.release()
                }
            }
            return null
        }
    }
}
