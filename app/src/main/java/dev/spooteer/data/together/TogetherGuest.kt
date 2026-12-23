package dev.spooteer.data.together

import dev.spooteer.data.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

/**
 * A device that joined. Its player holds the host's queue and stays at the host's position. What
 * is pressed here happens here at once and goes to the host, which does the same for everybody;
 * until the host's answer includes it, older messages don't undo it.
 */
internal class TogetherGuest(
    private val relay: TogetherRelay,
    private val topic: String,
    private val code: String,
    private val me: String,
    private val p: TogetherPlayer,
    private val now: () -> Long,
    private val show: (TogetherState) -> Unit,
    private val onEvent: (TogetherEvent) -> Unit,
    /** [shuffle] or [following] may have changed. */
    private val onChange: () -> Unit,
    /** The session is over for this device. */
    private val onEnd: (TogetherEnd) -> Unit,
) {
    /** The host's latest state, and when it arrived ([age]: how old it was by then). */
    private class Host(val msg: TogetherMessage, val at: Long, val age: Long)
    private class Clock(val offset: Long, val trip: Long, val at: Long)

    private var host: Host? = null
    private var clock: Clock? = null
    private val box = TogetherCodec.Box()
    private val pending = LinkedHashMap<String, Long>()
    private var settling: Job? = null
    private var moved = false
    private var connected = false
    private lateinit var scope: CoroutineScope
    private val posting = Mutex()

    /** True while this class changes the player: that isn't somebody pressing a button. */
    private var quiet = false
    private var appliedKey: String? = null
    /** Whether the music was playing when this device was last in line with the host. */
    private var lastWant = false
    private var changedAt = 0L
    private var lastSeek = 0L
    private var corrections = 0
    /** Paused on this device only (headphones pulled out, "Kenali musik"): it stays paused. */
    private var hold = false
    /** The song this device can't play; it waits for the next one. */
    private var cantPlay: String? = null
    private var askedAgainAt = 0L
    private var lastHello = 0L
    private var oldHostSaid = 0L

    /** The host's shuffle: the queue here is already in play order. */
    val shuffle: Boolean? get() = host?.msg?.takeIf { it.v >= 2 && it.track != null }?.shuffle
    /** The queue here is the host's (Autoplay leaves it alone). */
    val following: Boolean get() = host?.msg?.track != null

    suspend fun run() = coroutineScope {
        scope = this
        report()
        launch { p.ui.map { it.playWhenReady }.distinctUntilChanged().collect(::playChanged) }
        // What the host is playing right now, then everything new.
        var history: List<RelayMessage>? = null
        while (isActive && history == null) { history = relay.history(topic); if (history == null) delay(3_000) }
        val old = history.orEmpty()
        old.forEach { if (it.msg.type == "part" && it.msg.from != me) box.add(it.msg) }
        // (A host that has been silent for long is gone.)
        old.lastOrNull { it.msg.type == "state" || it.msg.type == "end" }?.takeIf { it.msg.v < 2 || it.ageMs < GONE_MS }?.let(::handle)
        launch {
            relay.follow(topic, old.lastOrNull()?.id, { on ->
                connected = on; report()
                if (on) hello()
            }, ::handle)
        }
        launch {
            while (!connected) delay(200)
            delay(12_000)
            if (host == null && connected) onEnd(TogetherEnd.NOT_FOUND)
        }
        while (isActive) {
            delay(1000)
            tick()
        }
    }

    private fun hello(still: Boolean = false, again: Boolean = false) {
        lastHello = now()
        scope.launch { relay.post(topic, TogetherMessage(v = 2, type = "hello", from = me, sentAt = now(), still = still, again = again)) }
    }

    private fun tick() {
        val t = now()
        val late = pending.filterValues { t - it > ANSWER_MS }.keys.toList()
        if (late.isNotEmpty()) {
            late.forEach(pending::remove)
            onEvent(TogetherEvent.NoAnswer)
        }
        if (t - lastHello > STILL_HERE_MS) hello(still = true)
        host?.let { h ->
            val q = h.msg.q
            if (q != null && queueOf(h.msg) == null && t - h.at > 5_000 && t - askedAgainAt > 20_000) { askedAgainAt = t; hello(again = true) }
            if (h.msg.v >= 2 && connected && t - h.at + h.age > GONE_MS) { onEnd(TogetherEnd.LOST); return }
        }
        align()
    }

    // ---- From the host ------------------------------------------------------------------

    private fun handle(m: RelayMessage) {
        val msg = m.msg
        if (msg.from == me) return
        when (msg.type) {
            "end" -> onEnd(TogetherEnd.BY_HOST)
            "state" -> {
                val track = msg.track?.let { TogetherCodec.accept(it) }
                val before = shuffle
                host = Host(msg.copy(track = track), now(), m.ageMs)
                if (shuffle != before) onChange()
                msg.echo?.takeIf { it.to == me }?.let { e ->
                    val t4 = now()
                    val trip = (t4 - e.sent) - (msg.sentAt - e.got)
                    val c = clock
                    // The quickest answer says it best.
                    if (trip in 0..10_000 && (c == null || trip <= c.trip || t4 - c.at > 10 * 60_000))
                        clock = Clock(((e.got - e.sent) + (msg.sentAt - t4)) / 2, trip, t4)
                }
                msg.seen?.forEach(pending::remove)
                lastSeek = 0; corrections = 0
                align()
                report()
            }
            "part" -> { box.add(msg); if (msg.from == host?.msg?.from) align() }
            // Another friend's change (this device follows once the host has made it).
            "do" -> when (msg.op) {
                Op.ADD -> msg.track?.let { onEvent(TogetherEvent.Added(it.title.take(300))) }
                Op.NOW -> msg.track?.let { onEvent(TogetherEvent.Played(it.title.take(300))) }
            }
        }
    }

    /** The host's queue; its current song is the exact recording the state names. */
    private fun queueOf(s: TogetherMessage): List<SharedSong>? {
        val id = TogetherCodec.queueId(s.q ?: return null)
        val list = box.get(s.from, id) ?: return null
        val track = s.track ?: return null
        if (s.i !in list.indices) return null
        if (list[s.i].t.id == track.id) return list
        // Already playing here under its other name: then it keeps that one.
        if (p.ui.value.track?.id == list[s.i].t.id) return list
        return list.toMutableList().also { it[s.i] = it[s.i].copy(t = track) }.also { box.replace(s.from, id, it) }
    }

    /** Where the host is in the song by now. */
    private fun target(h: Host): Long {
        if (!h.msg.playing) return h.msg.positionMs
        val passed = clock?.let { now() + it.offset - h.msg.sentAt } ?: (now() - h.at + h.age)
        val at = h.msg.positionMs + passed.coerceAtLeast(0)
        val duration = h.msg.track?.durationMs ?: 0
        return if (duration > 0) at.coerceAtMost(duration) else at
    }

    private val busy: Boolean get() = pending.isNotEmpty() || settling?.isActive == true

    /** Brings this device's player in line with the host. Does nothing when it already is. */
    private fun align() {
        val h = host ?: return
        val s = h.msg
        val track = s.track ?: return // nothing plays there: what plays here may go on
        if (busy) return
        val ui = p.ui.value
        val queue = queueOf(s)
        val list = queue ?: listOf(SharedSong(track))
        val i = if (queue != null) s.i else 0
        val key = "${s.q}/${s.i}/${track.id}"
        val isNew = key != appliedKey
        val rightSong = ui.track != null && (ui.track.id == list[i].t.id || ui.track.id == track.id)
        val duration = p.durationMs.takeIf { it > 0 && rightSong } ?: track.durationMs
        val target = target(h)
        if (!isNew && !rightSong) {
            if (now() - changedAt < 2_000) return // the player is still changing
            if (s.playing) {
                // Went on by itself: a moment early at the end of the song, or because it can't play it.
                if (duration > 0 && target < duration - 15_000 && cantPlay != key) {
                    cantPlay = key; lastWant = false
                    quietly { p.pause() }
                    report()
                }
                return
            }
        }
        if (isNew) { appliedKey = key; cantPlay = null; report() }
        val want = s.playing && !hold && cantPlay != key
        val sameQueue = queue == null || (ui.queueIndex == i && ui.queue.size == list.size && ui.queue.indices.all { ui.queue[it].id == list[it].t.id })
        if (!rightSong || !sameQueue) {
            lastWant = want
            if (!rightSong) { changedAt = now(); lastSeek = now() }
            else if (now() - changedAt < 600) return // (the phone's player shows a change a moment later)
            changedAt = now()
            quietly { p.follow(list.map { it.t }, list.map { it.auto }, i, if (rightSong) p.positionMs else target, want) }
        } else if (ui.playWhenReady != want) {
            // The song is over here; the next one starts when the host gets there.
            if (!want || duration <= 0 || target < duration - 1_500) { lastWant = want; quietly { if (want) p.resume() else p.pause() } }
        }
        if (s.v >= 2 && ui.repeatMode != s.repeat) quietly { p.setRepeat(s.repeat) }
        if (!rightSong || hold || cantPlay == key || ui.isBuffering || (want && !ui.isPlaying)) return
        if (want && duration > 0 && target > duration - 2_000) return
        val off = p.positionMs - target
        // Close at first; then only when it is worth the small gap in the music.
        val allowed = if (!want) 800 else if (corrections == 0) 500 else if (corrections >= 3) 3_000 else 1_200
        if (abs(off) > allowed && now() - lastSeek > 4_000) {
            lastSeek = now(); corrections++
            quietly { p.seekTo(target.coerceAtLeast(0)) }
        }
    }

    private fun quietly(block: () -> Unit) { quiet = true; try { block() } finally { quiet = false } }

    /** Play or pause changed on this device: by itself, or right after a button. */
    private fun playChanged(plays: Boolean) {
        val s = host?.msg ?: return
        if (busy || s.track == null) return
        val ui = p.ui.value
        if (plays) { if (hold) { hold = false; lastWant = true; report(); align() }; return }
        if (!lastWant || !s.playing) return
        val duration = p.durationMs.takeIf { it > 0 } ?: s.track.durationMs
        when {
            ui.error != null -> { cantPlay = appliedKey; lastWant = false }
            duration > 0 && target(host!!) > duration - 5_000 -> return // the end of the song
            else -> { hold = true; lastWant = false }
        }
        report()
    }

    // ---- Pressed on this device -----------------------------------------------------------

    /** False: nobody to tell (yet), or this class did it itself. */
    private fun canAsk(): Boolean {
        if (quiet) return false
        val s = host?.msg ?: return false
        if (s.v >= 2) return true
        if (now() - oldHostSaid > 30_000) { oldHostSaid = now(); onEvent(TogetherEvent.OldHost) }
        return false
    }

    /** Play, pause, another song of the queue, seek, repeat. [moved]: the position counts too. */
    fun touched(moved: Boolean) {
        if (!canAsk()) return
        if (moved) this.moved = true
        // Quick taps become one change.
        settling?.cancel()
        settling = scope.launch { delay(250); settling = null; settle() }
    }

    private fun settle() {
        val h = host ?: return
        val s = h.msg
        val ui = p.ui.value
        val track = ui.track ?: return
        val withPosition = moved
        moved = false
        val sameSong = track.id == s.track?.id || queueOf(s)?.getOrNull(s.i)?.t?.id == track.id
        if (hold && ui.playWhenReady) {
            hold = false; report()
            // Back after a pause on this device only: catch up, nobody else has to notice.
            if (s.playing && sameSong && !withPosition) { lastWant = true; align(); return }
        }
        val playing = if (hold) s.playing else ui.playWhenReady
        lastWant = ui.playWhenReady
        if (sameSong) cantPlay = null
        send(TogetherMessage(
            type = "do", op = Op.AT, songs = listOf(track.id), step = if (queueOf(s) != null) ui.queueIndex - s.i else 0,
            playing = playing, positionMs = if (withPosition) p.positionMs else -1, repeat = ui.repeatMode,
            hostAt = clock?.let { now() + it.offset } ?: 0,
        ))
    }

    /** True: only the host does it (it decides the mixed order), and this device follows. */
    fun plays(songs: List<Track>, first: Int, shuffle: Boolean): Boolean {
        if (!canAsk()) return false
        val from = (first - 10).coerceAtLeast(0)
        val window = songs.subList(from, (first + 61).coerceAtMost(songs.size))
        startedHere()
        send(TogetherMessage(type = "do", op = Op.PLAY, step = first - from, shuffle = shuffle), window)
        return shuffle
    }

    fun playsNow(track: Track) { if (canAsk()) { startedHere(); send(TogetherMessage(type = "do", op = Op.NOW, track = track)) } }
    fun adds(track: Track) { if (canAsk()) send(TogetherMessage(type = "do", op = Op.ADD, track = track)) }

    fun moves(order: List<Int>) {
        if (!canAsk()) return
        val queue = p.ui.value.queue
        send(TogetherMessage(type = "do", op = Op.MOVE, songs = order.mapNotNull { queue.getOrNull(it)?.id }))
    }

    fun removes(place: Int) {
        val ui = p.ui.value
        val id = ui.queue.getOrNull(place)?.id ?: return
        if (canAsk()) send(TogetherMessage(type = "do", op = Op.REMOVE, songs = listOf(id), step = place - ui.queueIndex))
    }

    /** True: the host mixes the queue, and this device follows. */
    fun shuffles(): Boolean {
        if (quiet || host?.msg?.track == null) return false
        if (!canAsk()) return true
        send(TogetherMessage(type = "do", op = Op.SHUFFLE, shuffle = !(shuffle ?: false)))
        return true
    }

    private fun startedHere() { hold = false; cantPlay = null; lastWant = true; settling?.cancel(); settling = null; moved = false }

    private fun send(change: TogetherMessage, songs: List<Track>? = null) {
        val id = ListenTogether.randomId(8)
        pending[id] = now()
        // Whatever comes of it, this device lines up with the host again afterwards.
        appliedKey = null
        scope.launch {
            val parts = songs?.let { list -> TogetherCodec.pack(list.map { SharedSong(it) }) }.orEmpty()
            // In the order they were made.
            val sent = posting.withLock {
                val msg = change.copy(v = 2, from = me, id = id, sentAt = now(), parts = parts.size)
                coroutineScope {
                    val pieces = parts.mapIndexed { k, data ->
                        async { relay.post(topic, TogetherMessage(v = 2, type = "part", from = me, id = id, part = k, parts = parts.size, data = data)) }
                    }
                    (pieces + async { relay.post(topic, msg) }).awaitAll().firstOrNull { it != Sent.OK } ?: Sent.OK
                }
            }
            if (sent == Sent.OK) return@launch
            // Not told: this device goes back to what everyone hears.
            if (pending.remove(id) != null) onEvent(if (sent == Sent.LIMITED) TogetherEvent.RelayFull else TogetherEvent.NotSent)
            align()
        }
    }

    private fun report() {
        val s = host?.msg
        show(TogetherState.Listening(
            code, s?.track, connected = connected && s != null, people = s?.people ?: 0, canControl = s == null || s.v >= 2,
            note = when { cantPlay != null && cantPlay == appliedKey -> ListenNote.CANT_PLAY; hold -> ListenNote.PAUSED_HERE; else -> null },
        ))
    }

    private companion object {
        const val ANSWER_MS = 8_000L
    }
}
