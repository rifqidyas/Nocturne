package dev.spooteer.playback

import dev.spooteer.AppContainer
import dev.spooteer.data.local.replaceFile
import dev.spooteer.data.model.Track
import dev.spooteer.data.youtube.NewPipeDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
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
                // "Range: bytes=0-": without it YouTube sends at ~31 KB/s, with it at full line speed.
                val req = Request.Builder().url(stream.url)
                    .header("User-Agent", NewPipeDownloader.USER_AGENT)
                    .header("Range", "bytes=0-")
                    .build()
                c.http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    val body = resp.body ?: throw IOException("empty response")
                    val total = body.contentLength()
                    var read = 0L
                    var lastStep = -1
                    body.byteStream().use { input ->
                        part.outputStream().use { out ->
                            val buf = ByteArray(128 * 1024)
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                read += n
                                if (total > 0) {
                                    val step = (read * 100 / total).toInt()
                                    if (step != lastStep) { lastStep = step; onProgress(step / 100f) }
                                }
                            }
                        }
                    }
                    if (total > 0 && read != total) throw IOException("incomplete download")
                    if (read == 0L) throw IOException("empty file")
                }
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
    }
}
