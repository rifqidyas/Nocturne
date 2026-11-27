package dev.spooteer.data.lyrics

import dev.spooteer.data.model.LyricLine
import dev.spooteer.data.model.Lyrics
import dev.spooteer.data.model.Track
import dev.spooteer.data.source.LyricsProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Lyrics from the public LRCLib API, as in Spotube's built-in "LRCLib Lyrics" plugin. */
class LrcLibProvider(private val http: OkHttpClient) : LyricsProvider {
    override val name = "LRCLib"
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = object : LinkedHashMap<String, Lyrics?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Lyrics?>?) = size > 32
    }

    override suspend fun lyrics(track: Track): Lyrics? = withContext(Dispatchers.IO) {
        synchronized(cache) { if (cache.containsKey(track.id)) return@withContext cache[track.id] }
        // Only cache real answers ("found" or "no lyrics"); a network error must be
        // retried next time instead of being remembered as "no lyrics".
        val result = runCatching { exact(track) ?: searchBest(track) }
        result.onSuccess { synchronized(cache) { cache[track.id] = it } }
        result.getOrNull()
    }

    private fun exact(t: Track): Lyrics? {
        val url = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", t.title)
            .addQueryParameter("artist_name", t.artists.firstOrNull().orEmpty())
            .apply { t.album?.let { addQueryParameter("album_name", it) } }
            .apply { if (t.durationMs > 0) addQueryParameter("duration", (t.durationMs / 1000).toString()) }
            .build()
        return fetch(url.toString())?.let { json.decodeFromString(Entry.serializer(), it).toLyrics() }
    }

    private fun searchBest(t: Track): Lyrics? {
        val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", "${t.title} ${t.artists.firstOrNull().orEmpty()}").build()
        val list = fetch(url.toString())?.let { json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Entry.serializer()), it) }
        return list?.firstOrNull { it.syncedLyrics != null }?.toLyrics() ?: list?.firstOrNull()?.toLyrics()
    }

    /** Body on 2xx, null on 404 (= no lyrics); any other status is an error (not cached). */
    private fun fetch(url: String): String? {
        val req = Request.Builder().url(url).header("User-Agent", "Nocturne/0.1 (Android)").build()
        return http.newCall(req).execute().use {
            when {
                it.isSuccessful -> it.body?.string()
                it.code == 404 -> null
                else -> throw java.io.IOException("LRCLib HTTP ${it.code}")
            }
        }
    }

    @Serializable
    private data class Entry(val plainLyrics: String? = null, val syncedLyrics: String? = null, val instrumental: Boolean = false) {
        fun toLyrics(): Lyrics? {
            if (instrumental) return null
            val synced = syncedLyrics?.let(::parseLrc).orEmpty()
            return if (synced.isEmpty() && plainLyrics.isNullOrBlank()) null else Lyrics(synced, plainLyrics)
        }
    }

    companion object {
        private val TAG = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")

        /** Parses standard LRC "[mm:ss.xx] text" lines into timed lines. */
        fun parseLrc(lrc: String): List<LyricLine> = lrc.lineSequence().flatMap { line ->
            val tags = TAG.findAll(line).toList()
            val text = line.substring(tags.lastOrNull()?.range?.last?.plus(1) ?: 0).trim()
            tags.map { m ->
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3].let { f -> if (f.isEmpty()) 0L else f.padEnd(3, '0').take(3).toLong() }
                LyricLine(min * 60_000 + sec * 1000 + frac, text)
            }
        }.sortedBy { it.timeMs }.toList()
    }
}
