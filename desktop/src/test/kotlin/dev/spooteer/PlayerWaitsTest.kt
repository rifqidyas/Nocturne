package dev.spooteer

import android.content.Context
import dev.spooteer.data.model.Track
import dev.spooteer.i18n.Lang
import dev.spooteer.playback.PlayerController
import dev.spooteer.data.youtube.NewPipeDownloader
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/** The Windows player itself on a dead connection: it stays on the song instead of racing through the queue. */
class PlayerWaitsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun staysOnTheSongWhileTheConnectionIsDown() {
        val before = ProxySelector.getDefault()
        // Every connection goes to a port where nobody answers.
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI?) = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1)))
            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: java.io.IOException?) = Unit
        })
        try {
            Lang.apply("ID")
            val ctx = Context(tmp.newFolder(), tmp.newFolder()); DesktopApp.container = AppContainer(ctx)
            val player = PlayerController(ctx)
            val songs = (1..5).map { Track("yt:aaaaaaaaaa$it", "Lagu $it", listOf("A")) }
            player.play(songs)
            val seen = LinkedHashSet<String?>(); val until = System.currentTimeMillis() + 7_000
            while (System.currentTimeMillis() < until) { player.ui.value.let { seen += it.error; assertEquals(0, it.queueIndex) }; Thread.sleep(50) }
            assertEquals(setOf(null, "Internet lemot atau terputus, mencoba lagi…"), seen.toSet())
            assertEquals("one play, not one per try", 1, DesktopApp.container.store.state.value.playHistory.size)
            // Another song can still be chosen meanwhile; pausing ends the tries.
            player.next(); Thread.sleep(300); assertEquals(1, player.ui.value.queueIndex)
            player.pause(); Thread.sleep(4_500); assertEquals(1, player.ui.value.queueIndex); assertTrue(!player.ui.value.isPlaying && !player.ui.value.isBuffering)
        } finally { ProxySelector.setDefault(before) }
    }

    /** YouTube refuses this network: the same song, one question every 10 s, and none for the songs after it. */
    @Test fun triesARefusedSongEvery10Seconds() {
        Lang.apply("ID")
        val asked = java.util.Collections.synchronizedList(ArrayList<Long>())
        val refusing = OkHttpClient.Builder().addInterceptor { c ->
            if ("/player" in c.request().url.encodedPath) asked += System.currentTimeMillis()
            val body = """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm that you\u2019re not a bot"},"responseContext":{"visitorData":"v"}}"""
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_2).code(200).message("OK").header("Content-Type", "application/json").body(body.padEnd(200).toResponseBody(null)).build()
        }.build()
        val ctx = Context(tmp.newFolder(), tmp.newFolder()); DesktopApp.container = AppContainer(ctx)
        DesktopApp.container.audio // sets up NewPipe; replaced by the refusing one:
        NewPipe.init(NewPipeDownloader(refusing), Localization("id", "ID"), ContentCountry("ID"))
        val player = PlayerController(ctx)
        player.play((1..5).map { Track("yt:aaaaaaaaaa$it", "Lagu $it", listOf("A")) })
        val seen = LinkedHashSet<String?>(); val until = System.currentTimeMillis() + 13_000
        while (System.currentTimeMillis() < until) { player.ui.value.let { seen += it.error; assertEquals(0, it.queueIndex) }; Thread.sleep(50) }
        assertEquals(listOf(null, "YouTube menolak jaringan ini, mencoba lagi (1 dari 10)…", "YouTube menolak jaringan ini, mencoba lagi (2 dari 10)…"), seen.toList())
        assertEquals("one question per try", 2, asked.size); assertTrue("${asked[1] - asked[0]}", asked[1] - asked[0] in 9_500..12_000)
        player.pause()
        // In the day's numbers it is one refused song, not one per try, and nothing was listened to.
        val sync = DesktopApp.container.sync
        @Suppress("UNCHECKED_CAST")
        val counts = sync.javaClass.getDeclaredField("counts").apply { isAccessible = true }.get(sync) as kotlinx.coroutines.channels.Channel<Pair<Long, dev.spooteer.data.account.DayCount>>
        val counted = generateSequence { counts.tryReceive().getOrNull()?.second }.toList()
        assertEquals(listOf(dev.spooteer.data.account.DayCount(r = 1)), counted)
    }
}
