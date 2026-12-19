package dev.spooteer.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import dev.spooteer.data.source.Trouble

/**
 * What to do after a playback error. Pure logic (no Android), so it is unit-tested.
 *
 * The old rule was "retry once, then skip to the next song". With a weak signal
 * (driving, tunnels) every song failed twice in a row, so the player raced through
 * the playlist and, once the signal came back, played a song far ahead: it sounded
 * like shuffle. It also forgot each song's YouTube match on the first error, so the
 * song could come back as a different video.
 *
 * Now: trouble that passes (slow, cut off or no internet, a busy YouTube) never skips and never
 * forgets the match: the current song waits (same position) and is tried again, soon at first and
 * then less often. Skipped, at most [maxSkips] in a row: a broken song after [Trouble.SONG_RETRIES]
 * more tries, and a song YouTube refuses after [Trouble.REFUSED_TRIES].
 */
class PlaybackRecovery(private val maxSkips: Int = 3) {
    enum class Action {
        /** Same song again with a fresh stream URL. */
        RETRY,
        /** Keep the song and position; resume when the network is back. */
        WAIT_FOR_NETWORK,
        /** This song is broken (its YouTube match is forgotten) or keeps being refused: play the next one. */
        SKIP,
        /** Too many of those in a row (or none left): stop instead of racing ahead. */
        STOP,
    }

    private var retriedFor: String? = null
    private var retries = 0
    private var skipsInARow = 0
    private var refusedFor: String? = null

    /** After a refusal: which of the [Trouble.REFUSED_TRIES] comes next. */
    var refusedTries = 0
        private set

    /** After [Action.RETRY]: how long to wait first. */
    var retryInMs = 0L
        private set

    /** True while a song is paused waiting for the connection. */
    var waitingForNetwork = false
        private set

    /**
     * [notOnYouTube]: the strict matcher found no same recording, so retrying can't help.
     * [refused]: YouTube turned this connection away. [denied]: only the audio's address; a fresh
     * one often works at once.
     */
    fun onError(itemId: String, networkProblem: Boolean, hasNext: Boolean, notOnYouTube: Boolean = false, denied: Boolean = false, refused: Boolean = denied): Action {
        if (networkProblem && !(denied && (retriedFor != itemId || retries < Trouble.SONG_RETRIES))) {
            if (refused) {
                if (refusedFor != itemId) { refusedFor = itemId; refusedTries = 0 }
                if (refusedTries >= Trouble.REFUSED_TRIES) {
                    startOver()
                    if (!hasNext || skipsInARow >= maxSkips) return Action.STOP
                    skipsInARow++
                    return Action.SKIP
                }
                refusedTries++
            }
            waitingForNetwork = true
            return Action.WAIT_FOR_NETWORK
        }
        waitingForNetwork = false
        if (notOnYouTube) {
            retriedFor = null
            if (!hasNext || skipsInARow >= maxSkips) return Action.STOP
            skipsInARow++
            return Action.SKIP
        }
        if (retriedFor != itemId) { retriedFor = itemId; retries = 0 }
        if (retries < Trouble.SONG_RETRIES) {
            retryInMs = if (retries == 0) 0 else Trouble.waitMs(retries)
            retries++
            return Action.RETRY
        }
        retriedFor = null
        if (!hasNext || skipsInARow >= maxSkips) return Action.STOP
        skipsInARow++
        return Action.SKIP
    }

    /** A song is actually playing again: everything is fine. */
    fun onPlaying() {
        startOver()
        skipsInARow = 0
    }

    /** The user pressed pause or picked another song: stop waiting. */
    fun cancelWait() = startOver()

    /** Another network: YouTube may well accept it, so the song gets all its tries again. */
    fun newNetwork() { refusedFor = null }

    private fun startOver() {
        retriedFor = null
        refusedFor = null
        waitingForNetwork = false
    }

    companion object {
        private val NETWORK_CODES = setOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_TIMEOUT,
        )

        /** Why the player stopped. [httpCode]: the audio server's answer, if it was one. */
        fun trouble(errorCode: Int, cause: Throwable?, online: Boolean, httpCode: Int? = null): Trouble {
            val t = if (httpCode != null) Trouble.ofHttp(httpCode) else Trouble.of(cause)
            return when {
                t != Trouble.SONG && t != Trouble.MISSING -> t
                !online || errorCode in NETWORK_CODES -> Trouble.CONNECTION
                else -> t
            }
        }

        /** Connected to a network that actually reaches the internet. */
        fun isOnline(context: Context): Boolean {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
    }
}

/**
 * Songs that will play after the current one, in play order: respects shuffle,
 * unlike `currentMediaItemIndex + 1 until mediaItemCount`.
 */
fun Player.upcomingIndices(limit: Int = Int.MAX_VALUE): List<Int> {
    val timeline = currentTimeline
    if (timeline.isEmpty) return emptyList()
    val out = ArrayList<Int>()
    var i = currentMediaItemIndex
    while (out.size < limit) {
        i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, shuffleModeEnabled)
        if (i == C.INDEX_UNSET) break
        out += i
    }
    return out
}
