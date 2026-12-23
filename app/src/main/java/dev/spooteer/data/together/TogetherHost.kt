package dev.spooteer.data.together

import dev.spooteer.data.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * The device that opened the session. Its player is the one everybody follows: it says what plays
 * and what comes next, and it carries out what friends change, so changes made at the same moment
 * end up in one order for all.
 */
internal class TogetherHost(
    private val relay: TogetherRelay,
    private val topic: String,
    private val me: String,
    private val p: TogetherPlayer,
    private val now: () -> Long,
    /** Spotify songs go out as the exact YouTube recording heard here. */
    private val videoIdOf: (Track) -> String?,
    private val onPeople: (Int) -> Unit,
    private val onConnected: (Boolean) -> Unit,
    private val onEvent: (TogetherEvent) -> Unit,
) {
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    /** Friends, and when they were last heard from. */
    private val friends = HashMap<String, Long>()
    private val box = TogetherCodec.Box()
    private val waiting = LinkedHashMap<String, TogetherMessage>()
    private val done = LinkedHashSet<String>()
    private val seen = ArrayDeque<String>()
    private var echo: TogetherEcho? = null
    private var changingUntil = 0L
    private lateinit var scope: CoroutineScope

    /** The queue friends have: [keys] song by song, sent as number [q]. */
    private class SentQueue(val q: Int, val keys: List<String>)
    private var sentQueue: SentQueue? = null
    private var lastQ = 0

    /** What friends think: the position at [at], going on while [playing]. */
    private var toldPos = 0L
    private var toldAt = 0L
    private var toldPlaying = false
    private var lastPost = 0L
    /** Meant to play but silent (slow internet, a phone call): since when, and if friends wait. */
    private var silentSince = 0L
    private var friendsWait = false

    suspend fun run() = coroutineScope {
        scope = this
        launch { relay.follow(topic, null, onConnected, ::handle) }
        launch { send() }
        launch {
            p.ui.map { u -> listOf(u.track?.id, u.playWhenReady, u.shuffle, u.repeatMode, u.queueIndex, u.upcoming.map { u.queue.getOrNull(it)?.id }) }
                .distinctUntilChanged().collect { dirty.trySend(Unit) }
        }
        while (isActive) {
            delay(1000)
            watch()
        }
    }

    /** Something was pressed here; seeking shows nowhere else. */
    fun touched() {
        scope.launch { delay(300); watch() }
    }

    private fun watch() {
        val t = now()
        val ui = p.ui.value
        if (ui.playWhenReady && !ui.isPlaying) {
            // A short wait is for this device only; friends wait along after 4 s.
            if (silentSince == 0L) silentSince = t
            if (t - silentSince > 4_000 && !friendsWait) { friendsWait = true; dirty.trySend(Unit) }
        } else {
            silentSince = 0L
            if (friendsWait) { friendsWait = false; dirty.trySend(Unit) }
            val expected = if (toldPlaying) toldPos + (t - toldAt) else toldPos
            if (ui.track != null && abs(p.positionMs - expected) > 1_200) dirty.trySend(Unit)
        }
        val gone = friends.filterValues { t - it > GONE_MS }.keys.toList()
        if (gone.isNotEmpty()) { gone.forEach(friends::remove); onPeople(friends.size); dirty.trySend(Unit) }
        if (t - lastPost > STILL_HERE_MS) dirty.trySend(Unit)
    }

    // ---- Telling friends -------------------------------------------------------------------

    private suspend fun send() {
        for (x in dirty) {
            var wait = 2_000L
            while (true) {
                // Changes come in groups (a song, then its queue): one message for all of them.
                delay(120)
                while (now() < changingUntil) delay(40)
                while (dirty.tryReceive().isSuccess) Unit
                val r = post()
                if (r == Sent.OK) break
                if (r == Sent.LIMITED) { onEvent(TogetherEvent.RelayFull); wait = 60_000 }
                delay(wait)
                wait = (wait * 2).coerceAtMost(60_000)
            }
        }
    }

    private suspend fun post(): Sent = coroutineScope {
        val ui = p.ui.value
        val (order, at) = ui.playOrder()
        val track = ui.track?.takeIf { it.id == ui.queue.getOrNull(ui.queueIndex)?.id } ?: ui.track
        var newQueue: List<SharedSong>? = null
        var place = 0
        if (track != null && order.isNotEmpty()) {
            fun key(p: Int) = ui.queue[p].id + if (ui.queueAuto.getOrNull(p) == true) "+" else ""
            val rest = order.drop(at + 1).map(::key)
            val known = sentQueue?.let { s -> s.keys.indices.firstOrNull { i -> s.keys[i] == key(order[at]) && fits(s.keys.drop(i + 1), rest) } }
            if (known != null) place = known
            else {
                val from = (at - BEFORE).coerceAtLeast(0)
                val window = order.subList(from, (at + 1 + AHEAD).coerceAtMost(order.size))
                newQueue = window.map { SharedSong(wire(ui.queue[it]), ui.queueAuto.getOrNull(it) == true) }
                sentQueue = SentQueue(++lastQ, window.map(::key))
                place = at - from
            }
        }
        val q = if (track == null || order.isEmpty()) null else sentQueue?.q
        toldPos = p.positionMs
        toldAt = now()
        toldPlaying = ui.playWhenReady && !friendsWait
        val state = TogetherMessage(
            v = 2, type = "state", from = me, track = track?.let(::wire), playing = toldPlaying, positionMs = toldPos, sentAt = toldAt,
            q = q, i = place, repeat = ui.repeatMode, shuffle = ui.shuffle, people = friends.size,
            seen = seen.toList().ifEmpty { null }, echo = echo,
        )
        echo = null
        // The state goes first, so a new song starts at once; the queue fills in around it.
        val sent = relay.post(topic, state)
        if (sent == Sent.OK) lastPost = now()
        if (newQueue != null) {
            val parts = TogetherCodec.pack(newQueue)
            val ok = sent == Sent.OK && parts.mapIndexed { k, data ->
                async {
                    val m = TogetherMessage(v = 2, type = "part", from = me, id = TogetherCodec.queueId(q!!), part = k, parts = parts.size, data = data)
                    relay.post(topic, m) == Sent.OK || run { delay(1_500); relay.post(topic, m) == Sent.OK }
                }
            }.awaitAll().all { it }
            if (!ok) { sentQueue = null; if (sent == Sent.OK) return@coroutineScope Sent.FAILED }
        }
        sent
    }

    /** Friends' list still shows what comes next: the same songs, or enough of them. */
    private fun fits(theirs: List<String>, rest: List<String>) =
        theirs.size <= rest.size && rest.subList(0, theirs.size) == theirs && (theirs.size == rest.size || theirs.size >= 10)

    private fun wire(t: Track): Track = if (t.isYouTube) t else videoIdOf(t)?.let { t.copy(id = Track.YT + it) } ?: t

    // ---- Friends' changes -----------------------------------------------------------------

    private fun handle(m: RelayMessage) {
        val msg = m.msg
        val from = msg.from ?: return
        if (from == me) return
        when (msg.type) {
            "hello" -> if (m.ageMs < GONE_MS) {
                heard(from)
                if (msg.sentAt > 0) echo = TogetherEcho(from, msg.sentAt, now())
                if (msg.again) sentQueue = null
                if (!msg.still) dirty.trySend(Unit)
            }
            "bye" -> if (friends.remove(from) != null) { onPeople(friends.size); dirty.trySend(Unit) }
            "part" -> { box.add(msg); waiting.values.toList().forEach(::tryDo) }
            // Not one that comes in late, after this device was offline for a while.
            "do" -> if (m.ageMs < 30_000 && msg.id != null && done.add(msg.id)) {
                while (done.size > 200) done.remove(done.first())
                heard(from)
                if (msg.sentAt > 0) echo = TogetherEcho(from, msg.sentAt, now())
                waiting[msg.id] = msg
                while (waiting.size > 10) waiting.remove(waiting.keys.first())
                tryDo(msg)
            }
        }
    }

    private fun heard(from: String) {
        if (friends.size >= 100 && from !in friends) return
        if (friends.put(from, now()) == null) { onPeople(friends.size); dirty.trySend(Unit) }
    }

    private fun tryDo(msg: TogetherMessage) {
        val songs = if (msg.parts > 0) (box.get(msg.from, msg.id) ?: return) else emptyList()
        waiting.remove(msg.id)
        // The player shows the change a moment later; the answer waits for it.
        changingUntil = now() + 200
        carryOut(msg, songs.map { it.t })
        scope.launch {
            delay(180)
            seen.addLast(msg.id!!)
            while (seen.size > 12) seen.removeFirst()
            dirty.trySend(Unit)
        }
    }

    private fun carryOut(msg: TogetherMessage, songs: List<Track>) {
        val ui = p.ui.value
        val one = msg.track?.let(TogetherCodec::accept)
        when (msg.op) {
            Op.AT -> goTo(msg)
            Op.PLAY -> if (songs.isNotEmpty()) {
                val first = msg.step.coerceIn(songs.indices)
                p.play(songs, first, msg.shuffle)
                onEvent(TogetherEvent.Played(songs[first].title))
            }
            Op.NOW -> one?.let { p.playNow(it); onEvent(TogetherEvent.Played(it.title)) }
            Op.ADD -> one?.let { p.addToQueue(it); onEvent(TogetherEvent.Added(it.title)) }
            Op.MOVE -> {
                // Songs the friend didn't know about keep their order after the others.
                val left = ui.upcoming.filter { it in ui.queue.indices }.toMutableList()
                if (left.size != ui.upcoming.size) return
                val order = msg.songs.orEmpty().mapNotNull { id -> left.firstOrNull { same(ui.queue[it], id) }?.also(left::remove) }
                if (order.isNotEmpty()) p.moveUpcoming(order + left)
            }
            Op.REMOVE -> placeOf(msg.songs?.firstOrNull(), msg.step)?.let { if (it != ui.queueIndex) p.removeAt(it) }
            Op.SHUFFLE -> if (ui.shuffle != msg.shuffle) p.toggleShuffle()
        }
    }

    private fun goTo(msg: TogetherMessage) {
        val place = placeOf(msg.songs?.firstOrNull(), msg.step) ?: return
        val ui = p.ui.value
        if (place != ui.queueIndex) p.skipToIndex(place)
        else if (msg.positionMs >= 0) {
            val late = if (msg.playing && msg.hostAt > 0) (now() - msg.hostAt).coerceIn(0, 10_000) else 0
            if (abs(p.positionMs - msg.positionMs - late) > 1_000) p.seekTo(msg.positionMs + late)
        }
        if (msg.repeat != ui.repeatMode) p.setRepeat(msg.repeat)
        if (msg.playing != p.ui.value.playWhenReady) { if (msg.playing) p.resume() else p.pause() }
    }

    /** The queue place of song [id], the one nearest to [step] places from the current song. */
    private fun placeOf(id: String?, step: Int): Int? {
        val ui = p.ui.value
        val (order, at) = ui.playOrder()
        if (id == null) return null
        return order.indices.filter { same(ui.queue[order[it]], id) }.minByOrNull { abs(it - at - step) }?.let(order::get)
    }

    private fun same(t: Track, id: String) = t.id == id || wire(t).id == id

    private companion object {
        /** Songs sent before and after the current one (3 messages at most). */
        const val BEFORE = 10
        const val AHEAD = 60
    }
}

/** What a friend can ask for. */
internal object Op {
    const val AT = "at"
    const val PLAY = "play"
    const val NOW = "now"
    const val ADD = "add"
    const val MOVE = "move"
    const val REMOVE = "remove"
    const val SHUFFLE = "shuffle"
}

/** Every device says something at least this often; one not heard from for [GONE_MS] has left. */
internal const val STILL_HERE_MS = 10 * 60_000L
internal const val GONE_MS = 25 * 60_000L
