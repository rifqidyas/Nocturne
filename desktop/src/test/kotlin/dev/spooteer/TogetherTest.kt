package dev.spooteer

import android.content.Context
import com.sun.net.httpserver.HttpServer
import dev.spooteer.data.model.Track
import dev.spooteer.data.together.ListenNote
import dev.spooteer.data.together.ListenTogether
import dev.spooteer.data.together.TogetherEnd
import dev.spooteer.data.together.TogetherEvent
import dev.spooteer.data.together.TogetherMessage
import dev.spooteer.data.together.TogetherPlayer
import dev.spooteer.data.together.TogetherState
import dev.spooteer.i18n.Lang
import dev.spooteer.playback.PlayerController
import dev.spooteer.playback.PlayerUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** "Dengar bersama" with several devices, over real HTTP and a stand-in for ntfy.sh on this computer. */
class TogetherTest {
    /** The parts of ntfy.sh that are used, with its limit of 4096 bytes per message. */
    private class Relay {
        class Line(val n: Int, val text: String, val body: String)
        val lines = ArrayList<Line>()
        @Volatile var status = 200
        private val open = ArrayList<LinkedBlockingQueue<Line>>()
        private val pool = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val url get() = "http://127.0.0.1:${server.address.port}"

        init {
            server.executor = pool
            server.createContext("/") { x ->
                runCatching {
                    if (x.requestMethod == "POST") {
                        val body = x.requestBody.readBytes()
                        Thread.sleep(40)
                        if (status == 200) { check(body.size <= 4096) { "Message of ${body.size} bytes" }; add(String(body)) }
                        x.sendResponseHeaders(status, -1)
                    } else {
                        val since = x.requestURI.query.substringAfter("since=").substringBefore('&')
                        val queue = LinkedBlockingQueue<Line>()
                        val old = synchronized(lines) {
                            if ("poll" !in x.requestURI.query) open += queue
                            val from = since.removePrefix("m").toIntOrNull()?.takeIf { since.startsWith("m") } ?: -1
                            lines.filter { it.n > from }
                        }
                        x.sendResponseHeaders(200, 0)
                        val out = x.responseBody
                        old.forEach { out.write(it.text.toByteArray()) }
                        out.flush()
                        while ("poll" !in x.requestURI.query) {
                            val l = queue.poll(500, TimeUnit.MILLISECONDS)
                            out.write((l?.text ?: "{\"id\":\"k\",\"event\":\"keepalive\"}\n").toByteArray()); out.flush()
                        }
                    }
                }
                x.close()
            }
            server.start()
        }

        fun add(body: String) = synchronized(lines) {
            val n = lines.size
            val text = buildJsonObject { put("id", "m$n"); put("time", System.currentTimeMillis() / 1000); put("event", "message"); put("message", body) }.toString() + "\n"
            Line(n, text, body).let { l -> lines += l; open.forEach { it += l } }
        }
        val count get() = synchronized(lines) { lines.size }
        fun close() { server.stop(0); pool.shutdownNow() }
    }

    /** A player without sound: songs run on the clock, and buttons tell the session like the real ones do. */
    private class Player(scope: CoroutineScope, private val session: () -> ListenTogether) : TogetherPlayer {
        private class Item(val t: Track, val auto: Boolean)
        private var items = ArrayList<Item>()
        private var index = 0
        private var plays = false
        private var base = 0L
        private var at = 0L
        private var shuffle = false
        private var repeat = 0
        /** How often a song started. */
        var starts = 0
        var seeks = 0
        override val ui = MutableStateFlow(PlayerUi())
        init { scope.launch { while (true) { delay(30); if (plays && durationMs in 1..positionMs && index + 1 < items.size) { index++; start(0) } } } }

        private fun show() {
            ui.value = PlayerUi(track = items.getOrNull(index)?.t, isPlaying = plays && items.isNotEmpty(), playWhenReady = plays, shuffle = session().sharedShuffle ?: shuffle, repeatMode = repeat,
                queue = items.map { it.t }, queueAuto = items.map { it.auto }, queueIndex = index, upcoming = (index + 1 until items.size).toList())
        }
        private fun start(ms: Long) { starts++; base = ms; at = System.currentTimeMillis(); show() }
        override val positionMs get() = base + if (plays) System.currentTimeMillis() - at else 0
        override val durationMs get() = items.getOrNull(index)?.t?.durationMs ?: 0

        override fun play(songs: List<Track>, index: Int, shuffle: Boolean) {
            if (session().plays(songs, index, shuffle)) return
            items = ArrayList(songs.map { Item(it, false) }); this.index = index; this.shuffle = shuffle
            if (shuffle) { val now = items[index]; items = ArrayList(listOf(now) + (items - now).reversed()); this.index = 0 }
            plays = true; start(0)
        }
        override fun playNow(track: Track) { session().playsNow(track); items.add(index + 1, Item(track, false)); index++; plays = true; start(0) }
        override fun addToQueue(track: Track) { session().adds(track); items.add(index + 1, Item(track, false)); show() }
        override fun moveUpcoming(order: List<Int>) { session().moves(order); items = ArrayList(items.take(index + 1) + order.map { items[it] }); show() }
        override fun removeAt(place: Int) { session().removes(place); items.removeAt(place); if (place < index) index--; show() }
        override fun skipToIndex(place: Int) { session().touched(true); index = place; plays = true; start(0) }
        override fun seekTo(ms: Long) { session().touched(true); seeks++; base = ms; at = System.currentTimeMillis() }
        override fun resume() { if (!plays) { at = System.currentTimeMillis(); plays = true; show() } }
        override fun pause() { if (plays) { base = positionMs; plays = false; show() } }
        override fun toggleShuffle() { if (session().shuffles()) return; shuffle = !shuffle; items = ArrayList(items.take(index + 1) + items.drop(index + 1).reversed()); show() }
        override fun setRepeat(mode: Int) { session().touched(false); repeat = mode; show() }
        override fun follow(songs: List<Track>, auto: List<Boolean>, index: Int, positionMs: Long, play: Boolean) {
            val same = items.getOrNull(this.index)?.t?.id == songs[index].id && !(items.map { it.t.id } == songs.map { it.id } && this.index != index)
            items = ArrayList(songs.mapIndexed { i, t -> Item(t, auto[i]) }); this.index = index; shuffle = false
            if (same) { if (play) resume() else pause(); show() } else { plays = play; start(positionMs) }
        }
        override fun close() = Unit

        fun toggle() { session().touched(false); if (plays) pause() else resume() }
        fun next() { session().touched(true); if (index + 1 < items.size) { index++; start(0) } }
        /** Goes on by itself, as after a song that can't be played. */
        fun skipByItself() { index++; start(0) }
        val song get() = ui.value.track?.id
        val queue get() = ui.value.queue.map { it.title }
        val next get() = queue.drop(ui.value.queueIndex + 1)
    }

    private inner class Device(url: String, scope: CoroutineScope, clockOff: Long = 0) {
        constructor(relay: Relay, scope: CoroutineScope, clockOff: Long = 0) : this(relay.url, scope, clockOff)
        val together = ListenTogether(http, url, now = { System.currentTimeMillis() + clockOff }) { null }
        val player = Player(scope) { together }
        val events = ArrayList<TogetherEvent>()
        init { scope.launch(start = CoroutineStart.UNDISPATCHED) { together.events.collect { events += it } } }
        val listening get() = together.state.value as? TogetherState.Listening
        val hosting get() = together.state.value as? TogetherState.Hosting
        fun host(code: String = CODE) { together.host(player, code) }
        fun join(code: String = CODE) { together.join(code, player) }
    }

    private val http = OkHttpClient()
    private fun song(n: Int, ms: Long = 200_000) = Track("yt:song%07d".format(n), "Lagu $n", listOf("Artis $n"), album = "Album $n",
        artworkUrl = "https://lh3.googleusercontent.com/" + (0 until 60).map { "abcdefghijklmnopqrstuvwxyz0123456789"[(n * 31 + it * it * 7) % 36] }.joinToString("") + "=w544-h544-l90-rj", durationMs = ms)
    private val songs = (1..80).map { song(it) }

    private suspend fun until(what: String, ms: Long = 6_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) { assertTrue("Not in time: $what", System.currentTimeMillis() < end); delay(20) }
        println("$what: ${ms - (end - System.currentTimeMillis())} ms")
    }

    private fun session(test: suspend CoroutineScope.(Relay) -> Unit) {
        Lang.apply("ID")
        val relay = Relay()
        try { runBlocking { withTimeout(60_000) { withContext(Dispatchers.Main) { val work = Job(); try { CoroutineScope(coroutineContext + work).test(relay) } finally { work.cancel() } } } } }
        finally { relay.close() }
    }

    private fun near(a: Device, b: Device, ms: Long = 1_000) = abs(a.player.positionMs - b.player.positionMs) < ms

    @Test fun friendsHearTheSameSongAndSeeTheQueue() = session { relay ->
        val a = Device(relay, this); val b = Device(relay, this, clockOff = 45_000)
        a.player.play(songs, 20, false); a.player.seekTo(60_000)
        a.host(); until("hosting") { a.hosting?.connected == true }
        b.join()
        until("the same song") { b.player.song == a.player.song }
        until("the queue") { b.player.queue.size > 60 }
        assertEquals(a.player.next.take(59), b.player.next.take(59))
        until("counted") { a.hosting?.listeners == 1 && b.listening?.people == 1 }
        delay(1_500)
        // Although this phone's clock is 45 s ahead.
        assertTrue("${a.player.positionMs} ${b.player.positionMs}", near(a, b))
        assertEquals("the song started once", 1, b.player.starts)
        // What the host does.
        val before = relay.count
        a.player.next(); until("next") { b.player.song == songs[21].id && near(a, b) }
        a.player.toggle(); until("paused") { !b.player.ui.value.isPlaying }
        a.player.toggle(); until("playing") { b.player.ui.value.isPlaying }
        a.player.seekTo(100_000); until("seek") { near(a, b) }
        assertTrue("few messages: ${relay.count - before}", relay.count - before <= 5)
    }

    @Test fun everyoneChangesTheMusicAndTheQueue() = session { relay ->
        val a = Device(relay, this); val b = Device(relay, this, clockOff = -20_000); val c = Device(relay, this)
        a.player.play(songs.take(12), 0, false)
        a.host(); b.join(); c.join()
        until("all here") { a.hosting?.listeners == 2 && b.player.queue.size == 12 && c.player.queue.size == 12 }
        // Next, three quick taps.
        repeat(3) { b.player.next() }
        assertEquals("at once on the device itself", songs[3].id, b.player.song)
        until("everywhere") { a.player.song == songs[3].id && c.player.song == songs[3].id }
        // Another song from the queue, a seek, pause and play.
        c.player.skipToIndex(1); until("song picked") { a.player.song == songs[1].id && b.player.song == songs[1].id }
        b.player.seekTo(90_000); until("seek") { a.player.positionMs > 89_000 && near(a, c) && near(a, b) }
        c.player.toggle(); until("pause") { !a.player.ui.value.isPlaying && !b.player.ui.value.isPlaying }
        delay(1_200); assertTrue(near(a, b)); assertFalse(c.player.ui.value.isPlaying)
        b.player.toggle(); until("play") { a.player.ui.value.isPlaying && c.player.ui.value.isPlaying }
        // Two friends add a song at the same moment: both stay, in the same order for everyone.
        b.player.addToQueue(song(101)); c.player.addToQueue(song(102))
        until("both added") { a.player.next.take(2).toSet() == setOf("Lagu 101", "Lagu 102") }
        until("same queue") { b.player.queue == a.player.queue && c.player.queue == a.player.queue }
        until("the host is told") { a.events.containsAll(listOf(TogetherEvent.Added("Lagu 101"), TogetherEvent.Added("Lagu 102"))) }
        until("so are friends") { TogetherEvent.Added("Lagu 101") in c.events }
        // Dragging and removing.
        val at = b.player.ui.value.queueIndex
        b.player.moveUpcoming(b.player.ui.value.upcoming.reversed())
        until("moved") { a.player.next.first() == "Lagu 12" && c.player.queue == a.player.queue }
        c.player.removeAt(at + 1); until("removed") { "Lagu 12" !in a.player.queue && b.player.queue == a.player.queue }
        // Repeat and shuffle.
        b.player.setRepeat(2); until("repeat") { a.player.ui.value.repeatMode == 2 && c.player.ui.value.repeatMode == 2 }
        val order = a.player.next
        c.player.toggleShuffle(); until("shuffle") { a.player.ui.value.shuffle && b.player.ui.value.shuffle && a.player.next != order && c.player.queue == a.player.queue }
        // A whole new list, and one song in between.
        b.player.play(songs.drop(30), 5, false)
        until("new list") { a.player.song == songs[35].id && c.player.song == songs[35].id && c.player.queue == a.player.queue.take(66) }
        c.player.playNow(song(200)); until("one song") { a.player.song == song(200).id && b.player.song == song(200).id }
        until("its queue goes on after it") { b.player.next.firstOrNull() == "Lagu 37" }
        // Nothing keeps being sent once it is quiet.
        delay(1_500); val sent = relay.count; delay(2_500); assertEquals(sent, relay.count)
        assertTrue(b.events.none { it is TogetherEvent.NoAnswer || it is TogetherEvent.NotSent })
    }

    @Test fun songsFollowEachOtherWithoutABreak() = session { relay ->
        val a = Device(relay, this); val b = Device(relay, this)
        a.player.play((1..4).map { song(it, 4_000) }, 0, false)
        a.host(); b.join(); until("joined") { b.player.queue.size == 4 }
        until("the third song", 12_000) { a.player.ui.value.queueIndex == 2 && b.player.ui.value.queueIndex == 2 }
        delay(600)
        assertTrue(near(a, b)); assertEquals("each song started once", 3, b.player.starts)
        assertEquals(null, b.listening?.note)
    }

    @Test fun pausedByItselfAndSongsThatDontPlayHere() = session { relay ->
        val a = Device(relay, this); val b = Device(relay, this)
        a.player.play(songs.take(10), 0, false)
        a.host(); b.join(); until("joined") { b.player.queue.size == 10 }
        delay(300)
        b.player.pause() // headphones pulled out
        until("said") { b.listening?.note == ListenNote.PAUSED_HERE }
        delay(1_500); assertTrue("the others go on", a.player.ui.value.isPlaying)
        a.player.next(); until("follows silently") { b.player.song == songs[1].id }
        delay(1_300); assertFalse("no sudden music", b.player.ui.value.isPlaying)
        val seeks = a.player.seeks
        b.player.toggle(); until("caught up") { b.player.ui.value.isPlaying && near(a, b) && b.listening?.note == null }
        assertEquals("nobody else noticed", seeks, a.player.seeks); assertTrue(a.player.ui.value.isPlaying)
        // This device can't play the song and goes on to the next by itself: it waits for the others.
        delay(2_200); b.player.skipByItself()
        until("waits") { b.listening?.note == ListenNote.CANT_PLAY && !b.player.ui.value.isPlaying }
        assertEquals(songs[1].id, a.player.song)
        a.player.next(); until("in again") { b.player.song == songs[2].id && b.player.ui.value.isPlaying && near(a, b) }
        assertEquals(null, b.listening?.note)
    }

    @Test fun aChangeThatDoesntGetThroughIsUndone() = session { relay ->
        val a = Device(relay, this); val b = Device(relay, this)
        a.player.play(songs.take(10), 0, false)
        a.host(); b.join(); until("joined") { b.player.queue.size == 10 && a.hosting?.listeners == 1 }
        delay(300)
        relay.status = 429
        b.player.next(); assertEquals(songs[1].id, b.player.song)
        until("back") { b.player.song == songs[0].id && near(a, b) }
        assertEquals(TogetherEvent.RelayFull, b.events.last())
        relay.status = 200
        b.player.next(); until("works again") { a.player.song == songs[1].id }
        // The host leaves: over for everyone, the music stays.
        a.together.stop()
        until("ended") { b.together.state.value == TogetherState.Ended(TogetherEnd.BY_HOST) }
        assertTrue(b.player.ui.value.isPlaying)
        b.player.next(); assertEquals(songs[2].id, b.player.song)
    }

    @Test fun leavingIsCountedAndAWrongCodeIsSaid() = session { relay ->
        val a = Device(relay, this); val b = Device(relay, this); val lost = Device(relay, this)
        launch { Relay().let { other -> val x = Device(other, this@session); x.join(); until("no such session", 16_000) { x.together.state.value == TogetherState.Ended(TogetherEnd.NOT_FOUND) }; other.close() } }
            .let { wrong ->
                a.host(); b.join(); lost.join()
                until("two") { a.hosting?.listeners == 2 }
                b.together.stop(); until("one") { a.hosting?.listeners == 1 && lost.listening?.people == 1 }
                // The host plays nothing yet; a friend starts the music.
                lost.player.play(songs.take(5), 2, false)
                until("started by a friend") { a.player.song == songs[2].id && a.player.ui.value.isPlaying }
                assertEquals(TogetherEvent.Played("Lagu 3"), a.events.last())
                wrong.join()
            }
    }

    @Test fun nocturne200StillWorksAlong() = session { relay ->
        // A host with 2.0.0: only it picks the music.
        val b = Device(relay, this)
        fun old(track: Track, pos: Long) = relay.add("""{"v":1,"type":"state","track":{"id":"${track.id}","title":"${track.title}","artists":["A"],"album":null,"durationMs":200000},"playing":true,"positionMs":$pos,"sentAt":${System.currentTimeMillis()},"from":"OLDHOST"}""")
        old(songs[0], 30_000); b.join()
        until("song") { b.player.song == songs[0].id && b.player.positionMs in 29_500..33_000 }
        assertEquals(false, b.listening?.canControl)
        b.player.toggle(); until("said") { TogetherEvent.OldHost in b.events }
        // Paused on this device alone, until play is pressed here again.
        old(songs[1], 0); until("next song") { b.player.song == songs[1].id && !b.player.ui.value.isPlaying }
        b.player.toggle(); until("plays along") { b.player.ui.value.isPlaying && b.player.positionMs < 5_000 }
        // What a 2.0.0 phone reads of a new host's messages.
        val text = ListenTogether.encode(TogetherMessage(v = 2, type = "state", track = songs[0], playing = true, positionMs = 5, sentAt = 6, from = "X", q = 1, seen = listOf("a")))
        for (field in listOf("\"type\":\"state\"", "\"track\":{\"id\":\"${songs[0].id}\"", "\"title\":", "\"artists\":[", "\"playing\":true", "\"positionMs\":5", "\"sentAt\":6", "\"from\":\"X\"")) assertTrue(field, field in text)
    }

    /** The real ntfy.sh, only when asked for (it allows about 250 messages a day): NOCTURNE_LIVE_RELAY=1. */
    @Test fun throughTheRealRelay() = session {
        assumeTrue(System.getenv("NOCTURNE_LIVE_RELAY") == "1")
        val code = ListenTogether.randomId(6)
        val a = Device(ListenTogether.RELAY, this); val b = Device(ListenTogether.RELAY, this, clockOff = 30_000)
        try {
            a.player.play(songs, 10, false); a.host(code); until("hosting", 15_000) { a.hosting?.connected == true }
            b.join(code); until("the queue", 15_000) { b.player.song == a.player.song && b.player.queue.size > 60 }
            delay(2_500); println("apart: ${b.player.positionMs - a.player.positionMs} ms"); assertTrue(near(a, b, 1_300))
            b.player.next(); until("next", 10_000) { a.player.song == b.player.song && a.player.song == songs[11].id }
            b.player.addToQueue(song(300)); until("added", 10_000) { a.player.next.first() == "Lagu 300" }
            a.player.next(); until("host's next", 10_000) { b.player.song == song(300).id }
        } finally { b.together.stop(); a.together.stop(); delay(1_500) }
    }

    /** The buttons of the real Windows player, listening along (its songs never load here). */
    @Test fun theWindowsPlayerTakesPart() = session { relay ->
        val dir = Files.createTempDirectory("nocturne-together").toFile()
        val ctx = Context(dir.resolve("files").apply { mkdirs() }, dir.resolve("cache").apply { mkdirs() })
        val app = AppContainer(ctx).also { DesktopApp.container = it }
        val together = ListenTogether(http, relay.url) { null }
        AppContainer::class.java.getDeclaredField("together\$delegate").apply { isAccessible = true }.set(app, lazyOf(together))
        val win = PlayerController(ctx).also { it.setVolume(0f) }
        // Ids that can't be looked up: no internet needed.
        val list = (1..12).map { Track("yt:t$it", "Lagu $it", listOf("A"), durationMs = 200_000) }
        val a = Device(relay, this)
        try {
            a.player.play(list, 3, false); a.host()
            together.join(CODE, win)
            until("follows") { win.ui.value.track?.id == "yt:t4" && win.ui.value.queue.size == 12 && win.ui.value.queueIndex == 3 }
            win.next(); until("next") { a.player.song == "yt:t5" }
            win.previousSong(); until("previous") { a.player.song == "yt:t4" }
            win.addToQueue(Track("yt:new", "Baru", listOf("A"))); until("queue") { a.player.next.first() == "Baru" }
            win.moveUpcoming(win.ui.value.upcoming.reversed()); until("order") { a.player.next.first() == "Lagu 12" }
            win.removeAt(4); until("removed") { a.player.next.first() == "Lagu 11" }
            win.cycleRepeat(); until("repeat") { a.player.ui.value.repeatMode == win.ui.value.repeatMode && a.player.ui.value.repeatMode != 0 }
            win.toggleShuffle(); until("shuffle") { a.player.ui.value.shuffle && win.ui.value.shuffle }
            win.pressPlay(false); until("pause") { !a.player.ui.value.isPlaying }
            win.play(list, 7, false); until("list") { a.player.song == "yt:t8" && a.player.ui.value.isPlaying }
            assertTrue("no Autoplay of its own", win.ui.value.queueAuto.none { it })
            together.stop(); assertFalse(win.ui.value.shuffle)
        } finally { together.stop(); win.pause(); a.together.stop() }
    }

    private companion object { const val CODE = "ABC234" }
}
