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

/** User choice in Settings: follow Android, or force light / dark. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

fun ThemeMode.title(): String = when (this) {
    ThemeMode.SYSTEM -> dev.spooteer.i18n.tr("Ikuti sistem", "System default")
    ThemeMode.LIGHT -> dev.spooteer.i18n.tr("Terang", "Light")
    ThemeMode.DARK -> dev.spooteer.i18n.tr("Gelap", "Dark")
}

@Composable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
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
)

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
     * Tints for tiles and chips, picked per collection id: ocean blues and teals from the
     * Nocturne palette only (no purple, pink or orange).
     */
    private val tints = listOf(
        Color(0xFF0D47A1), Color(0xFF2C5EAD), Color(0xFF1591DC), Color(0xFF1E6F9F),
        Color(0xFF16808C), Color(0xFF3A4FB8), Color(0xFF2B7A78), Color(0xFF1A5C8A),
    )
    fun tintFor(key: String): Color = tints[key.hashCode().absoluteValue % tints.size]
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

@Composable
fun SpooteerTheme(mode: ThemeMode = ThemeMode.SYSTEM, dynamic: Boolean = false, content: @Composable () -> Unit) {
    val dark = mode.isDark()
    val base = if (dark) DarkSpColors else LightSpColors
    val useDynamic = dynamic && dynamicColorsSupported()
    val colors = if (useDynamic) rememberDynamicSpColors(base) else base
    CompositionLocalProvider(LocalDynamicColors provides useDynamic) {
        SpColorsProvider(colors, content)
    }
}

/** Material You is on (so the forced-dark player follows the wallpaper too). */
val LocalDynamicColors = staticCompositionLocalOf { false }

/**
 * Now Playing and the mini player sit on dark artwork-tinted backgrounds, so
 * they always use light-on-dark colors (as in most streaming apps), even in light mode.
 */
@Composable
fun ForceDarkColors(content: @Composable () -> Unit) {
    val colors = if (LocalDynamicColors.current) rememberDynamicSpColors(DarkSpColors) else DarkSpColors
    SpColorsProvider(colors, content)
}
