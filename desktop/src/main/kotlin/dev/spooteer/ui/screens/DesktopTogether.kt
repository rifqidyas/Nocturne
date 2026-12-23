package dev.spooteer.ui.screens

import androidx.compose.runtime.Composable

/**
 * Windows opens "Dengar bersama" from the sidebar (TogetherPage.kt); the shared Home header
 * still calls TogetherButton, which shows nothing here.
 */
@Composable
@Suppress("UNUSED_PARAMETER")
fun TogetherButton(onClick: () -> Unit) {
}

/** The phone's devices button (Home, Now Playing). Windows has its own in the player card (LinkUi.kt). */
@Composable
@Suppress("UNUSED_PARAMETER")
fun LinkDevicesButton(round: Boolean = true) {
}
