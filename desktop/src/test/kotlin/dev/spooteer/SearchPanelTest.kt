package dev.spooteer

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.SearchPick
import dev.spooteer.data.model.Track
import dev.spooteer.data.ytmusic.SearchHints
import dev.spooteer.data.ytmusic.YtmItem
import dev.spooteer.i18n.Lang
import dev.spooteer.ui.desktop.Dk
import dev.spooteer.ui.desktop.SearchField
import dev.spooteer.ui.desktop.SearchHintsLoader
import dev.spooteer.ui.desktop.SearchMode
import dev.spooteer.ui.desktop.SearchPanel
import dev.spooteer.ui.desktop.SearchRow
import dev.spooteer.ui.desktop.SearchState
import dev.spooteer.ui.desktop.searchRows
import dev.spooteer.ui.navigation.DesktopNav
import dev.spooteer.ui.navigation.DesktopRoot
import dev.spooteer.ui.theme.SpooteerTheme
import dev.spooteer.ui.theme.ThemeMode
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO

/** The search field on Windows and the panel under it. Pictures: set NOCTURNE_SHOTS to a folder. */
@OptIn(ExperimentalTestApi::class)
class SearchPanelTest {
    private val coldplay = CollectionRef("ytm:UCcold", "ARTIST", "Coldplay", "486 jt pendengar")
    private val fixYou = Track("yt:fix", "Fix You", listOf("Coldplay"), "X&Y")
    private val hints = SearchHints(listOf("coldplay", "coldplay fix you"), listOf(YtmItem.Page(coldplay), YtmItem.Song(fixYou)))

    @Test fun rowsWithNothingTyped() {
        assertEquals(listOf(SearchRow.Browse), searchRows("  ", hints, emptyList(), emptyList()))
        assertEquals(
            listOf(SearchRow.Song(fixYou, true), SearchRow.Page(coldplay, true), SearchRow.Word("tulus", true), SearchRow.Browse),
            searchRows("", null, listOf("tulus"), listOf(SearchPick(track = fixYou), SearchPick(ref = coldplay))),
        )
    }

    @Test fun rowsWhileTyping() {
        val rows = searchRows("Cold", hints, listOf("coldplay", "tulus"), emptyList())
        assertEquals(listOf("w:coldplay", "w:coldplay fix you", "i:ytm:UCcold", "i:yt:fix", "all"), rows.map { it.key })
        assertTrue("your own earlier search is marked as such", (rows.first() as SearchRow.Word).recent)
        assertFalse("what is typed isn't offered again", searchRows("coldplay", hints, emptyList(), emptyList()).any { it.key == "w:coldplay" })
        assertEquals("its whole name typed: first", "i:yt:fix", searchRows("fix you", hints, emptyList(), emptyList()).first().key)
        assertEquals("nothing loaded yet: Enter still works", listOf("all"), searchRows("cold", null, emptyList(), emptyList()).map { it.key })
    }

    @Test fun picksAreKeptNewestFirstAndCleared() {
        val dir = Files.createTempDirectory("nocturne-picks").toFile()
        val store = LocalStore(Context(File(dir, "files").apply { mkdirs() }, File(dir, "cache").apply { mkdirs() }))
        store.addSearchPick(SearchPick(track = fixYou)); store.addSearchPick(SearchPick(ref = coldplay)); store.addSearchPick(SearchPick(track = fixYou))
        assertEquals(listOf("yt:fix", "ytm:UCcold"), store.state.value.searchPicks.map { it.id })
        store.removeSearchPick("yt:fix")
        assertEquals(listOf("ytm:UCcold"), store.state.value.searchPicks.map { it.id })
        repeat(20) { store.addSearchPick(SearchPick(track = Track("yt:$it", "L$it", listOf("A")))) }
        assertEquals(12, store.state.value.searchPicks.size)
        store.addSearch("tulus"); store.clearSearches()
        assertTrue(store.state.value.searchPicks.isEmpty() && store.state.value.searchHistory.isEmpty())
    }

    private val field = "Cari lagu, artis, atau album"
    private val search = SearchState()
    private val did = ArrayList<String>()
    private var fails by mutableStateOf(false)

    @Test fun typeAndChooseWithTheKeyboard() = box { shot ->
        onNodeWithContentDescription(field).performClick()
        onNodeWithText("Jelajahi suasana dan genre").assertExists()
        onNodeWithContentDescription(field).performTextInput("cold")
        waitUntil(timeoutMillis = 3000) { onAllNodesWithText("Fix You").fetchSemanticsNodes().isNotEmpty() }
        shot("cari-saran")
        key(Key.DirectionDown, 3)
        assertEquals("i:ytm:UCcold", search.selected)
        shot("cari-terpilih")
        key(Key.Enter); assertEquals("i:ytm:UCcold play=false", did.last())
        key(Key.DirectionDown) // the panel closed: the first press opens it again
        key(Key.DirectionDown, 3)
        onNodeWithContentDescription(field).performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        assertEquals("i:ytm:UCcold play=true", did.last())
        key(Key.DirectionDown); key(Key.Enter)
        assertEquals("no line chosen: the full search", "all play=false", did.last())
    }

    @Test fun escapeGoesBackOneStepAtATime() = box { _ ->
        onNodeWithContentDescription(field).performClick()
        onNodeWithContentDescription(field).performTextInput("cold")
        waitUntil(timeoutMillis = 3000) { search.rows.size > 1 }
        key(Key.DirectionDown); assertEquals("w:coldplay", search.selected)
        key(Key.DirectionUp); assertEquals("back in the text", null, search.selected)
        key(Key.DirectionDown)
        key(Key.Escape); assertEquals(null, search.selected); assertEquals("cold", search.query)
        key(Key.Escape); assertEquals("", search.query); assertTrue(search.open)
        key(Key.Escape); assertFalse(search.open); assertFalse(search.focused)
    }

    @Test fun theMouseChoosesClosesAndKeepsTheText() = box { _ ->
        onNodeWithContentDescription(field).performClick()
        onNodeWithContentDescription(field).performTextInput("cold")
        waitUntil(timeoutMillis = 3000) { onAllNodesWithText("Fix You").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Fix You").performClick()
        assertEquals("i:yt:fix play=false", did.last())
        assertEquals("cold", search.query)
        onNodeWithContentDescription(field).performClick()
        assertTrue("a click opens it again with the text still there", search.open); assertEquals("cold", search.query)
        onRoot().performMouseInput { click(Offset(700f, 580f)) }
        assertFalse("a click elsewhere closes it", search.open)
        // Ctrl K: everything selected, so typing replaces it.
        search.focusTick++; waitForIdle()
        onNodeWithContentDescription(field).performTextInput("tulus")
        assertEquals("tulus", search.query)
    }

    @Test fun offlineSaysSoAndEnterStillSearches() = box { shot ->
        fails = true
        onNodeWithContentDescription(field).performClick()
        onNodeWithContentDescription(field).performTextInput("tulus")
        waitUntil(timeoutMillis = 3000) { search.hintsFailed }
        waitForIdle(); shot("cari-offline")
        onNodeWithText("Saran tidak bisa dimuat. Periksa koneksi internetmu.").assertExists()
        key(Key.Enter); assertEquals("all play=false", did.last())
    }

    @Test fun inTheLightTheme() = box(ThemeMode.LIGHT) { shot ->
        onNodeWithContentDescription(field).performClick()
        onNodeWithContentDescription(field).performTextInput("cold")
        waitUntil(timeoutMillis = 3000) { onAllNodesWithText("Fix You").fetchSemanticsNodes().isNotEmpty() }
        key(Key.DirectionDown, 3); shot("cari-terang")
        assertEquals("i:ytm:UCcold", search.selected)
    }

    private fun DesktopComposeUiTest.key(k: Key, times: Int = 1) {
        onNodeWithContentDescription(field).performKeyInput { repeat(times) { pressKey(k) } }
        waitForIdle()
    }

    private fun box(mode: ThemeMode = ThemeMode.DARK, test: DesktopComposeUiTest.((String) -> Unit) -> Unit) = runDesktopComposeUiTest(width = 760, height = 620) {
        Lang.apply("ID")
        val ctx = context()
        setContent {
            CompositionLocalProvider(LocalContext provides ctx) {
                SpooteerTheme(mode) {
                    Box(Modifier.fillMaxSize().background(Dk.Window).outside()) {
                        SearchHintsLoader(search) { if (fails) error("offline") else hints }
                        val rows = searchRows(search.query, search.hints, emptyList(), emptyList())
                        SideEffect { search.rows = rows }
                        val pick: (SearchRow, Boolean) -> Unit = { r, play -> did += "${r.key} play=$play"; search.close() }
                        SearchField(search, Modifier.padding(14.dp).width(204.dp), pick)
                        if (search.open) SearchPanel(search, pick, {}, {}, Modifier.offset(14.dp, 60.dp))
                    }
                }
            }
        }
        test { shot(it) }
    }

    /** As in the main window: presses reach [SearchState.pressedAt] first. */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun Modifier.outside() = onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) { e -> search.pressedAt(e.changes.first().position) }

    private fun context(): Context {
        val dir = Files.createTempDirectory("nocturne-search").toFile()
        return Context(File(dir, "files").apply { mkdirs() }, File(dir, "cache").apply { mkdirs() })
    }

    private fun DesktopComposeUiTest.shot(name: String) {
        System.getenv("NOCTURNE_SHOTS")?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "$name.png")) }
    }

    /** The whole window with YouTube Music's real answers (only with NOCTURNE_SHOTS set). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun wholeWindowLive() {
        assumeTrue(System.getenv("NOCTURNE_SHOTS") != null)
        // The test clicks from its own thread; navigation only accepts the main one.
        kotlinx.coroutines.Dispatchers.setMain(kotlinx.coroutines.Dispatchers.Unconfined)
        runDesktopComposeUiTest(width = 1400, height = 860) {
            Lang.apply("ID")
            val ctx = context()
            val c = AppContainer(ctx); DesktopApp.container = c
            val nav = DesktopNav()
            val owner = object : androidx.lifecycle.LifecycleOwner, androidx.lifecycle.ViewModelStoreOwner {
                val registry = androidx.lifecycle.LifecycleRegistry.createUnsafe(this).apply { currentState = androidx.lifecycle.Lifecycle.State.RESUMED }
                override val lifecycle: androidx.lifecycle.Lifecycle get() = registry
                override val viewModelStore = androidx.lifecycle.ViewModelStore()
            }
            val player = dev.spooteer.playback.PlayerController(ctx)
            setContent {
                CompositionLocalProvider(
                    LocalContext provides ctx,
                    androidx.lifecycle.compose.LocalLifecycleOwner provides owner,
                    androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner provides owner,
                ) { SpooteerTheme(ThemeMode.DARK) { DesktopRoot(player, nav) } }
            }
            fun route() = nav.nav!!.currentBackStackEntry?.destination?.route
            fun seen(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
            onNodeWithContentDescription(field).performClick()
            waitForIdle(); assertEquals("clicking the field leaves the page alone", "home", route())
            onNodeWithContentDescription(field).performTextInput("fix you")
            waitUntil(timeoutMillis = 15_000) { seen("Lagu • Coldplay") }
            Thread.sleep(2500); waitForIdle()
            assertEquals("home", route())
            shot("jendela-saran")
            onNodeWithContentDescription(field).performKeyInput { pressKey(Key.Enter) }
            waitUntil(timeoutMillis = 15_000) { seen("Paling cocok") }
            Thread.sleep(2500); waitForIdle()
            assertEquals("search", route())
            assertTrue("a song is the best match for a song's title", seen("Paling cocok · Lagu"))
            shot("jendela-hasil")
            onNodeWithContentDescription(field).performClick(); waitForIdle()
            assertTrue("the results stay while the panel is open", seen("Paling cocok"))
            assertTrue(dev.spooteer.ui.screens.Typing.active)
            onRoot().performMouseInput { click(Offset(1200f, 700f)) }; waitForIdle()
            assertFalse("a click next to it closes the panel", seen("Semua hasil untuk"))
            assertFalse("and Space plays or pauses again", dev.spooteer.ui.screens.Typing.active)
            onNodeWithText("Riwayat").performClick(); waitForIdle()
            assertEquals("history", route())
            assertFalse("another page starts with an empty field", onAllNodesWithText("fix you").fetchSemanticsNodes().isNotEmpty())
            nav.focusSearch!!(); waitForIdle()
            shot("jendela-riwayat")
            assertTrue("the search is offered again", seen("fix you"))
        }
    }
}
