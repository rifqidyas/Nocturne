package dev.spooteer.data.ytmusic

import dev.spooteer.data.curation.KnownSongs
import dev.spooteer.data.local.ArtistTaste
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/** Where recommendations come from: YouTube Music, or a stand-in in tests. */
interface SongSource {
    suspend fun collection(ref: CollectionRef): CollectionDetail
    suspend fun findArtist(track: Track, videoId: String?): CollectionRef?
    /** Songs that go with [seedVideoId] (its radio). */
    suspend fun similarSongs(seedVideoId: String, artist: String?, exclude: Set<String>, limit: Int = 25): List<Track>
}

/**
 * Home's "Untukmu" from your own listening, not YouTube Music's generic Home:
 * the artists and songs you play, like, save and download most pick what is shown. Signed in to
 * a Nocturne account that is what you did on all your devices. The choosing happens on this
 * device; YouTube Music is only asked for songs/albums related to single songs and artists.
 */
class Recommender(
    private val ytm: SongSource,
    private val state: () -> LocalState,
    /** The YouTube recording of a song, looked up when this device doesn't know it yet; null: none. */
    private val videoId: suspend (Track) -> String?,
    private val cacheFile: java.io.File?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    /** The same screen can ask from two places at once (Windows): one builds, the other gets its result. */
    private val lock = Mutex()
    @Volatile private var cached: Saved? = null

    /** [gist]: the taste it was made for. */
    @kotlinx.serialization.Serializable
    private data class Saved(val savedAt: Long, val language: String, val feed: HomeFeed, val gist: List<String> = emptyList())

    /** null = not enough listening yet (Home then shows YouTube Music's picks). */
    suspend fun forYou(language: String, fresh: Boolean = false): HomeFeed? = withContext(Dispatchers.IO) {
        lock.withLock {
            val now = clock()
            // Last copy from disk: Home appears at once on app start.
            val old = (cached ?: readDisk())?.takeIf { it.language == language && now - it.savedAt < KEEP_MS }
            cached = old
            val profile = Taste.profile(state(), now)
            if (!fresh && old != null && !old.isOutdated(profile, now)) return@withLock old.feed
            if (!profile.isUsable) return@withLock null
            // Other songs every few hours, and on every pull to refresh.
            val (feed, reached) = build(profile, Random(if (fresh) now else now / ROTATE_MS))
            // No connection: what was there is better than the little that can be made offline.
            if (!reached && old != null) return@withLock old.feed
            if (feed.sections.isEmpty()) return@withLock null
            if (reached) Saved(now, language, feed, profile.gist).let { cached = it; writeDisk(it) }
            feed
        }
    }

    /** What [forYou] gave is no longer right: your taste moved (or there was none yet), or it is hours old. */
    suspend fun outdated(language: String): Boolean = withContext(Dispatchers.Default) {
        val now = clock()
        val profile = Taste.profile(state(), now)
        profile.isUsable && cached.let { it == null || it.language != language || it.isOutdated(profile, now) }
    }

    private fun Saved.isOutdated(p: TasteProfile, now: Long) = now - savedAt > STALE_MS || Taste.moved(gist, p.gist)

    /** The feed, and whether YouTube Music answered at all. */
    private suspend fun build(p: TasteProfile, random: Random): Pair<HomeFeed, Boolean> = coroutineScope {
        val gone = state().unavailable
        fun usable(list: List<Track>) = list.filter { it.id !in gone }
        val topArtists = p.artists.take(6)
        // Artist pages (photo, albums, similar artists), in parallel.
        val pages = topArtists.map { a ->
            async { withTimeoutOrNull(TIMEOUT_MS) { runCatching { artistPage(a) }.getOrNull() } }
        }
        // Mix from three of your most listened songs; a radio for two or three of your artists.
        // Everything is picked before the parallel part: [random] isn't made for several threads.
        val mixSeeds = pick(usable(p.songs).take(12), 3, random)
        // Other songs than the mix starts from: the same ones would give the same songs, and none twice.
        val latelySeeds = usable(p.lately).take(10).let { all -> pick(all.filter { it !in mixSeeds }.ifEmpty { all }, 3, random) }
        val artistSeeds = pick(topArtists, 3, random).map { a -> a to pick(usable(a.songs).take(6), 2, random) }
        val mix = async { radio(mixSeeds, p.known, limit = 24, perArtist = 3) }
        val lately = async { radio(latelySeeds, p.known, limit = 16, perArtist = 3) }
        val byArtist = artistSeeds.map { (a, seeds) -> async { a to radio(seeds, p.known, limit = 15) } }
        // One of your playlists, another one next time.
        val playlist = state().playlists.filter { it.tracks.size >= 5 }.let { if (it.isEmpty()) null else it[random.nextInt(it.size)] }
        val playlistSeeds = playlist?.let { usable(it.tracks).filterNot { t -> t.video }.shuffled(random).take(3) }.orEmpty()
        val likePlaylist = async { radio(playlistSeeds, p.known, limit = 16, perArtist = 3) }

        val pageResults = pages.awaitAll()
        val mixSongs = mix.await()
        val latelySongs = lately.await()
        val artistSongs = byArtist.awaitAll()
        val playlistSongs = likePlaylist.await()
        val reached = pageResults.any { it != null } || mixSongs.isNotEmpty() || artistSongs.any { it.second.isNotEmpty() }

        // A song shows up once on Home, whichever version of it.
        val shown = HashSet<String>()
        fun new(songs: List<Track>) = songs.filter { shown.add(KnownSongs.nameKey(it) ?: it.id) }
        val sections = ArrayList<HomeSection>()
        fun songs(title: String, list: List<Track>) { if (list.size >= 4) sections += HomeSection(title, emptyList(), tracks = list) }

        // Big cards at the top: albums and playlists by the artists you play most.
        val fromArtists = interleave(pageResults.map { d ->
            d?.related.orEmpty().filter { it.kind == CollectionType.ALBUM || it.kind == CollectionType.PLAYLIST }.take(4)
        }).distinctBy { it.id }.take(8)
        if (fromArtists.isNotEmpty()) sections += HomeSection(tr("Dari artis favoritmu", "From your favourite artists"), fromArtists)

        songs(tr("Mix untukmu", "Your mix"), new(mixSongs))
        songs(tr("Dari yang baru kamu dengar", "From what you played lately"), new(latelySongs))
        songs(tr("Putar lagi", "Play again"), p.playAgain.take(16))
        artistSongs.forEach { (a, list) -> songs(tr("Karena kamu suka ${a.name}", "Because you like ${a.name}"), new(list)) }
        if (playlist != null) songs(tr("Cocok dengan playlist ${playlist.name}", "Goes with your playlist ${playlist.name}"), new(playlistSongs))

        // Two names you play can lead to the same artist page: show it once.
        val artistRefs = topArtists.zip(pageResults).mapNotNull { (a, d) ->
            d?.ref?.copy(title = a.name, subtitle = tr("Artis", "Artist"))
        }.distinctBy { it.id }
        if (artistRefs.size >= 2) sections += HomeSection(tr("Artis favoritmu", "Your favourite artists"), artistRefs)
        songs(tr("Lama tidak kamu putar", "You haven't played in a while"), p.missed.take(16))

        // Artists like the ones you play, that you don't listen to yet.
        val mine = p.artists.mapTo(HashSet()) { it.name.lowercase() } + p.artists.mapNotNull { it.artistId }
        val similar = interleave(pageResults.map { d -> d?.related.orEmpty().filter { it.kind == CollectionType.ARTIST } })
            .distinctBy { it.id }
            .filter { it.title.lowercase() !in mine && it.id.removePrefix(YtmParser.PREFIX) !in mine }
            .take(10)
        if (similar.size >= 3) sections += HomeSection(tr("Mungkin kamu suka", "You might like"), similar)
        HomeFeed(sections, emptyList()) to reached
    }

    private suspend fun artistPage(a: ArtistTaste): CollectionDetail? {
        val ref = a.artistId?.let { CollectionRef(YtmParser.PREFIX + it, CollectionType.ARTIST.name, a.name, tr("Artis", "Artist")) }
            ?: a.songs.take(3).firstNotNullOfOrNull { t -> videoId(t)?.let { vid -> runCatching { ytm.findArtist(t, vid) }.getOrNull() } }
            ?: return null
        if (!ref.id.startsWith(YtmParser.PREFIX)) return null
        return ytm.collection(ref)
    }

    /**
     * Song radio from [seeds], interleaved, without the songs you already know (in any version)
     * and with at most [perArtist] songs by one artist.
     */
    private suspend fun radio(seeds: List<Track>, known: KnownSongs, limit: Int, perArtist: Int = Int.MAX_VALUE): List<Track> = coroutineScope {
        val lists = seeds.map { t ->
            async {
                withTimeoutOrNull(TIMEOUT_MS) {
                    val vid = videoId(t) ?: return@withTimeoutOrNull null
                    runCatching { ytm.similarSongs(vid, t.artists.firstOrNull(), exclude = emptySet(), limit = 25) }.getOrNull()
                }.orEmpty()
            }
        }.awaitAll()
        val count = HashMap<String, Int>()
        // Released songs (they have an album). A song that only exists as an upload leads to a radio
        // of other people's uploads: covers, mashups, lyric videos.
        val found = interleave(lists).filter { !it.video }
        val released = found.filter { it.album != null || it.albumId != null }
        val all = (if (released.size >= 4) released else found).distinctBy { KnownSongs.nameKey(it) ?: it.id }
        val (mine, new) = all.partition { it in known }
        // Mostly new songs; topped up with ones you know when the radio is short.
        (if (new.size >= limit / 2) new else new + mine)
            .filter { t -> count.merge(t.artists.firstOrNull().orEmpty().lowercase(), 1, Int::plus)!! <= perArtist }
            .take(limit)
    }

    private fun readDisk(): Saved? = runCatching {
        cacheFile?.takeIf { it.exists() }?.let { json.decodeFromString(Saved.serializer(), it.readText()) }
    }.getOrNull()

    private fun writeDisk(saved: Saved) {
        val f = cacheFile ?: return
        runCatching {
            val tmp = java.io.File(f.parentFile, f.name + ".tmp")
            tmp.writeText(json.encodeToString(Saved.serializer(), saved))
            dev.spooteer.data.local.replaceFile(tmp, f)
        }
    }

    companion object {
        private const val TIMEOUT_MS = 12_000L
        /** Older than this: made again (the old one stays in view meanwhile). */
        private const val STALE_MS = 3 * 60 * 60_000L
        /** Older than this: not even shown at app start. */
        private const val KEEP_MS = 12 * 60 * 60_000L
        private const val ROTATE_MS = 6 * 60 * 60_000L

        /** a1, b1, c1, a2, b2, ...: every source gets a turn near the top. */
        fun <T> interleave(lists: List<List<T>>): List<T> {
            val out = ArrayList<T>()
            val max = lists.maxOfOrNull { it.size } ?: 0
            for (i in 0 until max) lists.forEach { l -> if (i < l.size) out += l[i] }
            return out
        }

        /** [n] of [list] (best first), in that order: the first ones most of the time, the others now and then. */
        fun <T> pick(list: List<T>, n: Int, random: Random): List<T> {
            val left = list.indices.toMutableList()
            val out = ArrayList<Int>()
            while (out.size < n && left.isNotEmpty()) {
                val weights = left.map { 1.0 / (it + 2) }
                var x = random.nextDouble() * weights.sum()
                val at = weights.indexOfFirst { w -> x -= w; x < 0 }.takeIf { it >= 0 } ?: left.lastIndex
                out += left.removeAt(at)
            }
            return out.sorted().map(list::get)
        }
    }
}
