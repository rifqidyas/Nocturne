package dev.spooteer

import dev.spooteer.data.spotify.SpotifyLinkImporter
import dev.spooteer.data.ytmusic.YtmAccount
import dev.spooteer.data.ytmusic.YtmItem
import dev.spooteer.data.ytmusic.YtmParser
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class YtmAccountTest {
    @Test fun sapisidHashMatchesReferenceImplementation() {
        // Reference value computed independently with Python's hashlib.sha1.
        assertEquals(
            "SAPISIDHASH 1700000000_e8c1cc95b6762563d178b77489e522334fc8e41d",
            YtmAccount.sapisidHash(1_700_000_000, "TESTSAPISID/abc", "https://music.youtube.com"),
        )
    }

    @Test fun onlySessionCookiesAreKept() {
        val parsed = YtmAccount.parseCookies("SAPISID=a/b; _ga=ads; SID=s; LOGIN_INFO=x=y; NID=tracking")
        val kept = parsed.filterKeys { it in YtmAccount.ALLOWED }
        assertEquals(setOf("SAPISID", "SID", "LOGIN_INFO"), kept.keys)
        assertEquals("x=y", kept["LOGIN_INFO"]) // values may contain '='
    }

    @Test fun sapisidFallsBackToSecureVariant() {
        assertEquals("z", YtmAccount.sapisid(mapOf("__Secure-3PAPISID" to "z")))
        assertNull(YtmAccount.sapisid(mapOf("SID" to "s")))
    }
}

class YtmLibraryParsingTest {
    @Test fun gridOfLibraryPlaylists() {
        val root = Json.parseToJsonElement("""
          {"contents":{"gridRenderer":{"items":[
            {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Playlist Saya"}]},"subtitle":{"runs":[{"text":"Playlist"}]},
              "navigationEndpoint":{"browseEndpoint":{"browseId":"VLPLmine","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_PLAYLIST"}}}}}}]}}}
        """)
        val pages = YtmParser.shelves(root).flatMap { it.items }.filterIsInstance<YtmItem.Page>()
        assertEquals("ytm:VLPLmine", pages.single().ref.id)
    }

    @Test fun accountMenu() {
        val root = Json.parseToJsonElement("""
          {"actions":[{"openPopupAction":{"popup":{"multiPageMenuRenderer":{"header":{"activeAccountHeaderRenderer":{
            "accountName":{"runs":[{"text":"Nama Saya"}]},"channelHandle":{"runs":[{"text":"@saya"}]},
            "accountPhoto":{"thumbnails":[{"url":"https://yt3.ggpht.com/p=s88-c-k","width":88}]}}}}}}}]}
        """)
        val (name, photo, handle) = YtmParser.account(root)!!
        assertEquals("Nama Saya", name)
        assertEquals("@saya", handle)
        assertTrue(photo!!.endsWith("=s544"))
    }
}

class SearchPagingTest {
    @Test fun continuationTokenFromBothShapes() {
        val a = Json.parseToJsonElement("""{"x":{"continuations":[{"nextContinuationData":{"continuation":"TOKEN_A"}}]}}""")
        val b = Json.parseToJsonElement("""{"x":{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"TOKEN_B"}}}}}""")
        assertEquals("TOKEN_A", YtmParser.continuation(a))
        assertEquals("TOKEN_B", YtmParser.continuation(b))
        assertNull(YtmParser.continuation(Json.parseToJsonElement("""{"x":1}""")))
    }

    /** Recorded "Songs" search (page 1) and its next page from music.youtube.com (skipped if absent). */
    @Test fun recordedSongsPages() {
        val first = File(YtmParserRecordedTest.DEFAULT_DIR, "search_songs.json")
        val next = File(YtmParserRecordedTest.DEFAULT_DIR, "search_songs_cont.json")
        assumeTrue(first.exists() && next.exists())
        assertTrue(YtmParser.continuation(Json.parseToJsonElement(first.readText())) != null)
        val root = Json.parseToJsonElement(next.readText())
        val songs = YtmParser.searchItems(root).filterIsInstance<YtmItem.Song>()
        assertEquals(20, songs.size)
        assertTrue(songs.all { it.track.title.isNotBlank() && it.track.artworkUrl != null })
        assertTrue(YtmParser.continuation(root) != null) // and there is a page after this one
    }
}

class SpotifyLinkTest {
    @Test fun coverUpscaledTo640() {
        assertEquals("https://image-cdn-ak.spotifycdn.com/image/ab67616d0000b273abc",
            SpotifyLinkImporter.largeCover("https://image-cdn-ak.spotifycdn.com/image/ab67616d00001e02abc"))
    }

    @Test fun parsesShareLinks() {
        assertEquals(SpotifyLinkImporter.Link("playlist", "37i9dQZF1DXcBWIGoYBM5M"),
            SpotifyLinkImporter.parseLink("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc123"))
        assertEquals(SpotifyLinkImporter.Link("album", "4aawyAB9vmqN3uQ7FjRGTy"),
            SpotifyLinkImporter.parseLink("https://open.spotify.com/intl-id/album/4aawyAB9vmqN3uQ7FjRGTy"))
        assertEquals(SpotifyLinkImporter.Link("playlist", "37i9dQZF1DXcBWIGoYBM5M"),
            SpotifyLinkImporter.parseLink("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"))
        assertNull(SpotifyLinkImporter.parseLink("https://example.com/not-spotify"))
    }

    @Test fun parsesSyntheticEmbed() {
        val html = """<html><script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"state":{"data":{"entity":{"name":"Daftar Saya",
              "coverArt":{"sources":[{"url":"https://i.scdn.co/image/small","width":64},{"url":"https://i.scdn.co/image/big","width":640}]},
              "trackList":[
                {"uri":"spotify:track:AAA","title":"Lagu Satu","subtitle":"Artis A, Artis B","duration":200000,"isExplicit":false},
                {"uri":"spotify:episode:EEE","title":"Podcast","subtitle":"Siaran","duration":1},
                {"uri":"spotify:track:BBB","title":"Lagu Dua","subtitle":"Artis C","duration":180500,"isExplicit":true}]}}}}}}
            </script></html>"""
        val p = SpotifyLinkImporter.parseEmbed(html, SpotifyLinkImporter.Link("playlist", "X"))!!
        assertEquals("Daftar Saya", p.name)
        assertEquals("https://i.scdn.co/image/big", p.artworkUrl)
        assertEquals(listOf("sp:AAA", "sp:BBB"), p.tracks.map { it.id }) // podcast episode skipped
        assertEquals(listOf("Artis A", "Artis B"), p.tracks[0].artists)
        assertTrue(p.tracks[1].explicit)
        assertFalse(p.tracks[0].explicit)
    }

    @Test fun keepsSpotifyOrderDuplicatesOwnerAndFlagsTruncation() {
        fun embed(n: Int, dupFirst: Boolean) = """<script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"state":{"data":{"entity":{"name":"Gaming","subtitle":"kEeP","trackList":[
            ${(1..n).joinToString(",") { i -> val id = if (dupFirst && i == 2) 1 else i
                """{"uri":"spotify:track:T$id","title":"Lagu $id","subtitle":"A","duration":1000}""" }}
            ]}}}}}}</script>"""
        val small = SpotifyLinkImporter.parseEmbed(embed(5, dupFirst = true), SpotifyLinkImporter.Link("playlist", "X"))!!
        assertEquals(listOf("sp:T1", "sp:T1", "sp:T3", "sp:T4", "sp:T5"), small.tracks.map { it.id }) // listed twice on Spotify = twice here
        assertEquals("kEeP", small.owner)
        assertFalse(small.truncated)
        assertTrue(SpotifyLinkImporter.parseEmbed(embed(100, false), SpotifyLinkImporter.Link("playlist", "X"))!!.truncated)
    }

    /** Real embed page data recorded from open.spotify.com on 2026-11-26 (skipped if absent). */
    @Test fun parsesRecordedEmbed() {
        val f = File(YtmParserRecordedTest.DEFAULT_DIR, "sp_embed_37i9dQZF1DXcBWIGoYBM5M.json")
        assumeTrue(f.exists())
        val html = """<script id="__NEXT_DATA__" type="application/json">${f.readText()}</script>"""
        val p = SpotifyLinkImporter.parseEmbed(html, SpotifyLinkImporter.Link("playlist", "37i9dQZF1DXcBWIGoYBM5M"))!!
        assertEquals(50, p.tracks.size)
        assertTrue(p.tracks.all { it.title.isNotBlank() && it.artists.isNotEmpty() && it.durationMs > 0 })
    }
}
