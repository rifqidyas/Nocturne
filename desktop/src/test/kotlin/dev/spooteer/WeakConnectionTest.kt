package dev.spooteer

import android.content.Context
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.match.TrackMatcher
import dev.spooteer.data.model.Track
import dev.spooteer.data.source.Trouble
import dev.spooteer.data.youtube.NewPipeDownloader
import dev.spooteer.data.youtube.YouTubeAudioProvider
import dev.spooteer.data.youtube.YouTubeMusicMetadataProvider
import dev.spooteer.data.ytmusic.InnerTube
import dev.spooteer.data.ytmusic.SearchFilter
import dev.spooteer.data.ytmusic.YtMusicProvider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.io.IOException

/** Slow internet while matching a Spotify song: "couldn't ask" used to count as "not on YouTube Music". */
class WeakConnectionTest {
    @get:Rule val tmp = TemporaryFolder()
    private var fault: (() -> Throwable)? = null
    private var code = 0
    private val http = OkHttpClient.Builder().addInterceptor { c ->
        fault?.let { throw it() }
        Response.Builder().request(c.request()).protocol(Protocol.HTTP_2).code(code).message("x").body("{}".toResponseBody(null)).build()
    }.build()
    private val song = Track("sp:abc", "Gajah", listOf("Tulus"), durationMs = 200_000)

    @Test fun aFailedSearchNeverMarksASongMissing() = runBlocking {
        NewPipe.init(NewPipeDownloader(http), Localization("id", "ID"), ContentCountry("ID"))
        val music = YtMusicProvider(InnerTube(http, "id", "ID"), YouTubeMusicMetadataProvider())
        val store = LocalStore(Context(tmp.newFolder(), tmp.newFolder()))
        val matcher = TrackMatcher({ q, f -> music.searchPage(q, f, null).results.let { it.tracks + it.videos } }, store, { music.askSongInfo(it) })
        suspend fun check(name: String, expected: Trouble) {
            val e = runCatching { matcher.match(song) }.exceptionOrNull()
            assertTrue("$name: an error, not \"missing\"", e != null); assertEquals(name, expected, Trouble.of(e)); assertFalse(name, store.isUnavailable(song.id))
            assertTrue(name, runCatching { music.search("tulus") }.isFailure); assertTrue(name, runCatching { music.searchPage("tulus", SearchFilter.ALBUMS, null) }.isFailure)
        }
        for (e in listOf<() -> Throwable>({ java.net.SocketTimeoutException("timeout") }, { java.net.UnknownHostException("x") }, { java.net.ProtocolException("unexpected end of stream") },
            { okhttp3.internal.http2.StreamResetException(okhttp3.internal.http2.ErrorCode.CANCEL) }, { IOException("unexpected end of stream") })) { fault = e; check("${e()}", Trouble.CONNECTION) }
        fault = null; code = 503; check("503", Trouble.BUSY)
    }

    /** YouTube answers "Sign in to confirm that you're not a bot": recognised, and it starts the pause. */
    @Test fun aRefusedLookupStartsThePause() = runBlocking {
        var asked = 0
        val refusing = OkHttpClient.Builder().addInterceptor { c ->
            asked++
            val body = if ("/player" in c.request().url.encodedPath) """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm that you\u2019re not a bot"},"responseContext":{"visitorData":"v"}}"""
            else """{"responseContext":{"visitorData":"v"}}"""
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_2).code(200).message("OK").header("Content-Type", "application/json").body(body.padEnd(200).toResponseBody(null)).build()
        }.build()
        NewPipe.init(NewPipeDownloader(refusing), Localization("id", "ID"), ContentCountry("ID"))
        val audio = YouTubeAudioProvider(cachedMatch = { "aaaaaaaaaaa" })
        assertEquals(0, audio.pause.leftMs)
        val e = runCatching { audio.resolve(song, true) }.exceptionOrNull()
        assertEquals("$e", Trouble.REFUSED, Trouble.of(e)); assertTrue(audio.pause.leftMs in 9_000..10_000); assertTrue("asked $asked", asked in 1..3)
    }

    @Test fun aSongThatReallyIsntThereIsMarked() = runBlocking {
        val store = LocalStore(Context(tmp.newFolder(), tmp.newFolder())); var down = false
        val matcher = TrackMatcher({ _, _ -> emptyList() }, store, { if (down) throw java.net.SocketTimeoutException() else null })
        assertNull(matcher.match(song)); assertTrue(store.isUnavailable(song.id))
        // Found earlier, not in today's results, and the check of that earlier one can't get through: not missing.
        store.setVerifiedMatch(song.id, "vid"); down = true
        assertTrue(runCatching { matcher.match(song) }.isFailure); assertFalse(store.isUnavailable(song.id)); assertEquals("vid", store.state.value.matches[song.id])
    }

    @Test fun wronglyMissingSongsAreLookedForAgainAfterTheUpdate() {
        fun from(version: Int) = LocalStore(Context(tmp.newFolder(), tmp.newFolder())).apply {
            upgradeMatchRules(version); setVerifiedMatch("sp:a", "va"); setVerifiedMatch("sp:m", "vm", manual = true); markUnavailable("sp:x"); assertTrue(upgradeMatchRules(TrackMatcher.RULES_VERSION))
        }.state.value
        from(3).let { assertTrue(it.unavailable.isEmpty()); assertEquals(setOf("sp:a", "sp:m"), it.verifiedMatches) }
        from(2).let { assertTrue(it.unavailable.isEmpty()); assertEquals("1.6.0: older rules, checked again", setOf("sp:m"), it.verifiedMatches) }
    }
}
