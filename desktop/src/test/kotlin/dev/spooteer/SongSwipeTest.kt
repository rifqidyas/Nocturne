package dev.spooteer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import coil3.ColorImage
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import dev.spooteer.data.model.Track
import dev.spooteer.i18n.Lang
import dev.spooteer.ui.components.QueueSong
import dev.spooteer.ui.components.SongSwipe
import dev.spooteer.ui.components.SwipeCovers
import dev.spooteer.ui.components.SwipeSongs
import dev.spooteer.ui.components.SwipeTitles
import dev.spooteer.ui.components.rememberSongSwipe
import dev.spooteer.ui.components.songSwipe
import dev.spooteer.ui.screens.NextSongRow
import dev.spooteer.ui.theme.SpooteerTheme
import dev.spooteer.ui.theme.ThemeMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** Swiping the mini player: the next song comes along with the finger. */
@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class SongSwipeTest {
    private val out = File("build/test-shots").apply { mkdirs() }

    // Covers in one colour, without the internet: "red", "green", "blue".
    @Before fun covers() = SingletonImageLoader.setUnsafe(ImageLoader.Builder(PlatformContext.INSTANCE).components {
        add(Interceptor { chain -> SuccessResult(ColorImage(mapOf("red" to 0xFFFF0000, "green" to 0xFF00FF00, "blue" to 0xFF0000FF).getValue(chain.request.data as String).toInt(), 80, 80), chain.request, DataSource.MEMORY) })
    }.build())
    @After fun noCovers() = SingletonImageLoader.reset()

    private val queue = listOf(
        Track("yt:a", "Lagu pertama", listOf("Artis A"), artworkUrl = "red"),
        Track("yt:b", "Lagu kedua dengan judul yang sangat panjang", listOf("Artis B"), artworkUrl = "green"),
        Track("yt:c", "Lagu ketiga", listOf("Artis C"), artworkUrl = "blue"),
    )

    /** A player with [queue]; [obeys] = false: skipping does nothing. */
    private inner class Fake(val songs: List<Track> = queue, val repeat: Boolean = false, val obeys: Boolean = true, at: Int = 0) {
        var index by mutableStateOf(at)
        val skips = mutableListOf<String>()
        lateinit var swipe: SongSwipe
        private fun song(i: Int) = (if (repeat) i.mod(songs.size) else i).let { n -> songs.getOrNull(n)?.let { QueueSong(it, n) } }
        fun now() = SwipeSongs(song(index)!!, song(index - 1), song(index + 1))
        fun skip(next: Boolean) { skips += if (next) "next" else "previous"; if (obeys) index = song(if (next) index + 1 else index - 1)!!.index }
    }

    private fun mini(f: Fake, test: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(400, 100) {
        setContent {
            SpooteerTheme(ThemeMode.DARK) {
                val songs = f.now()
                f.swipe = rememberSongSwipe(songs)
                Box(Modifier.padding(10.dp)) {
                    Row(
                        Modifier.testTag("mini").fillMaxWidth().height(66.dp).clip(CircleShape).background(Color(0xFF1A1D23))
                            .songSwipe(f.swipe, enabled = true, f::skip).padding(start = 12.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SwipeCovers(f.swipe, songs, 44.dp, Modifier.testTag("cover"))
                        Spacer(Modifier.width(12.dp))
                        SwipeTitles(f.swipe, songs, Modifier.weight(1f).testTag("titles"))
                        Spacer(Modifier.size(142.dp))
                    }
                }
            }
        }
        waitForIdle()
        test()
    }

    private fun ComposeUiTest.press(dx: Float, steps: Int = 10) = onNodeWithTag("mini").performTouchInput {
        down(Offset(width / 2f, height / 2f)); moveBy(Offset(if (dx < 0) -viewConfiguration.touchSlop else viewConfiguration.touchSlop, 0f))
        repeat(steps) { moveBy(Offset(dx / steps, 0f), delayMillis = 40) }
    }
    private fun ComposeUiTest.letGo() = onNodeWithTag("mini").performTouchInput { advanceEventTime(300); up() }

    private fun ComposeUiTest.shot(name: String) = onNodeWithTag("mini").captureToImage().let { img ->
        val px = IntArray(img.width * img.height); img.readPixels(px)
        BufferedImage(img.width, img.height, BufferedImage.TYPE_INT_ARGB).also { it.setRGB(0, 0, img.width, img.height, px, 0, img.width); ImageIO.write(it, "png", out.resolve("$name.png")) }
    }
    private fun BufferedImage.colorAt(x: Int, y: Int) = Color(getRGB(x, y)).let { if (it.red > 0.6f) "red" else if (it.green > 0.6f) "green" else if (it.blue > 0.6f) "blue" else "none" }

    @Test fun theNextSongComesAlong() = Fake().let { f ->
        mini(f) {
            waitUntil(timeoutMillis = 5_000) { shot("geser-0").colorAt(34, 33) == "red" }
            press(-90f)
            assertTrue("${f.swipe.offset}", f.swipe.offset in -0.7f..-0.3f)
            val half = shot("geser-1")
            // Both covers in the round frame, the current one leaving on the left.
            assertEquals(listOf("red", "green"), listOf(half.colorAt(16, 33), half.colorAt(52, 33)))
            assertEquals("nothing skipped while the finger is down", emptyList<String>(), f.skips)
            letGo(); waitForIdle()
            assertEquals(listOf("next"), f.skips); assertEquals(1, f.index); assertEquals(0f, f.swipe.offset, 0.001f)
            assertEquals("green", shot("geser-2").colorAt(34, 33))
            onNodeWithText("Lagu kedua dengan judul yang sangat panjang").assertExists()
        }
    }

    @Test fun theSongKeepsItsPlaceWhenItTakesOver() = Fake().let { f ->
        mini(f) {
            mainClock.autoAdvance = false
            press(-90f)
            val before = f.swipe.offset
            letGo()
            // Frame by frame: the next song only ever moves left, without a jump.
            var place = before + 1
            repeat(60) {
                mainClock.advanceTimeByFrame()
                val now = if (f.index == 1 && f.swipe.offset > 0) f.swipe.offset else if (f.swipe.offset == 0f) 0f else f.swipe.offset + 1
                assertTrue("$place -> $now", now <= place + 0.001f && place - now < 0.25f)
                place = now
            }
            assertEquals(0f, place, 0.001f)
        }
    }

    @Test fun aShortSwipeGoesBack() = Fake(at = 1).let { f ->
        mini(f) {
            press(-30f); letGo(); waitForIdle()
            press(30f); letGo(); waitForIdle()
            assertEquals(emptyList<String>(), f.skips); assertEquals(0f, f.swipe.offset, 0.001f)
            press(90f); letGo(); waitForIdle()
            assertEquals(listOf("previous"), f.skips); assertEquals(0, f.index)
            // Nothing before the first song: it gives a little and comes back.
            press(150f); assertTrue("${f.swipe.offset}", f.swipe.offset in 0.05f..0.2f)
            letGo(); waitForIdle()
            assertEquals(listOf("previous"), f.skips); assertEquals(0f, f.swipe.offset, 0.001f)
        }
    }

    @Test fun quickFlicksEachSkipOne() = Fake().let { f ->
        mini(f) {
            mainClock.autoAdvance = false
            repeat(2) {
                onNodeWithTag("mini").performTouchInput { down(center); repeat(5) { moveBy(Offset(-14f, 0f), delayMillis = 8) }; up() }
                repeat(3) { mainClock.advanceTimeByFrame() }
            }
            mainClock.autoAdvance = true; waitForIdle()
            assertEquals(listOf("next", "next"), f.skips); assertEquals(2, f.index); assertEquals(0f, f.swipe.offset, 0.001f)
        }
    }

    @Test fun flickingBackCancels() = Fake(at = 1).let { f ->
        mini(f) {
            press(-90f)
            onNodeWithTag("mini").performTouchInput { repeat(4) { moveBy(Offset(12f, 0f), delayMillis = 8) }; up() }
            waitForIdle()
            assertEquals(emptyList<String>(), f.skips); assertEquals(0f, f.swipe.offset, 0.001f)
        }
    }

    @Test fun aSongChangingByItselfGlidesIn() = Fake().let { f ->
        mini(f) {
            mainClock.autoAdvance = false
            f.index = 1
            mainClock.advanceTimeByFrame(); mainClock.advanceTimeByFrame()
            assertTrue("comes from the right: ${f.swipe.offset}", f.swipe.offset in 0.5f..1f)
            mainClock.autoAdvance = true; waitForIdle()
            assertEquals(0f, f.swipe.offset, 0.001f)
        }
    }

    @Test fun comesBackWhenThePlayerStaysOnItsSong() = Fake(obeys = false).let { f ->
        mini(f) {
            press(-90f); letGo(); waitForIdle(); mainClock.advanceTimeBy(3_000); waitForIdle()
            assertEquals(listOf("next"), f.skips); assertEquals(0f, f.swipe.offset, 0.001f)
        }
    }

    @Test fun twoSongsOnRepeatGoTheWayOfTheFinger() = Fake(queue.take(2), repeat = true).let { f ->
        mini(f) {
            mainClock.autoAdvance = false
            press(90f); letGo()
            repeat(3) { mainClock.advanceTimeByFrame() }
            assertEquals(1, f.index); assertTrue("still coming from the left: ${f.swipe.offset}", f.swipe.offset < 0)
            mainClock.autoAdvance = true; waitForIdle()
            assertEquals(0f, f.swipe.offset, 0.001f)
        }
    }

    @Test fun theNextSongUnderTheTitleOpensTheQueue() = runDesktopComposeUiTest(380, 260) {
        Lang.apply("ID")
        var opened = 0
        val long = queue[1].copy(title = "Judul lagu yang sangat panjang sekali sampai tidak muat", artworkUrl = "blue")
        setContent {
            SpooteerTheme(ThemeMode.DARK) {
                Column(Modifier.testTag("next").background(Color(0xFF141312)).padding(horizontal = 24.dp)) {
                    listOf(queue[2], long, null).forEach { NextSongRow(it) { opened++ } }
                }
            }
        }
        waitForIdle()
        onNodeWithText("Lagu ketiga · Artis C").performClick()
        assertEquals(1, opened)
        onAllNodesWithText("Berikutnya:").assertCountEquals(2) // nothing for "no next song"
        onNodeWithTag("next").captureToImage().let { img ->
            val px = IntArray(img.width * img.height); img.readPixels(px)
            BufferedImage(img.width, img.height, BufferedImage.TYPE_INT_ARGB).also { it.setRGB(0, 0, img.width, img.height, px, 0, img.width); ImageIO.write(it, "png", out.resolve("berikutnya.png")) }
        }
    }
}
