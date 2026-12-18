package dev.spooteer.ui.theme

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** Material You needs Android 12+. (The Windows version has its own copy of this file.) */
fun dynamicColorsSupported(): Boolean = Build.VERSION.SDK_INT >= 31

/** [base] with Material You colours from the wallpaper; [base] itself below Android 12. */
@Composable
fun rememberDynamicSpColors(base: SpColors): SpColors {
    val context = LocalContext.current
    return remember(base, context) { if (Build.VERSION.SDK_INT >= 31) dynamicSpColors(base, context) else base }
}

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
        // Everything else follows the wallpaper's main colour too.
        tone = Oklch.of(s.primary).let { (_, c, h) -> Tone.Of(WheelColor(h, c.coerceAtMost(WheelColor.MAX_CHROMA))) },
    )
}
