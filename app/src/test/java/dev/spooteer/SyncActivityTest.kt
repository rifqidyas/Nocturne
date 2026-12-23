package dev.spooteer

import dev.spooteer.data.account.DayCount
import dev.spooteer.data.account.SyncActivity
import dev.spooteer.data.account.SyncDays
import dev.spooteer.data.account.SyncLibrary
import dev.spooteer.data.account.SyncMerge
import dev.spooteer.data.local.HistoryEntry
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.local.PlayStat
import dev.spooteer.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Play history and play counts ("Untukmu") synced between devices. */
class SyncActivityTest {
    private fun song(n: String, video: Boolean = false) = Track("yt:$n", "Song $n", listOf("Artist"), video = video)

    private class Device(val key: String) {
        var lib = SyncLibrary()
        var history = emptyList<HistoryEntry>()
        var plays = emptyMap<String, PlayStat>()
        var joined = false

        /** What LocalStore.addHistory does. */
        fun play(t: Track, at: Long, heard: Boolean = true) {
            val recent = history.firstOrNull()
            val repeat = recent != null && recent.track.id == t.id && at - recent.playedAt < 60_000
            if (!repeat) history = listOf(HistoryEntry(t, at, heard)) + history
            if (!repeat && !t.video) plays = LocalStore.countPlay(plays, t, at)
        }

        fun record(now: Long): Set<String> {
            val r = SyncActivity.record(lib, history, plays, now, key, joining = !joined)
            joined = true
            lib = r.library
            return r.changed
        }

        fun receive(other: SyncLibrary, now: Long) {
            lib = SyncMerge.library(lib, other)
            val mine = history
            history = SyncActivity.shownHistory(lib, mine, now)
            plays = SyncActivity.shownPlays(lib, mine, now)
        }

        fun count(n: String) = plays["yt:$n"]?.count ?: 0
    }

    private fun sync(a: Device, b: Device, now: Long) {
        a.record(now); b.record(now)
        val la = a.lib; val lb = b.lib
        a.receive(lb, now); b.receive(la, now)
        assertEquals(a.history, b.history)
        assertEquals(a.plays, b.plays)
    }

    private val t0 = 1_000_000_000L

    @Test fun playCountsOfBothDevicesAddUp() {
        val phone = Device("phone"); val laptop = Device("laptop")
        repeat(3) { phone.play(song("X"), t0 + it * 120_000) }
        repeat(2) { laptop.play(song("X"), t0 + 10_000 + it * 120_000) }
        sync(phone, laptop, t0 + 600_000)
        assertEquals(5, phone.count("X"))
        // One more play on the laptop: 6 everywhere, not counted twice by later syncs.
        laptop.play(song("X"), t0 + 700_000)
        sync(phone, laptop, t0 + 710_000)
        sync(phone, laptop, t0 + 720_000)
        assertEquals(6, phone.count("X"))
        assertEquals(6, laptop.count("X"))
    }

    /** The account (and what reads it) only gets songs heard for 10 seconds; this device lists them at once. */
    @Test fun aSkippedSongStaysOnThisDevice() {
        val phone = Device("phone"); val laptop = Device("laptop")
        phone.play(song("Old"), t0); sync(phone, laptop, t0 + 1000)
        phone.play(song("Skipped"), t0 + 100_000, heard = false); phone.play(song("Heard"), t0 + 103_000, heard = false)
        assertTrue("nothing to send yet", phone.record(t0 + 104_000).isEmpty())
        // A sync meanwhile doesn't take them out of this device's history or counts.
        laptop.record(t0 + 105_000); phone.receive(laptop.lib, t0 + 105_000); laptop.receive(phone.lib, t0 + 105_000)
        assertEquals(listOf("yt:Heard", "yt:Skipped", "yt:Old"), phone.history.map { it.track.id }); assertEquals(listOf("yt:Old"), laptop.history.map { it.track.id })
        assertEquals(1, phone.count("Skipped")); assertEquals(0, laptop.count("Skipped"))
        // 10 seconds later.
        phone.history = phone.history.map { if (it.track.id == "yt:Heard") it.copy(heard = true) else it }
        assertEquals(2, phone.record(t0 + 114_000).size) // the play and its count
        laptop.receive(phone.lib, t0 + 115_000); phone.receive(laptop.lib, t0 + 115_000)
        assertEquals(listOf("yt:Heard", "yt:Old"), laptop.history.map { it.track.id }); assertEquals("when it started", t0 + 103_000, laptop.history.first().playedAt)
        assertEquals(3, phone.history.size); assertEquals(1, phone.count("Heard")); assertEquals(1, laptop.count("Heard"))
        // Removing one that was never sent changes nothing in the account.
        phone.history = phone.history.filterNot { it.track.id == "yt:Skipped" }
        assertTrue(phone.record(t0 + 120_000).isEmpty())
    }

    @Test fun firstSignInDoesntCountAnUnheardSongTwice() {
        val phone = Device("phone")
        phone.play(song("A"), t0); phone.play(song("A"), t0 + 100_000, heard = false); phone.play(song("B"), t0 + 200_000, heard = false)
        phone.record(t0 + 201_000); assertEquals(1, phone.lib.taste.values.single().count); assertEquals(1, phone.lib.history.size)
        phone.history = phone.history.map { it.copy(heard = true) }
        phone.record(t0 + 211_000); phone.receive(phone.lib, t0 + 212_000)
        assertEquals(2, phone.count("A")); assertEquals(1, phone.count("B"))
    }

    @Test fun onlyTimeSpentPlayingCounts() = kotlinx.coroutines.runBlocking {
        val heard = ArrayList<String>()
        val t = dev.spooteer.data.local.HeardTimer(this, needMs = 200) { heard += it }
        t.song("a"); kotlinx.coroutines.delay(300); assertTrue("still loading", heard.isEmpty())
        t.playing(true); kotlinx.coroutines.delay(100); t.playing(false); kotlinx.coroutines.delay(300); assertTrue("paused", heard.isEmpty())
        t.playing(true); kotlinx.coroutines.delay(160); assertEquals(listOf("a"), heard)
        t.song("b"); kotlinx.coroutines.delay(60); t.song("c"); kotlinx.coroutines.delay(300); assertEquals("b was skipped", listOf("a", "c"), heard)
        t.playing(false); t.playing(true); kotlinx.coroutines.delay(250); assertEquals("once per play", 2, heard.size)
    }

    @Test fun timePlayedIsPassedOnOnce() = kotlinx.coroutines.runBlocking {
        var now = 0L
        val ms = ArrayList<Long>()
        val t = dev.spooteer.data.local.HeardTimer(this, needMs = 60_000, clock = { now }, listened = { ms += it }) {}
        t.song("a"); now = 500; t.playing(true) // loading isn't playing
        now = 3_500; t.playing(false); now = 9_000; t.playing(false); t.playing(true)
        now = 10_000; t.song("b"); now = 12_000; t.playing(false)
        assertEquals(listOf(3_000L, 1_000L, 2_000L), ms)
    }

    @Test fun daysAddUpAndOldOnesGo() {
        val zone = java.time.ZoneId.of("Asia/Jakarta")
        val late = java.time.Instant.parse("2026-12-20T17:30:00Z").toEpochMilli() // 00:30 in Jakarta
        assertEquals("2026-12-21", SyncDays.dayOf(late, zone))
        val sum = SyncDays.heardAt(late, zone).plus(SyncDays.heardAt(late, zone)).plus(DayCount(ms = 5_000, r = 1)).plus(SyncDays.heardAt(late + 3_600_000, zone))
        assertEquals(DayCount(n = 3, ms = 5_000, h = mapOf("h0" to 2, "h1" to 1), r = 1), sum)

        val expired = SyncDays.expired("2026-12-21")
        assertTrue("daily/2026-09-21" in expired); assertTrue("90 days ago stays", "daily/2026-09-22" !in expired)
        val one = DayCount(n = 1)
        val days = listOf("2026-12-21", "2026-12-20", "2026-12-01", "2026-12-02", "2026-01-01").associateWith { one }
        assertEquals("sent days go, unsent ones wait, very old ones don't",
            setOf("2026-12-21", "2026-12-20", "2026-12-02"), SyncDays.kept(days, setOf("2026-12-02", "2026-01-01"), "2026-12-21").keys)
    }

    @Test fun firstSignInTakesExistingCountsAsTheyAre() {
        val phone = Device("phone")
        repeat(4) { phone.play(song("A"), t0 + it * 120_000) }
        phone.record(t0 + 500_000) // first sign-in: the 4 plays in its history aren't added again
        phone.receive(SyncLibrary(), t0 + 500_000)
        assertEquals(4, phone.count("A"))
        assertEquals(4, phone.history.size)
    }

    @Test fun historyOfBothDevicesIsCombinedNewestFirst() {
        val phone = Device("phone"); val laptop = Device("laptop")
        phone.play(song("A"), t0 + 1_000)
        laptop.play(song("B"), t0 + 2_000)
        phone.play(song("C"), t0 + 3_000)
        sync(phone, laptop, t0 + 10_000)
        assertEquals(listOf("yt:C", "yt:B", "yt:A"), laptop.history.map { it.track.id })
        // Same song on both devices: two plays, two entries (unique keys, nothing for a list to trip over).
        phone.play(song("D"), t0 + 20_000); laptop.play(song("D"), t0 + 20_500)
        sync(phone, laptop, t0 + 30_000)
        assertEquals(2, phone.history.count { it.track.id == "yt:D" })
        assertEquals(phone.history.size, phone.history.map { it.track.id to it.playedAt }.toSet().size)
    }

    @Test fun removingFromTheHistoryRemovesItEverywhere() {
        val phone = Device("phone"); val laptop = Device("laptop")
        phone.play(song("A"), t0 + 1_000); phone.play(song("B"), t0 + 200_000)
        sync(phone, laptop, t0 + 300_000)
        laptop.history = laptop.history.filterNot { it.track.id == "yt:A" } // removeHistory
        sync(phone, laptop, t0 + 310_000)
        assertEquals(listOf("yt:B"), phone.history.map { it.track.id })
        // "Hapus riwayat" on the phone.
        phone.history = emptyList()
        sync(phone, laptop, t0 + 320_000)
        assertTrue(laptop.history.isEmpty())
        // Play counts stay (taste isn't the history).
        assertEquals(1, laptop.count("A"))
    }

    @Test fun olderThanTwoDaysIsDeletedFromTheAccount() {
        val phone = Device("phone"); val laptop = Device("laptop")
        phone.play(song("A"), t0)
        sync(phone, laptop, t0 + 60_000)
        val later = t0 + LocalStore.HISTORY_KEEP_MS + 13 * 60 * 60 * 1000L
        val changed = phone.record(later)
        assertTrue(changed.any { it.startsWith("history/") })
        assertTrue(phone.lib.history.isEmpty())
        phone.receive(laptop.lib, later)
        assertTrue(phone.history.isEmpty())
    }

    @Test fun videosAreHistoryButNotTaste() {
        val phone = Device("phone"); val laptop = Device("laptop")
        phone.play(song("V", video = true), t0)
        sync(phone, laptop, t0 + 1_000)
        assertEquals(1, laptop.history.size)
        assertEquals(0, laptop.count("V"))
    }

    @Test fun showingTheResultRecordsNothingNew() {
        val phone = Device("phone"); val laptop = Device("laptop")
        repeat(5) { phone.play(song("S$it"), t0 + it * 90_000) }
        repeat(3) { laptop.play(song("S$it"), t0 + 30_000 + it * 90_000) }
        sync(phone, laptop, t0 + 600_000)
        assertEquals(emptySet<String>(), phone.record(t0 + 610_000))
        assertEquals(emptySet<String>(), laptop.record(t0 + 610_000))
    }

    @Test fun randomPlaysOnThreeDevicesAlwaysEndTheSame() {
        repeat(300) { seed ->
            val r = kotlin.random.Random(seed)
            val devices = List(3) { Device("d$it") }
            val pool = (1..15).map { song("S$it", video = it == 15) }
            var t = t0
            var plays = 0
            repeat(150) {
                t += r.nextLong(1_000, 200_000)
                val d = devices.random(r)
                when (r.nextInt(5)) {
                    0 -> { val a = d; val b = devices.filter { it !== a }.random(r); a.record(t); b.record(t); val la = a.lib; a.receive(b.lib, t); b.receive(la, t) }
                    // You remove plays you see in the history: already recorded (the app records a
                    // play within a second, long before anyone could open the history and remove it).
                    1 -> if (r.nextInt(4) == 0) d.history.filter { SyncActivity.playKey(it.track.id, it.playedAt) in d.lib.history }
                        .randomOrNull(r)?.let { e -> d.history = d.history - e }
                    else -> { val s = pool.random(r); val before = d.history.size; d.play(s, t); if (d.history.size > before && !s.video) plays++ }
                }
            }
            t += 10_000
            devices.forEach { it.record(t) }
            repeat(2) { for (a in devices) for (b in devices) if (a !== b) a.receive(b.lib, t) }
            for (d in devices) {
                assertEquals("seed $seed", devices[0].history, d.history)
                assertEquals("seed $seed", devices[0].plays, d.plays)
                assertEquals("seed $seed: no duplicate entries", d.history.size, d.history.map { it.track.id to it.playedAt }.toSet().size)
                assertEquals("seed $seed: stable", emptySet<String>(), d.record(t + 1_000))
            }
            // Every play counted exactly once, wherever it was played.
            assertEquals("seed $seed: plays", plays, devices[0].plays.values.sumOf { it.count })
        }
    }
}
