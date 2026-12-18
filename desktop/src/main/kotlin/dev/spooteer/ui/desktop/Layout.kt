package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.composed
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.onPointerEvent
import kotlinx.coroutines.launch
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.spooteer.data.local.PropertiesFile
import dev.spooteer.desktop.AppDirs
import java.io.File

/** Window layout remembered between runs: the right column's width. */
object LayoutPrefs {
    private val file = PropertiesFile(File(AppDirs.files, "layout.properties"))

    const val SIDE_MIN = 260f
    const val SIDE_MAX = 440f

    var sideWidth by mutableStateOf(file.get("side.width")?.toFloatOrNull()?.coerceIn(SIDE_MIN, SIDE_MAX) ?: 300f)
        private set

    fun setSide(width: Float) { sideWidth = width.coerceIn(SIDE_MIN, SIDE_MAX) }
    fun save() = file.put("side.width", sideWidth.toString())
}

/**
 * The line between two columns; dragging it sideways resizes them ([onDrag] gets the movement in
 * dp, positive = to the right). The line gets brighter while the mouse is over it.
 */
@Composable
fun ResizeGap(onDrag: (Float) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val dragged by source.collectIsDraggedAsState()
    Box(
        modifier.width(9.dp).fillMaxHeight()
            .hoverable(source)
            .pointerHoverIcon(PointerIcon(java.awt.Cursor(java.awt.Cursor.E_RESIZE_CURSOR)))
            .draggable(
                rememberDraggableState { px -> onDrag(with(density) { px.toDp().value }) },
                Orientation.Horizontal, interactionSource = source,
                onDragStopped = { onDone() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        val on = hovered || dragged
        Box(Modifier.width(if (on) 2.dp else 1.dp).fillMaxHeight().padding(vertical = if (on) 16.dp else 0.dp)
            .background(if (on) Dk.Muted else Dk.Edge))
    }
}

/**
 * Gentle mouse-wheel scrolling for a list: each notch adds to where the list is heading, and
 * the list eases there (like a browser) instead of jumping a fixed step. Touchpad scrolling
 * still works (its small steps just ease too). Shift + wheel (sideways) is left alone.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun Modifier.smoothWheel(state: androidx.compose.foundation.gestures.ScrollableState, stepDp: Float = 110f): Modifier = this.composed {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val density = LocalDensity.current
    val remaining = remember { floatArrayOf(0f) }
    val job = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    this.onPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Scroll, androidx.compose.ui.input.pointer.PointerEventPass.Initial) { e ->
        val change = e.changes.firstOrNull() ?: return@onPointerEvent
        val d = change.scrollDelta
        if (kotlin.math.abs(d.y) <= kotlin.math.abs(d.x) || e.keyboardModifiers.isShiftPressed) return@onPointerEvent
        change.consume()
        remaining[0] += d.y * with(density) { stepDp.dp.toPx() }
        if (job[0]?.isActive == true) return@onPointerEvent
        job[0] = scope.launch {
            state.scroll(androidx.compose.foundation.MutatePriority.UserInput) {
                var last = androidx.compose.runtime.withFrameNanos { it }
                while (kotlin.math.abs(remaining[0]) > 0.5f) {
                    val now = androidx.compose.runtime.withFrameNanos { it }
                    val dt = ((now - last) / 1_000_000f).coerceIn(1f, 50f)
                    last = now
                    val step = remaining[0] * (1f - kotlin.math.exp(-dt / 75f))
                    val used = scrollBy(step)
                    remaining[0] -= step
                    // Reached the top or bottom: drop the rest.
                    if (kotlin.math.abs(step) > 1f && kotlin.math.abs(used) < kotlin.math.abs(step) * 0.5f) remaining[0] = 0f
                }
                remaining[0] = 0f
            }
        }
    }
}

/** [androidx.compose.foundation.lazy.LazyColumn] with [smoothWheel]. */
@Composable
fun SmoothLazyColumn(
    modifier: Modifier = Modifier,
    state: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    contentPadding: androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues(0.dp),
    verticalArrangement: androidx.compose.foundation.layout.Arrangement.Vertical = androidx.compose.foundation.layout.Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) = androidx.compose.foundation.lazy.LazyColumn(
    modifier.smoothWheel(state), state, contentPadding,
    verticalArrangement = verticalArrangement, horizontalAlignment = horizontalAlignment, content = content,
)

/** `verticalScroll(rememberScrollState())` with [smoothWheel]. */
fun Modifier.smoothVerticalScroll(): Modifier = this.composed {
    val s = androidx.compose.foundation.rememberScrollState()
    this.smoothWheel(s).verticalScroll(s)
}

/** A plain 1dp line between two columns. */
@Composable
fun ColumnLine() = Box(Modifier.width(1.dp).fillMaxHeight().background(Dk.Edge))

/**
 * Behind the glass sheet, like the phone: the palette's faint blue glow at the top fading into the
 * plain background, and while a song plays a little of its cover colour rising from the bottom.
 */
fun DrawScope.drawAppBackdrop(glow: List<Color>, art: Color?, dark: Boolean) {
    drawRect(Brush.verticalGradient(glow, startY = 0f, endY = size.height * 0.55f))
    if (art != null) drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, art.copy(alpha = if (dark) 0.28f else 0.16f)),
            startY = size.height * 0.5f, endY = size.height,
        ),
    )
}
