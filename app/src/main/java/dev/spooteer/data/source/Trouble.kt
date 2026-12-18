package dev.spooteer.data.source

import dev.spooteer.data.youtube.NotOnYouTubeMusic
import dev.spooteer.i18n.tr
import okhttp3.internal.http2.ConnectionShutdownException
import okhttp3.internal.http2.StreamResetException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** YouTube answered, but not with what was asked for. */
class YouTubeHttpException(val code: Int) : IOException("YouTube HTTP $code")

/**
 * Why a song didn't load. Only a song that can't be played may be skipped: with a bad connection
 * or while YouTube turns requests away, the next song would fail just the same.
 */
enum class Trouble {
    /** Slow, cut off or no internet: the same song is tried again until it works. */
    CONNECTION,
    /** YouTube is overloaded or asks to slow down: tried again too. */
    BUSY,
    /** YouTube Music doesn't have the song. */
    MISSING,
    /** The song itself (removed, blocked, an unreadable file). */
    SONG;

    val passes: Boolean get() = this == CONNECTION || this == BUSY

    /** What the player shows while it tries the song again. */
    fun waitingText(online: Boolean = true): String = when {
        !online -> tr("Menunggu sinyal internet… lagu dilanjutkan otomatis", "Waiting for internet… the song will continue by itself")
        this == BUSY -> tr("YouTube sedang sibuk, mencoba lagi…", "YouTube is busy, trying again…")
        this == CONNECTION -> tr("Internet lemot atau terputus, mencoba lagi…", "The internet is slow or cut off, trying again…")
        else -> tr("Lagu belum bisa dimuat, mencoba lagi…", "The song hasn't loaded yet, trying again…")
    }

    companion object {
        fun of(e: Throwable?): Trouble {
            val chain = generateSequence(e) { it.cause.takeIf { c -> c !== it } }.take(12).toList()
            return when {
                chain.any { it is NotOnYouTubeMusic } -> MISSING
                chain.any(::busy) -> BUSY
                chain.any(::connection) -> CONNECTION
                else -> SONG
            }
        }

        fun ofHttp(code: Int): Trouble = if (code == 408 || code == 429 || code >= 500) BUSY else SONG

        private fun busy(e: Throwable) = e is ReCaptchaException || e is SignInConfirmNotBotException || e is YouTubeHttpException && ofHttp(e.code) == BUSY

        private fun connection(e: Throwable) =
            e is UnknownHostException || e is ConnectException || e is NoRouteToHostException || e is SocketException || e is SSLException ||
                // SocketTimeoutException is an InterruptedIOException too.
                e is InterruptedIOException ||
                // An answer that breaks off halfway.
                e is StreamResetException || e is ConnectionShutdownException || e is ProtocolException || e is EOFException ||
                // OkHttp's "unexpected end of stream". (With another cause, that one says what happened.)
                e.javaClass == IOException::class.java && e.cause == null

        private val AGAIN = longArrayOf(1_000, 3_000, 6_000, 10_000, 15_000, 30_000)

        /** How long to wait before trying again for the [attempt]th time (from 0): soon at first, then less often. */
        fun waitMs(attempt: Int): Long = AGAIN[attempt.coerceIn(0, AGAIN.lastIndex)]

        /** Tries of a song that seems broken before it is skipped: at once, then after a moment. */
        const val SONG_RETRIES = 2
    }
}
