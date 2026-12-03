package dev.spooteer

import dev.spooteer.data.model.Track
import dev.spooteer.ui.screens.SortBy
import dev.spooteer.ui.screens.TrackSort
import dev.spooteer.ui.screens.sortTracks
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackSortTest {
    private fun t(id: String, title: String, artist: String, ms: Long, album: String? = null) =
        Track("yt:$id", title, listOf(artist), album = album, durationMs = ms)

    // Stored order of a playlist: oldest added first.
    private val list = listOf(
        t("a", "zebra", "Ólafur", 200_000),
        t("b", "Apple", "beta", 0),
        t("c", "éclair", "Alpha", 100_000),
        t("d", "banana", "beta", 300_000),
    )

    private fun ids(sort: TrackSort, newestFirst: Boolean = false) =
        sortTracks(list, sort, newestFirst).joinToString("") { it.value.id.removePrefix("yt:") }

    @Test fun customKeepsStoredOrder() = assertEquals("abcd", ids(TrackSort(SortBy.CUSTOM)))

    @Test fun titleIgnoresCaseAndAccents() {
        assertEquals("bdca", ids(TrackSort(SortBy.TITLE)))
        assertEquals("acdb", ids(TrackSort(SortBy.TITLE, descending = true)))
    }

    @Test fun artistKeepsSameArtistInListOrder() {
        // Alpha, beta (b then d, as stored), Ólafur
        assertEquals("cbda", ids(TrackSort(SortBy.ARTIST)))
        assertEquals("abdc", ids(TrackSort(SortBy.ARTIST, descending = true)))
    }

    @Test fun recentlyAdded() {
        assertEquals("dcba", ids(TrackSort(SortBy.ADDED, descending = true)))
        // Liked songs are stored newest first.
        assertEquals("abcd", ids(TrackSort(SortBy.ADDED, descending = true), newestFirst = true))
    }

    @Test fun durationPutsUnknownLast() {
        assertEquals("cadb", ids(TrackSort(SortBy.DURATION)))
        assertEquals("dacb", ids(TrackSort(SortBy.DURATION, descending = true)))
    }

    @Test fun keepsStoredPlaceForRemoving() {
        val sorted = sortTracks(list, TrackSort(SortBy.TITLE), newestFirst = false)
        assertEquals(listOf(1, 3, 2, 0), sorted.map { it.index })
    }

    @Test fun pickTogglesAndDecodes() {
        val s = TrackSort(SortBy.CUSTOM).pick(SortBy.TITLE)
        assertEquals(TrackSort(SortBy.TITLE), s)
        assertEquals(TrackSort(SortBy.TITLE, true), s.pick(SortBy.TITLE))
        assertEquals(TrackSort(SortBy.ADDED, true), s.pick(SortBy.ADDED))
        assertEquals(TrackSort(SortBy.DURATION, true), TrackSort.decode("DURATION:desc", TrackSort(SortBy.CUSTOM)))
        assertEquals(TrackSort(SortBy.CUSTOM), TrackSort.decode("nonsense", TrackSort(SortBy.CUSTOM)))
    }
}
