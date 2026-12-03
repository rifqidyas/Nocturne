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
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedWriter
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit

/** How a device is reached right now. */
enum class Via { LAN, RELAY }

/** Another Nocturne (Windows, seen from the phone; a phone, seen from Windows). */
data class LinkPeer(
    val id: String,
    val name: String,
    /** "phone" or "windows". */
    val kind: String,
    /** null: not reachable now. */
    val via: Via?,
    val state: LinkState?,
    /** This device's clock when [state] arrived (positions are counted on from here). */
    val stateAt: Long,
) {
    val connected: Boolean get() = via != null
    val isPhone: Boolean get() = kind == "phone"

    fun positionAt(now: Long): Long {
        val s = state ?: return 0
        val p = if (s.playing && !s.buffering) s.positionMs + (now - stateAt) else s.positionMs
        return if (s.durationMs > 0) p.coerceIn(0, s.durationMs) else p.coerceAtLeast(0)
    }
}

/**
 * "Hubungkan perangkat", like Spotify Connect: the phone and Windows see what the other plays,
 * control it, and hand the music over ("Putar di …").
 *
 * Windows shows a QR code with a secret key and its local addresses; the phone scans it once.
 * After that the phone connects straight to Windows on the same Wi-Fi (TCP, [LinkProtocol.DEFAULT_PORT]).
 * When that's not possible (another network, a firewall), messages go through the ntfy.sh relay
 * instead, on a topic derived from the key. Everything is encrypted with the key either way
 * (AES-GCM), so the relay only ever sees noise.
 *
 * While another device is [active], songs started here play there instead ([routePlay]).
 */
class DeviceLink(
    http: OkHttpClient,
    private val secure: SecureStore,
    /** Windows: listens and shows the QR code. Phone: scans and connects. */
    val isWindows: Boolean,
    private val deviceName: String,
    private val volumeOf: ((PlayerController) -> StateFlow<Float>)? = null,
    private val setVolume: ((PlayerController, Float) -> Unit)? = null,
) {
    private val http = http.newBuilder().connectTimeout(10, TimeUnit.SECONDS).build()
    // The relay stream stays open: no read timeout (ntfy sends keep-alives about every 45 s).
    private val stream = http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val kind = if (isWindows) "windows" else "phone"
    val me: String = secure.get(ME) ?: LinkProtocol.newId().also { secure.put(ME, it) }

    private val _peers = MutableStateFlow<List<LinkPeer>>(emptyList())
    /** Phone: every saved laptop (connected or not). Windows: the phones connected now. */
    val peers: StateFlow<List<LinkPeer>> = _peers.asStateFlow()

    private val _active = MutableStateFlow<String?>(null)
    /** The device that plays for this one ("Memutar di …"); null = this device plays itself. */
    val active: StateFlow<String?> = _active.asStateFlow()

    private val _hostPairing = MutableStateFlow<Pairing?>(null)
    /** Windows: what the QR code holds (null until [ensurePairing]). */
    val hostPairing: StateFlow<Pairing?> = _hostPairing.asStateFlow()

    private val _pairings = MutableStateFlow(loadPairings())
    /** Phone: laptops scanned before. */
    val pairings: StateFlow<List<Pairing>> = _pairings.asStateFlow()

    private var player: PlayerController? = null
    private var running: Job? = null
    private var server: ServerSocket? = null
    private val stateDirty = Channel<Unit>(Channel.CONFLATED)
    private val lanRetry = HashMap<String, Channel<Unit>>()

    /** Main thread only. */
    private class Record(val id: String, var name: String, var kind: String) {
        var lan: LanConn? = null
        var relayAt = 0L
        var state: LinkState? = null
        var stateAt = 0L
        var lostAt = 0L
    }
    private val records = LinkedHashMap<String, Record>()

    // ---- Start / stop ----------------------------------------------------------------------

    /** Phone: while the app is open. Windows: from start-up. */
    fun attach(p: PlayerController) {
        if (player === p && running != null) return
        detach()
        player = p
        val job = SupervisorJob(scope.coroutineContext[Job])
        running = job
        scope.launch(job) { watchPlayer(p) }
        scope.launch(job) { for (x in stateDirty) { sendStateToAll(); delay(350) } }
        scope.launch(job) { while (isActive) { delay(15_000); housekeeping() } }
        if (isWindows) {
            if (secure.get(KEY) != null) startHost()
        } else {
            _pairings.value.forEach { startClient(it.id) }
        }
        publishPeers()
    }

    fun detach() {
        val job = running ?: return
        running = null
        hostJob = null
        val old = records.values.toList()
        records.clear()
        clientJobs.clear()
        lanRetry.clear()
        val msg = LinkMessage(type = "bye", from = me)
        // Say goodbye (best effort), then close everything.
        scope.launch(NonCancellable) {
            old.filter { it.lan != null || relayAlive(it) }.forEach { runCatching { withTimeoutOrNull(1500) { sendTo(it, msg) } } }
            old.forEach { it.lan?.close() }
        }
        job.cancel()
        server?.let { s -> runCatching { s.close() } }; server = null
        player = null
        _active.value = null
        publishPeers()
    }

    // ---- What the UI calls -----------------------------------------------------------------

    /** Play / pause / next … on [peerId]. Updates the shown state right away (it's confirmed a moment later). */
    fun command(peerId: String, cmd: String, value: Long = 0) {
        val r = records[peerId] ?: return
        r.state?.let { s ->
            val now = System.currentTimeMillis()
            val pos = peerOf(r).positionAt(now)
            r.state = when (cmd) {
                "toggle" -> s.copy(playing = !s.playing, positionMs = pos)
                "seek" -> s.copy(positionMs = value)
                "volume" -> s.copy(volume = value / 1000f, positionMs = pos)
                else -> r.state
            }
            if (r.state !== s) { r.stateAt = now; publishPeers() }
        }
        scope.launch { sendTo(r, LinkMessage(type = "cmd", from = me, cmd = cmd, value = value)) }
    }

    /** "Putar di [peerId]": what plays here continues there; this device then controls it. */
    fun transferTo(peerId: String) {
        val r = records[peerId] ?: return
        val p = player ?: return
        val ui = p.ui.value
        if (ui.track == null) { _active.value = peerId; return }
        val queue = ui.queue.ifEmpty { listOf(ui.track) }
        val take = takeMessage(r, queue, ui.queueIndex.coerceIn(queue.indices), shuffle = false, positionMs = p.currentPositionMs())
        scope.launch {
            if (sendTo(r, take)) {
                p.pause()
                _active.value = peerId
            }
        }
    }

    /** "Putar di perangkat ini": the music playing on [peerId] continues here. */
    fun pullHere(peerId: String) {
        val r = records[peerId] ?: return
        _active.value = null
        scope.launch { sendTo(r, LinkMessage(type = "cmd", from = me, cmd = "send")) }
    }

    /** Just control [peerId] (nothing is moved); null = control this device again. */
    fun select(peerId: String?) {
        _active.value = peerId
    }

    /**
     * Called by the player before it starts songs: while another device is active, they play
     * there instead (true = handled).
     */
    fun routePlay(tracks: List<Track>, startIndex: Int, shuffle: Boolean): Boolean {
        val id = _active.value ?: return false
        val r = records[id]?.takeIf { peerOf(it).connected } ?: return false
        if (tracks.isEmpty()) return false
        val msg = takeMessage(r, tracks, startIndex.coerceIn(tracks.indices), shuffle, positionMs = 0)
        scope.launch { sendTo(r, msg) }
        player?.pause()
        return true
    }

    @Volatile private var foreground = true

    /** Phone: the app came to the front (reconnect right away) or went to the background (try less often). */
    fun setForeground(on: Boolean) {
        foreground = on
        if (on) lanRetry.values.forEach { it.trySend(Unit) }
    }

    /** Windows: the pairing shown as a QR code (made the first time; starts listening). */
    fun ensurePairing(): Pairing {
        if (secure.get(KEY) == null) secure.put(KEY, LinkProtocol.newKey())
        if (server == null && running != null) startHost()
        return currentPairing().also { _hostPairing.value = it }
    }

    /** Windows: a new key; every phone has to scan again. */
    fun resetPairing() {
        val wasRunning = running != null
        val p = player
        records.values.forEach { it.lan?.close() }
        records.clear()
        secure.put(KEY, LinkProtocol.newKey())
        detach()
        if (wasRunning && p != null) attach(p)
        ensurePairing()
    }

    /** Phone: after scanning. Replaces an older pairing with the same laptop. */
    fun pair(p: Pairing) {
        val list = _pairings.value.filterNot { it.id == p.id } + p
        savePairings(list)
        records.remove(p.id)?.lan?.close()
        lanRetry.remove(p.id)
        if (running != null) startClient(p.id)
        publishPeers()
    }

    /** Phone: forget a laptop. */
    fun forget(id: String) {
        savePairings(_pairings.value.filterNot { it.id == id })
        records[id]?.let { r -> scope.launch { runCatching { withTimeoutOrNull(1500) { sendTo(r, LinkMessage(type = "bye", from = me)) } }; r.lan?.close() } }
        records.remove(id)
        clientJobs.remove(id)?.cancel()
        if (_active.value == id) _active.value = null
        publishPeers()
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
        var lanTick = 0
        while (isActive) {
            delay(1000)
            val now = System.currentTimeMillis()
            val pos = p.currentPositionMs()
            val expected = if (p.ui.value.isPlaying) lastPos + (now - lastAt) else lastPos
            if (kotlin.math.abs(pos - expected) > 2500) stateDirty.trySend(Unit)
            else if (++lanTick >= 10) {
                // On the local network a fresh position every 10 s keeps the other screen exact.
                lanTick = 0
                records.values.filter { it.lan != null }.toList().forEach { sendTo(it, stateMessage(p)) }
            }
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
        records.values.filter { peerOf(it).connected }.toList().forEach { sendTo(it, msg) }
    }

    private fun takeMessage(r: Record, queue: List<Track>, index: Int, shuffle: Boolean, positionMs: Long): LinkMessage {
        // The relay takes small messages only: the song and what comes right after it.
        val (from, to) = if (r.lan != null) (index - 50).coerceAtLeast(0) to (index + 450).coerceAtMost(queue.size)
        else index to (index + 15).coerceAtMost(queue.size)
        return LinkMessage(
            type = "take", from = me, queue = queue.subList(from, to), index = index - from,
            positionMs = positionMs, playing = true, cmd = if (shuffle) "shuffle" else null,
        )
    }

    // ---- Messages from other devices --------------------------------------------------------

    private suspend fun handle(r: Record, msg: LinkMessage) {
        msg.name?.let { r.name = it }
        msg.kind?.let { r.kind = it }
        val p = player
        when (msg.type) {
            "state", "hello" -> msg.state?.let { r.state = it; r.stateAt = System.currentTimeMillis() }
            "bye" -> { r.lan?.close(); r.lan = null; r.relayAt = 0; r.lostAt = System.currentTimeMillis() }
            "take" -> if (p != null) scope.launch { playHere(p, msg) }
            "cmd" -> if (p != null) when (msg.cmd) {
                "toggle" -> p.togglePlay()
                "play" -> p.resume()
                "pause" -> p.pause()
                "next" -> p.next()
                "prev" -> p.previous()
                "seek" -> p.seekTo(msg.value.coerceAtLeast(0))
                "volume" -> setVolume?.invoke(p, (msg.value / 1000f).coerceIn(0f, 1f))
                "shuffle" -> p.toggleShuffle()
                "repeat" -> p.cycleRepeat()
                "send" -> transferTo(r.id)
            }
        }
        publishPeers()
    }

    private suspend fun playHere(p: PlayerController, msg: LinkMessage) {
        val queue = msg.queue?.takeIf { it.isNotEmpty() } ?: return
        val index = msg.index.coerceIn(queue.indices)
        val got = System.currentTimeMillis()
        _active.value = null
        p.play(queue, index, shuffle = msg.cmd == "shuffle")
        if (msg.positionMs > 1500) {
            val id = queue[index].id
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

    private fun keyFor(id: String): String? =
        if (isWindows) secure.get(KEY) else _pairings.value.firstOrNull { it.id == id }?.key

    private fun relayAlive(r: Record) = r.relayAt > 0 && System.currentTimeMillis() - r.relayAt < RELAY_ALIVE_MS

    private suspend fun sendTo(r: Record, msg: LinkMessage): Boolean {
        val key = keyFor(r.id) ?: return false
        r.lan?.let { conn -> if (conn.send(LinkProtocol.seal(key, msg))) return true }
        if (!relayAlive(r)) return false
        return publish(LinkProtocol.topic(key), LinkProtocol.seal(key, msg.copy(to = r.id)))
    }

    private suspend fun publish(topic: String, body: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("${LinkProtocol.RELAY}/$topic")
                .header("X-Firebase", "no")
                .post(body.toRequestBody("text/plain".toMediaType())).build()
            http.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    private fun hello(withAddresses: Boolean = false): LinkMessage = LinkMessage(
        type = "hello", from = me, name = deviceName, kind = kind,
        hosts = if (withAddresses) localAddresses() else null,
        port = if (withAddresses) server?.localPort ?: 0 else 0,
    )

    // ---- Windows: listen on the local network + the relay ------------------------------------

    private var hostJob: Job? = null

    private fun startHost() {
        val parent = running ?: return
        if (hostJob?.isActive == true) return
        val job = SupervisorJob(parent).also { hostJob = it }
        if (server == null) server = bind()
        server?.let { ss ->
            scope.launch(job) {
                withContext(Dispatchers.IO) {
                    while (isActive) {
                        val s = runCatching { ss.accept() }.getOrNull() ?: break
                        scope.launch(job) { lanSession(s, initiator = false, expected = null) }
                    }
                }
            }
        }
        val key = secure.get(KEY) ?: return
        scope.launch(job) {
            follow(LinkProtocol.topic(key)) { line ->
                val msg = LinkProtocol.open(key, line) ?: return@follow
                if (msg.from == me || (msg.to != null && msg.to != me)) return@follow
                if (msg.type != "hello" && records[msg.from] == null) return@follow
                val r = upsert(msg.from, msg.name, msg.kind)
                r.relayAt = System.currentTimeMillis()
                if (msg.type == "hello") {
                    // A hello through the relay: that phone isn't on this network (any more).
                    r.lan?.close(); r.lan = null
                    // Answer with where to find this laptop now, and what it plays (one message).
                    val reply = hello(withAddresses = true).copy(to = r.id, state = player?.let { stateMessage(it).state })
                    publish(LinkProtocol.topic(key), LinkProtocol.seal(key, reply))
                }
                handle(r, msg)
            }
        }
    }

    private fun bind(): ServerSocket? {
        val saved = secure.get(PORT)?.toIntOrNull()
        val ports = listOfNotNull(saved) + (LinkProtocol.DEFAULT_PORT until LinkProtocol.DEFAULT_PORT + 10)
        for (port in ports.distinct()) {
            val s = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port)) } }.getOrNull()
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
        val retry = Channel<Unit>(Channel.CONFLATED).also { lanRetry[id] = it }
        clientJobs[id] = scope.launch(job) {
            var relay: Job? = null
            while (isActive) {
                val pairing = _pairings.value.firstOrNull { it.id == id } ?: break
                val socket = connectAny(pairing.hosts, pairing.port)
                if (socket != null) {
                    relay?.cancel(); relay = null
                    records[id]?.relayAt = 0
                    lanSession(socket, initiator = true, expected = id)
                    delay(800)
                    continue
                }
                if (relay == null || !relay.isActive) relay = launch { relayClient(pairing) }
                // Try the local network again soon (sooner when the laptop told us new addresses).
                withTimeoutOrNull(if (foreground) 30_000 else 120_000) { retry.receive() }
            }
        }
    }

    private suspend fun relayClient(p: Pairing) = coroutineScope {
        val topic = LinkProtocol.topic(p.key)
        launch {
            while (isActive) {
                publish(topic, LinkProtocol.seal(p.key, hello().copy(to = p.id, state = player?.let { stateMessage(it).state })))
                delay(6 * 60_000L)
            }
        }
        follow(topic) { line ->
            val msg = LinkProtocol.open(p.key, line) ?: return@follow
            if (msg.from != p.id || (msg.to != null && msg.to != me)) return@follow
            val r = upsert(p.id, msg.name, msg.kind)
            r.relayAt = System.currentTimeMillis()
            if (msg.type == "hello" && !msg.hosts.isNullOrEmpty() && (msg.hosts != p.hosts || msg.port != p.port)) {
                val updated = p.copy(hosts = msg.hosts, port = if (msg.port > 0) msg.port else p.port, name = msg.name ?: p.name)
                savePairings(_pairings.value.map { if (it.id == p.id) updated else it })
                lanRetry[p.id]?.trySend(Unit)
            }
            handle(r, msg)
        }
    }

    /** The first address that answers (all are tried at once). */
    private suspend fun connectAny(hosts: List<String>, port: Int): Socket? = coroutineScope {
        if (hosts.isEmpty() || port <= 0) return@coroutineScope null
        val winner = CompletableDeferred<Socket?>()
        val tries = hosts.map { h ->
            launch(Dispatchers.IO) {
                val s = runCatching { Socket().apply { connect(InetSocketAddress(h, port), 2500) } }.getOrNull()
                if (s != null && !winner.complete(s)) runCatching { s.close() }
            }
        }
        launch { tries.joinAll(); winner.complete(null) }
        winner.await().also { coroutineContext.cancelChildren() }
    }

    // ---- One local-network connection (either side) ------------------------------------------

    private class LanConn(val socket: Socket, private val out: BufferedWriter) {
        suspend fun send(line: String): Boolean = withContext(Dispatchers.IO) {
            runCatching { synchronized(out) { out.write(line); out.write("\n"); out.flush() } }.isSuccess
        }
        fun close() { runCatching { socket.close() } }
    }

    private suspend fun lanSession(socket: Socket, initiator: Boolean, expected: String?) {
        var record: Record? = null
        val conn = LanConn(socket, socket.getOutputStream().bufferedWriter())
        try {
            withContext(Dispatchers.IO) {
                socket.tcpNoDelay = true
                socket.soTimeout = 45_000
                val reader = socket.getInputStream().bufferedReader()
                val key = (if (isWindows) secure.get(KEY) else expected?.let(::keyFor)) ?: return@withContext
                if (initiator) conn.send(LinkProtocol.seal(key, hello()))
                // The first line must be a hello sealed with our key: anything else is a stranger.
                socket.soTimeout = if (initiator) 45_000 else 8_000
                val first = LinkProtocol.open(key, reader.readLine() ?: return@withContext) ?: return@withContext
                if (first.type != "hello" || (expected != null && first.from != expected)) return@withContext
                socket.soTimeout = 45_000
                val r = withContext(Dispatchers.Main) {
                    upsert(first.from, first.name, first.kind).also { r ->
                        r.lan?.takeIf { it !== conn }?.close()
                        r.lan = conn
                        r.lostAt = 0
                        record = r
                        publishPeers()
                    }
                }
                // (The player is read on the main thread: Android's media controller insists.)
                val now = withContext(Dispatchers.Main) { player?.let { stateMessage(it).state } }
                conn.send(LinkProtocol.seal(key, (if (initiator) LinkMessage(type = "state", from = me) else hello(withAddresses = true)).copy(state = now)))
                val pinger = scope.launch(Dispatchers.IO) {
                    while (isActive) {
                        delay(15_000)
                        if (!conn.send(LinkProtocol.seal(key, LinkMessage(type = "ping", from = me)))) { conn.close(); break }
                    }
                }
                try {
                    while (true) {
                        val line = reader.readLine() ?: break
                        val msg = LinkProtocol.open(key, line) ?: continue
                        if (msg.from != r.id || msg.type == "ping") continue
                        withContext(Dispatchers.Main) { handle(r, msg) }
                        if (msg.type == "bye") break
                    }
                } finally {
                    pinger.cancel()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        } finally {
            conn.close()
            withContext(NonCancellable + Dispatchers.Main) {
                record?.let { r ->
                    if (r.lan === conn) { r.lan = null; r.lostAt = System.currentTimeMillis() }
                    if (isWindows && !peerOf(r).connected && records[r.id] === r) records.remove(r.id)
                }
                publishPeers()
            }
        }
    }

    // ---- Relay stream (shared) ---------------------------------------------------------------

    /** Live messages on [topic]; reconnects after network drops, resuming after the last one seen. */
    private suspend fun follow(topic: String, onLine: suspend (String) -> Unit) {
        var since: String? = null
        var backoff = 1000L
        while (true) {
            try {
                withContext(Dispatchers.IO) {
                    val from = since ?: (System.currentTimeMillis() / 1000 - 5).toString()
                    val call = stream.newCall(Request.Builder().url("${LinkProtocol.RELAY}/$topic/json?since=$from").build())
                    val closeOnCancel = coroutineContext[Job]?.invokeOnCompletion { call.cancel() }
                    try {
                        call.execute().use { resp ->
                            if (!resp.isSuccessful) error("HTTP ${resp.code}")
                            backoff = 1000L
                            val source = resp.body!!.source()
                            while (!source.exhausted()) {
                                val line = source.readUtf8Line() ?: break
                                val o = runCatching { LinkProtocol.json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
                                if (o["event"]?.jsonPrimitive?.content != "message") continue
                                since = o["id"]?.jsonPrimitive?.content ?: since
                                val body = o["message"]?.jsonPrimitive?.content ?: continue
                                withContext(Dispatchers.Main) { onLine(body) }
                            }
                        }
                    } finally {
                        closeOnCancel?.dispose()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(60_000)
            }
        }
    }

    // ---- Bookkeeping -------------------------------------------------------------------------

    private fun housekeeping() {
        val now = System.currentTimeMillis()
        records.values.forEach { r -> if (r.relayAt > 0 && !relayAlive(r)) { r.relayAt = 0; if (r.lan == null) r.lostAt = now } }
        if (isWindows) records.values.removeAll { !peerOf(it).connected }
        // The device we were controlling stayed away: play here again.
        _active.value?.let { id ->
            val r = records[id]
            if (r == null || (!peerOf(r).connected && r.lostAt > 0 && now - r.lostAt > 20_000)) _active.value = null
        }
        publishPeers()
    }

    private fun peerOf(r: Record) = LinkPeer(
        id = r.id, name = r.name, kind = r.kind,
        via = when { r.lan != null -> Via.LAN; relayAlive(r) -> Via.RELAY; else -> null },
        state = r.state, stateAt = r.stateAt,
    )

    private fun publishPeers() {
        val list = if (isWindows) records.values.map(::peerOf)
        else _pairings.value.map { p -> records[p.id]?.let(::peerOf) ?: LinkPeer(p.id, p.name, "windows", null, null, 0) }
        _peers.value = list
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
        /** A device on the relay counts as there for this long after its last message. */
        private const val RELAY_ALIVE_MS = 13 * 60_000L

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
