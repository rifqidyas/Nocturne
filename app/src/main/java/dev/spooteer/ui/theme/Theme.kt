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
 * Nocturne palettes (reference Color Hunt palettes):
 *  A #00A9FF #89CFF3 #A0E9FF #CDF5FD   B #2C5EAD #1591DC #4BB8FA #C4E2F5
 *  C #6499E9 #9EDDFF #A6F6FF #BEFFF7   D #E3F2FD #90CAF9 #2196F3 #0D47A1
 *
 * Dark:  mostly black (soft, not pure #000), with palette B's deep blues glowing at the top.
 * Light: white with palette C's sky-blue-to-mint at the top.
 */
val DarkSpColors = SpColors(
    isDark = true,
    bg = Color(0xFF111317),        // soft black with a hint of blue
    elevated = Color(0xFF181B20),
    card = Color(0xFF1E2229),
    cardHigh = Color(0xFF282D36),
    accent = Color(0xFF4BB8FA),    // sky blue (B)
    accentDark = Color(0xFF1591DC),
    text = Color(0xFFFFFFFF),
    textDim = Color(0xFFA9B6C6),
    textMuted = Color(0xFF6F7B8C),
    divider = Color(0xFF23272E),
    onAccent = Color(0xFF06223F),
    aqua = Color(0xFFA0E9FF),
    glow = listOf(Color(0xFF2C5EAD).copy(alpha = 0.42f), Color(0xFF1591DC).copy(alpha = 0.16f), Color.Transparent),
)

val LightSpColors = SpColors(
    isDark = false,
    bg = Color(0xFFF7FBFF),
    elevated = Color(0xFFE3F2FD),
    card = Color(0xFFE6F1FB),
    cardHigh = Color(0xFFC4E2F5),
    accent = Color(0xFF1591DC),    // ocean blue, readable on white
    accentDark = Color(0xFF0D47A1),
    text = Color(0xFF0D1B2E),
    textDim = Color(0xFF4A6382),
    textMuted = Color(0xFF7D93AD),
    divider = Color(0xFFD5E5F3),
    onAccent = Color(0xFFFFFFFF),
    aqua = Color(0xFF00A9FF),
    glow = listOf(Color(0xFF9EDDFF).copy(alpha = 0.85f), Color(0xFFA6F6FF).copy(alpha = 0.55f), Color(0xFFBEFFF7).copy(alpha = 0.25f), Color.Transparent),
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
     * Header tints, picked per collection id (cheap: no palette extraction).
     * Mostly ocean blues/teals to match the Nocturne palette, with a few warm accents for variety.
     */
    private val tints = listOf(
        Color(0xFF0D47A1), Color(0xFF2C5EAD), Color(0xFF1591DC), Color(0xFF1E6F9F),
        Color(0xFF16808C), Color(0xFF3A4FB8), Color(0xFF5B5BD6), Color(0xFF2B7A78),
        Color(0xFF1A5C8A), Color(0xFF6A4FC2), Color(0xFFB4547A), Color(0xFFC2763A),
    )
    fun tintFor(key: String): Color = tints[key.hashCode().absoluteValue % tints.size]
}

// System sans-serif (Roboto on most phones): no extra font files to load.
private fun typography(c: SpColors): Typography {
    val base = FontFamily.Default
    return Typography(
        displaySmall = TextStyle(fontFamily = base, fontWeight = FontWeight.Black, fontSize = 32.sp, letterSpacing = (-0.5).sp),
        headlineMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.Bold, fontSize = 26.sp, letterSpacing = (-0.3).sp),
        titleLarge = TextStyle(fontFamily = base, fontWeight = FontWeight.Bold, fontSize = 22.sp),
        titleMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.Bold, fontSize = 16.sp),
        titleSmall = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
        bodyLarge = TextStyle(fontFamily = base, fontSize = 16.sp),
        bodyMedium = TextStyle(fontFamily = base, fontSize = 14.sp),
        bodySmall = TextStyle(fontFamily = base, fontSize = 13.sp, color = c.textDim),
        labelLarge = TextStyle(fontFamily = base, fontWeight = FontWeight.Bold, fontSize = 14.sp),
        labelSmall = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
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
    val context = androidx.compose.ui.platform.LocalContext.current
    val colors = if (dynamic && android.os.Build.VERSION.SDK_INT >= 31) {
        remember(dark, context) { dynamicSpColors(base, context) }
    } else base
    CompositionLocalProvider(LocalDynamicColors provides (dynamic && android.os.Build.VERSION.SDK_INT >= 31)) {
        SpColorsProvider(colors, content)
    }
}

/** Material You is on (so the forced-dark player follows the wallpaper too). */
val LocalDynamicColors = staticCompositionLocalOf { false }

/**
 * Material You: accents, glow and card tints from the wallpaper (Android 12+), while the
 * background keeps Nocturne's soft black / near-white so text stays readable.
 */
@androidx.annotation.RequiresApi(31)
private fun dynamicSpColors(base: SpColors, context: android.content.Context): SpColors {
    val s = if (base.isDark) androidx.compose.material3.dynamicDarkColorScheme(context)
    else androidx.compose.material3.dynamicLightColorScheme(context)
    return base.copy(
        accent = s.primary,
        accentDark = if (base.isDark) s.primaryContainer else s.onPrimaryContainer,
        onAccent = s.onPrimary,
        aqua = s.tertiary,
        elevated = if (base.isDark) s.surfaceContainer else s.surfaceContainerLow,
        card = if (base.isDark) s.surfaceContainerHigh else s.surfaceContainer,
        cardHigh = if (base.isDark) s.surfaceContainerHighest else s.surfaceContainerHigh,
        divider = s.outlineVariant,
        glow = if (base.isDark) listOf(s.primary.copy(alpha = 0.30f), s.tertiary.copy(alpha = 0.12f), Color.Transparent)
        else listOf(s.primaryContainer.copy(alpha = 0.85f), s.tertiaryContainer.copy(alpha = 0.45f), Color.Transparent),
    )
}

/**
 * Now Playing and the mini player sit on dark artwork-tinted backgrounds, so
 * they always use light-on-dark colors (as in most streaming apps), even in light mode.
 */
@Composable
fun ForceDarkColors(content: @Composable () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val colors = if (LocalDynamicColors.current && android.os.Build.VERSION.SDK_INT >= 31) {
        remember(context) { dynamicSpColors(DarkSpColors, context) }
    } else DarkSpColors
    SpColorsProvider(colors, content)
}
