package dev.spooteer.identify

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Process
import androidx.annotation.RequiresApi
import dev.spooteer.data.recognize.SoundSource

/** The sound other apps play on this phone, as Android passes it on (Android 10+, after its own question). */
@RequiresApi(29)
class PhoneSound private constructor(private val record: AudioRecord, override val rate: Int) : SoundSource {
    /** Some phones send nothing at all while it is quiet: that counts as silence here. */
    override fun read(into: ShortArray): Int {
        var got = 0
        val until = System.nanoTime() + 100_000_000L * into.size / (rate / 10)
        while (got < into.size) {
            val n = record.read(into, got, into.size - got, AudioRecord.READ_NON_BLOCKING)
            if (n < 0) return n
            got += n
            if (n == 0) {
                if (System.nanoTime() > until) { if (got > 0) return got; into.fill(0); return into.size }
                Thread.sleep(10)
            }
        }
        return got
    }

    override fun close() {
        runCatching { record.stop() }
        record.release()
    }

    companion object {
        /** Null when this phone doesn't do it. Must have RECORD_AUDIO permission. */
        @SuppressLint("MissingPermission")
        fun open(projection: MediaProjection): PhoneSound? {
            val what = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .excludeUid(Process.myUid()) // not Nocturne's own music
                .build()
            for (rate in intArrayOf(48000, 44100, 16000)) {
                val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
                val record = runCatching {
                    AudioRecord.Builder().setAudioFormat(format).setBufferSizeInBytes(rate * 4).setAudioPlaybackCaptureConfig(what).build()
                }.getOrNull() ?: continue
                val works = runCatching { record.startRecording(); record.recordingState == AudioRecord.RECORDSTATE_RECORDING }.getOrDefault(false)
                if (works) return PhoneSound(record, rate)
                record.release()
            }
            return null
        }
    }
}
