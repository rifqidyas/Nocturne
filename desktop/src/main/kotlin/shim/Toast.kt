@file:Suppress("PackageDirectoryMismatch", "unused")

package android.widget

import android.content.Context

/** Android's Toast, shown as a small message at the bottom of the window. */
class Toast private constructor(private val text: String, private val long: Boolean) {
    fun show() = dev.spooteer.desktop.Toasts.show(text, long)

    companion object {
        const val LENGTH_SHORT = 0
        const val LENGTH_LONG = 1

        fun makeText(context: Context?, text: CharSequence, duration: Int) = Toast(text.toString(), duration == LENGTH_LONG)
    }
}
