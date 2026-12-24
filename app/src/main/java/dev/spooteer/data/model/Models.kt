package dev.spooteer.data.model

import kotlinx.serialization.Serializable

/**
 * Provider-neutral models. IDs are namespaced so every layer knows where an
 * item came from: "sp:<spotifyId>" for Spotify metadata, "yt:<videoId>" for
 * YouTube / YouTube Music.
 */
@Serializable
data class Track(
    val id: String,
    val title: String,
    val artists: List<String>,
    val album: String? = null,
    val artworkUrl: String? = null,
    val durationMs: Long = 0,
    val explicit: Boolean = false,
    val isrc: String? = null,
    /** True for official music videos / clips; false for audio "song" versions. */
    val video: Boolean = false,
    /** YouTube channel of the artist, when known: opens the artist page instantly. */
    val artistUrl: String? = null,
    /** YouTube Music ids (from InnerTube): artist "UC…", album "MPREb_…". */
    val artistId: String? = null,
    val albumId: String? = null,
) {
    val artistLine: String get() = artists.joinToString(", ")
    val isYouTube: Boolean get() = id.startsWith(YT)
    val sourceId: String get() = id.substringAfter(':')

    companion object {
        const val SP = "sp:"
        const val YT = "yt:"

        private val VIDEO_TITLE = Regex(
            """(?i)(official\s+(music\s+)?video|music\s+video|\bm/?v\b|video\s*clip|videoklip|official\s+visuali[sz]er|lyric\s+video|video\s+lirik|\(video\)|\[video]|performance\s+video|live\s+(at|in|session))""",
        )

        /**
         * YouTube has no "is this a song" flag for playlist items. Uploads from
         * auto-generated "- Topic" channels are always songs; otherwise the title
         * usually says when it's a video.
         */
        fun looksLikeVideo(title: String, uploader: String?): Boolean =
            uploader?.endsWith(" - Topic") != true && VIDEO_TITLE.containsMatchIn(title)
    }
}

enum class CollectionType { PLAYLIST, ALBUM, ARTIST, LIKED, DOWNLOADS }

@Serializable
data class CollectionRef(
    val id: String,
    val type: String, // CollectionType name, kept as String for serialization stability
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String? = null,
) {
    val kind: CollectionType get() = CollectionType.valueOf(type)

    companion object {
        /** Playlists stored on the phone (e.g. imported from Spotify). */
        const val LOCAL_PLAYLIST = "local:pl:"
    }
}

/** A playlist that lives on the phone, e.g. imported from Spotify. */
@Serializable
data class LocalPlaylist(
    val id: String,
    val name: String,
    val source: String,
    val tracks: List<Track>,
    val artworkUrl: String? = null,
    /** Who made it on Spotify (shown like Spotify does). */
    val owner: String? = null,
    /** Spotify's share link only gives the first 100 songs: the playlist may have more. */
    val truncated: Boolean = false,
    /** Songs you added in Nocturne to an imported playlist (ids); kept when it is refreshed. */
    val added: List<String> = emptyList(),
    /**
     * Set once you move songs yourself: song ids in the order they were added ("Baru
     * ditambahkan" keeps working). [tracks] is then your own order, also after a refresh.
     */
    val addOrder: List<String>? = null,
) {
    fun ref() = CollectionRef(
        CollectionRef.LOCAL_PLAYLIST + id, CollectionType.PLAYLIST.name, name,
        listOfNotNull(
            "Playlist", owner,
            dev.spooteer.i18n.tr("${tracks.size} lagu", "${tracks.size} songs"),
            if (source == "Wave") null else dev.spooteer.i18n.tr("dari $source", "from $source"),
        ).joinToString(" • "),
        artworkUrl ?: tracks.firstOrNull()?.artworkUrl,
    )
}

data class CollectionDetail(
    val ref: CollectionRef,
    val description: String = "",
    val tracks: List<Track>,
    val related: List<CollectionRef> = emptyList(),
)

/** A Home row: collections (playlists/albums/artists), playable videos, or songs ("quick picks"). */
@Serializable
data class HomeSection(
    val title: String,
    val items: List<CollectionRef>,
    val videos: List<Track> = emptyList(),
    val tracks: List<Track> = emptyList(),
)

/** Home feed + its mood chips (from YouTube Music). */
@Serializable
data class HomeFeed(val sections: List<HomeSection>, val moods: List<Mood>)

@Serializable
data class Mood(val title: String, val params: String?)

/** A song played or a page opened from the search, for "Terakhir dibuka". One of the two is set. */
@Serializable
data class SearchPick(val track: Track? = null, val ref: CollectionRef? = null) {
    val id: String get() = track?.id ?: ref?.id.orEmpty()
}

data class SearchResults(
    val tracks: List<Track> = emptyList(),
    val videos: List<Track> = emptyList(),
    val albums: List<CollectionRef> = emptyList(),
    val playlists: List<CollectionRef> = emptyList(),
    val artists: List<CollectionRef> = emptyList(),
    /** What fits the search best, when YouTube Music says so: a song, or a page to open. */
    val topTrack: Track? = null,
    val topRef: CollectionRef? = null,
) {
    val isEmpty get() = tracks.isEmpty() && videos.isEmpty() && albums.isEmpty() && playlists.isEmpty() && artists.isEmpty()
}

data class LyricLine(val timeMs: Long, val text: String)

data class Lyrics(val synced: List<LyricLine>, val plain: String?) {
    val isSynced: Boolean get() = synced.isNotEmpty()
}
