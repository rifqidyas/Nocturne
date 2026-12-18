package dev.spooteer

import androidx.compose.ui.graphics.Color
import dev.spooteer.data.local.AppSettings
import dev.spooteer.data.local.SavedPalette
import dev.spooteer.ui.theme.DarkSpColors
import dev.spooteer.ui.theme.LightSpColors
import dev.spooteer.ui.theme.MonoSpColors
import dev.spooteer.ui.theme.Oklch
import dev.spooteer.ui.theme.Palettes
import dev.spooteer.ui.theme.SpColors
import dev.spooteer.ui.theme.ThemeMode
import dev.spooteer.ui.theme.Tone
import dev.spooteer.ui.theme.WheelColor
import dev.spooteer.ui.theme.mode
import dev.spooteer.ui.theme.paletteId
import dev.spooteer.ui.theme.spColors
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class PaletteTest {
    private fun luminance(c: Color): Double {
        fun f(v: Float) = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * f(c.red) + 0.7152 * f(c.green) + 0.0722 * f(c.blue)
    }

    private fun contrast(a: Color, b: Color): Double =
        luminance(a).let { x -> luminance(b).let { y -> (max(x, y) + 0.05) / (min(x, y) + 0.05) } }

    /** Text that has to be readable (WCAG AA, 4.5:1), wherever the app puts it. */
    private fun check(name: String, c: SpColors) {
        fun need(what: String, text: Color, on: Color) {
            val r = contrast(text, on)
            assertTrue("$name, ${if (c.isDark) "dark" else "light"}: $what is %.2f:1".format(r), r >= 4.5)
        }
        for ((where, bg) in listOf("background" to c.bg, "bar" to c.elevated, "card" to c.card, "high card" to c.cardHigh)) {
            need("text on $where", c.text, bg)
            need("dim text on $where", c.textDim, bg)
            need("muted text on $where", c.textMuted, bg)
            need("accent on $where", c.accent, bg)
        }
        need("text on the accent", c.onAccent, c.accent)
        c.primary.forEach { need("text on a main button", c.onPrimary, it) }
        if (c.tone != Tone.Original) for (blue in listOf(0xFF0D47A1, 0xFF2C5EAD, 0xFF1591DC, 0xFF2A86D6, 0xFF14708A, 0xFF16808C)) {
            need("white on a tile", Color.White, c.tone.tile(Color(blue)))
            need("white on a tile", Color.White, c.tone.tile(Color(blue), second = true))
        }
    }

    @Test fun everyPaletteIsReadableInBothThemes() {
        Palettes.all.forEach { p -> check(p.id, spColors(dark = true, p.tone)); check(p.id, spColors(dark = false, p.tone)) }
        check("mono", MonoSpColors)
    }

    @Test fun theWholeWheelIsReadable() {
        for (h in 0 until 360 step 6) for (c in listOf(0f, 0.04f, 0.1f, 0.15f, 0.2f)) {
            val tone = Palettes.tone(Palettes.custom(WheelColor(h.toFloat(), c), WheelColor((h + 180f) % 360f, 0.2f - c)))
            check("$h/$c", spColors(dark = true, tone)); check("$h/$c", spColors(dark = false, tone))
        }
    }

    @Test fun nocturnesBlueIsExactlyAsDesigned() {
        assertEquals(DarkSpColors, spColors(dark = true, Palettes.tone(Palettes.DEFAULT)))
        assertEquals(LightSpColors, spColors(dark = false, Palettes.tone(Palettes.DEFAULT)))
        val blue = Color(0xFF173E73)
        assertEquals(blue, Tone.Original.shade(blue))
    }

    @Test fun monochromeHasNoColour() {
        fun grey(c: Color) = abs(c.red - c.green) < 0.01f && abs(c.green - c.blue) < 0.01f
        with(MonoSpColors) { (listOf(bg, elevated, card, cardHigh, accent, accentDark, text, textDim, textMuted, divider, onAccent, aqua, onPrimary) + glow + primary) }
            .forEach { assertTrue("$it", grey(it)) }
        for (c in listOf(0xFF173E73, 0xFFB3261E, 0xFF5BE3A1)) assertTrue(grey(Tone.Mono.shade(Color(c))))
        assertTrue(grey(Tone.Mono.art(Color(0xFFCC3344))))
    }

    @Test fun palettesChangeBluesOnly() {
        val red = Palettes.tone("red")
        val (l, _, h) = Oklch.of(red.shade(Color(0xFF173E73))).toList()
        assertTrue("hue $h", h < 60f || h > 330f)
        assertEquals("as light as before", Oklch.of(Color(0xFF173E73))[0], l, 0.02f)
        // White glass, a warning red and the green "connected" dot keep their meaning; alpha stays.
        for (c in listOf(0x12FFFFFFL, 0xFFB3261E, 0xFF3DDC84, 0xFFC98A2E)) assertEquals(Color(c), red.shade(Color(c)))
        assertEquals(Color(0x1AA0E9FF).alpha, red.shade(Color(0x1AA0E9FF)).alpha, 0.001f)
        assertEquals(Color(0xFFCC3344), red.art(Color(0xFFCC3344)))
        // Two colours: the second one is really another.
        val aurora = Palettes.tone("aurora")
        assertTrue(abs(Oklch.of(aurora.shade(Color(0xFF2A86D6)))[2] - Oklch.of(aurora.shade(Color(0xFF2A86D6), second = true))[2]) > 60f)
    }

    @Test fun idsSurviveSavingAndDamage() {
        val id = Palettes.custom(WheelColor(295f, 0.15f), WheelColor(20f, 0.08f))
        assertEquals("c:295,0.150;20,0.080", id)
        assertEquals(listOf(WheelColor(295f, 0.15f), WheelColor(20f, 0.08f)), Palettes.wheelColors(id))
        assertEquals("c:0,0.100", Palettes.custom(WheelColor(360f, 0.1f), null))
        for (bad in listOf("", "c:", "c:1", "c:NaN,0.1", "c:10,9", "c:400,0.1", "c:1,0.1;2,0.1;3,0.1", "c:a,b", "from-a-newer-version", "nocturne"))
            assertNull(bad, Palettes.wheelColors(bad))
        assertEquals(Tone.Original, Palettes.tone("from-a-newer-version"))
        assertEquals(Tone.Original, Palettes.tone("c:oops"))
        assertEquals("ids are unique", Palettes.all.size, Palettes.all.map { it.id }.toSet().size)
        assertEquals(42, Palettes.all.size)
        assertEquals(8, Palettes.popular.size)
    }

    @Test fun colourCodes() {
        for (bad in listOf("", "#12345", "#GG8800", "1234567", "-12345", "+12345")) assertNull(bad, WheelColor.parse(bad))
        val orange = WheelColor.parse(" #ff8800 ")
        assertNotNull(orange)
        assertEquals(58f, orange!!.hue, 5f)
        assertEquals(orange, WheelColor.parse("FF8800"))
        assertEquals(0f, WheelColor.parse("#808080")!!.chroma, 0.005f)
        // The colour shown for a point leads back to about the same point.
        val p = WheelColor(150f, 0.1f)
        val back = WheelColor.parse(Palettes.code(p.color))!!
        assertEquals(p.hue, back.hue, 2f); assertEquals(p.chroma, back.chroma, 0.01f)
    }

    @Test fun themeAndPaletteAreSeparateSettings() {
        val json = Json { ignoreUnknownKeys = true }
        // Settings saved before the palettes existed: same look as before.
        val old = json.decodeFromString(AppSettings.serializer(), """{"themeMode":"DARK"}""")
        assertEquals(ThemeMode.DARK, old.mode)
        assertEquals(Palettes.DEFAULT, old.paletteId)
        val mono = old.copy(palette = "gold", themeMode = "MONO", savedPalettes = listOf(SavedPalette("Punyaku", "c:10,0.100")))
        val back = json.decodeFromString(AppSettings.serializer(), json.encodeToString(AppSettings.serializer(), mono))
        assertEquals(mono, back)
        assertEquals("kept for when the theme changes", "gold", back.paletteId)
        assertEquals("Punyaku", Palettes.name("c:10,0.100", back.savedPalettes))
        assertEquals(ThemeMode.SYSTEM, old.copy(themeMode = "SOMETHING").mode)
    }
}
