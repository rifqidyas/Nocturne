package dev.spooteer.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.spooteer.data.local.SavedPalette
import dev.spooteer.i18n.tr
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * OKLCH: lightness (0..1), chroma (0 = grey … 0.2 = strong) and hue (degrees). Two colours with
 * the same lightness here look equally bright, so a palette can change hue and chroma while
 * text stays as readable as it was.
 */
object Oklch {
    /** [c] is lowered until the screen can show the colour. */
    fun color(l: Float, c: Float, h: Float, alpha: Float = 1f): Color {
        var chroma = c.coerceAtLeast(0f).toDouble()
        while (true) {
            val rgb = linear(l.toDouble(), chroma, h.toDouble())
            if (chroma < 0.005 || rgb.all { it in -0.001..1.001 }) {
                return Color(encode(rgb[0]), encode(rgb[1]), encode(rgb[2]), alpha)
            }
            chroma -= 0.004
        }
    }

    /** [lightness, chroma, hue] of a colour. */
    fun of(color: Color): FloatArray {
        val r = decode(color.red); val g = decode(color.green); val b = decode(color.blue)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459945 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val bb = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        val hue = Math.toDegrees(atan2(bb, a)).let { if (it < 0) it + 360 else it }
        return floatArrayOf((0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s).toFloat(), hypot(a, bb).toFloat(), hue.toFloat())
    }

    private fun linear(l: Double, c: Double, h: Double): DoubleArray {
        val a = c * cos(Math.toRadians(h)); val b = c * sin(Math.toRadians(h))
        val x = (l + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val y = (l - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val z = (l - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        return doubleArrayOf(
            4.0767416621 * x - 3.3077115913 * y + 0.2309699292 * z,
            -1.2684380046 * x + 2.6097574011 * y - 0.3413193965 * z,
            -0.0041960863 * x - 0.7034186147 * y + 1.7076147010 * z,
        )
    }

    private fun encode(v: Double): Float {
        val x = v.coerceIn(0.0, 1.0)
        return (if (x <= 0.0031308) 12.92 * x else 1.055 * x.pow(1 / 2.4) - 0.055).toFloat().coerceIn(0f, 1f)
    }

    private fun decode(v: Float): Double = if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
}

/** A colour on the wheel: the angle and the distance from the middle. How light it gets is up to the theme. */
@Immutable
data class WheelColor(val hue: Float, val chroma: Float) {
    /** As shown on the wheel and in swatches. */
    val color: Color get() = Oklch.color(0.78f, chroma, hue)

    companion object {
        const val MAX_CHROMA = 0.2f

        /** "#FF8800" (with or without #) -> its place on the wheel; null: not a colour code. */
        fun parse(code: String): WheelColor? {
            val hex = code.trim().removePrefix("#")
            if (hex.length != 6 || hex.any { it !in '0'..'9' && it.lowercaseChar() !in 'a'..'f' }) return null
            val (_, c, h) = Oklch.of(Color(0xFF000000 or hex.toLong(16))).toList()
            return WheelColor(h, c.coerceAtMost(MAX_CHROMA))
        }
    }
}

/**
 * What a palette does to Nocturne's own blues. Every screen names its colours in those blues
 * ([Sp.shade]); a palette keeps how light each of them is and swaps hue and strength.
 */
@Immutable
sealed interface Tone {
    /** "Biru Nocturne": the colours as they were designed. */
    data object Original : Tone

    /** "Monokrom": black, white and greys only. */
    data object Mono : Tone

    /** [lightness]: of the accent in the dark theme. [second]: the other end of gradients. */
    data class Of(val main: WheelColor, val lightness: Float = 0.78f, val second: WheelColor? = null) : Tone

    /** [color] in this palette; [second]: use the palette's second colour if it has one. */
    fun shade(color: Color, second: Boolean = false): Color {
        if (this is Original) return color
        val key = Triple(this, color.toArgb(), second)
        cache[key]?.let { return it }
        val (l, c, h) = Oklch.of(color).toList()
        val out = when {
            this is Mono -> Oklch.color(l, 0f, 0f, color.alpha)
            // White, black and greys stay; so do colours with a meaning of their own (red, amber, green).
            c < 0.004f || h !in BLUES -> color
            else -> {
                val w = (this as Of).let { if (second && it.second != null) it.second else it.main }
                // Neighbouring blues stay neighbours in the new colour.
                val hue = w.hue + (h - BASE_HUE).coerceIn(-30f, 30f)
                // Near-black surfaces take half of it: a dark red or olive looks far stronger than the dark blue did.
                val strength = (w.chroma / BASE_CHROMA).coerceAtMost(1.25f) * if (l < 0.3f) 0.5f else 1f
                Oklch.color(l, c * strength, hue, color.alpha)
            }
        }
        if (cache.size > 4_000) cache.clear() // dragging on the wheel tries many palettes
        cache[key] = out
        return out
    }

    /** A colour taken from an album cover: grey in Monokrom, untouched otherwise. */
    fun art(color: Color): Color = if (this is Mono) shade(color) else color

    /** Behind white text: dark enough for any hue. */
    fun tile(color: Color, second: Boolean = false): Color {
        if (this is Original) return color
        val (l, c, h) = Oklch.of(shade(color, second)).toList()
        return Oklch.color(if (this is Mono) l * 0.62f else l.coerceAtMost(0.5f), c, h, color.alpha)
    }

    private companion object {
        const val BASE_HUE = 244f
        const val BASE_CHROMA = 0.14f
        val BLUES = 185f..290f
        val cache = ConcurrentHashMap<Triple<Tone, Int, Boolean>, Color>()
    }
}

enum class PaletteGroup {
    BLUE, GREEN, WARM, PINK, DUO;

    val title: String get() = when (this) {
        BLUE -> tr("Biru", "Blue")
        GREEN -> tr("Hijau", "Green")
        WARM -> tr("Hangat", "Warm")
        PINK -> tr("Merah muda dan ungu", "Pink and purple")
        DUO -> tr("Dua warna", "Two colours")
    }
}

@Immutable
class Palette(val id: String, private val nameId: String, private val nameEn: String, val group: PaletteGroup, val tone: Tone) {
    val name: String get() = tr(nameId, nameEn)

    /** The one or two colours of its swatch. */
    val swatch: List<Color> get() = tone.swatch()
}

fun Tone.swatch(): List<Color> = when (this) {
    Tone.Original -> listOf(Color(0xFF4BB8FA))
    Tone.Mono -> listOf(Color(0xFFF2F2F2))
    is Tone.Of -> listOfNotNull(Oklch.color(lightness, main.chroma, main.hue), second?.color)
}

/**
 * The palettes to choose from, and the ids saved in the settings: a palette's own id,
 * "c:295,0.150" for a colour from the wheel, "c:295,0.150;20,0.150" for two.
 */
object Palettes {
    const val DEFAULT = "nocturne"
    /** Android 12+: from the wallpaper. Stored as its own setting (dynamicColor) since before the palettes. */
    const val WALLPAPER = "wallpaper"
    const val MAX_SAVED = 10

    private fun p(id: String, nameId: String, nameEn: String, group: PaletteGroup, h: Int, c: Float, l: Float, h2: Int? = null) =
        Palette(id, nameId, nameEn, group, Tone.Of(WheelColor(h.toFloat(), c), l, h2?.let { WheelColor(it.toFloat(), 0.14f) }))

    val all: List<Palette> = with(PaletteGroup.BLUE) {
        listOf(
            Palette(DEFAULT, "Biru Nocturne", "Nocturne blue", this, Tone.Original),
            p("sapphire", "Safir", "Sapphire", this, 265, 0.16f, 0.72f),
            p("indigo", "Nila", "Indigo", this, 278, 0.15f, 0.68f),
            p("sky", "Langit", "Sky", this, 212, 0.12f, 0.83f),
            p("turquoise", "Pirus", "Turquoise", this, 200, 0.11f, 0.72f),
            p("teal", "Toska", "Teal", this, 183, 0.12f, 0.77f),
            p("steel", "Baja", "Steel", this, 245, 0.035f, 0.77f),
        )
    } + with(PaletteGroup.GREEN) {
        listOf(
            p("mint", "Mint", "Mint", this, 162, 0.11f, 0.86f),
            p("emerald", "Zamrud", "Emerald", this, 158, 0.14f, 0.68f),
            p("green", "Hijau", "Green", this, 148, 0.16f, 0.76f),
            p("lime", "Limau", "Lime", this, 122, 0.18f, 0.86f),
            p("moss", "Lumut", "Moss", this, 125, 0.07f, 0.74f),
            p("olive", "Zaitun", "Olive", this, 108, 0.10f, 0.72f),
        )
    } + with(PaletteGroup.WARM) {
        listOf(
            p("gold", "Emas", "Gold", this, 88, 0.15f, 0.84f),
            p("honey", "Madu", "Honey", this, 75, 0.14f, 0.76f),
            p("orange", "Jingga", "Orange", this, 60, 0.15f, 0.79f),
            p("coral", "Koral", "Coral", this, 32, 0.15f, 0.75f),
            p("red", "Merah", "Red", this, 20, 0.19f, 0.69f),
            p("brick", "Bata", "Brick", this, 42, 0.085f, 0.70f),
            p("coffee", "Kopi", "Coffee", this, 68, 0.06f, 0.76f),
            p("peach", "Persik", "Peach", this, 52, 0.085f, 0.87f),
            p("sand", "Pasir", "Sand", this, 88, 0.05f, 0.88f),
        )
    } + with(PaletteGroup.PINK) {
        listOf(
            p("sakura", "Sakura", "Sakura", this, 358, 0.07f, 0.88f),
            p("pink", "Merah muda", "Pink", this, 0, 0.14f, 0.80f),
            p("rose", "Mawar", "Rose", this, 8, 0.15f, 0.70f),
            p("magenta", "Magenta", "Magenta", this, 335, 0.20f, 0.72f),
            p("plum", "Plum", "Plum", this, 330, 0.09f, 0.70f),
            p("orchid", "Anggrek", "Orchid", this, 318, 0.12f, 0.80f),
            p("purple", "Ungu", "Purple", this, 293, 0.16f, 0.72f),
            p("lavender", "Lavender", "Lavender", this, 292, 0.075f, 0.83f),
        )
    } + with(PaletteGroup.DUO) {
        listOf(
            p("dusk", "Senja", "Dusk", this, 52, 0.15f, 0.78f, 350),
            p("aurora", "Aurora", "Aurora", this, 160, 0.14f, 0.82f, 300),
            p("deepsea", "Laut dalam", "Deep sea", this, 240, 0.14f, 0.74f, 185),
            p("neon", "Neon malam", "Night neon", this, 330, 0.20f, 0.75f, 215),
            p("candy", "Permen", "Candy", this, 355, 0.13f, 0.82f, 290),
            p("fire", "Api", "Fire", this, 30, 0.17f, 0.73f, 80),
            p("galaxy", "Galaksi", "Galaxy", this, 285, 0.16f, 0.70f, 340),
            p("dawn", "Fajar", "Dawn", this, 85, 0.15f, 0.85f, 20),
            p("watermelon", "Semangka", "Watermelon", this, 12, 0.17f, 0.74f, 150),
            p("grape", "Anggur", "Grape", this, 310, 0.15f, 0.72f, 20),
            p("jungle", "Rimba", "Jungle", this, 145, 0.14f, 0.75f, 110),
            p("polar", "Kutub", "Polar", this, 220, 0.08f, 0.87f, 265),
        )
    }

    /** Shown before "Semua palet" is opened. */
    val popular = listOf(DEFAULT, "teal", "green", "gold", "coral", "pink", "purple", "aurora").map { id -> all.first { it.id == id } }

    fun custom(main: WheelColor, second: WheelColor?): String =
        "c:" + listOfNotNull(main, second).joinToString(";") { String.format(Locale.ROOT, "%.0f,%.3f", it.hue % 360f, it.chroma) }

    /** The colours of a [custom] id; null: not one, or damaged. */
    fun wheelColors(id: String): List<WheelColor>? {
        if (!id.startsWith("c:")) return null
        val colors = id.removePrefix("c:").split(';').map { part ->
            val n = part.split(',').map { it.toFloatOrNull()?.takeIf(Float::isFinite) ?: return null }
            if (n.size != 2 || n[0] !in 0f..360f || n[1] !in 0f..WheelColor.MAX_CHROMA + 0.001f) return null
            WheelColor(n[0], n[1])
        }
        return colors.takeIf { it.size in 1..2 }
    }

    /** Never fails: an id this version doesn't know is Nocturne's blue. */
    fun tone(id: String): Tone =
        wheelColors(id)?.let { Tone.Of(it[0], second = it.getOrNull(1)) } ?: all.firstOrNull { it.id == id }?.tone ?: Tone.Original

    fun name(id: String, saved: List<SavedPalette>): String =
        if (id == WALLPAPER) tr("Ikuti wallpaper", "From your wallpaper")
        else saved.firstOrNull { it.id == id }?.name
            ?: if (wheelColors(id) != null) tr("Warna sendiri", "Your own colour") else (all.firstOrNull { it.id == id } ?: all[0]).name

    /** "#4BB8FA", as people share colours. */
    fun code(color: Color): String = "#" + listOf(color.red, color.green, color.blue)
        .joinToString("") { ((it * 255).roundToInt()).toString(16).padStart(2, '0') }.uppercase()
}

/** While a point is dragged on the wheel the app already shows the colour; it is saved on release. */
object PalettePreview {
    var id: String? by mutableStateOf(null)
}
