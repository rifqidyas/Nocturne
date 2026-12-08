package dev.spooteer

import dev.spooteer.data.local.PlaylistOrder
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import dev.spooteer.playback.QueueOrder
import androidx.compose.foundation.lazy.LazyListItemInfo
import dev.spooteer.ui.components.DragOrder
import dev.spooteer.ui.components.QueueEntry
import dev.spooteer.ui.components.queueEntries
import dev.spooteer.ui.components.trackKeys
import dev.spooteer.ui.screens.SortBy
import dev.spooteer.ui.screens.TrackSort
import dev.spooteer.ui.screens.sortTracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReorderTest {
    private fun t(id: String) = Track("yt:$id", id.uppercase(), listOf("A"))
    private fun ids(list: List<Track>) = list.joinToString("") { it.id.removePrefix("yt:") }

    @Test fun shuffleOffMovesPutTheNewOrderAfterTheCurrentSong() {
        // Queue a b [c] d e f, current = c (2); new order after it: f d e.
        val layout = mutableListOf("a", "b", "c", "d", "e", "f")
        QueueOrder.moves(6, 2, listOf(5, 3, 4)).forEach { (from, to) -> layout.add(to, layout.removeAt(from)) }
        assertEquals(listOf("a", "b", "c", "f", "d", "e"), layout)
        assertEquals(emptyList<Pair<Int, Int>>(), QueueOrder.moves(6, 2, listOf(3, 4, 5)))
    }

    @Test fun shuffleOnKeepsWhatWasPlayedAndChangesOnlyWhatComes() {
        // Play order 4 0 [2] 5 1 3: after 2 the user wants 3 5 1.
        val out = QueueOrder.shuffled(listOf(4, 0, 2, 5, 1, 3), current = 2, order = listOf(3, 5, 1))
        assertEquals(listOf(4, 0, 2, 3, 5, 1), out.toList())
    }

    @Test fun anOrderMadeOnAnOlderQueueIsRefused() {
        assertTrue(QueueOrder.fits(listOf(3, 4, 5), listOf(5, 3, 4)))
        assertFalse(QueueOrder.fits(listOf(3, 4, 5, 6), listOf(5, 3, 4)))
        assertFalse(QueueOrder.fits(listOf(3, 4, 5), listOf(5, 3, 7)))
    }

    @Test fun movingSongsKeepsWhenTheyWereAdded() {
        val p = LocalPlaylist("p", "Mine", "Wave", listOf(t("a"), t("b"), t("c")))
        val moved = PlaylistOrder.move(p, listOf(2, 0, 1))!!
        assertEquals("cab", ids(moved.tracks))
        assertEquals(listOf("yt:a", "yt:b", "yt:c"), moved.addOrder)
        // "Baru ditambahkan": oldest first is still a b c, newest first c b a.
        val oldest = sortTracks(moved.tracks, TrackSort(SortBy.ADDED), newestFirst = false, addOrder = moved.addOrder)
        assertEquals("abc", ids(oldest.map { it.value }))
        val newest = sortTracks(moved.tracks, TrackSort(SortBy.ADDED, descending = true), newestFirst = false, addOrder = moved.addOrder)
        assertEquals("cba", ids(newest.map { it.value }))
        // Your order is the custom order.
        assertEquals("cab", ids(sortTracks(moved.tracks, TrackSort(SortBy.CUSTOM), false, moved.addOrder).map { it.value }))
        // A second move keeps the first add order.
        assertEquals(listOf("yt:a", "yt:b", "yt:c"), PlaylistOrder.move(moved, listOf(1, 2, 0))!!.addOrder)
        // An order that doesn't fit the playlist is ignored.
        assertNull(PlaylistOrder.move(p, listOf(0, 1)))
        assertNull(PlaylistOrder.move(p, listOf(0, 1, 1)))
    }

    @Test fun refreshedImportKeepsYourOrderAndAddsNewSongsAtTheEnd() {
        val yours = listOf(t("c"), t("a"), t("b"))
        val fresh = listOf(t("a"), t("b"), t("d"), t("c"))
        assertEquals("cabd", ids(PlaylistOrder.keep(yours, fresh)))
        // Removed on Spotify: gone here too.
        assertEquals("cb", ids(PlaylistOrder.keep(yours, listOf(t("b"), t("c")))))
        // The same song twice counts as two songs.
        assertEquals("aba", ids(PlaylistOrder.keep(listOf(t("a"), t("b")), listOf(t("a"), t("a"), t("b")))))
    }

    @Test fun theOneMovedSongAndItsNewPlace() {
        val before = listOf("a", "b", "c", "d", "e")
        assertEquals("d" to 1, PlaylistOrder.movedOne(before, listOf("a", "d", "b", "c", "e")))
        assertEquals("b" to 3, PlaylistOrder.movedOne(before, listOf("a", "c", "d", "b", "e")))
        assertEquals("a" to 4, PlaylistOrder.movedOne(before, listOf("b", "c", "d", "e", "a")))
        assertNull(PlaylistOrder.movedOne(before, before))
        assertNull(PlaylistOrder.movedOne(before, listOf("b", "a", "c", "e", "d")))
    }

    private fun row(key: String) = object : LazyListItemInfo {
        override val index = 0
        override val key: Any = key
        override val offset = 0
        override val size = 0
    }

    @Test fun removingASongShowsTheNewListAtOnce() {
        val songs = listOf(t("a"), t("b"), t("c"))
        val keys = trackKeys(songs)
        val before = songs.withIndex().toList()
        val order = DragOrder(before)
        order.move(row(keys[0]), row(keys[2]), keyOf = { keys[it.index] })
        assertEquals("bca", ids(order.items.map { it.value }))
        // Same list: your order stays until the store has saved it.
        order.source = before
        assertEquals("bca", ids(order.items.map { it.value }))
        // "c" removed: the old order (with c's row) must not be shown, not even for one frame.
        val after = listOf(t("a"), t("b")).withIndex().toList()
        order.source = after
        assertEquals(after, order.items)
        // A save that failed puts the list back.
        order.move(row(keys[0]), row(keys[1]), keyOf = { keys[it.index] })
        assertEquals("ba", ids(order.items.map { it.value }))
        order.reset()
        assertEquals(after, order.items)
    }

    @Test fun rowKeysStayWithTheSong() {
        val songs = listOf(t("a"), t("b"), t("a"))
        assertEquals(listOf("t:yt:a#1", "t:yt:b#1", "t:yt:a#2"), trackKeys(songs))
        assertEquals(listOf(QueueEntry(2, "q:yt:a#1"), QueueEntry(0, "q:yt:a#2"), QueueEntry(1, "q:yt:b#1")), queueEntries(listOf(2, 0, 1), songs))
        // After a move the places after the current song are the same numbers, but the list is new.
        assertTrue(queueEntries(listOf(1, 2), listOf(t("x"), t("a"), t("b"))) != queueEntries(listOf(1, 2), listOf(t("x"), t("b"), t("a"))))
    }
}
