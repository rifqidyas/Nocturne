package dev.spooteer

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import dev.spooteer.data.model.Track
import dev.spooteer.data.together.ListenNote
import dev.spooteer.data.together.TogetherEnd
import dev.spooteer.data.together.TogetherState
import dev.spooteer.i18n.Lang
import dev.spooteer.ui.desktop.Dk
import dev.spooteer.ui.desktop.TogetherContent
import dev.spooteer.ui.theme.SpooteerTheme
import dev.spooteer.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO

/** The Windows page of "Dengar bersama". Pictures of each state: set NOCTURNE_SHOTS to a folder. */
@OptIn(ExperimentalTestApi::class)
class TogetherPageTest {
    private var state by mutableStateOf<TogetherState>(TogetherState.Idle)
    private val did = ArrayList<String>()

    @Test fun startJoinAndLeave() = page(ThemeMode.DARK) { shot ->
        shot("mulai")
        onNodeWithContentDescription("Kode sesi").performTextInput("abc-23")
        onNodeWithContentDescription("Kode sesi").performKeyInput { pressKey(Key.Enter) }
        onNodeWithText("Gabung").performClick()
        assertEquals("a code that isn't complete does nothing", emptyList<String>(), did)
        onNodeWithContentDescription("Kode sesi").performTextInput("4")
        onNodeWithContentDescription("Kode sesi").performKeyInput { pressKey(Key.Enter) }
        onNodeWithText("Gabung").performClick()
        assertEquals(listOf("join ABC234", "join ABC234"), did)
        state = TogetherState.Ended(TogetherEnd.NOT_FOUND); waitForIdle()
        onNodeWithText("Tidak ada sesi dengan kode itu. Periksa lagi kodenya.").assertIsDisplayed()
        shot("salah-kode")
        state = TogetherState.Hosting("ABC234", 2, true); waitForIdle()
        onNodeWithText("ABC 234").assertIsDisplayed(); onNodeWithText("2 teman bergabung").assertIsDisplayed()
        shot("membuat")
        onNodeWithText("Akhiri sesi").performClick()
        state = TogetherState.Listening("ABC234", Track("yt:a", "Lagu yang judulnya cukup panjang untuk dilihat", listOf("Artis A", "Artis B")), true, 2, note = ListenNote.PAUSED_HERE); waitForIdle()
        onNodeWithText("3 orang mendengarkan").assertIsDisplayed()
        shot("ikut")
        onNodeWithText("Keluar dari sesi").performClick()
        assertEquals(listOf("stop", "stop"), did.drop(2))
    }

    @Test fun inTheLightTheme() = page(ThemeMode.LIGHT) { shot -> shot("terang-mulai"); state = TogetherState.Hosting("ABC234", 0, true); waitForIdle(); shot("terang-membuat") }

    private fun page(mode: ThemeMode, test: androidx.compose.ui.test.DesktopComposeUiTest.((String) -> Unit) -> Unit) = runDesktopComposeUiTest(width = 760, height = 620) {
        Lang.apply("ID")
        val dir = Files.createTempDirectory("nocturne-page").toFile()
        val ctx = Context(File(dir, "files").apply { mkdirs() }, File(dir, "cache").apply { mkdirs() })
        DesktopApp.container = AppContainer(ctx)
        setContent {
            CompositionLocalProvider(LocalContext provides ctx) {
                SpooteerTheme(mode) { Box(Modifier.fillMaxSize().background(Dk.Window)) { TogetherContent(state, { did += "host" }, { did += "join $it" }, { did += "stop" }) } }
            }
        }
        test { name -> System.getenv("NOCTURNE_SHOTS")?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "$name.png")) } }
    }
}
