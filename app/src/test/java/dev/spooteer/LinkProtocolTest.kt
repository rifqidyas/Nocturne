package dev.spooteer

import dev.spooteer.data.connect.LinkMessage
import dev.spooteer.data.connect.LinkPeer
import dev.spooteer.data.connect.LinkProtocol
import dev.spooteer.data.connect.LinkState
import dev.spooteer.data.connect.Pairing
import dev.spooteer.data.connect.Via
import dev.spooteer.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkProtocolTest {
    private val key = LinkProtocol.newKey()

    @Test fun sealedMessageOpensWithSameKeyOnly() {
        val msg = LinkMessage(type = "take", from = "phone", queue = listOf(Track("yt:abc", "Song", listOf("Artist"), durationMs = 1000)), index = 0, positionMs = 42)
        val line = LinkProtocol.seal(key, msg)
        assertTrue('\n' !in line)
        assertEquals(msg, LinkProtocol.open(key, line))
        assertNull(LinkProtocol.open(LinkProtocol.newKey(), line))
        assertNull(LinkProtocol.open(key, "not a message"))
    }

    @Test fun tamperedOrOldMessagesAreRejected() {
        val line = LinkProtocol.seal(key, LinkMessage(type = "cmd", from = "a", cmd = "next"))
        val bytes = java.util.Base64.getDecoder().decode(line)
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        assertNull(LinkProtocol.open(key, java.util.Base64.getEncoder().encodeToString(bytes)))
        val old = LinkProtocol.seal(key, LinkMessage(type = "cmd", from = "a", cmd = "next", at = System.currentTimeMillis() - 60 * 60_000L))
        assertNull(LinkProtocol.open(key, old))
    }

    @Test fun pairingSurvivesTheQrCode() {
        val p = Pairing(id = "abc_-9", name = "LAPTOP RIFQI & co", key = key, hosts = listOf("192.168.1.5", "10.0.0.2"), port = 47318)
        assertEquals(p, LinkProtocol.parsePairing(LinkProtocol.pairingUri(p)))
        assertNull(LinkProtocol.parsePairing("https://example.com"))
        assertNull(LinkProtocol.parsePairing("nocturne://link?v=1&id=x&k=short"))
    }

    @Test fun topicComesFromTheKey() {
        assertEquals(LinkProtocol.topic(key), LinkProtocol.topic(key))
        assertNotEquals(LinkProtocol.topic(key), LinkProtocol.topic(LinkProtocol.newKey()))
        assertTrue(LinkProtocol.topic(key).startsWith("nocturne-link-"))
    }

    @Test fun relayMessagesStaySmall() {
        // A hand-over through the relay carries 15 songs; ntfy keeps messages up to 4 KB.
        val songs = (1..15).map {
            Track("sp:${"x".repeat(22)}$it", "A fairly long song title number $it", listOf("Some Artist", "Another One"),
                album = "An album name", artworkUrl = "https://i.scdn.co/image/ab67616d0000b273${"f".repeat(24)}$it", durationMs = 215_000)
        }
        val line = LinkProtocol.seal(key, LinkMessage(type = "take", from = "phone-id-123", queue = songs, index = 0, positionMs = 12_345))
        assertTrue("${line.length} bytes", line.length < 3800)
    }

    @Test fun positionCountsOnWhilePlaying() {
        val s = LinkState(track = Track("yt:a", "t", listOf("a")), playing = true, positionMs = 10_000, durationMs = 60_000)
        val peer = LinkPeer("id", "Laptop", "windows", Via.LAN, s, stateAt = 1_000)
        assertEquals(15_000, peer.positionAt(6_000))
        assertEquals(60_000, peer.positionAt(500_000))
        assertEquals(10_000, peer.copy(state = s.copy(playing = false)).positionAt(6_000))
    }
}
