package dev.spooteer.playback

import dev.spooteer.AppContainer
import dev.spooteer.data.local.replaceFile
import dev.spooteer.data.model.Track
import dev.spooteer.data.source.Trouble
import dev.spooteer.data.source.YouTubeHttpException
import dev.spooteer.data.youtube.NewPipeDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * A song's audio as a local .m4a file. JavaFX plays files more reliably than YouTube URLs,
 * and a whole song arrives in about a second (see [fetch]), so every song is fetched first:
 *  - downloads ("Unduhan") live in [offlineDir] and are kept;
 *  - streamed songs go to [streamDir], trimmed to the "Cache streaming" size.
 */
class AudioFiles(
    private val c: AppContainer,
    val offlineDir: File,
    private val streamDir: File,
) {
    private val locks = ConcurrentHashMap<String, Mutex>()

    init {
        offlineDir.mkdirs(); streamDir.mkdirs()
    }

    /** The cache key a song is stored under (Spotify songs: includes the YouTube video). */
    suspend fun keyFor(track: Track): String = withContext(Dispatchers.IO) {
        if (track.isYouTube) return@withContext AppContainer.cacheKey(track.id, true)
        val video = c.store.verifiedMatch(track.id) ?: c.resolver.resolve(track.id, hq = true).matchedVideoId
        AppContainer.cacheKey(track.id, true, video)
    }

    fun offlineFile(key: String) = File(offlineDir, fileName(key))
    private fun streamFile(key: String) = File(streamDir, fileName(key))

    /** Ready-to-play file for [track]: the download if there is one, otherwise cached / fetched now. */
    suspend fun fileFor(track: Track, onProgress: (Float) -> Unit = {}): File {
        c.downloads.fileOf(track.id)?.let { return it }
        val key = keyFor(track)
        val target = streamFile(key)
        if (target.length() > 0) { target.setLastModified(System.currentTimeMillis()); return target }
        lockFor(key).withLock {
            if (target.length() > 0) return target
            fetch(track.id, AppContainer.videoOfKey(key), target, onProgress)
        }
        trimStreamCache()
        return target
    }

    /** Download [trackId]'s audio into [target] (used for streaming and for "Unduh"). */
    suspend fun fetch(trackId: String, videoId: String?, target: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        var attempt = 0
        while (true) {
            val stream = c.resolver.resolve(trackId, hq = true, videoId = videoId)
            try {
                downloadInPieces(stream.url, part, onProgress)
                replaceFile(part, target)
                return@withContext
            } catch (e: Exception) {
                part.delete()
                // The URL may have expired (or YouTube refused it): look it up once more.
                c.resolver.invalidate(trackId)
                if (++attempt >= 2 || e is kotlinx.coroutines.CancellationException) throw e
            }
        }
    }

    /**
     * YouTube sends the first ~1.5 MB of a request at full speed and then slows the rest to
     * 30-100 KB/s (sometimes nothing for seconds). So the file is fetched in [PIECE]-sized
     * pieces, [PARALLEL] at a time, each its own request: every piece stays in the fast part.
     * A piece that breaks off continues where it stopped.
     */
    private suspend fun downloadInPieces(url: String, part: File, onProgress: (Float) -> Unit) = coroutineScope {
        val total = sizeOf(url)
        val done = AtomicLong(0)
        val lastStep = AtomicInteger(-1)
        val nextStart = AtomicLong(0)
        RandomAccessFile(part, "rw").use { file ->
            file.setLength(total)
            val channel = file.channel
            List(PARALLEL) {
                launch {
                    while (true) {
                        val start = nextStart.getAndAdd(PIECE)
                        if (start >= total) break
                        fetchRange(url, start, minOf(start + PIECE, total) - 1, channel) { n ->
                            val step = (done.addAndGet(n.toLong()) * 100 / total).toInt()
                            if (lastStep.getAndSet(step) != step) onProgress(step / 100f)
                        }
                    }
                }
            }.joinAll()
        }
        if (done.get() != total) throw IOException("incomplete download")
    }

    /** Gives up on a piece after 6 s without data (YouTube sometimes stalls a request), so it's asked again. */
    private val pieceHttp by lazy { c.http.newBuilder().readTimeout(6, TimeUnit.SECONDS).build() }

    /**
     * Bytes [start]..[end] (inclusive) written at the same place in [channel]. A request that
     * stalls or breaks off is asked again from where it stopped, up to 5 times.
     */
    private suspend fun fetchRange(url: String, start: Long, end: Long, channel: FileChannel, onBytes: (Int) -> Unit) {
        var pos = start
        var tries = 0
        while (pos <= end) {
            try {
                val call = pieceHttp.newCall(
                    Request.Builder().url(url)
                        .header("User-Agent", NewPipeDownloader.USER_AGENT)
                        .header("Range", "bytes=$pos-$end")
                        .build(),
                )
                // Skipping the song cancels the request at once instead of waiting for a read.
                val stop = coroutineContext[Job]?.invokeOnCompletion { call.cancel() }
                try {
                    call.execute().use { resp ->
                        if (resp.code != 206) throw YouTubeHttpException(resp.code)
                        val input = resp.body?.byteStream() ?: throw IOException("empty response")
                        val buf = ByteArray(64 * 1024)
                        while (pos <= end) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf, 0, minOf(buf.size.toLong(), end - pos + 1).toInt())
                            if (n < 0) break
                            // (A full disk isn't a bad connection.)
                            try { channel.write(ByteBuffer.wrap(buf, 0, n), pos) } catch (e: IOException) { throw java.nio.file.FileSystemException("stream", null, e.message) }
                            pos += n
                            onBytes(n)
                        }
                    }
                } finally {
                    stop?.dispose()
                }
                if (pos <= end) throw IOException("piece ended early")
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                // (A refused address stays refused: look up a fresh one.)
                if (++tries >= 5 || e is YouTubeHttpException && Trouble.ofHttp(e.code) != Trouble.BUSY) throw e
            }
        }
    }

    /** The audio file's size: the "clen" in YouTube's URL, else asked for with a 1-byte request. */
    private fun sizeOf(url: String): Long {
        Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()?.let { if (it > 0) return it }
        val req = Request.Builder().url(url)
            .header("User-Agent", NewPipeDownloader.USER_AGENT)
            .header("Range", "bytes=0-0")
            .build()
        c.http.newCall(req).execute().use { resp ->
            // "Content-Range: bytes 0-0/3725776"
            return resp.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()?.takeIf { it > 0 }
                ?: throw YouTubeHttpException(resp.code)
        }
    }

    private fun lockFor(key: String) = locks.getOrPut(key) { Mutex() }

    /** Oldest streamed songs go first once the cache is over its size. */
    private fun trimStreamCache() {
        val limit = c.store.state.value.settings.streamCacheMb.coerceIn(64, 4096) * 1024L * 1024
        val files = streamDir.listFiles { f -> f.isFile && !f.name.endsWith(".part") }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= limit) break
            total -= f.length()
            f.delete()
        }
    }

    fun clearStreamCache() {
        streamDir.listFiles()?.forEach { it.delete() }
    }

    companion object {
        /** "sp:abc@vid#hq" -> "sp_abc_vid_hq.m4a" (safe on Windows). */
        fun fileName(key: String) = key.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".m4a"

        /** Size of one request: inside the part YouTube sends at full speed. */
        private const val PIECE = 1L shl 20
        /** Requests at the same time for one song. */
        private const val PARALLEL = 4
    }
}
