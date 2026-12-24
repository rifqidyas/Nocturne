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
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.spooteer.data.ytmusic.SearchHints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jetbrains.WindowDecorations
import dev.spooteer.i18n.tr
import dev.spooteer.ui.screens.textEntry
import dev.spooteer.ui.theme.Sp

/** What the search page shows: moods and genres, or the results of [SearchState.submitted]. */
enum class SearchMode { BROWSE, RESULTS }

/**
 * The search field in the sidebar and the panel under it. The page only changes when you ask
 * for it (Enter, or a line of the panel): clicking the field or typing leaves it alone.
 */
class SearchState {
    var input by mutableStateOf(TextFieldValue(""))
    val query: String get() = input.text
    val focus = FocusRequester()
    /** The search that ran. */
    var submitted by mutableStateOf("")
    var mode by mutableStateOf(SearchMode.BROWSE)
    var focused by mutableStateOf(false)
    /** The panel under the field. */
    var open by mutableStateOf(false)
    var rows by mutableStateOf(emptyList<SearchRow>())
    /** [SearchRow.key] of the line chosen with the arrow keys; null = still in the text. */
    var selected by mutableStateOf<String?>(null)
    var hints by mutableStateOf<SearchHints?>(null)
    var hintsFailed by mutableStateOf(false)
    /** Suggestions already asked for, so going back a letter shows them at once. */
    val asked = object : LinkedHashMap<String, SearchHints>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SearchHints>) = size > 60
    }
    /** Where the field and the panel are in the window; a click anywhere else closes the panel. */
    var fieldBounds by mutableStateOf(Rect.Zero)
    var panelBounds = Rect.Zero
    /** Bumped to move the keyboard focus into the field (Ctrl K). */
    var focusTick by mutableIntStateOf(0)

    fun set(text: String) { input = TextFieldValue(text, TextRange(text.length)) }

    fun type(value: TextFieldValue) {
        if (value.text != input.text) { selected = null; open = true }
        input = value
    }

    /** Arrow keys: from the text to the first line and back. */
    fun move(by: Int) {
        if (!open) { open = true; return }
        if (rows.isEmpty()) return
        val to = (rows.indexOfFirst { it.key == selected } + by).coerceAtMost(rows.lastIndex)
        selected = if (to < 0) null else rows[to].key
    }

    fun close() { open = false; selected = null }

    /** A mouse press in the window; true when it was next to the search and closed the panel. */
    fun pressedAt(at: Offset): Boolean {
        val outside = open && !fieldBounds.contains(at) && !panelBounds.contains(at)
        if (outside) close()
        return outside
    }

    /** Runs the full search for [q]; false when there is nothing to search for. */
    fun submit(q: String): Boolean {
        val t = q.trim()
        if (t.isEmpty()) return false
        set(t)
        submitted = t
        mode = SearchMode.RESULTS
        close()
        return true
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

/**
 * Search field (top of the sidebar). Ctrl K focuses it with its text selected. ↑ ↓ go through the
 * panel, Enter opens (Shift + Enter plays), Esc goes back a step: line, text, then the panel.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun SearchField(search: SearchState, modifier: Modifier, onPick: (SearchRow, Boolean) -> Unit) {
    val focus = search.focus
    val focusManager = LocalFocusManager.current
    LaunchedEffect(search.focusTick) {
        if (search.focusTick > 0) {
            runCatching { focus.requestFocus() }
            search.input = search.input.copy(selection = TextRange(0, search.query.length))
            search.open = true
        }
    }
    val shape = RoundedCornerShape(19.dp)
    fun enter(play: Boolean) {
        val row = search.rows.firstOrNull { search.open && it.key == search.selected }
        when {
            row != null -> onPick(row, play)
            search.query.isBlank() -> onPick(SearchRow.Browse, false)
            else -> onPick(SearchRow.All(search.query.trim()), false)
        }
    }
    Row(
        modifier.height(38.dp).onGloballyPositioned { search.fieldBounds = it.boundsInRoot() }.clip(shape)
            .background(Dk.Soft)
            .border(if (search.focused) 1.5.dp else 1.dp, if (search.focused) Sp.Accent else Color.Transparent, shape)
            .onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) { search.open = true }
            .clickable { runCatching { focus.requestFocus() } }
            .padding(start = 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Search, null, tint = Dk.Dim, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (search.query.isEmpty()) Text(tr("Cari", "Search"), color = Dk.Muted, fontSize = 13.sp, maxLines = 1)
            BasicTextField(
                value = search.input,
                onValueChange = { search.type(it) },
                singleLine = true,
                textStyle = TextStyle(color = Sp.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = InterFont),
                cursorBrush = SolidColor(Sp.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { enter(false) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).textEntry()
                    .semantics { contentDescription = tr("Cari lagu, artis, atau album", "Search songs, artists or albums") }
                    .onFocusChanged {
                        if (it.isFocused && !search.focused) search.open = true
                        search.focused = it.isFocused
                    }
                    .onPreviewKeyEvent { e ->
                        // While an input method is composing a word, the keys are its own.
                        if (e.type != KeyEventType.KeyDown || search.input.composition != null) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.Enter, Key.NumPadEnter -> { enter(e.isShiftPressed); true }
                            Key.DirectionDown -> { search.move(1); true }
                            Key.DirectionUp -> { search.move(-1); true }
                            Key.Tab -> { search.close(); false }
                            Key.Escape -> {
                                when {
                                    search.open && search.selected != null -> search.selected = null
                                    search.query.isNotEmpty() -> search.type(TextFieldValue(""))
                                    else -> { search.close(); focusManager.clearFocus() }
                                }
                                true
                            }
                            else -> false
                        }
                    },
            )
        }
        if (search.query.isNotEmpty()) {
            DkIconButton(Icons.Default.Close, tr("Hapus", "Clear"), {
                search.type(TextFieldValue("")); runCatching { focus.requestFocus() }
            }, size = 26.dp, iconSize = 15.dp)
        } else Text(
            "Ctrl K", color = Dk.Muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Dk.Hover).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
