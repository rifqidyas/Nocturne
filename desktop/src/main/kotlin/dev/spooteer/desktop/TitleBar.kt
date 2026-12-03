package dev.spooteer.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.ptr.IntByReference

/**
 * Colours the window's own Windows title bar like the app (Windows 11): same background as the
 * top navigation, light or dark text, no contrasting border. Older Windows just keeps its default.
 */
object TitleBar {
    private interface Dwm : Library {
        fun DwmSetWindowAttribute(hwnd: WinDef.HWND, attribute: Int, value: IntByReference, size: Int): Int
    }

    private val dwm: Dwm? by lazy { runCatching { Native.load("dwmapi", Dwm::class.java) }.getOrNull() }

    private const val USE_IMMERSIVE_DARK_MODE = 20
    private const val BORDER_COLOR = 34
    private const val CAPTION_COLOR = 35
    private const val TEXT_COLOR = 36

    /** [caption] and [text] as 0xRRGGBB. */
    fun apply(window: java.awt.Window, dark: Boolean, caption: Int, text: Int) {
        val api = dwm ?: return
        runCatching {
            if (!window.isDisplayable) return
            val hwnd = WinDef.HWND(Native.getWindowPointer(window))
            fun set(attribute: Int, value: Int) = api.DwmSetWindowAttribute(hwnd, attribute, IntByReference(value), 4)
            set(USE_IMMERSIVE_DARK_MODE, if (dark) 1 else 0)
            set(CAPTION_COLOR, bgr(caption))
            set(BORDER_COLOR, bgr(caption))
            set(TEXT_COLOR, bgr(text))
        }
    }

    /** Windows wants COLORREF: 0x00BBGGRR. */
    private fun bgr(rgb: Int) = ((rgb and 0xFF) shl 16) or (rgb and 0xFF00) or ((rgb shr 16) and 0xFF)
}

/**
 * The main window's title bar drawn by the app, like Spotify: the top navigation sits in it and
 * Windows keeps its own minimise / maximise / close buttons, snapping and dragging. Needs the
 * JetBrains Runtime the app ships with; elsewhere [create] gives null and [TitleBar] colours the
 * normal Windows title bar instead.
 */
object AppTitleBar {
    const val HEIGHT = 40f

    fun create(): com.jetbrains.WindowDecorations.CustomTitleBar? = runCatching {
        if (com.jetbrains.JBR.isWindowDecorationsSupported()) com.jetbrains.JBR.getWindowDecorations().createCustomTitleBar() else null
    }.getOrNull()

    /** Puts [bar] on [frame]; returns the width taken by the window buttons on the right. */
    fun attach(frame: java.awt.Frame, bar: com.jetbrains.WindowDecorations.CustomTitleBar, dark: Boolean): Float = runCatching {
        bar.height = HEIGHT
        bar.putProperty("controls.dark", dark)
        com.jetbrains.JBR.getWindowDecorations().setCustomTitleBar(frame, bar)
        bar.rightInset
    }.getOrDefault(0f)
}
