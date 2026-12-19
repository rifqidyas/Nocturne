package dev.spooteer.download

import kotlinx.coroutines.delay
import dev.spooteer.data.source.Trouble
import dev.spooteer.i18n.tr
import dev.spooteer.data.log.LogArea
import dev.spooteer.data.log.logName
import dev.spooteer.data.log.AppLog
import dev.spooteer.AppContainer
import dev.spooteer.data.local.replaceFile
import dev.spooteer.data.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

enum class DlState { NONE, QUEUED, DOWNLOADING, DONE, FAILED }

/**
 * Offline downloads on Windows: each song is an .m4a file in Nocturne's own data folder
 * (%APPDATA%\Nocturne\offline_audio), played by Nocturne also without internet.
 */
class DownloadCenter(private val c: AppContainer) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(PARALLEL)
    private val indexFile = File(c.audioFiles.offlineDir.parentFile, "downloads.json")
    private val json = Json { ignoreUnknownKeys = true }

    /** Finished downloads: track id -> cache key of the audio file. */
    private val keys = ConcurrentHashMap<String, String>()
    private val jobs = ConcurrentHashMap<String, Job>()

    private val _states = MutableStateFlow<Map<String, DlState>>(emptyMap())
    val states: StateFlow<Map<String, DlState>> = _states.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val progress: StateFlow<Map<String, Float>> = _progress.asStateFlow()

    init {
        runCatching {
            if (indexFile.exists()) keys.putAll(json.decodeFromString(indexSerializer, indexFile.readText()))
        }
        keys.entries.removeIf { (_, key) -> !c.audioFiles.offlineFile(key).exists() }
        _states.value = keys.keys.associateWith { DlState.DONE }
    }

    fun isDownloaded(id: String) = _states.value[id] == DlState.DONE

    fun keyFor(id: String): String? = keys[id]?.takeIf { isDownloaded(id) }

    /** The downloaded audio of [id], or null. */
    fun fileOf(id: String): File? = keyFor(id)?.let { c.audioFiles.offlineFile(it) }?.takeIf { it.exists() }

    /** [group]: the playlist/album downloaded with "Unduh semua"; its songs are listed under its name. */
    fun download(tracks: List<Track>, group: dev.spooteer.data.model.CollectionRef? = null) {
        if (group != null && tracks.isNotEmpty()) c.store.addDownloadGroup(group.id, group.title, tracks.map { it.id })
        tracks.filter { _states.value[it.id] == null || _states.value[it.id] == DlState.FAILED }.forEach(::enqueue)
    }

    /** Spotify songs are downloaded only once their exact YouTube Music recording is confirmed. */
    private fun enqueue(t: Track) {
        c.trackRegistry[t.id] = t
        c.store.update { s -> s.copy(downloaded = s.downloaded + (t.id to t)) }
        _states.update { it + (t.id to DlState.QUEUED) }
        jobs[t.id] = scope.launch {
            slots.withPermit {
                _states.update { it + (t.id to DlState.DOWNLOADING) }
                val ok = runCatching {
                    val videoId = if (t.isYouTube) null
                    else c.store.verifiedMatch(t.id) ?: c.trackMatcher.match(t) ?: error("not on YouTube Music")
                    val key = AppContainer.cacheKey(t.id, true, videoId)
                    var tries = 0
                    while (true) {
                        // While YouTube refuses this connection, downloads wait instead of failing.
                        delay(c.audio.pause.leftMs)
                        try {
                            c.audioFiles.fetch(t.id, videoId, c.audioFiles.offlineFile(key)) { p -> _progress.update { it + (t.id to p) } }
                            break
                        } catch (e: Exception) {
                            if (!Trouble.of(e).askLess || ++tries > Trouble.REFUSED_TRIES) throw e
                            c.audio.pause.refused()
                        }
                    }
                    keys[t.id] = key
                    saveIndex()
                }.onFailure { AppLog.error(LogArea.DOWNLOAD, tr("Gagal diunduh: ", "Download failed: ") + t.logName, it) }.isSuccess
                if (ok) AppLog.info(LogArea.DOWNLOAD, tr("Selesai diunduh: ", "Downloaded: ") + t.logName)
                _progress.update { it - t.id }
                // Removed meanwhile ("Hapus unduhan"): leave no state behind.
                if (isActive) _states.update { it + (t.id to if (ok) DlState.DONE else DlState.FAILED) }
            }
            if (isActive) jobs.remove(t.id)
        }
    }

    /** Spotify songs downloaded with a match that isn't the confirmed one: download the right recording. */
    fun recheckSpotifyDownloads() {
        scope.launch {
            keys.entries.toList().forEach { (id, key) ->
                if (id.startsWith(Track.YT) || !isDownloaded(id)) return@forEach
                val confirmed = c.store.verifiedMatch(id)
                if (AppContainer.isLegacySpotifyKey(key) || confirmed == null || AppContainer.videoOfKey(key) != confirmed) {
                    val track = c.store.state.value.downloaded[id] ?: c.findTrack(id) ?: return@forEach
                    deleteFile(id)
                    _states.update { it - id }
                    enqueue(track)
                }
            }
        }
    }

    fun remove(id: String) {
        jobs.remove(id)?.cancel()
        deleteFile(id)
        _states.update { it - id }
        _progress.update { it - id }
        c.store.update { s -> s.copy(downloaded = s.downloaded - id) }
    }

    fun removeAll() {
        c.store.clearDownloadGroups()
        (keys.keys + jobs.keys + _states.value.keys).toSet().forEach(::remove)
    }

    private fun deleteFile(id: String) {
        keys.remove(id)?.let { c.audioFiles.offlineFile(it).delete() }
        saveIndex()
    }

    /** Progress is live on Windows; kept for the shared screens. */
    fun refreshProgress() = Unit

    fun usedBytes(): Long = c.audioFiles.offlineDir.listFiles()?.sumOf { it.length() } ?: 0L

    @Synchronized private fun saveIndex() {
        runCatching {
            val tmp = File(indexFile.parentFile, indexFile.name + ".tmp")
            tmp.writeText(json.encodeToString(indexSerializer, HashMap(keys)))
            replaceFile(tmp, indexFile)
        }
    }

    companion object {
        /** Songs downloading at the same time. */
        const val PARALLEL = 4
        private val indexSerializer = MapSerializer(String.serializer(), String.serializer())
    }
}
