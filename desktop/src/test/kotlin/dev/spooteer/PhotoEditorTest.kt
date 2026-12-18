package dev.spooteer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.runDesktopComposeUiTest
import dev.spooteer.data.account.PhotoCrop
import dev.spooteer.i18n.Lang
import dev.spooteer.ui.components.PhotoDrawing
import dev.spooteer.ui.components.PhotoEditor
import dev.spooteer.ui.screens.ProfilePhoto
import dev.spooteer.ui.theme.SpooteerTheme
import dev.spooteer.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

/** "Atur foto": the sums, the finished photo, and the editor used by hand. */
@OptIn(ExperimentalTestApi::class)
class PhotoEditorTest {
    /** Left third red, middle green, right blue; a black bar along the top. */
    private fun picture(w: Int = 900, h: Int = 300) = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).apply {
        createGraphics().apply {
            listOf(java.awt.Color.RED, java.awt.Color.GREEN, java.awt.Color.BLUE).forEachIndexed { i, c -> color = c; fillRect(i * w / 3, 0, w / 3, h) }
            color = java.awt.Color.BLACK; fillRect(0, 0, w, h / 10); dispose()
        }
    }
    private val wide = picture().toComposeImageBitmap()
    private fun render(crop: PhotoCrop, image: ImageBitmap = wide) = PhotoDrawing.render(image, crop.limited(image.width, image.height), Color.Magenta, 100)
    private fun at(i: ImageBitmap, x: Int, y: Int): String {
        val c = Color(IntArray(1).also { i.readPixels(it, x, y, 1, 1) }[0])
        return listOf("red" to Color.Red, "green" to Color.Green, "blue" to Color.Blue, "black" to Color.Black, "white" to Color.White, "fill" to Color.Magenta)
            .minBy { (_, k) -> abs(k.red - c.red) + abs(k.green - c.green) + abs(k.blue - c.blue) }.first
    }

    @Test fun theFrameStaysFull() {
        val c = PhotoCrop().moved(5f, 5f, 900, 300)
        assertEquals("only as far as the photo goes", 1f, c.x, 0.001f); assertEquals(0f, c.y, 0.001f)
        assertEquals(PhotoCrop.MAX_ZOOM, PhotoCrop().zoomed(100f, 0f, 0f, 900, 300).zoom, 0.001f)
        val all = PhotoCrop(x = 1f).zoomed(0.001f, 0f, 0f, 900, 300)
        assertEquals("the whole photo", 1f / 3, all.zoom, 0.001f); assertEquals(0f, all.x, 0.001f)
        // A square photo can't get smaller than the frame.
        assertEquals(1f, PhotoCrop().zoomed(0.1f, 0f, 0f, 500, 500).zoom, 0.001f)
        assertEquals(PhotoCrop(), PhotoCrop(zoom = Float.MIN_VALUE, x = 9f, turns = 4).limited(500, 500))
    }

    @Test fun zoomKeepsTheSpotUnderTheFingers() {
        val c = PhotoCrop(zoom = 2f, x = 0.1f, y = -0.1f); val z = c.zoomed(1.5f, 0.3f, 0.2f, 900, 900)
        // Where that spot is in the photo, before and after.
        assertEquals((0.3f - c.x) / c.zoom, (0.3f - z.x) / z.zoom, 0.001f); assertEquals((0.2f - c.y) / c.zoom, (0.2f - z.y) / z.zoom, 0.001f)
        var t = c; repeat(4) { t = t.turned(900, 600) }
        assertEquals(c, t)
        var n = PhotoCrop(); repeat(4) { n = n.turned(900, 600) }
        assertEquals(PhotoCrop(), n)
    }

    @Test fun theFinishedPhotoIsWhatWasChosen() {
        assertEquals("green", at(render(PhotoCrop()), 50, 50)); assertEquals("black", at(render(PhotoCrop()), 50, 4))
        assertEquals("red", at(render(PhotoCrop(x = 1f)), 50, 50)); assertEquals("blue", at(render(PhotoCrop(x = -1f)), 50, 50))
        // All of it: three colours across, the fill above and below.
        val all = render(PhotoCrop(zoom = 0.1f))
        assertEquals(listOf("red", "green", "blue"), listOf(15, 50, 85).map { at(all, it, 52) }); assertEquals("fill", at(all, 50, 10)); assertEquals("fill", at(all, 50, 90))
        // A quarter turn clockwise: the left end is on top, the black bar on the right.
        val turned = render(PhotoCrop(zoom = 0.1f, turns = 1))
        assertEquals(listOf("red", "green", "blue"), listOf(15, 50, 85).map { at(turned, 45, it) }); assertEquals("black", at(turned, 65, 50))
    }

    @Test fun picturesAreReadTheRightWayUp() {
        fun bytes(i: BufferedImage, type: String) = ByteArrayOutputStream().also { ImageIO.write(i, type, it) }.toByteArray()
        assertNull(ProfilePhoto.decode("not a picture".toByteArray()))
        // A phone's camera held sideways: the JPEG says "turn me a quarter clockwise" (EXIF orientation 6).
        val jpeg = bytes(picture(), "jpg")
        val exif = "Exif\u0000\u0000MM\u0000*\u0000\u0000\u0000\u0008\u0000\u0001\u0001\u0012\u0000\u0003\u0000\u0000\u0000\u0001\u0000\u0006\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        val sideways = jpeg.copyOf(2) + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, (exif.size + 2).toByte()) + exif + jpeg.drop(2)
        val up = ProfilePhoto.decode(sideways)!!
        assertEquals(300 to 900, up.width to up.height); assertEquals("red", at(up, 100, 50)); assertEquals("blue", at(up, 100, 850))
        // Transparent parts turn white, not black; big pictures get smaller, small ones stay.
        val clear = PhotoDrawing.prepare(ProfilePhoto.decode(bytes(BufferedImage(4000, 1000, BufferedImage.TYPE_INT_ARGB), "png"))!!)
        assertEquals(1600 to 400, clear.width to clear.height); assertEquals("white", at(clear, 800, 200))
        assertEquals(50 to 20, PhotoDrawing.prepare(ImageBitmap(50, 20)).let { it.width to it.height })
        val thirds = picture().apply { createGraphics().apply { listOf(0xFF0000, 0x00FF00, 0x0000FF).forEachIndexed { i, c -> color = java.awt.Color(c); fillRect(i * 300, 0, 300, 300) } } }
        PhotoDrawing.average(thirds.toComposeImageBitmap()).let { c -> listOf(c.red, c.green, c.blue).forEach { assertEquals(1f / 3, it, 0.02f) } }
    }

    private fun editor(image: ImageBitmap = wide, start: PhotoCrop = PhotoCrop(), test: ComposeUiTest.(() -> PhotoCrop) -> Unit) = runDesktopComposeUiTest(480, 800) {
        Lang.apply("ID")
        var done: PhotoCrop? = null
        setContent { SpooteerTheme(ThemeMode.DARK) { PhotoEditor(image, start, onDismiss = {}) { c, _ -> done = c } } }
        test { onNodeWithText("Pakai foto").performClick(); waitForIdle(); done!! }
    }
    private val frame = "Foto, geser untuk memindahkan"

    @Test fun dragMovesThePhoto() = editor { done ->
        onNodeWithContentDescription(frame).performTouchInput { down(center); moveBy(Offset(width * 0.42f, 60f)); up() }
        val c = done()
        assertEquals("half a frame to the right", 0.5f, c.x, 0.02f); assertEquals(0f, c.y, 0.001f); assertEquals(1f, c.zoom, 0.001f)
    }

    @Test fun pinchWheelAndDoubleTapZoom() = editor { done ->
        onNodeWithContentDescription(frame).performTouchInput { pinch(center - Offset(40f, 0f), center - Offset(100f, 0f), center + Offset(40f, 0f), center + Offset(100f, 0f)) }
        val pinched = done().zoom
        assertTrue("$pinched", pinched in 2.1f..2.7f)
        onNodeWithContentDescription(frame).performMouseInput { moveTo(center); scroll(-2f) }
        assertEquals(pinched * 1.2544f, done().zoom, 0.05f)
        onNodeWithContentDescription(frame).performMouseInput { moveTo(center); scroll(60f) }
        assertEquals("the whole photo", 1f / 3, done().zoom, 0.001f)
        onNodeWithText("Atur ulang").performClick()
        assertEquals(PhotoCrop(), done())
        onNodeWithContentDescription(frame).performTouchInput { down(center); up(); advanceEventTime(80); down(center); up() }
        assertEquals(2f, done().zoom, 0.01f)
    }

    @Test fun sliderButtonsAndTurning() = editor { done ->
        onNodeWithContentDescription("Zoom").performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        assertEquals(5f, done().zoom, 0.01f)
        onNodeWithContentDescription("Zoom").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        assertEquals(1f / 3, done().zoom, 0.01f)
        onNodeWithContentDescription("Perbesar").performClick(); onNodeWithContentDescription("Perbesar").performClick(); onNodeWithContentDescription("Perkecil").performClick()
        assertEquals(1.25f / 3, done().zoom, 0.01f)
        onNodeWithText("Putar").performClick()
        assertEquals(1, done().turns)
    }

    @Test fun picturesOfTheEditor() {
        val out = File("build/test-shots").apply { mkdirs() }
        val photo = BufferedImage(1200, 800, BufferedImage.TYPE_INT_RGB).apply { createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
            paint = java.awt.GradientPaint(0f, 0f, java.awt.Color(250, 180, 120), 0f, 800f, java.awt.Color(70, 90, 160)); fillRect(0, 0, 1200, 800)
            color = java.awt.Color(60, 45, 60); fillOval(650, 430, 420, 520); color = java.awt.Color(235, 190, 160); fillOval(760, 220, 200, 250); dispose() } }.toComposeImageBitmap()
        for ((name, crop) in listOf("atur-foto" to PhotoCrop(), "atur-foto-semua" to PhotoCrop(zoom = 0.1f))) editor(photo, crop) {
            val img = onAllNodes(isRoot()).onLast().captureToImage()
            val awt = BufferedImage(img.width, img.height, BufferedImage.TYPE_INT_ARGB); val px = IntArray(img.width * img.height); img.readPixels(px); awt.setRGB(0, 0, img.width, img.height, px, 0, img.width)
            ImageIO.write(awt, "png", out.resolve("$name.png"))
        }
    }
}
