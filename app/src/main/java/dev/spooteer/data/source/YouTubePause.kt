package dev.spooteer.data.source

import java.io.InterruptedIOException

/**
 * YouTube sometimes turns a whole connection away for a while ("Sign in to confirm that you're
 * not a bot"). Asking again and again makes that last longer, so after a refusal it is left alone
 * for [MS]. Songs looked up ahead and downloads wait for the end of that too; a song you start
 * yourself is always asked for at once.
 */
class YouTubePause(private val now: () -> Long = System::currentTimeMillis) {
    private var until = 0L

    /** Several lookups refused at the same time count as one. */
    @Synchronized fun refused() {
        if (leftMs == 0L) until = now() + MS
    }

    /** A song plays, or the phone is on another network: nothing to wait for. */
    @Synchronized fun over() { until = 0 }

    /** How long YouTube is still left alone; 0 = it may be asked. */
    val leftMs: Long @Synchronized get() = (until - now()).coerceIn(0, MS)

    /** Blocks a background lookup until YouTube may be asked again. */
    fun await() {
        try {
            while (true) Thread.sleep(leftMs.takeIf { it > 0 } ?: return)
        } catch (e: InterruptedException) {
            throw InterruptedIOException("cancelled")
        }
    }

    companion object {
        const val MS = 10_000L
    }
}
