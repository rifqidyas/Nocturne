package dev.spooteer

import android.content.Context
import dev.spooteer.data.connect.DeviceLink
import dev.spooteer.data.connect.LinkMessage
import dev.spooteer.data.connect.LinkPeer
import dev.spooteer.data.connect.LinkProblem
import dev.spooteer.data.connect.LinkProtocol
import dev.spooteer.data.connect.LinkState
import dev.spooteer.data.local.SecureStore
import dev.spooteer.data.model.Track
import dev.spooteer.playback.PlayerController
import dev.spooteer.playback.PlayerUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

/**
 * "Hubungkan perangkat" for real: a phone side and a Windows side on this computer, connected
 * through a stand-in for the Wi-Fi that can fail in the ways a real one does.
 */
class DeviceLinkTest {
    /** Passes everything on, until told otherwise. */
    private class Wifi(private val to: Int) {
        private val server = ServerSocket(0)
        val port: Int get() = server.localPort
        val connections = AtomicInteger()
        /** Out of range: nothing arrives any more, and nobody is told. */
        @Volatile var lost = false
        /** Stalls: what is sent arrives once this is off again. */
        @Volatile var held = false
        @Volatile var closed = false

        init { thread { while (true) {
            val a = runCatching { server.accept() }.getOrNull() ?: break
            if (closed) { a.close(); continue }
            connections.incrementAndGet()
            val b = runCatching { Socket("127.0.0.1", to) }.getOrNull()
            if (b == null) a.close() else { pump(a, b); pump(b, a) }
        } } }

        private fun pump(from: Socket, into: Socket) = thread {
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = runCatching { from.getInputStream().read(buf) }.getOrDefault(-1)
                while (held) Thread.sleep(20)
                if (lost) { if (n < 0) return@thread else continue }
                if (n < 0 || runCatching { into.getOutputStream().write(buf, 0, n) }.isFailure) break
            }
            runCatching { from.close() }; runCatching { into.close() }
        }

        private fun thread(block: () -> Unit) { Thread(block).apply { isDaemon = true }.start() }
    }

    private fun context(): Context {
        val dir = Files.createTempDirectory("nocturne-link").toFile()
        return Context(File(dir, "files").apply { mkdirs() }, File(dir, "cache").apply { mkdirs() })
    }

    /** A player showing [ui] without loading any music. */
    private fun PlayerController.show(ui: PlayerUi) {
        val flow = PlayerController::class.java.getDeclaredField("_ui").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (flow.get(this) as MutableStateFlow<PlayerUi>).value = ui
        PlayerController::class.java.getDeclaredField("playWhenReady").apply { isAccessible = true }.setBoolean(this, ui.isPlaying)
    }

    private val songs = (1..40).map { Track("test:$it", "Song $it", listOf("Artist $it"), durationMs = 200_000) }

    private inner class Devices {
        private val pc = context()
        val phoneContext = context()
        init { DesktopApp.container = AppContainer(pc) }
        val laptop = DeviceLink(SecureStore(pc), isWindows = true, deviceName = "LAPTOP", volumeOf = { it.volume }, setVolume = { p, v -> p.setVolume(v) })
        val phone = DeviceLink(SecureStore(phoneContext), isWindows = false, deviceName = "HP")
        val laptopPlayer = PlayerController(pc).also { it.setVolume(0f) }
        val phonePlayer = PlayerController(phoneContext).also { it.setVolume(0f) }
        val problems = ArrayList<LinkProblem.Kind>()
        private var collecting: Job? = null
        lateinit var wifi: Wifi

        suspend fun connect(scope: CoroutineScope) {
            collecting = scope.launch(start = CoroutineStart.UNDISPATCHED) { phone.problems.collect { problems += it.kind } }
            laptop.attach(laptopPlayer)
            phone.attach(phonePlayer)
            scan()
            until("connected") { peer?.connected == true && laptop.peers.value.size == 1 }
        }

        /** Scans the QR code; the phone only knows the laptop by the address of the [wifi]. */
        fun scan() {
            val code = LinkProtocol.parsePairing(LinkProtocol.pairingUri(laptop.ensurePairing()))!!
            wifi = Wifi(code.port)
            phone.pair(code.copy(hosts = listOf("127.0.0.1"), port = wifi.port))
        }

        val peer: LinkPeer? get() = phone.peers.value.firstOrNull()

        suspend fun close() {
            laptopPlayer.pause()
            phone.detach(phonePlayer); laptop.detach(laptopPlayer)
            collecting?.cancelAndJoin()
        }
    }

    private suspend fun until(what: String, ms: Long = 8_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) { assertTrue("Not in time: $what", System.currentTimeMillis() < end); delay(20) }
    }

    private fun devices(test: suspend CoroutineScope.(Devices) -> Unit) = runBlocking {
        withTimeout(60_000) { withContext(Dispatchers.Main) { val d = Devices(); try { d.connect(this); test(d) } finally { d.close() } } }
    }

    @Test fun controlsBothWays() = devices { d ->
        d.phone.command(d.peer!!.id, "shuffle")
        until("shuffle on the laptop") { d.laptopPlayer.ui.value.shuffle }
        until("shown on the phone") { d.peer?.state?.shuffle == true }
        // Quick taps: every one counts.
        repeat(5) { d.phone.command(d.peer!!.id, "repeat") }
        delay(1_000)
        assertEquals("off, all, one, off, all, one", androidx.media3.common.Player.REPEAT_MODE_ONE, d.laptopPlayer.ui.value.repeatMode)
        d.phone.command(d.peer!!.id, "volume", 500)
        until("volume") { d.laptopPlayer.volume.value == 0.5f }
        d.laptopPlayer.setVolume(0f)
        d.laptop.command(d.laptop.peers.value[0].id, "shuffle")
        until("shuffle on the phone") { d.phonePlayer.ui.value.shuffle }
        assertTrue(d.problems.isEmpty())
    }

    @Test fun handsOverTheWholeQueueWithShuffleAndRepeat() = devices { d ->
        // Shuffled: 11 plays, 3 and 7 were played, then 20, 5 and the rest.
        val upcoming = listOf(20, 5) + songs.indices.filter { it !in listOf(20, 5, 3, 7, 11) }
        d.phonePlayer.show(PlayerUi(track = songs[11], isPlaying = true, shuffle = true, repeatMode = 2, queue = songs, queueIndex = 11, upcoming = upcoming))
        d.phone.transferTo(d.peer!!.id)
        until("music on the laptop") { d.laptopPlayer.ui.value.queue.size == 40 && d.laptopPlayer.ui.value.shuffle }
        val ui = d.laptopPlayer.ui.value
        assertEquals(listOf(3, 7, 11, 20, 5).map { songs[it].id }, ui.queue.take(5).map { it.id })
        assertEquals(2, ui.repeatMode)
        until("phone paused") { !d.phonePlayer.ui.value.isPlaying && d.phone.active.value == d.peer!!.id }
    }

    @Test fun musicStaysWhenTheWifiIsGone() = devices { d ->
        d.phonePlayer.show(PlayerUi(track = songs[0], isPlaying = true, queue = songs))
        d.wifi.lost = true; d.wifi.closed = true
        d.phone.transferTo(d.peer!!.id)
        until("told the user", 5_000) { LinkProblem.Kind.STAYS_HERE in d.problems }
        assertTrue(d.phonePlayer.ui.value.isPlaying)
        assertNull(d.phone.active.value)
        until("shown as not connected", 1_000) { d.peer?.connected == false }
    }

    @Test fun songPlaysHereWhenTheLaptopIsGone() = devices { d ->
        d.phone.select(d.peer!!.id)
        d.wifi.lost = true; d.wifi.closed = true
        var playedHere = 0
        assertTrue(d.phone.routePlay(songs, 4, false) { playedHere++ })
        until("played here", 5_000) { playedHere == 1 && d.problems == listOf(LinkProblem.Kind.PLAYS_HERE) }
        assertNull(d.phone.active.value)
        assertFalse("not connected any more: the player plays by itself", d.phone.routePlay(songs, 4, false) { })
    }

    @Test fun lateCommandsAreDropped() = devices { d ->
        delay(300)
        d.wifi.held = true
        d.phone.command(d.peer!!.id, "shuffle")
        until("told the user", 5_000) { LinkProblem.Kind.NO_ANSWER in d.problems }
        delay(500)
        d.wifi.held = false
        until("connected again", 10_000) { d.peer?.connected == true }
        delay(1_000)
        assertFalse("done seconds after the tap", d.laptopPlayer.ui.value.shuffle)
    }

    @Test fun newCodeAsksToScanAgain() = devices { d ->
        d.laptop.resetPairing()
        until("asks to scan again") { d.peer?.needsScan == true }
        val before = d.wifi.connections.get()
        delay(4_000)
        assertEquals("keeps knocking", before, d.wifi.connections.get())
        d.scan()
        until("connected with the new code") { d.peer?.connected == true && d.peer?.needsScan == false }
    }

    @Test fun rebuiltScreenKeepsTheLink() = devices { d ->
        d.phone.select(d.peer!!.id)
        val connections = d.wifi.connections.get()
        val next = PlayerController(d.phoneContext)
        d.phone.attach(next)
        d.phone.detach(d.phonePlayer) // the old screen goes away after the new one came
        delay(1_500)
        assertTrue(d.peer!!.connected)
        assertEquals(d.peer!!.id, d.phone.active.value)
        assertEquals(connections, d.wifi.connections.get())
        d.phone.detach(next)
        until("gone on the laptop") { d.laptop.peers.value.isEmpty() }
    }

    @Test fun forgettingTellsTheLaptop() = devices { d ->
        d.phone.forget(d.peer!!.id)
        until("gone on the laptop", 2_000) { d.laptop.peers.value.isEmpty() }
        assertTrue(d.phone.peers.value.isEmpty())
    }

    @Test fun findsTheLaptopAtItsNewAddress() = devices { d ->
        val code = d.laptop.ensurePairing()
        if (code.hosts.isEmpty()) return@devices // no network on this computer
        // The address from the QR code is now nobody's.
        d.phone.pair(code.copy(hosts = listOf("10.255.255.1"), port = code.port))
        until("found on the Wi-Fi", 15_000) { d.peer?.connected == true }
        assertTrue(code.hosts.any { it in d.phone.pairings.value[0].hosts })
    }

    @Test fun deadExtraAddressDoesNotSlowItDown() = devices { d ->
        val code = d.laptop.ensurePairing()
        d.phone.forget(code.id)
        delay(300)
        val start = System.currentTimeMillis()
        d.phone.pair(code.copy(hosts = listOf("10.255.255.1", "127.0.0.1")))
        until("connected") { d.peer?.connected == true }
        assertTrue("took ${System.currentTimeMillis() - start} ms", System.currentTimeMillis() - start < 1_500)
    }

    // ---- By hand: other clocks, recordings and older versions ------------------------------------

    private class Wire(port: Int, private val key: String) {
        private val socket = Socket("127.0.0.1", port).apply { soTimeout = 4_000 }
        private val reader: BufferedReader = socket.getInputStream().bufferedReader()
        val sent = ArrayList<String>()
        fun send(msg: LinkMessage) = raw(LinkProtocol.seal(key, msg))
        fun raw(line: String) { if (line !in sent) sent += line; runCatching { socket.getOutputStream().write((line + "\n").toByteArray()) } }
        fun read(): String? = runCatching { reader.readLine() }.getOrNull()
        fun next(type: String): LinkMessage? { while (true) { val m = LinkProtocol.open(key, read() ?: return null) ?: return null; if (m.type == type) return m } }
        fun close() = socket.close()
    }

    @Test fun clocksMayDifferButRecordingsDoNothing() = devices { d ->
        val code = d.laptop.ensurePairing()
        val hoursAgo = System.currentTimeMillis() - 3 * 60 * 60_000L
        val wire = Wire(code.port, code.key)
        withContext(Dispatchers.IO) {
            wire.send(LinkMessage(v = 2, type = "hello", from = "other", nonce = "n1", seq = 1, at = hoursAgo))
            val hello = wire.next("hello")!!
            assertEquals("n1", hello.sid)
            wire.send(LinkMessage(v = 2, type = "state", from = "other", sid = hello.nonce, seq = 2, at = hoursAgo, state = LinkState()))
            wire.send(LinkMessage(v = 2, type = "cmd", from = "other", sid = hello.nonce, seq = 3, at = hoursAgo, id = "c1", cmd = "shuffle"))
            assertEquals("c1", wire.next("ack")!!.ref)
            Thread.sleep(200)
            withContext(Dispatchers.Main) { assertFalse("done before \"go\"", d.laptopPlayer.ui.value.shuffle) }
            wire.send(LinkMessage(v = 2, type = "go", from = "other", sid = hello.nonce, seq = 4, at = hoursAgo, ref = "c1"))
        }
        until("command done") { d.laptopPlayer.ui.value.shuffle }
        assertEquals(2, d.laptop.peers.value.size)
        withContext(Dispatchers.IO) {
            wire.sent.takeLast(2).forEach(wire::raw) // the same lines again
            Thread.sleep(500)
        }
        assertTrue(d.laptopPlayer.ui.value.shuffle)
        wire.close()
        until("gone") { d.laptop.peers.value.size == 1 }
        withContext(Dispatchers.IO) { // everything again, on a new connection
            val again = Wire(code.port, code.key)
            wire.sent.forEach(again::raw)
            Thread.sleep(800)
            again.close()
        }
        assertTrue(d.laptopPlayer.ui.value.shuffle)
        assertEquals(1, d.laptop.peers.value.size)
    }

    @Test fun strangersAreTurnedAway() = devices { d ->
        val port = d.laptop.ensurePairing().port
        withContext(Dispatchers.IO) {
            val wire = Wire(port, LinkProtocol.newKey())
            wire.send(LinkMessage(v = 2, type = "hello", from = "stranger", nonce = "n", seq = 1))
            assertEquals(LinkProtocol.REJECTED, wire.read())
            assertNull(wire.read())
        }
        assertEquals(1, d.laptop.peers.value.size)
    }

    @Test fun olderPhoneStillConnects() = devices { d ->
        val code = d.laptop.ensurePairing()
        withContext(Dispatchers.IO) {
            val wire = Wire(code.port, code.key)
            wire.send(LinkMessage(type = "hello", from = "old-phone", name = "HP lama", kind = "phone"))
            assertNotNull(wire.next("hello"))
            wire.send(LinkMessage(type = "cmd", from = "old-phone", cmd = "shuffle"))
            Thread.sleep(500)
            withContext(Dispatchers.Main) { assertTrue(d.laptop.peers.value.any { it.name == "HP lama" }) }
            wire.close()
        }
        until("command done") { d.laptopPlayer.ui.value.shuffle }
    }

    @Test fun olderLaptopStillConnects() = devices { d ->
        val key = LinkProtocol.newKey()
        val old = ServerSocket(0)
        val got = java.util.concurrent.LinkedBlockingQueue<String>()
        Thread {
            runCatching {
                val s = old.accept()
                val reader = s.getInputStream().bufferedReader()
                assertEquals("hello", LinkProtocol.open(key, reader.readLine())!!.type)
                s.getOutputStream().write((LinkProtocol.seal(key, LinkMessage(type = "hello", from = "old-laptop", name = "LAMA", kind = "windows", state = LinkState(track = songs[0], playing = true))) + "\n").toByteArray())
                while (true) LinkProtocol.open(key, reader.readLine() ?: break)?.let { got += it.type + ":" + it.cmd }
            }
        }.apply { isDaemon = true }.start()
        d.phone.pair(dev.spooteer.data.connect.Pairing("old-laptop", "LAMA", key, listOf("127.0.0.1"), old.localPort))
        until("connected") { d.phone.peers.value.any { it.id == "old-laptop" && it.connected } }
        d.phone.command("old-laptop", "toggle")
        until("command arrived") { "cmd:pause" in got }
        delay(300)
        assertTrue(d.problems.isEmpty())
        old.close()
    }
}
