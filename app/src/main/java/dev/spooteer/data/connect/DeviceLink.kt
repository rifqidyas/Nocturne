package dev.spooteer.data.connect

import dev.spooteer.data.local.SecureStore
import dev.spooteer.data.model.Track
import dev.spooteer.playback.PlayerController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList

/** Another Nocturne (Windows, seen from the phone; a phone, seen from Windows). */
data class LinkPeer(
    val id: String,
    val name: String,
    /** "phone" or "windows". */
    val kind: String,
    val connected: Boolean,
    val state: LinkState?,
    /** This device's clock when [state] arrived (positions are counted on from here). */
    val stateAt: Long,
    /** Phone: the laptop made a new code, so this pairing no longer works. */
    val needsScan: Boolean = false,
) {
    val isPhone: Boolean get() = kind == "phone"

    fun positionAt(now: Long): Long {
        val s = state ?: return 0
        val p = if (s.playing && !s.buffering) s.positionMs + (now - stateAt) else s.positionMs
        return if (s.durationMs > 0) p.coerceIn(0, s.durationMs) else p.coerceAtLeast(0)
    }
}

/** Something the other device didn't do; the UI tells the user (see LinkProblemToasts). */
data class LinkProblem(val deviceName: String, val kind: Kind) {
    enum class Kind {
        /** A button press got no answer. */
        NO_ANSWER,
        /** "Putar di …" failed: the music keeps playing here. */
        STAYS_HERE,
        /** A song meant for the other device plays here instead. */
        PLAYS_HERE,
    }
}

/**
 * "Hubungkan perangkat": on the same Wi-Fi, the phone and Windows see what the other plays,
 * control it, and hand the music over ("Putar di …"). Nothing goes through a server.
 *
 * Windows shows a QR code with a secret key and its local addresses; the phone scans it once.
 * After that the phone connects straight to Windows (TCP, [LinkProtocol.DEFAULT_PORT]). When
 * Windows got another address, the phone asks for it on the Wi-Fi (UDP, same port). Every
 * message is encrypted with the key (AES-GCM), see [LinkConnection].
 *
 * While another device is [active], songs started here play there instead ([routePlay]).
 */
class DeviceLink(
    private val secure: SecureStore,
    /** Windows: listens and shows the QR code. Phone: scans and connects. */
    val isWindows: Boolean,
    private val deviceName: String,
    private val volumeOf: ((PlayerController) -> StateFlow<Float>)? = null,
    private val setVolume: ((PlayerController, Float) -> Unit)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val kind = if (isWindows) "windows" else "phone"
    val me: String = secure.get(ME) ?: LinkProtocol.newId().also { secure.put(ME, it) }

    private val _peers = MutableStateFlow<List<LinkPeer>>(emptyList())
    /** Phone: every saved laptop (connected or not). Windows: the phones connected now. */
    val peers: StateFlow<List<LinkPeer>> = _peers.asStateFlow()

    private val _active = MutableStateFlow<String?>(null)
    /** The device that plays for this one ("Memutar di …"); null = this device plays itself. */
    val active: StateFlow<String?> = _active.asStateFlow()

    private val _problems = MutableSharedFlow<LinkProblem>(extraBufferCapacity = 4)
    val problems: SharedFlow<LinkProblem> = _problems.asSharedFlow()

    private val _hostPairing = MutableStateFlow<Pairing?>(null)
    /** Windows: what the QR code holds (null until [ensurePairing]). */
    val hostPairing: StateFlow<Pairing?> = _hostPairing.asStateFlow()

    private val _pairings = MutableStateFlow(loadPairings())
    /** Phone: laptops scanned before. */
    val pairings: StateFlow<List<Pairing>> = _pairings.asStateFlow()

    private var player: PlayerController? = null
    private var running: Job? = null
    private var watching: Job? = null
    private var server: ServerSocket? = null
    private var finder: DatagramSocket? = null
    private val stateDirty = Channel<Unit>(Channel.CONFLATED)
    private val retries = HashMap<String, Channel<Unit>>()

    /** Main thread only. */
    private class Record(val id: String, var name: String, var kind: String) {
        var conn: LinkConnection? = null
        var state: LinkState? = null
        var stateAt = 0L
        var lostAt = 0L
        var needsScan = false
    }
    private val records = LinkedHashMap<String, Record>()

    // ---- Start / stop ----------------------------------------------------------------------

    /**
     * Phone: while the app is open. Windows: from start-up. With another player (Android
     * rebuilt the screen: rotation, dark mode) the connections and [active] stay as they are.
     */
    fun attach(p: PlayerController) {
        if (player === p && running != null) return
        player = p
        running?.let { job ->
            watching?.cancel()
            watching = scope.launch(job) { watchPlayer(p) }
            return
        }
        val job = SupervisorJob(scope.coroutineContext[Job])
        running = job
        watching = scope.launch(job) { watchPlayer(p) }
        scope.launch(job) { for (x in stateDirty) { sendStateToAll(); delay(350) } }
        scope.launch(job) { while (isActive) { delay(5_000); housekeeping() } }
        if (isWindows) {
            if (secure.get(KEY) != null) startHost()
        } else {
            _pairings.value.forEach { startClient(it.id) }
        }
        publishPeers()
    }

    /** [p]: the player that goes away. When a newer screen attached its own, the link stays. */
    fun detach(p: PlayerController) {
        if (player === p) stop()
    }

    private fun stop() {
        val job = running ?: return
        running = null
        watching = null
        hostJob = null
        val open = records.values.mapNotNull { it.conn }
        records.clear()
        clientJobs.clear()
        retries.clear()
        player = null
        _active.value = null
        closeServer()
        // Say goodbye (best effort), then close everything.
        scope.launch(NonCancellable) {
            open.forEach { it.bye() }
            job.cancel()
        }
        publishPeers()
    }

    private suspend fun LinkConnection.bye() {
        withTimeoutOrNull(1000) { send(LinkMessage(type = "bye", from = me)) }
        close()
    }

    private fun closeServer() {
        server?.let { s -> runCatching { s.close() } }; server = null
        finder?.let { s -> runCatching { s.close() } }; finder = null
    }

    // ---- What the UI calls -----------------------------------------------------------------

    /** Play / pause / next … on [peerId]. Updates the shown state right away (it's confirmed a moment later). */
    fun command(peerId: String, cmd: String, value: Long = 0) {
        val r = records[peerId] ?: return
        var send = cmd
        r.state?.let { s ->
            val now = System.currentTimeMillis()
            val pos = peerOf(r).positionAt(now)
            // What the button showed, not "the other way round": right even if it changed meanwhile.
            if (cmd == "toggle") send = if (s.playing || s.buffering) "pause" else "play"
            r.state = when (cmd) {
                "toggle" -> s.copy(playing = send == "play", buffering = false, positionMs = pos)
                "seek" -> s.copy(positionMs = value)
                "volume" -> s.copy(volume = value / 1000f, positionMs = pos)
                else -> s
            }
            if (r.state !== s) { r.stateAt = now; publishPeers() }
        }
        scope.launch {
            if (!deliver(r, LinkMessage(type = "cmd", from = me, cmd = send, value = value))) problem(r, LinkProblem.Kind.NO_ANSWER)
        }
    }

    /** "Putar di [peerId]": what plays here continues there; this device then controls it. */
    fun transferTo(peerId: String) {
        val r = records[peerId] ?: return
        val p = player ?: return
        val ui = p.ui.value
        val track = ui.track
        if (track == null) { _active.value = peerId; return }
        val (queue, index) = playOrder(ui.queue.ifEmpty { listOf(track) }, ui.queueIndex, ui.shuffle, ui.upcoming)
        val take = takeMessage(queue, index, p.currentPositionMs()).copy(shuffle = ui.shuffle, repeat = ui.repeatMode)
        scope.launch {
            // The music here stops only once the other device has it.
            if (deliver(r, take)) {
                player?.pause()
                _active.value = peerId
            } else problem(r, LinkProblem.Kind.STAYS_HERE)
        }
    }

    /** "Putar di perangkat ini": the music playing on [peerId] continues here. */
    fun pullHere(peerId: String) {
        _active.value = null
        val r = records[peerId] ?: return
        scope.launch {
            if (!deliver(r, LinkMessage(type = "cmd", from = me, cmd = "send"))) problem(r, LinkProblem.Kind.NO_ANSWER)
        }
    }

    /** Just control [peerId] (nothing is moved); null = control this device again. */
    fun select(peerId: String?) {
        _active.value = peerId
    }

    /**
     * Called by the player before it starts songs: while another device is active, they play
     * there instead (true = handled). [playHere] runs when that device turns out to be gone.
     */
    fun routePlay(tracks: List<Track>, startIndex: Int, shuffle: Boolean, playHere: () -> Unit): Boolean {
        val id = _active.value ?: return false
        val r = records[id]?.takeIf { it.conn != null } ?: return false
        if (tracks.isEmpty()) return false
        val msg = takeMessage(tracks, startIndex.coerceIn(tracks.indices), positionMs = 0).copy(cmd = if (shuffle) "shuffle" else null)
        player?.pause()
        scope.launch {
            if (!deliver(r, msg)) {
                if (_active.value == id) _active.value = null
                problem(r, LinkProblem.Kind.PLAYS_HERE)
                playHere()
            }
        }
        return true
    }

    @Volatile private var foreground = true

    /** Phone: the app came to the front (reconnect right away) or went to the background (try less often). */
    fun setForeground(on: Boolean) {
        foreground = on
        if (on) retries.values.forEach { it.trySend(Unit) }
    }

    /** Windows: the pairing shown as a QR code (made the first time; starts listening). */
    fun ensurePairing(): Pairing {
        if (secure.get(KEY) == null) secure.put(KEY, LinkProtocol.newKey())
        if (server == null && running != null) startHost()
        return currentPairing().also { _hostPairing.value = it }
    }

    /** Windows: a new key; every phone has to scan again. */
    fun resetPairing() {
        val p = player
        secure.put(KEY, LinkProtocol.newKey())
        records.values.forEach { it.conn?.close() }
        stop()
        if (p != null) attach(p)
        ensurePairing()
    }

    /** Phone: after scanning. Replaces an older pairing with the same laptop. */
    fun pair(p: Pairing) {
        savePairings(_pairings.value.filterNot { it.id == p.id } + p)
        drop(p.id)
        if (running != null) startClient(p.id)
        publishPeers()
    }

    /** Phone: forget a laptop. */
    fun forget(id: String) {
        savePairings(_pairings.value.filterNot { it.id == id })
        drop(id)
        if (_active.value == id) _active.value = null
        publishPeers()
    }

    private fun drop(id: String) {
        val conn = records.remove(id)?.conn
        val job = clientJobs.remove(id)
        retries.remove(id)
        scope.launch(NonCancellable) {
            conn?.bye()
            job?.cancel()
        }
    }

    // ---- This device's player ---------------------------------------------------------------

    private suspend fun watchPlayer(p: PlayerController) = coroutineScope {
        val vol = volumeOf?.invoke(p)
        launch {
            p.ui.map { listOf(it.track?.id, it.isPlaying, it.isBuffering, it.shuffle, it.repeatMode) }
                .distinctUntilChanged().collect { stateDirty.trySend(Unit) }
        }
        vol?.let { v -> launch { v.map { (it * 50).toInt() }.distinctUntilChanged().collect { stateDirty.trySend(Unit) } } }
        // Started playing here (notification, headphones …): this device is the one playing now.
        launch {
            p.ui.map { it.isPlaying }.distinctUntilChanged().collect { playing -> if (playing) _active.value = null }
        }
        // A seek: the position jumped away from where it should be.
        var lastPos = p.currentPositionMs()
        var lastAt = System.currentTimeMillis()
        var ticks = 0
        while (isActive) {
            delay(1000)
            val now = System.currentTimeMillis()
            val pos = p.currentPositionMs()
            val expected = if (p.ui.value.isPlaying) lastPos + (now - lastAt) else lastPos
            // A fresh position every 10 s keeps the other screen exact.
            if (kotlin.math.abs(pos - expected) > 2500 || ++ticks >= 10) { ticks = 0; stateDirty.trySend(Unit) }
            lastPos = pos; lastAt = now
        }
    }

    private fun stateMessage(p: PlayerController): LinkMessage {
        val ui = p.ui.value
        val pos = p.position.value
        return LinkMessage(type = "state", from = me, state = LinkState(
            track = ui.track,
            playing = ui.isPlaying,
            buffering = ui.isBuffering,
            positionMs = p.currentPositionMs(),
            durationMs = pos.durationMs.takeIf { it > 0 } ?: ui.track?.durationMs ?: 0,
            volume = volumeOf?.invoke(p)?.value,
            shuffle = ui.shuffle,
            repeat = ui.repeatMode,
        ))
    }

    private suspend fun sendStateToAll() {
        val p = player ?: return
        val msg = stateMessage(p)
        // Side by side: a phone that answers slowly doesn't hold up the others.
        records.values.mapNotNull { it.conn }.forEach { c -> scope.launch { c.send(msg) } }
    }

    private fun takeMessage(queue: List<Track>, index: Int, positionMs: Long): LinkMessage {
        val from = (index - 50).coerceAtLeast(0)
        val to = (index + 450).coerceAtMost(queue.size)
        return LinkMessage(type = "take", from = me, queue = queue.subList(from, to), index = index - from, positionMs = positionMs)
    }

    // ---- Messages from other devices --------------------------------------------------------

    private fun handle(r: Record, msg: LinkMessage) {
        msg.name?.let { r.name = it }
        msg.kind?.let { r.kind = it }
        val p = player
        when (msg.type) {
            "state", "hello" -> msg.state?.let { r.state = it; r.stateAt = System.currentTimeMillis() }
            "take" -> if (p != null) scope.launch { takeOver(p, msg) }
            "cmd" -> if (p != null) when (msg.cmd) {
                "toggle" -> p.togglePlay()
                "play" -> p.pressPlay(true)
                "pause" -> p.pressPlay(false)
                "next" -> p.next()
                "prev" -> p.previous()
                "seek" -> p.seekTo(msg.value.coerceAtLeast(0))
                "volume" -> setVolume?.invoke(p, (msg.value / 1000f).coerceIn(0f, 1f))
                "shuffle" -> p.toggleShuffle()
                "repeat" -> p.cycleRepeat()
                "send" -> if (p.ui.value.track != null) transferTo(r.id)
            }
        }
        publishPeers()
    }

    /** The other device handed its music over: it continues here. */
    private suspend fun takeOver(p: PlayerController, msg: LinkMessage) {
        val queue = msg.queue?.takeIf { it.isNotEmpty() } ?: return
        val index = msg.index.coerceIn(queue.indices)
        val got = System.currentTimeMillis()
        _active.value = null
        p.play(queue, index, shuffle = msg.cmd == "shuffle")
        msg.repeat?.let(p::setRepeat)
        val id = queue[index].id
        // (On the phone the new queue arrives a moment later.)
        withTimeoutOrNull(5_000) { while (p.ui.value.track?.id != id) delay(50) }
        if (msg.shuffle == true) p.shuffleAsIs()
        if (msg.positionMs > 1500) {
            withTimeoutOrNull(20_000) { while (p.ui.value.track?.id != id || p.ui.value.isBuffering) delay(150) }
            if (p.ui.value.track?.id == id) p.seekTo(msg.positionMs + (System.currentTimeMillis() - got))
        }
        if (!msg.playing) p.pause()
    }

    private fun upsert(id: String, name: String?, kind: String?): Record =
        records.getOrPut(id) { Record(id, name ?: "Nocturne", kind ?: "phone") }.also { r ->
            name?.let { r.name = it }; kind?.let { r.kind = it }
        }

    // ---- Sending -----------------------------------------------------------------------------

    private suspend fun deliver(r: Record, msg: LinkMessage): Boolean = r.conn?.deliver(msg) ?: false

    private fun problem(r: Record, kind: LinkProblem.Kind) { _problems.tryEmit(LinkProblem(r.name, kind)) }

    private fun hello(): LinkMessage = LinkMessage(
        type = "hello", from = me, name = deviceName, kind = kind,
        hosts = if (isWindows) localAddresses() else null,
        port = if (isWindows) server?.localPort ?: 0 else 0,
    )

    // ---- Windows: listen on the local network ------------------------------------------------

    private var hostJob: Job? = null

    private fun startHost() {
        val parent = running ?: return
        hostJob?.cancel()
        closeServer()
        val job = SupervisorJob(parent).also { hostJob = it }
        val ss = bind().also { server = it } ?: return // every port taken: tried again with the QR code
        scope.launch(job + Dispatchers.IO) {
            while (isActive) {
                val s = runCatching { ss.accept() }.getOrNull() ?: break
                val key = secure.get(KEY)
                if (key == null) s.close() else scope.launch(job) { session(s, key, expected = null) }
            }
        }
        val udp = runCatching { DatagramSocket(ss.localPort) }.getOrNull() ?: return
        finder = udp
        scope.launch(job + Dispatchers.IO) { answerFinds(udp, ss.localPort) }
    }

    /** A paired phone asks on the Wi-Fi where this laptop is now. Anyone else gets no answer. */
    private fun answerFinds(udp: DatagramSocket, port: Int) {
        val packet = DatagramPacket(ByteArray(2048), 2048)
        while (!udp.isClosed) {
            packet.length = 2048
            if (runCatching { udp.receive(packet) }.isFailure) continue
            val key = secure.get(KEY) ?: continue
            val ask = LinkProtocol.open(key, String(packet.data, 0, packet.length)) ?: continue
            if (ask.type != "find" || ask.nonce == null) continue
            val line = LinkProtocol.seal(key, LinkMessage(v = 2, type = "here", from = me, sid = ask.nonce, hosts = localAddresses(), port = port)).toByteArray()
            runCatching { udp.send(DatagramPacket(line, line.size, packet.socketAddress)) }
        }
    }

    private fun bind(): ServerSocket? {
        val saved = secure.get(PORT)?.toIntOrNull()
        for (port in (listOfNotNull(saved) + PORTS).distinct()) {
            val s = runCatching { ServerSocket().apply { bind(InetSocketAddress(port)) } }.getOrNull()
            if (s != null) { secure.put(PORT, port.toString()); return s }
        }
        return null
    }

    private fun currentPairing() = Pairing(
        id = me, name = deviceName, key = secure.get(KEY)!!, hosts = localAddresses(),
        port = server?.localPort ?: LinkProtocol.DEFAULT_PORT,
    )

    // ---- Phone: connect to each saved laptop -------------------------------------------------

    private val clientJobs = HashMap<String, Job>()

    private fun startClient(id: String) {
        val job = running ?: return
        clientJobs.remove(id)?.cancel()
        val p = _pairings.value.firstOrNull { it.id == id } ?: return
        upsert(p.id, p.name, "windows")
        val retry = Channel<Unit>(Channel.CONFLATED).also { retries[id] = it }
        clientJobs[id] = scope.launch(job) {
            var failures = 0
            while (isActive) {
                val pairing = _pairings.value.firstOrNull { it.id == id } ?: break
                val started = System.currentTimeMillis()
                val end = connect(pairing)
                val lasted = System.currentTimeMillis() - started
                val pause = when {
                    end == End.REJECTED -> {
                        failures = 0
                        records[id]?.needsScan = true
                        publishPeers()
                        10 * 60_000L
                    }
                    end == End.CLOSED && lasted > 5_000 -> { failures = 0; 500L }
                    // Less and less often: 1 s, 2 s, 4 s … (at once when the app is opened again).
                    else -> (1_000L shl (failures++).coerceAtMost(7)).coerceAtMost(if (foreground) 20_000 else 120_000)
                }
                withTimeoutOrNull(pause) { retry.receive() }
            }
        }
    }

    private suspend fun connect(p: Pairing): End {
        connectAny(p.hosts, p.port)?.let { return session(it, p.key, expected = p.id) }
        // Not where it was: the Wi-Fi may have given the laptop another address.
        val found = find(p) ?: return End.FAILED
        val socket = connectAny(found.hosts, found.port) ?: return End.FAILED
        return session(socket, p.key, expected = p.id)
    }

    private fun remember(id: String, hosts: List<String>, port: Int) {
        val old = _pairings.value.firstOrNull { it.id == id } ?: return
        val new = old.copy(hosts = hosts.distinct().take(6), port = if (port > 0) port else old.port)
        if (new != old) savePairings(_pairings.value.map { if (it.id == id) new else it })
    }

    /** Asks everyone on the Wi-Fi for laptop [p]; only it can read the question and answer it. */
    private suspend fun find(p: Pairing): Pairing? = withContext(Dispatchers.IO) {
        runCatching { DatagramSocket().use { udp -> ask(udp, p) } }.getOrNull()
    }

    private fun ask(udp: DatagramSocket, p: Pairing): Pairing? {
        udp.broadcast = true
        val nonce = LinkProtocol.newId()
        val line = LinkProtocol.seal(p.key, LinkMessage(v = 2, type = "find", from = me, nonce = nonce)).toByteArray()
        val targets = broadcastAddresses()
        val packet = DatagramPacket(ByteArray(4096), 4096)
        repeat(2) {
            for (to in targets) for (port in (listOf(p.port) + PORTS).distinct())
                runCatching { udp.send(DatagramPacket(line, line.size, to, port)) }
            val until = System.currentTimeMillis() + 800
            while (true) {
                val left = until - System.currentTimeMillis()
                if (left <= 0) break
                udp.soTimeout = left.toInt()
                packet.length = 4096
                try { udp.receive(packet) } catch (_: SocketTimeoutException) { break }
                val msg = LinkProtocol.open(p.key, String(packet.data, 0, packet.length)) ?: continue
                if (msg.type != "here" || msg.from != p.id || msg.sid != nonce || msg.port <= 0) continue
                return p.copy(hosts = (listOfNotNull(packet.address.hostAddress) + msg.hosts.orEmpty()).distinct(), port = msg.port)
            }
        }
        return null
    }

    /** The first address that answers (all are tried at once). */
    private suspend fun connectAny(hosts: List<String>, port: Int): Socket? = coroutineScope {
        if (hosts.isEmpty() || port <= 0) return@coroutineScope null
        val winner = CompletableDeferred<Socket?>()
        val open = CopyOnWriteArrayList<Socket>()
        val tries = hosts.map { h ->
            val s = Socket().also { open += it }
            launch(Dispatchers.IO) {
                val ok = runCatching { s.connect(InetSocketAddress(h, port), 2500) }.isSuccess
                if (!ok || !winner.complete(s)) runCatching { s.close() }
            }
        }
        launch { tries.joinAll(); winner.complete(null) }
        var won: Socket? = null
        try {
            winner.await().also { won = it }
        } finally {
            // Closing the others ends their wait at once (a VPN's address may never answer).
            open.forEach { if (it !== won) runCatching { it.close() } }
        }
    }

    // ---- One connection (either side) --------------------------------------------------------

    private enum class End { FAILED, REJECTED, CLOSED }

    /** [expected]: the laptop this phone connects to; null on Windows, where phones come in. */
    private suspend fun session(socket: Socket, key: String, expected: String?): End = coroutineScope {
        // The reads below wait without listening to cancellation: closing the socket ends them.
        val closer = launch { try { awaitCancellation() } finally { runCatching { socket.close() } } }
        var record: Record? = null
        var conn: LinkConnection? = null
        try {
            withContext(Dispatchers.IO) {
                socket.tcpNoDelay = true
                val c = LinkConnection(socket, key)
                conn = c
                suspend fun adopt(hello: LinkMessage): Record = withContext(Dispatchers.Main) {
                    val r = upsert(hello.from, hello.name, hello.kind)
                    r.conn?.takeIf { it !== c }?.close()
                    r.conn = c
                    r.lostAt = 0
                    r.needsScan = false
                    record = r
                    if (expected != null && !hello.hosts.isNullOrEmpty())
                        remember(expected, listOfNotNull(c.remoteAddress) + hello.hosts, hello.port)
                    handle(r, hello)
                    r
                }
                // (The player is read on the main thread: Android's media controller insists.)
                suspend fun playing() = withContext(Dispatchers.Main) { player?.let { stateMessage(it).state } }

                val r: Record
                if (expected != null) {
                    c.send(hello())
                    val first = c.readHello(answered = true)
                    if (first == null || first.from != expected) return@withContext End.FAILED
                    c.handshakeDone()
                    r = adopt(first)
                    c.send(LinkMessage(type = "state", from = me, state = playing()))
                } else {
                    val first = c.readHello(answered = false) ?: return@withContext End.FAILED
                    c.send(hello().copy(state = playing()))
                    // Shown only once it answered this hello: a recorded one can't.
                    val next = if (c.modern) c.read() ?: return@withContext End.FAILED else null
                    c.handshakeDone()
                    r = adopt(first)
                    if (next != null && next.from == first.from && next.type == "state") withContext(Dispatchers.Main) { handle(r, next) }
                }
                val pinger = scope.launch {
                    while (isActive) {
                        delay(LinkConnection.PING_MS)
                        if (!c.send(LinkMessage(type = "ping", from = me))) { c.close(); break }
                    }
                }
                try {
                    while (true) {
                        val msg = c.read() ?: break
                        if (msg.from != r.id || msg.type == "ping") continue
                        if (msg.type == "bye") break
                        withContext(Dispatchers.Main) { if (r.conn === c) handle(r, msg) }
                    }
                } finally {
                    pinger.cancel()
                }
                End.CLOSED
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: LinkConnection.Rejected) {
            End.REJECTED
        } catch (_: Exception) {
            if (record == null) End.FAILED else End.CLOSED
        } finally {
            conn?.close()
            closer.cancel()
            withContext(NonCancellable + Dispatchers.Main) {
                record?.let { r ->
                    if (r.conn === conn) { r.conn = null; r.lostAt = System.currentTimeMillis() }
                    if (isWindows && r.conn == null && records[r.id] === r) records.remove(r.id)
                }
                publishPeers()
            }
        }
    }

    // ---- Bookkeeping -------------------------------------------------------------------------

    private fun housekeeping() {
        // The device we were controlling stayed away: play here again.
        val r = records[_active.value ?: return]
        if (r == null || (r.conn == null && System.currentTimeMillis() - r.lostAt > 20_000)) _active.value = null
    }

    private fun peerOf(r: Record) = LinkPeer(
        id = r.id, name = r.name, kind = r.kind, connected = r.conn != null,
        state = r.state, stateAt = r.stateAt, needsScan = r.needsScan,
    )

    private fun publishPeers() {
        _peers.value = if (isWindows) records.values.filter { it.conn != null }.map(::peerOf)
        else _pairings.value.map { p -> records[p.id]?.let(::peerOf) ?: LinkPeer(p.id, p.name, "windows", false, null, 0) }
    }

    private fun loadPairings(): List<Pairing> = runCatching {
        secure.get(PAIRINGS)?.let { LinkProtocol.json.decodeFromString(ListSerializer(Pairing.serializer()), it) }
    }.getOrNull().orEmpty()

    private fun savePairings(list: List<Pairing>) {
        secure.put(PAIRINGS, LinkProtocol.json.encodeToString(ListSerializer(Pairing.serializer()), list))
        _pairings.value = list
    }

    companion object {
        private const val ME = "link_me"
        private const val KEY = "link_key"
        private const val PORT = "link_port"
        private const val PAIRINGS = "link_pairings"
        private val PORTS = (LinkProtocol.DEFAULT_PORT until LinkProtocol.DEFAULT_PORT + 10).toList()

        /**
         * The queue in the order it plays, and where the current song is in it: with shuffle
         * on, what was played comes first and [upcoming] (queue places) after the current song.
         */
        fun playOrder(queue: List<Track>, index: Int, shuffle: Boolean, upcoming: List<Int>): Pair<List<Track>, Int> {
            val at = index.coerceIn(queue.indices)
            if (!shuffle) return queue to at
            val next = upcoming.filter { it in queue.indices && it != at }.distinct()
            val ahead = next.toSet()
            val before = queue.indices.filter { it != at && it !in ahead }
            return (before + at + next).map(queue::get) to before.size
        }

        /** Where "everyone on this Wi-Fi" is reached. */
        private fun broadcastAddresses(): List<InetAddress> {
            val own = runCatching {
                NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
                    .flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast }
            }.getOrDefault(emptyList())
            return (own + InetAddress.getByName("255.255.255.255")).distinct()
        }

        /** This computer's addresses on the local network (Wi-Fi / Ethernet first). */
        fun localAddresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .sortedBy { i ->
                    val n = (i.displayName + " " + i.name).lowercase()
                    if (listOf("virtual", "vmware", "vbox", "hyper-v", "vethernet", "wsl", "docker", "tap", "tun", "vpn").any { it in n }) 1 else 0
                }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { it.isSiteLocalAddress }
                .map { it.hostAddress }
                .distinct()
                .take(5)
        }.getOrDefault(emptyList())
    }
}
