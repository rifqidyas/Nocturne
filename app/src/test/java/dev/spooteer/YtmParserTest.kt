package dev.spooteer

import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.ytmusic.YtmItem
import dev.spooteer.data.ytmusic.YtmParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Hand-made fixtures shaped like InnerTube responses. */
class YtmParserSyntheticTest {
    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

    @Test fun durationsWithColonOrDot() {
        assertEquals(255_000L, YtmParser.parseDuration("4.15"))   // Indonesian locale
        assertEquals(225_000L, YtmParser.parseDuration("3:45"))
        assertEquals(3_723_000L, YtmParser.parseDuration("1:02:03"))
        assertEquals(0L, YtmParser.parseDuration("12 jt x diputar"))
    }

    @Test fun songRowKeepsArtistAndAlbumIds() {
        val row = json("""
          {"playlistItemData":{"videoId":"vid123"},
           "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://lh3.googleusercontent.com/a=w60-h60-l90-rj","width":60}]}}},
           "flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Judul Lagu"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[
               {"text":"Penyanyi","navigationEndpoint":{"browseEndpoint":{"browseId":"UCabc","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}},
               {"text":" • "},{"text":"12 jt pemutaran"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[
               {"text":"Nama Album","navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_xyz","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}}}]}}}],
           "overlay":{"x":{"watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_ATV"}}}}
        """)
        val t = (YtmParser.responsive(row) as YtmItem.Song).track
        assertEquals("yt:vid123", t.id)
        assertEquals(listOf("Penyanyi"), t.artists)
        assertEquals("UCabc", t.artistId)
        assertEquals("Nama Album", t.album)
        assertEquals("MPREb_xyz", t.albumId)
        assertFalse(t.video)
        assertTrue(t.artworkUrl!!.endsWith("=w544-h544-l90-rj"))
    }

    @Test fun hintsCarryWordsSongsAndArtists() {
        val h = YtmParser.hints(json("""
          {"contents":[
           {"searchSuggestionsSectionRenderer":{"contents":[{"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"cold"},{"text":"play"}]}}}]}},
           {"searchSuggestionsSectionRenderer":{"contents":[
            {"musicResponsiveListItemRenderer":{"flexColumns":[
               {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Coldplay"}]}}},
               {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"486 jt pendengar bulanan"}]}}}],
              "navigationEndpoint":{"browseEndpoint":{"browseId":"UCcold","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}}},
            {"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"fix"},"flexColumns":[
               {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Fix You"}]}}},
               {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Lagu"},{"text":" • "},
                 {"text":"Coldplay","navigationEndpoint":{"browseEndpoint":{"browseId":"UCcold"}}},{"text":" • "},{"text":"1,2 M x diputar"}]}}}],
              "x":{"musicVideoType":"MUSIC_VIDEO_TYPE_ATV"}}}]}}]}
        """))
        assertEquals(listOf("coldplay"), h.words)
        val (artist, song) = h.items
        assertEquals(CollectionType.ARTIST, (artist as YtmItem.Page).ref.kind)
        assertEquals("yt:fix" to listOf("Coldplay"), (song as YtmItem.Song).track.let { it.id to it.artists })
    }

    @Test fun viewCountIsNotAnArtist() {
        val row = json("""
          {"playlistItemData":{"videoId":"k"},"flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Fix You (Karaoke Version)"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Video"},{"text":" • "},{"text":"3,4\u00a0jt x ditonton"}]}}}]}
        """)
        assertEquals(emptyList<String>(), (YtmParser.responsive(row) as YtmItem.Song).track.artists)
    }

    @Test fun topResultCanBeASong() {
        val root = json("""
          {"contents":[{"musicCardShelfRenderer":{
            "title":{"runs":[{"text":"Fix You","navigationEndpoint":{"watchEndpoint":{"videoId":"v","watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_ATV"}}}}}]},
            "subtitle":{"runs":[{"text":"Song"},{"text":" • "},{"text":"Coldplay","navigationEndpoint":{"browseEndpoint":{"browseId":"UCcold"}}},{"text":" • "},{"text":"4:54"}]}}}]}
        """)
        val top = (YtmParser.topResult(root) as YtmItem.Song).track
        assertEquals("yt:v", top.id); assertEquals(294_000L, top.durationMs); assertFalse(top.video)
        assertEquals("also the first result", listOf("yt:v"), YtmParser.searchItems(root).map { (it as YtmItem.Song).track.id })
        assertEquals(null, YtmParser.topResult(json("{}")))
    }

    @Test fun officialVideoIsMarkedAsVideo() {
        val card = json("""
          {"title":{"runs":[{"text":"Klip"}]},"subtitle":{"runs":[{"text":"Artis"}]},
           "navigationEndpoint":{"watchEndpoint":{"videoId":"v1","watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_OMV"}}}}}
        """)
        assertTrue((YtmParser.twoRow(card) as YtmItem.Song).track.video)
    }

    @Test fun playlistCardBecomesPage() {
        val card = json("""
          {"title":{"runs":[{"text":"Hits"}]},"subtitle":{"runs":[{"text":"Playlist"}]},
           "navigationEndpoint":{"browseEndpoint":{"browseId":"VLPL123","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_PLAYLIST"}}}}}
        """)
        val ref = (YtmParser.twoRow(card) as YtmItem.Page).ref
        assertEquals("ytm:VLPL123", ref.id)
        assertEquals(CollectionType.PLAYLIST, ref.kind)
    }
}

/**
 * The parser run against real responses recorded from music.youtube.com
 * (2026-11-26). Skipped automatically on machines without those files.
 */
class YtmParserRecordedTest {
    private val dir = File(System.getProperty("ytm.fixtures") ?: DEFAULT_DIR)
    private fun load(name: String): JsonElement {
        val f = File(dir, name)
        assumeTrue("recorded fixture $name not present", f.exists())
        return Json.parseToJsonElement(f.readText())
    }

    @Test fun home() {
        val root = load("browse.json")
        val shelves = YtmParser.shelves(root)
        assertTrue("home shelves", shelves.size >= 2)
        assertTrue("quick picks are songs", shelves.first().items.all { it is YtmItem.Song })
        assertTrue("mood chips", YtmParser.chips(root).size >= 5)
    }

    @Test fun explore() {
        val shelves = YtmParser.shelves(load("FEmusic_explore.json"))
        assertTrue(shelves.size >= 3)
        assertTrue("some music videos", shelves.flatMap { it.items }.any { it is YtmItem.Song && it.track.video })
    }

    @Test fun search() {
        val root = load("search.json")
        val items = YtmParser.searchItems(root)
        assertTrue("songs", items.any { it is YtmItem.Song && !it.track.video })
        assertTrue("videos", items.any { it is YtmItem.Song && it.track.video })
        assertTrue("pages", items.any { it is YtmItem.Page })
        assertTrue("filter chips", YtmParser.searchChips(root).keys.containsAll(listOf("Songs", "Videos", "Albums")))
    }

    @Test fun filteredSongs() {
        val items = YtmParser.searchItems(load("search_songs.json")).filterIsInstance<YtmItem.Song>()
        assertTrue(items.size >= 10)
        assertTrue("song filter returns songs", items.count { !it.track.video } >= items.size - 1)
    }

    @Test fun radio() {
        val tracks = YtmParser.panelTracks(load("next.json"))
        assertTrue(tracks.size >= 20)
        assertTrue("artists linked", tracks.count { it.artistId != null } >= tracks.size / 2)
    }

    @Test fun albumPage() {
        val root = load("album.json")
        val header = YtmParser.header(root)
        assertNotNull(header?.title)
        val tracks = root.findAllRows().mapNotNull { (YtmParser.responsive(it) as? YtmItem.Song)?.track }
        assertTrue(tracks.size >= 3)
        assertTrue("durations parsed", tracks.all { it.durationMs > 0 })
    }

    @Test fun artistPage() {
        val shelves = YtmParser.shelves(load("artist.json"))
        assertTrue("top songs", shelves.any { s -> s.items.isNotEmpty() && s.items.all { it is YtmItem.Song } })
        assertTrue("albums etc.", shelves.any { s -> s.items.any { it is YtmItem.Page } })
    }

    @Test fun playlistPage() {
        val tracks = load("playlist.json").findAllRows().mapNotNull { (YtmParser.responsive(it) as? YtmItem.Song)?.track }
        assertTrue(tracks.size >= 50)
    }

    private fun JsonElement.findAllRows(): List<JsonElement> {
        val out = ArrayList<JsonElement>()
        fun walk(e: JsonElement) {
            when (e) {
                is kotlinx.serialization.json.JsonObject -> for ((k, v) in e) { if (k == "musicResponsiveListItemRenderer") out += v; walk(v) }
                is kotlinx.serialization.json.JsonArray -> e.forEach(::walk)
                else -> {}
            }
        }
        walk(this)
        return out
    }

    companion object {
        /**
         * Recorded YouTube Music / Spotify responses (not in git: they're large and change often).
         * Put them in `test-fixtures/ytm` at the project root; tests that need them are skipped otherwise.
         * Unit tests run from the `app/` folder.
         */
        const val DEFAULT_DIR = "../test-fixtures/ytm"
    }
}
