package dev.spooteer.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * What to do after a playback error. Pure logic (no Android), so it is unit-tested.
 *
 * The old rule was "retry once, then skip to the next song". With a weak signal
 * (driving, tunnels) every song failed twice in a row, so the player raced through
 * the playlist and, once the signal came back, played a song far ahead: it sounded
 * like shuffle. It also forgot each song's YouTube match on the first error, so the
 * song could come back as a different video.
 *
 * Now: a network problem never skips and never forgets the match: the current song
 * waits (same position) and continues when the connection is back. Only a broken
 * song (online, fails twice) is skipped, and at most [maxSkips] in a row.
 */
class PlaybackRecovery(private val maxSkips: Int = 3) {
    enum class Action {
        /** Same song again with a fresh stream URL. */
        RETRY,
        /** Keep the song and position; resume when the network is back. */
        WAIT_FOR_NETWORK,
        /** This song is broken: forget its YouTube match and play the next one. */
        SKIP,
        /** Too many broken songs in a row (or none left): stop instead of racing ahead. */
        STOP,
    }

    private var retriedFor: String? = null
    private var skipsInARow = 0

    /** True while a song is paused waiting for the connection. */
    var waitingForNetwork = false
        private set

    /** [notOnYouTube]: the strict matcher found no same recording, so retrying can't help. */
    fun onError(itemId: String, networkProblem: Boolean, hasNext: Boolean, notOnYouTube: Boolean = false): Action {
        if (networkProblem) {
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
        if (retriedFor != itemId) {
            retriedFor = itemId
            return Action.RETRY
        }
        retriedFor = null
        if (!hasNext || skipsInARow >= maxSkips) return Action.STOP
        skipsInARow++
        return Action.SKIP
    }

    /** A song is actually playing again: everything is fine. */
    fun onPlaying() {
        retriedFor = null
        skipsInARow = 0
        waitingForNetwork = false
    }

    /** The user pressed pause or picked another song: stop waiting. */
    fun cancelWait() {
        waitingForNetwork = false
    }

    companion object {
        private val NETWORK_CODES = setOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_TIMEOUT,
        )

        /** Signal lost / too weak, as opposed to a song that can't be played. */
        fun isNetworkProblem(errorCode: Int, cause: Throwable?, online: Boolean): Boolean {
            if (!online || errorCode in NETWORK_CODES) return true
            return generateSequence(cause) { it.cause }.take(12).any {
                it is UnknownHostException || it is ConnectException || it is NoRouteToHostException ||
                    it is SocketException || it is SSLException ||
                    // SocketTimeoutException is an InterruptedIOException too.
                    it is InterruptedIOException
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
