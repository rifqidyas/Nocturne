package dev.spooteer.data.spotify

import dev.spooteer.data.local.PlaylistOrder
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import kotlinx.serialization.Serializable

/**
 * What an imported playlist looked like on Spotify when Nocturne last checked. Kept on this
 * device only (the songs themselves are synced with the account).
 */
@Serializable
data class SpotifySnapshot(
    /** The songs, in Spotify's order. */
    val ids: List<String>,
    val checkedAt: Long,
    /** On Spotify but not here, and nobody knows why: offered to be put back, never added unasked. */
    val missing: List<Track> = emptyList(),
)

/**
 * Keeps an imported playlist like the one on Spotify. Three lists are compared: Spotify now,
 * Spotify at the last check, and the playlist here. So a song added or removed on Spotify
 * changes here too, while a song you removed here stays away and one you added here stays.
 */
object SpotifySync {
    /** Opening a playlist checks Spotify at most this often. */
    const val CHECK_EVERY_MS = 60 * 60_000L

    data class Result(val playlist: LocalPlaylist, val snapshot: SpotifySnapshot, val added: Int, val removed: Int)

    fun merge(local: LocalPlaylist, spotify: LocalPlaylist, last: SpotifySnapshot?, now: Long): Result {
        val there = spotify.tracks.distinctBy { it.id }
        val thereIds = there.mapTo(LinkedHashSet()) { it.id }
        val hereIds = local.tracks.mapTo(HashSet()) { it.id }
        val mine = local.added.toSet()
        // First check of a playlist imported before 2.0.0: songs missing here may have been removed
        // on purpose, so they count as known and are only offered.
        val before = last?.ids?.toSet() ?: (local.tracks.map { it.id }.filter { it !in mine } + thereIds).toSet()

        val added = thereIds.filterTo(HashSet()) { it !in before && it !in hereIds }
        // Spotify's link shows the first 100 songs: one pushed out of view isn't gone. Nor is
        // half the playlist when Spotify answers with only a part of it.
        val partial = spotify.truncated || local.truncated || thereIds.size * 2 < before.size
        val gone = if (partial) emptySet() else before.filterTo(HashSet()) { it !in thereIds && it in hereIds && it !in mine }

        val known = local.tracks.associateBy { it.id }
        val keep = (hereIds - gone) + added
        val list = there.filter { it.id in keep }.map { known[it.id] ?: it } + local.tracks.filter { it.id in keep && it.id !in thereIds }
        val tracks = when {
            local.addOrder != null -> PlaylistOrder.keep(local.tracks.filter { it.id !in gone }, list) // your own order
            list.map { it.id } == local.tracks.map { it.id }.distinct() -> local.tracks
            else -> list
        }
        val missing = if (last == null) there.filter { it.id !in hereIds } else last.missing.filter { it.id in thereIds && it.id !in keep }
        return Result(
            local.copy(
                name = spotify.name, owner = spotify.owner ?: local.owner, artworkUrl = spotify.artworkUrl ?: local.artworkUrl, truncated = spotify.truncated,
                tracks = tracks,
                addOrder = local.addOrder?.let { o -> o.filter { it !in gone } + list.map { it.id }.filter { it in added } },
            ),
            SpotifySnapshot(thereIds.toList(), now, missing), added.size, gone.size,
        )
    }

    /** Puts the [SpotifySnapshot.missing] songs back, where Spotify has them (at the end when the order is yours). */
    fun restore(local: LocalPlaylist, snapshot: SpotifySnapshot): LocalPlaylist {
        val have = local.tracks.mapTo(HashSet()) { it.id }
        val back = snapshot.missing.filter { it.id !in have }
        if (back.isEmpty()) return local
        val order = local.addOrder
        if (order != null) return local.copy(tracks = local.tracks + back, addOrder = order + back.map { it.id })
        val place = snapshot.ids.withIndex().associate { it.value to it.index }
        val (theirs, others) = (local.tracks + back).partition { it.id in place }
        return local.copy(tracks = theirs.sortedBy { place.getValue(it.id) } + others)
    }
}
