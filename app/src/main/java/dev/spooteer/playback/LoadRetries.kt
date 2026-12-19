package dev.spooteer.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import dev.spooteer.data.source.Trouble

/**
 * While a song plays, its next piece is fetched in the background. When the connection hiccups,
 * that piece is asked for again up to [TRIES] times (0 to 5 s apart) without stopping what is
 * already loaded. A refusal isn't asked about again here (the same address would be refused again,
 * and asking often makes YouTube refuse for longer). Broken songs, and waits that already took a whole time limit, go to
 * [PlaybackRecovery] sooner: it tells the user what is going on.
 */
@OptIn(UnstableApi::class)
object LoadRetries : DefaultLoadErrorHandlingPolicy(TRIES) {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val e = info.exception
        val http = generateSequence<Throwable>(e) { it.cause }.take(12).filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
        val trouble = if (http != null) Trouble.ofHttp(http.responseCode) else Trouble.of(e)
        if (trouble.askLess) return C.TIME_UNSET
        // (Media3's own network errors have the real one as their cause.)
        if (trouble == Trouble.CONNECTION && info.errorCount > 1 && generateSequence<Throwable>(e) { it.cause }.take(12).any { it is java.io.InterruptedIOException }) return C.TIME_UNSET
        return if (trouble.passes) minOf((info.errorCount - 1) * 1000L, 5000L) else if (info.errorCount > 1) C.TIME_UNSET else super.getRetryDelayMsFor(info)
    }
}

private const val TRIES = 6
