package dev.spooteer

import android.content.Context
import com.sun.net.httpserver.HttpServer
import dev.spooteer.data.local.PlainStore
import dev.spooteer.data.local.SecureStore
import dev.spooteer.data.ytmusic.OldYouTubeSession
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress

/** An update from 1.6.0 with a YouTube Music sign-in still on the phone. */
class OldYouTubeSessionTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aLeftoverSignInIsEndedAndDeleted() {
        val ctx = Context(tmp.newFolder(), tmp.newFolder()); val secure = SecureStore(ctx); val plain = PlainStore(ctx); val home = tmp.newFolder()
        val asked = java.util.Collections.synchronizedList(ArrayList<String?>())
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x -> asked += x.requestHeaders.getFirst("Cookie"); x.sendResponseHeaders(200, -1); x.close() }; server.start()
        val url = "http://127.0.0.1:${server.address.port}/Logout"
        fun session(logout: String = url) = OldYouTubeSession(OkHttpClient(), secure, plain, home, logout)

        // Never signed in: nothing is asked, nothing is touched.
        home.resolve("home_1.json").writeText("{}"); home.resolve("for_you.json").writeText("{}")
        assertFalse(session().end()); assertTrue(asked.isEmpty()); assertTrue(home.resolve("home_1.json").exists())

        secure.put("ytm_cookies", "SID=tes"); plain.put("ytm_signed_in", "1"); plain.put("ytm_name", "Nama"); plain.put("ytm_handle", "@nama")
        secure.put("fb_session", "akun nocturne"); plain.put("lain", "tetap")
        // No internet: what isn't needed goes at once, the session is ended next time.
        assertFalse(session("http://127.0.0.1:1/").end())
        assertNull(plain.get("ytm_name")); assertFalse(home.resolve("home_1.json").exists()); assertEquals("SID=tes", secure.get("ytm_cookies"))
        assertTrue(session().end()); assertEquals(listOf<String?>("SID=tes"), asked.toList())
        for (k in listOf("ytm_signed_in", "ytm_name", "ytm_photo", "ytm_handle")) assertNull(k, plain.get(k))
        assertNull(secure.get("ytm_cookies"))
        // The Nocturne account and everything else stay.
        assertEquals("akun nocturne", secure.get("fb_session")); assertEquals("tetap", plain.get("lain")); assertTrue(home.resolve("for_you.json").exists())
        assertFalse("only once", session().end()); assertEquals(1, asked.size)
        server.stop(0)
    }
}
