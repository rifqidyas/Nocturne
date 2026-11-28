package dev.spooteer.data.together

import dev.spooteer.data.model.Track
import dev.spooteer.playback.PlayerController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/** What the host sends: the song, whether it plays, and where it was at [sentAt] (host clock). */
@Serializable
data class TogetherMessage(
    val v: Int = 1,
    /** "state", "hello" (a listener joined) or "end" (host closed the session). */
    val type: String,
    val track: Track? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val sentAt: Long = 0,
    /** Random per-listener id, so the host counts each friend once. */
    val from: String? = null,
)

sealed interface TogetherState {
    data object Idle : TogetherState
    data class Hosting(val code: String, val listeners: Int) : TogetherState
    data class Listening(val code: String, val track: Track?, val connected: Boolean) : TogetherState
    data class Ended(val byHost: Boolean) : TogetherState
}

/**
 * "Dengar bersama": one phone hosts, friends join with a 6-letter code and hear the same song
 * at the same moment. Each phone streams the music itself; only small "what's playing and
 * where" messages go through a relay ([RELAY], ntfy.sh's free pub/sub), on a topic named
 * after the code. The host sends a message only when something changes (song, play/pause,
 * seek), so a whole evening is a few dozen messages.
 */
class ListenTogether(
    http: OkHttpClient,
    /** Spotify-imported songs are sent as the exact YouTube recording the host hears. */
    private val videoIdOf: (Track) -> String?,
) {
    // Long-lived stream: no read timeout (ntfy sends keep-alives about every 45 s).
    private val http = http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private val me = randomId(10)

    private val _state = MutableStateFlow<TogetherState>(TogetherState.Idle)
    val state: StateFlow<TogetherState> = _state.asStateFlow()

    // ---- Host ------------------------------------------------------------------------

    fun host(player: PlayerController) {
        stop()
        val code = randomId(6)
        _state.value = TogetherState.Hosting(code, 0)
        job = scope.launch {
            val listeners = HashSet<String>()
            // Friends say hello when they join: count them.
            launch {
                follow(code, sinceId = null) { msg ->
                    if (msg.type == "hello" && msg.from != null && msg.from != me && listeners.add(msg.from)) {
                        _state.value = TogetherState.Hosting(code, listeners.size)
                    }
                }
            }
            // Something changed (new song, play/pause): tell everyone.
            launch {
                player.ui.map { it.track?.id to it.isPlaying }.distinctUntilChanged().collect {
                    publishState(code, player)
                }
            }
            // Seeks: the position jumped away from where it should be.
            var lastPos = player.currentPositionMs()
            var lastAt = System.currentTimeMillis()
            while (isActive) {
                delay(1000)
                val now = System.currentTimeMillis()
                val pos = player.currentPositionMs()
                val expected = if (player.ui.value.isPlaying) lastPos + (now - lastAt) else lastPos
                if (kotlin.math.abs(pos - expected) > 2500) publishState(code, player)
                lastPos = pos; lastAt = now
            }
        }
    }

    private suspend fun publishState(code: String, player: PlayerController) {
        val ui = player.ui.value
        val track = ui.track?.let { t ->
            if (t.isYouTube) t else videoIdOf(t)?.let { vid -> t.copy(id = Track.YT + vid) } ?: t
        }
        publish(code, TogetherMessage(type = "state", track = track, playing = ui.isPlaying,
            positionMs = player.currentPositionMs(), sentAt = System.currentTimeMillis(), from = me))
    }

    // ---- Listener --------------------------------------------------------------------

    fun join(rawCode: String, player: PlayerController) {
        stop()
        val code = normalize(rawCode)
        _state.value = TogetherState.Listening(code, null, connected = false)
        job = scope.launch {
            publish(code, TogetherMessage(type = "hello", from = me, sentAt = System.currentTimeMillis()))
            // Catch up with what the host is playing right now, then follow live.
            var lastId: String? = null
            val history = withContext(Dispatchers.IO) { runCatching { poll(code) }.getOrDefault(emptyList()) }
            history.lastOrNull { it.second.type == "state" || it.second.type == "end" }?.let { (id, msg) ->
                lastId = id
                apply(code, msg, player)
            } ?: run { lastId = history.lastOrNull()?.first }
            if (_state.value is TogetherState.Ended) return@launch
            follow(code, sinceId = lastId) { msg -> apply(code, msg, player) }
        }
    }

    private suspend fun apply(code: String, msg: TogetherMessage, player: PlayerController) {
        if (msg.from == me) return
        when (msg.type) {
            "end" -> { stop(); _state.value = TogetherState.Ended(byHost = true) }
            "state" -> {
                val track = msg.track ?: return
                _state.value = TogetherState.Listening(code, track, connected = true)
                fun target() = msg.positionMs + if (msg.playing) (System.currentTimeMillis() - msg.sentAt).coerceAtLeast(0) else 0
                if (player.ui.value.track?.id != track.id) {
                    player.play(listOf(track))
                    // Wait for the song to load, then jump to where the host is.
                    withTimeoutOrNull(20_000) { while (player.ui.value.track?.id != track.id || player.ui.value.isBuffering) delay(200) }
                    player.seekTo(target())
                } else if (kotlin.math.abs(player.currentPositionMs() - target()) > 2000) {
                    player.seekTo(target())
                }
                if (msg.playing) player.resume() else player.pause()
            }
        }
    }

    // ---- Both --------------------------------------------------------------------------

    /** Leave (listener) or close the session for everyone (host). */
    fun stop() {
        val s = _state.value
        job?.cancel(); job = null
        if (s is TogetherState.Hosting) scope.launch { publish(s.code, TogetherMessage(type = "end", from = me, sentAt = System.currentTimeMillis())) }
        _state.value = TogetherState.Idle
    }

    private suspend fun publish(code: String, msg: TogetherMessage) = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("$RELAY/${topic(code)}")
                .post(json.encodeToString(TogetherMessage.serializer(), msg).toRequestBody("text/plain".toMediaType()))
                .build()
            http.newCall(req).execute().close()
        }
    }

    /** Messages already on the relay for this session (oldest first): (message id, message). */
    private fun poll(code: String): List<Pair<String, TogetherMessage>> {
        val req = Request.Builder().url("$RELAY/${topic(code)}/json?poll=1&since=all").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            return resp.body!!.string().lineSequence().mapNotNull(::parseLine).toList()
        }
    }

    /** Live messages, reconnecting after network drops (resuming after the last one seen). */
    private suspend fun follow(code: String, sinceId: String?, onMessage: suspend (TogetherMessage) -> Unit) {
        var since = sinceId
        var backoff = 1000L
        while (true) {
            try {
                withContext(Dispatchers.IO) {
                    // Nothing seen yet: also take the last few seconds, because the relay stores new
                    // messages about a second late and one could fall between the poll and this stream.
                    val from = since ?: (System.currentTimeMillis() / 1000 - 10).toString()
                    val url = "$RELAY/${topic(code)}/json?since=$from"
                    val call = http.newCall(Request.Builder().url(url).build())
                    // Leaving closes the connection right away (a blocking read can't see cancellation).
                    val closeOnCancel = coroutineContext[Job]?.invokeOnCompletion { call.cancel() }
                    try {
                        call.execute().use { resp ->
                            if (!resp.isSuccessful) error("HTTP ${resp.code}")
                            withContext(Dispatchers.Main) { markConnected(true) }
                            backoff = 1000L
                            val source = resp.body!!.source()
                            while (!source.exhausted()) {
                                val line = source.readUtf8Line() ?: break
                                val (id, msg) = parseLine(line) ?: continue
                                since = id
                                withContext(Dispatchers.Main) { onMessage(msg) }
                            }
                        }
                    } finally {
                        closeOnCancel?.dispose()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                markConnected(false)
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000)
            }
        }
    }

    private fun markConnected(connected: Boolean) {
        val s = _state.value
        if (s is TogetherState.Listening && s.connected != connected) _state.value = s.copy(connected = connected)
    }

    private fun parseLine(line: String) = parseRelayLine(line)

    companion object {
        const val RELAY = "https://ntfy.sh"
        private val relayJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun encode(msg: TogetherMessage): String = relayJson.encodeToString(TogetherMessage.serializer(), msg)

        /** One line of the relay's JSON stream -> (message id, message); keep-alives and other events -> null. */
        fun parseRelayLine(line: String): Pair<String, TogetherMessage>? = runCatching {
            val o = relayJson.parseToJsonElement(line).jsonObject
            if (o["event"]?.jsonPrimitive?.content != "message") return null
            val id = o["id"]!!.jsonPrimitive.content
            id to relayJson.decodeFromString(TogetherMessage.serializer(), o["message"]!!.jsonPrimitive.content)
        }.getOrNull()
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // no 0/O or 1/I mix-ups
        private val random = SecureRandom()

        fun randomId(length: Int) = buildString { repeat(length) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

        /** "abc 23x" -> "ABC23X" (spaces and dashes from a shared message are ignored). */
        fun normalize(code: String) = code.uppercase().filter { it.isLetterOrDigit() }.take(6)

        fun isValidCode(code: String) = normalize(code).let { c -> c.length == 6 && c.all { it in ALPHABET } }

        /** Relay topic for a session code (long and prefixed so codes don't collide with other apps). */
        fun topic(code: String) = "nocturne-together-v1-$code"
    }
}
