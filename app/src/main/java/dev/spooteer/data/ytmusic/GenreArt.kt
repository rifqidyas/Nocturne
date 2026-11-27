package dev.spooteer.data.ytmusic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * A cover photo for each genre tile in Search: the artwork of YouTube Music's own
 * curated playlist for that genre. Looked up once, kept on disk for a week, so the
 * tiles show at once afterwards (and offline).
 */
class GenreArt(private val music: YtMusicProvider, private val cacheFile: File) {
    @Serializable
    private data class Saved(val savedAt: Long, val art: Map<String, String>)

    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var memory: Map<String, String>? = null

    /** Saved covers right away (no network); empty the first time. */
    fun cached(): Map<String, String> = memory ?: runCatching {
        json.decodeFromString(Saved.serializer(), cacheFile.readText()).art
    }.getOrDefault(emptyMap()).also { memory = it }

    /** [queries]: genre key -> search text. Fetches what's missing or older than a week. */
    suspend fun load(queries: Map<String, String>): Map<String, String> = withContext(Dispatchers.IO) {
        val saved = runCatching { json.decodeFromString(Saved.serializer(), cacheFile.readText()) }.getOrNull()
        val fresh = saved != null && System.currentTimeMillis() - saved.savedAt < WEEK_MS
        if (fresh && queries.keys.all { it in saved!!.art }) return@withContext saved!!.art.also { memory = it }

        val gate = Semaphore(3)
        val found = coroutineScope {
            queries.map { (genre, query) ->
                async {
                    gate.withPermit {
                        genre to runCatching { music.searchPage(query, SearchFilter.FEATURED, null).results.playlists }.getOrDefault(emptyList())
                    }
                }
            }.awaitAll()
        }
        // One cover per genre, never the same cover twice (e.g. "Pop" and "K-Pop").
        val used = HashSet<String>()
        val art = LinkedHashMap<String, String>()
        for ((genre, lists) in found) {
            val url = lists.mapNotNull { it.artworkUrl }.firstOrNull { it !in used } ?: saved?.art?.get(genre) ?: continue
            used += url
            art[genre] = url
        }
        if (art.isNotEmpty()) runCatching {
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(json.encodeToString(Saved.serializer(), Saved(System.currentTimeMillis(), art)))
        }
        memory = art
        art
    }

    private companion object { const val WEEK_MS = 7 * 24 * 60 * 60 * 1000L }
}
