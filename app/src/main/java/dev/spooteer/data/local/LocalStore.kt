package dev.spooteer.data.local

import android.content.Context
import dev.spooteer.data.log.logName
import dev.spooteer.data.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** [id]: what [AppSettings.palette] is when this one is chosen. */
@Serializable
data class SavedPalette(val name: String, val id: String)

@Serializable
data class AppSettings(
    val highQuality: Boolean = true,
    val streamCacheMb: Int = 256,
    /** ThemeMode name: SYSTEM (follow Android), LIGHT, DARK or MONO. */
    val themeMode: String = "SYSTEM",
    /** Colour palette, separate from the theme: an id from Palettes, or a colour from the wheel ("c:…"). */
    val palette: String = "nocturne",
    /** Colours from the wheel kept under a name. */
    val savedPalettes: List<SavedPalette> = emptyList(),
    /** Add similar songs automatically when the queue runs out. */
    val autoplay: Boolean = true,
    /** Seconds the end of a song and the start of the next one overlap (0 = off, up to 10). */
    val crossfadeSec: Int = 0,
    /** Romanized line (Korean / Japanese romaji / Chinese pinyin) under each lyric line. */
    val romanizeLyrics: Boolean = true,
    /** AppLanguage name: SYSTEM (phone language), EN or ID. */
    val language: String = "SYSTEM",
    /** Lighter animations and image settings for slower phones (on by default for low-RAM phones). */
    val liteMode: Boolean? = null,
    /** Palette from the phone's wallpaper (Android 12+); used instead of [palette]. */
    val dynamicColor: Boolean = false,
    /** Full-screen lyrics hide the clock/battery bar. */
    val hideStatusBarInLyrics: Boolean = true,
    /** Tap a lyric line to jump to that part of the song. */
    val tapLyricsToSeek: Boolean = true,
    /** Play/pause button on the cover in full-screen lyrics. */
    val lyricsCoverPlayPause: Boolean = true,
    /** Swipe the mini player left/right for the next/previous song. */
    val miniPlayerSwipe: Boolean = true,
    /** Your own background picture behind every tab: version stamp of the saved file (0 = none). */
    val customBackground: Long = 0,
    /** How much the background picture is darkened (light theme: lightened) for readability, 0..0.85. */
    val backgroundDim: Float = 0.45f,
)

@Serializable
data class LocalState(
    val settings: AppSettings = AppSettings(),
    val liked: List<Track> = emptyList(),
    val recent: List<Track> = emptyList(),
    /** Track metadata for every downloaded track, keyed by track id. */
    val downloaded: Map<String, Track> = emptyMap(),
    /** trackId -> YouTube videoId, like Spotube's "matched tracks". */
    val matches: Map<String, String> = emptyMap(),
    /** Albums/playlists/artists saved locally (works without any account). */
    val saved: List<dev.spooteer.data.model.CollectionRef> = emptyList(),
    /** Playlists stored on the phone (imported from Spotify). */
    val playlists: List<dev.spooteer.data.model.LocalPlaylist> = emptyList(),
    /** Recent searches, newest first. */
    val searchHistory: List<String> = emptyList(),
    /** Songs played and pages opened from the search on Windows, newest first. */
    val searchPicks: List<dev.spooteer.data.model.SearchPick> = emptyList(),
    /** Matches checked by the strict matcher (or chosen by you). Older matches are re-checked. */
    val verifiedMatches: Set<String> = emptySet(),
    /** Songs YouTube Music doesn't have: shown greyed out, never replaced by another song. */
    val unavailable: Set<String> = emptySet(),
    /** Sources you picked yourself ("Pilih sumber audio"): never re-checked automatically. */
    val manualMatches: Set<String> = emptySet(),
    /** Matcher rules the confirmed matches were made with; older ones are checked again. */
    val matchVersion: Int = 0,
    /** Songs found with "Kenali musik", newest first. */
    val recognized: List<dev.spooteer.data.recognize.RecognizedSong> = emptyList(),
    /** Every play with its time, newest first; entries older than 2 days are dropped. */
    val playHistory: List<HistoryEntry> = emptyList(),
    /** Playlists / albums downloaded with "Unduh semua", in the order they were downloaded. */
    val downloadGroups: List<DownloadGroup> = emptyList(),
    /** Long-term listening taste (not limited to 2 days like the history): drives Home's "Untukmu". */
    val plays: Map<String, PlayStat> = emptyMap(),
    /** Imported playlists as they were on Spotify at the last check, by playlist id. */
    val spotify: Map<String, dev.spooteer.data.spotify.SpotifySnapshot> = emptyMap(),
    /** How each playlist / Liked songs is ordered ("TITLE", "DURATION:desc" …), by collection id. */
    val trackSorts: Map<String, String> = emptyMap(),
)

/**
 * One play. [heard]: it played for 10 seconds (see [HeardTimer]). Until then it is listed on this
 * device only; the account gets it afterwards.
 */
@Serializable
data class HistoryEntry(val track: Track, val playedAt: Long, val heard: Boolean = true)

/** A downloaded playlist or album: its songs are listed under its name in Unduhan. */
@Serializable
data class DownloadGroup(val id: String, val title: String, val trackIds: List<String>)

/** How often and how recently a song was played. */
@Serializable
data class PlayStat(val track: Track, val count: Int, val lastAt: Long)

/**
 * Tiny JSON-file store. Small enough that a database (Room) would only add
 * startup cost and APK size. Writes are debounced onto an IO coroutine.
 */
class LocalStore(context: Context) {
    private val file = File(context.filesDir, "spooteer_state.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Mutex()

    private val _state = MutableStateFlow(load())
    val state: StateFlow<LocalState> = _state.asStateFlow()

    private fun load(): LocalState = runCatching {
        if (file.exists()) json.decodeFromString(LocalState.serializer(), file.readText()) else LocalState()
    }.getOrElse { LocalState() }

    private val writePending = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Coalesced write: a burst of changes (matching a playlist, filling covers,
     * song changes) becomes one file write ~400 ms later instead of one per change.
     * Less CPU and garbage on slower phones, so less jank.
     */
    private fun persist() {
        if (!writePending.compareAndSet(false, true)) return
        scope.launch {
            kotlinx.coroutines.delay(400)
            writePending.set(false)
            writeLock.withLock {
                // Read the latest state inside the lock: parallel writes can't put an
                // older snapshot on disk after a newer one.
                val snapshot = _state.value
                val tmp = File(file.parentFile, file.name + ".tmp")
                // A failed write (storage full, folder gone) must not close the app: the
                // data stays in memory and the next change writes it again.
                runCatching {
                    tmp.writeText(json.encodeToString(LocalState.serializer(), snapshot))
                    replaceFile(tmp, file) // atomic replace, no half-written state on crash
                }.onFailure { System.err.println("Nocturne: saving failed: $it") }
            }
        }
    }

    fun update(block: (LocalState) -> LocalState) {
        _state.update(block)
        persist()
    }

    /**
     * Changes the state only if [block] returns a new one (null = leave it); [block] may run
     * again if the state changed meanwhile. Returns whether it was applied.
     */
    fun tryUpdate(block: (LocalState) -> LocalState?): Boolean {
        while (true) {
            val cur = _state.value
            val next = block(cur) ?: return false
            if (next === cur) return true
            if (_state.compareAndSet(cur, next)) { persist(); return true }
        }
    }

    /** Remember how a list is ordered; [value] null goes back to the list's own order. */
    fun setTrackSort(listId: String, value: String?) = update { s ->
        s.copy(trackSorts = if (value == null) s.trackSorts - listId else s.trackSorts + (listId to value))
    }

    fun isLiked(id: String) = _state.value.liked.any { it.id == id }

    fun toggleLiked(track: Track): Boolean {
        val nowLiked = !isLiked(track.id)
        update { s ->
            s.copy(liked = if (nowLiked) listOf(track) + s.liked else s.liked.filterNot { it.id == track.id })
        }
        return nowLiked
    }

    fun addRecent(track: Track) = update { s ->
        s.copy(recent = (listOf(track) + s.recent.filterNot { it.id == track.id }).take(50))
    }

    fun rememberMatch(trackId: String, videoId: String) = update { s ->
        s.copy(matches = s.matches + (trackId to videoId))
    }

    fun isSaved(id: String) = _state.value.saved.any { it.id == id }

    fun toggleSaved(ref: dev.spooteer.data.model.CollectionRef) = update { s ->
        s.copy(saved = if (s.saved.any { it.id == ref.id }) s.saved.filterNot { it.id == ref.id } else listOf(ref) + s.saved)
    }

    fun forgetMatch(trackId: String) = update { s ->
        s.copy(matches = s.matches - trackId, verifiedMatches = s.verifiedMatches - trackId, unavailable = s.unavailable - trackId)
    }

    fun setVerifiedMatch(trackId: String, videoId: String, manual: Boolean = false) = update { s ->
        s.copy(
            matches = s.matches + (trackId to videoId), verifiedMatches = s.verifiedMatches + trackId,
            unavailable = s.unavailable - trackId,
            manualMatches = if (manual) s.manualMatches + trackId else s.manualMatches - trackId,
        )
    }

    fun markUnavailable(trackId: String) = update { s ->
        if (trackId in s.manualMatches) return@update s // your own choice wins
        s.copy(matches = s.matches - trackId, verifiedMatches = s.verifiedMatches - trackId, unavailable = s.unavailable + trackId)
    }

    /**
     * After the matching rules change: automatic results are checked again (your
     * own choices are kept). Returns true if anything was reset.
     */
    fun upgradeMatchRules(version: Int): Boolean {
        if (_state.value.matchVersion >= version) return false
        // (Version 4 has the rules of 3: what was found then is still right.)
        val sameRules = _state.value.matchVersion == 3 && version == 4
        update { s ->
            s.copy(verifiedMatches = if (sameRules) s.verifiedMatches else s.verifiedMatches.intersect(s.manualMatches), unavailable = emptySet(), matchVersion = version)
        }
        return true
    }

    fun isUnavailable(trackId: String) = trackId in _state.value.unavailable

    /** The YouTube video to play for a Spotify song, only if the strict matcher (or you) confirmed it. */
    fun verifiedMatch(trackId: String): String? = _state.value.let { s -> s.matches[trackId]?.takeIf { trackId in s.verifiedMatches } }

    fun findTrack(id: String): Track? {
        val s = _state.value
        return s.downloaded[id] ?: s.liked.firstOrNull { it.id == id } ?: s.recent.firstOrNull { it.id == id }
            ?: s.playlists.firstNotNullOfOrNull { p -> p.tracks.firstOrNull { it.id == id } }
    }

    /**
     * Adds or replaces (same id) a local playlist, e.g. a re-import from Spotify. Songs you added
     * to it in Nocturne stay, after the imported ones.
     */
    fun savePlaylist(p: dev.spooteer.data.model.LocalPlaylist) = update { s ->
        val old = s.playlists.firstOrNull { it.id == p.id }
        val mine = old?.added.orEmpty().toSet()
        val have = p.tracks.mapTo(HashSet()) { it.id }
        val keep = old?.tracks.orEmpty().filter { it.id in mine && it.id !in have }
        val fresh = if (keep.isEmpty()) p else p.copy(tracks = p.tracks + keep, added = keep.map { it.id })
        // Songs you moved yourself keep their places; new ones from Spotify go at the end.
        val merged = if (old?.addOrder == null) fresh
        else fresh.copy(tracks = PlaylistOrder.keep(old.tracks, fresh.tracks), addOrder = fresh.tracks.map { it.id })
        s.copy(playlists = listOf(merged) + s.playlists.filterNot { it.id == p.id })
    }

    fun deletePlaylist(id: String) = update { s -> s.copy(playlists = s.playlists.filterNot { it.id == id }, spotify = s.spotify - id) }

    // ---- Playlists that follow Spotify ------------------------------------------------

    /** Imported, or "Perbarui dari Spotify": exactly Spotify's songs (plus the ones you added here). */
    fun saveSpotify(p: dev.spooteer.data.model.LocalPlaylist, now: Long = System.currentTimeMillis()) {
        savePlaylist(p)
        update { s -> s.copy(spotify = s.spotify + (p.id to dev.spooteer.data.spotify.SpotifySnapshot(p.tracks.map { it.id }.distinct(), now))) }
    }

    /** Applies what changed on Spotify since the last check; null when the playlist is gone here. */
    fun followSpotify(p: dev.spooteer.data.model.LocalPlaylist, now: Long = System.currentTimeMillis()): dev.spooteer.data.spotify.SpotifySync.Result? {
        var result: dev.spooteer.data.spotify.SpotifySync.Result? = null
        update { s ->
            val r = s.playlists.firstOrNull { it.id == p.id }?.let { dev.spooteer.data.spotify.SpotifySync.merge(it, p, s.spotify[p.id], now) }
            result = r
            if (r == null) s
            else s.copy(playlists = s.playlists.map { if (it.id == p.id && it != r.playlist) r.playlist else it }, spotify = s.spotify + (p.id to r.snapshot))
        }
        return result
    }

    /** Songs that are on Spotify but not here: put back. */
    fun restoreSpotify(playlistId: String) = update { s ->
        val snap = s.spotify[playlistId] ?: return@update s
        s.copy(
            playlists = s.playlists.map { if (it.id == playlistId) dev.spooteer.data.spotify.SpotifySync.restore(it, snap) else it },
            spotify = s.spotify + (playlistId to snap.copy(missing = emptyList())),
        )
    }

    /** They are meant to be missing: not mentioned again. */
    fun dismissSpotifyMissing(playlistId: String) = update { s ->
        s.spotify[playlistId]?.let { s.copy(spotify = s.spotify + (playlistId to it.copy(missing = emptyList()))) } ?: s
    }

    // ---- Your own playlists (no account needed) -------------------------------------

    /** Creates an empty playlist made in Nocturne; returns its id. */
    fun createPlaylist(name: String): String {
        val id = "Nocturne-${System.currentTimeMillis()}"
        update { s -> s.copy(playlists = listOf(dev.spooteer.data.model.LocalPlaylist(id, name.trim(), SOURCE_WAVE, emptyList())) + s.playlists) }
        return id
    }

    /** Adds songs at the end; returns false if all were already in it. */
    fun addToPlaylist(playlistId: String, tracks: List<Track>): Boolean {
        var added = false
        update { s ->
            s.copy(playlists = s.playlists.map { p ->
                if (p.id != playlistId) p
                else {
                    val have = p.tracks.mapTo(HashSet()) { it.id }
                    val new = tracks.filter { it.id !in have }
                    added = new.isNotEmpty()
                    p.copy(
                        tracks = p.tracks + new,
                        added = if (p.source == SOURCE_WAVE) p.added else p.added + new.map { it.id },
                        addOrder = p.addOrder?.plus(new.map { it.id }),
                    )
                }
            })
        }
        return added
    }

    /**
     * Removes the song at [index]. With [trackId], the song that's there must be that one: if the
     * list changed meanwhile (e.g. synced from another device) that song is removed wherever it
     * is now, or nothing if it's gone.
     */
    fun removeFromPlaylist(playlistId: String, index: Int, trackId: String? = null) = update { s ->
        s.copy(playlists = s.playlists.map { p ->
            val at = when {
                p.id != playlistId -> -1
                trackId == null || p.tracks.getOrNull(index)?.id == trackId -> index
                else -> p.tracks.indexOfFirst { it.id == trackId }
            }
            if (at !in p.tracks.indices) p
            else p.copy(
                tracks = p.tracks.filterIndexed { i, _ -> i != at },
                added = p.added - p.tracks[at].id,
                addOrder = p.addOrder?.minus(p.tracks[at].id),
            )
        })
    }

    /**
     * Your own order for a stored playlist: [newOrder] lists the old places (drag and drop).
     * With [ids] (the songs in their new order), nothing moves if the playlist changed meanwhile.
     */
    fun movePlaylistTracks(playlistId: String, newOrder: List<Int>, ids: List<String>? = null) = update { s ->
        s.copy(playlists = s.playlists.map { p ->
            if (p.id != playlistId) p
            else if (ids != null && newOrder.map { p.tracks.getOrNull(it)?.id } != ids) p
            else PlaylistOrder.move(p, newOrder) ?: p
        })
    }

    fun renamePlaylist(playlistId: String, name: String) = update { s ->
        s.copy(playlists = s.playlists.map { if (it.id == playlistId) it.copy(name = name.trim()) else it })
    }

    /** Fills in missing covers (trackId -> url) everywhere the track is stored. */
    fun applyArtwork(art: Map<String, String>) {
        if (art.isEmpty()) return
        fun Track.fill() = if (artworkUrl == null) art[id]?.let { copy(artworkUrl = it) } ?: this else this
        update { s ->
            s.copy(
                playlists = s.playlists.map { p -> p.copy(tracks = p.tracks.map { it.fill() }) },
                liked = s.liked.map { it.fill() },
                recent = s.recent.map { it.fill() },
                downloaded = s.downloaded.mapValues { it.value.fill() },
            )
        }
    }

    // ---- Recognized songs ("Kenali musik") ------------------------------------------

    fun addRecognized(song: dev.spooteer.data.recognize.RecognizedSong) = update { s ->
        s.copy(recognized = (listOf(song) + s.recognized.filterNot { it.title == song.title && it.artist == song.artist }).take(30))
    }

    fun removeRecognized(song: dev.spooteer.data.recognize.RecognizedSong) = update { s -> s.copy(recognized = s.recognized - song) }

    // ---- Play history: kept 2 days -----------------------------------------------------

    /** Records a play; the same song played again within a minute isn't listed twice. */
    fun addHistory(track: Track, now: Long = System.currentTimeMillis()) {
        dev.spooteer.data.log.AppLog.info(dev.spooteer.data.log.LogArea.PLAYBACK, dev.spooteer.i18n.tr("Memutar ", "Playing ") + track.logName)
        update { s ->
            val recent = s.playHistory.firstOrNull()
            val repeat = recent != null && recent.track.id == track.id && now - recent.playedAt < 60_000
            val list = if (repeat) s.playHistory else listOf(HistoryEntry(track, now, heard = false)) + s.playHistory
            s.copy(
                playHistory = list.filter { now - it.playedAt < HISTORY_KEEP_MS }.take(500),
                plays = if (repeat || track.video) s.plays else countPlay(s.plays, track, now),
            )
        }
    }

    /** The song has played long enough to count as listened to. */
    fun markHeard(trackId: String) = update { s ->
        val i = s.playHistory.indexOfFirst { it.track.id == trackId && !it.heard }
        if (i < 0) s else s.copy(playHistory = s.playHistory.toMutableList().also { it[i] = it[i].copy(heard = true) })
    }

    // ---- Downloads grouped by playlist ----------------------------------------------------

    /** "Unduh semua" on a playlist/album: its songs are listed under its name (re-downloads add new songs). */
    fun addDownloadGroup(id: String, title: String, trackIds: List<String>) = update { s ->
        val old = s.downloadGroups.firstOrNull { it.id == id }
        val group = DownloadGroup(id, title, ((old?.trackIds ?: emptyList()) + trackIds).distinct())
        s.copy(downloadGroups = if (old == null) s.downloadGroups + group else s.downloadGroups.map { if (it.id == id) group else it })
    }

    fun clearDownloadGroups() = update { s -> s.copy(downloadGroups = emptyList()) }

    /** The last 2 days (older entries are hidden right away and removed on the next write). */
    fun history(now: Long = System.currentTimeMillis()): List<HistoryEntry> =
        _state.value.playHistory.filter { now - it.playedAt < HISTORY_KEEP_MS }

    fun removeHistory(entry: HistoryEntry) = update { s -> s.copy(playHistory = s.playHistory - entry) }

    fun clearHistory() = update { s -> s.copy(playHistory = emptyList()) }

    // ---- Search history (like YouTube / Spotify: newest first, no duplicates) ----

    fun addSearch(q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        update { s -> s.copy(searchHistory = (listOf(t) + s.searchHistory.filterNot { it.equals(t, ignoreCase = true) }).take(MAX_HISTORY)) }
    }

    fun removeSearch(q: String) = update { s -> s.copy(searchHistory = s.searchHistory - q) }

    fun clearSearches() = update { s -> s.copy(searchHistory = emptyList(), searchPicks = emptyList()) }

    fun addSearchPick(pick: dev.spooteer.data.model.SearchPick) =
        update { s -> s.copy(searchPicks = (listOf(pick) + s.searchPicks.filterNot { it.id == pick.id }).take(MAX_PICKS)) }

    fun removeSearchPick(id: String) = update { s -> s.copy(searchPicks = s.searchPicks.filterNot { it.id == id }) }

    companion object {
        private const val MAX_HISTORY = 30
        private const val MAX_PICKS = 12
        /** Source of playlists you create in Nocturne (vs "Spotify" for imports). */
        const val SOURCE_WAVE = "Wave"
        /** Play history is kept for 2 days. */
        const val HISTORY_KEEP_MS = 2 * 24 * 60 * 60 * 1000L

        /** Songs remembered for the taste profile (the least played / oldest are dropped). */
        const val MAX_PLAYS = 400

        fun countPlay(plays: Map<String, PlayStat>, track: Track, now: Long): Map<String, PlayStat> {
            val old = plays[track.id]
            val next = plays + (track.id to PlayStat(track, (old?.count ?: 0) + 1, now))
            if (next.size <= MAX_PLAYS) return next
            // Keep the songs that still say most about your taste.
            return next.entries.sortedByDescending { Taste.weight(it.value, now) }.take(MAX_PLAYS).associate { it.key to it.value }
        }
    }
}

/**
 * Moves [tmp] over [target] in one step. File.renameTo can't replace an existing file on
 * Windows (the Windows version shares this code), so use NIO's move instead.
 */
fun replaceFile(tmp: File, target: File) {
    java.nio.file.Files.move(
        tmp.toPath(), target.toPath(),
        java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
    )
}
