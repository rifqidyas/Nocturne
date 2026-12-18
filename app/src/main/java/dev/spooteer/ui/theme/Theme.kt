package dev.spooteer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.math.absoluteValue

/** User choice in Settings: follow the device, or always light, dark or black and white. The colour itself is the palette's ([Palettes]). */
enum class ThemeMode { SYSTEM, LIGHT, DARK, MONO }

fun ThemeMode.title(): String = when (this) {
    ThemeMode.SYSTEM -> dev.spooteer.i18n.tr("Ikuti sistem", "System default")
    ThemeMode.LIGHT -> dev.spooteer.i18n.tr("Terang", "Light")
    ThemeMode.DARK -> dev.spooteer.i18n.tr("Gelap", "Dark")
    ThemeMode.MONO -> dev.spooteer.i18n.tr("Monokrom", "Monochrome")
}

@Composable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK, ThemeMode.MONO -> true
}

@Immutable
data class SpColors(
    val isDark: Boolean,
    val bg: Color,
    val elevated: Color,
    val card: Color,
    val cardHigh: Color,
    val accent: Color,
    val accentDark: Color,
    val text: Color,
    val textDim: Color,
    val textMuted: Color,
    val divider: Color,
    /** Text/icons drawn on top of the accent (buttons, selected chips). */
    val onAccent: Color,
    /** Secondary highlight: aqua from the palette. */
    val aqua: Color,
    /** Background gradient at the top of every screen (from one of the reference palettes). */
    val glow: List<Color>,
    /** Main buttons on Windows: a soft gradient of two close shades, and the text on it. */
    val primary: List<Color>,
    val onPrimary: Color,
    /** The palette, for colours only one screen uses ([Sp.shade]). */
    val tone: Tone = Tone.Original,
)

/*
 * Nocturne palettes (from the Color Hunt references, toned down):
 *  A #00A9FF #89CFF3 #A0E9FF #CDF5FD   B #2C5EAD #1591DC #4BB8FA #C4E2F5
 *  C #6499E9 #9EDDFF #A6F6FF #BEFFF7   D #E3F2FD #90CAF9 #2196F3 #0D47A1
 *
 * Dark: soft black with a hint of blue, palette B's deep blues glowing faintly at the top.
 * Light: a pale blue-white with a light sky wash at the top.
 * The washes are kept low so the album covers stay the strongest colour on screen.
 * Every text colour below passes WCAG AA (4.5:1) on bg, card and cardHigh.
 */
val DarkSpColors = SpColors(
    isDark = true,
    bg = Color(0xFF101318),
    elevated = Color(0xFF171A20),
    card = Color(0xFF1D2128),
    cardHigh = Color(0xFF262B34),
    accent = Color(0xFF4BB8FA),    // sky blue (B)
    accentDark = Color(0xFF1591DC),
    text = Color(0xFFF3F6FA),
    textDim = Color(0xFFA8B4C3),
    textMuted = Color(0xFF8A97A8),
    divider = Color(0xFF23272E),
    onAccent = Color(0xFF06223F),
    aqua = Color(0xFF8FD9F7),
    glow = listOf(Color(0xFF2C5EAD).copy(alpha = 0.24f), Color(0xFF1591DC).copy(alpha = 0.08f), Color.Transparent),
    primary = listOf(Color(0xFF2C9CF0), Color(0xFF4BB8FA)),
    onPrimary = Color(0xFF04182E),
)

val LightSpColors = SpColors(
    isDark = false,
    bg = Color(0xFFF6FAFE),
    elevated = Color(0xFFE8F1FA),
    card = Color(0xFFE9F1F9),
    cardHigh = Color(0xFFD4E6F4),
    accent = Color(0xFF0F64AC),    // ocean blue, deep enough to read on the light cards
    accentDark = Color(0xFF0D47A1),
    text = Color(0xFF0D1B2E),
    textDim = Color(0xFF3E5675),
    textMuted = Color(0xFF4D6480),
    divider = Color(0xFFD5E5F3),
    onAccent = Color(0xFFFFFFFF),
    aqua = Color(0xFF1591DC),
    glow = listOf(Color(0xFF9EDDFF).copy(alpha = 0.45f), Color(0xFFA6F6FF).copy(alpha = 0.22f), Color.Transparent),
    primary = listOf(Color(0xFF2C9CF0), Color(0xFF4BB8FA)),
    onPrimary = Color(0xFF04182E),
)

/** "Monokrom": black, greys and white. Only album covers and warnings keep their colour. */
val MonoSpColors = SpColors(
    isDark = true,
    bg = Color(0xFF0E0E0E),
    elevated = Color(0xFF161616),
    card = Color(0xFF1E1E1E),
    cardHigh = Color(0xFF2A2A2A),
    accent = Color(0xFFF2F2F2),
    accentDark = Color(0xFFBDBDBD),
    text = Color(0xFFF5F5F5),
    textDim = Color(0xFFB4B4B4),
    textMuted = Color(0xFF9A9A9A),
    divider = Color(0xFF292929),
    onAccent = Color(0xFF111111),
    aqua = Color(0xFFD6D6D6),
    glow = listOf(Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.02f), Color.Transparent),
    primary = listOf(Color(0xFFDCDCDC), Color(0xFFF5F5F5)),
    onPrimary = Color(0xFF111111),
    tone = Tone.Mono,
)

private fun Color.fade(by: Float) = copy(alpha = alpha * by)

/**
 * The light or dark theme in the colours of [tone]. Backgrounds and text keep how light they
 * are and only take a hint of the hue; the accent gets a lightness that reads in each theme.
 */
fun spColors(dark: Boolean, tone: Tone): SpColors {
    val base = if (dark) DarkSpColors else LightSpColors
    return when (tone) {
        Tone.Original -> base
        Tone.Mono -> MonoSpColors
        is Tone.Of -> {
            val (hue, chroma) = tone.main
            val bright = Oklch.color(tone.lightness, chroma, hue)
            val ink = Oklch.color(0.22f, chroma.coerceAtMost(0.06f), hue)
            base.copy(
                bg = tone.shade(base.bg), elevated = tone.shade(base.elevated), card = tone.shade(base.card), cardHigh = tone.shade(base.cardHigh),
                accent = if (dark) bright else Oklch.color(0.46f, chroma.coerceAtMost(0.15f), hue),
                onAccent = if (dark) ink else Color.White,
                accentDark = tone.shade(base.accentDark),
                text = tone.shade(base.text), textDim = tone.shade(base.textDim), textMuted = tone.shade(base.textMuted),
                divider = tone.shade(base.divider), aqua = tone.shade(base.aqua, second = true),
                glow = listOf(tone.shade(base.glow[0]).fade(0.7f), tone.shade(base.glow[1], second = true).fade(0.7f), Color.Transparent),
                primary = listOf(bright, Oklch.color((tone.lightness + 0.06f).coerceAtMost(0.94f), chroma, hue)), onPrimary = ink,
                tone = tone,
            )
        }
    }
}

val LocalSpColors = staticCompositionLocalOf { DarkSpColors }

/**
 * Spooteer palette. Same names as before, but every color now comes from the
 * active theme, so all screens follow light/dark automatically.
 */
object Sp {
    val Bg: Color @Composable @ReadOnlyComposable get() = LocalSpColors.current.bg
    val Elevated: Color @Composable @ReadOnlyComposable get() = LocalSpColors.current.elevated
    val Card: Color @Composable @ReadOnlyComposable get() = LocalSpColors.current.card
    val CardHigh: Color @Composable @ReadOnlyComposable get() = LocalSpColors.current.cardHigh
    val Accent: Color @Composable @ReadOnlyComposable get() = LocalSpColors.current.accent
    val AccentDark: Color @Composable @ReadOnlyComposable get() = LocalSpColors.current.accentDark
    val Text: Color @Composable @ReadOnlyComposable get() = LocalSpColors.current.text
    val TextDim: Color @Composable @ReadOnlyComposable get() = LocalSpColors.current.textDim
    val TextMuted: Color @Composable @ReadOnlyComposable get() = LocalSpColors.current.textMuted
    val Divider: Color @Composable @ReadOnlyComposable get() = LocalSpColors.current.divider
    val isDark: Boolean @Composable @ReadOnlyComposable get() = LocalSpColors.current.isDark
    val OnAccent: Color @Composable @ReadOnlyComposable get() = LocalSpColors.current.onAccent
    val Aqua: Color @Composable @ReadOnlyComposable get() = LocalSpColors.current.aqua
    val Glow: List<Color> @Composable @ReadOnlyComposable get() = LocalSpColors.current.glow

    /**
     * One of Nocturne's own colours (0xAARRGGBB) in the chosen palette. Blues follow the
     * palette; whites, greys and colours with a meaning (red, amber, green) stay.
     */
    @Composable @ReadOnlyComposable
    fun shade(argb: Long, second: Boolean = false): Color = LocalSpColors.current.tone.shade(Color(argb), second)

    /** Like [shade], for a surface with white text or icons on it. */
    @Composable @ReadOnlyComposable
    fun tile(argb: Long, second: Boolean = false): Color = LocalSpColors.current.tone.tile(Color(argb), second)

    /**
     * Tints for tiles and chips, picked per collection id: ocean blues and teals in Nocturne's
     * own palette, the same steps around the chosen colour (or two) in the others.
     */
    private val tints = listOf(
        Color(0xFF0D47A1), Color(0xFF2C5EAD), Color(0xFF1591DC), Color(0xFF1E6F9F),
        Color(0xFF16808C), Color(0xFF3A4FB8), Color(0xFF2B7A78), Color(0xFF1A5C8A),
    )
    @Composable @ReadOnlyComposable
    fun tintFor(key: String): Color {
        val i = key.hashCode().absoluteValue % tints.size
        return LocalSpColors.current.tone.tile(tints[i], second = i % 2 == 1)
    }
}

// System sans-serif (Roboto on most phones): the phone's own voice, no font files to load.
// Hierarchy from size and colour; weights stay between 400 and 600.
private fun typography(c: SpColors): Typography {
    val base = FontFamily.Default
    return Typography(
        displaySmall = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 32.sp, letterSpacing = (-0.4).sp),
        headlineMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, letterSpacing = (-0.2).sp),
        titleLarge = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
        titleMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
        titleSmall = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 14.sp),
        bodyLarge = TextStyle(fontFamily = base, fontSize = 16.sp),
        bodyMedium = TextStyle(fontFamily = base, fontSize = 14.sp),
        bodySmall = TextStyle(fontFamily = base, fontSize = 13.sp, color = c.textDim),
        labelLarge = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 14.sp),
        labelSmall = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 11.sp),
    )
}

@Composable
private fun SpColorsProvider(colors: SpColors, content: @Composable () -> Unit) {
    val scheme = remember(colors) {
        if (colors.isDark) darkColorScheme(
            primary = colors.accent, onPrimary = colors.onAccent, secondary = colors.accent,
            background = colors.bg, onBackground = colors.text, surface = colors.bg, onSurface = colors.text,
            surfaceVariant = colors.card, onSurfaceVariant = colors.textDim,
            surfaceContainer = colors.elevated, surfaceContainerHigh = colors.card,
            outline = colors.divider, error = Color(0xFFF15E6C),
        ) else lightColorScheme(
            primary = colors.accent, onPrimary = Color.White, secondary = colors.accent,
            background = colors.bg, onBackground = colors.text, surface = colors.bg, onSurface = colors.text,
            surfaceVariant = colors.card, onSurfaceVariant = colors.textDim,
            surfaceContainer = colors.elevated, surfaceContainerHigh = colors.card,
            outline = colors.divider, error = Color(0xFFC62828),
        )
    }
    val type = remember(colors) { typography(colors) }
    CompositionLocalProvider(LocalSpColors provides colors) {
        MaterialTheme(colorScheme = scheme, typography = type) {
            // The bug fix: Text without an explicit color used to fall back to black.
            CompositionLocalProvider(LocalContentColor provides colors.text, content = content)
        }
    }
}

/** The chosen palette's id, so the always-dark player uses the same colours. null in Monokrom. */
private val LocalPalette = staticCompositionLocalOf<String?> { Palettes.DEFAULT }

@Composable
private fun colorsFor(dark: Boolean, palette: String?): SpColors {
    if (palette == null) return MonoSpColors
    if (palette == Palettes.WALLPAPER && dynamicColorsSupported()) return rememberDynamicSpColors(if (dark) DarkSpColors else LightSpColors)
    return remember(dark, palette) { spColors(dark, Palettes.tone(palette)) }
}

/** [mode]: light, dark or black and white. [palette]: which colour ([Palettes]); Monokrom has none. */
@Composable
fun SpooteerTheme(mode: ThemeMode = ThemeMode.SYSTEM, palette: String = Palettes.DEFAULT, content: @Composable () -> Unit) {
    val id = if (mode == ThemeMode.MONO) null else palette
    CompositionLocalProvider(LocalPalette provides id) {
        SpColorsProvider(colorsFor(mode.isDark(), id), content)
    }
}

/** The theme and palette from the settings, or the colour being tried on the wheel right now. */
@Composable
fun SpooteerTheme(settings: dev.spooteer.data.local.AppSettings, content: @Composable () -> Unit) =
    SpooteerTheme(settings.mode, PalettePreview.id ?: settings.paletteId, content)

val dev.spooteer.data.local.AppSettings.mode: ThemeMode
    get() = runCatching { ThemeMode.valueOf(themeMode) }.getOrDefault(ThemeMode.SYSTEM)

val dev.spooteer.data.local.AppSettings.paletteId: String
    get() = if (dynamicColor && dynamicColorsSupported()) Palettes.WALLPAPER else palette

/**
 * Now Playing and the mini player sit on dark artwork-tinted backgrounds, so
 * they always use light-on-dark colors (as in most streaming apps), even in light mode.
 */
@Composable
fun ForceDarkColors(content: @Composable () -> Unit) = SpColorsProvider(colorsFor(dark = true, LocalPalette.current), content)
