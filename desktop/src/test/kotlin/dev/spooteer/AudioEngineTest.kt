package dev.spooteer

import dev.spooteer.playback.AudioEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Real songs through JavaFX, muted. Run it after changing the JavaFX version:
 * NOCTURNE_AUDIO=<folder with .m4a files, for example Nocturne's cache/stream_audio>.
 */
class AudioEngineTest {
    private class Heard : AudioEngine.Listener {
        val ready = CountDownLatch(1); val ended = CountDownLatch(1)
        @Volatile var error: String? = null
        override fun onReady(durationMs: Long) = ready.countDown()
        override fun onEnded() = ended.countDown()
        override fun onError(message: String) { error = message; ready.countDown(); ended.countDown() }
    }

    @Test fun playsSeeksCrossfadesAndEndsRealSongs() {
        val folder = System.getenv("NOCTURNE_AUDIO")
        assumeTrue(folder != null)
        val songs = File(folder!!).listFiles { f -> f.name.endsWith(".m4a") && f.length() > 500_000 }!!.sortedBy { it.name }.take(4)
        assertTrue("needs at least 2 songs", songs.size >= 2)
        AudioEngine.startRuntime()
        val engine = AudioEngine().apply { setVolume(0.0) }

        fun load(f: File, startMs: Long = 0, fadeInMs: Long = 0) = Heard().also {
            engine.load(f, startMs, true, it, fadeInMs)
            assertTrue("${f.name} opens", it.ready.await(15, TimeUnit.SECONDS)); assertNull(it.error)
        }
        fun moves(from: Long) {
            val until = System.currentTimeMillis() + 5_000
            while (engine.positionMs() < from + 1_000 && System.currentTimeMillis() < until) Thread.sleep(20)
            assertTrue("at ${engine.positionMs()}, wanted ${from + 1_000}", engine.positionMs() in from + 1_000..from + 4_000)
        }

        for (f in songs) {
            val heard = load(f)
            val length = engine.durationMs
            assertTrue("length $length", length > 20_000)
            moves(0)
            engine.seekTo(length / 2); Thread.sleep(300); moves(length / 2)
            engine.pause(); Thread.sleep(300)
            val still = engine.positionMs(); Thread.sleep(500); assertEquals(still, engine.positionMs())
            engine.play(); moves(still)
            engine.seekTo(length - 2_000)
            assertTrue("${f.name} ends", heard.ended.await(10, TimeUnit.SECONDS)); assertNull(heard.error)
            println("${f.name}: ${length / 1000} s, ok")
        }
        // Continues in the middle of a song, then crossfades into another one.
        load(songs[0], startMs = 15_000); moves(15_000)
        engine.fadeOutCurrent(1_000)
        val next = load(songs[1], fadeInMs = 1_000); moves(0)
        assertNull(next.error)
        engine.stop()
    }
}
