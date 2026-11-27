package dev.spooteer

import dev.spooteer.data.recognize.Recognizer
import dev.spooteer.data.recognize.Resample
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
        assertEquals(16000, Resample.toMono16k(stereo44, stereo44.size, 44100, 2).size)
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
        return Resample.toMono16k(arr.copyOfRange(start, start + len), len, rate, channels)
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
