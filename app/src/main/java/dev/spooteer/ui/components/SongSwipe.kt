package dev.spooteer.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.spooteer.data.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** A song at its place in the queue, so the same song twice in a queue is still two songs. */
data class QueueSong(val track: Track, val index: Int) {
    fun same(o: QueueSong?) = o != null && o.index == index && o.track.id == track.id
}

/** The song playing and the ones a swipe can reach. */
data class SwipeSongs(val current: QueueSong, val previous: QueueSong?, val next: QueueSong?)

/**
 * Swiping between songs in the mini player. The previous, current and next song lie side by side;
 * [offset] is how far they are moved, counted in songs (-1 = the next song is in place).
 *
 * When the player changes song, the row is renumbered at the same moment: the new song is drawn
 * exactly where it already was and glides on from there. The same happens when the song changes
 * by itself or with a button, so every change looks alike.
 */
@Stable
class SongSwipe internal constructor(private val scope: CoroutineScope) {
    var offset by mutableFloatStateOf(0f)
        private set

    internal var pageWidth = 1f
    private var songs: SwipeSongs? = null
    private var dragging = false
    /** Where the row was when the finger came down. */
    private var start = 0f
    private var wanted = 0
    private var speed = 0f
    private var job: Job? = null

    internal fun onSongs(now: SwipeSongs) {
        val before = songs
        songs = now
        if (before == null || now.current.same(before.current)) return
        val step = stepTo(now.current, before)
        offset += step
        start += step
        wanted = 0
        if (!dragging) settle(0f)
    }

    /** +1 = [to] is the song that was next, -1 = the one before, 0 = something else started. */
    private fun stepTo(to: QueueSong, from: SwipeSongs): Int {
        val next = to.same(from.next)
        val previous = to.same(from.previous)
        return when {
            // Two songs on repeat: next and previous are the same one.
            next && previous -> if (wanted < 0) -1 else 1
            next -> 1
            previous -> -1
            // The queue around the playing song changed.
            to.track.id == from.current.track.id -> 0
            to.track.id == from.next?.track?.id -> 1
            to.track.id == from.previous?.track?.id -> -1
            else -> 0
        }
    }

    internal fun startDrag() {
        dragging = true
        start = offset
        job?.cancel()
    }

    internal fun drag(px: Float) {
        val to = offset + px / pageWidth
        // No song on that side: it gives a little, to show there's nothing there.
        val empty = if (to < 0) songs?.next == null else songs?.previous == null
        offset = if (empty) (offset + px / pageWidth * 0.3f).coerceIn(-0.2f, 0.2f) else to.coerceIn(-1f, 1f)
    }

    /** Let go: the next (1) or previous (-1) song when swiped far or fast enough, else back (0). */
    internal fun release(velocityPx: Float, onSkip: (next: Boolean) -> Unit) {
        dragging = false
        speed = velocityPx / pageWidth
        // A flick back to where the finger started only cancels. A flick while the last song is still
        // gliding in counts too, so flicking quickly skips one song each time.
        val toNext = songs?.next != null && if (speed < -FLING) offset < 0 || start > 0 else offset < -FAR && speed < FLING
        val toPrevious = songs?.previous != null && if (speed > FLING) offset > 0 || start < 0 else offset > FAR && speed > -FLING
        wanted = if (toNext) 1 else if (toPrevious) -1 else 0
        settle(-wanted.toFloat())
        if (wanted != 0) onSkip(toNext)
    }

    private fun settle(target: Float) {
        job?.cancel()
        job = scope.launch {
            glide(target)
            if (target == 0f) return@launch
            // The player normally changed song long before this; if it didn't, the current one comes back.
            delay(700)
            wanted = 0
            glide(0f)
        }
    }

    private suspend fun glide(target: Float) =
        animate(offset, target, speed, spring(dampingRatio = 1f, stiffness = 420f, visibilityThreshold = 0.002f)) { value, velocity ->
            offset = value
            speed = velocity
        }

    private companion object {
        /** Part of a song's width. */
        const val FAR = 0.35f
        /** Song widths per second. */
        const val FLING = 2f
    }
}

@Composable
fun rememberSongSwipe(songs: SwipeSongs): SongSwipe {
    val scope = rememberCoroutineScope()
    val swipe = remember { SongSwipe(scope) }
    // After composing, before drawing: the new song and its new place appear in one frame.
    SideEffect { swipe.onSongs(songs) }
    return swipe
}

/** The finger anywhere on this moves the songs. */
@Composable
fun Modifier.songSwipe(swipe: SongSwipe, enabled: Boolean, onSkip: (next: Boolean) -> Unit): Modifier {
    val skip by rememberUpdatedState(onSkip)
    return draggable(
        rememberDraggableState(swipe::drag), Orientation.Horizontal, enabled = enabled,
        onDragStarted = { swipe.startDrag() },
        onDragStopped = { velocity -> swipe.release(velocity, skip) },
    )
}

/** The covers, passing by inside the round frame together with the titles. */
@Composable
fun SwipeCovers(swipe: SongSwipe, songs: SwipeSongs, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape)) {
        SongsInARow(swipe, songs, gap = 4.dp) { CoverArt(it.track.artworkUrl, size, shape = RectangleShape) }
    }
}

/** Title and artist; the finger moves them one to one. */
@Composable
fun SwipeTitles(swipe: SongSwipe, songs: SwipeSongs, modifier: Modifier = Modifier) {
    val gapPx = with(LocalDensity.current) { TitleGap.toPx() }
    Box(
        modifier.onSizeChanged { swipe.pageWidth = (it.width + gapPx).coerceAtLeast(1f) }
            .clipToBounds()
            // While moving, the titles fade at both ends instead of being cut off.
            .graphicsLayer { compositingStrategy = if (swipe.offset == 0f) CompositingStrategy.Auto else CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val moved = abs(swipe.offset)
                if (moved == 0f) return@drawWithContent
                val edge = 14.dp.toPx()
                val end = Color.Black.copy(alpha = 1f - (moved * 8f).coerceAtMost(1f))
                drawRect(Brush.horizontalGradient(listOf(end, Color.Black), 0f, edge), size = Size(edge, size.height), blendMode = BlendMode.DstIn)
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Black, end), size.width - edge, size.width),
                    topLeft = androidx.compose.ui.geometry.Offset(size.width - edge, 0f), size = Size(edge, size.height), blendMode = BlendMode.DstIn,
                )
            },
    ) {
        SongsInARow(swipe, songs, TitleGap) { song ->
            Column(Modifier.fillMaxWidth()) {
                Text(song.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text(song.track.artistLine, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private val TitleGap = 24.dp

@Composable
private fun SongsInARow(swipe: SongSwipe, songs: SwipeSongs, gap: Dp, content: @Composable (QueueSong) -> Unit) {
    // Keyed by song: the next song keeps its loaded cover when it becomes the current one.
    val row = listOfNotNull(
        songs.current to 0,
        songs.next?.takeUnless { it.same(songs.current) }?.let { it to 1 },
        songs.previous?.takeUnless { it.same(songs.current) }?.let { it to -1 },
    )
    row.forEach { (song, place) ->
        val twice = place == -1 && song.same(songs.next)
        key(song.track.id, song.index, twice) {
            Box(
                Modifier.graphicsLayer {
                    val at = place + swipe.offset
                    translationX = at * (size.width + gap.toPx())
                    alpha = if (abs(at) >= 1f) 0f else 1f
                }.then(if (place == 0) Modifier else Modifier.clearAndSetSemantics {}),
            ) { content(song) }
        }
    }
}
