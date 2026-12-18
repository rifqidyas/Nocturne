package dev.spooteer.playback

/**
 * Putting the songs after the current one in the order chosen by dragging them in the queue.
 * [order] lists queue places (timeline indices) in the new play order.
 */
object QueueOrder {
    const val MOVE = "dev.spooteer.QUEUE_ORDER"
    const val KEY_ORDER = "order"
    /** Shuffle on without mixing the queue: it came from another device already shuffled. */
    const val KEEP = "dev.spooteer.QUEUE_KEEP_SHUFFLED"

    /** The drag was made on the queue as it still is: same songs after the current one. */
    fun fits(upcoming: List<Int>, order: List<Int>) = order.size == upcoming.size && order.sorted() == upcoming.sorted()

    /**
     * Shuffle off: the moves (from, to) that put [order] right after [current] in the queue.
     * Each move is made on the queue as the moves before it left it.
     */
    fun moves(count: Int, current: Int, order: List<Int>): List<Pair<Int, Int>> {
        val layout = (0 until count).toMutableList()
        val out = ArrayList<Pair<Int, Int>>()
        order.forEachIndexed { k, item ->
            val target = current + 1 + k
            val at = layout.indexOf(item)
            if (at < 0 || target >= count || at == target) return@forEachIndexed
            layout.add(target, layout.removeAt(at))
            out += at to target
        }
        return out
    }

    /**
     * Shuffle on: the whole shuffled play order ([playOrder], every queue place once) with
     * the part after [current] replaced by [order]; what was played before stays as it was.
     */
    fun shuffled(playOrder: List<Int>, current: Int, order: List<Int>): IntArray {
        val p = playOrder.indexOf(current)
        if (p < 0) return playOrder.toIntArray()
        val rest = playOrder.drop(p + 1)
        val chosen = order.toSet()
        return (playOrder.take(p + 1) + order.filter { it in rest } + rest.filter { it !in chosen }).toIntArray()
    }
}
