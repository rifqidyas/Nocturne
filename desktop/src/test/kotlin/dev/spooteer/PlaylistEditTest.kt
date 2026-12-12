package dev.spooteer

import android.content.Context
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

/** Removing / moving a song while the playlist changes underneath (e.g. synced from the phone). */
class PlaylistEditTest {
    private val dir = Files.createTempDirectory("nocturne-edit").toFile()
    private val store = LocalStore(Context(dir.resolve("f").apply { mkdirs() }, dir.resolve("c").apply { mkdirs() }))

    @After fun tearDown() { dir.deleteRecursively() }

    private fun song(n: String) = Track("yt:$n", n, listOf("X"))
    private fun songs() = store.state.value.playlists.single().tracks.map { it.title }
    private fun given(vararg names: String) = store.update {
        it.copy(playlists = listOf(LocalPlaylist("p", "P", LocalStore.SOURCE_WAVE, names.map(::song))))
    }

    @Test fun removeTakesTheSongYouTappedEvenIfItMoved() {
        given("A", "B", "C")
        // You tapped "Remove" on C (3rd), but a synced song was put in front meanwhile.
        store.update { s -> s.copy(playlists = s.playlists.map { it.copy(tracks = listOf(song("Z")) + it.tracks) }) }
        store.removeFromPlaylist("p", 2, "yt:C")
        assertEquals(listOf("Z", "A", "B"), songs())
    }

    @Test fun removeDoesNothingIfTheSongIsAlreadyGone() {
        given("A", "B", "C")
        store.update { s -> s.copy(playlists = s.playlists.map { it.copy(tracks = it.tracks.filter { t -> t.title != "C" }) }) }
        store.removeFromPlaylist("p", 2, "yt:C")
        assertEquals(listOf("A", "B"), songs())
        // A place that no longer exists: the song you tapped is found where it is now.
        store.removeFromPlaylist("p", 7, "yt:A")
        assertEquals(listOf("B"), songs())
    }

    @Test fun aDragIsIgnoredIfThePlaylistChangedMeanwhile() {
        given("A", "B", "C")
        store.update { s -> s.copy(playlists = s.playlists.map { it.copy(tracks = listOf(song("A"), song("Z"), song("C"))) }) }
        // The drag was made on A B C: move C to the top.
        store.movePlaylistTracks("p", listOf(2, 0, 1), listOf("yt:C", "yt:A", "yt:B"))
        assertEquals(listOf("A", "Z", "C"), songs())
        // On the current list it works.
        store.movePlaylistTracks("p", listOf(2, 0, 1), listOf("yt:C", "yt:A", "yt:Z"))
        assertEquals(listOf("C", "A", "Z"), songs())
    }
}
