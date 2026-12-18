package dev.spooteer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import dev.spooteer.data.local.AppSettings
import dev.spooteer.i18n.Lang
import dev.spooteer.ui.components.PalettePicker
import dev.spooteer.ui.components.ThemePicker
import dev.spooteer.ui.theme.PalettePreview
import dev.spooteer.ui.theme.Palettes
import dev.spooteer.ui.theme.Sp
import dev.spooteer.ui.theme.SpooteerTheme
import dev.spooteer.ui.theme.mode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Tampilan" used by hand: theme, palettes, the wheel, saved colours. */
@OptIn(ExperimentalTestApi::class)
class PaletteUiTest {
    private var settings by mutableStateOf(AppSettings(themeMode = "DARK"))
    private var accent = Color.Unspecified

    @After fun clean() { PalettePreview.id = null }

    private fun page(test: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(700, 1300) {
        Lang.apply("ID")
        setContent {
            SpooteerTheme(settings) {
                val a = Sp.Accent
                SideEffect { accent = a }
                Column(Modifier.size(700.dp, 1300.dp).verticalScroll(rememberScrollState())) {
                    ThemePicker(settings, { f -> settings = f(settings) })
                    PalettePicker(settings, { f -> settings = f(settings) })
                }
            }
        }
        test()
    }

    private fun ComposeUiTest.choose(name: String) { onNode(hasText(name) and isSelectable()).performScrollTo().performClick(); waitForIdle() }

    @Test fun themeAndPaletteDoNotTouchEachOther() = page {
        choose("Emas")
        assertEquals("gold" to "DARK", settings.palette to settings.themeMode)
        val dark = accent
        choose("Terang")
        assertEquals("gold" to "LIGHT", settings.palette to settings.themeMode)
        assertNotEquals("another lightness for the light theme", dark, accent)
        choose("Monokrom")
        assertEquals("the palette is kept", "gold", settings.palette)
        assertEquals(Color(0xFFF2F2F2), accent)
        choose("Gelap")
        assertEquals(dark, accent)
        onNode(hasText("Emas") and isSelectable()).assertIsSelected()
    }

    @Test fun choosingAColourLeavesMonochrome() = page {
        choose("Monokrom")
        choose("Toska")
        assertEquals("teal" to "DARK", settings.palette to settings.themeMode)
    }

    @Test fun everyPaletteCanBeChosen() = page {
        onNodeWithText("Semua palet (42)").performScrollTo().performClick()
        for (p in Palettes.all.filter { it.id in listOf("sapphire", "olive", "sand", "lavender", "polar") }) { choose(p.name); assertEquals(p.id, settings.palette) }
        onNodeWithText("Tampilkan lebih sedikit").performScrollTo().performClick()
        onNode(hasText("Kutub") and isSelectable()).assertIsSelected() // still in view
    }

    @Test fun draggingTheWheelShowsTheColourAndKeepsIt() = page {
        val wheel = onNodeWithContentDescription("Roda warna").performScrollTo()
        wheel.performMouseInput { moveTo(center + Offset(60f, 0f)); press(); moveTo(center + Offset(0f, 70f)) }
        waitForIdle()
        assertNotNull("shown while dragging", PalettePreview.id)
        assertEquals("not saved yet", "nocturne", settings.palette)
        val shown = accent
        wheel.performMouseInput { release() }
        waitForIdle()
        assertNull(PalettePreview.id)
        assertEquals(shown, accent)
        // Straight down is hue 90.
        val c = Palettes.wheelColors(settings.palette)!!.single()
        assertEquals(90f, c.hue, 2f)
        assertTrue("$c", c.chroma in 0.08f..0.19f)
    }

    @Test fun arrowKeysMoveThePoint() = page {
        settings = settings.copy(palette = "c:100,0.100")
        waitForIdle()
        onNodeWithContentDescription("Roda warna").performScrollTo().performMouseInput { moveTo(center); press(); release() }
        waitForIdle()
        // The wheel follows a palette that was chosen meanwhile.
        val before = Palettes.wheelColors(settings.palette)!!.single()
        assertEquals(0f, before.chroma, 0.001f)
        repeat(3) { onNodeWithContentDescription("Roda warna").performKeyInput { pressKey(Key.DirectionUp) }; waitForIdle() }
        assertEquals(before.chroma + 0.03f, Palettes.wheelColors(settings.palette)!!.single().chroma, 0.006f)
    }

    @Test fun twoColoursCodeAndSaving() = page {
        onNodeWithText("Dua warna").performScrollTo().performClick(); waitForIdle()
        assertEquals(2, Palettes.wheelColors(settings.palette)!!.size)
        onNode(hasText("Satu warna") and isSelectable()).performClick(); waitForIdle()
        assertEquals(1, Palettes.wheelColors(settings.palette)!!.size)

        val field = onNode(hasText("Kode warna"))
        field.performScrollTo().performTextReplacement("#zzz")
        onNodeWithText("Pakai").performClick(); waitForIdle()
        onNodeWithText("Contoh: #FF8800").assertExists()
        onNode(hasText("Kode warna")).performTextReplacement("#FF8800")
        onNodeWithText("Pakai").performClick(); waitForIdle()
        assertEquals(58f, Palettes.wheelColors(settings.palette)!!.single().hue, 5f)

        onNodeWithText("Simpan palet ini").performScrollTo().performClick(); waitForIdle()
        onNodeWithText("Simpan").performClick(); waitForIdle()
        assertEquals(listOf("Paletku 1"), settings.savedPalettes.map { it.name })
        val own = settings.palette
        choose("Hijau")
        choose("Paletku 1")
        assertEquals(own, settings.palette)
        onNodeWithText("Hapus \"Paletku 1\"").performScrollTo().performClick(); waitForIdle()
        assertTrue(settings.savedPalettes.isEmpty())
        assertEquals("the colour stays in use", own, settings.palette)
        assertEquals("DARK", settings.mode.name)
    }
}
