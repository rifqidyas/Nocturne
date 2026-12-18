package dev.spooteer

import android.content.Context
import dev.spooteer.data.model.Track
import dev.spooteer.i18n.Lang
import dev.spooteer.playback.PlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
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
}
