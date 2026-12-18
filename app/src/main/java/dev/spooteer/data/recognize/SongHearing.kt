package dev.spooteer.data.recognize

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import java.io.IOException
import kotlin.math.abs

/** The microphone can't be used: taken by another app, or it stopped working while listening. */
class MicUnavailable : IllegalStateException()

/** The recognition service answered that it gets too many requests (or has trouble): not the connection. */
class RecognizerBusy(val code: Int) : IOException("Recognition service: HTTP $code")

/**
 * Hears a song: reads sound bit by bit, builds the fingerprint, and asks for the song after 4, 7,
 * 11 and 15 seconds, each time with everything heard so far. It keeps listening while an answer
 * is on its way, so the fingerprint has no holes. Sound stays in memory only; nothing is saved.
 *
 * [read] fills the buffer with 16-bit mono samples at [rate] and returns how many (negative: the
 * microphone failed). [ask] gets the fingerprint and how many seconds it covers.
 */
class SongHearing(
    private val rate: Int,
    private val read: (ShortArray) -> Int,
    private val ask: suspend (uri: String, seconds: Double) -> RecognizedSong?,
) {
    sealed interface Result {
        data class Found(val song: RecognizedSong) : Result
        data object NotFound : Result
        /** Not a sound: the microphone is switched off in the phone's quick settings, or covered. */
        data object Silent : Result
    }

    /** [onProgress]: seconds heard so far. Throws [MicUnavailable], or the last error when no question got an answer. */
    suspend fun listen(onProgress: suspend (Float) -> Unit): Result = coroutineScope {
        val generator = SignatureGenerator()
        val resampler = if (rate == SignatureGenerator.SAMPLE_RATE) null else Resampler(rate)
        val buf = ShortArray(rate / 10) // 100 ms
        val attempts = ArrayDeque(ATTEMPTS)
        var asked: Deferred<kotlin.Result<RecognizedSong?>>? = null
        var error: Throwable? = null
        var answered = false
        var loudest = 0
        var empty = 0
        try {
            while (true) {
                coroutineContext.ensureActive()
                val n = read(buf)
                if (n < 0 || (n == 0 && ++empty > 50)) throw MicUnavailable()
                if (n > 0) {
                    empty = 0
                    for (i in 0 until n) loudest = maxOf(loudest, abs(buf[i].toInt()))
                    if (resampler == null) generator.feed(buf, n) else resampler.feed(buf, n).let { generator.feed(it) }
                    onProgress(generator.seconds.toFloat())
                }
                if (loudest < SILENCE && generator.seconds >= SILENT_AFTER) return@coroutineScope Result.Silent

                asked?.takeIf { it.isCompleted }?.let { a ->
                    asked = null
                    a.await().onSuccess { song -> answered = true; if (song != null) return@coroutineScope Result.Found(song) }.onFailure { error = it }
                }
                // The last answer is waited for, but not for ever.
                if (generator.seconds > LIMIT) break
                if (asked == null) {
                    if (attempts.isEmpty()) break
                    if (generator.seconds >= attempts.first()) {
                        while (attempts.isNotEmpty() && generator.seconds >= attempts.first()) attempts.removeFirst()
                        val uri = generator.uri(); val seconds = generator.seconds
                        // (On a thread of its own: reading the microphone blocks this one.)
                        asked = async(Dispatchers.IO) { runCatching { ask(uri, seconds) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it } }
                    }
                }
            }
            // One real "don't know" is an answer, even if another question got lost.
            if (!answered) error?.let { throw it }
            Result.NotFound
        } finally {
            asked?.cancel()
        }
    }

    private companion object {
        val ATTEMPTS = listOf(4.0, 7.0, 11.0, 15.0)
        /** Even a quiet room is louder than this (of 32767). */
        const val SILENCE = 8
        const val SILENT_AFTER = 3.0
        const val LIMIT = 26.0
    }
}
