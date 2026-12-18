package dev.spooteer

import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import dev.spooteer.data.spotify.SpotifySnapshot
import dev.spooteer.data.spotify.SpotifySync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifySyncTest {
    private fun t(id: String, art: String? = null) = Track("sp:$id", "Song $id", listOf("A"), artworkUrl = art)
    private fun list(vararg ids: String, truncated: Boolean = false) = LocalPlaylist("spotify-playlist-x", "P", "Spotify", ids.map { t(it) }, truncated = truncated)
    private fun snap(vararg ids: String, missing: List<Track> = emptyList()) = SpotifySnapshot(ids.map { "sp:$it" }, 1, missing)
    private fun ids(p: LocalPlaylist) = p.tracks.joinToString("") { it.id.substringAfter(':') }

    @Test fun followsWhatChangedOnSpotify() {
        val r = SpotifySync.merge(list("a", "b", "c"), list("a", "n", "c", "d"), snap("a", "b", "c"), 5)
        assertEquals("ancd", ids(r.playlist)); assertEquals(2 to 1, r.added to r.removed)
        assertEquals(listOf("sp:a", "sp:n", "sp:c", "sp:d"), r.snapshot.ids); assertEquals(5, r.snapshot.checkedAt)
        assertTrue(r.snapshot.missing.isEmpty())
    }

    @Test fun nothingChangedLeavesThePlaylistAlone() {
        val here = list("a", "b", "c").let { p -> p.copy(tracks = p.tracks.map { it.copy(artworkUrl = "cover") }) }
        val r = SpotifySync.merge(here, list("a", "b", "c"), snap("a", "b", "c"), 5)
        assertSame(here.tracks, r.playlist.tracks); assertEquals(0 to 0, r.added to r.removed)
    }

    @Test fun aSongYouRemovedHereStaysAwayAndYoursStay() {
        val here = list("a", "c", "m").copy(added = listOf("sp:m"))
        val r = SpotifySync.merge(here, list("a", "b", "c", "n"), snap("a", "b", "c"), 5)
        assertEquals("acnm", ids(r.playlist))
        assertTrue("you removed b yourself", r.snapshot.missing.isEmpty())
    }

    /** An import from before 2.0.0: what is missing is offered, not added; then put back where Spotify has it. */
    @Test fun firstCheckOffersWhatIsMissing() {
        val here = list("a", "d", "m").copy(added = listOf("sp:m"))
        val r = SpotifySync.merge(here, list("a", "b", "c", "d"), null, 5)
        assertEquals("adm", ids(r.playlist)); assertEquals(0 to 0, r.added to r.removed)
        assertEquals(listOf("sp:b", "sp:c"), r.snapshot.missing.map { it.id })
        assertEquals("abcdm", ids(SpotifySync.restore(r.playlist, r.snapshot)))
        // Still offered at the next check, less the one that is here by now or gone from Spotify.
        val later = SpotifySync.merge(list("a", "b", "d"), list("a", "b", "c", "d"), r.snapshot, 6)
        assertEquals(listOf("sp:c"), later.snapshot.missing.map { it.id })
    }

    @Test fun firstCheckRemovesWhatIsGoneFromSpotify() =
        assertEquals("ac", ids(SpotifySync.merge(list("a", "b", "c"), list("a", "c"), null, 5).playlist))

    @Test fun yourOwnOrderIsKept() {
        val here = list("c", "a", "b").copy(addOrder = listOf("sp:a", "sp:b", "sp:c"))
        val r = SpotifySync.merge(here, list("n", "a", "c"), snap("a", "b", "c"), 5)
        assertEquals("can", ids(r.playlist)); assertEquals(listOf("sp:a", "sp:c", "sp:n"), r.playlist.addOrder)
        val back = SpotifySync.restore(here, snap("a", "b", "c", "z", missing = listOf(t("z"))))
        assertEquals("cabz", ids(back)); assertEquals("sp:z", back.addOrder!!.last())
    }

    @Test fun nothingIsRemovedWhenSpotifyShowsOnlyAPart() {
        // 100-song limit: a new song on top pushes the last one out of view.
        val r = SpotifySync.merge(list("a", "b", "c", truncated = true), list("n", "a", "b", truncated = true), snap("a", "b", "c"), 5)
        assertEquals("nabc", ids(r.playlist)); assertEquals(1 to 0, r.added to r.removed)
        // Spotify answers with a fraction of the playlist.
        assertEquals("abcdef", ids(SpotifySync.merge(list("a", "b", "c", "d", "e", "f"), list("a", "b"), snap("a", "b", "c", "d", "e", "f"), 5).playlist))
    }

    @Test fun aSongListedTwiceDoesNotKeepChangingThePlaylist() {
        val here = list("a", "b")
        val r = SpotifySync.merge(here, list("a", "b", "a"), snap("a", "b"), 5)
        assertSame(here.tracks, r.playlist.tracks)
    }
}
