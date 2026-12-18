package dev.spooteer.data.connect

import dev.spooteer.data.model.Track
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** What a device is playing, as the other devices see it. */
@Serializable
data class LinkState(
    val track: Track? = null,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** 0..1; null = can't be changed from another device (the phone keeps its own volume keys). */
    val volume: Float? = null,
    val shuffle: Boolean = false,
    val repeat: Int = 0,
)

/**
 * One message between the phone and Windows, over the local network.
 * [type]: "hello" (who I am), "state" (what I play), "cmd" (do [cmd]), "take" (play [queue] here),
 * "ack" (got message [ref]), "go" (still wanted: do [ref] now), "ping" (still there), "bye" (closing). Looking for the laptop's
 * new address: "find" (the phone, to everyone on the Wi-Fi) and "here" (the laptop's answer).
 */
@Serializable
data class LinkMessage(
    /** 2 since Nocturne 2.0.0 ([nonce], [sid], [seq], [id]); 1 before that. */
    val v: Int = 1,
    val type: String,
    val from: String,
    /** Sender's clock, ms. */
    val at: Long = System.currentTimeMillis(),
    /** "hello" / "find": a random value the other side has to repeat as [sid]. */
    val nonce: String? = null,
    /** The receiver's own [nonce]: sealed for this connection, not recorded from another one. */
    val sid: String? = null,
    /** Counts up within a connection: the same line sent twice is ignored. */
    val seq: Long = 0,
    /** Asks for an "ack" (commands and hand-overs): without one the sender knows it didn't arrive. It is done at "go". */
    val id: String? = null,
    val ref: String? = null,
    val name: String? = null,
    val kind: String? = null,
    val state: LinkState? = null,
    /** toggle, play, pause, next, prev, seek (value = ms), volume (value = 0..1000), shuffle, repeat, send (hand your music to me). */
    val cmd: String? = null,
    val value: Long = 0,
    /** "take": the songs in the order they play, already mixed when [shuffle] is true. */
    val queue: List<Track>? = null,
    val index: Int = 0,
    val positionMs: Long = 0,
    val playing: Boolean = true,
    val shuffle: Boolean? = null,
    val repeat: Int? = null,
    /** Windows' current local addresses, so the phone finds it again after the address changes. */
    val hosts: List<String>? = null,
    val port: Int = 0,
)

/** What the phone saves after scanning the QR code on Windows. */
@Serializable
data class Pairing(
    val id: String,
    val name: String,
    /** Base64 AES key (shared secret from the QR code). */
    val key: String,
    val hosts: List<String> = emptyList(),
    val port: Int = 0,
)

object LinkProtocol {
    const val SCHEME = "nocturne://link"
    const val DEFAULT_PORT = 47317

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }
    private val random = SecureRandom()
    private val b64 = Base64.getUrlEncoder().withoutPadding()
    private val unb64 = Base64.getUrlDecoder()

    fun newKey(): String = ByteArray(32).also(random::nextBytes).let(b64::encodeToString)
    fun newId(): String = ByteArray(9).also(random::nextBytes).let(b64::encodeToString)

    /** The text inside the QR code on Windows. */
    fun pairingUri(p: Pairing): String = buildString {
        append(SCHEME).append("?v=1")
        append("&id=").append(p.id)
        append("&n=").append(URLEncoder.encode(p.name, "UTF-8"))
        append("&k=").append(p.key)
        if (p.hosts.isNotEmpty()) append("&h=").append(p.hosts.joinToString(","))
        append("&p=").append(p.port)
    }

    fun parsePairing(text: String): Pairing? = runCatching {
        val t = text.trim()
        if (!t.startsWith(SCHEME)) return null
        val q = t.substringAfter('?', "").split('&').filter { '=' in it }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val key = q["k"] ?: return null
        if (unb64.decode(key).size != 32) return null
        Pairing(
            id = q["id"]?.takeIf { it.isNotBlank() } ?: return null,
            name = q["n"]?.takeIf { it.isNotBlank() } ?: "Windows",
            key = key,
            hosts = q["h"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(6),
            port = q["p"]?.toIntOrNull() ?: DEFAULT_PORT,
        )
    }.getOrNull()

    // ---- Sealing: gzip + AES-256-GCM, one line of base64 per message ------------------------

    private val aad = "nocturne-link-v1".toByteArray()

    fun seal(key: String, msg: LinkMessage): String {
        val plain = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(json.encodeToString(LinkMessage.serializer(), msg).toByteArray()) }
        }.toByteArray()
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(unb64.decode(key), "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        return Base64.getEncoder().encodeToString(nonce + cipher.doFinal(plain))
    }

    /** null: not from a device with this key (or damaged). Its age is not checked, see [isFresh]. */
    fun open(key: String, line: String): LinkMessage? = runCatching {
        val raw = Base64.getDecoder().decode(line.trim())
        if (raw.size < 12 + 16) return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(unb64.decode(key), "AES"), GCMParameterSpec(128, raw, 0, 12))
        cipher.updateAAD(aad)
        val plain = cipher.doFinal(raw, 12, raw.size - 12)
        val text = GZIPInputStream(ByteArrayInputStream(plain)).use { it.readBytes().decodeToString() }
        json.decodeFromString(LinkMessage.serializer(), text)
    }.getOrNull()

    /** For Nocturne before 2.0.0, which can't repeat a [LinkMessage.nonce]: refuses old recordings. */
    fun isFresh(msg: LinkMessage, now: Long = System.currentTimeMillis()): Boolean = kotlin.math.abs(now - msg.at) < MAX_AGE_MS

    /** The plain answer to a hello sealed with another key: "Buat kode baru" was used, scan again. */
    const val REJECTED = "nocturne-link: scan again"

    /** Clocks of a phone and a laptop can be a little apart; anything older is a replay. */
    const val MAX_AGE_MS = 10 * 60_000L
}
