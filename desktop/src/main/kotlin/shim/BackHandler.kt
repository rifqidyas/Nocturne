@file:Suppress("PackageDirectoryMismatch", "unused")

package androidx.activity.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import dev.spooteer.desktop.BackDispatcher

/** Esc and the mouse's back button run the newest enabled handler (like Android's back). */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val latest = rememberUpdatedState(onBack)
    val entry = remember { BackDispatcher.Entry { latest.value() } }
    entry.enabled = enabled
    DisposableEffect(entry) {
        BackDispatcher.add(entry)
        onDispose { BackDispatcher.remove(entry) }
    }
}
