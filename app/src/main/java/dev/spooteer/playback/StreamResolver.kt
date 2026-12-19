package dev.spooteer.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import dev.spooteer.AppContainer
import dev.spooteer.data.model.Track
import dev.spooteer.data.source.ResolvedStream
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Turns `spooteer://track/<trackId>?q=hq&part=audio|video` into a playable URL
 * right before ExoPlayer (or the downloader) opens it. Resolution happens on
 * Media3's loader thread, so blocking here never touches the UI thread.
 */
@OptIn(UnstableApi::class)
class StreamResolver(private val c: AppContainer, context: Context) {
    /** [network]: the audio's address only works from the network it was looked up on. */
    private class Found(val stream: ResolvedStream, val network: Long?)

    private val cache = ConcurrentHashMap<String, Found>()
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    private fun network(): Long? = runCatching { connectivity?.activeNetwork?.networkHandle }.getOrNull()

    private fun cached(key: String): ResolvedStream? = cache[key]?.takeIf {
        val now = network()
        it.stream.expiresAtMs > System.currentTimeMillis() && (it.network == null || now == null || it.network == now)
    }?.stream

    fun resolveDataSpec(spec: DataSpec): DataSpec {
        val uri = spec.uri
        if (uri.scheme != SCHEME) return spec
        val trackId = uri.lastPathSegment ?: throw IOException("Bad track uri $uri", IllegalArgumentException())
        val hq = uri.getQueryParameter("q") != "std"
        val video = uri.getQueryParameter("part") == PART_VIDEO
        return fullSpeed(spec.withUri(Uri.parse(resolve(trackId, hq, video, uri.getQueryParameter(VIDEO_ID)).url)))
    }

    private val locks = ConcurrentHashMap<String, Any>()

    /**
     * [videoId]: the YouTube video this item was queued with (Spotify songs). It is
     * what the cache key was made for, so exactly that video is played, even if the
     * match changed meanwhile. Null: the confirmed match, or the strict matcher.
     */
    fun resolve(trackId: String, hq: Boolean, video: Boolean = false, videoId: String? = null): ResolvedStream {
        val vid = videoId ?: if (trackId.startsWith(Track.YT)) null else c.store.verifiedMatch(trackId)
        val key = "$trackId#$hq#$video#$vid"
        cached(key)?.let { return it }
        // One lookup per song at a time: if the prefetch is already resolving it, the
        // player waits for that result instead of starting a second YouTube request.
        synchronized(locks.getOrPut(key) { Any() }) {
            cached(key)?.let { return it }
            return resolveNow(trackId, hq, video, key, vid)
        }
    }

    private fun resolveNow(trackId: String, hq: Boolean, video: Boolean, key: String, videoId: String?): ResolvedStream {
        val known = c.findTrack(trackId)
        val network = network()
        // A fixed video: resolve that YouTube video directly (keeps the Spotify title for messages).
        val track = if (videoId != null) Track(Track.YT + videoId, known?.title.orEmpty(), known?.artists.orEmpty())
        else known ?: fallbackTrack(trackId)
        val stream = try {
            runBlocking { if (video) c.audio.resolveVideo(track) else c.audio.resolve(track, hq) }
        } catch (e: Exception) {
            throw IOException(dev.spooteer.i18n.tr("Gagal memuat ", "Couldn't load ") + "${track.title}: ${e.message}", e)
        }
        cache[key] = Found(stream, network)
        return stream
    }

    fun invalidate(trackId: String) {
        cache.keys.removeAll { it.startsWith("$trackId#") }
    }

    private fun fallbackTrack(id: String): Track {
        if (id.startsWith(Track.YT)) return Track(id, "", emptyList())
        throw IOException(dev.spooteer.i18n.tr("Metadata lagu tidak ditemukan", "Song details not found") + " ($id)", NoSuchElementException())
    }

    companion object {
        const val SCHEME = "spooteer"
        const val PART_AUDIO = "audio"
        const val PART_VIDEO = "video"
        /** Query flag on the item URI: play as music video (video + audio merged). */
        const val WITH_VIDEO = "withVideo"

        /** Query parameter: the YouTube video a Spotify song plays (same as in its cache key). */
        const val VIDEO_ID = "v"

        /**
         * YouTube throttles a stream fetched without a Range header to about playback
         * speed (measured: ~31 KB/s), but serves any ranged request at full line speed
         * (~5.8 MB/s on the same connection). Media3 sends no Range header for a read
         * from the start, so add "bytes=0-" there. Reads from a later position already
         * carry their own range.
         */
        fun fullSpeed(spec: DataSpec): DataSpec =
            if (needsRange(spec.position, spec.length, spec.httpRequestHeaders.keys)) spec.withAdditionalHeaders(mapOf("Range" to "bytes=0-"))
            else spec

        /** True when Media3 would send no Range header (read from the start, length unknown). */
        fun needsRange(position: Long, length: Long, headers: Set<String>): Boolean =
            position == 0L && length == androidx.media3.common.C.LENGTH_UNSET.toLong() &&
                headers.none { it.equals("Range", ignoreCase = true) }

        fun uriFor(trackId: String, hq: Boolean, withVideo: Boolean = false, videoId: String? = null): Uri = Uri.Builder()
            .scheme(SCHEME).authority("track").appendPath(trackId)
            .appendQueryParameter("q", if (hq) "hq" else "std")
            .apply { if (withVideo) appendQueryParameter(WITH_VIDEO, "1") }
            .apply { if (videoId != null) appendQueryParameter(VIDEO_ID, videoId) }
            .build()

        fun partUri(itemUri: Uri, part: String): Uri = itemUri.buildUpon()
            .clearQuery()
            .appendQueryParameter("q", itemUri.getQueryParameter("q") ?: "hq")
            .appendQueryParameter("part", part)
            .apply { itemUri.getQueryParameter(VIDEO_ID)?.let { appendQueryParameter(VIDEO_ID, it) } }
            .build()
    }
}
