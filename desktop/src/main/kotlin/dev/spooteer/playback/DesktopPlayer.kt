package dev.spooteer.playback

import dev.spooteer.data.log.LogArea
import dev.spooteer.data.log.logName
import dev.spooteer.data.log.AppLog
import dev.spooteer.data.account.DayCount
import dev.spooteer.data.account.SyncDays
import dev.spooteer.data.source.Trouble
import android.content.Context
import androidx.media3.common.Player
import dev.spooteer.container
import dev.spooteer.data.local.PropertiesFile
import dev.spooteer.data.model.Track
import dev.spooteer.i18n.tr
import dev.spooteer.ui.components.QueueSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Everything except the playback position: changes rarely, so screens recompose rarely. */
data class PlayerUi(
    val track: Track? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    /** Play was pressed (also while it still loads or waits). */
    val playWhenReady: Boolean = false,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val queue: List<Track> = emptyList(),
    /** Same size as [queue]: true for songs added by Autoplay. */
    val queueAuto: List<Boolean> = emptyList(),
    val queueIndex: Int = 0,
    /** Queue places after the current song, in the order they will play. */
    val upcoming: List<Int> = emptyList(),
    /** What "previous" and "next" lead to (repeat included); null = nothing there. */
    val previousSong: QueueSong? = null,
    val nextSong: QueueSong? = null,
    val error: String? = null,
    /** Music videos play as audio on Windows. */
    val showingVideo: Boolean = false,
)

data class PlayerPosition(val positionMs: Long = 0, val durationMs: Long = 0) {
    val fraction: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/**
 * The Windows player: same API as the Android PlayerController, so the shared screens
 * work unchanged. Queue, shuffle, repeat and Autoplay follow the Android app's rules.
 * All calls come from the UI thread; JavaFX callbacks are moved back onto it.
 */
class PlayerController(context: Context) {
    private val c = context.container
    private val engine = AudioEngine()
    private val prefs = PropertiesFile(File(context.filesDir, "player.properties"))

    private class Item(val track: Track, val auto: Boolean, val userQueued: Boolean, var seq: Double)

    private val items = ArrayList<Item>()
    private var index = 0
    private var playWhenReady = false
    private var loaded = false
    private var buffering = false
    private var error: String? = null
    private var shuffle = false
    private var repeatMode = Player.REPEAT_MODE_OFF
    private var loadJob: Job? = null
    private var waitJob: Job? = null
    private var failuresInRow = 0
    /** The song being tried again, how often so far, and since when. */
    private var failedTrack: String? = null
    private var attempts = 0
    private var refusals = 0
    private var failedSince = 0L

    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui.asStateFlow()

    private val _position = MutableStateFlow(PlayerPosition())
    val position: StateFlow<PlayerPosition> = _position.asStateFlow()

    /** 0..1, remembered between sessions. */
    private val _volume = MutableStateFlow(prefs.get("volume")?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f)
    val volume: StateFlow<Float> = _volume.asStateFlow()

    init {
        engine.setVolume(_volume.value.toDouble())
        c.together.watchers += ::publish
    }

    fun connect() = Unit

    fun release() = engine.stop()

    fun setVolume(v: Float) {
        _volume.value = v.coerceIn(0f, 1f)
        engine.setVolume(_volume.value.toDouble())
        prefs.put("volume", _volume.value.toString())
    }

    fun tick() {
        _position.value = PlayerPosition(engine.positionMs(), engine.durationMs)
    }

    fun currentPositionMs(): Long = if (loaded) engine.positionMs() else _position.value.positionMs

    private val heard = dev.spooteer.data.local.HeardTimer(c.appScope, listened = { c.sync.count(DayCount(ms = it)) }) {
        c.store.markHeard(it)
        c.sync.count(SyncDays.heardAt(System.currentTimeMillis()))
    }

    private fun publish() {
        heard.playing(playWhenReady && loaded && !buffering)
        _ui.value = PlayerUi(
            track = items.getOrNull(index)?.track,
            isPlaying = playWhenReady && loaded && !buffering,
            isBuffering = playWhenReady && buffering,
            playWhenReady = playWhenReady,
            // "Dengar bersama": the host mixes the queue, here it is already in that order.
            shuffle = c.together.sharedShuffle ?: shuffle,
            repeatMode = repeatMode,
            queue = items.map { it.track },
            queueAuto = items.map { it.auto },
            queueIndex = index,
            upcoming = (index + 1 until items.size).toList(),
            previousSong = songAt(index - 1),
            nextSong = songAt(if (index + 1 == items.size && repeatMode == Player.REPEAT_MODE_ALL) 0 else index + 1),
            error = error,
        )
    }

    private fun songAt(i: Int): QueueSong? = items.getOrNull(i)?.let { QueueSong(it.track, i) }

    // ---- Queue -------------------------------------------------------------------------

    fun play(all: List<Track>, startIndex: Int = 0, shuffle: Boolean = false, asVideo: Boolean = false) {
        if (all.isEmpty()) return
        // Playing on another device ("Memutar di …"): the songs start there.
        if (c.link.routePlay(all, startIndex, shuffle) { play(all, startIndex, shuffle, asVideo) }) return
        val start = all.getOrNull(startIndex.coerceIn(all.indices))
        if (start != null && c.store.isUnavailable(start.id)) {
            android.widget.Toast.makeText(null, tr("\"${start.title}\" tidak ada di YouTube Music. Pilih sumbernya lewat menu ⋮.", "\"${start.title}\" isn't on YouTube Music. Choose a source from the ⋮ menu."),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val tracks = all.filterNot { c.store.isUnavailable(it.id) }
        if (tracks.isEmpty()) return
        val first = (if (start != null) tracks.indexOf(start) else 0).coerceAtLeast(0)
        if (c.together.plays(tracks, first, shuffle)) return
        tracks.forEach { c.trackRegistry[it.id] = it }
        items.clear()
        tracks.forEachIndexed { i, t -> items += Item(t, auto = false, userQueued = false, seq = i.toDouble()) }
        index = first
        this.shuffle = shuffle
        if (shuffle) shuffleUpcoming()
        playWhenReady = true
        startCurrent(0)
    }

    /** "Tambahkan ke antrean": after the songs you queued before, right after the current song. */
    fun addToQueue(track: Track) {
        c.together.adds(track)
        c.trackRegistry[track.id] = track
        if (items.isEmpty()) {
            items += Item(track, auto = false, userQueued = true, seq = 0.0)
            index = 0; playWhenReady = true
            startCurrent(0)
            return
        }
        // Your songs replace the Autoplay ones.
        removeAutoAfterCurrent()
        var at = index + 1
        while (at < items.size && items[at].userQueued) at++
        val before = items[at - 1].seq
        val after = items.getOrNull(at)?.seq ?: (before + 2)
        items.add(at, Item(track, auto = false, userQueued = true, seq = (before + after) / 2))
        publish()
        prefetch()
    }

    /**
     * Plays [track] right now without dropping the queue (trying a song in "Tambah lagu"): it goes
     * right after the current song and starts; the rest of the queue plays after it as before.
     */
    fun playNow(track: Track) {
        if (c.link.routePlay(listOf(track), 0, false) { playNow(track) }) return
        if (c.store.isUnavailable(track.id)) {
            android.widget.Toast.makeText(null, tr("\"${track.title}\" tidak ada di YouTube Music. Pilih sumbernya lewat menu ⋮.", "\"${track.title}\" isn't on YouTube Music. Choose a source from the ⋮ menu."),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        c.together.playsNow(track)
        c.trackRegistry[track.id] = track
        if (items.isEmpty()) {
            items += Item(track, auto = false, userQueued = false, seq = 0.0)
            index = 0; playWhenReady = true
            startCurrent(0)
            return
        }
        val at = index + 1
        val before = items[index].seq
        val after = items.getOrNull(at)?.seq ?: (before + 2)
        items.add(at, Item(track, auto = false, userQueued = false, seq = (before + after) / 2))
        index = at
        playWhenReady = true
        startCurrent(0)
    }

    /**
     * The songs after the current one in a new order ([order]: queue places, from dragging them
     * in the queue). With shuffle off it is also the order kept when shuffle is turned on and off.
     */
    fun moveUpcoming(order: List<Int>) {
        val after = (index + 1 until items.size).toList()
        if (order.size != after.size || order.sorted() != after || order == after) return
        c.together.moves(order)
        val moved = order.map { items[it] }
        if (!shuffle) {
            // Same places in the original order, now taken in the new order.
            val seqs = moved.map { it.seq }.sorted()
            moved.forEachIndexed { k, item -> item.seq = seqs[k] }
        }
        moved.forEachIndexed { k, item -> items[index + 1 + k] = item }
        publish()
        prefetch()
    }

    fun removeAt(i: Int) {
        if (i !in items.indices || i == index) return
        c.together.removes(i)
        items.removeAt(i)
        if (i < index) index--
        publish()
        checkAutoplay()
    }

    /**
     * "Dengar bersama": the queue of the friend who opened the session, in play order. The current
     * song goes on undisturbed when it is the same one; otherwise [songs][at] starts at [positionMs].
     */
    fun follow(songs: List<Track>, auto: List<Boolean>, at: Int, positionMs: Long, play: Boolean) {
        if (at !in songs.indices) return
        songs.forEach { c.trackRegistry[it.id] = it }
        val current = items.getOrNull(index)?.takeIf { it.track.id == songs[at].id }
        val inPlace = items.map { it.track.id } == songs.map { it.id } && index != at
        items.clear()
        songs.forEachIndexed { i, t -> items += if (i == at && current != null) current.apply { seq = i.toDouble() } else Item(t, auto.getOrNull(i) == true, userQueued = false, seq = i.toDouble()) }
        index = at
        shuffle = false
        if (current == null || inPlace) { playWhenReady = play; startCurrent(positionMs) }
        else {
            if (play != playWhenReady) { if (play) resume() else pause() }
            publish()
            prefetch()
        }
    }

    fun skipToIndex(i: Int) {
        if (i !in items.indices) return
        c.together.touched(moved = true)
        index = i
        playWhenReady = true
        startCurrent(0)
    }

    fun toggleShuffle() {
        if (c.together.shuffles()) return
        shuffle = !shuffle
        if (shuffle) shuffleUpcoming()
        else {
            val current = items.getOrNull(index)
            items.sortBy { it.seq }
            index = items.indexOf(current).coerceAtLeast(0)
        }
        publish()
        prefetch()
    }

    /** Songs after the current one in random order; the current song stays where it is. */
    private fun shuffleUpcoming() {
        val current = items.getOrNull(index) ?: return
        val rest = items.filter { it !== current }.shuffled()
        items.clear()
        items += current
        items += rest
        index = 0
    }

    /** Shuffle on, for a queue handed over in its shuffled order: the songs keep that order. */
    fun shuffleAsIs() {
        if (c.together.following) return
        shuffle = true
        publish()
    }

    fun setRepeat(mode: Int) {
        repeat(3) { if (repeatMode != mode) cycleRepeat() }
    }

    fun cycleRepeat() {
        c.together.touched(moved = false)
        repeatMode = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        // Repeat (the whole list): after the last song it starts again from the first one,
        // so Autoplay songs already added after the current one are taken out.
        if (repeatMode == Player.REPEAT_MODE_ALL && !c.together.following) removeAutoAfterCurrent() else checkAutoplay()
        publish()
        prefetch()
    }

    fun setVideoMode(enabled: Boolean) = Unit

    // ---- Transport ---------------------------------------------------------------------

    fun togglePlay() {
        if (items.isEmpty()) return
        c.together.touched(moved = false)
        if (playWhenReady && loaded) { pause(); return }
        if (!loaded) { playWhenReady = true; startCurrent(_position.value.positionMs); return }
        resume()
    }

    /** Play / pause pressed on a linked phone. */
    fun pressPlay(play: Boolean) { c.together.touched(moved = false); if (play) resume() else pause() }

    fun pause() {
        failedTrack = null // pressing play later starts with all the tries again
        if (!playWhenReady) return
        playWhenReady = false
        engine.pause()
        waitJob?.cancel()
        tick()
        publish()
    }

    fun resume() {
        if (items.isEmpty()) return
        if (!loaded) { playWhenReady = true; startCurrent(_position.value.positionMs); return }
        if (playWhenReady) return
        playWhenReady = true
        error = null
        engine.play()
        publish()
    }

    fun next() {
        if (items.isEmpty()) return
        c.together.touched(moved = true)
        val n = when {
            index + 1 < items.size -> index + 1
            repeatMode == Player.REPEAT_MODE_ALL -> 0
            else -> return
        }
        index = n
        startCurrent(0)
    }

    /** Back to the start of the song after 3 s, otherwise the previous song. */
    fun previous() {
        if (items.isEmpty()) return
        c.together.touched(moved = true)
        if (currentPositionMs() > 3000 || index == 0) { seekTo(0); return }
        index--
        startCurrent(0)
    }

    /** Straight to the song before this one (a swipe, which shows that song). */
    fun previousSong() {
        if (index !in 1..items.lastIndex) return
        c.together.touched(moved = true)
        index--
        startCurrent(0)
    }

    fun seekTo(ms: Long) {
        c.together.touched(moved = true)
        _position.value = _position.value.copy(positionMs = ms)
        if (loaded) engine.seekTo(ms)
    }

    // ---- Loading -------------------------------------------------------------------------

    private val played = LinkedHashSet<String>()

    /**
     * Fetch the current song's audio (cached / downloaded files are instant) and play it.
     * [fadeMs] > 0: crossfade from the song playing now ([file] is then already fetched).
     */
    /** [again]: the same song after it failed to load (not a new play). */
    private fun startCurrent(startMs: Long, fadeMs: Long = 0, file: File? = null, again: Boolean = false) {
        val item = items.getOrNull(index) ?: return
        val track = item.track
        loadJob?.cancel()
        waitJob?.cancel()
        fadeWatch?.cancel()
        // The old song fades out over what's left of it, so it reaches silence right at its end.
        if (fadeMs > 0) engine.fadeOutCurrent((engine.durationMs - engine.positionMs()).coerceIn(500, fadeMs))
        else engine.stop()
        loaded = false
        buffering = true
        if (!again) error = null
        _position.value = PlayerPosition(startMs, track.durationMs.takeIf { it > 0 } ?: 0)
        if (!again) onTransition(track)
        publish()
        loadJob = c.appScope.launch {
            val result = if (file != null) Result.success(file)
                else runCatching { withContext(Dispatchers.IO) { c.audioFiles.fileFor(track) } }
            if (items.getOrNull(index)?.track?.id != track.id) return@launch
            result.onSuccess { f ->
                engine.load(f, startMs, playWhenReady, object : AudioEngine.Listener {
                    override fun onReady(durationMs: Long) = onMain {
                        loaded = true; buffering = false; failuresInRow = 0; failedTrack = null; error = null
                        c.audio.pause.over()
                        _position.value = PlayerPosition(startMs, durationMs)
                        publish()
                        watchForCrossfade(track)
                        prefetch()
                    }
                    override fun onEnded() = onMain { songEnded() }
                    override fun onError(message: String) = onMain { failed(track, Exception(message)) }
                }, fadeInMs = fadeMs)
            }.onFailure { failed(track, it) }
        }
    }

    // ---- Crossfade -----------------------------------------------------------------------

    private var fadeWatch: Job? = null

    /** The song that plays after the current one when it ends by itself, or null. */
    private fun nextIndex(): Int? = when {
        repeatMode == Player.REPEAT_MODE_ONE -> null
        index + 1 < items.size -> index + 1
        repeatMode == Player.REPEAT_MODE_ALL && items.size > 1 -> 0
        else -> null
    }

    /**
     * With crossfade on: about 15 s before [track] ends, make sure the next song's audio is
     * fetched; [AppSettings.crossfadeSec] before the end, start it while this one fades out.
     * If the next song isn't ready by then, the songs change the normal way. Skipping, picking
     * a song or pausing never crossfades.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun watchForCrossfade(track: Track) {
        fadeWatch?.cancel()
        fadeWatch = c.appScope.launch {
            var nextId: String? = null
            var nextFile: kotlinx.coroutines.Deferred<File>? = null
            while (true) {
                delay(200)
                if (items.getOrNull(index)?.track?.id != track.id || !loaded) return@launch
                // Not while listening along: this laptop would be in the next song before the others.
                val fade = if (c.together.following) 0 else c.store.state.value.settings.crossfadeSec.coerceIn(0, 10) * 1000L
                val duration = engine.durationMs
                if (fade <= 0 || !playWhenReady || duration < fade * 2 + 5_000) continue
                val left = duration - engine.positionMs()
                if (left > fade + 15_000) continue
                val n = nextIndex() ?: continue
                val next = items[n].track
                if (next.id != nextId) {
                    nextId = next.id
                    // Not tied to this watcher, so a shared download is never cancelled halfway.
                    nextFile = c.appScope.async(Dispatchers.IO) { c.audioFiles.fileFor(next) }
                }
                if (left <= fade) {
                    val f = nextFile?.takeIf { it.isCompleted }?.let { runCatching { it.getCompleted() }.getOrNull() }
                        ?: return@launch // not ready: the normal change at the end
                    index = n
                    startCurrent(0, fade, f)
                    return@launch
                }
            }
        }
    }

    private fun onMain(block: () -> Unit) { c.appScope.launch { block() } }

    private fun onTransition(track: Track) {
        c.store.addRecent(track)
        c.store.addHistory(track)
        heard.song(track.id)
        played.remove(track.id); played.add(track.id)
        if (played.size > 500) played.remove(played.first())
        checkAutoplay()
    }

    private fun songEnded() {
        when {
            repeatMode == Player.REPEAT_MODE_ONE -> { engine.seekTo(0); engine.play() }
            index + 1 < items.size -> { index++; startCurrent(0) }
            repeatMode == Player.REPEAT_MODE_ALL -> { index = 0; startCurrent(0) }
            else -> {
                // End of everything: stay on the last song, ready to play again from the start.
                playWhenReady = false
                loaded = false
                _position.value = PlayerPosition(0, _position.value.durationMs)
                publish()
            }
        }
    }

    /**
     * Trouble that passes (slow, cut off or no internet, a busy YouTube): keep the song and try it
     * again, soon at first, then every 30 s, for up to 15 minutes while you still want it to play.
     * A song YouTube refuses is tried 10 times, 10 s apart, and then skipped too.
     * A song that can't be played is tried once more and then skipped, at most 3 in a row.
     */
    private fun failed(track: Track, e: Throwable) {
        if (e is kotlinx.coroutines.CancellationException) return
        buffering = false
        loaded = false
        val trouble = Trouble.of(e)
        if (trouble != Trouble.CONNECTION) c.resolver.invalidate(track.id)
        if (failedTrack != track.id) { failedTrack = track.id; attempts = 0; refusals = 0; failedSince = System.currentTimeMillis() }
        val again = if (trouble.askLess) refusals < Trouble.REFUSED_TRIES else if (trouble.passes) System.currentTimeMillis() - failedSince < 15 * 60_000L else trouble == Trouble.SONG && attempts == 0
        if (again && playWhenReady) {
            if (trouble.askLess) {
                refusals++; c.audio.pause.refused()
                if (refusals == 1) c.sync.count(DayCount(r = 1))
            }
            AppLog.warn(LogArea.PLAYBACK, when (trouble) {
                Trouble.CONNECTION -> tr("Menunggu internet untuk ", "Waiting for internet to play ")
                Trouble.BUSY -> tr("YouTube sibuk, menunggu untuk ", "YouTube is busy, waiting to play ")
                Trouble.REFUSED, Trouble.DENIED -> tr("YouTube menolak jaringan ini, menunggu untuk ", "YouTube turns this network away, waiting to play ")
                else -> tr("Lagu dicoba lagi: ", "Trying the song again: ")
            } + track.logName, e)
            error = trouble.waitingText(attempt = refusals)
            publish()
            val resumeAt = _position.value.positionMs
            val wait = if (trouble.askLess) c.audio.pause.leftMs.coerceAtLeast(1000) else Trouble.waitMs(if (trouble.passes) attempts else 1)
            attempts++
            waitJob = c.appScope.launch {
                delay(wait)
                if (playWhenReady && items.getOrNull(index)?.track?.id == track.id) startCurrent(resumeAt, again = true)
            }
            return
        }
        failedTrack = null
        error = when (trouble) {
            Trouble.MISSING -> tr("Lagu ini tidak ada di YouTube Music", "This song isn't on YouTube Music")
            Trouble.SONG -> tr("Lagu ini tidak bisa diputar", "This song can't be played")
            else -> trouble.gaveUpText()
        }
        val skip = !trouble.passes || trouble.askLess
        if (skip) { failuresInRow++; c.sync.count(DayCount(s = 1)) }
        if (trouble == Trouble.SONG) c.store.forgetMatch(track.id)
        if (skip && failuresInRow <= 3 && index + 1 < items.size && playWhenReady) {
            AppLog.error(LogArea.PLAYBACK, tr("Lagu dilewati: ", "Song skipped: ") + track.logName, e)
            publish()
            index++
            startCurrent(0)
        } else {
            AppLog.error(LogArea.PLAYBACK, tr("Lagu gagal diputar: ", "Song couldn't play: ") + track.logName, e)
            playWhenReady = false
            publish()
        }
    }

    /**
     * The next 2 songs are fetched while this one plays, so "next" starts at once. Not right away:
     * songs you only skip past aren't fetched, nor any while this one still waits for YouTube.
     */
    private fun prefetch() {
        val next = items.drop(index + 1).take(2).map { it.track }.filterNot { c.downloads.isDownloaded(it.id) }
        if (next.isEmpty()) return
        val now = items.getOrNull(index)?.track?.id
        c.appScope.launch {
            next.forEach { song ->
                delay(2_000 + c.audio.pause.leftMs)
                if (!loaded || items.getOrNull(index)?.track?.id != now) return@launch
                withContext(Dispatchers.IO) { runCatching { c.audioFiles.fileFor(song) } }
            }
        }
    }

    // ---- Autoplay (same rules as the Android app) -----------------------------------------

    private var fetching: Job? = null

    private fun removeAutoAfterCurrent() {
        if (c.together.following) return
        for (i in items.indices.reversed()) if (i > index && items[i].auto) items.removeAt(i)
    }

    /** Nothing of yours after the current song: add similar songs (topped up when 5 or fewer are left). */
    private fun checkAutoplay() {
        if (c.together.following) return // the host's queue, with the host's Autoplay
        if (!c.store.state.value.settings.autoplay || items.isEmpty()) return
        if (repeatMode == Player.REPEAT_MODE_ALL) return   // the list repeats
        val after = items.drop(index + 1)
        if (after.any { !it.auto }) return
        if (after.count { it.auto } > 5) return
        if (fetching?.isActive == true) return
        val seed = items.getOrNull(index)?.track ?: return
        val exclude = HashSet(played + items.map { it.track.id })
        fetching = c.appScope.launch {
            val seedVideo = withContext(Dispatchers.IO) {
                if (seed.isYouTube) seed.sourceId
                else c.store.state.value.matches[seed.id] ?: runCatching { c.resolver.resolve(seed.id, hq = true).matchedVideoId }.getOrNull()
            } ?: return@launch
            val songs = runCatching { c.youtubeMusic.similarSongs(seedVideo, seed.artists.firstOrNull(), exclude) }
                .getOrDefault(emptyList())
                .filter { it.id !in exclude }
            if (songs.isEmpty() || c.together.following) return@launch
            if (repeatMode == Player.REPEAT_MODE_ALL || items.drop(index + 1).any { !it.auto }) return@launch
            songs.forEach { c.trackRegistry[it.id] = it }
            var seq = (items.maxOfOrNull { it.seq } ?: 0.0) + 1
            songs.forEach { items += Item(it, auto = true, userQueued = false, seq = seq++) }
            publish()
            prefetch()
        }
    }
}
