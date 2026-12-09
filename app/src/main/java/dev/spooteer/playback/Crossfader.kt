package dev.spooteer.playback

import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import dev.spooteer.audio.CrossfadeCurve
import dev.spooteer.playback.QueueItems.asVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Crossfade with two ExoPlayers, since one player can't play two songs at once.
 *
 * About 8 s before the current song ends, a second player gets a copy of the queue and loads the
 * next song, silent and paused. [fadeMs] before the end, if it is ready, it starts playing and
 * becomes the session's player ([swap]: notification, lock screen and the app now control it),
 * while the old one fades out and is then released. If the next song isn't ready in time the
 * songs change the normal way. Only songs that end by themselves crossfade: skipping, choosing a
 * song, repeat-one and music videos never do.
 */
@OptIn(UnstableApi::class)
class Crossfader(
    private val scope: CoroutineScope,
    /** Crossfade length now (0 = off); read every check, so the setting applies at once. */
    private val fadeMs: () -> Long,
    /** The player the session controls right now. */
    private val current: () -> ExoPlayer,
    /** A new player set up like the main one, but without audio focus. */
    private val build: () -> ExoPlayer,
    private val attributes: AudioAttributes,
    /** Make [new] the session's player (listeners, notification) in place of [old]. */
    private val swap: (old: ExoPlayer, new: ExoPlayer) -> Unit,
) {
    private var next: ExoPlayer? = null
    private var nextKey: String? = null
    /** A key whose next player failed to load: don't try it again for this song. */
    private var failedKey: String? = null
    private var fading: Job? = null
    private var outgoing: ExoPlayer? = null
    private var watch: Job? = null

    fun start() {
        if (watch != null) return
        watch = scope.launch {
            while (isActive) {
                val playing = runCatching { current().isPlaying }.getOrDefault(false)
                if (playing) check() else if (fading?.isActive != true) dropNext()
                delay(if (playing) 250 else 1000)
            }
        }
    }

    private fun check() {
        if (fading?.isActive == true) return
        val a = current()
        val fade = fadeMs()
        val duration = a.duration
        if (fade <= 0 || a.repeatMode == Player.REPEAT_MODE_ONE || duration == C.TIME_UNSET || duration < fade * 2 + 5_000) {
            dropNext(); return
        }
        val left = duration - a.currentPosition
        val n = a.nextMediaItemIndex
        if (left > fade + 8_000 || n == C.INDEX_UNSET) { dropNext(); return }
        val now = a.currentMediaItem ?: return
        val upcoming = a.getMediaItemAt(n)
        if (now.asVideo || upcoming.asVideo) { dropNext(); return }

        // Anything that changes what plays next (queue edits, shuffle, repeat) makes a new copy.
        // Songs moved further down the queue (dragged in the queue) count too.
        val order = (0 until a.mediaItemCount).map { a.getMediaItemAt(it).mediaId }.hashCode() * 31 +
            (if (a.shuffleModeEnabled) playOrder(a).contentHashCode() else 0)
        val key = "${a.currentMediaItemIndex}:${now.mediaId}>$n:${upcoming.mediaId}#${a.mediaItemCount}" +
            ":${a.shuffleModeEnabled}:${a.repeatMode}:$order"
        if (key == failedKey) return
        if (next == null || nextKey != key) {
            dropNext()
            next = prepareNext(a, n)
            nextKey = key
        }
        val b = next ?: return
        if (b.playerError != null) { failedKey = key; dropNext(); return }
        if (left <= fade) {
            when {
                b.playbackState == Player.STATE_READY -> crossfade(a, b, left.coerceAtMost(fade))
                // Still loading well into the fade: let the songs change the normal way.
                left < fade - 1_500 -> { failedKey = key; dropNext() }
            }
        }
    }

    /** A silent, paused copy of [a]'s queue, standing on song [n]. */
    private fun prepareNext(a: ExoPlayer, n: Int): ExoPlayer {
        val b = build()
        b.setMediaItems((0 until a.mediaItemCount).map { a.getMediaItemAt(it) }, n, 0)
        b.repeatMode = a.repeatMode
        if (a.shuffleModeEnabled) {
            b.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(playOrder(a), System.nanoTime()))
            b.shuffleModeEnabled = true
        }
        b.trackSelectionParameters = a.trackSelectionParameters
        b.volume = 0f
        b.playWhenReady = false
        b.prepare()
        return b
    }

    /** [a]'s songs in the order they play (shuffle on), so the copy continues the same way. */
    internal fun playOrder(a: Player): IntArray {
        val timeline = a.currentTimeline
        val out = ArrayList<Int>(a.mediaItemCount)
        var i = timeline.getFirstWindowIndex(true)
        while (i != C.INDEX_UNSET && out.size < a.mediaItemCount) {
            out += i
            i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
        }
        return if (out.size == a.mediaItemCount) out.toIntArray() else IntArray(a.mediaItemCount) { it }
    }

    private fun crossfade(a: ExoPlayer, b: ExoPlayer, ms: Long) {
        next = null
        nextKey = null
        // The old song stops at its end instead of going on to the next one by itself.
        a.repeatMode = Player.REPEAT_MODE_OFF
        a.pauseAtEndOfMediaItems = true
        // Audio focus (calls, other apps) and "headphones unplugged" follow the new player.
        a.setAudioAttributes(attributes, false)
        a.setHandleAudioBecomingNoisy(false)
        b.setAudioAttributes(attributes, true)
        b.setHandleAudioBecomingNoisy(true)
        b.play()
        swap(a, b)
        outgoing = a
        val from = a.volume
        fading = scope.launch {
            val start = System.currentTimeMillis()
            try {
                while (isActive) {
                    val t = ((System.currentTimeMillis() - start).toFloat() / ms).coerceIn(0f, 1f)
                    // Paused or skipped during the fade: end the old song now.
                    if (!b.playWhenReady || t >= 1f) break
                    // The old song falls faster than the new one rises (CrossfadeCurve).
                    a.volume = from * CrossfadeCurve.out(t.toDouble()).toFloat()
                    b.volume = CrossfadeCurve.`in`(t.toDouble()).toFloat()
                    delay(40)
                }
            } finally {
                b.volume = 1f
                releaseOutgoing()
            }
        }
    }

    private fun releaseOutgoing() {
        outgoing?.let { runCatching { it.stop(); it.release() } }
        outgoing = null
    }

    private fun dropNext() {
        next?.let { runCatching { it.release() } }
        next = null
        nextKey = null
    }

    fun release() {
        watch?.cancel()
        fading?.cancel()
        dropNext()
        releaseOutgoing()
    }
}
