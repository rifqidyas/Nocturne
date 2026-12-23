package dev.spooteer.data.together

import dev.spooteer.data.model.Track
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.security.SecureRandom

sealed interface TogetherState {
    data object Idle : TogetherState
    data class Hosting(val code: String, val listeners: Int, val connected: Boolean = false) : TogetherState
    data class Listening(
        val code: String,
        val track: Track?,
        val connected: Boolean,
        /** Friends listening, without the host. */
        val people: Int = 0,
        /** False: the host still has Nocturne 2.0.0, where only the host picks the music. */
        val canControl: Boolean = true,
        val note: ListenNote? = null,
    ) : TogetherState
    data class Ended(val why: TogetherEnd) : TogetherState
}

enum class ListenNote { PAUSED_HERE, CANT_PLAY }
enum class TogetherEnd { BY_HOST, NOT_FOUND, LOST }

/** Something to tell the user in a short message (see LinkProblemToasts). */
sealed interface TogetherEvent {
    data class Added(val title: String) : TogetherEvent
    data class Played(val title: String) : TogetherEvent
    data object NotSent : TogetherEvent
    data object NoAnswer : TogetherEvent
    data object RelayFull : TogetherEvent
    data object OldHost : TogetherEvent

    fun text(): String = when (this) {
        is Added -> tr("Temanmu menambahkan \"$title\" ke antrean", "Your friend added \"$title\" to the queue")
        is Played -> tr("Temanmu memutar \"$title\"", "Your friend played \"$title\"")
        NotSent -> tr("Perubahanmu tidak terkirim. Periksa internetmu.", "Your change wasn't sent. Check your internet.")
        NoAnswer -> tr("Pembuat sesi tidak menjawab, jadi perubahanmu dibatalkan.", "The host isn't answering, so your change was undone.")
        RelayFull -> tr("Server Dengar bersama sedang membatasi pesan dari jaringan ini. Coba lagi nanti.", "The Listen together server is limiting messages from this network. Try again later.")
        OldHost -> tr("Temanmu memakai Nocturne versi lama, jadi hanya dia yang bisa memilih lagu.", "Your friend has an older Nocturne, so only they can pick the music.")
    }
}

/**
 * "Dengar bersama": one device opens a session, friends join with a 6-letter code, and all hear
 * the same song at the same moment. Everyone can change songs, pause, seek and fill the queue.
 *
 * Each device streams the music itself; only small messages go through a relay ([RELAY], ntfy.sh's
 * free pub/sub), on a topic named after the code. They are sent when something changes, so a whole
 * evening is some dozens of messages. See [TogetherHost] and [TogetherGuest].
 *
 * Main thread only.
 */
class ListenTogether(
    http: OkHttpClient,
    relayUrl: String = RELAY,
    private val now: () -> Long = System::currentTimeMillis,
    /** The player a session keeps, also when the app's screen is closed (phone); Windows has just one. */
    private val keepPlayer: (PlayerController) -> PlayerController = { it },
    private val dropPlayer: (PlayerController) -> Unit = {},
    /** The music plays on this device during a session, not on a linked one. */
    private val beforeStart: () -> Unit = {},
    private val videoIdOf: (Track) -> String?,
) {
    private val relay = TogetherRelay(http, relayUrl)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var host: TogetherHost? = null
    private var guest: TogetherGuest? = null
    private var player: TogetherPlayer? = null
    private var me = ""

    private val _state = MutableStateFlow<TogetherState>(TogetherState.Idle)
    val state: StateFlow<TogetherState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<TogetherEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<TogetherEvent> = _events.asSharedFlow()

    // ---- What the UI calls -----------------------------------------------------------------

    fun host(p: PlayerController) = host(ControllerPlayer(keepPlayer(p), dropPlayer))
    fun join(code: String, p: PlayerController) = join(code, ControllerPlayer(keepPlayer(p), dropPlayer))

    internal fun host(p: TogetherPlayer, code: String = randomId(6)) {
        stop()
        beforeStart()
        me = randomId(10); player = p
        _state.value = TogetherState.Hosting(code, 0)
        fun change(f: (TogetherState.Hosting) -> TogetherState.Hosting) { (_state.value as? TogetherState.Hosting)?.takeIf { it.code == code }?.let { _state.value = f(it) } }
        val h = TogetherHost(relay, topic(code), me, p, now, videoIdOf, { n -> change { it.copy(listeners = n) } }, { on -> change { it.copy(connected = on) } }, { _events.tryEmit(it) })
        host = h
        job = scope.launch { h.run() }
    }

    internal fun join(rawCode: String, p: TogetherPlayer) {
        stop()
        beforeStart()
        val code = normalize(rawCode)
        me = randomId(10); player = p
        _state.value = TogetherState.Listening(code, null, connected = false)
        val mine = me
        val g = TogetherGuest(relay, topic(code), code, me, p, now, { if (me == mine) _state.value = it }, { _events.tryEmit(it) }, ::changed) { why ->
            if (me == mine) { stop(); _state.value = TogetherState.Ended(why) }
        }
        guest = g
        job = scope.launch { g.run() }
    }

    /** Leave (listener) or close the session for everyone (host). The music here goes on. */
    fun stop() {
        val s = _state.value
        val from = me
        val p = player
        job?.cancel(); job = null
        host = null; guest = null; player = null; me = ""
        _state.value = TogetherState.Idle
        changed()
        p?.close()
        when (s) {
            is TogetherState.Hosting -> scope.launch { say(s.code, "end", from) }
            is TogetherState.Listening -> scope.launch { say(s.code, "bye", from) }
            else -> Unit
        }
    }

    /** The app closes: tells the others, but doesn't hold it up for long. */
    fun closing() {
        val (code, type) = when (val s = _state.value) {
            is TogetherState.Hosting -> s.code to "end"
            is TogetherState.Listening -> s.code to "bye"
            else -> return
        }
        val from = me
        job?.cancel()
        Thread { runCatching { runBlocking { relay.post(topic(code), TogetherMessage(v = 2, type = type, from = from, sentAt = now())) } } }
            .apply { isDaemon = true; start(); join(1_500) }
    }

    private suspend fun say(code: String, type: String, from: String) {
        repeat(3) { n ->
            if (relay.post(topic(code), TogetherMessage(v = 2, type = type, from = from, sentAt = now())) == Sent.OK) return
            kotlinx.coroutines.delay(2_000L * (n + 1))
        }
    }

    // ---- What the player calls when somebody presses something on this device ----------------

    /** The queue here belongs to the session's host: Autoplay adds nothing to it. */
    val following: Boolean get() = guest?.following == true
    /** While listening along: the host's shuffle (the queue here is already mixed). */
    val sharedShuffle: Boolean? get() = guest?.shuffle

    /** Players that show [sharedShuffle]; called when it changes. */
    val watchers = LinkedHashSet<() -> Unit>()
    private fun changed() = watchers.toList().forEach { it() }

    /** Play, pause, next, previous, seek or repeat. [moved]: another song or place in the song. */
    fun touched(moved: Boolean) { guest?.touched(moved) ?: host?.touched() }
    /** True: don't play them here, the session does. */
    fun plays(songs: List<Track>, first: Int, shuffle: Boolean): Boolean = guest?.plays(songs, first, shuffle) ?: false
    fun playsNow(track: Track) { guest?.playsNow(track) }
    fun adds(track: Track) { guest?.adds(track) }
    fun moves(order: List<Int>) { guest?.moves(order) }
    fun removes(place: Int) { guest?.removes(place) }
    /** True: the session does it. */
    fun shuffles(): Boolean = guest?.shuffles() ?: false

    companion object {
        const val RELAY = "https://ntfy.sh"
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // no 0/O or 1/I mix-ups
        private val random = SecureRandom()

        fun encode(msg: TogetherMessage): String = TogetherCodec.encode(msg)
        fun parseRelayLine(line: String): Pair<String, TogetherMessage>? = TogetherRelay.parseLine(line)

        fun randomId(length: Int) = buildString { repeat(length) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

        /** "abc 23x" -> "ABC23X" (spaces and dashes from a shared message are ignored). */
        fun normalize(code: String) = code.uppercase().filter { it.isLetterOrDigit() }.take(6)

        fun isValidCode(code: String) = normalize(code).let { c -> c.length == 6 && c.all { it in ALPHABET } }

        /** Relay topic for a session code (long and prefixed so codes don't collide with other apps). */
        fun topic(code: String) = "nocturne-together-v1-$code"
    }
}
