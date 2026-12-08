package dev.spooteer.ui.screens

import androidx.compose.runtime.Immutable
import dev.spooteer.data.model.Track
import dev.spooteer.i18n.tr
import java.text.Collator

/** What a song list can be ordered by (like Spotify's "Urutkan"). */
enum class SortBy { CUSTOM, TITLE, ARTIST, ADDED, DURATION }

/**
 * How a playlist / Liked songs is shown. Remembered per list in [dev.spooteer.data.local.LocalState.trackSorts]
 * as "TITLE" or "TITLE:desc".
 */
@Immutable
data class TrackSort(val by: SortBy, val descending: Boolean = false) {
    fun encode() = if (descending) "${by.name}:desc" else by.name

    /** "Judul · A–Z", "Baru ditambahkan" … for the sort button. */
    val label: String
        get() = if (by == SortBy.CUSTOM) by.title else "${by.title} · ${directionLabel()}"

    fun directionLabel(): String = when (by) {
        SortBy.CUSTOM -> ""
        SortBy.TITLE, SortBy.ARTIST -> if (descending) "Z–A" else "A–Z"
        SortBy.ADDED -> if (descending) tr("Terbaru", "Newest") else tr("Terlama", "Oldest")
        SortBy.DURATION -> if (descending) tr("Terpanjang", "Longest") else tr("Terpendek", "Shortest")
    }

    /**
     * Picking an option: a new one starts in its natural direction (A–Z, newest, shortest);
     * picking the one already chosen turns it around, like on Spotify.
     */
    fun pick(option: SortBy): TrackSort = when {
        option == SortBy.CUSTOM -> TrackSort(SortBy.CUSTOM)
        option == by -> copy(descending = !descending)
        else -> TrackSort(option, descending = option == SortBy.ADDED)
    }

    companion object {
        fun decode(s: String?, fallback: TrackSort): TrackSort {
            if (s.isNullOrBlank()) return fallback
            val by = runCatching { SortBy.valueOf(s.substringBefore(':')) }.getOrNull() ?: return fallback
            return TrackSort(by, s.endsWith(":desc"))
        }
    }
}

val SortBy.title: String
    get() = when (this) {
        SortBy.CUSTOM -> tr("Urutan kustom", "Custom order")
        SortBy.TITLE -> tr("Judul", "Title")
        SortBy.ARTIST -> tr("Artis", "Artist")
        SortBy.ADDED -> tr("Baru ditambahkan", "Recently added")
        SortBy.DURATION -> tr("Durasi", "Duration")
    }

/**
 * Which orders a list offers. Liked songs have no order of their own (newest first, like Spotify);
 * a playlist from YouTube Music doesn't say when songs were added.
 */
data class SortChoices(val options: List<SortBy>, val default: TrackSort) {
    companion object {
        val Liked = SortChoices(listOf(SortBy.ADDED, SortBy.TITLE, SortBy.ARTIST, SortBy.DURATION), TrackSort(SortBy.ADDED, descending = true))
        val LocalPlaylist = SortChoices(SortBy.entries.toList(), TrackSort(SortBy.CUSTOM))
        val RemotePlaylist = SortChoices(listOf(SortBy.CUSTOM, SortBy.TITLE, SortBy.ARTIST, SortBy.DURATION), TrackSort(SortBy.CUSTOM))
    }
}

/**
 * [tracks] in the chosen order, each with its place in the stored list (removing a song
 * from a playlist needs that place). [newestFirst]: the stored list starts with the newest
 * song (Liked); playlists add new songs at the end.
 * Letters are compared the way people read them: case and accents don't matter.
 * Songs without a known length go last.
 */
fun sortTracks(tracks: List<Track>, sort: TrackSort, newestFirst: Boolean, addOrder: List<String>? = null): List<IndexedValue<Track>> {
    val indexed = tracks.withIndex().toList()
    if (sort.by == SortBy.CUSTOM) return indexed
    val words = Collator.getInstance().apply { strength = Collator.PRIMARY }
    val text = Comparator<String> { a, b -> words.compare(a.trim(), b.trim()) }
    val byPlace = compareBy<IndexedValue<Track>> { it.index }
    val cmp: Comparator<IndexedValue<Track>> = when (sort.by) {
        SortBy.TITLE -> compareBy(text) { it: IndexedValue<Track> -> it.value.title }
            .thenBy(text) { it.value.artistLine }
            .let { if (sort.descending) it.reversed() else it }
            .then(byPlace)
        // Same artist: their songs stay together album by album, in the list's own order.
        SortBy.ARTIST -> compareBy(text) { it: IndexedValue<Track> -> it.value.artistLine }
            .let { if (sort.descending) it.reversed() else it }
            .thenBy(text) { it.value.album.orEmpty() }
            .then(byPlace)
        SortBy.ADDED -> {
            // Oldest first = the order songs were added in (kept apart once you moved songs yourself).
            val added = addedRanks(tracks, addOrder)
            val oldestFirst = when {
                added != null -> compareBy<IndexedValue<Track>> { added[it.index] }.then(byPlace)
                newestFirst -> compareByDescending { it.index }
                else -> byPlace
            }
            if (sort.descending) oldestFirst.reversed() else oldestFirst
        }
        SortBy.DURATION -> compareBy<IndexedValue<Track>> { it.value.durationMs <= 0 } // unknown length last
            .then(compareBy<IndexedValue<Track>> { it.value.durationMs }.let { if (sort.descending) it.reversed() else it })
            .then(byPlace)
        SortBy.CUSTOM -> byPlace
    }
    return indexed.sortedWith(cmp)
}

/** For each song in [tracks], when it was added (its place in [addOrder]); repeated songs count apart. */
private fun addedRanks(tracks: List<Track>, addOrder: List<String>?): IntArray? {
    if (addOrder == null) return null
    val places = HashMap<String, ArrayDeque<Int>>()
    addOrder.forEachIndexed { i, id -> places.getOrPut(id) { ArrayDeque() }.addLast(i) }
    return IntArray(tracks.size) { i -> places[tracks[i].id]?.removeFirstOrNull() ?: (addOrder.size + i) }
}
