@file:Suppress("PackageDirectoryMismatch", "unused")

package androidx.compose.ui.platform

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf

/** The app context (data folders), as on Android. Provided by the window. */
val LocalContext = staticCompositionLocalOf<Context> { error("LocalContext not provided") }
