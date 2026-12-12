package dev.spooteer.data.ytmusic

import dev.spooteer.data.local.LocalState
import dev.spooteer.data.local.Taste
import dev.spooteer.data.local.TasteProfile
import dev.spooteer.data.model.CollectionDetail
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.model.HomeFeed
import dev.spooteer.data.model.HomeSection
import dev.spooteer.data.model.Track
import dev.spooteer.i18n.tr
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Home's "Untukmu" from your own listening, not from YouTube Music's Home:
 * the artists and songs you play, like, save and download most (computed on the
 * phone) pick what is shown. YouTube Music is only asked for songs/albums
 * related to those (song radio, artist pages).
 */
class Recommender(
    private val ytm: YtMusicProvider,
    private val state: () -> LocalState,
    private val videoIdOf: (Track) -> String?,
    private val cacheFile: java.io.File?,
) {
    @Volatile private var cached: Pair<Long, HomeFeed>? = null
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    @kotlinx.serialization.Serializable
    private data class Saved(val savedAt: Long, val language: String, val feed: HomeFeed)

    /** null = not enough listening yet (Home then shows YouTube Music's picks). */
    suspend fun forYou(language: String, fresh: Boolean = false): HomeFeed? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        forYouNow(language, fresh)
    }

    private suspend fun forYouNow(language: String, fresh: Boolean): HomeFeed? {
        val now = System.currentTimeMillis()
        if (!fresh) {
            cached?.let { (at, feed) -> if (now - at < CACHE_MS) return feed }
            // Last copy from disk: Home appears at once on app start.
            readDisk(language)?.let { (at, feed) ->
                cached = at to feed
                if (now - at < STALE_MS) return feed
            }
        }
        val profile = Taste.profile(state(), now)
        if (!profile.isUsable) return null
        val feed = build(profile)
        if (feed.sections.isEmpty()) return null
        cached = now to feed
        writeDisk(language, feed)
        return feed
    }

    private suspend fun build(p: TasteProfile): HomeFeed = coroutineScope {
        val topArtists = p.artists.take(6)
        // Artist pages (photo, albums, similar artists), in parallel.
        val pages = topArtists.map { a ->
            async { withTimeoutOrNull(12_000) { runCatching { artistPage(a) }.getOrNull() } }
        }
        // Mix from your three most listened songs; one radio per favourite artist.
        val mixSeeds = p.songs.filter { videoIdOf(it) != null }.take(3)
        val mix = async { radio(mixSeeds, p.known, limit = 24) }
        val byArtist = topArtists.take(3).map { a ->
            async { a to radio(a.songs.filter { videoIdOf(it) != null }.take(2), p.known, limit = 15) }
        }
        val pageResults = pages.awaitAll()
        val mixSongs = mix.await()

        buildList {
            // Big cards at the top: albums and playlists by the artists you play most.
            val fromArtists = interleave(pageResults.map { d ->
                d?.related.orEmpty().filter { it.kind == CollectionType.ALBUM || it.kind == CollectionType.PLAYLIST }.take(4)
            }).distinctBy { it.id }.take(8)
            if (fromArtists.isNotEmpty()) add(HomeSection(tr("Dari artis favoritmu", "From your favourite artists"), fromArtists))

            if (mixSongs.size >= 4) add(HomeSection(tr("Mix untukmu", "Your mix"), emptyList(), tracks = mixSongs))

            if (p.playAgain.size >= 4) add(HomeSection(tr("Putar lagi", "Play again"), emptyList(), tracks = p.playAgain.take(16)))

            val shown = HashSet(mixSongs.map { it.id })
            byArtist.awaitAll().forEach { (a, songs) ->
                val fresh = songs.filter { shown.add(it.id) }
                if (fresh.size >= 4) add(HomeSection(tr("Karena kamu suka ${a.name}", "Because you like ${a.name}"), emptyList(), tracks = fresh))
            }

            // Two names you play can lead to the same artist page: show it once.
            val artistRefs = topArtists.zip(pageResults).mapNotNull { (a, d) ->
                d?.ref?.copy(title = a.name, subtitle = tr("Artis", "Artist"))
            }.distinctBy { it.id }
            if (artistRefs.size >= 2) add(HomeSection(tr("Artis favoritmu", "Your favourite artists"), artistRefs))

            // Artists like the ones you play, that you don't listen to yet.
            val mine = topArtists.mapTo(HashSet()) { it.name.lowercase() } + p.artists.mapNotNull { it.artistId }
            val similar = interleave(pageResults.map { d -> d?.related.orEmpty().filter { it.kind == CollectionType.ARTIST } })
                .distinctBy { it.id }
                .filter { it.title.lowercase() !in mine && it.id.removePrefix(YtmParser.PREFIX) !in mine }
                .take(10)
            if (similar.size >= 3) add(HomeSection(tr("Mungkin kamu suka", "You might like"), similar))
        }.let { HomeFeed(it, emptyList()) }
    }

    private suspend fun artistPage(a: dev.spooteer.data.local.ArtistTaste): CollectionDetail? {
        val ref = a.artistId?.let { CollectionRef(YtmParser.PREFIX + it, CollectionType.ARTIST.name, a.name, tr("Artis", "Artist")) }
            ?: a.songs.firstNotNullOfOrNull { t -> videoIdOf(t)?.let { vid -> runCatching { ytm.findArtist(t, vid) }.getOrNull() } }
            ?: return null
        if (!ref.id.startsWith(YtmParser.PREFIX)) return null
        return ytm.collection(ref)
    }

    /** Song radio from [seeds], interleaved, without the songs you already know. */
    private suspend fun radio(seeds: List<Track>, known: Set<String>, limit: Int): List<Track> = coroutineScope {
        val lists = seeds.map { t ->
            async {
                val vid = videoIdOf(t) ?: return@async emptyList()
                withTimeoutOrNull(12_000) {
                    runCatching { ytm.similarSongs(vid, t.artists.firstOrNull(), exclude = emptySet(), limit = 25) }.getOrNull()
                }.orEmpty()
            }
        }.awaitAll()
        val all = interleave(lists).distinctBy { it.id }.filter { !it.video }
        val new = all.filter { it.id !in known }
        // Mostly new songs; topped up with ones you know when the radio is short.
        (if (new.size >= limit / 2) new else new + all.filter { it.id in known }).take(limit)
    }

    private fun readDisk(language: String): Pair<Long, HomeFeed>? = runCatching {
        val f = cacheFile?.takeIf { it.exists() } ?: return null
        val saved = json.decodeFromString(Saved.serializer(), f.readText())
        if (saved.language != language || System.currentTimeMillis() - saved.savedAt > 12 * 60 * 60_000L) null
        else saved.savedAt to saved.feed
    }.getOrNull()

    private fun writeDisk(language: String, feed: HomeFeed) {
        val f = cacheFile ?: return
        runCatching {
            val tmp = java.io.File(f.parentFile, f.name + ".tmp")
            tmp.writeText(json.encodeToString(Saved.serializer(), Saved(System.currentTimeMillis(), language, feed)))
            dev.spooteer.data.local.replaceFile(tmp, f)
        }
    }

    companion object {
        private const val CACHE_MS = 30 * 60_000L
        /** A copy from disk older than this is rebuilt (your taste may have moved on). */
        private const val STALE_MS = 3 * 60 * 60_000L

        /** a1, b1, c1, a2, b2, ...: every source gets a turn near the top. */
        fun <T> interleave(lists: List<List<T>>): List<T> {
            val out = ArrayList<T>()
            val max = lists.maxOfOrNull { it.size } ?: 0
            for (i in 0 until max) lists.forEach { l -> if (i < l.size) out += l[i] }
            return out
        }
    }
}
