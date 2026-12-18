package dev.spooteer.data.account

import dev.spooteer.data.local.AppSettings
import dev.spooteer.data.local.SavedPalette
import dev.spooteer.ui.theme.Palettes
import kotlinx.serialization.Serializable

/**
 * Your settings as kept in the account: one copy for phones and one for Windows, so a colour chosen
 * on the phone doesn't change the laptop. A copy is only taken over when you sign in on a device for
 * the first time (a new phone, or Nocturne installed again); after that each device keeps its own
 * settings, and the last one changed is what the account remembers.
 *
 * Left out, because they depend on the device: audio quality, cache size, lite mode, the background
 * picture and "follow the wallpaper".
 */
@Serializable
data class SyncSettings(
    val themeMode: String = DEFAULT.themeMode,
    val palette: String = DEFAULT.palette,
    val savedPalettes: List<SavedPalette> = emptyList(),
    val language: String = DEFAULT.language,
    val autoplay: Boolean = DEFAULT.autoplay,
    val crossfadeSec: Int = DEFAULT.crossfadeSec,
    val romanizeLyrics: Boolean = DEFAULT.romanizeLyrics,
    val hideStatusBarInLyrics: Boolean = DEFAULT.hideStatusBarInLyrics,
    val tapLyricsToSeek: Boolean = DEFAULT.tapLyricsToSeek,
    val lyricsCoverPlayPause: Boolean = DEFAULT.lyricsCoverPlayPause,
    val miniPlayerSwipe: Boolean = DEFAULT.miniPlayerSwipe,
    /** When it was changed. */
    val at: Long = 0,
) {
    fun same(o: SyncSettings) = copy(at = 0) == o.copy(at = 0)

    fun applyTo(s: AppSettings): AppSettings = s.copy(
        themeMode = themeMode, palette = palette, savedPalettes = savedPalettes, language = language,
        autoplay = autoplay, crossfadeSec = crossfadeSec, romanizeLyrics = romanizeLyrics,
        hideStatusBarInLyrics = hideStatusBarInLyrics, tapLyricsToSeek = tapLyricsToSeek,
        lyricsCoverPlayPause = lyricsCoverPlayPause, miniPlayerSwipe = miniPlayerSwipe,
    )

    /** This device's settings with the account's filled in, except for what was already changed here. */
    fun filledFrom(account: SyncSettings): SyncSettings {
        val d = SyncSettings()
        fun <T> pick(of: (SyncSettings) -> T): T = if (of(this) == of(d)) of(account) else of(this)
        return SyncSettings(
            themeMode = pick { it.themeMode }, palette = pick { it.palette },
            savedPalettes = (savedPalettes + account.savedPalettes).distinctBy { it.id }.take(Palettes.MAX_SAVED),
            language = pick { it.language }, autoplay = pick { it.autoplay }, crossfadeSec = pick { it.crossfadeSec },
            romanizeLyrics = pick { it.romanizeLyrics }, hideStatusBarInLyrics = pick { it.hideStatusBarInLyrics },
            tapLyricsToSeek = pick { it.tapLyricsToSeek }, lyricsCoverPlayPause = pick { it.lyricsCoverPlayPause },
            miniPlayerSwipe = pick { it.miniPlayerSwipe },
        )
    }

    companion object {
        private val DEFAULT = AppSettings()

        fun of(s: AppSettings) = SyncSettings(
            s.themeMode, s.palette, s.savedPalettes, s.language, s.autoplay, s.crossfadeSec, s.romanizeLyrics,
            s.hideStatusBarInLyrics, s.tapLyricsToSeek, s.lyricsCoverPlayPause, s.miniPlayerSwipe,
        )
    }
}
