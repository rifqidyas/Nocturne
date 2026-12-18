package dev.spooteer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.spooteer.data.account.PhotoCrop
import dev.spooteer.i18n.tr
import dev.spooteer.ui.theme.Sp
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Cutting a profile photo out of a picture. The editor and the saved photo are drawn by the same code. */
object PhotoDrawing {
    /** Draws the cropped photo into a square of [side] px whose middle is [center]; the photo may reach beyond it. */
    fun draw(canvas: Canvas, image: ImageBitmap, crop: PhotoCrop, center: Offset, side: Float, paint: Paint) {
        val long = max(image.width, image.height).toFloat(); val short = min(image.width, image.height).toFloat()
        val w = side * crop.zoom * image.width / short
        val h = side * crop.zoom * image.height / short
        if (long <= 0f) return
        canvas.save()
        canvas.translate(center.x + crop.x * side, center.y + crop.y * side)
        canvas.rotate(90f * crop.turns)
        canvas.drawImageRect(image, dstOffset = IntOffset((-w / 2).roundToInt(), (-h / 2).roundToInt()), dstSize = IntSize(w.roundToInt(), h.roundToInt()), paint = paint)
        canvas.restore()
    }

    /** The finished photo, [size] × [size]. Where the photo doesn't reach ([PhotoCrop.zoom] < 1): [fill]. */
    fun render(image: ImageBitmap, crop: PhotoCrop, fill: Color, size: Int): ImageBitmap {
        // Halved first when it gets much smaller, or fine detail turns into noise.
        var from = image
        while (min(from.width, from.height) / crop.zoom > size * 2.2f && min(from.width, from.height) > 2) from = scaled(from, from.width / 2, from.height / 2)
        val out = ImageBitmap(size, size)
        val canvas = Canvas(out)
        canvas.drawRect(Rect(0f, 0f, size.toFloat(), size.toFloat()), Paint().apply { color = fill })
        draw(canvas, from, crop, Offset(size / 2f, size / 2f), size.toFloat(), smooth())
        return out
    }

    /** A picture as chosen -> at most [limit] px long, on white where it is transparent (JPEG has no transparency). */
    fun prepare(image: ImageBitmap, limit: Int = 1600): ImageBitmap {
        var from = image
        while (max(from.width, from.height) >= limit * 2) from = scaled(from, from.width / 2, from.height / 2)
        val k = min(1f, limit.toFloat() / max(from.width, from.height))
        return scaled(from, (from.width * k).roundToInt().coerceAtLeast(1), (from.height * k).roundToInt().coerceAtLeast(1))
    }

    /** The photo's average colour: calm around a photo that doesn't fill the frame. */
    fun average(image: ImageBitmap): Color {
        var from = image
        while (max(from.width, from.height) > 48) from = scaled(from, max(1, from.width / 2), max(1, from.height / 2))
        val px = IntArray(from.width * from.height).also { from.readPixels(it) }
        fun mean(shift: Int) = (px.sumOf { ((it shr shift) and 0xFF).toLong() } / px.size).toInt()
        return Color(mean(16), mean(8), mean(0))
    }

    private fun scaled(image: ImageBitmap, w: Int, h: Int): ImageBitmap {
        val out = ImageBitmap(w, h)
        val canvas = Canvas(out)
        canvas.drawRect(Rect(0f, 0f, w.toFloat(), h.toFloat()), Paint().apply { color = Color.White })
        canvas.drawImageRect(image, dstSize = IntSize(w, h), paint = smooth())
        return out
    }

    fun smooth() = Paint().apply { filterQuality = FilterQuality.High; isAntiAlias = true }
}

/**
 * "Atur foto": move the photo under the round frame, zoom (pinch, mouse wheel, slider, double
 * tap) and turn it. [image] comes from [PhotoDrawing.prepare].
 */
@Composable
fun PhotoEditor(image: ImageBitmap, start: PhotoCrop, onDismiss: () -> Unit, onDone: (PhotoCrop, fill: Color) -> Unit) {
    val w = image.width; val h = image.height
    var crop by remember(image) { mutableStateOf(start.limited(w, h)) }
    val fill = remember(image) { PhotoDrawing.average(image) }
    val least = PhotoCrop.minZoom(w, h)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Column(
            Modifier.padding(16.dp).widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sp.CardHigh).verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(tr("Atur foto", "Adjust photo"), style = MaterialTheme.typography.titleLarge, color = Sp.Text, modifier = Modifier.fillMaxWidth())
            Text(
                tr("Geser untuk memindahkan, cubit atau putar roda mouse untuk zoom.", "Drag to move, pinch or use the mouse wheel to zoom."),
                style = MaterialTheme.typography.bodySmall, color = Sp.TextDim, modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 14.dp),
            )
            Frame(image, crop, fill) { change -> crop = change(crop) }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { crop = crop.zoomed(1 / 1.25f, 0f, 0f, w, h) }) { Icon(Icons.Default.ZoomOut, tr("Perkecil", "Zoom out"), tint = Sp.TextDim) }
                // Every step of the slider zooms by the same factor: as fine near the whole photo as close up.
                Slider(
                    value = ln(crop.zoom / least) / ln(PhotoCrop.MAX_ZOOM / least),
                    onValueChange = { v -> crop = crop.zoomed(least * (PhotoCrop.MAX_ZOOM / least).pow(v) / crop.zoom, 0f, 0f, w, h) },
                    colors = SliderDefaults.colors(thumbColor = Sp.Accent, activeTrackColor = Sp.Accent),
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Zoom" },
                )
                IconButton(onClick = { crop = crop.zoomed(1.25f, 0f, 0f, w, h) }) { Icon(Icons.Default.ZoomIn, tr("Perbesar", "Zoom in"), tint = Sp.TextDim) }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { crop = crop.turned(w, h) }) {
                    Icon(Icons.AutoMirrored.Filled.RotateRight, null, tint = Sp.Accent, modifier = Modifier.size(20.dp))
                    Text(tr("Putar", "Rotate"), color = Sp.Accent, modifier = Modifier.padding(start = 6.dp))
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { crop = PhotoCrop() }, enabled = crop != PhotoCrop()) { Text(tr("Atur ulang", "Reset")) }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text(tr("Batal", "Cancel"), color = Sp.TextDim) }
                Spacer(Modifier.size(8.dp))
                Button(onClick = { onDone(crop, fill) }, shape = CircleShape, colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent)) {
                    Text(tr("Pakai foto", "Use photo"), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** The photo with everything outside the round frame dimmed. [onChange] gets how to change the crop. */
@Composable
private fun Frame(image: ImageBitmap, crop: PhotoCrop, fill: Color, onChange: ((PhotoCrop) -> PhotoCrop) -> Unit) {
    val w = image.width; val h = image.height
    val label = tr("Foto, geser untuk memindahkan", "Photo, drag to move")
    val change by androidx.compose.runtime.rememberUpdatedState(onChange)
    val paint = remember { PhotoDrawing.smooth() }
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp)).clipToBounds().semantics { contentDescription = label }
            .pointerInput(image) {
                detectTapGestures(onDoubleTap = { at ->
                    val p = at.inFrame(size)
                    change { if (it.zoom > 1.6f) it.zoomed(1f / it.zoom, p.x, p.y, w, h) else it.zoomed(2f, p.x, p.y, w, h) }
                })
            }
            .pointerInput(image) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pan = event.calculatePan(); val zoom = event.calculateZoom()
                        val side = FRAME * min(size.width, size.height)
                        if (pan != Offset.Zero || abs(zoom - 1) > 0.0001f) {
                            val p = event.calculateCentroid(useCurrent = false).inFrame(size)
                            change { it.zoomed(zoom, p.x, p.y, w, h).moved(pan.x / side, pan.y / side, w, h) }
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(image) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type != PointerEventType.Scroll) continue
                        val c = event.changes.first()
                        val p = c.position.inFrame(size)
                        change { it.zoomed(1.12f.pow(-c.scrollDelta.y), p.x, p.y, w, h) }
                        c.consume()
                    }
                }
            },
    ) {
        val side = FRAME * size.minDimension
        val box = Rect(center - Offset(side / 2, side / 2), Size(side, side))
        drawRect(fill)
        drawIntoCanvas { PhotoDrawing.draw(it, image, crop, center, side, paint) }
        val outside = Path().apply { fillType = PathFillType.EvenOdd; addRect(Rect(Offset.Zero, size)); addOval(box) }
        drawPath(outside, Color.Black.copy(alpha = 0.6f))
        drawCircle(Color.White, side / 2, center, style = Stroke(2.dp.toPx()))
    }
}

/** The round frame's width, of the whole view's. */
private const val FRAME = 0.84f

/** A place in the view as the crop counts it: frame widths from the middle. */
private fun Offset.inFrame(view: IntSize): Offset {
    val side = FRAME * min(view.width, view.height)
    return Offset((x - view.width / 2f) / side, (y - view.height / 2f) / side)
}
