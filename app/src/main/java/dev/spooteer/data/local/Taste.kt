package dev.spooteer.data.local

import dev.spooteer.data.curation.KnownSongs
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.Track

/** An artist you listen to, with how much (score) and a song of theirs to start a radio from. */
data class ArtistTaste(val name: String, val artistId: String?, val score: Double, val songs: List<Track>)

/**
 * What you listen to, computed on this device from plays, likes, playlists and downloads. Signed
 * in, those already hold what you did on your other devices (LibrarySync), so the taste is yours,
 * not this device's.
 */
data class TasteProfile(
    /** Your songs, most listened first. A song you have from Spotify and from YouTube Music is one song. */
    val songs: List<Track>,
    val artists: List<ArtistTaste>,
    /** Songs you already know (played, liked, in your playlists, downloaded), whichever version. */
    val known: KnownSongs,
    /** Most played songs (played at least twice), for "Putar lagi". */
    val playAgain: List<Track>,
    /** Played in the last 2 days on any of your devices, newest first. */
    val lately: List<Track>,
    /** Played a lot once, but not in the last weeks. */
    val missed: List<Track>,
) {
    /** Enough to recommend from: a few songs you actually chose. */
    val isUsable: Boolean get() = songs.size >= 3 && artists.isNotEmpty()

    /** The gist of it: recommendations made for a much different one are out of date ([Taste.moved]). */
    val gist: List<String> get() = artists.take(8).map { it.name.lowercase() } + songs.take(12).map { KnownSongs.nameKey(it) ?: it.id }
}

object Taste {
    /** A play counts half as much after this long: your taste today matters most. */
    private const val HALF_LIFE_MS = 21L * 24 * 60 * 60 * 1000
    /** "Lama tidak kamu putar": not played for this long. */
    private const val MISSED_MS = 21L * 24 * 60 * 60 * 1000

    fun weight(stat: PlayStat, now: Long): Double =
        stat.count * Math.pow(0.5, (now - stat.lastAt).coerceAtLeast(0).toDouble() / HALF_LIFE_MS)

    fun profile(s: LocalState, now: Long = System.currentTimeMillis()): TasteProfile {
        val score = HashMap<String, Double>()
        val tracks = HashMap<String, Track>()
        fun same(t: Track) = KnownSongs.nameKey(t) ?: t.id
        fun add(t: Track, w: Double) {
            if (t.video || t.artists.isEmpty() || t.title.isBlank()) return
            val key = same(t)
            score[key] = (score[key] ?: 0.0) + w
            // The YouTube Music version of a song can start a radio right away.
            val old = tracks[key]
            if (old == null || (!old.isYouTube && t.isYouTube)) tracks[key] = t
        }
        s.plays.values.forEach { add(it.track, 3.0 * weight(it, now)) }
        // Before play counts existed (first start after the update): the last 2 days of history.
        if (s.plays.isEmpty()) s.playHistory.forEach { add(it.track, 3.0) }
        recentSongs(s).take(50).forEachIndexed { i, t -> add(t, 1.0 - i / 60.0) }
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
            artistScore[key] = (artistScore[key] ?: 0.0) + score.getValue(same(t))
        }
        val artists = byArtist.map { (key, list) ->
            ArtistTaste(list.first().artists.first().trim(), list.firstNotNullOfOrNull { it.artistId }, artistScore.getValue(key), list)
        }.sortedByDescending { it.score }
        val played = s.plays.values.filter { !it.track.video }
        val playAgain = played.filter { it.count >= 2 }
            .sortedByDescending { weight(it, now) }.map { it.track }.distinctBy(::same)
        val lately = s.playHistory.filter { now - it.playedAt < LocalStore.HISTORY_KEEP_MS && !it.track.video }
            .sortedByDescending { it.playedAt }.map { it.track }.distinctBy(::same)
        val missed = played.filter { it.count >= 3 && now - it.lastAt > MISSED_MS }
            .sortedByDescending { it.count }.map { it.track }.distinctBy(::same)
        val everything = s.plays.values.map { it.track } + s.recent + s.playHistory.map { it.track } + s.liked + s.downloaded.values + s.playlists.flatMap { it.tracks }
        return TasteProfile(songs, artists, KnownSongs.of(everything, s.matches), playAgain, lately, missed)
    }

    /** "Baru saja diputar": the last 2 days from all your devices, then what this one played before that. */
    fun recentSongs(s: LocalState): List<Track> =
        (s.playHistory.sortedByDescending { it.playedAt }.map { it.track } + s.recent).filterNot { it.video }.distinctBy { it.id }

    /** The taste [now] is another one than [before]: less than 60% of it is still there. */
    fun moved(before: List<String>, now: List<String>): Boolean =
        now.isNotEmpty() && now.count { it in before } < 0.6 * maxOf(now.size, before.size)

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
