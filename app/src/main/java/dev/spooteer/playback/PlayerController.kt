package dev.spooteer.playback

import android.content.ComponentName
import android.content.Context
import android.view.SurfaceView
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.spooteer.container
import dev.spooteer.data.model.Track
import dev.spooteer.playback.QueueItems.asVideo
import dev.spooteer.playback.QueueItems.isAuto
import dev.spooteer.playback.QueueItems.isUserQueued
import dev.spooteer.ui.components.QueueSong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
    /** Queue places after the current song, in the order they will play (shuffle included). */
    val upcoming: List<Int> = emptyList(),
    /** What "previous" and "next" lead to (shuffle and repeat included); null = nothing there. */
    val previousSong: QueueSong? = null,
    val nextSong: QueueSong? = null,
    val error: String? = null,
    /** Current item is playing as a music video (video + audio). */
    val showingVideo: Boolean = false,
)

/** Position ticks every 500 ms; only the progress bar, seek bar and lyrics read it. */
data class PlayerPosition(val positionMs: Long = 0, val durationMs: Long = 0) {
    val fraction: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/** UI-side handle to the playback service, exposed as StateFlows. */
class PlayerController(private val context: Context) {
    private val c = context.container
    private var controller: MediaController? = null
    private val pending = mutableListOf<(MediaController) -> Unit>()

    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui.asStateFlow()

    private val _position = MutableStateFlow(PlayerPosition())
    val position: StateFlow<PlayerPosition> = _position.asStateFlow()

    private val sessionChanged = { publish(rebuildQueue = false) }

    fun connect() {
        if (controller != null) return
        c.together.watchers += sessionChanged
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val mc = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = mc
            mc.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    // The queue list is only rebuilt when the queue itself changed (cheap otherwise).
                    val queueChanged = events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)
                    publish(rebuildQueue = queueChanged)
                }
            })
            // Video track stays off until a video surface is shown (saves data and battery).
            setVideoTrackEnabled(mc, false)
            pending.forEach { it(mc) }
            pending.clear()
            publish(rebuildQueue = true)
        }, ContextCompat.getMainExecutor(context))
    }

    fun release() {
        c.together.watchers -= sessionChanged
        controller?.release()
        controller = null
    }

    private fun withController(block: (MediaController) -> Unit) {
        controller?.let(block) ?: run { pending += block; connect() }
    }

    /** Called by the UI ticker (only while visible and playing). */
    fun tick() {
        val mc = controller ?: return
        _position.value = PlayerPosition(mc.currentPosition, mc.duration.coerceAtLeast(0))
    }

    private fun publish(rebuildQueue: Boolean) {
        val mc = controller ?: return
        val old = _ui.value
        val (queue, auto) = if (rebuildQueue) {
            val items = (0 until mc.mediaItemCount).map { mc.getMediaItemAt(it) }
            val tracks = ArrayList<Track>(items.size)
            val flags = ArrayList<Boolean>(items.size)
            items.forEach { item -> c.findTrack(item.mediaId)?.let { tracks += it; flags += item.isAuto } }
            tracks to flags
        } else old.queue to old.queueAuto
        // Places in the queue only line up with [queue] when every song was found.
        val upcoming = when {
            !rebuildQueue -> old.upcoming
            queue.size == mc.mediaItemCount -> mc.upcomingIndices()
            else -> emptyList()
        }
        val item = mc.currentMediaItem
        val next = PlayerUi(
            track = item?.mediaId?.let(c::findTrack),
            isPlaying = mc.isPlaying,
            isBuffering = mc.playbackState == Player.STATE_BUFFERING,
            playWhenReady = mc.playWhenReady,
            // "Dengar bersama": the host mixes the queue, here it is already in that order.
            shuffle = c.together.sharedShuffle ?: mc.shuffleModeEnabled,
            repeatMode = mc.repeatMode,
            queue = queue,
            queueAuto = auto,
            queueIndex = mc.currentMediaItemIndex,
            upcoming = upcoming,
            previousSong = mc.songAt(mc.previousMediaItemIndex),
            nextSong = mc.songAt(mc.nextMediaItemIndex),
            error = mc.playerError?.let {
                // No signal (driving, tunnel): the service keeps the song and resumes it by itself.
                if (!PlaybackRecovery.isOnline(context)) dev.spooteer.i18n.tr("Menunggu sinyal internet… lagu dilanjutkan otomatis", "Waiting for internet… the song will continue by itself")
                else c.playbackMessage ?: dev.spooteer.i18n.tr("Lagu ini tidak bisa diputar", "This song can't be played")
                // Trying again: the reason stays visible until the song plays.
            } ?: c.playbackMessage?.takeIf { mc.playbackState == Player.STATE_BUFFERING },
            showingVideo = item?.asVideo == true,
        )
        if (next != old) _ui.value = next
        tick()
    }

    private fun MediaController.songAt(index: Int): QueueSong? =
        if (index !in 0 until mediaItemCount) null else c.findTrack(getMediaItemAt(index).mediaId)?.let { QueueSong(it, index) }

    /**
     * [asVideo]: true when started from a "Video" list, so official videos play
     * with picture; songs always play audio-only.
     */
    fun play(all: List<Track>, startIndex: Int = 0, shuffle: Boolean = false, asVideo: Boolean = false) {
        if (all.isEmpty()) return
        // Playing on another device ("Memutar di …"): the songs start there.
        if (c.link.routePlay(all, startIndex, shuffle) { play(all, startIndex, shuffle, asVideo) }) return
        // Songs YouTube Music doesn't have stay in the list (greyed out) but never play: no wrong song instead.
        val start = all.getOrNull(startIndex.coerceIn(all.indices))
        if (start != null && c.store.isUnavailable(start.id)) {
            android.widget.Toast.makeText(context, dev.spooteer.i18n.tr("\"${start.title}\" tidak ada di YouTube Music. Pilih sumbernya lewat menu ⋮.", "\"${start.title}\" isn't on YouTube Music. Choose a source from the ⋮ menu."),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val tracks = all.filterNot { c.store.isUnavailable(it.id) }
        if (tracks.isEmpty()) return
        val first = (if (start != null) tracks.indexOf(start) else 0).coerceAtLeast(0)
        if (c.together.plays(tracks, first, shuffle)) return
        tracks.forEach { c.trackRegistry[it.id] = it }
        withController { mc ->
            mc.shuffleModeEnabled = shuffle
            mc.setMediaItems(tracks.map { QueueItems.forTrack(it, asVideo = asVideo && it.video) }, first, 0)
            mc.prepare()
            mc.play()
        }
    }

    /**
     * "Tambahkan ke antrean": goes after the songs you queued before (keeping your
     * order), right after the current song. Autoplay songs are then removed by the
     * service, so yours take their place.
     */
    fun addToQueue(track: Track) {
        c.together.adds(track)
        c.trackRegistry[track.id] = track
        withController { mc ->
            if (mc.mediaItemCount == 0) {
                mc.setMediaItem(QueueItems.forTrack(track, userQueued = true)); mc.prepare(); mc.play()
                return@withController
            }
            var at = mc.currentMediaItemIndex + 1
            while (at < mc.mediaItemCount && mc.getMediaItemAt(at).isUserQueued) at++
            mc.addMediaItem(at, QueueItems.forTrack(track, userQueued = true))
        }
    }

    /**
     * Plays [track] right now without dropping the queue (trying a song in "Tambah lagu"): it goes
     * right after the current song and starts; the rest of the queue plays after it as before.
     */
    fun playNow(track: Track) {
        if (c.link.routePlay(listOf(track), 0, false) { playNow(track) }) return
        if (c.store.isUnavailable(track.id)) {
            android.widget.Toast.makeText(context, dev.spooteer.i18n.tr("\"${track.title}\" tidak ada di YouTube Music. Pilih sumbernya lewat menu ⋮.", "\"${track.title}\" isn't on YouTube Music. Choose a source from the ⋮ menu."),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        c.together.playsNow(track)
        c.trackRegistry[track.id] = track
        withController { mc ->
            if (mc.mediaItemCount == 0) {
                mc.setMediaItem(QueueItems.forTrack(track)); mc.prepare(); mc.play()
                return@withController
            }
            val at = mc.currentMediaItemIndex + 1
            mc.addMediaItem(at, QueueItems.forTrack(track))
            mc.seekTo(at, 0)
            mc.prepare()
            mc.play()
        }
    }

    /**
     * The songs after the current one in a new play order ([order]: queue places, from
     * dragging them in the queue). The service applies it, also with shuffle on.
     */
    fun moveUpcoming(order: List<Int>) {
        c.together.moves(order)
        withController { mc ->
            mc.sendCustomCommand(
                androidx.media3.session.SessionCommand(QueueOrder.MOVE, android.os.Bundle.EMPTY),
                android.os.Bundle().apply { putIntArray(QueueOrder.KEY_ORDER, order.toIntArray()) },
            )
        }
    }

    /**
     * "Dengar bersama": the queue of the friend who opened the session, in play order. The current
     * song goes on undisturbed when it is the same one; otherwise [songs][index] starts at [positionMs].
     */
    fun follow(songs: List<Track>, auto: List<Boolean>, index: Int, positionMs: Long, play: Boolean) {
        if (index !in songs.indices) return
        songs.forEach { c.trackRegistry[it.id] = it }
        withController { mc ->
            if (mc.shuffleModeEnabled) mc.shuffleModeEnabled = false
            val count = mc.mediaItemCount
            val at = mc.currentMediaItemIndex
            val items = songs.mapIndexed { i, t -> QueueItems.forTrack(t, auto = auto.getOrNull(i) == true) }
            when {
                count == songs.size && songs.indices.all { mc.getMediaItemAt(it).mediaId == songs[it].id } -> if (at != index) mc.seekTo(index, positionMs)
                count > 0 && mc.currentMediaItem?.mediaId == songs[index].id -> {
                    if (at + 1 < count) mc.removeMediaItems(at + 1, count)
                    if (at > 0) mc.removeMediaItems(0, at)
                    mc.addMediaItems(items.drop(index + 1))
                    mc.addMediaItems(0, items.take(index))
                }
                else -> mc.setMediaItems(items, index, positionMs)
            }
            if (mc.playbackState == Player.STATE_IDLE) mc.prepare()
            mc.playWhenReady = play
        }
    }

    /** Remove one song from the queue (used for single Autoplay songs). */
    fun removeAt(index: Int) {
        c.together.removes(index)
        withController { if (index in 0 until it.mediaItemCount && index != it.currentMediaItemIndex) it.removeMediaItem(index) }
    }

    /** Switch the current official video between "Video" and "Lagu" (audio only), keeping the position. */
    fun setVideoMode(enabled: Boolean) = withController { mc ->
        val index = mc.currentMediaItemIndex
        val current = mc.currentMediaItem ?: return@withController
        val track = c.findTrack(current.mediaId) ?: return@withController
        if (!track.video) return@withController
        val pos = mc.currentPosition
        val wasPlaying = mc.playWhenReady
        mc.replaceMediaItem(index, QueueItems.forTrack(track, asVideo = enabled, auto = current.isAuto, userQueued = current.isUserQueued))
        mc.seekTo(index, pos)
        mc.playWhenReady = wasPlaying
    }

    // ---- Video surface (Now Playing only) ------------------------------------

    fun attachVideo(view: SurfaceView) = withController {
        it.setVideoSurfaceView(view)
        setVideoTrackEnabled(it, true)
    }

    fun detachVideo(view: SurfaceView) {
        val mc = controller ?: return
        mc.clearVideoSurfaceView(view)
        setVideoTrackEnabled(mc, false)
    }

    private fun setVideoTrackEnabled(mc: MediaController, enabled: Boolean) {
        mc.trackSelectionParameters = mc.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled)
            .build()
    }

    /** Pauses also while buffering; when stopped by an error (no signal), tapping retries right away. */
    fun togglePlay() = press(moved = false) {
        if (it.playWhenReady && it.playbackState != Player.STATE_IDLE) it.pause()
        else { if (it.playbackState == Player.STATE_IDLE) it.prepare(); it.play() }
    }
    /** A button for this player: in "Dengar bersama" everybody follows. [moved]: another song or place in it. */
    private fun press(moved: Boolean, block: (MediaController) -> Unit) {
        c.together.touched(moved)
        withController(block)
    }
    /** Play / pause pressed on a linked laptop. */
    fun pressPlay(play: Boolean) { c.together.touched(moved = false); if (play) resume() else pause() }
    /** Pause only if something plays (e.g. before listening with "Kenali musik"). */
    fun pause() { controller?.takeIf { it.playWhenReady }?.pause() }
    /** Play if paused (does nothing while already playing). */
    fun resume() = withController {
        if (!it.playWhenReady || it.playbackState == Player.STATE_IDLE) {
            if (it.playbackState == Player.STATE_IDLE) it.prepare()
            it.play()
        }
    }
    /** Exact position right now (the [position] flow only ticks while the UI shows progress). */
    fun currentPositionMs(): Long = controller?.currentPosition ?: _position.value.positionMs
    fun next() = press(moved = true) { it.seekToNext() }
    /** The button: back to the start of the song first, then to the song before it. */
    fun previous() = press(moved = true) { it.seekToPrevious() }
    /** Swiping shows the song before this one, so it always goes there. */
    fun previousSong() = press(moved = true) { it.seekToPreviousMediaItem() }
    fun seekTo(ms: Long) = press(moved = true) { it.seekTo(ms); _position.value = _position.value.copy(positionMs = ms) }
    fun skipToIndex(i: Int) = press(moved = true) { it.seekTo(i, 0) }
    fun toggleShuffle() {
        if (c.together.shuffles()) return
        withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    }
    /** Shuffle on, for a queue handed over in its shuffled order: the songs keep that order. */
    fun shuffleAsIs() {
        if (c.together.following) return
        withController { it.sendCustomCommand(androidx.media3.session.SessionCommand(QueueOrder.KEEP, android.os.Bundle.EMPTY), android.os.Bundle.EMPTY) }
    }
    fun setRepeat(mode: Int) = press(moved = false) { it.repeatMode = mode }
    fun cycleRepeat() = press(moved = false) {
        it.repeatMode = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    companion object {
        const val EXTRA_VIDEO = QueueItems.EXTRA_VIDEO
    }
}
