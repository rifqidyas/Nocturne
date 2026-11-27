package dev.spooteer

import dev.spooteer.data.lyrics.LrcLibProvider
import dev.spooteer.data.model.Track
import dev.spooteer.data.youtube.upscaleArtwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class LrcParserTest {
    @Test fun parsesCentisecondsAndMilliseconds() {
        val lines = LrcLibProvider.parseLrc("[00:01.50]first\n[01:02.345]second")
        assertEquals(listOf(1500L, 62345L), lines.map { it.timeMs })
        assertEquals(listOf("first", "second"), lines.map { it.text })
    }

    @Test fun repeatedTimestampsOnOneLineProduceSortedEntries() {
        val lines = LrcLibProvider.parseLrc("[00:30.00][00:10.00]chorus")
        assertEquals(listOf(10_000L, 30_000L), lines.map { it.timeMs })
        assertTrue(lines.all { it.text == "chorus" })
    }

    @Test fun ignoresMetadataAndBlankLines() {
        val lines = LrcLibProvider.parseLrc("[ar:Someone]\n\n[00:05]hello\nno tag here")
        assertEquals(1, lines.size)
        assertEquals(5_000L, lines[0].timeMs)
    }

    @Test fun keepsEmptyInstrumentalLines() {
        val lines = LrcLibProvider.parseLrc("[00:05.00]\n[00:07.00]next")
        assertEquals(listOf("", "next"), lines.map { it.text })
    }
}

class ArtworkTest {
    @Test fun upscalesGoogleUserContentSizes() {
        val url = "https://lh3.googleusercontent.com/abc=w120-h120-l90-rj"
        assertEquals("https://lh3.googleusercontent.com/abc=w544-h544-l90-rj", upscaleArtwork(url))
    }

    @Test fun upscalesSquareSizeParam() {
        assertEquals("https://yt3.ggpht.com/x=s544", upscaleArtwork("https://yt3.ggpht.com/x=s88-c-k-c0x00ffffff-no-rj"))
    }

    @Test fun upgradesYtimgDefaultThumbnail() {
        assertEquals("https://i.ytimg.com/vi/ID/hqdefault.jpg", upscaleArtwork("https://i.ytimg.com/vi/ID/default.jpg"))
    }

    @Test fun leavesOtherUrlsAlone() {
        val url = "https://i.scdn.co/image/ab67616d0000b273"
        assertEquals(url, upscaleArtwork(url))
    }
}

class ContainerHelpersTest {
    @Test fun mapsLegacyIndonesianCode() {
        assertEquals("id", AppContainer.youtubeLanguage(Locale("in", "ID")))
        assertEquals("he", AppContainer.youtubeLanguage(Locale("iw")))
        assertEquals("en", AppContainer.youtubeLanguage(Locale("")))
        assertEquals("ja", AppContainer.youtubeLanguage(Locale("ja", "JP")))
    }

    @Test fun cacheKeySeparatesQualities() {
        assertEquals("sp:1@v1#hq", AppContainer.cacheKey("sp:1", true, "v1"))
        assertEquals("sp:1@v1#std", AppContainer.cacheKey("sp:1", false, "v1"))
        assertEquals("yt:1#std", AppContainer.cacheKey("yt:1", false))
    }

    @Test fun trackIdHelpers() {
        val t = Track("yt:abc123", "Title", listOf("A", "B"))
        assertTrue(t.isYouTube)
        assertEquals("abc123", t.sourceId)
        assertEquals("A, B", t.artistLine)
    }
}
