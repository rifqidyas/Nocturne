package dev.spooteer.data.ytmusic

import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.model.Track
import dev.spooteer.data.youtube.upscaleArtwork
import kotlinx.serialization.json.JsonElement

/** One parsed YouTube Music entry: something playable, or a page to open. */
sealed interface YtmItem {
    data class Song(val track: Track) : YtmItem
    data class Page(val ref: CollectionRef) : YtmItem
}

/** A titled row of items (carousel or list shelf). */
data class YtmShelf(val title: String, val items: List<YtmItem>)

/** A mood/genre chip: opens Home filtered by [params]. */
data class YtmChip(val title: String, val browseId: String, val params: String?)

/** What YouTube Music offers while you type: words to search for, and songs / pages that fit already. */
data class SearchHints(val words: List<String> = emptyList(), val items: List<YtmItem> = emptyList())

/** Header of an album / playlist / artist page. */
data class YtmHeader(
    val title: String?,
    val subtitle: String?,
    val artists: List<Pair<String, String?>>,
    val artworkUrl: String?,
    val description: String?,
)

/**
 * Turns InnerTube JSON into Nocturne models. Everything is read by item TYPE
 * (renderer + musicVideoType + pageType), never by localized section titles.
 */
object YtmParser {
    const val PREFIX = "ytm:"

    private val DURATION = Regex("""^(\d{1,2})[:.](\d{2})(?:[:.](\d{2}))?$""")
    /** Labels that appear next to artist names and must not be taken as one. */
    private val TYPE_LABELS = setOf(
        "song", "lagu", "video", "single", "album", "ep", "artist", "artis", "playlist", "episode", "episod",
        "podcast", "profile", "profil", "station", "stasiun",
    )
    private val COUNT_LIKE = Regex("""(?i)(\d[\d.,\s]*\s*(rb|jt|m|k|b|mrd)?\s*(x\s*)?(ditonton|diputar|pemutaran|views?|plays?|subscribers?|pelanggan|suka|likes?|lagu|songs?))""")

    fun parseDuration(s: String?): Long {
        val m = s?.trim()?.let(DURATION::matchEntire) ?: return 0
        val (a, b, c) = m.destructured
        val secs = if (c.isEmpty()) a.toLong() * 60 + b.toLong() else a.toLong() * 3600 + b.toLong() * 60 + c.toLong()
        return secs * 1000
    }

    /** Best (largest) thumbnail anywhere inside [el]. */
    fun thumbnail(el: JsonElement?): String? =
        el.findFirst("thumbnails").arr.maxByOrNull { it.at("width")?.toString()?.toIntOrNull() ?: 0 }
            ?.at("url").str?.let(::upscaleArtwork)

    private fun pageTypeOf(endpoint: JsonElement?): String? = endpoint.findFirst("pageType").str

    /** Maps a browse endpoint to a page reference ("ytm:<browseId>"). */
    fun refFrom(endpoint: JsonElement?, title: String, subtitle: String, art: String?): CollectionRef? {
        val browseId = endpoint.at("browseId").str ?: return null
        val type = when (pageTypeOf(endpoint)) {
            "MUSIC_PAGE_TYPE_ALBUM", "MUSIC_PAGE_TYPE_AUDIOBOOK" -> CollectionType.ALBUM
            "MUSIC_PAGE_TYPE_PLAYLIST" -> CollectionType.PLAYLIST
            "MUSIC_PAGE_TYPE_ARTIST", "MUSIC_PAGE_TYPE_USER_CHANNEL" -> CollectionType.ARTIST
            null -> when {
                browseId.startsWith("MPREb") -> CollectionType.ALBUM
                browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RDCLAK") -> CollectionType.PLAYLIST
                browseId.startsWith("UC") -> CollectionType.ARTIST
                else -> return null
            }
            else -> return null // podcasts, moods, non-music pages
        }
        return CollectionRef(PREFIX + browseId, type.name, title, subtitle, art)
    }

    /** Linked artists in a list of text runs: (name, channel id). */
    private fun artistRuns(runs: List<JsonElement>): List<Pair<String, String?>> = runs.mapNotNull { r ->
        val ep = r.at("navigationEndpoint", "browseEndpoint")
        val id = ep.at("browseId").str
        val type = pageTypeOf(ep)
        if (type == "MUSIC_PAGE_TYPE_ARTIST" || type == "MUSIC_PAGE_TYPE_USER_CHANNEL" || (type == null && id?.startsWith("UC") == true)) {
            r.at("text").str?.let { it to id }
        } else null
    }

    private fun albumRun(runs: List<JsonElement>): Pair<String, String>? = runs.firstNotNullOfOrNull { r ->
        val ep = r.at("navigationEndpoint", "browseEndpoint")
        val id = ep.at("browseId").str
        if (id != null && (pageTypeOf(ep) == "MUSIC_PAGE_TYPE_ALBUM" || id.startsWith("MPREb"))) r.at("text").str?.let { it to id } else null
    }

    /** Fallback when artists aren't linked: first " • " segment that isn't a type label or a count. */
    private fun plainArtist(text: String?): String? = text?.split(" • ", " · ", "•")
        // Numbers come with a no-break space ("3,4\u00A0jt x ditonton"), which \s doesn't match.
        ?.map { it.replace('\u00A0', ' ').trim() }
        ?.firstOrNull { seg ->
            seg.isNotEmpty() && seg.lowercase() !in TYPE_LABELS && DURATION.matchEntire(seg) == null &&
                !COUNT_LIKE.containsMatchIn(seg) && seg.toIntOrNull() == null
        }

    private fun isVideo(mvt: String?, title: String, artist: String?): Boolean = when (mvt) {
        "MUSIC_VIDEO_TYPE_ATV" -> false
        "MUSIC_VIDEO_TYPE_OMV", "MUSIC_VIDEO_TYPE_UGC", "MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC" -> true
        "MUSIC_VIDEO_TYPE_PODCAST_EPISODE" -> true
        else -> Track.looksLikeVideo(title, artist)
    }

    private fun explicit(el: JsonElement): Boolean =
        el.findAll("iconType").any { it.str == "MUSIC_EXPLICIT_BADGE" }

    /**
     * `musicResponsiveListItemRenderer`: song/video rows in Home "quick picks",
     * search results, albums, playlists and artist top songs.
     * Album/artist defaults fill what album track rows leave out.
     */
    fun responsive(
        r: JsonElement,
        albumName: String? = null,
        albumId: String? = null,
        defaultArtists: List<Pair<String, String?>> = emptyList(),
        defaultArt: String? = null,
    ): YtmItem? {
        val columns = r.at("flexColumns").arr.map { it.at("musicResponsiveListItemFlexColumnRenderer", "text") }
        val title = columns.getOrNull(0).text() ?: return null
        val restRuns = columns.drop(1).flatMap { it.at("runs").arr }
        val restText = columns.drop(1).mapNotNull { it.text() }.joinToString(" • ")
        val art = thumbnail(r.at("thumbnail")) ?: defaultArt

        val videoId = r.at("playlistItemData", "videoId").str
            ?: columns.getOrNull(0).at("runs", 0, "navigationEndpoint", "watchEndpoint", "videoId").str
            ?: r.at("overlay").findFirst("watchEndpoint").at("videoId").str

        if (videoId == null) {
            // Not playable: an album / artist / playlist row (search results, charts).
            return refFrom(r.at("navigationEndpoint", "browseEndpoint"), title, restText, art)?.let { YtmItem.Page(it) }
        }

        val artists = artistRuns(restRuns).ifEmpty { defaultArtists }
            .ifEmpty { listOfNotNull(plainArtist(restText)?.let { it to null }) }
        val album = albumRun(restRuns)
        val duration = parseDuration(r.at("fixedColumns", 0, "musicResponsiveListItemFixedColumnRenderer", "text").text())
            .takeIf { it > 0 } ?: restRuns.firstNotNullOfOrNull { parseDuration(it.at("text").str).takeIf { d -> d > 0 } } ?: 0
        val mvt = r.findFirst("musicVideoType").str
        return YtmItem.Song(
            Track(
                id = Track.YT + videoId,
                title = title,
                artists = artists.map { it.first },
                album = album?.first ?: albumName,
                artworkUrl = art,
                durationMs = duration,
                explicit = explicit(r),
                video = isVideo(mvt, title, artists.firstOrNull()?.first),
                artistId = artists.firstOrNull()?.second,
                albumId = album?.second ?: albumId,
            ),
        )
    }

    /** `musicTwoRowItemRenderer`: square cards (albums, playlists, artists) and video cards. */
    fun twoRow(r: JsonElement): YtmItem? {
        val title = r.at("title").text() ?: return null
        val subtitleRuns = r.at("subtitle", "runs").arr
        val subtitle = r.at("subtitle").text().orEmpty()
        val art = thumbnail(r.at("thumbnailRenderer"))
        val nav = r.at("navigationEndpoint")
        nav.at("watchEndpoint")?.let { watch ->
            val videoId = watch.at("videoId").str ?: return null
            val artists = artistRuns(subtitleRuns).ifEmpty { listOfNotNull(plainArtist(subtitle)?.let { it to null }) }
            val mvt = r.findFirst("musicVideoType").str
            return YtmItem.Song(
                Track(
                    id = Track.YT + videoId, title = title, artists = artists.map { it.first }, artworkUrl = art,
                    video = isVideo(mvt, title, artists.firstOrNull()?.first), artistId = artists.firstOrNull()?.second,
                ),
            )
        }
        return refFrom(nav.at("browseEndpoint"), title, subtitle, art)?.let { YtmItem.Page(it) }
    }

    /** `playlistPanelVideoRenderer`: items of a radio / "Up next" queue. */
    fun panel(r: JsonElement): Track? {
        val videoId = r.at("videoId").str ?: r.findFirst("watchEndpoint").at("videoId").str ?: return null
        val title = r.at("title").text() ?: return null
        val runs = r.at("longBylineText", "runs").arr
        val artists = artistRuns(runs).ifEmpty { listOfNotNull(plainArtist(r.at("shortBylineText").text())?.let { it to null }) }
        val album = albumRun(runs)
        val mvt = r.findFirst("musicVideoType").str
        return Track(
            id = Track.YT + videoId, title = title, artists = artists.map { it.first }, album = album?.first,
            artworkUrl = thumbnail(r.at("thumbnail")), durationMs = parseDuration(r.at("lengthText").text()),
            video = isVideo(mvt, title, artists.firstOrNull()?.first),
            artistId = artists.firstOrNull()?.second, albumId = album?.second,
        )
    }

    /** Any item renderer wrapper -> parsed item. */
    fun item(wrapper: JsonElement): YtmItem? {
        val (type, r) = wrapper.renderer() ?: return null
        return when (type) {
            "musicResponsiveListItemRenderer" -> responsive(r)
            "musicTwoRowItemRenderer" -> twoRow(r)
            else -> null
        }
    }

    /** All carousels and list shelves in a response, in order. */
    fun shelves(root: JsonElement): List<YtmShelf> {
        val out = ArrayList<YtmShelf>()
        fun walk(el: JsonElement?) {
            when (el) {
                is kotlinx.serialization.json.JsonObject -> for ((k, v) in el) {
                    when (k) {
                        "musicCarouselShelfRenderer", "musicImmersiveCarouselShelfRenderer" -> {
                            val title = v.at("header").renderer()?.second.at("title").text().orEmpty()
                            out += YtmShelf(title, v.at("contents").arr.mapNotNull(::item))
                        }
                        "musicShelfRenderer", "musicPlaylistShelfRenderer" -> {
                            out += YtmShelf(v.at("title").text().orEmpty(), v.at("contents").arr.mapNotNull(::item))
                        }
                        // Library pages (playlists, albums, artists) are grids of cards.
                        "gridRenderer" -> {
                            val title = v.at("header").renderer()?.second.at("title").text().orEmpty()
                            out += YtmShelf(title, v.at("items").arr.mapNotNull(::item))
                        }
                        else -> walk(v)
                    }
                }
                is kotlinx.serialization.json.JsonArray -> el.forEach(::walk)
                else -> {}
            }
        }
        walk(root)
        return out.filter { it.items.isNotEmpty() }
    }

    /** Home filter chips (moods). */
    fun chips(root: JsonElement): List<YtmChip> =
        root.findFirst("chipCloudRenderer").at("chips").arr.mapNotNull { c ->
            val chip = c.at("chipCloudChipRenderer")
            val title = chip.at("text").text() ?: return@mapNotNull null
            val ep = chip.at("navigationEndpoint", "browseEndpoint") ?: return@mapNotNull null
            YtmChip(title, ep.at("browseId").str ?: return@mapNotNull null, ep.at("params").str)
        }

    /** Search filter chips: English name ("Songs", "Videos", ...) -> params. */
    fun searchChips(root: JsonElement): Map<String, String> =
        root.findFirst("chipCloudRenderer").at("chips").arr.mapNotNull { c ->
            val chip = c.at("chipCloudChipRenderer")
            val name = chip.at("text").text() ?: return@mapNotNull null
            val params = chip.at("navigationEndpoint", "searchEndpoint", "params").str ?: return@mapNotNull null
            name to params
        }.toMap()

    /** The "top result" card of a search: what fits the words best, whatever kind it is. */
    fun topResult(root: JsonElement): YtmItem? = root.findAll("musicCardShelfRenderer").firstNotNullOfOrNull(::card)

    private fun card(card: JsonElement): YtmItem? {
        val title = card.at("title").text() ?: return null
        val nav = card.at("title", "runs", 0, "navigationEndpoint") ?: card.at("onTap")
        val art = thumbnail(card.at("thumbnail"))
        val subtitleRuns = card.at("subtitle", "runs").arr
        val videoId = nav.at("watchEndpoint", "videoId").str
            ?: return refFrom(nav.at("browseEndpoint"), title, card.at("subtitle").text().orEmpty(), art)?.let { YtmItem.Page(it) }
        val artists = artistRuns(subtitleRuns)
        val mvt = nav.findFirst("musicVideoType").str
        return YtmItem.Song(Track(Track.YT + videoId, title, artists.map { it.first }, albumRun(subtitleRuns)?.first, art,
            durationMs = subtitleRuns.firstNotNullOfOrNull { parseDuration(it.at("text").str).takeIf { d -> d > 0 } } ?: 0,
            video = isVideo(mvt, title, artists.firstOrNull()?.first), artistId = artists.firstOrNull()?.second,
            albumId = albumRun(subtitleRuns)?.second))
    }

    /** Every result of a search response, including the "top result" card. */
    fun searchItems(root: JsonElement): List<YtmItem> {
        val out = ArrayList<YtmItem>()
        root.findAll("musicCardShelfRenderer").forEach { c -> card(c)?.let { out += it } }
        root.findAll("musicResponsiveListItemRenderer").forEach { r -> responsive(r)?.let { out += it } }
        return out.distinctBy { if (it is YtmItem.Song) it.track.id else (it as YtmItem.Page).ref.id }
    }

    /** Header of album, playlist and artist pages (several renderer variants). */
    fun header(root: JsonElement): YtmHeader? {
        val h = listOf("musicResponsiveHeaderRenderer", "musicImmersiveHeaderRenderer", "musicVisualHeaderRenderer",
            "musicDetailHeaderRenderer", "musicEditablePlaylistDetailHeaderRenderer")
            .firstNotNullOfOrNull { root.findFirst(it) } ?: return null
        val artists = artistRuns(h.at("straplineTextOne", "runs").arr).ifEmpty { artistRuns(h.at("subtitle", "runs").arr) }
            .ifEmpty { listOfNotNull(h.at("straplineTextOne").text()?.let { it to null }) }
        return YtmHeader(
            title = h.at("title").text(),
            subtitle = h.at("subtitle").text(),
            artists = artists,
            artworkUrl = thumbnail(h.at("thumbnail")) ?: thumbnail(h.at("foregroundThumbnail")),
            description = h.findFirst("description").text(),
        )
    }

    /** Radio / "Up next" queue. */
    fun panelTracks(root: JsonElement): List<Track> = root.findAll("playlistPanelVideoRenderer").mapNotNull(::panel)

    /** Token for the next page of a list (search results), or null on the last page. */
    fun continuation(root: JsonElement): String? =
        root.findFirst("nextContinuationData").at("continuation").str
            ?: root.findFirst("continuationCommand").at("token").str

    /** Typing suggestions. */
    fun suggestions(root: JsonElement): List<String> =
        root.findAll("searchSuggestionRenderer").mapNotNull { it.at("suggestion").text() }

    /** The same response with the songs, artists and albums it also carries. */
    fun hints(root: JsonElement): SearchHints = SearchHints(
        suggestions(root),
        root.findAll("musicResponsiveListItemRenderer").mapNotNull { responsive(it) }
            .distinctBy { if (it is YtmItem.Song) it.track.id else (it as YtmItem.Page).ref.id },
    )
}
