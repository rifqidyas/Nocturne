package dev.spooteer.data.recognize

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Sound coming in: 16-bit mono at [rate]. */
interface SoundSource {
    val rate: Int
    /** Fills the buffer (waiting for it at most about a tenth of a second); how many samples, negative = it failed. */
    fun read(into: ShortArray): Int
    fun close()
}

/** "Kenali dari aplikasi lain": what the small Nocturne icon over the other apps is doing. */
sealed interface IdentifyState {
    data object Off : IdentifyState
    /** On; tap the icon to identify. */
    data object Ready : IdentifyState
    /** Until something plays on the phone. */
    data object Waiting : IdentifyState
    data class Listening(val seconds: Float, val mic: Boolean) : IdentifyState
    data class Found(val song: RecognizedSong) : IdentifyState
    data class Problem(val kind: Kind) : IdentifyState {
        enum class Kind { NOT_FOUND, NOT_FOUND_MIC, NOTHING_PLAYS, NO_SOUND, BUSY, OFFLINE }
    }
}

/**
 * Hears the song another app plays on this phone. The sound comes straight from the phone when
 * Android lets us ([phone]; also with headphones on). Some apps don't allow that, and then there
 * is silence although something plays: the microphone ([mic]) listens to the loudspeaker instead.
 */
class HearElsewhere(
    private val phone: () -> SoundSource?,
    private val mic: () -> SoundSource?,
    /** Something plays on the phone. */
    private val playing: () -> Boolean,
    private val ask: suspend (uri: String, seconds: Double) -> RecognizedSong?,
) {
    /** [onState]: Waiting and Listening on the way. Returns Found or a Problem. */
    suspend fun listen(onState: suspend (IdentifyState) -> Unit): IdentifyState = withContext(Dispatchers.IO) {
        try {
            val straight = runCatching(phone).getOrNull()
            if (straight != null) try {
                onState(IdentifyState.Waiting)
                when (val first = waitForSound(straight)) {
                    null -> return@withContext IdentifyState.Problem(IdentifyState.Problem.Kind.NOTHING_PLAYS)
                    else -> if (first.isNotEmpty()) return@withContext hear(straight, first, viaMic = false, onState)
                }
            } finally {
                straight.close()
            }
            if (straight == null) {
                onState(IdentifyState.Waiting)
                if (!waitForPlaying()) return@withContext IdentifyState.Problem(IdentifyState.Problem.Kind.NOTHING_PLAYS)
            }
            val m = mic() ?: throw MicUnavailable()
            try { hear(m, ShortArray(0), viaMic = true, onState) } finally { m.close() }
        } catch (_: MicUnavailable) {
            IdentifyState.Problem(IdentifyState.Problem.Kind.NO_SOUND)
        } catch (_: SecurityException) {
            IdentifyState.Problem(IdentifyState.Problem.Kind.NO_SOUND)
        } catch (_: RecognizerBusy) {
            IdentifyState.Problem(IdentifyState.Problem.Kind.BUSY)
        } catch (_: java.io.IOException) {
            IdentifyState.Problem(IdentifyState.Problem.Kind.OFFLINE)
        }
    }

    /** The first sound; empty: something plays but can't be heard this way; null: nothing plays. */
    private suspend fun waitForSound(s: SoundSource): ShortArray? {
        val buf = ShortArray(s.rate / 10)
        var waited = 0.0
        var silentWhilePlaying = 0.0
        while (waited < WAIT_SECONDS) {
            currentCoroutineContext().ensureActive()
            val n = s.read(buf)
            if (n < 0) return ShortArray(0)
            for (i in 0 until n) if (abs(buf[i].toInt()) >= AUDIBLE) return buf.copyOf(n)
            val part = n.toDouble() / s.rate
            waited += part
            silentWhilePlaying = if (playing()) silentWhilePlaying + part else 0.0
            if (silentWhilePlaying >= BLOCKED_SECONDS) return ShortArray(0)
        }
        return null
    }

    private suspend fun waitForPlaying(): Boolean {
        repeat((WAIT_SECONDS * 5).toInt()) {
            if (playing()) return true
            kotlinx.coroutines.delay(200)
        }
        return false
    }

    private suspend fun hear(s: SoundSource, first: ShortArray, viaMic: Boolean, onState: suspend (IdentifyState) -> Unit): IdentifyState {
        var start: ShortArray? = first.takeIf { it.isNotEmpty() }
        var shown = -1
        val result = SongHearing(s.rate, read = { buf ->
            start?.let { it.copyInto(buf); start = null; it.size } ?: s.read(buf)
        }, ask = ask).listen { seconds ->
            // Once a second is enough for a number on the screen.
            if (seconds.toInt() != shown) { shown = seconds.toInt(); onState(IdentifyState.Listening(seconds, viaMic)) }
        }
        return when (result) {
            is SongHearing.Result.Found -> IdentifyState.Found(result.song)
            SongHearing.Result.NotFound -> IdentifyState.Problem(if (viaMic) IdentifyState.Problem.Kind.NOT_FOUND_MIC else IdentifyState.Problem.Kind.NOT_FOUND)
            SongHearing.Result.Silent -> IdentifyState.Problem(IdentifyState.Problem.Kind.NO_SOUND)
        }
    }

    companion object {
        /** Time to go back to the other app and start the video there. */
        const val WAIT_SECONDS = 120.0
        /** Something plays, but its sound doesn't come through: that app doesn't allow it. */
        const val BLOCKED_SECONDS = 3.0
        private const val AUDIBLE = 60
    }
}
