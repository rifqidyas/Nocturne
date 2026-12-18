package dev.spooteer.data.local

import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track

/** Moving songs inside a playlist stored here (made in Nocturne or imported from Spotify). */
object PlaylistOrder {
    /**
     * [p] with its songs in [newOrder] (each old place once). The first move remembers the
     * order songs were added in, so "Baru ditambahkan" still sorts by that. Null if [newOrder]
     * doesn't fit the playlist (it changed meanwhile).
     */
    fun move(p: LocalPlaylist, newOrder: List<Int>): LocalPlaylist? {
        if (newOrder.size != p.tracks.size || newOrder.sorted() != p.tracks.indices.toList()) return null
        if (newOrder == p.tracks.indices.toList()) return p
        return p.copy(tracks = newOrder.map { p.tracks[it] }, addOrder = p.addOrder ?: p.tracks.map { it.id })
    }

    /**
     * A refreshed import in your order: songs still in it stay where you put them (with the
     * fresh details), new ones go at the end in [fresh]'s order. Repeated songs count apart.
     */
    fun keep(yours: List<Track>, fresh: List<Track>): List<Track> {
        val left = fresh.groupingBy { it.id }.eachCount().toMutableMap()
        val latest = fresh.associateBy { it.id }
        fun take(id: String): Boolean {
            val n = left[id] ?: 0
            if (n <= 0) return false
            left[id] = n - 1
            return true
        }
        val kept = yours.mapNotNull { t -> if (take(t.id)) latest[t.id] else null }
        return kept + fresh.filter { take(it.id) }
    }
}
