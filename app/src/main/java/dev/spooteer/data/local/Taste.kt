package dev.spooteer.data.local

import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.Track

/** An artist you listen to, with how much (score) and a song of theirs to start a radio from. */
data class ArtistTaste(val name: String, val artistId: String?, val score: Double, val songs: List<Track>)

/** What you listen to, computed on the phone from plays, likes, playlists and downloads. */
data class TasteProfile(
    /** Your songs, most listened first. */
    val songs: List<Track>,
    val artists: List<ArtistTaste>,
    /** Songs you already know (played, liked, in your playlists, downloaded). */
    val known: Set<String>,
    /** Most played songs (played at least twice), for "Putar lagi". */
    val playAgain: List<Track>,
) {
    /** Enough to recommend from: a few songs you actually chose. */
    val isUsable: Boolean get() = songs.size >= 3 && artists.isNotEmpty()
}

object Taste {
    /** A play counts half as much after this long: your taste today matters most. */
    private const val HALF_LIFE_MS = 21L * 24 * 60 * 60 * 1000

    fun weight(stat: PlayStat, now: Long): Double =
        stat.count * Math.pow(0.5, (now - stat.lastAt).coerceAtLeast(0).toDouble() / HALF_LIFE_MS)

    fun profile(s: LocalState, now: Long = System.currentTimeMillis()): TasteProfile {
        val score = HashMap<String, Double>()
        val tracks = HashMap<String, Track>()
        fun add(t: Track, w: Double) {
            if (t.video || t.artists.isEmpty() || t.title.isBlank()) return
            score[t.id] = (score[t.id] ?: 0.0) + w
            tracks.putIfAbsent(t.id, t)
        }
        s.plays.values.forEach { add(it.track, 3.0 * weight(it, now)) }
        // Before play counts existed (first start after the update): the last 2 days of history.
        if (s.plays.isEmpty()) s.playHistory.forEach { add(it.track, 3.0) }
        s.recent.forEachIndexed { i, t -> add(t, 1.0 - i / 60.0) }
        s.liked.forEachIndexed { i, t -> add(t, 2.0 - i / (s.liked.size + 20.0)) }
        s.downloaded.values.forEach { add(it, 0.6) }
        s.playlists.forEach { p -> p.tracks.forEach { add(it, 0.4) } }

        val songs = score.entries.sortedByDescending { it.value }.map { tracks.getValue(it.key) }
        // Artists by the sum of their songs (main artist only: features don't count as taste).
        val byArtist = LinkedHashMap<String, MutableList<Track>>()
        val artistScore = HashMap<String, Double>()
        for (t in songs) {
            val key = t.artists.first().trim().lowercase()
            if (key.isEmpty()) continue
            byArtist.getOrPut(key) { mutableListOf() } += t
            artistScore[key] = (artistScore[key] ?: 0.0) + score.getValue(t.id)
        }
        val artists = byArtist.map { (key, list) ->
            ArtistTaste(list.first().artists.first().trim(), list.firstNotNullOfOrNull { it.artistId }, artistScore.getValue(key), list)
        }.sortedByDescending { it.score }
        val playAgain = s.plays.values.filter { it.count >= 2 && !it.track.video }
            .sortedByDescending { weight(it, now) }.map { it.track }
        return TasteProfile(songs, artists, score.keys, playAgain)
    }

    /** One list in Unduhan: a downloaded playlist/album, or the single songs. */
    data class DownloadSection(val id: String, val title: String, val tracks: List<Track>)

    /**
     * Unduhan split by playlist, in the order they were downloaded: songs from "Unduh
     * semua" under that playlist's name; older or single downloads under the playlist
     * on the phone they're in, else Liked, else [otherTitle].
     */
    fun downloadSections(s: LocalState, likedId: String, likedTitle: String, otherTitle: String): List<DownloadSection> {
        val order = HashMap<String, Int>().apply { s.downloaded.keys.forEachIndexed { i, id -> put(id, i) } }
        val sections = LinkedHashMap<String, Pair<String, MutableList<Track>>>()
        fun title(id: String, fallback: String) =
            s.playlists.firstOrNull { CollectionRef.LOCAL_PLAYLIST + it.id == id }?.name ?: fallback
        for (g in s.downloadGroups) {
            val ts = g.trackIds.mapNotNull { s.downloaded[it] }
            if (ts.isNotEmpty()) sections.getOrPut(g.id) { title(g.id, g.title) to mutableListOf() }.second += ts
        }
        val placed = sections.values.flatMapTo(HashSet()) { (_, ts) -> ts.map { it.id } }
        for (t in s.downloaded.values) {
            if (t.id in placed) continue
            val p = s.playlists.firstOrNull { p -> p.tracks.any { it.id == t.id } }
            val (id, name) = when {
                p != null -> (CollectionRef.LOCAL_PLAYLIST + p.id) to p.name
                s.liked.any { it.id == t.id } -> likedId to likedTitle
                else -> OTHER to otherTitle
            }
            sections.getOrPut(id) { name to mutableListOf() }.second += t
        }
        return sections.map { (id, v) -> DownloadSection(id, v.first, v.second.distinctBy { it.id }) }
            // The list downloaded first comes first.
            .sortedBy { sec -> sec.tracks.minOf { order[it.id] ?: Int.MAX_VALUE } }
    }

    const val OTHER = "local:downloads:other"
}
