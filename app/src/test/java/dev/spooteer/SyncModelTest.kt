package dev.spooteer

import dev.spooteer.data.account.SyncKeys
import dev.spooteer.data.account.SyncLibrary
import dev.spooteer.data.account.SyncMerge
import dev.spooteer.data.account.SyncMeta
import dev.spooteer.data.account.SyncProjection
import dev.spooteer.data.account.SyncRecorder
import dev.spooteer.data.account.SyncSettings
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The merge rules agreed for syncing playlists and liked songs between phone and Windows. */
class SyncModelTest {
    private fun song(n: String) = Track("yt:$n", "Song $n", listOf("Artist"))

    /** One device: what it shows, and its synced copy. */
    private class Device(var playlists: List<LocalPlaylist> = emptyList(), var liked: List<Track> = emptyList()) {
        var lib = SyncLibrary()

        /** Records what changed here at time [now]. */
        fun record(now: Long): Set<String> {
            val r = SyncRecorder.record(lib, playlists, liked, now)
            lib = r.library
            return r.changed
        }

        /** Takes in another copy (what the account has) and shows the result. */
        fun receive(other: SyncLibrary) {
            lib = SyncMerge.library(lib, other)
            playlists = SyncProjection.playlists(lib)
            liked = SyncProjection.liked(lib)
        }

        fun edit(id: String, block: (LocalPlaylist) -> LocalPlaylist) {
            playlists = playlists.map { if (it.id == id) block(it) else it }
        }

        fun songs(id: String) = playlists.first { it.id == id }.tracks.map { it.id.removePrefix("yt:") }
    }

    /** Both devices send their copy to each other (in any order the result is the same). */
    private fun sync(a: Device, b: Device) {
        val la = a.lib
        val lb = b.lib
        a.receive(lb)
        b.receive(la)
        assertEquals(a.playlists, b.playlists)
        assertEquals(a.liked, b.liked)
    }

    private fun wave(id: String, name: String, vararg songs: String) =
        LocalPlaylist(id, name, LocalStore.SOURCE_WAVE, songs.map(::song))

    /** Phone and laptop start with the same playlist "Santai" (A, B, C). */
    private fun pair(): Pair<Device, Device> {
        val phone = Device(listOf(wave("p1", "Santai", "A", "B", "C")))
        phone.record(1_000)
        val laptop = Device()
        laptop.record(1_000)
        sync(phone, laptop)
        return phone to laptop
    }

    @Test fun songsAddedOnBothDevicesAreBothKept() {
        val (phone, laptop) = pair()
        phone.edit("p1") { it.copy(tracks = it.tracks + song("X")) }
        phone.record(5_000)
        laptop.edit("p1") { it.copy(tracks = it.tracks + song("Y")) }
        laptop.record(6_000)
        sync(phone, laptop)
        assertEquals(listOf("A", "B", "C", "X", "Y"), phone.songs("p1"))
    }

    @Test fun aSongRemovedOnOneDeviceIsRemovedOnBoth() {
        val (phone, laptop) = pair()
        phone.edit("p1") { it.copy(tracks = it.tracks.filterNot { t -> t.id == "yt:C" }) }
        phone.record(5_000)
        sync(phone, laptop)
        assertEquals(listOf("A", "B"), laptop.songs("p1"))
    }

    @Test fun addingASongBackAfterItWasRemovedKeepsIt() {
        val (phone, laptop) = pair()
        phone.edit("p1") { it.copy(tracks = it.tracks.filterNot { t -> t.id == "yt:C" }) }
        phone.record(5_000)
        // The laptop removed and added C again later (still offline).
        laptop.edit("p1") { it.copy(tracks = it.tracks.filterNot { t -> t.id == "yt:C" }) }
        laptop.record(5_500)
        laptop.edit("p1") { it.copy(tracks = it.tracks + song("C")) }
        laptop.record(7_000)
        sync(phone, laptop)
        assertTrue("C" in phone.songs("p1"))
    }

    @Test fun theOrderChangedLastWinsAndNewSongsStay() {
        val (phone, laptop) = pair()
        phone.edit("p1") { it.copy(tracks = it.tracks.reversed(), addOrder = it.tracks.map { t -> t.id }) } // C B A
        phone.record(5_000)
        laptop.edit("p1") { p -> p.copy(tracks = listOf(p.tracks[1], p.tracks[0], p.tracks[2]) + song("Y"), addOrder = p.tracks.map { it.id } + "yt:Y") }
        laptop.record(8_000) // B A C Y, later
        sync(phone, laptop)
        assertEquals(listOf("B", "A", "C", "Y"), phone.songs("p1"))
    }

    @Test fun theNameChangedLastWins() {
        val (phone, laptop) = pair()
        phone.edit("p1") { it.copy(name = "Pagi") }
        phone.record(5_000)
        laptop.edit("p1") { it.copy(name = "Kerja") }
        laptop.record(6_000)
        sync(phone, laptop)
        assertEquals("Kerja", phone.playlists.single().name)
    }

    @Test fun aDeletedPlaylistStaysWhenTheOtherDeviceChangedItLater() {
        val (phone, laptop) = pair()
        phone.playlists = emptyList()
        phone.record(5_000)
        laptop.edit("p1") { it.copy(tracks = it.tracks + song("Z")) }
        laptop.record(6_000)
        sync(phone, laptop)
        assertEquals(listOf("A", "B", "C", "Z"), phone.songs("p1"))
    }

    @Test fun aDeletedPlaylistIsDeletedEverywhere() {
        val (phone, laptop) = pair()
        phone.playlists = emptyList()
        phone.record(5_000)
        sync(phone, laptop)
        assertTrue(laptop.playlists.isEmpty())
        // And it doesn't come back with the next changes.
        laptop.record(9_000)
        sync(phone, laptop)
        assertTrue(phone.playlists.isEmpty())
    }

    @Test fun deletedThenChangedEarlierIsStillDeleted() {
        val (phone, laptop) = pair()
        laptop.edit("p1") { it.copy(tracks = it.tracks + song("Z")) }
        laptop.record(5_000)
        phone.playlists = emptyList()
        phone.record(6_000) // deleted after the laptop's change
        sync(phone, laptop)
        assertTrue(laptop.playlists.isEmpty())
    }

    @Test fun likesFollowTheLastChange() {
        val (phone, laptop) = pair()
        phone.liked = listOf(song("L"))
        phone.record(5_000)
        sync(phone, laptop)
        assertEquals(listOf("yt:L"), laptop.liked.map { it.id })
        laptop.liked = emptyList()
        laptop.record(6_000)
        phone.liked = listOf(song("M"), song("L"))
        phone.record(5_500) // liked M before the laptop unliked L
        sync(phone, laptop)
        assertEquals(listOf("yt:M"), phone.liked.map { it.id })
    }

    @Test fun firstSignInMergesBothDevicesWithoutLosingAnything() {
        val phone = Device(listOf(wave("p1", "Santai", "A", "B")), listOf(song("L1")))
        val laptop = Device(listOf(wave("p2", "Kerja", "C"), wave("p1", "Santai", "B", "D")), listOf(song("L2")))
        phone.record(1_000)
        laptop.record(2_000)
        sync(phone, laptop)
        assertEquals(setOf("p1", "p2"), phone.playlists.map { it.id }.toSet())
        assertEquals(setOf("A", "B", "D"), phone.songs("p1").toSet())
        assertEquals(setOf("yt:L1", "yt:L2"), phone.liked.map { it.id }.toSet())
    }

    @Test fun showingTheSyncedCopyRecordsNoChanges() {
        val (phone, laptop) = pair()
        phone.edit("p1") { it.copy(tracks = it.tracks.reversed(), addOrder = it.tracks.map { t -> t.id }) }
        phone.liked = listOf(song("L"), song("K"))
        phone.playlists = listOf(wave("p2", "Baru", "Q")) + phone.playlists
        phone.record(5_000)
        sync(phone, laptop)
        assertEquals(emptySet<String>(), phone.record(9_000))
        assertEquals(emptySet<String>(), laptop.record(9_000))
        assertEquals(listOf("p2", "p1"), laptop.playlists.map { it.id })
    }

    @Test fun firstSyncKeepsTheOrderOfEverything() {
        val p = LocalPlaylist("sp1", "Import", "Spotify", listOf(song("A"), song("B"), song("C")),
            added = listOf("yt:C"), addOrder = listOf("yt:B", "yt:A", "yt:C"))
        val d = Device(listOf(wave("w", "Mine", "Z"), p), listOf(song("L1"), song("L2"), song("L3")))
        val before = d.playlists to d.liked
        d.record(10_000)
        assertEquals(before.first, SyncProjection.playlists(d.lib))
        assertEquals(before.second, SyncProjection.liked(d.lib))
    }

    @Test fun mergingIsOrderIndependentAndIdempotent() {
        val (phone, laptop) = pair()
        phone.edit("p1") { it.copy(name = "A", tracks = it.tracks + song("X")) }
        phone.record(5_000)
        laptop.edit("p1") { it.copy(name = "B", tracks = it.tracks.drop(1)) }
        laptop.record(5_000) // same millisecond: still one result
        val ab = SyncMerge.library(phone.lib, laptop.lib)
        val ba = SyncMerge.library(laptop.lib, phone.lib)
        assertEquals(ab, ba)
        assertEquals(ab, SyncMerge.library(ab, phone.lib))
        assertEquals(ab, SyncMerge.library(ab, ab))
    }

    // ---- Random edits on three devices --------------------------------------------------------

    /** Edits like the app makes them (LocalStore), on one device's list. */
    private inner class Editor(val d: Device, val r: kotlin.random.Random, val pool: List<Track>, val removals: Boolean) {
        var created = 0
        val adds = mutableListOf<Pair<String, String>>() // playlist id to song id
        val likes = mutableListOf<String>()

        fun step(devIndex: Int) {
            val pls = d.playlists
            when (r.nextInt(if (removals) 10 else 6)) {
                0, 1 -> if (pls.isNotEmpty()) { // add a song at the end
                    val p = pls.random(r); val t = pool.random(r)
                    if (p.tracks.none { it.id == t.id }) {
                        d.edit(p.id) { it.copy(tracks = it.tracks + t, added = if (it.source == LocalStore.SOURCE_WAVE) it.added else it.added + t.id, addOrder = it.addOrder?.plus(t.id)) }
                        adds += p.id to t.id
                    }
                }
                2 -> if (pls.isNotEmpty()) { // rename
                    val p = pls.random(r); d.edit(p.id) { it.copy(name = "N${r.nextInt(1000)}") }
                }
                3 -> if (pls.isNotEmpty()) { // drag a song
                    val p = pls.random(r)
                    if (p.tracks.size > 1) d.edit(p.id) { it.copy(tracks = it.tracks.shuffled(r), addOrder = it.addOrder ?: it.tracks.map { t -> t.id }) }
                }
                4 -> { // new playlist (newest on top)
                    val id = "d$devIndex-${created++}"
                    d.playlists = listOf(wave(id, "Baru $id")) + d.playlists
                }
                5 -> { // like
                    val t = pool.random(r)
                    if (d.liked.none { it.id == t.id }) { d.liked = listOf(t) + d.liked; likes += t.id }
                }
                6, 7 -> if (pls.isNotEmpty()) { // remove a song
                    val p = pls.random(r)
                    if (p.tracks.isNotEmpty()) { val t = p.tracks.random(r); d.edit(p.id) { it.copy(tracks = it.tracks - t, added = it.added - t.id, addOrder = it.addOrder?.minus(t.id)) } }
                }
                8 -> if (pls.size > 1 && r.nextInt(3) == 0) d.playlists = pls - pls.random(r) // delete a playlist
                9 -> if (d.liked.isNotEmpty()) d.liked = d.liked - d.liked.random(r) // unlike
            }
        }
    }

    private fun randomRun(seed: Int, removals: Boolean) {
        val r = kotlin.random.Random(seed)
        val pool = (1..25).map { song("S$it") }
        val devices = List(3) { Device() }
        devices[0].playlists = listOf(
            wave("w", "Santai", "S1", "S2", "S3"),
            LocalPlaylist("sp", "Impor", "Spotify", listOf(song("S4"), song("S5")), owner = "x"),
        )
        devices[0].liked = listOf(song("S9"))
        val editors = devices.map { Editor(it, r, pool, removals) }
        // Each device's clock is off by up to 5 s; time moves on 0..2 s per step.
        val skew = List(3) { r.nextLong(-5_000, 5_000) }
        var t = 1_000_000L
        devices.forEachIndexed { i, d -> d.record(t + skew[i]) }
        repeat(120) {
            t += r.nextLong(0, 2_000)
            val i = r.nextInt(3)
            when (r.nextInt(4)) {
                0 -> { // two devices sync
                    val j = (i + 1 + r.nextInt(2)) % 3
                    devices[i].record(t + skew[i]); devices[j].record(t + skew[j])
                    val a = devices[i].lib; val b = devices[j].lib
                    devices[i].receive(b); devices[j].receive(a)
                }
                else -> {
                    editors[i].step(i)
                    if (r.nextBoolean()) devices[i].record(t + skew[i]) // otherwise recorded later (debounce)
                }
            }
        }
        // Everyone online at the end.
        t += 10_000
        devices.forEachIndexed { i, d -> d.record(t + skew[i]) }
        repeat(2) { for (a in devices) for (b in devices) if (a !== b) a.receive(b.lib) }

        val first = devices[0]
        for (d in devices) {
            assertEquals("seed $seed: same playlists", first.playlists, d.playlists)
            assertEquals("seed $seed: same likes", first.liked, d.liked)
            // Nothing a list could trip over (duplicate keys crashed Home in 1.5.3).
            assertEquals("seed $seed", d.playlists.size, d.playlists.map { it.id }.toSet().size)
            d.playlists.forEach { p -> assertEquals("seed $seed ${p.id}", p.tracks.size, p.tracks.map { it.id }.toSet().size) }
            assertEquals("seed $seed", d.liked.size, d.liked.map { it.id }.toSet().size)
            // Showing the result records nothing new: no endless back and forth.
            assertEquals("seed $seed: stable", emptySet<String>(), d.record(t + 60_000))
        }
        if (!removals) {
            for (e in editors) {
                for ((pl, s) in e.adds) assertTrue("seed $seed: $s in $pl kept", first.playlists.first { it.id == pl }.tracks.any { it.id == s })
                for (s in e.likes) assertTrue("seed $seed: like $s kept", first.liked.any { it.id == s })
            }
        }
    }

    @Test fun randomEditsOnThreeDevicesAlwaysEndTheSame() {
        repeat(400) { randomRun(it, removals = true) }
    }

    @Test fun withoutRemovalsNoAddedSongIsEverLost() {
        repeat(300) { randomRun(10_000 + it, removals = false) }
    }

    // ---- First sign-in: same-named playlists you made become one ----------------------------

    private fun account(vararg ps: LocalPlaylist): Collection<dev.spooteer.data.account.SyncPlaylist> {
        val d = Device(ps.toList())
        d.record(1_000)
        return d.lib.playlists.values
    }

    @Test fun sameNameBecomesTheAccountsPlaylist() {
        val acc = account(wave("phone1", "Santai", "A", "B", "C"))
        val r = dev.spooteer.data.account.SyncJoin.adopt(
            listOf(wave("lap9", "  santai ", "B", "C", "D"), wave("lap2", "Kerja", "E")), acc,
        )
        assertEquals(mapOf("lap9" to "phone1"), r.renamed)
        assertEquals(listOf("phone1", "lap2"), r.playlists.map { it.id })
        assertEquals("Santai", r.playlists[0].name)
    }

    @Test fun thenTheSongsOfBothAreInOnePlaylist() {
        val phone = Device(listOf(wave("phone1", "Santai", "A", "B", "C")))
        phone.record(1_000)
        val laptop = Device(listOf(wave("lap9", "SANTAI", "B", "C", "D")))
        laptop.playlists = dev.spooteer.data.account.SyncJoin.adopt(laptop.playlists, phone.lib.playlists.values).playlists
        laptop.record(2_000)
        sync(phone, laptop)
        assertEquals(1, phone.playlists.size)
        assertEquals(setOf("A", "B", "C", "D"), phone.songs("phone1").toSet())
        assertEquals(phone.songs("phone1").size, phone.songs("phone1").toSet().size)
    }

    @Test fun importsDeletedAndOtherNamesAreLeftAlone() {
        val gone = Device(listOf(wave("old", "Lama", "A")))
        gone.record(1_000); gone.playlists = emptyList(); gone.record(2_000) // deleted in the account
        val acc = gone.lib.playlists.values + account(
            wave("phone1", "Santai", "A"),
            LocalPlaylist("sp1", "Top Hits", "Spotify", listOf(song("A"))),
        )
        val local = listOf(
            wave("lap1", "Lama", "B"),                                            // only a deleted one has that name
            LocalPlaylist("sp2", "Santai", "Spotify", listOf(song("C"))),         // an import, not yours
            wave("lap3", "Top Hits", "D"),                                        // the account's one is an import
            wave("lap4", "Santai Pagi", "E"),                                     // another name
        )
        val r = dev.spooteer.data.account.SyncJoin.adopt(local, acc)
        assertEquals(emptyMap<String, String>(), r.renamed)
        assertEquals(local, r.playlists)
    }

    @Test fun twoOfYoursWithThatNameBecomeOneWithoutDuplicates() {
        val acc = account(wave("phone1", "Santai", "A"))
        val r = dev.spooteer.data.account.SyncJoin.adopt(
            listOf(wave("x", "Santai", "B", "C"), wave("y", "santai", "C", "D")), acc,
        )
        assertEquals(listOf("phone1"), r.playlists.map { it.id })
        assertEquals(listOf("yt:B", "yt:C", "yt:D"), r.playlists.single().tracks.map { it.id })
    }

    @Test fun keysAreSafeForTheDatabase() {
        assertEquals("yt:abc", SyncKeys.of("yt:abc"))
        assertEquals("a%2Eb%2Fc%23d%24e%5Bf%5D", SyncKeys.of("a.b/c#d\$e[f]"))
        assertEquals("_123", SyncKeys.of("123"))
        assertFalse(SyncKeys.of("x%y") == SyncKeys.of("x%25y"))
    }

    @Test fun settingsSurviveAnOlderVersionSendingItsOrder() {
        val red = SyncSettings(palette = "sakura", at = 5); val blue = SyncSettings(palette = "nocturne", at = 9)
        val mine = SyncMeta(listOf("p1"), at = 3, s = mapOf("android" to red))
        val old = SyncMeta(listOf("p2", "p1"), at = 8) // 1.6 doesn't know settings
        val both = SyncMerge.meta(mine, old)
        assertEquals(SyncMeta(listOf("p2", "p1"), at = 8, s = mapOf("android" to red)), both)
        assertFalse("sent again", SyncMerge.sameMeta(both, old))
        // The one changed last, separately for phone and Windows, in any order.
        val other = SyncMeta(s = mapOf("android" to blue, "windows" to red))
        assertEquals(mapOf("android" to blue, "windows" to red), SyncMerge.meta(mine, other).s)
        assertEquals(SyncMerge.meta(mine, other), SyncMerge.meta(other, mine))
    }
}
