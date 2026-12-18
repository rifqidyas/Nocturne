package dev.spooteer

import dev.spooteer.data.match.MatchScoring
import dev.spooteer.data.model.Track
import dev.spooteer.data.ytmusic.YtmItem
import dev.spooteer.data.ytmusic.YtmParser
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class CacheKeyTest {
    @Test fun spotifySongKeyFollowsTheMatchedVideo() {
        val a = AppContainer.cacheKey("sp:10ym", true, "IJI5c2vuHqc")
        val b = AppContainer.cacheKey("sp:10ym", true, "w96pv9sAh_I")
        assertTrue(a != b) // another match = another cache entry, never the old audio
        assertEquals("IJI5c2vuHqc", AppContainer.videoOfKey(a))
        assertFalse(AppContainer.isLegacySpotifyKey(a))
    }

    @Test fun unknownMatchNeverReusesCache() {
        val p1 = AppContainer.cacheKey("sp:x", true, null)
        val p2 = AppContainer.cacheKey("sp:x", true, null)
        assertTrue(p1 != p2)
        assertNull(AppContainer.videoOfKey(p1))
    }

    @Test fun oldKeysAreRecognisedAndYouTubeKeysUnchanged() {
        assertTrue(AppContainer.isLegacySpotifyKey("sp:10ymZxp62DEP4I9DzgHgwc#hq"))   // as found on the phone
        assertTrue(AppContainer.isLegacySpotifyKey("sp:10ymZxp62DEP4I9DzgHgwc#hq#video"))
        assertEquals("yt:abc#hq", AppContainer.cacheKey("yt:abc", true, "ignored"))
        assertFalse(AppContainer.isLegacySpotifyKey("yt:abc#hq"))
    }
}

class TrackMatcherTest {
    private fun t(title: String, artist: String, secs: Int) = Track("sp:x", title, listOf(artist), durationMs = secs * 1000L)
    private fun yt(id: String, title: String, artist: String, secs: Int, video: Boolean = false) =
        Track("yt:$id", title, listOf(artist), durationMs = secs * 1000L, video = video)

    @Test fun coreTitleDropsBracketedExtras() {
        assertEquals("Legacy", MatchScoring.core("Legacy (DMC5 Main Theme)"))
        assertEquals("WELCOME TO CHINA", MatchScoring.core("WELCOME TO CHINA <許都侵攻戦>"))
        assertEquals("Legacy Kota Suzuki", MatchScoring.query(t("Legacy (DMC5 Main Theme)", "Kota Suzuki", 186)))
    }

    @Test fun differentLengthIsADifferentRecording() {
        val sp = t("Devil Trigger", "Casey Edwards", 405)
        assertFalse(MatchScoring.score(sp, yt("a", "Sin Devil Trigger", "Casey Edwards", 361), 0).accepted)
        assertTrue(MatchScoring.score(sp, yt("b", "Devil Trigger", "Casey Edwards", 406), 0).accepted)
    }

    @Test fun otherVersionIsRejectedEvenWithSimilarLength() {
        val sp = t("Bury the Light", "Casey Edwards", 580)
        assertFalse(MatchScoring.score(sp, yt("a", "Bury the Light (Piano Version)", "Casey Edwards", 582), 0).accepted)
        assertFalse(MatchScoring.score(sp, yt("b", "Bury the Light (Remix)", "Someone", 580), 3).accepted)
    }

    /** What the phone picked for "Bury the Light": a cover with the same title and length. */
    @Test fun coverBySomeoneElseIsRejected() {
        val sp = t("Bury the Light", "Casey Edwards", 580)
        val cover = yt("qKn2lPyAyqQ", "Bury The Light (From \"Devil May Cry 5 Special Edition\")", "Vincent Moretto", 581)
        val official = yt("pvy9km7g6fw", "Bury the Light - Vergil's battle theme from Devil May Cry 5 [OFFICIAL AUDIO]", "Casey Edwards", 581, video = true)
        assertFalse(MatchScoring.score(sp, cover, 0).accepted)
        assertEquals("yt:pvy9km7g6fw", MatchScoring.best(sp, listOf(cover, official))?.candidate?.id)
    }

    @Test fun soundtrackUploadWithSpotifysFullTitle() {
        val sp = t("Legacy (DMC5 Main Theme)", "Kota Suzuki", 186)
        // OST upload with the complete title and the same length: the same recording.
        assertTrue(MatchScoring.score(sp, yt("a", "DEVIL MAY CRY 5 OST: Legacy (DMC5 Main Theme)", "DarkVizardBerryTan", 188, video = true), 0).accepted)
        // "Long Version" (different length) and a music box version are not.
        assertFalse(MatchScoring.score(sp, yt("b", "Devil May Cry V OST - Legacy Long Version - Kota Suzuki ft. Ali Edwards", "MFSV", 190, video = true), 1).accepted)
        assertFalse(MatchScoring.score(sp, yt("c", "Legacy/Kota Suzuki feat. Ali Edwards [Music Box] (Game \"Devil May Cry 5\" Main Theme)", "R3 Music Box", 63, video = true), 2).accepted)
        // A bare title ("Bury the Light") is not specific enough for an uploader who isn't the artist.
        assertFalse(MatchScoring.score(t("Bury the Light", "Casey Edwards", 580),
            yt("d", "Bury the Light", "Some Uploader", 581, video = true), 0).accepted)
    }

    @Test fun differentScriptNamesStillMatch() {
        // 山田 玄紀 on Spotify = Haruki Yamada on YouTube Music.
        val sp = t("THEME OF LU BU - DW ORIGINS MIX", "山田 玄紀", 176)
        assertTrue(MatchScoring.score(sp, yt("a", "THEME OF LU BU -DW ORIGINS MIX-", "Haruki Yamada", 177), 0).accepted)
    }

    @Test fun bracketedPartMustMatchToo() {
        val sp = t("Main Theme (From \"Harvest Moon, Back to Nature\")", "Arcade Player", 51)
        assertFalse(MatchScoring.score(sp, yt("a", "Boss Theme (From \"Mega Man VI\")", "Arcade Player", 51), 0).accepted)
        assertTrue(MatchScoring.score(sp, yt("b", "Main Theme (From \"Harvest Moon, Back to Nature\")", "Arcade Player", 51), 1).accepted)
    }

    /** Found in a real import: YOASOBI songs that played somebody else's version. */
    @Test fun karaokeAndCoversAreNeverTheSong() {
        val blessing = Track("sp:x", "祝福", listOf("YOASOBI"), durationMs = 192_400)
        val karaoke = yt("k", "祝福（カラオケ）[Originally Performed By YOASOBI] - The Blessing (karaoke) [Originally Performed By YOASOBI]", "Karaoke Manekineko", 194)
        assertFalse(MatchScoring.score(blessing, karaoke, 0).accepted)
        assertFalse(MatchScoring.score(blessing, yt("g", "祝福 -3Key(原曲歌手:YOASOBI) - SHUKUFUKU No Guide melody Original by YOASOBI", "歌っちゃ王", 193), 0).accepted)
        // The album version is 5 s longer: still the song.
        assertEquals("yt:real", MatchScoring.best(blessing, listOf(yt("real", "祝福", "YOASOBI", 197), karaoke))!!.candidate.id)

        val comet = Track("sp:y", "優しい彗星", listOf("YOASOBI"), durationMs = 213_200)
        assertFalse(MatchScoring.score(comet, yt("c", "【求む感想】YOASOBI「優しい彗星」/歌ってみた/男性キー/BEASTERS ED", "しょーしょー", 214, video = true), 0).accepted)
        // Both artists are written in Latin letters, so they can be compared: not the same one.
        assertFalse(MatchScoring.score(comet, yt("e", "Yasashii Suisei (From \"Beastars\")", "Enmanuel D. Site", 214), 0).accepted)
        assertTrue(MatchScoring.score(comet, yt("r", "優しい彗星", "YOASOBI", 214), 0).sure)
        // Songs that are about a cover themselves.
        assertTrue(MatchScoring.score(t("Cover Me Up", "Jason Isbell", 293), yt("i", "Cover Me Up", "Jason Isbell", 293), 0).accepted)
    }

    @Test fun aReleaseBeatsASimilarUpload() {
        val eve = Track("sp:x", "EVE", listOf("山田 玄紀"), durationMs = 184_000)
        val release = MatchScoring.score(eve, yt("r", "EVE -DW ORIGINS MIX-", "Haruki Yamada", 185), 0)
        assertTrue(release.accepted); assertEquals(1, release.rank)
        assertTrue("further down the results", MatchScoring.score(eve, yt("r", "EVE -DW ORIGINS MIX-", "Haruki Yamada", 185), 7).accepted)
        assertFalse(MatchScoring.score(eve, yt("w", "THE WALL OF EVE -DW ORIGINS MIX-", "Haruki Yamada", 185), 7).accepted)
        assertFalse(MatchScoring.score(eve, yt("v", "フラットウッズのモンスターみたいに – Eve × Deu MV", "Eve", 186, video = true), 0).accepted)
    }

    @Test fun anotherPressingNeedsTheSameNameAndArtist() {
        val sp = t("Evaluasi", "Hindia", 203)
        assertTrue(MatchScoring.score(sp, yt("a", "Evaluasi", "Hindia", 197), 0).accepted)
        assertFalse(MatchScoring.score(sp, yt("b", "Evaluasi (Live)", "Hindia", 197), 0).accepted)
        assertFalse(MatchScoring.score(sp, yt("c", "Evaluasi Diri", "Hindia", 197), 0).accepted)
        assertFalse(MatchScoring.score(sp, yt("d", "Evaluasi", "Band Lain", 197), 0).accepted)
        assertFalse(MatchScoring.score(sp, yt("e", "Evaluasi", "Hindia", 220), 0).accepted)
        assertFalse(MatchScoring.score(sp, yt("f", "Evaluasi", "Hindia", 197, video = true).copy(artists = listOf("Hindia Fans")), 0).sure)
    }

    @Test fun nothingMatchingMeansNotFound() {
        val sp = t("Legacy (DMC5 Main Theme)", "Kota Suzuki", 186)
        assertNull(MatchScoring.best(sp, listOf(
            yt("a", "Legacy (from \"Devil May Cry 5\") (feat. Jeremiah Barcus)", "TeraCMusic", 165),
            yt("b", "Legacy", "Kota Hoshino", 116),
            yt("c", "Fly Me to the Moon", "Box Tree Orchestra", 211),
        )))
    }

    @Test fun crossScriptTopHitWithExactLength() {
        // Spotify shows the English title, YouTube Music the Japanese one, same recording.
        val sp = t("Proof of a Hero", "栗田博文", 267)
        assertTrue(MatchScoring.score(sp, yt("a", "英雄の証", "Hirofumi Kurita", 267), 0).accepted)
        assertFalse(MatchScoring.score(sp, yt("a", "英雄の証", "Hirofumi Kurita", 267), 4).accepted) // not a top hit
    }

    /**
     * The real "Gaming" playlist (31 songs imported from Spotify) against the real
     * YouTube Music searches recorded for each song. Skipped when the recordings are absent.
     */
    @Test fun gamingPlaylistRecorded() {
        val dir = File(YtmParserRecordedTest.DEFAULT_DIR, "match")
        val tracksFile = File(dir, "gaming_tracks.json")
        assumeTrue(tracksFile.exists())
        val json = Json { ignoreUnknownKeys = true }
        val tracks = json.decodeFromString(ListSerializer(Track.serializer()), tracksFile.readText())
        fun results(kind: String, t: Track): List<Track> {
            val f = File(dir, "m_${kind}_${t.id.removePrefix("sp:")}.json")
            return YtmParser.searchItems(Json.parseToJsonElement(f.readText())).filterIsInstance<YtmItem.Song>().map { it.track }
        }
        val picked = tracks.associate { t ->
            t.title to (MatchScoring.best(t, results("songs", t)) ?: MatchScoring.best(t, results("videos", t)))
        }
        println("---- Gaming playlist: Spotify -> YouTube Music ----")
        tracks.forEachIndexed { i, t ->
            val s = picked[t.title]
            println("%2d. %s — %s (%ds)\n    -> %s".format(i + 1, t.title, t.artistLine, t.durationMs / 1000,
                s?.let { "${it.candidate.id} ${it.candidate.title} — ${it.candidate.artistLine} (${it.candidate.durationMs / 1000}s, " +
                    "selisih ${it.durationDiff}s, artis ${if (it.artistMatch) "cocok" else "beda"}${if (it.candidate.video) ", video" else ""})" }
                    ?: "TIDAK ADA di YouTube Music"))
        }
        // Wrong songs the old matcher played must not come back.
        assertTrue(picked["Legacy (DMC5 Main Theme)"]?.candidate?.title?.contains("Fly Me", ignoreCase = true) != true)
        assertTrue(picked["Devil Trigger"]?.candidate?.title?.startsWith("Sin ", ignoreCase = true) != true)
        assertTrue(picked["Main Theme (From \"Harvest Moon, Back to Nature\")"]?.candidate?.title?.contains("Mega Man") != true)
        // Songs the old matcher got wrong are now found as the right recording.
        assertEquals("Casey Edwards", picked["Bury the Light"]?.candidate?.artists?.first())
        assertEquals("Casey Edwards", picked["Devil Trigger"]?.candidate?.artists?.first())
        // Every accepted match has (nearly) the same length as on Spotify.
        tracks.forEach { t -> picked[t.title]?.let { assertTrue("${t.title}: ${it.durationDiff}s", (it.durationDiff ?: 0) <= 6) } }
    }
}
