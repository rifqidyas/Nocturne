package dev.spooteer.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.screens.Typing
import kotlin.math.roundToInt

/**
 * Ctrl + → next song, Ctrl + ← previous song, Ctrl + ↑ / ↓ volume. For the main window and the
 * mini player, before the focused element sees the key.
 *
 * While typing, Ctrl + ← / → keep moving the cursor by a word. Holding ← / → changes one song,
 * holding ↑ / ↓ keeps changing the volume.
 */
class PlayerKeys(
    private val next: () -> Unit,
    private val previous: () -> Unit,
    private val volume: () -> Float,
    private val setVolume: (Float) -> Unit,
    private val typing: () -> Boolean = { Typing.active },
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    constructor(player: PlayerController) : this(player::next, player::previous, { player.volume.value }, player::setVolume)

    private var held: Key? = null
    private var heldAt = 0L

    /** True when [e] was one of the shortcuts. */
    fun onKey(e: KeyEvent): Boolean {
        if (e.type == KeyEventType.KeyUp && e.key == held) held = null
        if (e.type != KeyEventType.KeyDown || !e.isCtrlPressed || e.isAltPressed || e.isShiftPressed || e.isMetaPressed) return false
        when (e.key) {
            Key.DirectionUp -> changeVolume(VOLUME_STEP)
            Key.DirectionDown -> changeVolume(-VOLUME_STEP)
            Key.DirectionRight -> { if (typing()) return false; if (!repeated(e.key)) next() }
            Key.DirectionLeft -> { if (typing()) return false; if (!repeated(e.key)) previous() }
            else -> return false
        }
        return true
    }

    private fun changeVolume(percent: Int) = setVolume(((volume() * 100).roundToInt() + percent).coerceIn(0, 100) / 100f)

    /**
     * A held key arrives again and again. The time limit is for a release that never arrives
     * (another window took over meanwhile): the next press counts again.
     */
    private fun repeated(key: Key): Boolean {
        val again = key == held && now() - heldAt < REPEAT_MS
        held = key
        heldAt = now()
        return again
    }

    private companion object {
        const val VOLUME_STEP = 5
        /** Longer than the longest wait before Windows starts repeating a key (1 s). */
        const val REPEAT_MS = 1_200L
    }
}
