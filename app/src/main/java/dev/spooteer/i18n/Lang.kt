package dev.spooteer.i18n

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** App language setting: follow the phone, or force English / Indonesian. */
enum class AppLanguage { SYSTEM, EN, ID }

/**
 * Nocturne's two languages. Every text is written as `tr("Indonesia", "English")`, so
 * both live side by side in the code and can't drift apart. Changing the setting
 * recomposes the UI at once (the flag is Compose state).
 */
object Lang {
    var english by mutableStateOf(false)
        private set

    fun apply(setting: AppLanguage) {
        english = when (setting) {
            AppLanguage.EN -> true
            AppLanguage.ID -> false
            // Phone language: Indonesian (and Malay) -> Indonesian, everything else -> English.
            AppLanguage.SYSTEM -> Locale.getDefault().language !in setOf("in", "id", "ms")
        }
    }

    fun apply(setting: String) = apply(runCatching { AppLanguage.valueOf(setting) }.getOrDefault(AppLanguage.SYSTEM))

    /** Language code for YouTube Music (Home shelves, moods, …) and lyrics. */
    val youtubeCode: String get() = if (english) "en" else "id"
}

/** Indonesian text, English text: the one for the current language. */
fun tr(id: String, en: String): String = if (Lang.english) en else id
