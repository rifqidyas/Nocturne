package dev.spooteer

import dev.spooteer.data.local.DownloadGroup
import dev.spooteer.data.local.HistoryEntry
import dev.spooteer.data.local.LocalState
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.local.PlayStat
import dev.spooteer.data.local.Taste
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import dev.spooteer.data.ytmusic.Recommender
import dev.spooteer.playback.StreamResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadSectionsTest {
    private fun t(id: String, artist: String = "A") = Track("yt:$id", "Song $id", listOf(artist))

    @Test fun groupsByDownloadedPlaylistInDownloadOrder() {
        val s = LocalState(
            downloaded = linkedMapOf("yt:1" to t("1"), "yt:2" to t("2"), "yt:3" to t("3"), "yt:4" to t("4")),
            downloadGroups = listOf(
                DownloadGroup("ytm:PL1", "Road trip", listOf("yt:1", "yt:2")),
                DownloadGroup("ytm:PL2", "Chill", listOf("yt:3", "yt:4")),
            ),
        )
        val sections = Taste.downloadSections(s, "local:liked", "Liked", "Other")
        assertEquals(listOf("Road trip", "Chill"), sections.map { it.title })
        assertEquals(listOf("yt:1", "yt:2"), sections[0].tracks.map { it.id })
        assertEquals(listOf("yt:3", "yt:4"), sections[1].tracks.map { it.id })
    }

    @Test fun olderDownloadsGoUnderThePlaylistTheyAreIn() {
        val pl = LocalPlaylist("p1", "Gym", "Spotify", listOf(t("2"), t("3")))
        val s = LocalState(
            downloaded = linkedMapOf("yt:1" to t("1"), "yt:2" to t("2"), "yt:3" to t("3"), "yt:9" to t("9")),
            playlists = listOf(pl),
            liked = listOf(t("9")),
        )
        val sections = Taste.downloadSections(s, "local:liked", "Liked", "Other")
        assertEquals(listOf("Other", "Gym", "Liked"), sections.map { it.title })
        assertEquals(listOf("yt:2", "yt:3"), sections[1].tracks.map { it.id })
    }

    @Test fun renamedPlaylistShowsItsCurrentName() {
        val pl = LocalPlaylist("p1", "New name", "Wave", listOf(t("1")))
        val s = LocalState(
            downloaded = linkedMapOf("yt:1" to t("1")),
            playlists = listOf(pl),
            downloadGroups = listOf(DownloadGroup(CollectionRef.LOCAL_PLAYLIST + "p1", "Old name", listOf("yt:1"))),
        )
        assertEquals("New name", Taste.downloadSections(s, "l", "L", "O").single().title)
    }

    @Test fun removedDownloadsAndEmptyGroupsAreHidden() {
        val s = LocalState(
            downloaded = linkedMapOf("yt:2" to t("2")),
            downloadGroups = listOf(DownloadGroup("g1", "Gone", listOf("yt:1")), DownloadGroup("g2", "Kept", listOf("yt:1", "yt:2"))),
        )
        val sections = Taste.downloadSections(s, "l", "L", "O")
        assertEquals(listOf("Kept"), sections.map { it.title })
        assertEquals(listOf("yt:2"), sections.single().tracks.map { it.id })
    }
}

class TasteTest {
    private val now = 1_800_000_000_000L
    private val day = 24 * 60 * 60 * 1000L
    private fun t(id: String, artist: String, artistId: String? = null) = Track("yt:$id", "Song $id", listOf(artist), artistId = artistId)

    @Test fun mostPlayedArtistComesFirst() {
        val s = LocalState(
            plays = mapOf(
                "yt:1" to PlayStat(t("1", "Hindia", "UC1"), 10, now),
                "yt:2" to PlayStat(t("2", "Hindia"), 4, now),
                "yt:3" to PlayStat(t("3", "Nadin"), 3, now),
            ),
            liked = listOf(t("4", "Pamungkas")),
        )
        val p = Taste.profile(s, now)
        assertEquals(listOf("Hindia", "Nadin", "Pamungkas"), p.artists.map { it.name })
        assertEquals("UC1", p.artists.first().artistId)
        assertEquals("yt:1", p.songs.first().id)
        assertTrue(p.isUsable)
        assertEquals(listOf("yt:1", "yt:2", "yt:3"), p.playAgain.map { it.id })
    }

    @Test fun oldPlaysCountLess() {
        val old = PlayStat(t("1", "A"), 4, now - 60 * day)
        val fresh = PlayStat(t("2", "B"), 2, now)
        assertTrue(Taste.weight(fresh, now) > Taste.weight(old, now))
    }

    @Test fun historyIsUsedBeforePlayCountsExist() {
        val s = LocalState(playHistory = listOf(HistoryEntry(t("1", "A"), now), HistoryEntry(t("2", "A"), now), HistoryEntry(t("3", "B"), now)))
        assertTrue(Taste.profile(s, now).isUsable)
        assertFalse(Taste.profile(LocalState(), now).isUsable)
    }

    @Test fun videosDontCountAsTaste() {
        val v = Track("yt:v", "Clip", listOf("A"), video = true)
        assertFalse(Taste.profile(LocalState(liked = listOf(v)), now).songs.any { it.id == "yt:v" })
    }

    @Test fun playCountsAreCappedKeepingTheStrongest() {
        var plays = emptyMap<String, PlayStat>()
        repeat(LocalStore.MAX_PLAYS) { i -> plays = LocalStore.countPlay(plays, t("$i", "A"), now - 90 * day) }
        plays = LocalStore.countPlay(plays, t("new", "B"), now)
        assertEquals(LocalStore.MAX_PLAYS, plays.size)
        assertTrue("yt:new" in plays)
        assertEquals(2, LocalStore.countPlay(plays, t("new", "B"), now)["yt:new"]!!.count)
    }

    @Test fun interleaveGivesEverySourceATurn() {
        assertEquals(listOf(1, 10, 2, 20, 3), Recommender.interleave(listOf(listOf(1, 2, 3), listOf(10, 20))))
    }
}

class FullSpeedRangeTest {
    @Test fun addsRangeOnlyForReadsFromTheStartWithoutOne() {
        assertTrue(StreamResolver.needsRange(0, -1, emptySet()))
        assertFalse(StreamResolver.needsRange(1000, -1, emptySet()))
        assertFalse(StreamResolver.needsRange(0, 5000, emptySet()))
        assertFalse(StreamResolver.needsRange(0, -1, setOf("range")))
    }
}
