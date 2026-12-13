package dev.spooteer

import dev.spooteer.data.curation.KnownSongs
import dev.spooteer.data.curation.SongSuggestions
import dev.spooteer.data.curation.SuggestionCache
import dev.spooteer.data.model.Track
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** "Tambah lagu": which songs count as already there, and how suggestions load and refill. */
class SongSuggestionsTest {
    private fun yt(n: String, artist: String = "Artist $n", video: Boolean = false) =
        Track("yt:$n", "Song $n", listOf(artist), video = video)

    /** Fake YouTube Music radio: for seed "s", songs "s-1" … "s-<size>". */
    private fun radioOf(size: Int = 25, calls: MutableList<String> = mutableListOf()): suspend (Track) -> List<Track> = { seed ->
        calls += seed.id
        (1..size).map { yt("${seed.id.removePrefix("yt:")}-$it") }
    }

    // ---- What's already in the playlist -------------------------------------------------------

    @Test fun `songs already in the playlist are known by id, YouTube match and name`() {
        val spotify = Track("sp:abc", "Blinding Lights", listOf("The Weeknd"))
        val known = KnownSongs.of(listOf(spotify, yt("1")), matches = mapOf("sp:abc" to "VID123"))
        assertTrue(yt("1") in known)
        assertTrue(Track("yt:VID123", "whatever", listOf("x")) in known) // the YouTube recording it was matched to
        assertTrue(Track("yt:other", "Blinding Lights (Official Audio)", listOf("The Weeknd")) in known) // same song, another upload
        assertFalse(Track("yt:z", "Blinding Lights", listOf("Someone Else")) in known) // a cover by another artist
        assertFalse(yt("2") in known)
        assertTrue(known.hasExact(Track("yt:VID123", "x", listOf("y"))))
        assertFalse(known.hasExact(Track("yt:other", "Blinding Lights", listOf("The Weeknd")))) // ✓ only for this very recording
    }

    @Test fun `removing finds the Spotify song by its YouTube match`() {
        val tracks = listOf(yt("1"), Track("sp:abc", "A", listOf("B")))
        val matches = mapOf("sp:abc" to "VID")
        assertEquals(1, KnownSongs.indexIn(tracks, Track("yt:VID", "A", listOf("B")), matches))
        assertEquals(0, KnownSongs.indexIn(tracks, yt("1"), matches))
        assertEquals(-1, KnownSongs.indexIn(tracks, yt("9"), matches))
    }

    // ---- Seeds ----------------------------------------------------------------------------------

    @Test fun `seeds start with the last songs added, then others from the playlist`() {
        val playlist = (1..10).map { yt("$it") }
        val seeds = SongSuggestions.seedsFor(playlist, emptyList(), emptyList(), canSeed = { true }, random = Random(1))
        assertTrue(seeds.fromPlaylist)
        assertEquals(listOf("yt:10", "yt:9", "yt:8"), seeds.tracks.take(3).map { it.id })
        assertEquals(playlist.map { it.id }.toSet(), seeds.tracks.map { it.id }.toSet())
    }

    @Test fun `a short playlist is topped up with what you listen to, videos and unmatched songs skipped`() {
        val playlist = listOf(yt("1"), yt("v", video = true), Track("sp:x", "No match", listOf("A")))
        val seeds = SongSuggestions.seedsFor(playlist, history = listOf(yt("h1"), yt("1")), liked = listOf(yt("l1")),
            canSeed = { it.isYouTube })
        assertEquals(listOf("yt:1", "yt:h1", "yt:l1"), seeds.tracks.map { it.id })
        assertTrue(seeds.fromPlaylist)
    }

    @Test fun `an empty playlist takes its seeds from your listening`() {
        val seeds = SongSuggestions.seedsFor(emptyList(), listOf(yt("h")), listOf(yt("l")), canSeed = { true })
        assertFalse(seeds.fromPlaylist)
        assertEquals(listOf("yt:h", "yt:l"), seeds.tracks.map { it.id })
        assertTrue(SongSuggestions.seedsFor(emptyList(), emptyList(), emptyList(), canSeed = { true }).tracks.isEmpty())
    }

    @Test fun `seeds are capped`() {
        val seeds = SongSuggestions.seedsFor((1..200).map { yt("$it") }, emptyList(), emptyList(), canSeed = { true })
        assertEquals(SongSuggestions.MAX_SEEDS, seeds.tracks.size)
    }

    @Test fun `radios are mixed one by one without repeats`() {
        val mixed = SongSuggestions.interleave(listOf(listOf(yt("a"), yt("b")), listOf(yt("x"), yt("a"), yt("y"))))
        assertEquals(listOf("yt:a", "yt:x", "yt:b", "yt:y"), mixed.map { it.id })
    }

    // ---- Pages ----------------------------------------------------------------------------------

    @Test fun `first page has 25 new songs, none from the playlist, no videos, no repeats`() = runBlocking {
        val playlist = (1..6).map { yt("$it") }
        val radio: suspend (Track) -> List<Track> = { seed ->
            // Each radio also returns songs already in the playlist, a video and a repeat of another radio.
            listOf(yt("1"), yt("2"), yt("shared"), yt("vid-${seed.id}", video = true)) + (1..20).map { yt("${seed.id}-$it") }
        }
        val feed = SongSuggestions(playlist.reversed(), radio, known = { KnownSongs.of(playlist, emptyMap()) })
        val page = feed.loadMore()
        assertEquals(SongSuggestions.PAGE, page.size)
        assertTrue(page.none { it in KnownSongs.of(playlist, emptyMap()) })
        assertTrue(page.none { it.video })
        assertEquals(page.size, page.map { it.id }.distinct().size)
        assertEquals(1, page.count { it.id == "yt:shared" })
    }

    @Test fun `pages keep coming until 100 songs, then stop`() = runBlocking {
        val calls = mutableListOf<String>()
        val seeds = (1..15).map { yt("s$it") }
        val feed = SongSuggestions(seeds, radioOf(25, calls), known = { KnownSongs.EMPTY })
        val sizes = mutableListOf<Int>()
        repeat(6) { sizes += feed.loadMore().size }
        assertEquals(listOf(25, 50, 75, 100, 100, 100), sizes)
        assertFalse(feed.canLoadMore)
        assertEquals(feed.shown.size, feed.shown.map { it.id }.distinct().size)
        // Only as many radios as needed: 3 at a time, 75 songs from the first 3 seeds, then 3 more.
        assertEquals(6, calls.size)
    }

    @Test fun `with few suggestions the list ends instead of loading forever`() = runBlocking {
        val feed = SongSuggestions(listOf(yt("a"), yt("b")), radioOf(4), known = { KnownSongs.EMPTY })
        assertEquals(8, feed.loadMore().size)
        assertFalse(feed.canLoadMore)
        assertEquals(8, feed.loadMore().size)
    }

    @Test fun `songs added meanwhile are left out of later pages`() = runBlocking {
        val playlist = mutableListOf<Track>()
        val seeds = (1..6).map { yt("s$it") }
        // One long radio per seed: the second page comes from the pool already fetched.
        val feed = SongSuggestions(seeds, radioOf(40), known = { KnownSongs.of(playlist, emptyMap()) })
        feed.loadMore()
        // Songs that would be on the next page get added by hand (e.g. from search).
        val next = SongSuggestions.interleave(seeds.take(3).map { s -> (1..40).map { yt("${s.id.removePrefix("yt:")}-$it") } }).drop(25).take(5)
        playlist += next
        val page2 = feed.loadMore().drop(25)
        assertTrue(page2.none { it in next })
    }

    @Test fun `with no connection it fails and shows nothing`() = runBlocking {
        val feed = SongSuggestions(listOf(yt("a"), yt("b")), radio = { error("offline") }, known = { KnownSongs.EMPTY })
        assertTrue(feed.loadMore().isEmpty())
        assertTrue(feed.failed)
        assertTrue(feed.started)
    }

    @Test fun `one radio failing doesn't stop the others`() = runBlocking {
        val feed = SongSuggestions(listOf(yt("bad"), yt("good")), radio = { s -> if (s.id == "yt:bad") error("x") else radioOf(10)(s) },
            known = { KnownSongs.EMPTY })
        assertEquals(10, feed.loadMore().size)
        assertFalse(feed.failed)
    }

    // ---- Refill after adding --------------------------------------------------------------------

    @Test fun `adding a song puts 3 new suggestions right under it`() = runBlocking {
        val playlist = mutableListOf<Track>()
        val feed = SongSuggestions(listOf(yt("s")), radioOf(30), known = { KnownSongs.of(playlist, emptyMap()) })
        val first = feed.loadMore()
        val picked = first[4]
        playlist += picked
        val after = feed.afterAdd(picked)
        assertEquals(first.size + 3, after.size)
        assertEquals(picked.id, after[4].id) // the added song stays (ticked)
        val refill = after.subList(5, 8)
        assertTrue(refill.all { it.id.startsWith("yt:${picked.id.removePrefix("yt:")}-") })
        assertTrue(refill.none { r -> first.any { it.id == r.id } })
        assertEquals(after.size, after.map { it.id }.distinct().size)
    }

    @Test fun `refill skips songs already shown or in the playlist`() = runBlocking {
        val playlist = mutableListOf(yt("in-playlist"))
        val shownSong = yt("x")
        val radio: suspend (Track) -> List<Track> = { seed ->
            if (seed.id == "yt:seed") listOf(shownSong, yt("y"))
            else listOf(shownSong, yt("in-playlist"), seed, yt("new1"), yt("new2"), yt("new3"), yt("new4"))
        }
        val feed = SongSuggestions(listOf(yt("seed")), radio, known = { KnownSongs.of(playlist, emptyMap()) })
        feed.loadMore()
        playlist += yt("y")
        val after = feed.afterAdd(yt("y"))
        assertEquals(listOf("yt:x", "yt:y", "yt:new1", "yt:new2", "yt:new3"), after.map { it.id })
    }

    @Test fun `refill with no connection leaves the list as it was`() = runBlocking {
        var online = true
        val feed = SongSuggestions(listOf(yt("s")), radio = { s -> if (online) radioOf(10)(s) else error("offline") }, known = { KnownSongs.EMPTY })
        val before = feed.loadMore()
        online = false
        assertEquals(before, feed.afterAdd(before[0]))
    }

    @Test fun `random runs never show a song twice or one from the playlist`() = runBlocking {
        val rnd = Random(7)
        repeat(200) {
            val pool = (1..60).map { yt("p$it", artist = "A${it % 7}") }
            val playlist = pool.shuffled(rnd).take(rnd.nextInt(0, 12)).toMutableList()
            val radio: suspend (Track) -> List<Track> = { _ -> if (rnd.nextInt(10) == 0) error("flaky") else pool.shuffled(rnd).take(rnd.nextInt(0, 30)) }
            val seeds = SongSuggestions.seedsFor(playlist, pool.take(5), emptyList(), canSeed = { true }, random = rnd)
            val feed = SongSuggestions(seeds.tracks, radio, known = { KnownSongs.of(playlist, emptyMap()) })
            repeat(rnd.nextInt(1, 6)) {
                val shown = feed.loadMore()
                if (shown.isNotEmpty() && rnd.nextBoolean()) {
                    val pick = shown[rnd.nextInt(shown.size)]
                    if (playlist.none { it.id == pick.id }) { playlist += pick; feed.afterAdd(pick) }
                }
            }
            val shown = feed.shown
            assertEquals(shown.size, shown.map { it.id }.distinct().size)
            assertTrue(shown.size <= SongSuggestions.MAX + SongSuggestions.REFILL * 5)
            val namesShown = shown.mapNotNull { KnownSongs.nameKey(it) }
            assertEquals(namesShown.size, namesShown.distinct().size)
        }
    }

    // ---- Cache ----------------------------------------------------------------------------------

    @Test fun `suggestions are kept 5 minutes per playlist`() {
        var now = 0L
        val cache = SuggestionCache { now }
        fun make() = SongSuggestions(emptyList(), radio = { emptyList() }, known = { KnownSongs.EMPTY }) to true
        val a = cache.get("p1") { make() }.first
        now = SuggestionCache.TTL_MS - 1
        assertSame(a, cache.get("p1") { make() }.first)
        assertNotSame(a, cache.get("p2") { make() }.first)
        now = SuggestionCache.TTL_MS * 2 + 1
        val b = cache.get("p1") { make() }.first
        assertNotSame(a, b)
        cache.drop("p1")
        assertNotSame(b, cache.get("p1") { make() }.first)
    }
}
