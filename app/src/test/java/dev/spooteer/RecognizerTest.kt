package dev.spooteer

import dev.spooteer.data.recognize.Recognizer
import dev.spooteer.data.recognize.RecognizedSong
import dev.spooteer.data.recognize.RecognizerBusy
import dev.spooteer.data.recognize.MicUnavailable
import dev.spooteer.data.recognize.Resampler
import dev.spooteer.data.recognize.SongHearing
import dev.spooteer.data.recognize.SignatureGenerator
import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Decoder
import javazoom.jl.decoder.SampleBuffer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.sin

class RecognizerTest {
    private fun le32(b: ByteArray, at: Int) =
        (b[at].toInt() and 0xff) or ((b[at + 1].toInt() and 0xff) shl 8) or ((b[at + 2].toInt() and 0xff) shl 16) or ((b[at + 3].toInt() and 0xff) shl 24)

    @Test fun signatureFormat() {
        // Two tones, 5 s: enough peaks for a valid message.
        val n = 16000 * 5
        val pcm = ShortArray(n) { i -> (8000 * sin(2 * PI * 440 * i / 16000) + 6000 * sin(2 * PI * 2000 * i / 16000) * (if ((i / 4000) % 2 == 0) 1 else 0)).toInt().toShort() }
        val g = SignatureGenerator().apply { feed(pcm) }
        val bin = g.encode()
        assertEquals(0xcafe2580.toInt(), le32(bin, 0))
        assertEquals(0x94119c00.toInt(), le32(bin, 12))
        assertEquals(bin.size - 48, le32(bin, 8))                    // size minus header
        assertEquals(CRC32().apply { update(bin, 8, bin.size - 8) }.value.toInt(), le32(bin, 4))
        assertEquals(3 shl 27, le32(bin, 28))                       // 16 kHz
        assertTrue(g.peakCount > 0)
        assertTrue(g.uri().startsWith("data:audio/vnd.shazam.sig;base64,"))
    }

    @Test fun parsesAnswer() {
        val hit = Json.parseToJsonElement("""{"matches":[{"id":"1"}],"track":{"title":"Lagu","subtitle":"Artis",
            "images":{"coverart":"https://img/c.jpg"},"sections":[{"type":"SONG","metadata":[{"title":"Album","text":"Albumku"}]}]}}""")
        val song = Recognizer.parse(hit)!!
        assertEquals("Lagu", song.title); assertEquals("Artis", song.artist); assertEquals("Albumku", song.album)
        assertNull(Recognizer.parse(Json.parseToJsonElement("""{"matches":[]}""")))
    }

    @Test fun resamplesToMono16k() {
        val stereo44 = ShortArray(44100 * 2) { (it % 100).toShort() }
        assertEquals(16000, Resampler.toMono16k(stereo44, stereo44.size, 44100, 2).size)
    }

    private fun tones(seconds: Int, rate: Int = 16000) = ShortArray(seconds * rate) { i ->
        (7000 * sin(2 * PI * (400 + 90 * ((i * 4L / rate) % 7)) * i / rate) + 5000 * sin(2 * PI * (1600 + 210 * ((i * 3L / rate) % 5)) * i / rate)).toInt().toShort()
    }

    /** The microphone delivers 1600 samples at a time, which is not a multiple of 128. */
    @Test fun piecesGiveTheSameFingerprintAsTheWhole() {
        val pcm = tones(6)
        val whole = SignatureGenerator().apply { feed(pcm) }
        for (size in listOf(1600, 1, 127, 4410)) {
            val g = SignatureGenerator()
            for (at in pcm.indices step size) g.feed(pcm.copyOfRange(at, minOf(at + size, pcm.size)))
            assertEquals("$size at a time", whole.uri(), g.uri())
        }
    }

    @Test fun resamplingInPiecesHasNoSeams() {
        for (rate in listOf(44100, 48000)) {
            val pcm = tones(2, rate)
            val whole = Resampler(rate).feed(pcm)
            assertEquals(32000.0, whole.size.toDouble(), 2.0)
            val r = Resampler(rate)
            val parts = pcm.indices.step(rate / 10).flatMap { r.feed(pcm.copyOfRange(it, minOf(it + rate / 10, pcm.size))).toList() }
            assertEquals(whole.toList(), parts)
        }
    }

    /** Sound at [speed] times real time; [questions] gets what was asked: seconds heard. */
    private class Mic(val sound: ShortArray, val failAfter: Int = Int.MAX_VALUE) {
        @Volatile var at = 0
        fun read(buf: ShortArray): Int {
            Thread.sleep(1)
            if (at >= failAfter) return -3
            for (i in buf.indices) buf[i] = sound[(at + i) % sound.size]
            at += buf.size
            return buf.size
        }
    }
    private val song = RecognizedSong("Lagu", "Artis")
    private fun hear(mic: Mic, ask: suspend (Int, Double) -> RecognizedSong?): Pair<List<Double>, Result<SongHearing.Result>> {
        val asked = java.util.Collections.synchronizedList(ArrayList<Double>())
        val r = runBlocking(kotlinx.coroutines.Dispatchers.IO) { runCatching { SongHearing(16000, mic::read) { _, s -> asked += s; ask(asked.size, s) }.listen { } } }
        return asked to r
    }

    @Test fun asksAgainWithMoreOfTheSong() {
        val (asked, r) = hear(Mic(tones(5))) { n, _ -> if (n == 3) song else null }
        assertEquals(SongHearing.Result.Found(song), r.getOrThrow())
        assertEquals(3, asked.size); assertTrue("$asked", asked[0] in 4.0..4.2 && asked[1] in 7.0..7.2 && asked[2] in 11.0..11.2)
        assertEquals(SongHearing.Result.NotFound, hear(Mic(tones(5))) { _, _ -> null }.second.getOrThrow())
    }

    @Test fun keepsListeningWhileAnAnswerIsOnItsWay() {
        // Slow network: the next question holds everything heard meanwhile.
        val mic = Mic(tones(5))
        val (asked, r) = hear(mic) { n, _ -> if (n == 1) while (mic.at < 8 * 16000) kotlinx.coroutines.delay(5); if (n == 2) song else null }
        assertEquals(SongHearing.Result.Found(song), r.getOrThrow())
        assertTrue("$asked", asked[1] > 7.2)
    }

    /** Reading blocks its thread: questions must still get through when there is only one. */
    @Test fun worksOnASingleThread() {
        val r = runBlocking { SongHearing(16000, Mic(tones(5))::read) { _, _ -> song }.listen { } }
        assertEquals(SongHearing.Result.Found(song), r)
        val never = runBlocking { SongHearing(16000, Mic(tones(5))::read) { _, _ -> kotlinx.coroutines.awaitCancellation() }.listen { } }
        assertEquals("an answer that never comes", SongHearing.Result.NotFound, never)
    }

    @Test fun errorsAreToldApart() {
        assertTrue(hear(Mic(tones(5))) { _, _ -> throw RecognizerBusy(429) }.second.exceptionOrNull() is RecognizerBusy)
        assertTrue(hear(Mic(tones(5))) { _, _ -> throw java.net.UnknownHostException() }.second.exceptionOrNull() is java.net.UnknownHostException)
        // One question failed, another was answered "don't know".
        assertEquals(SongHearing.Result.NotFound, hear(Mic(tones(5))) { n, _ -> if (n == 1) throw RecognizerBusy(429) else null }.second.getOrThrow())
        assertTrue("used to hang forever", hear(Mic(tones(5), failAfter = 16000)) { _, _ -> null }.second.exceptionOrNull() is MicUnavailable)
        val (asked, silent) = hear(Mic(ShortArray(1600))) { _, _ -> null }
        assertEquals(SongHearing.Result.Silent, silent.getOrThrow()); assertTrue(asked.isEmpty())
    }

    @Test fun playsTheArtistsOwnSong() {
        fun y(id: String, title: String, artist: String) = dev.spooteer.data.model.Track("yt:$id", title, listOf(artist))
        fun pick(title: String, artist: String, vararg r: dev.spooteer.data.model.Track) = dev.spooteer.data.match.MatchScoring.pick(title, artist, r.toList())?.id
        assertEquals("yt:b", pick("Gunjou", "YOASOBI", y("a", "Gunjou (Karaoke) Originally Performed By YOASOBI", "Karaoke K"), y("b", "群青", "YOASOBI"), y("c", "アイドル", "YOASOBI")))
        assertEquals("yt:b", pick("Throne", "Bring Me The Horizon", y("a", "Throne", "Saint Mesa"), y("c", "Drown", "Bring Me The Horizon"), y("b", "Throne", "Bring Me The Horizon")))
        // アイドル is what was heard; "Idol" further down is the English version.
        assertEquals("yt:a", pick("Idol", "YOASOBI", y("a", "アイドル", "YOASOBI"), y("b", "Idol", "YOASOBI")))
        assertEquals("yt:b", pick("STAY", "The Kid LAROI & Justin Bieber", y("a", "Stay", "Rihanna"), y("b", "STAY", "The Kid LAROI")))
        assertEquals("yt:a", pick("Judul", "Tak Dikenal", y("a", "Judul", "Lain")))
        assertNull(pick("X", "Y"))
    }

    /** Decodes an MP3 clip to 16 kHz mono with JLayer. */
    private fun decode(file: File, fromSec: Double, seconds: Double): ShortArray {
        val bitstream = Bitstream(file.inputStream().buffered())
        val decoder = Decoder()
        val all = ArrayList<Short>()
        var rate = 44100
        var channels = 2
        while (true) {
            val header = bitstream.readFrame() ?: break
            val out = decoder.decodeFrame(header, bitstream) as SampleBuffer
            rate = out.sampleFrequency; channels = out.channelCount
            for (i in 0 until out.bufferLength) all += out.buffer[i]
            bitstream.closeFrame()
        }
        val arr = all.toShortArray()
        val start = (fromSec * rate).toInt() * channels
        val len = minOf((seconds * rate).toInt() * channels, arr.size - start)
        return Resampler.toMono16k(arr.copyOfRange(start, start + len), len, rate, channels)
    }

    /**
     * Real clips (Spotify 30 s previews of songs in your "Gaming" playlist), recognized
     * through the live service. Skipped without the clips. Prints what came back.
     */
    @Test fun recognizesRealClips() {
        val dir = File(YtmParserRecordedTest.DEFAULT_DIR).parentFile!!.resolve("audio")
        // Shazam may know the music under another upload's name ("House Building Theme").
        val clips = listOf("housebuilding.mp3" to "House", "blackflag.mp3" to "Black Flag")
        assumeTrue(clips.all { File(dir, it.first).exists() })
        val recognizer = Recognizer(OkHttpClient())
        clips.forEach { (name, expect) ->
            // 8 s from the middle of the clip, like a phone hearing part of a song.
            val pcm = decode(File(dir, name), fromSec = 10.0, seconds = 8.0)
            val g = SignatureGenerator().apply { feed(pcm) }
            val song = runBlocking { recognizer.recognize(g) }
            println("$name -> ${song?.title} — ${song?.artist} (album ${song?.album}); peaks=${g.peakCount}")
            assertNotNull("$name not recognized", song)
            assertTrue("$name: got ${song!!.title}", song.title.contains(expect, ignoreCase = true))
        }
    }
}
