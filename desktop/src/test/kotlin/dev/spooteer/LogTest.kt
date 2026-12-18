package dev.spooteer

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import dev.spooteer.data.log.AppLog
import dev.spooteer.data.log.LogArea
import dev.spooteer.data.log.LogBook
import dev.spooteer.data.log.LogLevel
import dev.spooteer.data.log.LogPrivacy
import dev.spooteer.data.log.LogRequests
import dev.spooteer.i18n.Lang
import dev.spooteer.ui.components.LogPage
import dev.spooteer.ui.theme.Sp
import dev.spooteer.ui.theme.SpooteerTheme
import dev.spooteer.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO

/** "Log aktivitas dan error": what is kept, what never is, and the page. */
@OptIn(ExperimentalTestApi::class)
class LogTest {
    @get:Rule val tmp = TemporaryFolder()
    private val day = 24 * 60 * 60_000L

    @Test fun privateThingsAreLeftOut() {
        fun gone(text: String, vararg secret: String) { val c = LogPrivacy.clean(text); for (s in secret) assertFalse("$s in: $c", c.contains(s, ignoreCase = true)) }
        gone("HTTP 400 https://identitytoolkit.example.com/v1/accounts:signUp?key=abcdef12345", "abcdef", "signUp")
        gone("https://db.example.app/users/AbCdEf0123456789AbCdEf012345/lib.json?auth=xyz", "AbCdEf", "xyz")
        gone("no account for budi.santoso+x@mail.example.co.id!", "budi", "example.co")
        gone("""{"idToken":"short1","refresh_token": "r2", "password":"rahasia"}""", "short1", "r2", "rahasia")
        gone("Authorization: Bearer aa.bb.cc", "aa.bb"); gone("Cookie: SID=1; SAPISID=qwe/rty", "qwe", "SID=1")
        gone("token eyJhbGciOiJSUzI1NiIsImtpZCI6IjEifQ.eyJzdWIiOiIx.sig-x", "eyJ", "sig-x")
        gone("""C:\Users\Budi Santoso\AppData\x.json (Access is denied)""", "Budi"); gone("""C:\\Users\\budi\\x""", "budi")
        gone("failed to connect to a.com/142.250.4.1 (port 443) from /192.168.1.7, /2404:6800:4003:c02::200e, fe80::1%wlan0", "142.250", "192.168", "2404", "fe80")
        // What helps to find a problem stays readable.
        for (s in listOf(
            "Memutar Bohemian Rhapsody, Queen", "InvalidResponseCodeException: Response code: 403", "at dev.spooteer.playback.PlaybackService.onPlayerError(SourceFile:162)",
            "Nocturne dibuka, versi 2.0.0", "12:30:45 std::string", "SocketTimeoutException: timeout", "googlevideo.com: HTTP 403", "Keyboard: Monkey, Author",
        )) assertEquals(s, LogPrivacy.clean(s))
        assertEquals("https://music.youtube.com/…", LogPrivacy.clean("https://music.youtube.com/watch?v=1"))
        val long = "kata ".repeat(119) + "https://a.com/rahasia?key=12345"
        assertFalse(LogPrivacy.clean(long + "9".repeat(5000), 300).contains("rahasia"))
        assertFalse(LogPrivacy.clean("a1".repeat(10_000), 300).contains("a1a1"))
        assertEquals("googlevideo.com", LogRequests.site("rr3---sn-abc.googlevideo.com"))
    }

    @Test fun keptForAWeekAndAfterARestart() {
        var now = 100 * day; val dir = tmp.newFolder()
        LogBook(dir) { now }.apply {
            add(LogLevel.INFO, LogArea.APP, "lama"); now += 5 * day
            repeat(3) { add(LogLevel.WARN, LogArea.NETWORK, "a.com", "IOException: x"); now += 1000 }
            add(LogLevel.WARN, LogArea.NETWORK, "a.com", "IOException: y")
            assertEquals(listOf("lama" to 1, "a.com" to 3, "a.com" to 1), entries.value.map { it.text to it.times }); flush()
        }
        dir.resolve("log.jsonl").appendText("{\"id\":5,\"at\"") // cut off by a crash
        now += 1000
        LogBook(dir) { now }.apply {
            add(LogLevel.ERROR, LogArea.APP, "baru"); flush()
            assertEquals(listOf("lama" to 1, "a.com" to 3, "a.com" to 1, "baru" to 1), entries.value.map { it.text to it.times })
        }
        now += 3 * day
        LogBook(dir) { now }.apply {
            flush(); assertEquals(listOf("a.com", "a.com", "baru"), entries.value.map { it.text })
            val text = asText("Nocturne 2, Budi b@c.id")
            assertTrue(text, text.contains("(3x, ") && text.contains("    IOException: y") && !text.contains("b@c.id"))
            clear(); flush(); assertTrue(entries.value.isEmpty())
        }
        LogBook(dir) { now }.apply { flush(); assertTrue(entries.value.isEmpty()) }
    }

    @Test fun neverGrowsWithoutEnd() {
        val dir = tmp.newFolder(); val b = LogBook(dir)
        val t = Thread { repeat(3000) { b.add(LogLevel.INFO, LogArea.PLAYBACK, "Lagu a$it", "x".repeat(200)) } }.apply { start() }
        repeat(3000) { b.add(LogLevel.INFO, LogArea.PLAYBACK, "Lagu b$it", "y".repeat(200)) }
        t.join()
        // 6000 writes take longer than one flush waits when the disk is busy (a release build next to the tests).
        repeat(5) { runCatching { b.flush() } }; b.flush()
        assertEquals(LogBook.MAX_ENTRIES, b.entries.value.size); assertEquals(LogBook.MAX_ENTRIES, b.entries.value.map { it.id }.toSet().size)
        assertTrue(dir.listFiles()!!.sumOf { it.length() } < 2 * LogBook.MAX_FILE + 10_000)
        // A huge message is cut; a folder that can't be written doesn't break the app.
        b.add(LogLevel.ERROR, LogArea.APP, "z".repeat(50_000), "z ".repeat(50_000)); assertTrue(b.entries.value.last().let { it.text.length <= 300 && it.detail!!.length <= 2500 })
        LogBook(tmp.newFile()).apply { add(LogLevel.INFO, LogArea.APP, "x"); flush(); assertEquals(1, entries.value.size) }
    }

    @Test fun crashesAndFailedRequestsAreWrittenDown() {
        Lang.apply("ID"); val dir = tmp.newFolder(); val before = Thread.getDefaultUncaughtExceptionHandler(); var passedOn = false
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, _ -> passedOn = true }
            AppLog.open(dir); AppLog.catchCrashes { "Tertutup" }
            Thread { throw IllegalStateException("luar", IOException("dalam a@b.co")) }.apply { start(); join() }
            val saved = dir.resolve("log.jsonl").readText() // already there, without flush
            assertTrue(saved, "Tertutup" in saved && "IllegalStateException: luar" in saved && "at dev.spooteer.LogTest" in saved && "a@b.co" !in saved); assertTrue(passedOn)

            val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { x -> x.sendResponseHeaders(if (x.requestURI.path == "/ok") 200 else 503, -1); x.close() }; server.start()
            val http = okhttp3.OkHttpClient.Builder().addInterceptor(LogRequests).build(); val port = server.address.port
            fun get(path: String) = http.newCall(okhttp3.Request.Builder().url("http://localhost:$port$path").build())
            val n = AppLog.book!!.entries.value.size
            get("/ok").execute().close(); assertEquals(n, AppLog.book!!.entries.value.size)
            get("/rahasia?key=1").execute().close(); assertEquals("localhost menjawab dengan error 503", AppLog.book!!.entries.value.last().text)
            runCatching { get("/ok").apply { cancel() }.execute() }; assertEquals("stopped on purpose", n + 1, AppLog.book!!.entries.value.size)
            server.stop(0); http.connectionPool.evictAll()
            assertTrue(runCatching { get("/ok").execute() }.isFailure); assertTrue(AppLog.book!!.entries.value.last().detail!!.contains("ConnectException"))
            AppLog.error(LogArea.PLAYBACK, "dihentikan", kotlinx.coroutines.CancellationException()); assertFalse(AppLog.book!!.entries.value.last().text == "dihentikan")
        } finally { Thread.setDefaultUncaughtExceptionHandler(before) }
    }

    @Test fun thePage() = runDesktopComposeUiTest(420, 860) {
        Lang.apply("ID")
        val now = System.currentTimeMillis(); val b = LogBook(tmp.newFolder()); var shared = 0; b.flush()
        b.add(LogLevel.INFO, LogArea.APP, "Nocturne dibuka, versi 2.0.0", at = now - day); b.add(LogLevel.INFO, LogArea.LINK, "Tersambung ke LAPTOP", at = now - day + 1)
        repeat(4) { b.add(LogLevel.WARN, LogArea.NETWORK, "Tidak bisa terhubung ke music.youtube.com", "SocketTimeoutException: timeout", at = now - 3000) }
        b.add(LogLevel.INFO, LogArea.PLAYBACK, "Memutar Bohemian Rhapsody, Queen", at = now - 2000)
        b.add(LogLevel.ERROR, LogArea.PLAYBACK, "Lagu dilewati: Judul lagu yang panjang sekali sampai dua baris, Nama Artis", "ExoPlaybackException: Source error\nInvalidResponseCodeException: Response code: 403", at = now - 1000)
        val owner = object : androidx.lifecycle.LifecycleOwner {
            val registry = androidx.lifecycle.LifecycleRegistry.createUnsafe(this).apply { currentState = androidx.lifecycle.Lifecycle.State.RESUMED }
            override val lifecycle: androidx.lifecycle.Lifecycle get() = registry
        }
        setContent { androidx.compose.runtime.CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner) { SpooteerTheme(ThemeMode.DARK) { Surface(Modifier.fillMaxSize(), color = Sp.Bg, contentColor = Sp.Text) { LogPage(b, "Bagikan", { shared++ }, { Text("Log aktivitas") }) { LazyColumn(content = it) } } } } }
        fun count(t: String) = onAllNodesWithText(t, substring = true).fetchSemanticsNodes().size
        assertEquals(1, count("Hari ini")); assertEquals(1, count("Kemarin")); assertEquals(1, count("Jaringan, 4 kali")); assertEquals(0, count("Response code"))
        onNodeWithText("Lagu dilewati", substring = true).performClick(); assertEquals(1, count("Response code: 403"))
        val img = onAllNodes(isRoot()).onLast().captureToImage(); val px = IntArray(img.width * img.height); img.readPixels(px)
        ImageIO.write(BufferedImage(img.width, img.height, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, width, height, px, 0, width) }, "png", File("build/test-shots").apply { mkdirs() }.resolve("log.png"))
        onNodeWithText("Masalah (2)").performClick(); assertEquals(0, count("Bohemian")); assertEquals(1, count("music.youtube.com"))
        onNodeWithText("Bagikan").performClick(); assertEquals(1, shared)
        onNodeWithText("Hapus log").performClick(); onNodeWithText("Hapus").performClick(); waitForIdle()
        assertEquals(1, count("Tidak ada masalah dalam 7 hari terakhir.")); assertEquals(0, count("Bagikan"))
    }
}
