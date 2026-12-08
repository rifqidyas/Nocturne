package dev.spooteer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.spooteer.i18n.tr
import sh.calvin.reorderable.ReorderableCollectionItemScope

/**
 * A list the user puts in order by dragging. [items] is [source] (the queue, the stored
 * playlist) or, once a song has been dragged, the user's own order, which stays until
 * [source] changes (the new order arriving from the player or the store), so the list never
 * jumps back for a moment.
 *
 * The user's order is tied to the source it was made on: when the source changes (a song is
 * removed, the queue moves on) [items] is the new source in the very same frame. Keeping the
 * old order one frame longer showed a removed song's row and crashed the playlist screen.
 */
@Stable
class DragOrder<T>(source: List<T>) {
    /** Set by [rememberDragOrder] on every composition; the caller recomposes when it changes. */
    internal var source: List<T> = source
    private var own by mutableStateOf<List<T>?>(null)
    private var ownFor: List<T>? = null

    val items: List<T>
        get() = own?.takeIf { ownFor === source } ?: source

    var dragging by mutableStateOf(false)
        internal set

    /** While dragging: [from] took the place of [to] (keys of the rows); [canMove] may refuse. */
    fun move(from: LazyListItemInfo, to: LazyListItemInfo, keyOf: (T) -> Any, canMove: (T, T) -> Boolean = { _, _ -> true }) {
        val now = items
        val a = now.indexOfFirst { keyOf(it) == from.key }
        val b = now.indexOfFirst { keyOf(it) == to.key }
        if (a < 0 || b < 0 || a == b || !canMove(now[a], now[b])) return
        ownFor = source
        own = now.toMutableList().apply { add(b, removeAt(a)) }
    }

    /** Back to [source] (the new order wasn't saved). */
    fun reset() {
        own = null
    }
}

/** [source] should be remembered: a new list (by identity) drops the user's order. */
@Composable
fun <T> rememberDragOrder(source: List<T>): DragOrder<T> {
    val order = remember { DragOrder(source) }
    order.source = source
    return order
}

/**
 * The "≡" handle at the end of a row: hold it and drag the row up or down. [onDrop] gets the
 * new order once the row is let go (nothing happens if it ends where it started).
 */
@Composable
fun <T> ReorderableCollectionItemScope.DragHandle(
    order: DragOrder<T>,
    onDrop: (List<T>) -> Unit,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
) {
    val haptics = LocalHapticFeedback.current
    var before by remember { mutableStateOf<List<T>>(emptyList()) }
    Box(
        modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .draggableHandle(
                onDragStarted = {
                    before = order.items
                    order.dragging = true
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                },
                onDragStopped = {
                    order.dragging = false
                    if (order.items != before) onDrop(order.items)
                },
            )
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.DragHandle, tr("Tahan dan geser untuk memindahkan", "Hold and drag to move"), tint = tint, modifier = Modifier.size(size))
    }
}

/** A song after the current one: its place in the queue and a key that stays with the song. */
data class QueueEntry(val place: Int, val key: String)

/**
 * The songs after the current one ([upcoming] places, in play order). The key stays with its
 * song when songs move (a song may be queued twice), so a moved queue reads as a new list
 * even though the places after the current song are the same numbers as before.
 */
fun queueEntries(upcoming: List<Int>, queue: List<dev.spooteer.data.model.Track>): List<QueueEntry> {
    val seen = HashMap<String, Int>()
    return upcoming.map { i ->
        val id = queue.getOrNull(i)?.id ?: "?$i"
        QueueEntry(i, "q:$id#${seen.merge(id, 1, Int::plus)}")
    }
}

/** A key per song of a stored list (by place), the same whichever order it is shown in. */
fun trackKeys(tracks: List<dev.spooteer.data.model.Track>): List<String> {
    val seen = HashMap<String, Int>()
    return tracks.map { t -> "t:${t.id}#${seen.merge(t.id, 1, Int::plus)}" }
}
