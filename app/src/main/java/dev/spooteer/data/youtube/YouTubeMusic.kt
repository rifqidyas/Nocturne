package dev.spooteer.data.youtube

import dev.spooteer.i18n.tr

import dev.spooteer.data.model.CollectionDetail
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.model.HomeSection
import dev.spooteer.data.model.SearchResults
import dev.spooteer.data.model.Track
import dev.spooteer.data.source.AudioProvider
import dev.spooteer.data.source.MetadataProvider
import dev.spooteer.data.source.ResolvedStream
import dev.spooteer.data.source.Trouble
import dev.spooteer.data.source.YouTubePause
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory as F
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import kotlin.math.abs

private val yt get() = ServiceList.YouTube

private fun List<Image>.best(): String? =
    (maxByOrNull { it.height }?.url ?: firstOrNull()?.url)?.let(::upscaleArtwork)

/**
 * YouTube Music returns tiny thumbnails (often 60-120 px) that look blurry on
 * the big Now Playing artwork. Google image URLs encode the size, so ask for 544 px.
 */
internal fun upscaleArtwork(url: String): String = when {
    url.contains("googleusercontent.com") || url.contains("ggpht.com") ->
        url.replace(Regex("=w\\d+-h\\d+[^&]*$"), "=w544-h544-l90-rj")
            .replace(Regex("=s\\d+[^&]*$"), "=s544")
    url.contains("i.ytimg.com") ->
        url.replace(Regex("/(default|mqdefault|hqdefault|sddefault)\\.jpg"), "/hqdefault.jpg")
    else -> url
}

internal fun videoId(url: String): String = runCatching { yt.streamLHFactory.getId(url) }.getOrDefault(url)

/** [forceVideo]: null = guess from title/uploader, true/false = known from the search filter. */
private fun StreamInfoItem.toTrack(forceVideo: Boolean? = null): Track {
    val uploader = uploaderName.orEmpty()
    return Track(
        id = Track.YT + videoId(url),
        title = name,
        artists = listOf(uploader.removeSuffix(" - Topic")),
        artworkUrl = thumbnails.best(),
        durationMs = duration.coerceAtLeast(0) * 1000,
        video = forceVideo ?: Track.looksLikeVideo(name, uploader),
        artistUrl = uploaderUrl?.takeIf { it.isNotBlank() },
    )
}

private fun normalize(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

private fun PlaylistInfoItem.toRef(type: CollectionType) =
    CollectionRef(Track.YT + url, type.name, name, uploaderName.orEmpty(), thumbnails.best())

private fun ChannelInfoItem.toRef() = CollectionRef(Track.YT + url, CollectionType.ARTIST.name, name, tr("Artis", "Artist"), thumbnails.best())

private suspend fun searchItems(query: String, filter: String): List<InfoItem> = withContext(Dispatchers.IO) {
    val ex = yt.getSearchExtractor(query, listOf(filter), "")
    ex.fetchPage()
    ex.initialPage.items
}

/** Metadata from YouTube Music: works with no account at all. */
class YouTubeMusicMetadataProvider : MetadataProvider {
    override val name = "YouTube Music"
    override val requiresLogin = false

    @Volatile private var homeCache: Pair<Long, List<HomeSection>>? = null

    override suspend fun home(): List<HomeSection> {
        homeCache?.let { (at, data) -> if (System.currentTimeMillis() - at < 30 * 60_000) return data }
        val sections = coroutineScope {
            val playlists = HOME_QUERIES.map { (title, q) ->
                async {
                    runCatching {
                        HomeSection(title, searchItems(q, F.MUSIC_PLAYLISTS).filterIsInstance<PlaylistInfoItem>()
                            .take(8).map { it.toRef(CollectionType.PLAYLIST) })
                    }.getOrNull()
                }
            }
            val videos = async {
                runCatching {
                    HomeSection("Video musik", emptyList(),
                        searchItems(VIDEO_QUERY, F.MUSIC_VIDEOS).filterIsInstance<StreamInfoItem>().take(8).map { it.toTrack(forceVideo = true) })
                }.getOrNull()
            }
            val list = playlists.awaitAll().filterNotNull().filter { it.items.isNotEmpty() }.toMutableList()
            // Videos go second: separated from the song playlists, as the user asked.
            videos.await()?.takeIf { it.videos.isNotEmpty() }?.let { list.add(minOf(1, list.size), it) }
            list
        }
        if (sections.isNotEmpty()) homeCache = System.currentTimeMillis() to sections
        return sections
    }

    /** Playlists for a mood chip on Home ("Santai", "Fokus", ...). Cached per mood for 30 min. */
    private val moodCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<CollectionRef>>>()

    suspend fun moodPlaylists(mood: String): List<CollectionRef> {
        moodCache[mood]?.let { (at, data) -> if (System.currentTimeMillis() - at < 30 * 60_000) return data }
        val query = MOODS[mood] ?: "playlist $mood"
        val data = searchItems(query, F.MUSIC_PLAYLISTS).filterIsInstance<PlaylistInfoItem>()
            .take(16).map { it.toRef(CollectionType.PLAYLIST) }
        if (data.isNotEmpty()) moodCache[mood] = System.currentTimeMillis() to data
        return data
    }

    /**
     * Songs similar to [seedVideoId] for Autoplay: YouTube Music's radio mix for the
     * song first, then YouTube's related list, then more songs by the same artist.
     * Only songs (no official videos), no duplicates, nothing from [exclude].
     */
    suspend fun similarSongs(seedVideoId: String, artist: String?, exclude: Set<String>, limit: Int = 25): List<Track> =
        withContext(Dispatchers.IO) {
            val out = LinkedHashMap<String, Track>()
            fun take(items: List<InfoItem>) {
                items.filterIsInstance<StreamInfoItem>().forEach { item ->
                    if (out.size >= limit) return
                    val t = item.toTrack()
                    val longMix = item.duration > 12 * 60 // compilations / full albums
                    if (!t.video && !longMix && t.id != Track.YT + seedVideoId && t.id !in exclude) out.putIfAbsent(t.id, t.copy(video = false))
                }
            }
            // 1) YouTube Music radio ("RDAMVM"), 2) classic YouTube mix ("RD")
            for (list in listOf("RDAMVM$seedVideoId", "RD$seedVideoId")) {
                if (out.size >= limit) break
                runCatching { take(PlaylistInfo.getInfo(yt, "https://www.youtube.com/watch?v=$seedVideoId&list=$list").relatedItems) }
            }
            // 3) Related list of the song itself
            if (out.size < limit) runCatching { take(StreamInfo.getInfo(yt, "https://www.youtube.com/watch?v=$seedVideoId").relatedItems) }
            // 4) More songs by the same artist
            if (out.size < limit && !artist.isNullOrBlank()) runCatching { take(searchItems(artist, F.MUSIC_SONGS)) }
            out.values.toList()
        }

    /** Artist page for a track: its channel if known, otherwise the best name match. */
    suspend fun findArtist(track: Track): CollectionRef? = withContext(Dispatchers.IO) {
        val name = track.artists.firstOrNull()?.takeIf { it.isNotBlank() } ?: return@withContext null
        val found = searchItems(name, F.MUSIC_ARTISTS).filterIsInstance<ChannelInfoItem>()
        val best = found.firstOrNull { normalize(it.name) == normalize(name) } ?: found.firstOrNull()
        best?.toRef() ?: track.artistUrl?.let { CollectionRef(Track.YT + it, CollectionType.ARTIST.name, name, tr("Artis", "Artist")) }
    }

    /**
     * Album of a track. YouTube doesn't attach album IDs to songs, so search albums
     * and keep the first one that really contains the song (checks up to 3).
     */
    suspend fun findAlbum(track: Track): CollectionRef? = withContext(Dispatchers.IO) {
        val artist = track.artists.firstOrNull().orEmpty()
        val query = listOfNotNull(track.album, artist).joinToString(" ").ifBlank { "${track.title} $artist" }
        val candidates = searchItems(query, F.MUSIC_ALBUMS).filterIsInstance<PlaylistInfoItem>()
            .ifEmpty { searchItems("${track.title} $artist", F.MUSIC_ALBUMS).filterIsInstance<PlaylistInfoItem>() }
        // When the album name is known, an exact name match is good enough.
        track.album?.let { album ->
            candidates.firstOrNull { normalize(it.name) == normalize(album) }?.let { return@withContext it.toRef(CollectionType.ALBUM) }
        }
        val title = normalize(track.title)
        for (c in candidates.take(3)) {
            val items = runCatching { PlaylistInfo.getInfo(yt, c.url).relatedItems.filterIsInstance<StreamInfoItem>() }.getOrNull() ?: continue
            if (items.any { Track.YT + videoId(it.url) == track.id || normalize(it.name) == title }) return@withContext c.toRef(CollectionType.ALBUM)
        }
        null
    }

    /** Everything at once. Parts that fail are left out; if nothing could be asked, the error is thrown (not "no results"). */
    override suspend fun search(query: String): SearchResults = coroutineScope {
        val parts = SEARCH_KINDS.map { kind -> async { runCatching { searchOne(query, kind) } } }.awaitAll()
        if (parts.all { it.isFailure }) throw parts.first().exceptionOrNull()!!
        parts.mapNotNull { it.getOrNull() }.fold(SearchResults()) { a, b ->
            SearchResults(a.tracks + b.tracks, a.videos + b.videos, a.albums + b.albums, playlists = a.playlists + b.playlists, artists = a.artists + b.artists)
        }
    }

    /** One category only. Errors are thrown: "couldn't ask" is something else than "doesn't exist". */
    suspend fun searchOne(query: String, kind: String): SearchResults {
        val items = searchItems(query, kind)
        val streams = items.filterIsInstance<StreamInfoItem>(); val lists = items.filterIsInstance<PlaylistInfoItem>()
        return when (kind) {
            // Song results are audio-only "song" versions; official videos are listed separately.
            F.MUSIC_SONGS -> SearchResults(tracks = streams.map { it.toTrack(forceVideo = false) })
            F.MUSIC_VIDEOS -> SearchResults(videos = streams.map { it.toTrack(forceVideo = true) })
            F.MUSIC_ALBUMS -> SearchResults(albums = lists.map { it.toRef(CollectionType.ALBUM) })
            F.MUSIC_ARTISTS -> SearchResults(artists = items.filterIsInstance<ChannelInfoItem>().map { it.toRef() })
            else -> SearchResults(playlists = lists.map { it.toRef(CollectionType.PLAYLIST) })
        }
    }

    override suspend fun collection(ref: CollectionRef): CollectionDetail = withContext(Dispatchers.IO) {
        val url = ref.id.removePrefix(Track.YT)
        when (ref.kind) {
            CollectionType.ARTIST -> coroutineScope {
                val songs = async { searchItems(ref.title, F.MUSIC_SONGS).filterIsInstance<StreamInfoItem>().map { it.toTrack(false) } }
                val albums = async { searchItems(ref.title, F.MUSIC_ALBUMS).filterIsInstance<PlaylistInfoItem>().map { it.toRef(CollectionType.ALBUM) } }
                CollectionDetail(ref, "", songs.await(), albums.await())
            }
            else -> {
                val info = PlaylistInfo.getInfo(yt, url)
                val tracks = info.relatedItems.filterIsInstance<StreamInfoItem>().map { item ->
                    // Albums only contain songs; playlists can mix songs and official videos.
                    if (ref.kind == CollectionType.ALBUM) item.toTrack(false).copy(album = info.name) else item.toTrack()
                }
                CollectionDetail(ref.copy(artworkUrl = ref.artworkUrl ?: info.thumbnails.best()), info.uploaderName.orEmpty(), tracks)
            }
        }
    }

    companion object {
        private val SEARCH_KINDS = listOf(F.MUSIC_SONGS, F.MUSIC_VIDEOS, F.MUSIC_ALBUMS, F.MUSIC_PLAYLISTS, F.MUSIC_ARTISTS)

        val HOME_QUERIES = listOf(
            "Lagi hits" to "top hits indonesia",
            "Pop Indonesia" to "lagu pop indonesia terbaru",
            "Santai" to "chill lofi",
            "Global" to "global top 50",
        )
        const val VIDEO_QUERY = "official music video indonesia terbaru"

        /** Mood chips on Home -> YouTube Music playlist search. */
        val MOODS = linkedMapOf(
            "Santai" to "playlist lagu santai chill",
            "Semangat" to "playlist lagu semangat energik",
            "Fokus" to "playlist fokus belajar kerja",
            "Galau" to "playlist lagu galau",
            "Tidur" to "playlist musik tidur tenang",
            "Pesta" to "playlist lagu pesta party",
            "Romantis" to "playlist lagu romantis cinta",
            "Perjalanan" to "playlist lagu perjalanan road trip",
            "Olahraga" to "playlist workout gym",
        )
    }
}

/**
 * Finds YouTube streams for any track, the job of Spotube's built-in
 * "NewPipe YouTube" plugin. Spotify tracks are matched by title + artist +
 * duration; YouTube tracks resolve directly.
 */
/** The song isn't on YouTube Music (strict matcher found no same recording): never play another song instead. */
class NotOnYouTubeMusic(title: String) : Exception(tr("\"$title\" tidak ada di YouTube Music", "\"$title\" isn't on YouTube Music"))

class YouTubeAudioProvider(
    private val cachedMatch: (String) -> String?,
    /** Strict matcher: video id, or null when the song isn't on YouTube Music. */
    private val matchTrack: (suspend (Track) -> String?)? = null,
) : AudioProvider {
    /** Set while YouTube turns this connection away. */
    val pause = YouTubePause()

    override val name = "NewPipe YouTube"

    private suspend fun info(track: Track): Pair<String, StreamInfo> = try {
        lookUp(track)
    } catch (e: Exception) {
        if (Trouble.of(e) == Trouble.REFUSED) pause.refused()
        throw e
    }

    private suspend fun lookUp(track: Track): Pair<String, StreamInfo> = withContext(Dispatchers.IO) {
        val id = if (track.isYouTube) track.sourceId
        else cachedMatch(track.id)
            ?: if (matchTrack != null) matchTrack.invoke(track) ?: throw NotOnYouTubeMusic(track.title)
            else findMatch(track)
        id to StreamInfo.getInfo(yt, "https://www.youtube.com/watch?v=$id")
    }

    override suspend fun resolve(track: Track, preferHighQuality: Boolean): ResolvedStream {
        val (videoId, info) = info(track)
        val candidates = info.audioStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        require(candidates.isNotEmpty()) { tr("Tidak ada stream audio untuk ${track.title}", "No audio stream for ${track.title}") }
        // M4A first: most compatible with hardware decoders, lower battery use.
        val sorted = candidates.sortedWith(
            compareByDescending<AudioStream> { it.format == MediaFormat.M4A }.thenByDescending { it.averageBitrate },
        )
        val pick = if (preferHighQuality) sorted.first() else sorted.minByOrNull { abs(it.averageBitrate - 96) }!!
        return ResolvedStream(pick.content, pick.format?.mimeType, pick.averageBitrate, videoId, expiry())
    }

    /** Video-only stream (≤720p H.264 MP4), merged with the audio stream by the player. */
    suspend fun resolveVideo(track: Track): ResolvedStream {
        val (videoId, info) = info(track)
        val candidates = info.videoOnlyStreams.filter {
            it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.height in 1..720
        }
        require(candidates.isNotEmpty()) { tr("Tidak ada stream video untuk ${track.title}", "No video stream for ${track.title}") }
        // H.264 MP4 decodes in hardware on every phone: smooth and battery-friendly.
        val pick = candidates.sortedWith(
            compareByDescending<org.schabi.newpipe.extractor.stream.VideoStream> { it.format == MediaFormat.MPEG_4 }
                .thenByDescending { it.height },
        ).first()
        return ResolvedStream(pick.content, pick.format?.mimeType, pick.bitrate, videoId, expiry())
    }

    // YouTube stream URLs expire after ~6h; re-resolve well before that.
    private fun expiry() = System.currentTimeMillis() + 4 * 60 * 60_000L

    private suspend fun findMatch(track: Track): String {
        val query = "${track.title} ${track.artists.firstOrNull().orEmpty()}"
        val results = searchItems(query, F.MUSIC_SONGS).filterIsInstance<StreamInfoItem>().ifEmpty {
            searchItems("$query audio", F.VIDEOS).filterIsInstance<StreamInfoItem>()
        }
        require(results.isNotEmpty()) { tr("Lagu tidak ditemukan di YouTube", "Song not found on YouTube") }
        val best = results.take(8).maxBy { score(track, it) }
        return videoId(best.url)
    }

    private fun score(t: Track, c: StreamInfoItem): Double {
        val title = c.name.lowercase()
        val uploader = c.uploaderName.orEmpty().lowercase()
        val words = t.title.lowercase().split(Regex("\\W+")).filter { it.length > 1 }
        val titleHit = if (words.isEmpty()) 0.0 else words.count { title.contains(it) }.toDouble() / words.size
        val artistHit = if (t.artists.any { uploader.contains(it.lowercase()) || title.contains(it.lowercase()) }) 1.0 else 0.0
        val durDiff = if (t.durationMs > 0 && c.duration > 0) abs(t.durationMs / 1000 - c.duration).toDouble() else 30.0
        val penalty = listOf("live", "cover", "remix", "karaoke", "8d", "slowed", "sped up")
            .count { title.contains(it) && !t.title.lowercase().contains(it) } * 0.6
        return titleHit * 2 + artistHit * 1.5 - (durDiff / 10.0).coerceAtMost(3.0) - penalty
    }
}
