package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jetbrains.WindowDecorations
import dev.spooteer.i18n.tr
import dev.spooteer.ui.screens.textEntry
import dev.spooteer.ui.theme.Sp

/** What the search page shows: cards to browse, suggestions while typing, or results. */
enum class SearchMode { BROWSE, SUGGEST, RESULTS }

/**
 * What's typed in the sidebar's search field, shared with the search page. Like the phone:
 * clicking the field shows the browse cards, typing shows suggestions, Enter (or a suggestion)
 * shows results. The page follows [mode], not the keyboard focus, so clicking a suggestion
 * (which takes the focus away from the field) still opens it.
 */
class SearchState {
    var query by mutableStateOf("")
    /** The search that ran (Enter or a picked suggestion). */
    var submitted by mutableStateOf("")
    var mode by mutableStateOf(SearchMode.BROWSE)
    var focused by mutableStateOf(false)
    /** Bumped to move the keyboard focus into the field (Ctrl K). */
    var focusTick by mutableIntStateOf(0)

    /** The field was clicked / focused: start a new search from the browse cards. */
    fun start() {
        if (mode == SearchMode.RESULTS) query = ""
        mode = if (query.isBlank()) SearchMode.BROWSE else SearchMode.SUGGEST
    }

    fun type(text: String) {
        query = text
        mode = if (text.isBlank()) SearchMode.BROWSE else SearchMode.SUGGEST
    }

    fun submit(q: String, onSubmit: (String) -> Unit) {
        val t = q.trim()
        if (t.isEmpty()) return
        query = t
        submitted = t
        mode = SearchMode.RESULTS
        onSubmit(t)
    }
}

val LocalSearch = staticCompositionLocalOf { SearchState() }

/** The window's own title bar ([bar] null = Windows draws a normal one) and the width of its buttons. */
class WindowChrome(val bar: WindowDecorations.CustomTitleBar?, val buttonsWidth: Dp)

val LocalWindowChrome = compositionLocalOf { WindowChrome(null, 0.dp) }

/**
 * The strip above the glass sheet, which is also the window's title bar: back / forward on the
 * left, Windows' own buttons on the right, the night picture showing through. Empty space drags.
 */
@Composable
fun TitleStrip(canBack: Boolean, canForward: Boolean, onBack: () -> Unit, onForward: () -> Unit) {
    val chrome = LocalWindowChrome.current
    Row(
        Modifier.fillMaxWidth().height(40.dp).titleBarDrag(chrome.bar).padding(start = 16.dp, end = chrome.buttonsWidth),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NavArrow(Icons.Default.ChevronLeft, tr("Kembali", "Back"), canBack, onBack)
        Spacer(Modifier.width(6.dp))
        NavArrow(Icons.Default.ChevronRight, tr("Maju", "Forward"), canForward, onForward)
    }
}

/**
 * Presses on buttons stay with the app; anywhere else in the strip Windows treats as its title
 * bar (drag to move, double click to maximise, snap).
 */
private fun Modifier.titleBarDrag(bar: WindowDecorations.CustomTitleBar?): Modifier = if (bar == null) this else pointerInput(bar) {
    awaitPointerEventScope {
        var inControl = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            event.changes.forEach {
                if (!it.isConsumed && !inControl) bar.forceHitTest(false)
                else {
                    if (event.type == PointerEventType.Press) inControl = true
                    if (event.type == PointerEventType.Release) inControl = false
                    bar.forceHitTest(true)
                }
            }
        }
    }
}

@Composable
private fun NavArrow(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val onPicture = if (Sp.isDark) Color.White else Sp.shade(0xFF0D1B2E)
    Box(
        Modifier.size(28.dp).clip(CircleShape).background(onPicture.copy(alpha = 0.1f))
            .then(if (enabled) Modifier.clickable(onClick = onClick).handCursor() else Modifier),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, tint = onPicture.copy(alpha = if (enabled) 0.95f else 0.35f), modifier = Modifier.size(20.dp)) }
}

/** Search field (top of the sidebar). Ctrl K focuses it; Enter searches. */
@Composable
fun SearchField(search: SearchState, modifier: Modifier, onFocus: () -> Unit, onSubmit: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(search.focusTick) { if (search.focusTick > 0) runCatching { focus.requestFocus() } }
    val shape = RoundedCornerShape(19.dp)
    Row(
        modifier.height(38.dp).clip(shape)
            .background(Dk.Soft)
            .border(if (search.focused) 1.5.dp else 1.dp, if (search.focused) Sp.Accent else Color.Transparent, shape)
            .clickable { runCatching { focus.requestFocus() } }
            .padding(start = 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Search, null, tint = Dk.Dim, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (search.query.isEmpty()) Text(tr("Cari", "Search"), color = Dk.Muted, fontSize = 13.sp, maxLines = 1)
            BasicTextField(
                value = search.query,
                onValueChange = { search.type(it) },
                singleLine = true,
                textStyle = TextStyle(color = Sp.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = InterFont),
                cursorBrush = SolidColor(Sp.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search.submit(search.query, onSubmit); focusManager.clearFocus() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).textEntry()
                    .onFocusChanged {
                        if (it.isFocused && !search.focused) { search.start(); onFocus() }
                        search.focused = it.isFocused
                    }
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.Enter, Key.NumPadEnter -> { search.submit(search.query, onSubmit); focusManager.clearFocus(); true }
                            Key.Escape -> { focusManager.clearFocus(); true }
                            else -> false
                        }
                    },
            )
        }
        if (search.query.isNotEmpty()) {
            DkIconButton(Icons.Default.Close, tr("Hapus", "Clear"), {
                search.type(""); runCatching { focus.requestFocus() }
            }, size = 26.dp, iconSize = 15.dp)
        } else Text(
            "Ctrl K", color = Dk.Muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Dk.Hover).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
