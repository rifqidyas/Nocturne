package dev.spooteer.data.together

import dev.spooteer.data.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * One message of a session. The first seven fields are what Nocturne 2.0.0 knows: its phones can
 * still listen along with a newer host (they skip the other types and fields).
 *
 * Types: "state" (host: what plays, and where), "part" (a piece of a queue or a song list),
 * "do" (a friend's change, for the host), "hello" (joined, or still here), "bye" and "end".
 */
@Serializable
data class TogetherMessage(
    val v: Int = 1,
    val type: String,
    val track: Track? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    /** The sender's own clock. */
    val sentAt: Long = 0,
    /** Random id of the sender, new for each session. */
    val from: String? = null,

    // ---- "state" ----
    /** Number of the queue this belongs to (sent as parts), and the place of [track] in it. */
    val q: Int? = null,
    val i: Int = 0,
    val repeat: Int = 0,
    val shuffle: Boolean = false,
    /** Friends listening, without the host. */
    val people: Int = 0,
    /** The latest changes that are part of this state. */
    val seen: List<String>? = null,
    /** Lets that friend work out the difference between the two clocks. */
    val echo: TogetherEcho? = null,

    // ---- "do" ----
    val id: String? = null,
    val op: String? = null,
    /** "at": places away from the current song. "play": the first song. "remove": as "at". */
    val step: Int = 0,
    val songs: List<String>? = null,
    /** The host's clock at [positionMs]; 0 = not known. */
    val hostAt: Long = 0,

    // ---- "hello" ----
    /** Only saying "still here". */
    val still: Boolean = false,
    /** The queue got lost on the way: send it again. */
    val again: Boolean = false,

    // ---- "part" (and how many belong to a "do") ----
    val part: Int = 0,
    val parts: Int = 0,
    val data: String? = null,
)

@Serializable
data class TogetherEcho(val to: String, val sent: Long, val got: Long)

/** A song in a shared queue; [auto]: added by Autoplay. */
@Serializable
data class SharedSong(val t: Track, val auto: Boolean = false)

/** Texts of the messages, and what is accepted from others (anyone with the code can send). */
internal object TogetherCodec {
    /** Smaller messages: fields without a value are left out. */
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

    /** The relay takes 4096 bytes per message; a part is its data plus about 150 bytes. */
    private const val PART = 3_600
    private const val MAX_PARTS = 12
    private const val MAX_UNPACKED = 512 * 1024
    private const val MAX_SONGS = 120

    fun encode(msg: TogetherMessage): String {
        val text = json.encodeToString(TogetherMessage.serializer(), msg)
        if (text.toByteArray().size <= 4_000) return text
        // An unusually long title or cover address: the song still plays without them.
        val t = msg.track ?: return text
        return json.encodeToString(TogetherMessage.serializer(), msg.copy(track = Track(t.id, t.title.take(200), t.artists.take(5).map { it.take(80) }, durationMs = t.durationMs, video = t.video)))
    }

    fun decode(text: String): TogetherMessage = json.decodeFromString(TogetherMessage.serializer(), text)

    fun pack(songs: List<SharedSong>): List<String> {
        val raw = json.encodeToString(ListSerializer(SharedSong.serializer()), songs.map { it.copy(t = slim(it.t)) }).toByteArray()
        val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(raw) } }.toByteArray()
        return java.util.Base64.getEncoder().withoutPadding().encodeToString(zipped).chunked(PART)
    }

    fun unpack(parts: List<String>): List<SharedSong>? = runCatching {
        val zipped = java.util.Base64.getDecoder().decode(parts.joinToString(""))
        val out = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(zipped)).use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                require(out.size() <= MAX_UNPACKED)
            }
        }
        // Every song stays, so that places in the list keep their meaning.
        json.decodeFromString(ListSerializer(SharedSong.serializer()), out.toString("UTF-8")).take(MAX_SONGS)
            .map { it.copy(t = accept(it.t) ?: return null) }.ifEmpty { null }
    }.getOrNull()

    private fun slim(t: Track) = t.copy(artistUrl = null, isrc = if (t.isYouTube) null else t.isrc)

    private val ID = Regex("(yt|sp):[A-Za-z0-9_-]{1,64}")
    private val COVERS = listOf("ytimg.com", "googleusercontent.com", "ggpht.com", "scdn.co", "spotifycdn.com")

    /** A song from someone else: only ones Nocturne can play, with covers from the usual places. */
    fun accept(t: Track): Track? {
        if (!ID.matches(t.id)) return null
        val cover = t.artworkUrl?.takeIf { url ->
            val host = runCatching { java.net.URI(url) }.getOrNull()?.takeIf { it.scheme == "https" }?.host
            host != null && COVERS.any { host == it || host.endsWith(".$it") }
        }
        return t.copy(title = t.title.take(300), artists = t.artists.take(20).map { it.take(200) }, album = t.album?.take(300), artworkUrl = cover, artistUrl = null)
    }

    /** Pieces that arrive in any order -> the whole list once the last one is there. */
    class Box {
        private val open = LinkedHashMap<String, Array<String?>>()
        private val done = LinkedHashMap<String, List<SharedSong>>()

        fun add(msg: TogetherMessage) {
            val key = key(msg.from, msg.id)
            val data = msg.data ?: return
            if (msg.parts !in 1..MAX_PARTS || msg.part !in 0 until msg.parts || data.length > PART || key in done) return
            val slots = open.getOrPut(key) { arrayOfNulls(msg.parts) }
            if (slots.size != msg.parts) return
            slots[msg.part] = data
            if (slots.all { it != null }) {
                open.remove(key)
                unpack(slots.map { it!! })?.let { done[key] = it }
            }
            while (open.size > 6) open.remove(open.keys.first())
            while (done.size > 4) done.remove(done.keys.first())
        }

        fun get(from: String?, id: String?): List<SharedSong>? = done[key(from, id)]
        fun replace(from: String?, id: String?, songs: List<SharedSong>) { done[key(from, id)] = songs }

        private fun key(from: String?, id: String?) = "$from/$id"
    }

    fun queueId(q: Int) = "q$q"
}

/** A message as it came from the relay: its id there, and how long ago the relay got it. */
internal class RelayMessage(val id: String, val ageMs: Long, val msg: TogetherMessage)

internal enum class Sent { OK, LIMITED, FAILED }

/** ntfy.sh's free pub/sub: a topic per session. It allows about 250 messages a day per connection. */
internal class TogetherRelay(http: OkHttpClient, private val base: String) {
    // ntfy sends a sign of life about every 45 s: a stream silent for longer has died.
    private val http by lazy { http.newBuilder().readTimeout(100, TimeUnit.SECONDS).build() }

    /** The relay's clock minus ours (its Date header, to the second). */
    @Volatile private var clock = 0L

    suspend fun post(topic: String, msg: TogetherMessage): Sent = withContext(Dispatchers.IO) {
        runCatching {
            val body = TogetherCodec.encode(msg).toRequestBody("text/plain".toMediaType())
            http.newCall(Request.Builder().url("$base/$topic").post(body).build()).execute().use {
                if (it.isSuccessful) Sent.OK else if (it.code == 429) Sent.LIMITED else Sent.FAILED
            }
        }.getOrDefault(Sent.FAILED)
    }

    /** Everything still on the relay for this session (it keeps 12 hours), oldest first; null = no answer. */
    suspend fun history(topic: String): List<RelayMessage>? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url("$base/$topic/json?poll=1&since=all").build()).execute().use { res ->
                if (!res.isSuccessful) return@use null
                res.header("Date")?.let(::setClock)
                res.body!!.string().lineSequence().mapNotNull(::read).toList()
            }
        }.getOrNull()
    }

    /** Live messages, connecting again after a break and going on after the last one seen. */
    suspend fun follow(topic: String, sinceId: String?, onConnected: (Boolean) -> Unit, onMessage: (RelayMessage) -> Unit) {
        var since = sinceId
        var wait = 1000L
        while (true) {
            try {
                // Nothing seen yet: also the last few seconds, because the relay stores a message
                // about a second late and one could fall between.
                val from = since ?: ((System.currentTimeMillis() + clock) / 1000 - 10).toString()
                val call = http.newCall(Request.Builder().url("$base/$topic/json?since=$from").build())
                coroutineScope {
                    // Leaving closes the connection at once; the read below doesn't notice by itself.
                    val closer = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
                    withContext(Dispatchers.IO) {
                        call.execute().use { res ->
                            if (!res.isSuccessful) error("HTTP ${res.code}")
                            res.header("Date")?.let(::setClock)
                            wait = 1000L
                            withContext(Dispatchers.Main) { onConnected(true) }
                            val source = res.body!!.source()
                            while (!source.exhausted()) {
                                val m = read(source.readUtf8Line() ?: break) ?: continue
                                since = m.id
                                withContext(Dispatchers.Main) { onMessage(m) }
                            }
                        }
                    }
                    closer.cancel()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            withContext(Dispatchers.Main) { onConnected(false) }
            delay(wait)
            wait = (wait * 2).coerceAtMost(30_000)
        }
    }

    private fun setClock(date: String) {
        val at = runCatching { java.time.ZonedDateTime.parse(date, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() ?: return
        clock = at + 500 - System.currentTimeMillis()
    }

    private fun read(line: String): RelayMessage? {
        val (id, msg) = parseLine(line) ?: return null
        val time = runCatching { TIME.parseToJsonElement(line).jsonObject["time"]?.jsonPrimitive?.longOrNull }.getOrNull()
        val age = if (time == null) 0 else System.currentTimeMillis() + clock - (time * 1000 + 500)
        return RelayMessage(id, age.coerceAtLeast(0), msg)
    }

    companion object {
        private val TIME = Json { ignoreUnknownKeys = true }

        /** One line of the relay's stream -> (message id, message); signs of life and other events -> null. */
        fun parseLine(line: String): Pair<String, TogetherMessage>? = runCatching {
            val o = TIME.parseToJsonElement(line).jsonObject
            if (o["event"]?.jsonPrimitive?.content != "message") return null
            o["id"]!!.jsonPrimitive.content to TogetherCodec.decode(o["message"]!!.jsonPrimitive.content)
        }.getOrNull()
    }
}
