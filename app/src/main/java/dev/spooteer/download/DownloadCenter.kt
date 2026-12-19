package dev.spooteer.download

import dev.spooteer.i18n.tr
import dev.spooteer.data.log.LogArea
import dev.spooteer.data.log.logName
import dev.spooteer.data.log.AppLog
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import dev.spooteer.AppContainer
import dev.spooteer.data.model.Track
import dev.spooteer.playback.StreamResolver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

enum class DlState { NONE, QUEUED, DOWNLOADING, DONE, FAILED }

/**
 * In-app offline downloads.
 *
 * Unlike Spotube (which writes .m4a files to a public folder and can't play
 * them back itself), audio is stored in Media3's cache inside the app's
 * private storage. The files are not visible in the phone's file manager and
 * are played directly by Spooteer's player, also without internet.
 */
@OptIn(UnstableApi::class)
class DownloadCenter(
    private val context: Context,
    private val c: AppContainer,
    databaseProvider: DatabaseProvider,
) {
    val manager: DownloadManager = DownloadManager(
        context, databaseProvider, c.downloadCache, c.downloadDataSource, Executors.newFixedThreadPool(PARALLEL),
    ).apply {
        // Each song now downloads at full line speed (see StreamResolver.fullSpeed); a few at
        // once also hide the second or two each song spends finding its stream.
        maxParallelDownloads = PARALLEL
        // While YouTube refuses, the tries are 10 s apart (AppContainer.downloadDataSource).
        minRetryCount = dev.spooteer.data.source.Trouble.REFUSED_TRIES
        // Default: download on any network. Set to NETWORK_UNMETERED for Wi-Fi only.
        requirements = Requirements(Requirements.NETWORK)
    }

    private val _states = MutableStateFlow<Map<String, DlState>>(emptyMap())
    val states: StateFlow<Map<String, DlState>> = _states.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val progress: StateFlow<Map<String, Float>> = _progress.asStateFlow()

    /** Download id -> cache key it was stored under (Spotify songs: includes the YouTube video). */
    private val keys = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val indexReady = java.util.concurrent.CountDownLatch(1)
    private val io = Executors.newSingleThreadExecutor()

    init {
        // Read the saved download list off the main thread (it's a database query).
        io.execute {
            val initial = mutableMapOf<String, DlState>()
            runCatching {
                manager.downloadIndex.getDownloads().use { cursor ->
                    while (cursor.moveToNext()) {
                        val r = cursor.download.request
                        initial[r.id] = cursor.download.state.toDl()
                        r.customCacheKey?.let { keys.putIfAbsent(r.id, it) }
                    }
                }
            }
            // Live updates that arrived meanwhile win over the snapshot.
            _states.update { initial + it }
            indexReady.countDown()
        }
        manager.addListener(object : DownloadManager.Listener {
            override fun onDownloadChanged(dm: DownloadManager, download: Download, finalException: Exception?) {
                val id = download.request.id
                download.request.customCacheKey?.let { keys[id] = it }
                _states.update { it + (id to download.state.toDl()) }
                val name = c.findTrack(id)?.logName ?: id
                if (download.state == Download.STATE_COMPLETED) AppLog.info(LogArea.DOWNLOAD, tr("Selesai diunduh: ", "Downloaded: ") + name)
                if (download.state == Download.STATE_FAILED) {
                    AppLog.error(LogArea.DOWNLOAD, tr("Gagal diunduh: ", "Download failed: ") + name, finalException)
                    c.resolver.invalidate(id)
                }
            }

            override fun onDownloadRemoved(dm: DownloadManager, download: Download) {
                val id = download.request.id
                // A re-download of the same song (new match) may already be queued: keep its entry.
                if (keys[id] == download.request.customCacheKey) keys.remove(id)
                if (pendingRedownload.remove(id)) return
                _states.update { it - id }
                c.store.update { s -> s.copy(downloaded = s.downloaded - id) }
            }
        })
    }

    private val pendingRedownload = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun isDownloaded(id: String) = _states.value[id] == DlState.DONE

    /** Cache key of a finished download, so the player reads exactly that audio offline. */
    fun keyFor(id: String): String? = keys[id]?.takeIf { isDownloaded(id) }

    /** [group]: the playlist/album downloaded with "Unduh semua"; its songs are listed under its name. */
    fun download(tracks: List<Track>, group: dev.spooteer.data.model.CollectionRef? = null) {
        if (group != null && tracks.isNotEmpty()) c.store.addDownloadGroup(group.id, group.title, tracks.map { it.id })
        tracks.filter { _states.value[it.id] == null || _states.value[it.id] == DlState.FAILED }.forEach(::enqueue)
    }

    /**
     * Spotify songs are downloaded only once their exact YouTube Music recording is
     * confirmed (strict matcher); a song YouTube Music doesn't have isn't downloaded.
     */
    private fun enqueue(t: Track) {
        c.trackRegistry[t.id] = t
        c.store.update { s -> s.copy(downloaded = s.downloaded + (t.id to t)) }
        _states.update { it + (t.id to DlState.QUEUED) }
        if (t.isYouTube) return add(t.id, null)
        c.appScope.launch {
            val videoId = c.store.verifiedMatch(t.id) ?: runCatching { c.trackMatcher.match(t) }.getOrNull()
            if (videoId == null) {
                AppLog.error(LogArea.DOWNLOAD, tr("Gagal diunduh, lagu tidak ditemukan di YouTube Music: ", "Download failed, not found on YouTube Music: ") + t.logName)
                _states.update { it + (t.id to DlState.FAILED) }
                return@launch
            }
            add(t.id, videoId)
        }
    }

    private fun add(id: String, videoId: String?) {
        val request = DownloadRequest.Builder(id, StreamResolver.uriFor(id, hq = true, videoId = videoId))
            .setCustomCacheKey(AppContainer.cacheKey(id, highQuality = true, videoId = videoId))
            .build()
        DownloadService.sendAddDownload(context, SpooteerDownloadService::class.java, request, false)
    }

    /**
     * Spotify songs downloaded with a match that isn't the confirmed one (old
     * matcher, or you picked another source): remove that audio and download the
     * right recording. Runs at startup and after "Pilih sumber audio".
     */
    fun recheckSpotifyDownloads() {
        io.execute {
            indexReady.await()
            keys.entries.toList().forEach { (id, key) ->
                if (id.startsWith(Track.YT) || !isDownloaded(id)) return@forEach
                val confirmed = c.store.verifiedMatch(id)
                if (AppContainer.isLegacySpotifyKey(key) || confirmed == null || AppContainer.videoOfKey(key) != confirmed) {
                    val track = c.store.state.value.downloaded[id] ?: c.findTrack(id) ?: return@forEach
                    c.appScope.launch { redownload(track) }
                }
            }
        }
    }

    private fun redownload(t: Track) {
        pendingRedownload += t.id
        remove(t.id)
        enqueue(t)
    }

    fun remove(id: String) =
        DownloadService.sendRemoveDownload(context, SpooteerDownloadService::class.java, id, false)

    fun removeAll() {
        c.store.clearDownloadGroups()
        DownloadService.sendRemoveAllDownloads(context, SpooteerDownloadService::class.java, false)
    }

    /** Polled by the UI only while a download screen is visible. */
    fun refreshProgress() {
        _progress.value = manager.currentDownloads.associate { it.request.id to (it.percentDownloaded / 100f) }
    }

    fun usedBytes(): Long = runCatching { c.downloadCache.cacheSpace }.getOrDefault(0L)

    companion object {
        /** Songs downloading at the same time. */
        const val PARALLEL = 4
    }

    private fun Int.toDl() = when (this) {
        Download.STATE_QUEUED, Download.STATE_RESTARTING, Download.STATE_STOPPED -> DlState.QUEUED
        Download.STATE_DOWNLOADING -> DlState.DOWNLOADING
        Download.STATE_COMPLETED -> DlState.DONE
        Download.STATE_FAILED -> DlState.FAILED
        else -> DlState.NONE
    }
}
