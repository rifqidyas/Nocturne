package dev.spooteer

import androidx.media3.common.PlaybackException
import dev.spooteer.data.source.Trouble
import dev.spooteer.data.source.YouTubeHttpException
import dev.spooteer.playback.PlaybackRecovery
import dev.spooteer.playback.PlaybackRecovery.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class PlaybackRecoveryTest {

    /**
     * Reproduces the driving bug: a playlist of 30 songs, the signal drops for a
     * while (ExoPlayer reports an error every few seconds). The old rule (retry once,
     * then skip) moved ahead 2 errors per song; the new one must stay on the same song.
     */
    @Test fun signalDropDoesNotSkipThroughThePlaylist() {
        val playlist = (1..30).map { "sp:song$it" }

        // Old behaviour, for comparison: "retry once, then seekToNext".
        var oldIndex = 0
        var oldRetriedFor: String? = null
        repeat(24) {
            val id = playlist[oldIndex]
            if (oldRetriedFor != id) oldRetriedFor = id else if (oldIndex < playlist.lastIndex) oldIndex++
        }
        assertEquals("old logic jumped 12 songs ahead", 12, oldIndex)

        // New behaviour.
        val r = PlaybackRecovery()
        var index = 0
        repeat(24) {
            when (r.onError(playlist[index], networkProblem = true, hasNext = index < playlist.lastIndex)) {
                Action.SKIP -> index++
                Action.WAIT_FOR_NETWORK -> assertTrue(r.waitingForNetwork)
                else -> Unit
            }
        }
        assertEquals("still on the same song, waiting for signal", 0, index)

        // Signal back, song plays: back to normal.
        r.onPlaying()
        assertFalse(r.waitingForNetwork)
    }

    @Test fun brokenSongIsRetriedTwiceThenSkipped() {
        val r = PlaybackRecovery()
        assertEquals(Action.RETRY, r.onError("sp:a", networkProblem = false, hasNext = true)); assertEquals("at once", 0, r.retryInMs)
        assertEquals(Action.RETRY, r.onError("sp:a", networkProblem = false, hasNext = true)); assertEquals("after a moment", 3000, r.retryInMs)
        assertEquals(Action.SKIP, r.onError("sp:a", networkProblem = false, hasNext = true))
        // The next song gets its own retry.
        assertEquals(Action.RETRY, r.onError("sp:b", networkProblem = false, hasNext = true))
    }

    @Test fun neverRacesThroughManyBrokenSongs() {
        val r = PlaybackRecovery(maxSkips = 3)
        val actions = (1..10).flatMap { n ->
            List(3) { r.onError("sp:$n", false, true) }
        }
        assertEquals(3, actions.count { it == Action.SKIP })
        assertEquals(Action.STOP, actions[11]) // 4th broken song: stop instead of skipping on
    }

    @Test fun playingResetsTheSkipLimit() {
        val r = PlaybackRecovery(maxSkips = 1)
        repeat(2) { r.onError("a", false, true) }; assertEquals(Action.SKIP, r.onError("a", false, true))
        r.onPlaying()
        repeat(2) { r.onError("b", false, true) }; assertEquals(Action.SKIP, r.onError("b", false, true))
    }

    @Test fun songNotOnYouTubeMusicIsSkippedAtOnce() {
        val r = PlaybackRecovery()
        // No retry (it can't help) and no other song played in its place.
        assertEquals(Action.SKIP, r.onError("sp:missing", networkProblem = false, hasNext = true, notOnYouTube = true))
    }

    @Test fun lastSongStopsInsteadOfSkipping() {
        val r = PlaybackRecovery()
        repeat(2) { r.onError("z", false, hasNext = false) }
        assertEquals(Action.STOP, r.onError("z", false, hasNext = false))
    }

    private fun trouble(e: Throwable?, code: Int = PlaybackException.ERROR_CODE_IO_UNSPECIFIED, online: Boolean = true, http: Int? = null) = PlaybackRecovery.trouble(code, e, online, http)
    /** As [dev.spooteer.playback.StreamResolver] hands them on. */
    private fun loading(e: Throwable) = IOException("Gagal memuat Lagu", e)

    /** A friend's report: "many source errors, many songs skipped" on slow internet. */
    @Test fun slowInternetNeverSkips() {
        val cutOff = listOf(
            UnknownHostException("music.youtube.com"), SocketTimeoutException("timeout"), java.io.InterruptedIOException("timeout"), java.net.SocketException("Connection reset"),
            javax.net.ssl.SSLHandshakeException("connection closed"), java.net.ProtocolException("unexpected end of stream"), java.io.EOFException("limit=0"),
            IOException("unexpected end of stream on https://www.youtube.com/...", java.io.EOFException()),
            okhttp3.internal.http2.StreamResetException(okhttp3.internal.http2.ErrorCode.CANCEL), okhttp3.internal.http2.ConnectionShutdownException(),
        )
        for (e in cutOff) { assertEquals("$e", Trouble.CONNECTION, trouble(loading(e))); assertEquals("$e", Trouble.CONNECTION, trouble(RuntimeException(e))) }
        assertEquals(Trouble.CONNECTION, trouble(null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertEquals("offline, whatever the error", Trouble.CONNECTION, trouble(loading(IllegalArgumentException()), online = false))
        // A whole playlist on such a connection: still on the first song.
        val r = PlaybackRecovery()
        repeat(50) { assertEquals(Action.WAIT_FOR_NETWORK, r.onError("sp:1", trouble(loading(cutOff[it % cutOff.size])).passes, hasNext = true)) }
    }

    @Test fun aBusyYouTubeIsWaitedFor() {
        for (c in listOf(429, 500, 503)) { assertEquals(Trouble.BUSY, trouble(null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, http = c)); assertEquals(Trouble.BUSY, trouble(loading(YouTubeHttpException(c)))) }
        assertEquals(Trouble.BUSY, trouble(loading(org.schabi.newpipe.extractor.exceptions.ReCaptchaException("reCaptcha", "https://youtube.com"))))
    }

    @Test fun aBrokenSongIsToldApart() {
        // A refused or expired address is looked up again, not waited for.
        for (c in listOf(403, 404, 410)) assertEquals(Trouble.SONG, trouble(null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, http = c))
        assertEquals(Trouble.SONG, trouble(loading(IllegalArgumentException("Tidak ada stream audio"))))
        assertEquals(Trouble.SONG, trouble(loading(org.schabi.newpipe.extractor.exceptions.PrivateContentException("private"))))
        assertEquals(Trouble.MISSING, trouble(loading(dev.spooteer.data.youtube.NotOnYouTubeMusic("Lagu"))))
    }

    @Test fun triesSoonAtFirstThenLessOften() {
        val waits = (0..20).map(Trouble::waitMs)
        assertEquals(waits.sorted(), waits); assertEquals(1000, waits.first()); assertEquals(30_000, waits.last())
    }
}
