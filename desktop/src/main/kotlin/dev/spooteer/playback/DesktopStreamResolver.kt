package dev.spooteer.playback

import dev.spooteer.AppContainer
import dev.spooteer.data.model.Track
import dev.spooteer.data.source.ResolvedStream
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Track -> current (expiring) YouTube audio URL; one lookup per song at a time. */
class StreamResolver(private val c: AppContainer) {
    private val cache = ConcurrentHashMap<String, ResolvedStream>()
    private val locks = ConcurrentHashMap<String, Any>()

    /** [videoId]: the YouTube video to play (Spotify songs); null = the confirmed match or the strict matcher. */
    fun resolve(trackId: String, hq: Boolean, video: Boolean = false, videoId: String? = null): ResolvedStream {
        val vid = videoId ?: if (trackId.startsWith(Track.YT)) null else c.store.verifiedMatch(trackId)
        val key = "$trackId#$hq#$video#$vid"
        cache[key]?.let { if (it.expiresAtMs > System.currentTimeMillis()) return it }
        synchronized(locks.getOrPut(key) { Any() }) {
            cache[key]?.let { if (it.expiresAtMs > System.currentTimeMillis()) return it }
            val known = c.findTrack(trackId)
            val track = if (vid != null && videoId != null) Track(Track.YT + vid, known?.title.orEmpty(), known?.artists.orEmpty())
            else known ?: fallbackTrack(trackId)
            val stream = try {
                runBlocking { if (video) c.audio.resolveVideo(track) else c.audio.resolve(track, hq) }
            } catch (e: Exception) {
                throw IOException(dev.spooteer.i18n.tr("Gagal memuat ", "Couldn't load ") + "${track.title}: ${e.message}", e)
            }
            cache[key] = stream
            return stream
        }
    }

    fun invalidate(trackId: String) {
        cache.keys.removeAll { it.startsWith("$trackId#") }
    }

    private fun fallbackTrack(id: String): Track {
        if (id.startsWith(Track.YT)) return Track(id, "", emptyList())
        throw IOException(dev.spooteer.i18n.tr("Metadata lagu tidak ditemukan", "Song details not found") + " ($id)")
    }
}
