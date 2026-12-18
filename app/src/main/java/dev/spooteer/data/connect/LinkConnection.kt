package dev.spooteer.data.connect

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * One connection on the local network, either side. Messages are sealed with the pairing's
 * [key]; from Nocturne 2.0.0 on they also belong to this connection only (nonce and counter),
 * and commands are confirmed, so a connection that died silently is noticed.
 */
internal class LinkConnection(private val socket: Socket, private val key: String) {
    private val nonce: String = LinkProtocol.newId()
    private val input = BufferedInputStream(socket.getInputStream())
    private val out = socket.getOutputStream()
    private val acks = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    @Volatile private var peerNonce: String? = null
    private var sent = 0L
    private var seen = 0L
    /** Commands that were confirmed, and when; each is done once the sender says "go". Used by [read] only. */
    private val waiting = HashMap<String, Pair<LinkMessage, Long>>()

    /** The other side runs 2.0.0 or newer. */
    val modern: Boolean get() = peerNonce != null

    val remoteAddress: String? get() = socket.inetAddress?.hostAddress

    /** The address was right but the code isn't (any more). */
    class Rejected : IOException()

    /**
     * Reads the other side's hello; null: a stranger, or an old message.
     * [answered]: this side already said hello, so the other one must repeat its [nonce].
     */
    fun readHello(answered: Boolean): LinkMessage? {
        socket.soTimeout = HELLO_MS
        val line = readLine(MAX_HELLO) ?: return null
        if (answered && line == LinkProtocol.REJECTED) throw Rejected()
        val msg = LinkProtocol.open(key, line)
        if (msg == null) {
            if (!answered) runCatching { out.write((LinkProtocol.REJECTED + "\n").toByteArray()); out.flush() }
            return null
        }
        if (msg.type != "hello") return null
        if (msg.v < 2 || msg.nonce == null) return msg.takeIf { LinkProtocol.isFresh(it) }
        if (answered && msg.sid != nonce) return null
        peerNonce = msg.nonce
        seen = msg.seq
        return msg
    }

    fun handshakeDone() {
        // A ping comes every PING_MS; every 15 s from versions before 2.0.0.
        socket.soTimeout = if (modern) SILENT_MS else 45_000
    }

    /** The next valid message; null when the connection ended. */
    fun read(): LinkMessage? {
        while (true) {
            val msg = LinkProtocol.open(key, readLine(MAX_LINE) ?: return null) ?: continue
            if (!modern) { if (LinkProtocol.isFresh(msg)) return msg else continue }
            if (msg.sid != nonce || msg.seq <= seen) continue
            seen = msg.seq
            when {
                // A command isn't done yet: it may have been held up on the way (the Wi-Fi came
                // back) and the sender may have given up on it. If not, it says "go" at once.
                msg.id != null -> {
                    waiting.values.removeAll { (_, at) -> tooLate(at) }
                    waiting[msg.id] = msg to System.nanoTime()
                    write(LinkMessage(type = "ack", from = "", ref = msg.id))
                }
                msg.type == "ack" -> msg.ref?.let { acks.remove(it)?.complete(true) }
                msg.type == "go" -> {
                    val (cmd, at) = waiting.remove(msg.ref) ?: continue
                    if (!tooLate(at)) return cmd
                }
                else -> return msg
            }
        }
    }

    private fun tooLate(at: Long) = System.nanoTime() - at > GO_MS * 1_000_000

    suspend fun send(msg: LinkMessage): Boolean = withContext(Dispatchers.IO) { write(msg) }

    private fun write(msg: LinkMessage): Boolean = runCatching {
        synchronized(out) {
            val line = LinkProtocol.seal(key, msg.copy(v = 2, nonce = if (msg.type == "hello") nonce else null, sid = peerNonce, seq = ++sent))
            out.write((line + "\n").toByteArray())
            out.flush()
        }
    }.isSuccess

    /** Sends a command or a hand-over; true once the other side confirmed it (before 2.0.0: once it was sent). */
    suspend fun deliver(msg: LinkMessage): Boolean {
        if (!modern) return send(msg)
        val id = LinkProtocol.newId()
        val ack = CompletableDeferred<Boolean>()
        acks[id] = ack
        return coroutineScope {
            launch { if (!send(msg.copy(id = id))) ack.complete(false) }
            val ok = withTimeoutOrNull(ACK_MS) { ack.await() } == true && send(LinkMessage(type = "go", from = msg.from, ref = id))
            acks.remove(id)
            // No answer: the connection is dead, whatever the system says. Closing it this way
            // drops what is still on its way (and ends a write that is stuck).
            if (!ok) { runCatching { socket.setSoLinger(true, 0) }; close() }
            ok
        }
    }

    fun close() {
        runCatching { socket.close() }
        acks.values.forEach { it.complete(false) }
    }

    private fun readLine(max: Int): String? {
        val buf = ByteArrayOutputStream(512)
        while (true) {
            val b = input.read()
            if (b < 0) return null
            if (b == '\n'.code) return buf.toString("UTF-8").trim()
            if (buf.size() >= max) throw IOException("Line too long")
            buf.write(b)
        }
    }

    companion object {
        const val PING_MS = 10_000L
        private const val SILENT_MS = 25_000
        private const val HELLO_MS = 8_000
        private const val ACK_MS = 3_500L
        private const val GO_MS = 3_000L
        private const val MAX_HELLO = 64 * 1024
        private const val MAX_LINE = 4 * 1024 * 1024
    }
}
