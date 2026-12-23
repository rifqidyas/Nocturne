package dev.spooteer.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import dev.spooteer.AppContainer
import dev.spooteer.data.model.Track
import dev.spooteer.playback.QueueItems.isAuto
import dev.spooteer.playback.QueueItems.isUserQueued
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Autoplay, as agreed:
 *  (1) Nothing of yours after the current song -> add ~25 similar songs.
 *  (2) You queue a song -> all Autoplay songs are removed; yours take their place.
 *  (a) When your songs run out -> refill from the last song played.
 *  (b) A playlist/album/search list counts as yours: Autoplay starts after it ends.
 *  (c) Topped up when 5 or fewer are left; songs played this session are never repeated.
 *  (e) Off when the Autoplay setting is off.  (f) Songs only, no official videos.
 *  (h) Off while listening along ("Dengar bersama"): the queue is the host's, with the host's Autoplay.
 *  (g) Off while Repeat (the whole list) is on: the list starts again after its last song.
 *
 * Runs in the playback service, so it also works with the screen off.
 */
class AutoQueue(
    private val c: AppContainer,
    var player: Player,
    private val scope: CoroutineScope,
    /** Turns a Track into a fully playable item (URI + cache key), as the session would. */
    private val playable: (MediaItem) -> MediaItem,
) : Player.Listener {
    private val played = LinkedHashSet<String>()
    private var fetching: Job? = null

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        mediaItem?.mediaId?.let { id ->
            played.remove(id); played.add(id)
            if (played.size > 500) played.remove(played.first())
        }
        check()
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
            dropAutoIfUserQueued()
            check()
        }
    }

    /**
     * Repeat (the whole list) on: after the last song the list starts again from its first song,
     * so Autoplay songs already added after the current one are taken out.
     */
    override fun onRepeatModeChanged(repeatMode: Int) {
        if (c.together.following) return
        if (repeatMode != Player.REPEAT_MODE_ALL) { check(); return }
        after().filter { player.getMediaItemAt(it).isAuto }.sortedDescending().forEach { player.removeMediaItem(it) }
    }

    /**
     * Songs still to play, in play order. With shuffle on this is not
     * "index + 1 until the end": using that made Autoplay think a shuffled
     * playlist had ended and mix ~25 other songs into it.
     */
    private fun after(): List<Int> = player.upcomingIndices()

    /** Rule (2): your queued songs replace the Autoplay ones. */
    private fun dropAutoIfUserQueued() {
        if (c.together.following) return
        val range = after()
        if (range.none { player.getMediaItemAt(it).isUserQueued }) return
        // Highest index first, so removing one doesn't shift the others.
        range.filter { player.getMediaItemAt(it).isAuto }.sortedDescending().forEach { player.removeMediaItem(it) }
    }

    /** Rules (1), (a), (b), (c), (e). */
    fun check() {
        if (c.together.following) return
        if (!c.store.state.value.settings.autoplay || player.mediaItemCount == 0) return
        if (player.repeatMode == Player.REPEAT_MODE_ALL) return                 // the list repeats
        val range = after()
        if (range.any { !player.getMediaItemAt(it).isAuto }) return            // your songs still ahead
        if (range.count { player.getMediaItemAt(it).isAuto } > 5) return       // enough left
        if (fetching?.isActive == true) return

        val seed = player.currentMediaItem?.mediaId?.let(c::findTrack) ?: return
        val inQueue = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        val exclude = HashSet(played + inQueue)
        fetching = scope.launch {
            val seedVideoId = withContext(Dispatchers.IO) { videoIdOf(seed) } ?: return@launch
            val songs = runCatching { c.youtubeMusic.similarSongs(seedVideoId, seed.artists.firstOrNull(), exclude) }
                .getOrDefault(emptyList())
                .filter { it.id !in exclude }
            if (songs.isEmpty() || c.together.following) return@launch
            // The user may have queued something (rule 2) or turned Repeat on while we were fetching.
            if (player.repeatMode == Player.REPEAT_MODE_ALL || after().any { !player.getMediaItemAt(it).isAuto }) return@launch
            songs.forEach { c.trackRegistry[it.id] = it }
            player.addMediaItems(songs.map { playable(QueueItems.forTrack(it, auto = true)) })
        }
    }

    /** Spotify-imported songs need their YouTube match first (cached after the first play). */
    private fun videoIdOf(t: Track): String? = when {
        t.isYouTube -> t.sourceId
        else -> c.store.state.value.matches[t.id]
            ?: runCatching { c.resolver.resolve(t.id, hq = true).matchedVideoId }.getOrNull()
    }
}
