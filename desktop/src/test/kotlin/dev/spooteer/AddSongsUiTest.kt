package dev.spooteer

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.spooteer.data.curation.SuggestionCache
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import dev.spooteer.i18n.Lang
import dev.spooteer.playback.PlayerUi
import dev.spooteer.ui.screens.AddSongsDeps
import dev.spooteer.ui.screens.AddSongsPanel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** "Tambah lagu", clicked through like a person would (fake YouTube Music, real playlist store). */
@OptIn(ExperimentalTestApi::class)
class AddSongsUiTest {
    private lateinit var dir: File

    @Before fun setUp() {
        dir = Files.createTempDirectory("nocturne-add").toFile()
        Lang.apply("ID")
    }

    @After fun tearDown() {
        Thread.sleep(500) // the last saves finish before the folder goes
        dir.deleteRecursively()
    }

    private fun yt(id: String, title: String = "Lagu $id", artist: String = "Artis $id") = Track("yt:$id", title, listOf(artist))

    private inner class Setup(searchFails: Boolean = false, radioFails: Boolean = false) {
        val ctx = Context(File(dir, "files").apply { mkdirs() }, File(dir, "cache").apply { mkdirs() })
        val store = LocalStore(ctx)
        val ui = MutableStateFlow(PlayerUi())
        val played = mutableListOf<Track>()
        var toggles = 0
        val radioCalls = mutableListOf<String>()
        val deps = AddSongsDeps(
            store = store, playerUi = ui,
            playNow = { played += it; ui.value = PlayerUi(track = it, isPlaying = true) },
            togglePlay = { toggles++ },
            searchSongs = { q -> if (searchFails) error("offline") else listOf(yt("VID1", "Blinding Lights", "The Weeknd"), yt("cari1", "Hasil $q")) },
            radio = { seed ->
                radioCalls += seed.id
                if (radioFails) error("offline")
                // Each radio also offers the playlist's own song (its YouTube version) and a video.
                listOf(yt("VID1", "Blinding Lights", "The Weeknd"), Track("yt:mv", "Video", listOf("X"), video = true)) +
                    (1..12).map { yt("${seed.id.removePrefix("yt:")}r$it", "Saran ${seed.id.removePrefix("yt:")} $it") }
            },
            canSeed = { it.isYouTube || it.id == "sp:bl" },
            cache = SuggestionCache(),
        )

        init {
            store.update {
                it.copy(
                    playlists = listOf(LocalPlaylist("imp", "Impor Spotify", "Spotify", listOf(
                        Track("sp:bl", "Blinding Lights", listOf("The Weeknd")), yt("a1"),
                    ))),
                    matches = mapOf("sp:bl" to "VID1"),
                    liked = listOf(yt("suka1", "Lagu Favorit")),
                    recent = listOf(yt("baru1", "Baru Diputar")),
                )
            }
        }

        fun tracks() = store.state.value.playlists.first().tracks
    }

    private fun ComposeUiTest.show(s: Setup, onClose: () -> Unit = {}) = setContent {
        val owner = object : androidx.lifecycle.LifecycleOwner {
            val registry = androidx.lifecycle.LifecycleRegistry.createUnsafe(this).apply { currentState = androidx.lifecycle.Lifecycle.State.RESUMED }
            override val lifecycle: androidx.lifecycle.Lifecycle get() = registry
        }
        CompositionLocalProvider(LocalContext provides s.ctx, androidx.lifecycle.compose.LocalLifecycleOwner provides owner) {
            MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme()) {
                androidx.compose.material3.Surface(color = androidx.compose.ui.graphics.Color(0xFF0B0F17), contentColor = androidx.compose.ui.graphics.Color(0xFFE6EEF8)) {
                    Box(Modifier.size(400.dp, 760.dp)) { AddSongsPanel("imp", s.deps, Modifier.fillMaxSize(), onClose) }
                }
            }
        }
    }

    private fun ComposeUiTest.waitForText(text: String, substring: Boolean = false) =
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.shot(name: String) {
        val img = onAllNodes(androidx.compose.ui.test.isRoot()).onLast().captureToImage()
        val out = File("build/test-shots").apply { mkdirs() }.resolve("$name.png")
        val awt = java.awt.image.BufferedImage(img.width, img.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val px = IntArray(img.width * img.height)
        img.readPixels(px)
        awt.setRGB(0, 0, img.width, img.height, px, 0, img.width)
        javax.imageio.ImageIO.write(awt, "png", out)
    }

    @Test fun suggestionsAddRemoveAndRefill() = runComposeUiTest {
        val s = Setup()
        show(s)
        onNodeWithText("Tambah lagu").assertExists()
        onNodeWithText("tidak di Spotify", substring = true).assertExists() // imported: saved in Nocturne only
        onNodeWithText("Berdasarkan lagu di playlist ini").assertExists()
        waitForText("Saran a1 1")
        shot("tambah-saran")
        // Not offered: the playlist's own song in its YouTube version, and videos.
        assertTrue(onAllNodesWithText("Blinding Lights").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithText("Video").fetchSemanticsNodes().isEmpty())
        // Newest song in the playlist seeds first.
        assertEquals("yt:a1", s.radioCalls.first())

        // + adds the song; 3 new suggestions from its radio come right under it.
        onAllNodesWithContentDescription("Tambahkan ke playlist")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { s.tracks().size == 3 }
        val added = s.tracks().last()
        assertEquals("Saran a1 1", added.title)
        waitForText("Saran a1r1 1")
        shot("tambah-setelah-menambah")

        // ✓ removes it again.
        onAllNodesWithContentDescription("Hapus dari playlist")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { s.tracks().size == 2 }
        assertFalse(s.tracks().any { it.id == added.id })
    }

    @Test fun playButtonPlaysNowAndPausesTheSameSong() = runComposeUiTest {
        val s = Setup()
        show(s)
        waitForText("Saran a1 1")
        onAllNodesWithContentDescription("Putar")[0].performClick()
        assertEquals(listOf("Saran a1 1"), s.played.map { it.title })
        // Now it's playing: the same button pauses instead of starting it again.
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Jeda").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithContentDescription("Jeda")[0].performClick()
        assertEquals(1, s.toggles)
        assertEquals(1, s.played.size)
    }

    @Test fun recentLikedAndSearch() = runComposeUiTest {
        val s = Setup()
        show(s)
        onNodeWithText("Baru diputar").performClick()
        waitForText("Baru Diputar")
        onNodeWithText("Lagu disukai").performClick()
        waitForText("Lagu Favorit")
        onAllNodesWithContentDescription("Tambahkan ke playlist")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { s.tracks().any { it.id == "yt:suka1" } }

        // Search: the YouTube version of a Spotify song already there shows ✓; removing it removes the Spotify song.
        onAllNodes(hasSetTextAction())[0].performTextInput("weeknd")
        waitForText("Hasil weeknd")
        shot("tambah-cari")
        assertEquals(1, onAllNodesWithContentDescription("Hapus dari playlist").fetchSemanticsNodes().size)
        onAllNodesWithContentDescription("Hapus dari playlist")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { s.tracks().none { it.id == "sp:bl" } }

        // Clearing the search brings the sources back.
        onAllNodes(hasSetTextAction())[0].performTextClearance()
        waitForText("Disarankan")
    }

    @Test fun offlineShowsMessagesWithRetry() = runComposeUiTest {
        val s = Setup(searchFails = true, radioFails = true)
        show(s)
        waitForText("Belum ada saran", substring = true)
        onNodeWithText("Coba lagi").assertExists()
        onAllNodes(hasSetTextAction())[0].performTextInput("apa saja")
        waitForText("Pencarian gagal", substring = true)
        shot("tambah-offline")
    }

    @Test fun deletedPlaylistClosesThePanel() = runComposeUiTest {
        val s = Setup()
        var closed = false
        show(s) { closed = true }
        waitForText("Tambah lagu")
        s.store.deletePlaylist("imp")
        waitUntil(timeoutMillis = 5_000) { closed }
    }
}
