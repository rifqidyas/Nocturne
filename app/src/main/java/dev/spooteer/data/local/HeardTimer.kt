package dev.spooteer.data.local

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Calls [heard] once a song has really been playing for [needMs]: pauses and loading don't count.
 * All calls come from one thread (the player's).
 */
class HeardTimer(
    private val scope: CoroutineScope,
    private val needMs: Long = NEED_MS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val heard: (trackId: String) -> Unit,
) {
    private var id: String? = null
    private var left = 0L
    private var since = 0L
    private var on = false
    private var job: Job? = null

    /** Another song (or the same one from the start) begins. */
    fun song(trackId: String) {
        stop()
        id = trackId; left = needMs
        if (on) run()
    }

    fun playing(now: Boolean) {
        if (now == on) return
        on = now
        if (now) run() else { if (job != null) left -= clock() - since; stop() }
    }

    private fun run() {
        val song = id ?: return
        if (left <= 0) return
        since = clock()
        job = scope.launch { delay(left); left = 0; job = null; heard(song) }
    }

    private fun stop() { job?.cancel(); job = null }

    companion object {
        /** How long a song must play before it goes to the account's history. */
        const val NEED_MS = 10_000L
    }
}
