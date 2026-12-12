package dev.spooteer

import dev.spooteer.data.account.SyncKeys
import dev.spooteer.data.account.SyncLibrary
import dev.spooteer.data.account.SyncMerge
import dev.spooteer.data.account.SyncProjection
import dev.spooteer.data.account.SyncRecorder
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

    @Test fun keysAreSafeForTheDatabase() {
        assertEquals("yt:abc", SyncKeys.of("yt:abc"))
        assertEquals("a%2Eb%2Fc%23d%24e%5Bf%5D", SyncKeys.of("a.b/c#d\$e[f]"))
        assertEquals("_123", SyncKeys.of("123"))
        assertFalse(SyncKeys.of("x%y") == SyncKeys.of("x%25y"))
    }
}
