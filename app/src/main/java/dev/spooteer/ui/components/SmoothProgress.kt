package dev.spooteer.ui.components

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.playback.PlayerController

/**
 * Playback position that moves every frame instead of jumping every 500 ms: between
 * the player's ticks it is extrapolated from the clock. Only the code that *draws*
 * reads it, so nothing is recomposed per frame. Lite mode updates at ~30 fps.
 */
class SmoothPosition(val positionMs: State<Long>, val durationMs: State<Long>) {
    /** 0..1, for progress bars; read it while drawing. */
    fun fraction(): Float = durationMs.value.let { d -> if (d > 0) (positionMs.value.toFloat() / d).coerceIn(0f, 1f) else 0f }
}

/**
 * [minFrameMs]: how often it may move. 0 = every frame (the big seek bar); a slow tiny
 * ring doesn't need that, and redrawing less keeps the GPU free for scrolling.
 */
@Composable
fun rememberSmoothPosition(
    player: PlayerController, playing: Boolean, active: Boolean, lite: Boolean, minFrameMs: Long = 0,
): SmoothPosition {
    val tick by player.position.collectAsStateWithLifecycle()
    val out = remember { mutableLongStateOf(tick.positionMs) }
    val duration = remember { mutableLongStateOf(tick.durationMs) }
    LaunchedEffect(tick, playing, active) {
        out.longValue = tick.positionMs
        duration.longValue = tick.durationMs
        if (!playing || !active) return@LaunchedEffect
        val base = tick.positionMs
        val end = if (tick.durationMs > 0) tick.durationMs else Long.MAX_VALUE
        val t0 = withFrameMillis { it }
        var last = t0
        val gap = maxOf(minFrameMs, if (lite) 33L else 0L)
        while (true) {
            withFrameMillis { now ->
                if (now - last >= gap) {
                    last = now
                    out.longValue = (base + (now - t0)).coerceAtMost(end)
                }
            }
        }
    }
    return remember { SmoothPosition(out, duration) }
}

/**
 * Seek bar drawn directly on the canvas: the thumb glides with the music without
 * recomposing anything. Drag or tap to seek (one seek on release).
 */
@Composable
fun SmoothSeekBar(
    positionMs: State<Long>,
    durationMs: Long,
    active: Color,
    inactive: Color,
    onSeek: (Long) -> Unit,
    onDragPreview: (Long?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    Box(
        modifier.fillMaxWidth().height(32.dp)
            .pointerInput(durationMs) {
                detectTapGestures { o ->
                    if (durationMs > 0) onSeek((o.x / size.width).coerceIn(0f, 1f).times(durationMs).toLong())
                }
            }
            .pointerInput(durationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> dragFraction = (o.x / size.width).coerceIn(0f, 1f); onDragPreview((dragFraction!! * durationMs).toLong()) },
                    onDragEnd = {
                        dragFraction?.let { if (durationMs > 0) onSeek((it * durationMs).toLong()) }
                        dragFraction = null; onDragPreview(null)
                    },
                    onDragCancel = { dragFraction = null; onDragPreview(null) },
                ) { change, dx ->
                    change.consume()
                    dragFraction = ((dragFraction ?: 0f) + dx / size.width).coerceIn(0f, 1f)
                    onDragPreview((dragFraction!! * durationMs).toLong())
                }
            }
            .drawBehind {
                val f = dragFraction ?: if (durationMs > 0) (positionMs.value.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                val h = 4.dp.toPx()
                val y = size.height / 2
                val r = CornerRadius(h / 2, h / 2)
                drawRoundRect(inactive, Offset(0f, y - h / 2), Size(size.width, h), r)
                drawRoundRect(active, Offset(0f, y - h / 2), Size(size.width * f, h), r)
                val thumb = if (dragFraction != null) 9.dp.toPx() else 7.dp.toPx()
                drawCircle(active, thumb, Offset(size.width * f, y))
            },
    )
}
