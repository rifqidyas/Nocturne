package dev.spooteer.data.together

import dev.spooteer.data.model.Track
import dev.spooteer.playback.PlayerController
import dev.spooteer.playback.PlayerUi
import kotlinx.coroutines.flow.StateFlow

/** What a session needs from this device's player. */
interface TogetherPlayer {
    val ui: StateFlow<PlayerUi>
    val positionMs: Long
    /** 0 = not known (yet). */
    val durationMs: Long
    fun play(songs: List<Track>, index: Int, shuffle: Boolean)
    fun playNow(track: Track)
    fun addToQueue(track: Track)
    fun moveUpcoming(order: List<Int>)
    fun removeAt(place: Int)
    fun skipToIndex(place: Int)
    fun seekTo(ms: Long)
    fun resume()
    fun pause()
    fun toggleShuffle()
    fun setRepeat(mode: Int)
    /** Takes over a queue; the current song goes on undisturbed when it is the same one. */
    fun follow(songs: List<Track>, auto: List<Boolean>, index: Int, positionMs: Long, play: Boolean)
    fun close()
}

internal class ControllerPlayer(private val p: PlayerController, private val onClose: (PlayerController) -> Unit) : TogetherPlayer {
    override val ui get() = p.ui
    override val positionMs get() = p.currentPositionMs()
    override val durationMs get() = p.position.value.durationMs
    override fun play(songs: List<Track>, index: Int, shuffle: Boolean) = p.play(songs, index, shuffle)
    override fun playNow(track: Track) = p.playNow(track)
    override fun addToQueue(track: Track) = p.addToQueue(track)
    override fun moveUpcoming(order: List<Int>) = p.moveUpcoming(order)
    override fun removeAt(place: Int) = p.removeAt(place)
    override fun skipToIndex(place: Int) = p.skipToIndex(place)
    override fun seekTo(ms: Long) = p.seekTo(ms)
    override fun resume() = p.resume()
    override fun pause() = p.pause()
    override fun toggleShuffle() = p.toggleShuffle()
    override fun setRepeat(mode: Int) = p.setRepeat(mode)
    override fun follow(songs: List<Track>, auto: List<Boolean>, index: Int, positionMs: Long, play: Boolean) = p.follow(songs, auto, index, positionMs, play)
    override fun close() = onClose(p)
}

/** The queue in play order: places in [PlayerUi.queue], and which of them is the current song. */
internal fun PlayerUi.playOrder(): Pair<List<Int>, Int> {
    if (queue.isEmpty()) return emptyList<Int>() to 0
    val at = queueIndex.coerceIn(queue.indices)
    if (!shuffle) return queue.indices.toList() to at
    val next = upcoming.filter { it in queue.indices && it != at }.distinct()
    val ahead = next.toSet()
    val before = queue.indices.filter { it != at && it !in ahead }
    return (before + at + next) to before.size
}
