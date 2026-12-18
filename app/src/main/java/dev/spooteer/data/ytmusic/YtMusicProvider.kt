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
import java.util.concurrent.ConcurrentHashMap

/** Search filters, by YouTube Music's (English) chip names. */
enum class SearchFilter(val chip: String) {
    SONGS("Songs"), VIDEOS("Videos"), ALBUMS("Albums"), ARTISTS("Artists"), PLAYLISTS("Community playlists"),
    /** YouTube Music's own curated playlists (proper cover art). */
    FEATURED("Featured playlists"),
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
    /** Echo-style cookie login; null/signed-out = anonymous. */
    private val account: YtmAccount? = null,
    /** Where the last Home is kept for an instant start (null = memory only, e.g. tests). */
    private val diskCacheDir: java.io.File? = null,
) : MetadataProvider, SongSource {
    override val name = "YouTube Music"
    override val requiresLogin = false

    private val homeCache = ConcurrentHashMap<String, Pair<Long, HomeFeed>>()
    private val searchChipCache = ConcurrentHashMap<String, Map<String, String>>()
    @Volatile private var anyChips: Map<String, String>? = null
    private val signedIn get() = account?.isSignedIn == true

    /** Nocturne's language changed: Home shelves and moods are fetched again in that language. */
    fun setLanguage(code: String) {
        if (api.language == code) return
        api.language = code
        homeCache.clear()
    }

    // ---- Signed-in account (personal data) --------------------------------------------

    /** Name / photo / @handle of the signed-in account. */
    suspend fun refreshAccount() {
        if (!signedIn) return
        runCatching { YtmParser.account(api.post("account/account_menu", emptyMap(), authenticated = true)) }
            .getOrNull()?.let { (name, photo, handle) -> account?.setProfile(name, photo, handle) }
    }

    /** Your library: playlists, saved albums and followed artists (3 requests in parallel). */
    suspend fun library(): List<CollectionRef> {
        if (!signedIn) return emptyList()
        return coroutineScope {
            listOf("FEmusic_liked_playlists", "FEmusic_liked_albums", "FEmusic_library_corpus_artists").map { id ->
                async {
                    runCatching {
                        YtmParser.shelves(api.post("browse", mapOf("browseId" to InnerTube.str(id)), authenticated = true))
                            .flatMap { s -> s.items.filterIsInstance<YtmItem.Page>().map { it.ref } }
                    }.getOrDefault(emptyList())
                }
            }.flatMap { it.await() }.distinctBy { it.id }
                // "Liked music" has its own pinned row in Koleksi.
                .filterNot { it.id == LIKED_MUSIC.id }
        }
    }

    /** Like / unlike a YouTube song on the account (YouTube Music's thumbs up). */
    suspend fun setLiked(videoId: String, liked: Boolean) {
        if (!signedIn) return
        runCatching {
            api.post(if (liked) "like/like" else "like/removelike",
                mapOf("target" to kotlinx.serialization.json.JsonObject(mapOf("videoId" to InnerTube.str(videoId)))),
                authenticated = true)
        }
    }

    /**
     * Moves a song in your own YouTube Music playlist ([ref]): the row [moved] goes right before
     * [before], or, with [before] null, right after [after] (the end of the songs shown; a long
     * playlist may have more after them). Row ids come from [CollectionDetail.editIds].
     */
    suspend fun moveInPlaylist(ref: CollectionRef, moved: String, before: String?, after: String?) {
        val playlistId = ref.id.removePrefix(YtmParser.PREFIX).removePrefix("VL")
        fun moveBefore(a: String, b: String) = kotlinx.serialization.json.JsonObject(mapOf(
            "action" to InnerTube.str("ACTION_MOVE_VIDEO_BEFORE"),
            "setVideoId" to InnerTube.str(a),
            "movedSetVideoIdSuccessor" to InnerTube.str(b),
        ))
        val actions = when {
            before != null -> listOf(moveBefore(moved, before))
            // "After the last one": before it, then that one before the moved song.
            after != null -> listOf(moveBefore(moved, after), moveBefore(after, moved))
            else -> return
        }
        val r = api.post("browse/edit_playlist", mapOf(
            "playlistId" to InnerTube.str(playlistId),
            "actions" to kotlinx.serialization.json.JsonArray(actions),
        ), authenticated = true)
        if (r.at("status").str != "STATUS_SUCCEEDED") throw java.io.IOException(
            dev.spooteer.i18n.tr("YouTube Music tidak menyimpan urutan baru", "YouTube Music didn't save the new order"))
    }

    fun invalidatePersonalCache() = homeCache.keys.removeAll { it.endsWith("|auth") }

    // ---- Home ------------------------------------------------------------------

    /**
     * Home = YouTube Music's Home (quick picks, community playlists, mood chips)
     * + Explore (new albums, trending songs, new music videos). 2 requests,
     * cached 30 min. [moodParams] = a mood chip's filter.
     */
    suspend fun homeFeed(moodParams: String? = null, fresh: Boolean = false): HomeFeed {
        // Signed in: YouTube Music's personal Home (your recommendations); otherwise the public one.
        val personal = signedIn
        val key = (moodParams ?: "home") + if (personal) "|auth" else ""
        // Pull to refresh: skip both caches and fetch now.
        if (fresh) return fetchHome(moodParams, personal, key)
        homeCache[key]?.let { (at, feed) -> if (System.currentTimeMillis() - at < 30 * 60_000) return feed }
        // Stale-while-revalidate from disk: Home appears instantly on app start (also on a
        // slow connection); a fresh copy is fetched in the background for next time.
        if (moodParams == null) readDisk(key)?.let { (savedAt, feed) ->
            homeCache[key] = savedAt to feed
            if (System.currentTimeMillis() - savedAt > 30 * 60_000) background.launch { runCatching { fetchHome(null, personal, key) } }
            return feed
        }
        return fetchHome(moodParams, personal, key)
    }

    private suspend fun fetchHome(moodParams: String?, personal: Boolean, key: String): HomeFeed {
        val feed = runCatching {
            coroutineScope {
                val home = async {
                    api.post("browse", buildMap {
                        put("browseId", InnerTube.str("FEmusic_home"))
                        moodParams?.let { put("params", InnerTube.str(it)) }
                    }, authenticated = personal)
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

    // ---- Home on disk (last copy, per language and account) ----------------------------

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
        toResults(YtmParser.searchItems(root))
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
        // First page: fall back to the old NewPipe search. Later pages: let the screen offer a retry.
        return if (continuation == null) attempt.getOrElse { SearchPage(legacy.search(query), null) } else attempt.getOrThrow()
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

    /** Suggestions while typing (cheap: no full search per keystroke). */
    suspend fun suggestions(input: String): List<String> = runCatching {
        YtmParser.suggestions(api.post("music/get_search_suggestions", mapOf("input" to InnerTube.str(input)))).take(8)
    }.getOrDefault(emptyList())

    // ---- Album / playlist / artist pages ----------------------------------------------

    override suspend fun collection(ref: CollectionRef): CollectionDetail {
        if (!ref.id.startsWith(YtmParser.PREFIX)) return legacy.collection(ref) // old saved NewPipe refs
        val browseId = ref.id.removePrefix(YtmParser.PREFIX)
        // Signed in: also opens your private playlists and "Liked music".
        val root = api.post("browse", mapOf("browseId" to InnerTube.str(browseId)), authenticated = signedIn)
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
                val rows = root.findAll("musicResponsiveListItemRenderer").mapNotNull { r ->
                    (YtmParser.responsive(r) as? YtmItem.Song)?.track?.let { it to r.at("playlistItemData", "playlistSetVideoId").str }
                }
                // Your own playlist (signed in): its songs can be moved; YouTube names each row.
                val editable = signedIn && browseId != "VLLM" &&
                    root.findFirst("musicEditablePlaylistDetailHeaderRenderer") != null && rows.all { it.second != null }
                CollectionDetail(fixedRef, header?.subtitle.orEmpty(), rows.map { it.first },
                    editIds = if (editable) rows.map { it.second!! } else null)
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
    suspend fun songInfo(videoId: String): Track? = runCatching {
        val root = api.post("next", mapOf("videoId" to InnerTube.str(videoId), "isAudioOnly" to InnerTube.bool(true)))
        YtmParser.panelTracks(root).firstOrNull { it.id == Track.YT + videoId }
    }.getOrNull()

    companion object {
        /** YouTube Music's "Liked music" playlist of the signed-in account. */
        val LIKED_MUSIC: CollectionRef get() = CollectionRef(YtmParser.PREFIX + "VLLM", CollectionType.PLAYLIST.name,
            dev.spooteer.i18n.tr("Disukai di YouTube Music", "Liked on YouTube Music"), dev.spooteer.i18n.tr("Dari akun kamu", "From your account"))
    }

    private fun artistRef(id: String, name: String) = CollectionRef(YtmParser.PREFIX + id, CollectionType.ARTIST.name, name, dev.spooteer.i18n.tr("Artis", "Artist"))
    private fun albumRef(id: String, title: String) = CollectionRef(YtmParser.PREFIX + id, CollectionType.ALBUM.name, title, "Album")
}
