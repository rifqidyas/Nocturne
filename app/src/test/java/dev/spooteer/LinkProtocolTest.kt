package dev.spooteer

import dev.spooteer.data.connect.DeviceLink
import dev.spooteer.data.connect.LinkMessage
import dev.spooteer.data.connect.LinkPeer
import dev.spooteer.data.connect.LinkProtocol
import dev.spooteer.data.connect.LinkState
import dev.spooteer.data.connect.Pairing
import dev.spooteer.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun tamperedMessagesAreRejected() {
        val line = LinkProtocol.seal(key, LinkMessage(type = "cmd", from = "a", cmd = "next"))
        val bytes = java.util.Base64.getDecoder().decode(line)
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        assertNull(LinkProtocol.open(key, java.util.Base64.getEncoder().encodeToString(bytes)))
        val msg = LinkMessage(type = "cmd", from = "a", cmd = "next", at = 1_000_000_000)
        assertTrue(LinkProtocol.isFresh(msg, now = 1_000_000_000 + 60_000))
        assertFalse(LinkProtocol.isFresh(msg, now = 1_000_000_000 + 60 * 60_000))
    }

    @Test fun pairingSurvivesTheQrCode() {
        val p = Pairing(id = "abc_-9", name = "LAPTOP RIFQI & co", key = key, hosts = listOf("192.168.1.5", "10.0.0.2"), port = 47318)
        assertEquals(p, LinkProtocol.parsePairing(LinkProtocol.pairingUri(p)))
        assertNull(LinkProtocol.parsePairing("https://example.com"))
        assertNull(LinkProtocol.parsePairing("nocturne://link?v=1&id=x&k=short"))
    }

    /** Handing over with shuffle on: what was played first, then the songs in their shuffled order. */
    @Test fun queueIsHandedOverInPlayOrder() {
        val songs = (0..5).map { Track("t$it", "$it", listOf("a")) }
        val (queue, index) = DeviceLink.playOrder(songs, index = 4, shuffle = true, upcoming = listOf(1, 5, 0))
        assertEquals(listOf("t2", "t3", "t4", "t1", "t5", "t0"), queue.map { it.id })
        assertEquals("t4", queue[index].id)
        assertEquals(songs to 4, DeviceLink.playOrder(songs, index = 4, shuffle = false, upcoming = listOf(5)))
        assertEquals("t5", DeviceLink.playOrder(songs, index = 9, shuffle = true, upcoming = listOf(9)).let { (q, i) -> q[i].id })
    }

    @Test fun positionCountsOnWhilePlaying() {
        val s = LinkState(track = Track("yt:a", "t", listOf("a")), playing = true, positionMs = 10_000, durationMs = 60_000)
        val peer = LinkPeer("id", "Laptop", "windows", true, s, stateAt = 1_000)
        assertEquals(15_000, peer.positionAt(6_000))
        assertEquals(60_000, peer.positionAt(500_000))
        assertEquals(10_000, peer.copy(state = s.copy(playing = false)).positionAt(6_000))
    }
}
