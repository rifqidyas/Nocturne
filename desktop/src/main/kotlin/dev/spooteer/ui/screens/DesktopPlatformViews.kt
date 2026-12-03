package dev.spooteer.ui.screens

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

// Windows versions of the Android-only pieces in app/.../ui/screens/PlatformViews.kt.

/** Music videos play as audio on Windows, so there's no picture to show. */
@Composable
fun VideoSurface(@Suppress("UNUSED_PARAMETER") player: PlayerController) = Unit

/** Phones keep the screen on here; a PC doesn't need it. */
@Composable
fun LyricsScreenMode(@Suppress("UNUSED_PARAMETER") hideStatusBar: Boolean) = Unit

/** Text fields that have focus right now: while any does, Space types instead of play/pause. */
object Typing {
    private val focused = java.util.concurrent.atomic.AtomicInteger()
    val active: Boolean get() = focused.get() > 0
    internal fun change(on: Boolean) { if (on) focused.incrementAndGet() else focused.decrementAndGet() }
}

/** Marks a text field (see [Typing]). */
fun Modifier.textEntry(): Modifier = composed {
    val state = remember { booleanArrayOf(false) }
    DisposableEffect(Unit) { onDispose { if (state[0]) { state[0] = false; Typing.change(false) } } }
    onFocusChanged {
        if (it.isFocused != state[0]) { state[0] = it.isFocused; Typing.change(it.isFocused) }
    }
}

/** "Bagikan kode": copied, ready to paste into a chat. */
fun shareText(@Suppress("UNUSED_PARAMETER") context: Context, text: String) {
    runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
    dev.spooteer.desktop.Toasts.show(tr("Disalin. Tempel di chat untuk teman kamu.", "Copied. Paste it in a chat for your friends."))
}
