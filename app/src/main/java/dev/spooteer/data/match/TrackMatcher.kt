package dev.spooteer.data.match

import dev.spooteer.i18n.tr
import dev.spooteer.data.log.LogArea
import dev.spooteer.data.log.logName
import dev.spooteer.data.log.AppLog
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.model.Track
import dev.spooteer.data.source.Trouble
import dev.spooteer.data.ytmusic.SearchFilter
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Finds the YouTube Music recording of a Spotify song, strictly.
 *
 * Like Echo, it searches YouTube Music, but it only accepts a result that is
 * the same recording: the same title (ignoring "(From …)" and similar), the same
 * artist, and the same length to within a few seconds. A song that YouTube Music
 * doesn't have is marked "not on YouTube Music" instead of being replaced by
 * whatever came up first (the old behaviour played e.g. "Fly Me to the Moon"
 * for "Legacy (DMC5 Main Theme)").
 */
class TrackMatcher(
    /** YouTube Music search, one category (first page). */
    private val search: suspend (query: String, filter: SearchFilter) -> List<Track>,
    private val store: LocalStore,
    /** A YouTube recording by its video id, to check an earlier match that the search doesn't show today. */
    private val lookup: suspend (videoId: String) -> Track? = { null },
) {
    data class Progress(val done: Int, val total: Int, val found: Int, val missing: Int) {
        val running get() = done < total
    }

    private val _progress = MutableStateFlow<Map<String, Progress>>(emptyMap())
    /** Per local playlist id: how far matching has got. */
    val progress: StateFlow<Map<String, Progress>> = _progress.asStateFlow()
    private val runningPlaylists = ConcurrentHashMap.newKeySet<String>()

    /**
     * The best accepted recording, or null when YouTube Music doesn't have it.
     * Network errors are thrown (so a bad signal never marks a song as missing).
     */
    suspend fun findBest(t: Track): MatchScoring.Scored? {
        val query = MatchScoring.query(t)
        // The bracketed part can be what identifies the song ("Main Theme (From "Harvest Moon")").
        val full = "${t.title} ${t.artists.firstOrNull().orEmpty()}".trim()
        val searches = listOfNotNull(
            // ISRC (official Spotify import) is the exact recording when YouTube Music knows it.
            t.isrc?.let { it to SearchFilter.SONGS },
            query to SearchFilter.SONGS,
            if (full != query) full to SearchFilter.SONGS else null,
            // Not released on YouTube Music: an upload of the same audio on YouTube (game/anime OSTs).
            query to SearchFilter.VIDEOS,
            if (full != query) full to SearchFilter.VIDEOS else null,
        )
        // Stops at the artist's own release. Anything less certain has to beat what the other searches find.
        var best: MatchScoring.Scored? = null
        for ((q, filter) in searches) {
            val found = MatchScoring.best(t, search(q, filter)) ?: continue
            if (found.sure) return found
            // (A fan's upload never replaces a release, however well it scores.)
            if (best == null || found.rank > best.rank || (found.rank == best.rank && found.score > best.score)) best = found
        }
        return best
    }

    /** Everything worth choosing from, best first (for "Pilih sumber audio"). */
    suspend fun candidates(t: Track): List<MatchScoring.Scored> = coroutineScope {
        val q = MatchScoring.query(t)
        val songs = async { runCatching { search(q, SearchFilter.SONGS) }.getOrDefault(emptyList()) }
        val videos = async { runCatching { search(q, SearchFilter.VIDEOS) }.getOrDefault(emptyList()) }
        (MatchScoring.scoreAll(t, songs.await()) + MatchScoring.scoreAll(t, videos.await()))
            .distinctBy { it.candidate.id }
            .sortedWith(compareByDescending<MatchScoring.Scored> { it.accepted }.thenByDescending { it.score })
            .take(15)
    }

    /** Matches one song and remembers the result. Returns the YouTube video id, or null if missing. */
    suspend fun match(t: Track): String? {
        val best = findBest(t) ?: earlier(t)
        if (best == null) {
            store.markUnavailable(t.id)
            AppLog.warn(LogArea.IMPORT, tr("Tidak ditemukan di YouTube Music: ", "Not found on YouTube Music: ") + t.logName)
            return null
        }
        val videoId = best.candidate.id.removePrefix(Track.YT)
        store.setVerifiedMatch(t.id, videoId)
        return videoId
    }

    /** YouTube Music's results change from day to day: a match made before still counts if it passes today's rules. */
    private suspend fun earlier(t: Track): MatchScoring.Scored? {
        val id = store.state.value.matches[t.id] ?: return null
        val found = runCatching { lookup(id) }.getOrElse { if (Trouble.of(it).passes) throw it else null }
        return found?.let { MatchScoring.score(t, it, 0) }?.takeIf { it.accepted }
    }

    /** Your own choice from the candidate list (kept even when the rules change). */
    fun choose(t: Track, candidate: Track) = store.setVerifiedMatch(t.id, candidate.id.removePrefix(Track.YT), manual = true)

    companion object {
        /**
         * Bump when the matching rules change.
         * 2: same artist required unless names are in different scripts (rejects covers).
         * 3: never a karaoke, cover or sped-up version, whatever its length; artists that can be
         *    compared are, also when the title is in another script; the artist's own release with
         *    a slightly other length rather than nothing.
         * 4: same rules; songs wrongly marked missing on a bad connection are looked for again.
         */
        const val RULES_VERSION = 4
    }

    /**
     * Matches every song of an imported playlist right after import, 3 at a time,
     * so playback is accurate (and starts faster). Songs already matched by this
     * matcher or chosen by you are kept; old matches from the previous matcher are
     * checked again.
     */
    suspend fun matchPlaylist(playlistId: String) {
        if (!runningPlaylists.add(playlistId)) return
        try {
            val tracks = store.state.value.playlists.firstOrNull { it.id == playlistId }?.tracks.orEmpty()
                .filterNot { it.isYouTube }
            val s0 = store.state.value
            val todo = tracks.filter { it.id !in s0.verifiedMatches && it.id !in s0.unavailable }
            var found = tracks.count { it.id in s0.verifiedMatches }
            var missing = tracks.count { it.id in s0.unavailable }
            var done = tracks.size - todo.size
            fun publish() = _progress.update { it + (playlistId to Progress(done, tracks.size, found, missing)) }
            publish()
            val gate = Semaphore(3)
            coroutineScope {
                todo.map { t ->
                    async {
                        gate.withPermit {
                            val r = runCatching { match(t) }
                            synchronized(this@TrackMatcher) {
                                done++
                                r.onSuccess { if (it != null) found++ else missing++ }
                                publish()
                            }
                        }
                    }
                }.awaitAll()
            }
        } finally {
            runningPlaylists.remove(playlistId)
        }
    }
}

/** Pure scoring, unit-tested against recorded YouTube Music searches. */
object MatchScoring {
    data class Scored(
        val candidate: Track,
        val score: Double,
        val accepted: Boolean,
        /** Seconds; null when a length is unknown. */
        val durationDiff: Int?,
        val artistMatch: Boolean,
        val titleCoverage: Double,
        /** The artist's own release of this very recording: no need to look further. */
        val sure: Boolean = false,
        /** Who published it: 2 = the artist, 1 = a release whose artist is written in another script, 0 = an upload. */
        val rank: Int = 0,
    )

    /** Words that mean a different recording when only one side has them. */
    private val VERSION_WORDS = setOf(
        "remix", "live", "cover", "acoustic", "instrumental", "karaoke", "slowed", "sped", "nightcore", "8d",
        "reverb", "extended", "orchestral", "piano", "lofi", "edit", "mix", "version", "ver", "demo", "inst",
    )

    /** Someone else's take on the song, or the song changed: never what you imported, even at the same length. */
    private val OTHER_WORDS = setOf(
        "karaoke", "cover", "covers", "covered", "instrumental", "inst", "nightcore", "slowed", "sped", "8d", "3d", "reverb", "lofi", "mashup", "tribute",
    )
    private val OTHER_PHRASES = listOf(
        "カラオケ", "歌ってみた", "弾いてみた", "叩いてみた", "演奏してみた", "踊ってみた", "オルゴール", "オフボーカル", "off vocal",
        "原曲歌手", "guide melody", "originally performed", "in the style of", "made famous by", "노래방", "伴奏",
    )

    private val BRACKETED = Regex("""[(\[【<＜ᐸ「『（][^)\]】>＞ᐳ」』）]*[)\]】>＞ᐳ」』）]""")

    /** Search text: title without bracketed extras, plus the first artist. */
    fun query(t: Track): String = (core(t.title) + " " + t.artists.firstOrNull().orEmpty()).trim()

    fun core(title: String): String = BRACKETED.replace(title, " ").replace(Regex("\\s+"), " ").trim().ifEmpty { title }

    fun normalize(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase()
        .replace('’', '\'').replace("'", "")

    /** Words; CJK text has no spaces, so each Han/Kana/Hangul character counts as a word. */
    fun tokens(s: String): List<String> {
        val out = ArrayList<String>()
        val word = StringBuilder()
        fun flush() { if (word.isNotEmpty()) { out += word.toString(); word.clear() } }
        for (ch in normalize(s)) {
            when {
                isCjk(ch) -> { flush(); out += ch.toString() }
                ch.isLetterOrDigit() -> word.append(ch)
                else -> flush()
            }
        }
        flush()
        return out
    }

    private fun isCjk(ch: Char): Boolean {
        val b = Character.UnicodeBlock.of(ch)
        return b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS || b == Character.UnicodeBlock.HIRAGANA ||
            b == Character.UnicodeBlock.KATAKANA || b == Character.UnicodeBlock.HANGUL_SYLLABLES ||
            b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
    }

    private fun hasCjk(s: String) = s.any(::isCjk)

    private fun scriptsDiffer(t: Track, c: Track): Boolean =
        hasCjk(t.title) != hasCjk(c.title) || hasCjk(t.artistLine) != hasCjk(c.artistLine)

    private fun coverage(of: List<String>, inside: Set<String>): Double =
        if (of.isEmpty()) 0.0 else of.count { it in inside }.toDouble() / of.size

    private fun names(t: Track) = t.artists.map { normalize(it).replace(" ", "") }.filter { it.length >= 2 }

    private fun artistMatches(t: Track, c: Track): Boolean {
        val theirs = c.artists.map { normalize(it).replace(" ", "") }.filter { it.isNotEmpty() }
        return names(t).any { a -> theirs.any { b -> a == b || (a.length >= 4 && b.contains(a)) || (b.length >= 4 && a.contains(b)) } }
    }

    /** An upload on somebody's channel, "YOASOBI - 怪物": the artist is in the title. */
    private fun artistInTitle(t: Track, c: Track): Boolean {
        val title = normalize(c.title).replace(" ", "")
        return names(t).any { it.length >= 4 && title.contains(it) }
    }

    private fun isOther(t: Track, c: Track): Boolean {
        val mine = normalize(t.title); val theirs = normalize(c.title + " " + c.artistLine)
        val myWords = tokens(t.title).toSet()
        return tokens(c.title + " " + c.artistLine).any { it in OTHER_WORDS && it !in myWords } ||
            OTHER_PHRASES.any { it in theirs && it !in mine }
    }

    fun score(t: Track, c: Track, rank: Int): Scored {
        val myCore = tokens(core(t.title))
        val myAll = tokens(t.title).toSet()
        val theirCore = tokens(core(c.title))
        val theirAll = tokens(c.title).toSet()
        val cov = coverage(myCore, theirAll)               // my title words found in theirs
        // Also the bracketed part: "Main Theme (From "Harvest Moon")" is not "Boss Theme (From "Mega Man VI")".
        val covFull = coverage(tokens(t.title), theirAll)
        val rev = coverage(theirCore, myAll)               // their extra words (other songs, other versions)
        val named = artistMatches(t, c)
        // On YouTube Music's own releases the artist field is right: a name in the title there is
        // "Originally performed by …".
        val artist = named || (c.video && artistInTitle(t, c))
        val diff = if (t.durationMs > 0 && c.durationMs > 0) (abs(t.durationMs - c.durationMs) / 1000).toInt() else null
        val versionClash = (theirAll.intersect(VERSION_WORDS) != myAll.intersect(VERSION_WORDS))

        // Same recording means the same length (YouTube rounds to whole seconds).
        val limit = if (c.video) 6 else 3
        val durationOk = diff == null || diff <= limit
        // A version word on one side only ("Remix", "-DW ORIGINS MIX-") is tolerated only for a top hit of the exact length.
        // The same goes for a release by an artist written in another script that starts with the whole name.
        val clashOk = !versionClash || (diff != null && diff <= 1 && (rank < 3 || (!c.video && hasCjk(t.artistLine) != hasCjk(c.artistLine) && theirCore.take(myCore.size) == myCore)))
        // The artist must be the same. Same title + same length by someone else is usually a cover
        // ("Bury The Light (From "Devil May Cry 5…")" by Vincent Moretto, 9:41, vs Casey Edwards, 9:40).
        // Only when the names are in different scripts (山田 玄紀 / Haruki Yamada) can't they be compared.
        val scripts = scriptsDiffer(t, c) && hasCjk(t.artistLine) != hasCjk(c.artistLine)
        // The title has an identifying extra part beyond the bare name, e.g. "(DMC5 Main Theme)".
        val specific = tokens(t.title).size > myCore.size
        // The single and the album can differ by a few seconds: the artist's own release under exactly
        // this name is still the song, and better than none.
        val otherPressing = named && !c.video && !versionClash && cov == 1.0 && covFull == 1.0 && rev == 1.0 && diff != null && diff in (limit + 1)..10
        val accepted = !isOther(t, c) && (otherPressing || durationOk && clashOk && (
            (artist && cov >= 0.5 && covFull >= 0.5 && diff != null) ||               // same artist, title and length
                // names not comparable: title & length (an upload must not have a title of its own around it)
                (scripts && cov >= 0.8 && covFull >= 0.5 && diff != null && diff <= 2 && (!c.video || rev >= 0.5)) ||
                // Titles/artists in different scripts can't be compared word by word, e.g. 英雄の証 for
                // "Proof of a Hero": then a top hit with the exact length is accepted.
                (scripts && !c.video && rank < 2 && diff != null && diff <= 1) ||
                // Soundtrack uploads: the uploader isn't the artist, but the video carries Spotify's
                // complete, specific title ("Legacy (DMC5 Main Theme)") and the same length.
                (c.video && !versionClash && specific && covFull >= 0.99 && diff != null && diff <= 2)
            ))
        val durPts = when {
            diff == null -> 0.0
            diff <= 1 -> 3.0
            diff <= 3 -> 2.0
            diff <= 6 -> 1.0
            otherPressing -> 0.0
            else -> -3.0
        }
        val score = 3 * cov + rev + (if (artist) 2.0 else 0.0) + durPts - (if (versionClash) 2.0 else 0.0) -
            (if (c.video) 0.5 else 0.0) - rank * 0.15
        // (An upload can be the right audio too, but only after the releases were looked through.)
        val sure = accepted && named && !c.video && !versionClash && cov == 1.0 && diff != null && diff <= 3
        return Scored(c, score - (if (artist && !named) 1.0 else 0.0), accepted, diff, artist, cov, sure, rank = if (named) 2 else if (!c.video) 1 else 0)
    }

    fun scoreAll(t: Track, results: List<Track>): List<Scored> = results.mapIndexed { i, c -> score(t, c, i) }

    /**
     * The search result to play for a song known only by [title] and [artist] ("Kenali musik"): by
     * that artist and no karaoke or cover, else the first. Titles may be romanized ("Gunjou" for
     * 群青), so among the artist's songs YouTube Music's order counts when no title fits.
     */
    fun pick(title: String, artist: String, results: List<Track>): Track? {
        val t = Track("", title, artist.split(" & ", ", ", " feat. ", " Feat. ", " x ").map { it.trim() }.filter { it.isNotEmpty() } + artist)
        val fine = results.filter { !isOther(t, it) }
        val theirs = fine.filter { artistMatches(t, it) }
        fun fits(c: Track) = coverage(tokens(core(title)), tokens(c.title).toSet()) >= 0.5
        val first = theirs.firstOrNull() ?: return fine.firstOrNull() ?: results.firstOrNull()
        // Its first song by the artist, unless that plainly has another name and one further down has this one.
        return if (fits(first) || hasCjk(first.title) != hasCjk(title)) first else theirs.firstOrNull(::fits) ?: first
    }

    fun best(t: Track, results: List<Track>): Scored? = scoreAll(t, results).filter { it.accepted }.maxByOrNull { it.score }
}
