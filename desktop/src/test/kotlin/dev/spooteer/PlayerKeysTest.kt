package dev.spooteer

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.spooteer.desktop.PlayerKeys
import dev.spooteer.ui.screens.textEntry
import org.junit.Assert.assertEquals
import org.junit.Test

/** Ctrl + arrows: next / previous song and the volume. */
@OptIn(ExperimentalTestApi::class)
class PlayerKeysTest {
    private val did = ArrayList<String>()
    private var volume = 0.5f
    private var clock = 0L
    private val keys = PlayerKeys({ did += "next" }, { did += "previous" }, { volume }, { volume = it }, now = { clock })
    private var text by mutableStateOf(TextFieldValue("satu dua tiga", TextRange(13)))

    private fun ComposeUiTest.show() = setContent {
        Column(Modifier.onPreviewKeyEvent(keys::onKey)) {
            Box(Modifier.testTag("page").size(50.dp).focusable())
            BasicTextField(text, { text = it }, Modifier.testTag("field").textEntry())
        }
    }

    private fun ComposeUiTest.press(tag: String, key: Key, with: List<Key> = emptyList(), holdMs: Long = 50) {
        onNodeWithTag(tag).requestFocus()
        onNodeWithTag(tag).performKeyInput {
            with.forEach { keyDown(it) }
            keyDown(key); advanceEventTime(holdMs); keyUp(key)
            with.reversed().forEach { keyUp(it) }
        }
        waitForIdle()
    }

    @Test fun ctrlWithLeftAndRightChangesTheSong() = runDesktopComposeUiTest {
        show()
        press("page", Key.DirectionRight, listOf(Key.CtrlLeft))
        press("page", Key.DirectionRight, listOf(Key.CtrlLeft))
        press("page", Key.DirectionLeft, listOf(Key.CtrlRight))
        assertEquals(listOf("next", "next", "previous"), did)
        // Only with Ctrl alone.
        press("page", Key.DirectionRight)
        press("page", Key.DirectionRight, listOf(Key.CtrlLeft, Key.ShiftLeft))
        press("page", Key.DirectionRight, listOf(Key.CtrlLeft, Key.AltLeft))
        press("page", Key.DirectionUp)
        assertEquals(3, did.size); assertEquals(0.5f, volume)
    }

    @Test fun ctrlWithUpAndDownChangesTheVolume() = runDesktopComposeUiTest {
        show()
        press("page", Key.DirectionUp, listOf(Key.CtrlLeft)); assertEquals(0.55f, volume)
        press("page", Key.DirectionDown, listOf(Key.CtrlLeft)); press("page", Key.DirectionDown, listOf(Key.CtrlLeft)); assertEquals(0.45f, volume)
        volume = 0.98f; press("page", Key.DirectionUp, listOf(Key.CtrlLeft)); assertEquals(1f, volume)
        volume = 0.02f; press("page", Key.DirectionDown, listOf(Key.CtrlLeft)); assertEquals(0f, volume)
        assertEquals(emptyList<String>(), did)
    }

    @Test fun holdingChangesOneSongButKeepsTurningTheVolume() = runDesktopComposeUiTest {
        show()
        press("page", Key.DirectionRight, listOf(Key.CtrlLeft), holdMs = 1_500)
        assertEquals(listOf("next"), did)
        press("page", Key.DirectionDown, listOf(Key.CtrlLeft), holdMs = 3_000)
        assertEquals(0f, volume)
        // The release went to another window: a later press counts again.
        onNodeWithTag("page").performKeyInput { keyDown(Key.CtrlLeft); keyDown(Key.DirectionRight) }
        clock += 2_000
        onNodeWithTag("page").performKeyInput { advanceEventTime(600) }
        waitForIdle()
        assertEquals(listOf("next", "next", "next"), did)
    }

    @Test fun whileTypingLeftAndRightMoveTheCursor() = runDesktopComposeUiTest {
        show()
        press("field", Key.DirectionLeft, listOf(Key.CtrlLeft))
        assertEquals(emptyList<String>(), did)
        assertEquals(TextRange(9), text.selection)
        press("field", Key.DirectionUp, listOf(Key.CtrlLeft))
        assertEquals(0.55f, volume); assertEquals("satu dua tiga", text.text)
    }
}
