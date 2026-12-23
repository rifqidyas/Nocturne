package dev.spooteer

import dev.spooteer.data.recognize.HearElsewhere
import dev.spooteer.data.recognize.IdentifyState
import dev.spooteer.data.recognize.IdentifyState.Problem.Kind
import dev.spooteer.data.recognize.RecognizedSong
import dev.spooteer.data.recognize.RecognizerBusy
import dev.spooteer.data.recognize.SoundSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.math.PI
import kotlin.math.sin

/** Songs in other apps: straight from the phone, or with the microphone when the app doesn't allow that. */
class HearElsewhereTest {
    /** Sound from second [from] on (never: null), as fast as it is read. */
    private class Sound(private val from: Double?, override val rate: Int = 48000, private val volume: Int = 9000) : SoundSource {
        private var at = 0L
        var closed = false
        override fun read(into: ShortArray): Int {
            for (i in into.indices) { into[i] = if (from == null || at < from * rate) 0 else (volume * sin(2 * PI * 440 * at / rate)).toInt().toShort(); at++ }
            return into.size
        }
        override fun close() { closed = true }
        val seconds get() = at.toDouble() / rate
    }
    private val song = RecognizedSong("Lagu", "Artis", at = 1)
    private val states = ArrayList<IdentifyState>()

    private fun hear(phone: SoundSource?, mic: SoundSource? = null, playing: () -> Boolean = { true }, ask: suspend (String, Double) -> RecognizedSong? = { _, _ -> song }) = runBlocking {
        states.clear()
        HearElsewhere({ phone }, { mic }, playing, ask).listen { states += it }
    }

    @Test fun waitsForTheVideoAndHearsItStraightFromThePhone() {
        val phone = Sound(from = 30.0); val mic = Sound(0.0)
        // Nothing plays for the first half minute (going back to the other app).
        assertEquals(IdentifyState.Found(song), hear(phone, mic, playing = { phone.seconds > 30 }))
        assertEquals(IdentifyState.Waiting, states.first())
        assertTrue(states.drop(1).all { it is IdentifyState.Listening && !it.mic })
        assertTrue("released", phone.closed); assertEquals("the microphone stays off", 0.0, mic.seconds, 0.0)
    }

    @Test fun anAppThatHidesItsSoundIsHeardWithTheMicrophone() {
        val phone = Sound(from = null); val mic = Sound(0.0, rate = 16000)
        assertEquals(IdentifyState.Found(song), hear(phone, mic))
        assertTrue("soon: ${phone.seconds}", phone.seconds < 4 && phone.closed && mic.closed)
        assertTrue(states.drop(1).all { it is IdentifyState.Listening && it.mic })
        // Declined Android's question: the microphone from the start.
        assertEquals(IdentifyState.Found(song), hear(null, Sound(0.0)))
        // With headphones on, the microphone hears nothing.
        assertEquals(IdentifyState.Problem(Kind.NO_SOUND), hear(phone, Sound(null)))
    }

    @Test fun saysWhatWentWrong() {
        val quiet = Sound(null); val mic = Sound(0.0)
        assertEquals(IdentifyState.Problem(Kind.NOTHING_PLAYS), hear(quiet, mic, playing = { false }))
        assertTrue(quiet.closed); assertEquals("not a sound from the room", 0.0, mic.seconds, 0.0)
        assertEquals(IdentifyState.Problem(Kind.NOT_FOUND), hear(Sound(0.0)) { _, _ -> null })
        assertEquals(IdentifyState.Problem(Kind.NOT_FOUND_MIC), hear(null, Sound(0.0)) { _, _ -> null })
        assertEquals(IdentifyState.Problem(Kind.OFFLINE), hear(Sound(0.0)) { _, _ -> throw IOException("no internet") })
        assertEquals(IdentifyState.Problem(Kind.BUSY), hear(Sound(0.0)) { _, _ -> throw RecognizerBusy(429) })
        assertEquals("microphone taken", IdentifyState.Problem(Kind.NO_SOUND), hear(null, null))
    }

    @Test fun tappingAgainStopsAtOnce() = runBlocking {
        val slow = object : SoundSource { override val rate = 16000; var closed = false
            override fun read(into: ShortArray): Int { Thread.sleep(20); into.fill(0); return into.size }
            override fun close() { closed = true } }
        val job = async(Dispatchers.Default, CoroutineStart.DEFAULT) { HearElsewhere({ slow }, { null }, { false }) { _, _ -> null }.listen { } }
        delay(200); job.cancel(); delay(200)
        assertTrue(slow.closed)
    }
}
