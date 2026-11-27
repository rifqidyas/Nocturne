package dev.spooteer

import androidx.media3.common.PlaybackException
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

    @Test fun brokenSongIsRetriedOnceThenSkipped() {
        val r = PlaybackRecovery()
        assertEquals(Action.RETRY, r.onError("sp:a", networkProblem = false, hasNext = true))
        assertEquals(Action.SKIP, r.onError("sp:a", networkProblem = false, hasNext = true))
        // The next song gets its own retry.
        assertEquals(Action.RETRY, r.onError("sp:b", networkProblem = false, hasNext = true))
    }

    @Test fun neverRacesThroughManyBrokenSongs() {
        val r = PlaybackRecovery(maxSkips = 3)
        val actions = (1..10).flatMap { n ->
            listOf(r.onError("sp:$n", false, true), r.onError("sp:$n", false, true))
        }
        assertEquals(3, actions.count { it == Action.SKIP })
        assertEquals(Action.STOP, actions[7]) // 4th broken song: stop instead of skipping on
    }

    @Test fun playingResetsTheSkipLimit() {
        val r = PlaybackRecovery(maxSkips = 1)
        r.onError("a", false, true); assertEquals(Action.SKIP, r.onError("a", false, true))
        r.onPlaying()
        r.onError("b", false, true); assertEquals(Action.SKIP, r.onError("b", false, true))
    }

    @Test fun songNotOnYouTubeMusicIsSkippedAtOnce() {
        val r = PlaybackRecovery()
        // No retry (it can't help) and no other song played in its place.
        assertEquals(Action.SKIP, r.onError("sp:missing", networkProblem = false, hasNext = true, notOnYouTube = true))
    }

    @Test fun lastSongStopsInsteadOfSkipping() {
        val r = PlaybackRecovery()
        r.onError("z", false, hasNext = false)
        assertEquals(Action.STOP, r.onError("z", false, hasNext = false))
    }

    @Test fun recognisesNetworkProblems() {
        val unspecified = PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        // Offline: always a network problem.
        assertTrue(PlaybackRecovery.isNetworkProblem(unspecified, IOException("x"), online = false))
        // Our resolver wraps the real cause: "Gagal memuat …" -> UnknownHostException.
        assertTrue(PlaybackRecovery.isNetworkProblem(unspecified,
            IOException("Gagal memuat Lagu", RuntimeException(UnknownHostException("music.youtube.com"))), online = true))
        assertTrue(PlaybackRecovery.isNetworkProblem(unspecified, SocketTimeoutException("timeout"), online = true))
        assertTrue(PlaybackRecovery.isNetworkProblem(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, null, online = true))
        // Online, song itself broken (blocked video, expired URL): not a network problem.
        assertFalse(PlaybackRecovery.isNetworkProblem(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            IOException("Response code: 403"), online = true))
        assertFalse(PlaybackRecovery.isNetworkProblem(unspecified,
            IOException("Gagal memuat Lagu", IllegalArgumentException("Tidak ada stream audio")), online = true))
    }
}
