package dev.spooteer

import dev.spooteer.data.model.Track
import dev.spooteer.data.together.ListenTogether
import dev.spooteer.data.together.TogetherMessage
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ListenTogetherTest {
    private val song = Track("yt:dQw4w9WgXcQ", "Song", listOf("Artist"), artworkUrl = "https://example.invalid/a.jpg", durationMs = 213_000)

    @Test fun codesAreSixUnambiguousCharacters() {
        repeat(200) {
            val code = ListenTogether.randomId(6)
            assertEquals(6, code.length)
            assertTrue(ListenTogether.isValidCode(code))
            assertFalse(code.any { it in "01OI" })
        }
    }

    @Test fun typedCodesAreCleanedUp() {
        assertEquals("ABC234", ListenTogether.normalize("abc 234"))
        assertEquals("ABC234", ListenTogether.normalize("ABC-234-XYZ"))
        assertTrue(ListenTogether.isValidCode("abc-234"))
        assertFalse(ListenTogether.isValidCode("ABC10O")) // 0/1/O never appear in codes
        assertFalse(ListenTogether.isValidCode("ABC"))
    }

    @Test fun relayStreamLinesAreParsed() {
        val msg = TogetherMessage(type = "state", track = song, playing = true, positionMs = 42_000, sentAt = 1_700_000_000_000, from = "HOST")
        val inner = ListenTogether.encode(msg).replace("\\", "\\\\").replace("\"", "\\\"")
        val line = """{"id":"abc123","time":1700000000,"event":"message","topic":"t","message":"$inner"}"""
        val (id, parsed) = ListenTogether.parseRelayLine(line)!!
        assertEquals("abc123", id)
        assertEquals(msg, parsed)
        assertNull(ListenTogether.parseRelayLine("""{"id":"k","time":1,"event":"keepalive","topic":"t"}"""))
        assertNull(ListenTogether.parseRelayLine("""{"id":"x","event":"message","message":"not json"}"""))
    }

    /** Live round trip through the real relay, like two phones would do. Skipped offline. */
    @Test fun messageRoundTripsThroughRelay() {
        val http = OkHttpClient()
        val topic = ListenTogether.topic("TEST" + ListenTogether.randomId(6))
        val sent = TogetherMessage(type = "state", track = song, playing = false, positionMs = 1234, sentAt = 1L, from = "TESTER")
        val posted = runCatching {
            http.newCall(Request.Builder().url("${ListenTogether.RELAY}/$topic")
                .post(ListenTogether.encode(sent).toRequestBody("text/plain".toMediaType())).build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)
        assumeTrue("relay not reachable", posted)
        // The relay stores new messages in batches (about a second), so poll a few times.
        var got: Pair<String, TogetherMessage>? = null
        repeat(10) {
            if (got != null) return@repeat
            Thread.sleep(500)
            val body = http.newCall(Request.Builder().url("${ListenTogether.RELAY}/$topic/json?poll=1&since=all").build())
                .execute().use { it.body!!.string() }
            got = body.lineSequence().mapNotNull(ListenTogether::parseRelayLine).lastOrNull()
        }
        assertNotNull(got)
        assertEquals(sent, got!!.second)
    }
}
