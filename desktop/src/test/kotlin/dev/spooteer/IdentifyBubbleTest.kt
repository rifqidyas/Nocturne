package dev.spooteer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import dev.spooteer.data.recognize.IdentifyState
import dev.spooteer.data.recognize.RecognizedSong
import dev.spooteer.i18n.Lang
import dev.spooteer.ui.components.IdentifyBubble
import dev.spooteer.ui.components.IdentifyElsewhereCard
import dev.spooteer.ui.theme.Sp
import dev.spooteer.ui.theme.SpooteerTheme
import dev.spooteer.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/** The small icon over other apps (phone only; drawn here because the screen parts are shared). Pictures: NOCTURNE_SHOTS. */
@OptIn(ExperimentalTestApi::class)
class IdentifyBubbleTest {
    private val did = ArrayList<String>()
    private val song = RecognizedSong("Judul lagu yang cukup panjang sampai dua baris", "Nama Artis", at = 1)

    @Test fun iconAndCard() { for (mode in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) runDesktopComposeUiTest(width = 720, height = 640) {
        Lang.apply("ID"); did.clear()
        setContent {
            SpooteerTheme(mode) {
                Row(Modifier.fillMaxSize().background(Color(0xFF8A8F98))) {
                    Column(Modifier.width(340.dp).padding(8.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        @androidx.compose.runtime.Composable fun bubble(s: IdentifyState, right: Boolean = true) =
                            IdentifyBubble(s, right, talking = true, calm = true, onTap = { did += "tap" }, onPlay = { did += "play ${it.artist}" }, onOpen = { did += "open" })
                        bubble(IdentifyState.Ready); bubble(IdentifyState.Waiting); bubble(IdentifyState.Listening(5.2f, mic = false))
                        bubble(IdentifyState.Problem(IdentifyState.Problem.Kind.NOT_FOUND_MIC)); bubble(IdentifyState.Found(song)); bubble(IdentifyState.Listening(3f, mic = true), right = false)
                    }
                    Column(Modifier.width(372.dp).fillMaxSize().background(Sp.Bg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        IdentifyElsewhereCard(IdentifyState.Off, { did += "on" }, { did += "off" })
                        IdentifyElsewhereCard(IdentifyState.Ready, { did += "on" }, { did += "off" })
                    }
                }
            }
        }
        System.getenv("NOCTURNE_SHOTS")?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "ikon-$mode.png")) }
        onAllNodesWithContentDescription("Kenali musik").onFirst().performClick()
        onNodeWithText("Putar di Nocturne").performClick()
        onNodeWithText(song.title).performClick()
        onNodeWithText("Nyalakan").performClick(); onNodeWithText("Matikan").performClick()
        assertEquals(listOf("tap", "play Nama Artis", "open", "on", "off"), did)
        onAllNodesWithText("Mendengarkan… 5 dtk").fetchSemanticsNodes().let { assertEquals(1, it.size) }
    } }
}
