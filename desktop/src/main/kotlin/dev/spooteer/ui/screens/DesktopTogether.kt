package dev.spooteer.ui.screens

import androidx.compose.runtime.Composable

/**
 * "Dengar bareng" is not part of the Windows app, so ListenTogetherScreen.kt is left out of
 * the desktop build. The shared Home header still calls TogetherButton; on Windows it shows nothing.
 */
@Composable
@Suppress("UNUSED_PARAMETER")
fun TogetherButton(onClick: () -> Unit) {
}
