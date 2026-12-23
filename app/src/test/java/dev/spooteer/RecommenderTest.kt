package dev.spooteer

import dev.spooteer.data.account.SyncActivity
import dev.spooteer.data.account.SyncLibrary
import dev.spooteer.data.local.HistoryEntry
import dev.spooteer.data.local.LocalState
import dev.spooteer.data.local.PlayStat
import dev.spooteer.data.local.Taste
import dev.spooteer.data.model.CollectionDetail
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import dev.spooteer.data.ytmusic.Recommender
import dev.spooteer.data.ytmusic.SongSource
import dev.spooteer.i18n.tr
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Collections
import kotlin.random.Random

/** "Untukmu" with a stand-in for YouTube Music: a radio of song X holds "X mix 0", "X mix 1" … */
class RecommenderTest {
    private val hour = 60 * 60_000L
    private val day = 24 * hour
    private var now = 1_800_000_000_000L
    private var state = LocalState()
    private var online = true
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val lookedUp: MutableList<String> = Collections.synchronizedList(ArrayList())
    private var extra: List<Track> = emptyList()

    private val source = object : SongSource {
        override suspend fun collection(ref: CollectionRef): CollectionDetail {
            delay(5); if (!online) error("offline")
            return CollectionDetail(ref, "", emptyList(), related = (0..2).map { CollectionRef("ytm:ALB${ref.title}$it", CollectionType.ALBUM.name, "${ref.title} album $it", "") })
        }
        override suspend fun findArtist(track: Track, videoId: String?) = CollectionRef("ytm:UC${track.artists[0]}", CollectionType.ARTIST.name, track.artists[0], "")
        override suspend fun similarSongs(seedVideoId: String, artist: String?, exclude: Set<String>, limit: Int): List<Track> {
            delay(5); asked += seedVideoId; if (!online) error("offline")
            return extra + (0 until limit).map { Track("yt:$seedVideoId-$it", "$seedVideoId mix $it", listOf("New $seedVideoId ${it % 8}")) }
        }
    }

    private fun recommender(file: File? = null) = Recommender(
        source, { state },
        videoId = { t -> if (t.isYouTube) t.sourceId else state.matches[t.id] ?: run { lookedUp += t.id; "yt-of-" + t.id.removePrefix("sp:") } },
        cacheFile = file, clock = { now },
    )

    private fun yt(id: String, artist: String, title: String = "Song $id") = Track("yt:$id", title, listOf(artist))
    private fun sp(id: String, artist: String, title: String = "Song $id") = Track("sp:$id", title, listOf(artist))
    private fun plays(vararg p: Pair<Track, Int>, at: Long = now) = p.associate { (t, n) -> t.id to PlayStat(t, n, at) }
    private val laptop get() = LocalState(plays = plays(yt("1", "Tulus") to 5, yt("2", "Tulus") to 4, yt("3", "Nadin") to 3, yt("4", "Hindia") to 2))
    private fun titles(f: dev.spooteer.data.model.HomeFeed?) = f!!.sections.map { it.title }
    private fun songs(f: dev.spooteer.data.model.HomeFeed?) = f!!.sections.flatMap { it.tracks }

    @Test fun whatThePhonePlayedReachesTheLaptop() = runBlocking {
        // The phone plays Spotify songs the laptop never saw; both are signed in to one account.
        val phonePlays = plays(sp("a", "Feast") to 9, sp("b", "Feast") to 8, sp("c", "Barasuara") to 7, sp("d", "Barasuara") to 6, sp("e", "Reality Club") to 6, sp("f", "Reality Club") to 5)
        val onPhone = SyncActivity.record(SyncLibrary(), phonePlays.values.map { HistoryEntry(it.track, now - hour) }, phonePlays, now, "phone", joining = true).library
        val rec = recommender()
        assertNull("nothing played here yet", rec.forYou("id"))
        assertFalse(rec.outdated("id"))

        state = state.copy(plays = SyncActivity.plays(onPhone, now), playHistory = SyncActivity.history(onPhone, now))
        assertTrue("Home makes it as soon as the account's data is in", rec.outdated("id"))
        val feed = rec.forYou("id")
        val want = listOf(tr("Mix untukmu", "Your mix"), tr("Dari yang baru kamu dengar", "From what you played lately"), tr("Putar lagi", "Play again"))
        assertTrue(titles(feed).toString(), titles(feed).containsAll(want))
        assertTrue("Spotify songs are looked up to start a radio", lookedUp.isNotEmpty() && asked.all { it.startsWith("yt-of-") })
        assertEquals("the phone's songs count as recently played here", phonePlays.keys, Taste.recentSongs(state).map { it.id }.toSet())
    }

    /** With only a few songs, the mix and "played lately" must not start from the same ones: the second would be empty. */
    @Test fun aFewSongsAlwaysGiveBothMixes() = runBlocking {
        val both = listOf(tr("Mix untukmu", "Your mix"), tr("Dari yang baru kamu dengar", "From what you played lately"))
        val without = (1..60).count {
            now += 6 * hour
            val played = plays(sp("a", "Feast") to 9, sp("b", "Feast") to 8, sp("c", "Barasuara") to 7, sp("d", "Barasuara") to 6, sp("e", "Reality Club") to 6, sp("f", "Reality Club") to 5)
            state = LocalState(plays = played, playHistory = played.values.map { HistoryEntry(it.track, now - hour) })
            !titles(recommender().forYou("id")).containsAll(both)
        }
        assertEquals("times one was missing", 0, without)
    }

    @Test fun songsYouHaveAreNotRecommendedInAnotherVersion() = runBlocking {
        state = laptop.copy(playlists = listOf(LocalPlaylist("p", "Santai", "Spotify", (1..6).map { sp("s$it", "Sheila On 7", "Lagu $it (Remastered)") })))
        extra = listOf(Track("yt:other", "Lagu 3", listOf("Sheila On 7")), yt("1", "Tulus"))
        val found = songs(recommender().forYou("id")).map { it.id }
        assertFalse("yt:other" in found)
    }

    @Test fun oneSongInTwoVersionsCountsOnce() {
        val p = Taste.profile(LocalState(plays = plays(sp("x", "Tulus", "Gajah") to 3, yt("y", "Tulus", "Gajah") to 3, yt("2", "Nadin") to 5)), now)
        assertEquals(listOf("Gajah", "Song 2"), p.songs.map { it.title })
        assertEquals("the version that can start a radio", "yt:y", p.songs[0].id)
        assertEquals(2, p.playAgain.size)
    }

    @Test fun aFewPlaysDontReshuffleHomeButANewTasteDoes() = runBlocking {
        state = laptop
        val rec = recommender()
        val first = rec.forYou("id")
        state = state.copy(plays = state.plays + plays(yt("5", "Tulus") to 1))
        assertFalse(rec.outdated("id"))
        assertEquals(first, rec.forYou("id"))
        state = state.copy(plays = state.plays + plays(*(10..25).map { yt("$it", "Artist $it") to 20 }.toTypedArray()))
        assertTrue(rec.outdated("id"))
        assertNotEquals(first, rec.forYou("id"))
        assertFalse(rec.outdated("id"))
        now += 4 * hour
        assertTrue("hours old", rec.outdated("id"))
    }

    @Test fun pullToRefreshBringsOtherSongs() = runBlocking {
        state = laptop.copy(plays = laptop.plays + plays(*(10..30).map { yt("$it", "Artist $it") to 3 }.toTypedArray()))
        val rec = recommender()
        val seen = (1..6).map { now += 60_000; songs(rec.forYou("id", fresh = true)).map { it.id }.toSet() }
        assertTrue("always the same songs", seen.toSet().size >= 4)
    }

    @Test fun offlineKeepsWhatWasThere() = runBlocking {
        state = laptop
        val dir = File.createTempFile("rec", "").let { it.delete(); it.mkdirs(); it }
        val file = File(dir, "for_you.json")
        val first = recommender(file).forYou("id")
        online = false; now += 5 * hour
        assertEquals("app started without a connection", first, recommender(file).forYou("id"))
        assertEquals(first, recommender(file).forYou("id", fresh = true))
        assertNull("another language", recommender(file).forYou("en")?.sections?.firstOrNull { it.items.isNotEmpty() })
        // A file from before 2.0.0 (no taste in it) is still shown offline.
        file.writeText(file.readText().replace(Regex(",\"gist\":\\[[^]]*]"), ""))
        assertEquals(first, recommender(file).forYou("id"))
        online = true
        assertNotNull(recommender(file).forYou("id"))
        dir.deleteRecursively(); Unit
    }

    @Test fun twoPlacesAskingBuildItOnce() = runBlocking {
        state = laptop
        val rec = recommender()
        val both = listOf(async { rec.forYou("id") }, async { rec.forYou("id") }).awaitAll()
        assertEquals(both[0], both[1])
        val once = asked.size
        recommender().forYou("id")
        assertEquals("built twice", once * 2, asked.size)
    }

    @Test fun noSongTwiceAndNotTooMuchOfOneArtist() = runBlocking {
        state = laptop.copy(playHistory = listOf(HistoryEntry(yt("1", "Tulus"), now - hour), HistoryEntry(yt("3", "Nadin"), now - 2 * hour)))
        extra = (1..12).map { Track("yt:pop$it", "Pop $it", listOf("Everywhere")) }
        val feed = recommender().forYou("id")!!
        val radios = feed.sections.filter { s -> s.tracks.any { it.id.contains("-") } }
        val all = radios.flatMap { it.tracks }.map { it.id }
        assertEquals(all.size, all.toSet().size)
        assertTrue(radios[0].tracks.count { it.artists[0] == "Everywhere" } <= 3)
    }

    @Test fun releasedSongsComeBeforeUploads() = runBlocking {
        state = laptop
        extra = (1..6).map { Track("yt:real$it", "Real $it", listOf("Band $it"), album = "Album") }
        assertTrue(songs(recommender().forYou("id")).filter { it.id !in state.plays }.all { it.album != null })
    }

    @Test fun oldFavouritesComeBack() {
        val old = plays(*(1..5).map { yt("o$it", "Lama") to 10 + it }.toTypedArray(), at = now - 40 * day)
        val p = Taste.profile(LocalState(plays = old + laptop.plays), now)
        assertEquals(listOf("yt:o5", "yt:o4", "yt:o3", "yt:o2", "yt:o1"), p.missed.map { it.id })
    }

    @Test fun pickKeepsTheOrderAndNeverRepeats() {
        val r = Random(1)
        repeat(200) {
            val p = Recommender.pick((1..12).toList(), 3, r)
            assertEquals(3, p.toSet().size); assertEquals(p.sorted(), p)
        }
        assertEquals(listOf(1, 2), Recommender.pick(listOf(1, 2), 5, r))
        assertTrue(Recommender.pick(emptyList<Int>(), 3, r).isEmpty())
    }
}
