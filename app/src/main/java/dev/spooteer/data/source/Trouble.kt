package dev.spooteer.data.source

import dev.spooteer.data.youtube.NotOnYouTubeMusic
import dev.spooteer.i18n.tr
import okhttp3.internal.http2.ConnectionShutdownException
import okhttp3.internal.http2.StreamResetException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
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
    /** YouTube is overloaded: tried again too. */
    BUSY,
    /** YouTube turns this connection away for now: tried again [REFUSED_TRIES] times, [YouTubePause.MS] apart. */
    REFUSED,
    /** The address of the song's audio was turned down: a fresh one is looked up, then as [REFUSED]. */
    DENIED,
    /** YouTube Music doesn't have the song. */
    MISSING,
    /** The song itself (removed, blocked, an unreadable file). */
    SONG;

    val passes: Boolean get() = this == CONNECTION || this == BUSY || askLess

    /** Asking often would make it worse. */
    val askLess: Boolean get() = this == REFUSED || this == DENIED

    /** What the player shows while it tries the song again. [attempt]: which of the [REFUSED_TRIES] comes next. */
    fun waitingText(online: Boolean = true, attempt: Int = 0): String = when {
        !online -> tr("Menunggu sinyal internet… lagu dilanjutkan otomatis", "Waiting for internet… the song will continue by itself")
        this == BUSY -> tr("YouTube sedang sibuk, mencoba lagi…", "YouTube is busy, trying again…")
        askLess && attempt > 0 -> tr("YouTube menolak jaringan ini, mencoba lagi ($attempt dari $REFUSED_TRIES)…", "YouTube is turning this network away, trying again ($attempt of $REFUSED_TRIES)…")
        this == CONNECTION -> tr("Internet lemot atau terputus, mencoba lagi…", "The internet is slow or cut off, trying again…")
        else -> tr("Lagu belum bisa dimuat, mencoba lagi…", "The song hasn't loaded yet, trying again…")
    }

    /** What the player shows when it stops trying by itself. */
    fun gaveUpText(): String =
        if (askLess) tr("YouTube masih menolak jaringan ini. Ganti jaringan atau tunggu sebentar, lalu tekan putar.", "YouTube is still turning this network away. Switch networks or wait a while, then press play.")
        else tr("Internet belum kembali. Tekan putar untuk mencoba lagi.", "The internet isn't back yet. Press play to try again.")

    companion object {
        fun of(e: Throwable?): Trouble {
            val chain = generateSequence(e) { it.cause.takeIf { c -> c !== it } }.take(12).toList()
            return when {
                chain.any { it is NotOnYouTubeMusic } -> MISSING
                chain.any(::refused) -> REFUSED
                chain.any { it is YouTubeHttpException && ofHttp(it.code) != SONG } -> ofHttp(chain.firstNotNullOf { (it as? YouTubeHttpException)?.code })
                // YouTube sent another video's answer instead: how it treats some connections.
                chain.any { it is ExtractionException && it.message?.contains("player response is not valid") == true } -> DENIED
                chain.any(::connection) -> CONNECTION
                else -> SONG
            }
        }

        fun ofHttp(code: Int): Trouble = when {
            code == 429 -> REFUSED
            code == 403 -> DENIED
            code == 408 || code >= 500 -> BUSY
            else -> SONG
        }

        private fun refused(e: Throwable) = e is ReCaptchaException || e is SignInConfirmNotBotException ||
            // "This content isn't available, try again later. The current session has been rate-limited by YouTube…"
            e is ContentNotAvailableException && e.message.orEmpty().let { it.contains("rate-limited") || it.contains("try again later") }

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

        /** Tries of a song YouTube refuses, before it is skipped. */
        const val REFUSED_TRIES = 10
    }
}
