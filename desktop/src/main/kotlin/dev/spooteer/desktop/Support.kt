package dev.spooteer.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Where Nocturne keeps its data on Windows. */
object AppDirs {
    /** Settings, playlists, likes, downloads: %APPDATA%\Nocturne (roams with the Windows account). */
    val files: File = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "Nocturne").apply { mkdirs() }

    /** Caches that can be rebuilt: %LOCALAPPDATA%\Nocturne\cache. */
    val cache: File = File(System.getenv("LOCALAPPDATA") ?: System.getProperty("java.io.tmpdir"), "Nocturne/cache").apply { mkdirs() }
}

/** Short messages at the bottom of the window (Android's Toast). */
object Toasts {
    data class Message(val text: String, val long: Boolean, val id: Long)

    private val _current = MutableStateFlow<Message?>(null)
    val current: StateFlow<Message?> = _current.asStateFlow()

    fun show(text: String, long: Boolean = false) {
        _current.value = Message(text, long, System.nanoTime())
    }

    fun dismiss(id: Long) {
        if (_current.value?.id == id) _current.value = null
    }
}

/** Android's back stack of "back" handlers: Esc / mouse back runs the newest enabled one. */
object BackDispatcher {
    class Entry(val onBack: () -> Unit) {
        @Volatile var enabled = true
    }

    private val entries = ArrayList<Entry>()

    @Synchronized fun add(e: Entry) { entries += e }
    @Synchronized fun remove(e: Entry) { entries -= e }

    /** True when a handler took it. */
    fun back(): Boolean {
        val e = synchronized(this) { entries.lastOrNull { it.enabled } } ?: return false
        e.onBack()
        return true
    }
}
