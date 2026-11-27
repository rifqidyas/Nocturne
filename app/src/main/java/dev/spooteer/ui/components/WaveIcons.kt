package dev.spooteer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Nocturne's own tab icons (drawn as strokes, tinted like any icon). */
object WaveIcons {
    private fun icon(name: String, width: Float, block: ImageVector.Builder.(Float) -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply { block(width) }.build()

    private fun ImageVector.Builder.stroke(width: Float, d: PathBuilder.() -> Unit) = path(
        stroke = SolidColor(Color.Black), strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = d,
    )

    /**
     * "Koleksi": a shelf with books, inspired by Spotify's library icon but not the same:
     * two upright books of different heights, one leaning book, and the shelf under them.
     */
    private fun library(width: Float, name: String) = icon(name, width) { w ->
        stroke(w) { moveTo(5f, 5f); lineTo(5f, 18f) }          // tall book
        stroke(w) { moveTo(9.5f, 8f); lineTo(9.5f, 18f) }      // short book
        stroke(w) { moveTo(13.6f, 6.4f); lineTo(18.6f, 17.4f) } // leaning book
        stroke(w * 0.85f) { moveTo(3f, 21f); lineTo(21f, 21f) } // shelf
    }

    val Library = library(1.9f, "Library")
    val LibraryFilled = library(2.7f, "LibraryFilled")

    /** "Kenali musik": sound bars inside a circle. */
    private fun recognize(width: Float, name: String) = icon(name, width) { w ->
        stroke(w) {
            moveTo(2.5f, 12f)
            arcTo(9.5f, 9.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 21.5f, y1 = 12f)
            arcTo(9.5f, 9.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 2.5f, y1 = 12f)
        }
        stroke(w) { moveTo(8f, 10.5f); lineTo(8f, 13.5f) }
        stroke(w) { moveTo(12f, 7.5f); lineTo(12f, 16.5f) }
        stroke(w) { moveTo(16f, 9.5f); lineTo(16f, 14.5f) }
    }

    val Recognize = recognize(1.9f, "Recognize")
    val RecognizeFilled = recognize(2.6f, "RecognizeFilled")
}
