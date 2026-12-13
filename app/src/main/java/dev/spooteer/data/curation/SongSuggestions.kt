package dev.spooteer.data.curation

import dev.spooteer.data.model.Track
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

/**
 * The songs already in a playlist, for "Tambah lagu": a song counts as there by its id, by the
 * YouTube recording a Spotify import was matched to, or by the same title and main artist (so a
 * playlist imported from Spotify isn't offered its own songs again in their YouTube versions).
 */
class KnownSongs(private val ids: Set<String>, private val names: Set<String>) {
    operator fun contains(t: Track): Boolean = t.id in ids || nameKey(t) in names

    /** This very recording is in the playlist (its id, or the YouTube match of a Spotify song): the row shows ✓. */
    fun hasExact(t: Track): Boolean = t.id in ids

    companion object {
        /** Where [t] is in [tracks] (by id, or as the YouTube match of a Spotify song); -1 if not there. */
        fun indexIn(tracks: List<Track>, t: Track, matches: Map<String, String>): Int =
            tracks.indexOfFirst { it.id == t.id }.takeIf { it >= 0 }
                ?: tracks.indexOfFirst { m -> matches[m.id]?.let { Track.YT + it } == t.id }


        val EMPTY = KnownSongs(emptySet(), emptySet())

        fun of(tracks: List<Track>, matches: Map<String, String>): KnownSongs {
            val ids = HashSet<String>(tracks.size * 2)
            val names = HashSet<String>(tracks.size)
            for (t in tracks) {
                ids += t.id
                matches[t.id]?.let { ids += Track.YT + it }
                nameKey(t)?.let { names += it }
            }
            return KnownSongs(ids, names)
        }

        /** "title|main artist", lower case, without "(…)"/"[…]" and punctuation; null when too short to compare. */
        fun nameKey(t: Track): String? {
            val title = simplify(t.title.replace(BRACKETS, " ").substringBefore(" - "))
            val artist = simplify(t.artists.firstOrNull().orEmpty())
            if (title.length < 2 || artist.isEmpty()) return null
            return "$title|$artist"
        }

        private val BRACKETS = Regex("""[(\[][^)\]]*[)\]]""")
        private fun simplify(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    }
}

/**
 * "Disarankan" in the "Tambah lagu" panel, like Spotify's Add panel: songs from YouTube Music's
 * radio of songs in the playlist, mixed together, without songs already in it. It is shown 25 at a
 * time (up to [MAX]); adding a song puts 3 new suggestions from that song's radio right under it,
 * so the list never runs dry and follows what you pick.
 *
 * [radio] may throw (offline); [known] is read on every fetch, so songs added meanwhile are left out.
 */
class SongSuggestions(
    private val seeds: List<Track>,
    private val radio: suspend (Track) -> List<Track>,
    private val known: () -> KnownSongs,
) {
    private val mutex = Mutex()
    private val list = ArrayList<Track>()
    private val shownIds = HashSet<String>()
    private val shownNames = HashSet<String>()
    private val pool = ArrayDeque<Track>()
    private var nextSeed = 0

    /** The suggestions shown, in order (songs you added stay, ticked). */
    @Volatile var shown: List<Track> = emptyList(); private set
    /** The last fetch reached nobody (e.g. offline) and found nothing. */
    @Volatile var failed: Boolean = false; private set
    /** At least one page was asked for. */
    @Volatile var started: Boolean = false; private set

    val canLoadMore: Boolean get() = list.size < MAX && (pool.isNotEmpty() || nextSeed < seeds.size)

    /** Next page of up to [PAGE] songs (the first page on the first call). */
    suspend fun loadMore(): List<Track> = mutex.withLock {
        started = true
        if (list.size >= MAX) return@withLock shown
        val want = minOf(PAGE, MAX - list.size)
        var errors = 0
        var asked = 0
        val page = ArrayList<Track>()
        while (page.size < want) {
            takeFresh(pool, want - page.size).let { page += it; it.forEach(::markShown) }
            if (page.size >= want || nextSeed >= seeds.size) break
            // A few radios at a time: enough for a page without asking for every song in the playlist.
            val batch = seeds.subList(nextSeed, minOf(seeds.size, nextSeed + SEEDS_PER_FETCH))
            nextSeed += batch.size
            val lists = coroutineScope {
                batch.map { seed -> async { runCatching { radio(seed) } } }.awaitAll()
            }
            asked += lists.size
            errors += lists.count { it.isFailure }
            interleave(lists.map { it.getOrDefault(emptyList()) }).forEach { pool.addLast(it) }
        }
        list += page
        failed = page.isEmpty() && asked > 0 && errors == asked && list.isEmpty()
        shown = list.toList()
        shown
    }

    /**
     * [added] was just added: up to [REFILL] new suggestions from its radio go right under it
     * (Spotify does the same). Nothing changes when the radio can't be reached.
     */
    suspend fun afterAdd(added: Track): List<Track> = mutex.withLock {
        val more = runCatching { radio(added) }.getOrDefault(emptyList())
        val fresh = takeFresh(ArrayDeque(more), REFILL, skip = added)
        if (fresh.isNotEmpty()) {
            fresh.forEach(::markShown)
            val at = list.indexOfFirst { it.id == added.id }
            if (at >= 0) list.addAll(at + 1, fresh) else list.addAll(0, fresh)
            shown = list.toList()
        }
        shown
    }

    private fun takeFresh(from: ArrayDeque<Track>, n: Int, skip: Track? = null): List<Track> {
        val have = known()
        val out = ArrayList<Track>()
        val names = HashSet<String>()
        while (out.size < n && from.isNotEmpty()) {
            val t = from.removeFirst()
            val name = KnownSongs.nameKey(t)
            val dup = t.video || t.id in shownIds || (name != null && (name in shownNames || name in names)) ||
                t in have || (skip != null && (t.id == skip.id || (name != null && name == KnownSongs.nameKey(skip))))
            if (dup) continue
            out += t
            name?.let { names += it }
        }
        return out
    }

    private fun markShown(t: Track) {
        shownIds += t.id
        KnownSongs.nameKey(t)?.let { shownNames += it }
    }

    companion object {
        const val PAGE = 25
        const val MAX = 100
        const val REFILL = 3
        const val SEEDS_PER_FETCH = 3
        const val MAX_SEEDS = 15

        /**
         * Songs whose radio feeds the suggestions: the last 3 added to the playlist first (what you're
         * building it toward), then others from it at random. A short or empty playlist is topped up
         * with what you played lately and your Liked songs. Only songs with a YouTube recording
         * ([canSeed]) can have a radio.
         */
        fun seedsFor(
            playlist: List<Track>,
            history: List<Track>,
            liked: List<Track>,
            canSeed: (Track) -> Boolean,
            random: Random = Random.Default,
        ): Seeds {
            val usable = playlist.filter { !it.video && canSeed(it) }.distinctBy { it.id }
            val latest = usable.takeLast(3).reversed()
            val fromPlaylist = latest + (usable - latest.toSet()).shuffled(random)
            val extra = if (fromPlaylist.size >= 5) emptyList()
            else (history + liked).filter { !it.video && canSeed(it) }.distinctBy { it.id }.filter { e -> fromPlaylist.none { it.id == e.id } }
            return Seeds((fromPlaylist + extra).take(MAX_SEEDS), fromPlaylist.isNotEmpty())
        }

        /** Round robin: 1st of each list, then 2nd of each… without repeats. */
        fun interleave(lists: List<List<Track>>): List<Track> {
            val out = ArrayList<Track>()
            val seen = HashSet<String>()
            val longest = lists.maxOfOrNull { it.size } ?: 0
            for (i in 0 until longest) for (l in lists) l.getOrNull(i)?.let { if (seen.add(it.id)) out += it }
            return out
        }
    }

    /** [fromPlaylist]: the suggestions come from songs in the playlist (else from your listening). */
    data class Seeds(val tracks: List<Track>, val fromPlaylist: Boolean)
}

/**
 * Suggestions kept for 5 minutes per playlist (like Spotify), so closing and opening the panel
 * again doesn't ask YouTube Music again.
 */
class SuggestionCache(private val now: () -> Long = System::currentTimeMillis) {
    private data class Entry(val at: Long, val feed: SongSuggestions, val fromPlaylist: Boolean)
    private val map = HashMap<String, Entry>()

    @Synchronized
    fun get(playlistId: String, create: () -> Pair<SongSuggestions, Boolean>): Pair<SongSuggestions, Boolean> {
        val t = now()
        map.entries.removeAll { t - it.value.at > TTL_MS }
        map[playlistId]?.let { return it.feed to it.fromPlaylist }
        val (feed, fromPlaylist) = create()
        map[playlistId] = Entry(t, feed, fromPlaylist)
        return feed to fromPlaylist
    }

    @Synchronized
    fun drop(playlistId: String) { map.remove(playlistId) }

    companion object {
        const val TTL_MS = 5 * 60_000L
    }
}
