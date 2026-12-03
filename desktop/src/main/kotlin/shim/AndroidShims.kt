// Tiny stand-ins for the few Android APIs the shared screens call, so those files compile
// unchanged on Windows. Only what the shared code really uses is here.
@file:Suppress("PackageDirectoryMismatch", "unused")

package android.content

import java.io.File

/** Where the app keeps its data: %APPDATA%\Nocturne (files) and %LOCALAPPDATA%\Nocturne\cache. */
open class Context(val filesDir: File, val cacheDir: File) {
    open val applicationContext: Context get() = this
}
