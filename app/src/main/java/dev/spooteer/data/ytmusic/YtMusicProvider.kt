package dev.spooteer.data.ytmusic

import dev.spooteer.data.model.CollectionDetail
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.model.HomeFeed
import dev.spooteer.data.model.HomeSection
import dev.spooteer.data.model.Mood
import dev.spooteer.data.model.SearchResults
import dev.spooteer.data.model.Track
import dev.spooteer.data.source.MetadataProvider
import dev.spooteer.data.youtube.YouTubeMusicMetadataProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory as F
import java.util.concurrent.ConcurrentHashMap

/** Search filters, by YouTube Music's (English) chip names. */
enum class SearchFilter(val chip: String, /** The same in the older provider. */ val legacy: String) {
    SONGS("Songs", F.MUSIC_SONGS), VIDEOS("Videos", F.MUSIC_VIDEOS), ALBUMS("Albums", F.MUSIC_ALBUMS), ARTISTS("Artists", F.MUSIC_ARTISTS),
    PLAYLISTS("Community playlists", F.MUSIC_PLAYLISTS),
    /** YouTube Music's own curated playlists (proper cover art). */
    FEATURED("Featured playlists", F.MUSIC_PLAYLISTS),
}

/**
 * Nocturne's music catalog, the way Echo Music gets it: YouTube Music's own
 * InnerTube API (Home, moods, search, albums, artists, playlists, radio).
 *
 * If InnerTube fails (YouTube changed something, network hiccup), each call
 * falls back to the older NewPipe-based provider, so the app keeps working.
 * Audio/video streams are NOT fetched here: they still come from NewPipe.
 */
class YtMusicProvider(
    private val api: InnerTube,
    private val legacy: YouTubeMusicMetadataProvider,
    /** Where the last Home is kept for an instant start (null = memory only, e.g. tests). */
    private val diskCacheDir: java.io.File? = null,
) : MetadataProvider, SongSource {
    override val name = "YouTube Music"
    override val requiresLogin = false

    private val homeCache = ConcurrentHashMap<String, Pair<Long, HomeFeed>>()
    private val searchChipCache = ConcurrentHashMap<String, Map<String, String>>()
    @Volatile private var anyChips: Map<String, String>? = null

    /** Nocturne's language changed: Home shelves and moods are fetched again in that language. */
    fun setLanguage(code: String) {
        if (api.language == code) return
        api.language = code
        homeCache.clear()
    }

    // ---- Home ------------------------------------------------------------------

    /**
     * Home = YouTube Music's Home (quick picks, community playlists, mood chips)
     * + Explore (new albums, trending songs, new music videos). 2 requests,
     * cached 30 min. [moodParams] = a mood chip's filter.
     */
    suspend fun homeFeed(moodParams: String? = null, fresh: Boolean = false): HomeFeed {
        val key = moodParams ?: "home"
        // Pull to refresh: skip both caches and fetch now.
        if (fresh) return fetchHome(moodParams, key)
        homeCache[key]?.let { (at, feed) -> if (System.currentTimeMillis() - at < 30 * 60_000) return feed }
        // Stale-while-revalidate from disk: Home appears instantly on app start (also on a
        // slow connection); a fresh copy is fetched in the background for next time.
        if (moodParams == null) readDisk(key)?.let { (savedAt, feed) ->
            homeCache[key] = savedAt to feed
            if (System.currentTimeMillis() - savedAt > 30 * 60_000) background.launch { runCatching { fetchHome(null, key) } }
            return feed
        }
        return fetchHome(moodParams, key)
    }

    private suspend fun fetchHome(moodParams: String?, key: String): HomeFeed {
        val feed = runCatching {
            coroutineScope {
                val home = async {
                    api.post("browse", buildMap {
                        put("browseId", InnerTube.str("FEmusic_home"))
                        moodParams?.let { put("params", InnerTube.str(it)) }
                    })
                }
                val explore = if (moodParams == null) async { runCatching { api.post("browse", mapOf("browseId" to InnerTube.str("FEmusic_explore"))) }.getOrNull() } else null
                val h = home.await()
                val sections = (YtmParser.shelves(h) + (explore?.await()?.let(YtmParser::shelves).orEmpty()))
                    .mapNotNull(::toSection)
                    .distinctBy { it.title }
                val moods = YtmParser.chips(h).map { Mood(it.title, it.params) }
                HomeFeed(sections, moods)
            }
        }.getOrElse { if (moodParams == null) HomeFeed(legacy.home(), emptyList()) else throw it }
        if (feed.sections.isNotEmpty()) {
            homeCache[key] = System.currentTimeMillis() to feed
            if (moodParams == null) writeDisk(key, feed)
        }
        return feed
    }

    // ---- Home on disk (last copy, per language) ----------------------------

    private val background = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val diskJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    @kotlinx.serialization.Serializable
    private data class SavedHome(val savedAt: Long, val feed: HomeFeed)

    private fun diskFile(key: String): java.io.File? =
        diskCacheDir?.let { java.io.File(it, "home_" + "$key|${api.language}".hashCode().toUInt() + ".json") }

    private fun readDisk(key: String): Pair<Long, HomeFeed>? = runCatching {
        val f = diskFile(key)?.takeIf { it.exists() } ?: return null
        val saved = diskJson.decodeFromString(SavedHome.serializer(), f.readText())
        // Older than 12 hours: too stale to show, fetch fresh instead.
        if (System.currentTimeMillis() - saved.savedAt > 12 * 60 * 60_000L) null else saved.savedAt to saved.feed
    }.getOrNull()

    private fun writeDisk(key: String, feed: HomeFeed) {
        val f = diskFile(key) ?: return
        background.launch {
            runCatching {
                val tmp = java.io.File(f.parentFile, f.name + ".tmp")
                tmp.writeText(diskJson.encodeToString(SavedHome.serializer(), SavedHome(System.currentTimeMillis(), feed)))
                dev.spooteer.data.local.replaceFile(tmp, f)
            }
        }
    }

    override suspend fun home(): List<HomeSection> = homeFeed().sections

    private fun toSection(shelf: YtmShelf): HomeSection? {
        val songs = shelf.items.filterIsInstance<YtmItem.Song>().map { it.track }
        val pages = shelf.items.filterIsInstance<YtmItem.Page>().map { it.ref }
        val title = shelf.title.ifBlank { return null }
        return when {
            pages.isNotEmpty() -> HomeSection(title, pages)
            songs.isNotEmpty() && songs.count { it.video } > songs.size / 2 -> HomeSection(title, emptyList(), videos = songs.filter { it.video })
            songs.isNotEmpty() -> HomeSection(title, emptyList(), tracks = songs.filterNot { it.video }.ifEmpty { songs })
            else -> null
        }
    }

    // ---- Search ------------------------------------------------------------------

    /** "Semua": one request returns songs, videos, albums, artists and playlists together. */
    override suspend fun search(query: String): SearchResults = runCatching {
        val root = api.post("search", mapOf("query" to InnerTube.str(query)), hl = "en")
        searchChipCache[query] = YtmParser.searchChips(root).also { if (it.isNotEmpty()) anyChips = it }
        toResults(YtmParser.searchItems(root)).withTop(YtmParser.topResult(root))
    }.getOrElse { legacy.search(query) }

    /** One category only (first page), using YouTube Music's own filter. */
    suspend fun search(query: String, filter: SearchFilter): SearchResults = searchPage(query, filter, null).results

    /** One page of a filtered search, plus the token for the page after it (null = no more). */
    data class SearchPage(val results: SearchResults, val next: String?)

    /**
     * Endless scrolling: [continuation] null = first page; otherwise the token from
     * the previous page (YouTube Music returns ~20 results per page).
     */
    suspend fun searchPage(query: String, filter: SearchFilter, continuation: String?): SearchPage {
        val attempt = runCatching {
            // Filter codes are the same for every query: learn them once (saves a request per search).
            val params = searchChipCache[query]?.get(filter.chip) ?: anyChips?.get(filter.chip) ?: run {
                val root = api.post("search", mapOf("query" to InnerTube.str(query)), hl = "en")
                YtmParser.searchChips(root).also { searchChipCache[query] = it; if (it.isNotEmpty()) anyChips = it }[filter.chip]
            } ?: error(dev.spooteer.i18n.tr("Filter ${filter.chip} tidak tersedia", "Filter ${filter.chip} not available"))
            val body = mapOf("query" to InnerTube.str(query), "params" to InnerTube.str(params))
            val root = if (continuation == null) api.post("search", body, hl = "en")
            else api.post("search", body, hl = "en", urlParams = "&ctoken=$continuation&continuation=$continuation&type=next")
            val r = toResults(YtmParser.searchItems(root))
            val results = when (filter) {
                SearchFilter.SONGS -> SearchResults(tracks = r.tracks + r.videos.filterNot { it.video })
                SearchFilter.VIDEOS -> SearchResults(videos = r.videos + r.tracks.filter { it.video })
                SearchFilter.ALBUMS -> SearchResults(albums = r.albums)
                SearchFilter.ARTISTS -> SearchResults(artists = r.artists)
                SearchFilter.PLAYLISTS, SearchFilter.FEATURED -> SearchResults(playlists = r.playlists)
            }
            SearchPage(results, YtmParser.continuation(root)?.takeIf { !results.isEmpty })
        }
        // First page: fall back to the old NewPipe search (if that fails too, the error is thrown:
        // a song must never count as missing because it couldn't be asked for). Later pages: let
        // the screen offer a retry.
        return if (continuation == null) attempt.getOrElse { SearchPage(legacy.searchOne(query, filter.legacy), null) } else attempt.getOrThrow()
    }

    private fun toResults(items: List<YtmItem>): SearchResults {
        val songs = items.filterIsInstance<YtmItem.Song>().map { it.track }
        val pages = items.filterIsInstance<YtmItem.Page>().map { it.ref }
        return SearchResults(
            tracks = songs.filterNot { it.video },
            videos = songs.filter { it.video },
            albums = pages.filter { it.kind == CollectionType.ALBUM },
            playlists = pages.filter { it.kind == CollectionType.PLAYLIST },
            artists = pages.filter { it.kind == CollectionType.ARTIST },
        )
    }

    private fun SearchResults.withTop(top: YtmItem?): SearchResults = when (top) {
        is YtmItem.Page -> copy(topRef = top.ref)
        // YouTube Music often puts the music video first: offer the song itself when it's there too.
        is YtmItem.Song -> copy(topTrack = top.track.takeUnless { it.video } ?: tracks.firstOrNull { t ->
            t.title.equals(top.track.title, ignoreCase = true) && t.artists.any { a -> top.track.artists.any { it.equals(a, ignoreCase = true) } }
        } ?: top.track)
        null -> this
    }

    /** Words, songs and pages while typing. Throws when YouTube Music can't be reached. */
    suspend fun searchHints(input: String): SearchHints =
        YtmParser.hints(api.post("music/get_search_suggestions", mapOf("input" to InnerTube.str(input))))

    /** Suggestions while typing (cheap: no full search per keystroke). */
    suspend fun suggestions(input: String): List<String> = runCatching {
        YtmParser.suggestions(api.post("music/get_search_suggestions", mapOf("input" to InnerTube.str(input)))).take(8)
    }.getOrDefault(emptyList())

    // ---- Album / playlist / artist pages ----------------------------------------------

    override suspend fun collection(ref: CollectionRef): CollectionDetail {
        if (!ref.id.startsWith(YtmParser.PREFIX)) return legacy.collection(ref) // old saved NewPipe refs
        val browseId = ref.id.removePrefix(YtmParser.PREFIX)
        val root = api.post("browse", mapOf("browseId" to InnerTube.str(browseId)))
        val header = YtmParser.header(root)
        val art = header?.artworkUrl ?: ref.artworkUrl
        val fixedRef = ref.copy(
            title = header?.title ?: ref.title,
            artworkUrl = art,
        )
        return when (ref.kind) {
            CollectionType.ALBUM -> {
                val tracks = albumTracks(root, header, browseId, art)
                CollectionDetail(fixedRef, listOfNotNull(header?.artists?.joinToString(", ") { it.first }?.takeIf { it.isNotBlank() }, header?.subtitle).joinToString(" • "), tracks)
            }
            CollectionType.ARTIST -> {
                val shelves = YtmParser.shelves(root)
                // First list shelf = "Top songs"; carousels = albums, singles, playlists, similar artists.
                val top = shelves.firstOrNull { s -> s.items.any { it is YtmItem.Song } && s.items.all { it is YtmItem.Song } }
                    ?.items?.filterIsInstance<YtmItem.Song>()?.map { it.track }.orEmpty()
                val related = shelves.flatMap { s -> s.items.filterIsInstance<YtmItem.Page>().map { it.ref } }.distinctBy { it.id }
                CollectionDetail(fixedRef, header?.description?.take(160).orEmpty(), top, related)
            }
            else -> {
                val tracks = root.findAll("musicResponsiveListItemRenderer").mapNotNull { (YtmParser.responsive(it) as? YtmItem.Song)?.track }
                CollectionDetail(fixedRef, header?.subtitle.orEmpty(), tracks)
            }
        }
    }

    private fun albumTracks(root: JsonElement, header: YtmHeader?, albumId: String, art: String?): List<Track> =
        root.findAll("musicResponsiveListItemRenderer").mapNotNull {
            (YtmParser.responsive(it, albumName = header?.title, albumId = albumId,
                defaultArtists = header?.artists.orEmpty(), defaultArt = art) as? YtmItem.Song)?.track
                // Album rows are songs, even when YouTube omits the type.
                ?.copy(video = false)
        }

    // ---- Radio for Autoplay ------------------------------------------------------------

    /** YouTube Music's own radio for the song ("next" with RDAMVM), songs only, no repeats. */
    override suspend fun similarSongs(seedVideoId: String, artist: String?, exclude: Set<String>, limit: Int): List<Track> {
        val fromRadio = runCatching {
            val root = api.post("next", mapOf(
                "videoId" to InnerTube.str(seedVideoId),
                "playlistId" to InnerTube.str("RDAMVM$seedVideoId"),
                "isAudioOnly" to InnerTube.bool(true),
                "enablePersistentPlaylistPanel" to InnerTube.bool(true),
            ))
            YtmParser.panelTracks(root)
                .filter { !it.video && it.id != Track.YT + seedVideoId && it.id !in exclude }
                .distinctBy { it.id }
                .take(limit)
        }.getOrDefault(emptyList())
        if (fromRadio.size >= 5) return fromRadio
        val more = runCatching { legacy.similarSongs(seedVideoId, artist, exclude + fromRadio.map { it.id }, limit - fromRadio.size) }.getOrDefault(emptyList())
        return fromRadio + more
    }

    // ---- "Buka artis" / "Buka album" -------------------------------------------------------

    /** Artist page: instant with the id from InnerTube, else read it from the song's "next" data. */
    override suspend fun findArtist(track: Track, videoId: String?): CollectionRef? {
        val name = track.artists.firstOrNull().orEmpty()
        track.artistId?.let { return artistRef(it, name) }
        videoId?.let { id -> songInfo(id)?.artistId?.let { return artistRef(it, name) } }
        return legacy.findArtist(track)
    }

    /** Album page: instant with the id from InnerTube, else from the song's "next" data. */
    suspend fun findAlbum(track: Track, videoId: String?): CollectionRef? {
        track.albumId?.let { return albumRef(it, track.album ?: track.title) }
        videoId?.let { id -> songInfo(id)?.let { info -> info.albumId?.let { return albumRef(it, info.album ?: track.title) } } }
        return legacy.findAlbum(track)
    }

    /** Title, artist, album and length of one recording. */
    suspend fun songInfo(videoId: String): Track? = runCatching { askSongInfo(videoId) }.getOrNull()

    /** [songInfo] with errors thrown; null: YouTube doesn't have it. */
    suspend fun askSongInfo(videoId: String): Track? {
        val root = api.post("next", mapOf("videoId" to InnerTube.str(videoId), "isAudioOnly" to InnerTube.bool(true)))
        return YtmParser.panelTracks(root).firstOrNull { it.id == Track.YT + videoId }
    }

    private fun artistRef(id: String, name: String) = CollectionRef(YtmParser.PREFIX + id, CollectionType.ARTIST.name, name, dev.spooteer.i18n.tr("Artis", "Artist"))
    private fun albumRef(id: String, title: String) = CollectionRef(YtmParser.PREFIX + id, CollectionType.ALBUM.name, title, "Album")
}
