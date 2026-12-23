package dev.spooteer

import android.content.Context
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.spooteer.data.account.AccountDatabase
import dev.spooteer.data.account.AccountException
import dev.spooteer.data.account.AccountState
import dev.spooteer.data.account.DayCount
import dev.spooteer.data.account.SyncDays
import dev.spooteer.data.account.LibrarySync
import dev.spooteer.data.account.NocturneAccount
import dev.spooteer.data.account.SyncLibrary
import dev.spooteer.data.account.SyncProjection
import dev.spooteer.data.account.SyncStatus
import dev.spooteer.data.local.AppSettings
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.local.PlainStore
import dev.spooteer.data.local.SavedPalette
import dev.spooteer.data.local.SecureStore
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A phone and a laptop signed in to the same Nocturne account, against a small stand-in for
 * Firebase (Authentication REST, Realtime Database REST with server timestamps, ordered
 * queries, multi-path updates, per-user rules and the event stream).
 */
class AccountSyncTest {
    private lateinit var fake: FakeFirebase
    private val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
    private val devices = mutableListOf<Device>()

    @Before fun setUp() { fake = FakeFirebase().also { it.start() } }

    @After fun tearDown() = runBlocking {
        // Stop syncing and let the last saves finish before the folders go.
        devices.forEach { it.account.signOut() }
        delay(800)
        fake.stop()
        devices.forEach { it.dir.deleteRecursively() }
    }

    private fun song(n: String) = Track("yt:$n", "Song $n", listOf("Artist"))

    private inner class Device(name: String, platform: String = "Windows") {
        val dir: File = Files.createTempDirectory("nocturne-$name").toFile()
        val ctx = Context(File(dir, "files").apply { mkdirs() }, File(dir, "cache").apply { mkdirs() })
        val store = LocalStore(ctx)
        val plain = PlainStore(ctx)
        val account = NocturneAccount(
            http, SecureStore(ctx), plain, apiKey = "test-key", configured = true,
            identityUrl = "${fake.base}/identity", tokenUrl = "${fake.base}/token",
        )
        val sync = LibrarySync(
            ctx.filesDir, store, account, AccountDatabase(http, account, "${fake.base}/db"), plain,
            dev.spooteer.data.account.DeviceInfo(platform, name, "1.6.0"),
            retryDelays = listOf(200L, 400L, 800L),
        )

        fun songs(name: String) = store.state.value.playlists.firstOrNull { it.name == name }?.tracks?.map { it.id.removePrefix("yt:") }
        fun names() = store.state.value.playlists.map { it.name }.toSet()
        fun liked() = store.state.value.liked.map { it.id.removePrefix("yt:") }.toSet()
        fun go() { sync.start(); sync.setForeground(true) }

        init { devices += this }
    }

    private suspend fun eventually(what: String, timeoutMs: Long = 15_000, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (check()) return
            delay(100)
        }
        val state = devices.joinToString("\n") { d ->
            "${d.dir.name}: ${d.account.state.value} ${d.sync.status.value} names=${d.names()} liked=${d.liked()}"
        }
        fail("Timed out waiting for: $what\n$state\nserver=${fake.dump().take(3000)}")
    }

    @Test fun phoneAndLaptopStayInSync() = runBlocking {
        val phone = Device("phone")
        val laptop = Device("laptop")
        phone.store.update { it.copy(
            playlists = listOf(LocalPlaylist("p1", "Santai", LocalStore.SOURCE_WAVE, listOf(song("A"), song("B"), song("C")))),
            liked = listOf(song("L1")),
        ) }
        laptop.store.update { it.copy(
            playlists = listOf(LocalPlaylist("p2", "Kerja", LocalStore.SOURCE_WAVE, listOf(song("D")))),
            liked = listOf(song("L2")),
        ) }

        // Sign up on the phone, sign in on the laptop: both devices' playlists are merged.
        phone.account.signUp("teman@example.com", "rahasia1", "Teman")
        phone.go()
        eventually("phone uploaded") { phone.sync.status.value is SyncStatus.Synced && fake.user(phone.account.signedIn!!.uid)?.get("stamp") != null }
        laptop.account.signIn("teman@example.com", "rahasia1")
        laptop.go()
        eventually("both have both playlists") { phone.names() == setOf("Santai", "Kerja") && laptop.names() == setOf("Santai", "Kerja") }
        eventually("both have both likes") { phone.liked() == setOf("L1", "L2") && laptop.liked() == setOf("L1", "L2") }
        assertEquals(listOf("A", "B", "C"), laptop.songs("Santai"))

        // A song added on the phone shows up on the laptop within seconds.
        phone.store.addToPlaylist("p1", listOf(song("X")))
        eventually("X on the laptop") { laptop.songs("Santai") == listOf("A", "B", "C", "X") }

        // Renamed on the laptop.
        laptop.store.renamePlaylist("p2", "Kerja Pagi")
        eventually("rename on the phone") { "Kerja Pagi" in phone.names() }

        // Liked on the laptop, unliked on the phone.
        laptop.store.toggleLiked(song("L3"))
        eventually("L3 on the phone") { "L3" in phone.liked() }
        phone.store.toggleLiked(song("L1"))
        eventually("L1 gone on the laptop") { laptop.liked() == setOf("L2", "L3") }

        // Deleted on the laptop.
        laptop.store.deletePlaylist("p1")
        eventually("Santai gone on the phone") { phone.names() == setOf("Kerja Pagi") }

        // The account knows both devices.
        eventually("devices reported") { (fake.user(phone.account.signedIn!!.uid)?.get("devices") as? JsonObject)?.size == 2 }
        val reported = fake.user(phone.account.signedIn!!.uid)!!
        assertEquals("teman@example.com", reported["profile"]!!.jsonObject["email"]!!.jsonPrimitive.content)
        val devs = reported["devices"]!!.jsonObject.values.map { it.jsonObject }
        assertEquals(setOf("phone", "laptop"), devs.map { it["name"]!!.jsonPrimitive.content }.toSet())
        assertTrue(devs.all { it["version"]!!.jsonPrimitive.content == "1.6.0" && it["lastSeen"]!!.jsonPrimitive.content.toLong() > 0 })
        // Reporting doesn't wake the other device (no endless back and forth): the stamp stays put.
        val stampBefore = fake.user(phone.account.signedIn!!.uid)!!["stamp"]
        delay(2_000)
        assertEquals(stampBefore, fake.user(phone.account.signedIn!!.uid)!!["stamp"])

        // What's stored: server upload times, no passwords, only this user's data.
        val user = fake.user(phone.account.signedIn!!.uid)!!
        val node = user["playlists"]!!.jsonObject["p2"]!!.jsonObject
        assertTrue((node["u"] as JsonPrimitive).content.toLong() > 0)
        assertTrue("rahasia1" !in fake.dump())

        // Signing out keeps the playlists on the device and stops syncing.
        laptop.account.signOut()
        eventually("laptop off") { laptop.sync.status.value == SyncStatus.Off }
        assertEquals(setOf("Kerja Pagi"), laptop.names())
        phone.store.addToPlaylist("p2", listOf(song("Y")))
        eventually("Y uploaded") { fake.dump().contains("yt:Y") }
        delay(1_500)
        assertEquals(listOf("D"), laptop.songs("Kerja Pagi"))
    }

    @Test fun deletingTheAccountRemovesItsDataAndSignsOutOtherDevices() = runBlocking {
        val phone = Device("phone2")
        val laptop = Device("laptop2")
        phone.store.update { it.copy(playlists = listOf(LocalPlaylist("p1", "Santai", LocalStore.SOURCE_WAVE, listOf(song("A"))))) }
        phone.account.signUp("hapus@example.com", "rahasia1", "Teman")
        phone.go()
        laptop.account.signIn("hapus@example.com", "rahasia1")
        laptop.go()
        eventually("laptop has Santai") { laptop.names() == setOf("Santai") }
        val uid = phone.account.signedIn!!.uid

        phone.account.requireRecentSignIn()
        phone.sync.deleteRemote()
        phone.account.deleteAccount()
        assertEquals(AccountState.SignedOut, phone.account.state.value)
        assertEquals(null, fake.user(uid))

        // The laptop notices, signs out, and doesn't upload into the deleted account.
        eventually("laptop signed out") { laptop.account.state.value == AccountState.SignedOut }
        delay(1_500)
        assertEquals(null, fake.user(uid))
        assertEquals(setOf("Santai"), laptop.names()) // still on the laptop itself
        assertEquals(setOf("Santai"), phone.names())
    }

    /** Both signed in and in sync: the phone with "Santai", the laptop with "Kerja". */
    private suspend fun pair(email: String): Pair<Device, Device> {
        val phone = Device("p-$email")
        val laptop = Device("l-$email")
        phone.store.update { it.copy(playlists = listOf(LocalPlaylist("p1", "Santai", LocalStore.SOURCE_WAVE, listOf(song("A"))))) }
        laptop.store.update { it.copy(playlists = listOf(LocalPlaylist("p2", "Kerja", LocalStore.SOURCE_WAVE, listOf(song("D"))))) }
        phone.account.signUp(email, "rahasia1", "Teman")
        laptop.account.signIn(email, "rahasia1")
        phone.go(); laptop.go()
        eventually("in sync") { phone.names() == setOf("Santai", "Kerja") && laptop.names() == setOf("Santai", "Kerja") }
        return phone to laptop
    }

    private fun serverView(uid: String): Pair<List<LocalPlaylist>, List<Track>> {
        val lib = Json { ignoreUnknownKeys = true }.decodeFromJsonElement(SyncLibrary.serializer(), fake.user(uid) ?: JsonObject(emptyMap()))
        return SyncProjection.playlists(lib) to SyncProjection.liked(lib)
    }

    @Test fun aWifiLoginPageServerErrorsAndNoConnectionDontBreakSyncing() = runBlocking {
        val (phone, laptop) = pair("wifi@example.com")

        // A café / campus Wi-Fi answering with its login page instead of the database.
        fake.mode = FakeFirebase.Mode.WIFI_LOGIN_PAGE
        phone.store.addToPlaylist("p1", listOf(song("X")))
        eventually("phone reports the problem") { phone.sync.status.value is SyncStatus.Failed }

        // The server answers with errors.
        fake.mode = FakeFirebase.Mode.ERROR_503
        laptop.store.renamePlaylist("p2", "Kerja Pagi")
        eventually("laptop reports the problem") { laptop.sync.status.value is SyncStatus.Failed }

        // No connection at all.
        fake.mode = FakeFirebase.Mode.NO_CONNECTION
        phone.store.toggleLiked(song("L1"))
        laptop.store.addToPlaylist("p1", listOf(song("Y")))
        eventually("both offline") { phone.sync.status.value == SyncStatus.Offline && laptop.sync.status.value == SyncStatus.Offline }
        // Still usable meanwhile.
        assertEquals(listOf("A", "X"), phone.songs("Santai"))

        // Back online: everything made while it was broken arrives, nothing is lost.
        fake.mode = FakeFirebase.Mode.OK
        eventually("everything arrived", 20_000) {
            phone.songs("Santai") == listOf("A", "X", "Y") && laptop.songs("Santai") == listOf("A", "X", "Y") &&
                "Kerja Pagi" in phone.names() && phone.liked() == setOf("L1") && laptop.liked() == setOf("L1")
        }
        eventually("both synced") { phone.sync.status.value is SyncStatus.Synced && laptop.sync.status.value is SyncStatus.Synced }
    }

    @Test fun fastEditsOnBothDevicesAtOnceEndTheSame() = runBlocking {
        val (phone, laptop) = pair("cepat@example.com")
        val pool = (1..30).map { song("S$it") }
        val r = kotlin.random.Random(7)
        // ~6 s of quick edits on both devices, sometimes with a flaky connection.
        repeat(150) { step ->
            for (d in listOf(phone, laptop)) {
                val pls = d.store.state.value.playlists
                when (r.nextInt(8)) {
                    0, 1 -> pls.randomOrNull(r)?.let { d.store.addToPlaylist(it.id, listOf(pool.random(r))) }
                    2 -> pls.randomOrNull(r)?.let { p -> if (p.tracks.isNotEmpty()) d.store.removeFromPlaylist(p.id, r.nextInt(p.tracks.size)) }
                    3 -> pls.randomOrNull(r)?.let { d.store.renamePlaylist(it.id, "N${r.nextInt(100)}") }
                    4 -> pls.randomOrNull(r)?.let { p -> if (p.tracks.size > 1) d.store.movePlaylistTracks(p.id, p.tracks.indices.shuffled(r)) }
                    5 -> d.store.toggleLiked(pool.random(r))
                    6 -> if (r.nextInt(6) == 0) d.store.createPlaylist("Baru $step")
                    7 -> if (pls.size > 2 && r.nextInt(8) == 0) d.store.deletePlaylist(pls.random(r).id)
                }
            }
            if (step % 50 == 20) fake.mode = FakeFirebase.Mode.NO_CONNECTION
            if (step % 50 == 30) fake.mode = FakeFirebase.Mode.OK
            delay(40)
        }
        fake.mode = FakeFirebase.Mode.OK
        val uid = phone.account.signedIn!!.uid
        eventually("both the same as the account", 30_000) {
            val p = phone.store.state.value
            val l = laptop.store.state.value
            p.playlists == l.playlists && p.liked == l.liked && serverView(uid) == (p.playlists to p.liked)
        }
        val p = phone.store.state.value
        assertEquals(p.playlists.size, p.playlists.map { it.id }.toSet().size)
        p.playlists.forEach { pl -> assertEquals(pl.tracks.size, pl.tracks.map { it.id }.toSet().size) }
        assertEquals(p.liked.size, p.liked.map { it.id }.toSet().size)
    }

    @Test fun sameNamedPlaylistsOnBothDevicesBecomeOne() = runBlocking {
        val phone = Device("same-p")
        val laptop = Device("same-l")
        phone.store.update { it.copy(
            playlists = listOf(
                LocalPlaylist("p1", "Santai", LocalStore.SOURCE_WAVE, listOf(song("A"), song("B"), song("C"))),
                LocalPlaylist("sp1", "Top Hits", "Spotify", listOf(song("H1"))),
            ),
            liked = listOf(song("L1"), song("L2")),
        ) }
        laptop.store.update { it.copy(
            playlists = listOf(
                LocalPlaylist("p9", "santai ", LocalStore.SOURCE_WAVE, listOf(song("B"), song("C"), song("D"))),
                LocalPlaylist("p8", "Kerja", LocalStore.SOURCE_WAVE, listOf(song("K"))),
                LocalPlaylist("sp1", "Top Hits", "Spotify", listOf(song("H2"))),
            ),
            liked = listOf(song("L2"), song("L3")),
            trackSorts = mapOf("local:pl:p9" to "TITLE"),
        ) }
        phone.account.signUp("sama@example.com", "rahasia1", "Teman")
        phone.go()
        eventually("phone uploaded") { phone.sync.status.value is SyncStatus.Synced }
        laptop.account.signIn("sama@example.com", "rahasia1")
        laptop.go()

        // One "Santai" with the songs of both, one "Top Hits", likes once each.
        eventually("merged on both") {
            listOf(phone, laptop).all { d ->
                val s = d.store.state.value
                s.playlists.map { it.name }.sorted() == listOf("Kerja", "Santai", "Top Hits") &&
                    d.songs("Santai")?.toSet() == setOf("A", "B", "C", "D") && d.songs("Top Hits")?.toSet() == setOf("H1", "H2") &&
                    d.liked() == setOf("L1", "L2", "L3")
            }
        }
        for (d in listOf(phone, laptop)) {
            val s = d.store.state.value
            assertEquals(s.playlists.size, s.playlists.map { it.id }.toSet().size)
            s.playlists.forEach { p -> assertEquals(p.tracks.size, p.tracks.map { it.id }.toSet().size) }
            assertEquals(s.liked.size, s.liked.map { it.id }.toSet().size)
        }
        // The laptop's sort setting followed its "Santai".
        assertEquals("TITLE", laptop.store.state.value.trackSorts["local:pl:p1"])

        // Later, a new playlist with a name that exists stays separate: you made it on purpose.
        laptop.store.createPlaylist("Santai")
        eventually("two Santai on the phone") { phone.store.state.value.playlists.count { it.name == "Santai" } == 2 }
    }

    @Test fun historyAndPlayCountsFollowTheAccount() = runBlocking {
        val (phone, laptop) = pair("riwayat@example.com")
        val t = System.currentTimeMillis()
        fun Device.hear(n: String, at: Long = System.currentTimeMillis()) { store.addHistory(song(n), at); store.markHeard(song(n).id) }
        phone.hear("X", t - 600_000)
        phone.hear("Y", t - 400_000)
        laptop.hear("X", t - 300_000)
        fun hist(d: Device) = d.store.state.value.playHistory.map { it.track.id.removePrefix("yt:") }
        fun count(d: Device, n: String) = d.store.state.value.plays["yt:$n"]?.count ?: 0

        // One history on both, newest first; X played on both devices counts 2.
        eventually("history merged") { hist(phone) == listOf("X", "Y", "X") && hist(laptop) == listOf("X", "Y", "X") }
        eventually("counts added up") { count(phone, "X") == 2 && count(laptop, "X") == 2 && count(laptop, "Y") == 1 }

        // "Hapus riwayat" on the phone empties it on the laptop too; play counts stay.
        phone.store.clearHistory()
        eventually("history cleared on the laptop") { hist(laptop).isEmpty() }
        assertEquals(2, count(laptop, "X"))

        // A new play after that still arrives and counts once.
        // (In this device's history at once, in the account after 10 seconds of listening.)
        laptop.store.addHistory(song("X"))
        delay(2_000); laptop.sync.syncNow(); delay(1_000)
        assertEquals(listOf("X"), hist(laptop)); assertEquals(3, count(laptop, "X")); assertTrue(hist(phone).isEmpty())
        fun inAccount() = (fake.user(phone.account.signedIn!!.uid)!!["history"] as? JsonObject).orEmpty().values.count { (it as JsonObject)["r"]?.jsonPrimitive?.content.let { r -> r == null || r == "0" } }
        assertEquals("not in the account yet", 0, inAccount())
        laptop.store.markHeard(song("X").id)
        eventually("new play on the phone") { hist(phone) == listOf("X") && count(phone, "X") == 3 }
        delay(1_500)
        assertEquals(3, count(phone, "X"))
        assertEquals(3, count(laptop, "X"))
    }

    @Test fun listeningPerDayStaysWhenHistoryIsCleared() = runBlocking {
        val phone = Device("phone", "Android"); val laptop = Device("laptop")
        phone.account.signUp("angka@example.com", "rahasia1", "Angka")
        // Counted before syncing is up: not lost.
        phone.sync.count(DayCount(n = 1, ms = 60_000)); phone.go(); synced(phone)
        laptop.account.signIn("angka@example.com", "rahasia1"); laptop.go(); synced(laptop)
        val uid = phone.account.signedIn!!.uid
        val today = SyncDays.dayOf(System.currentTimeMillis())
        fun counters() = ((fake.user(uid)?.get("daily") as? JsonObject)?.get(today) as? JsonObject).orEmpty().values.map { it.jsonObject }
        fun sum(k: String) = counters().sumOf { (it[k] as? JsonPrimitive)?.content?.toLong() ?: 0 }

        phone.store.addHistory(song("Rahasia")); phone.store.markHeard("yt:Rahasia")
        phone.sync.count(SyncDays.heardAt(System.currentTimeMillis())); laptop.sync.count(DayCount(ms = 5_000, r = 1, s = 1))
        phone.sync.syncNow(); laptop.sync.syncNow()
        eventually("both counted") { sum("n") == 2L && sum("ms") == 65_000L && sum("r") == 1L && sum("s") == 1L }
        assertEquals(setOf("Android", "Windows"), counters().map { it["p"]!!.jsonPrimitive.content }.toSet())
        assertTrue("numbers only", counters().none { "Rahasia" in it.toString() })

        phone.store.clearHistory()
        eventually("history gone on the laptop") { laptop.store.state.value.playHistory.isEmpty() && laptop.sync.status.value is SyncStatus.Synced }
        assertEquals(2L, sum("n"))

        // Signed out: nothing is counted, not even later for the next sign-in.
        phone.account.signOut(); eventually("off") { phone.sync.status.value == SyncStatus.Off }
        phone.sync.count(DayCount(n = 50))
        phone.account.signIn("angka@example.com", "rahasia1"); synced(phone)
        phone.sync.count(DayCount(n = 1)); phone.sync.syncNow()
        eventually("one more") { sum("n") == 3L }
    }

    @Test fun aPlaylistSentJustBeforeOursIsNotMissed() = runBlocking {
        val phone = Device("phone")
        phone.store.update { it.copy(playlists = listOf(LocalPlaylist("p1", "Santai", LocalStore.SOURCE_WAVE, listOf(song("A"))))) }
        phone.account.signUp("balap@example.com", "rahasia1", "Balap")
        // The laptop's upload lands after the phone has looked and before the phone's own upload.
        fake.justBeforeUpload = """{"playlists/p2":{"id":"p2","name":"Kerja","nameAt":5,"createdAt":5,"u":{".sv":"timestamp"}},"stamp":{"at":{".sv":"timestamp"},"by":"laptop"}}"""
        phone.go()
        eventually("the laptop's playlist", 6_000) { phone.names() == setOf("Santai", "Kerja") }
        // The same later on, while listening: only "last changed by this phone" is heard.
        delay(1_500)
        fake.justBeforeUpload = """{"playlists/p3":{"id":"p3","name":"Tidur","nameAt":6,"createdAt":6,"u":{".sv":"timestamp"}},"stamp":{"at":{".sv":"timestamp"},"by":"laptop"}}"""
        phone.store.createPlaylist("Pagi")
        eventually("the laptop's second playlist", 6_000) { phone.names() == setOf("Santai", "Kerja", "Pagi", "Tidur") }
    }

    private fun Device.set(f: (AppSettings) -> AppSettings) = store.update { it.copy(settings = f(it.settings)) }
    private val Device.settings get() = store.state.value.settings
    private suspend fun synced(d: Device) = eventually("${d.dir.name} synced") { d.sync.status.value is SyncStatus.Synced }
    private fun kept(d: Device, platform: String) =
        (((fake.user(d.account.signedIn!!.uid)?.get("meta") as? JsonObject)?.get("s") as? JsonObject)?.get(platform) as? JsonObject)

    @Test fun settingsComeBackAfterInstallingAgain() = runBlocking {
        val mine = listOf(SavedPalette("Punyaku", "c:FF8800"))
        val phone = Device("phone", "Android")
        phone.set { it.copy(themeMode = "DARK", palette = "sakura", savedPalettes = mine, streamCacheMb = 999, highQuality = false) }
        phone.account.signUp("atur@example.com", "rahasia1", "Atur"); phone.go(); synced(phone)
        // Changed after signing in, then signed out and in again: nothing is lost.
        phone.set { it.copy(palette = "c:FF8800", crossfadeSec = 4) }
        eventually("change sent") { (kept(phone, "android")?.get("palette") as? JsonPrimitive)?.content == "c:FF8800" }
        val before = phone.settings
        phone.account.signOut(); eventually("off") { phone.sync.status.value == SyncStatus.Off }
        assertEquals(before, phone.settings)
        phone.account.signIn("atur@example.com", "rahasia1"); synced(phone); delay(1_500)
        assertEquals(before, phone.settings)

        // A new phone: everything comes along, except what depends on the device and what was already chosen on it.
        val again = Device("again", "Android")
        again.set { it.copy(language = "EN", themeMode = "LIGHT") }
        again.account.signIn("atur@example.com", "rahasia1"); again.go(); synced(again)
        assertEquals(AppSettings(themeMode = "LIGHT", palette = "c:FF8800", savedPalettes = mine, language = "EN", crossfadeSec = 4), again.settings)

        // Windows has its own copy: the phone's colours stay on the phone.
        val laptop = Device("laptop")
        laptop.account.signIn("atur@example.com", "rahasia1"); laptop.go(); synced(laptop)
        assertEquals(AppSettings(), laptop.settings)
        laptop.set { it.copy(palette = "aurora") }
        eventually("laptop's copy") { (kept(laptop, "windows")?.get("palette") as? JsonPrimitive)?.content == "aurora" }
        assertEquals("c:FF8800", (kept(laptop, "android")!!["palette"] as JsonPrimitive).content)
        assertEquals(before, phone.settings)
    }

    @Test fun twoPhonesKeepTheirOwnSettings() = runBlocking {
        val a = Device("a", "Android"); val b = Device("b", "Android")
        a.account.signUp("dua@example.com", "rahasia1", "Dua"); a.go(); synced(a)
        b.account.signIn("dua@example.com", "rahasia1"); b.go(); synced(b)
        a.set { it.copy(palette = "sakura") }
        eventually("a's colour kept") { (kept(a, "android")?.get("palette") as? JsonPrimitive)?.content == "sakura" }
        b.set { it.copy(palette = "aurora") }
        eventually("b's colour kept") { (kept(a, "android")?.get("palette") as? JsonPrimitive)?.content == "aurora" }
        // Both fetch what the other did: nobody's colour changes, and they don't keep sending theirs.
        a.store.toggleLiked(song("L1")); b.store.toggleLiked(song("L2"))
        eventually("likes everywhere") { a.liked() == setOf("L1", "L2") && b.liked() == setOf("L1", "L2") }
        delay(2_000)
        assertEquals("sakura" to "aurora", a.settings.palette to b.settings.palette)
        assertEquals("aurora", (kept(a, "android")!!["palette"] as JsonPrimitive).content)
    }

    @Test fun signedInBeforeSettingsWereSyncedKeepsThem() = runBlocking {
        val phone = Device("phone", "Android")
        phone.set { it.copy(palette = "sakura") }
        phone.account.signUp("lama@example.com", "rahasia1", "Lama")
        // As left behind by 1.6.0: already joined, no settings recorded.
        File(phone.ctx.filesDir, "account_sync.json").writeText("""{"uid":"${phone.account.signedIn!!.uid}","joined":true}""")
        phone.go(); synced(phone)
        assertEquals("sakura", phone.settings.palette)
        assertEquals("sakura", (kept(phone, "android")!!["palette"] as JsonPrimitive).content)
    }

    @Test fun nameAndPhotoAreTheSameOnEveryDevice() = runBlocking {
        val (phone, laptop) = pair("profil@example.com")
        // The name from sign-up is on both devices and in the account.
        eventually("name everywhere") { laptop.account.signedIn?.name == "Teman" }
        eventually("name in the profile") {
            (fake.user(phone.account.signedIn!!.uid)?.get("profile") as? JsonObject)?.get("name")?.jsonPrimitive?.content == "Teman"
        }

        // Renamed and a photo set on the phone: the laptop follows.
        val img = java.awt.image.BufferedImage(1200, 800, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply {
            createGraphics().apply { color = java.awt.Color(30, 80, 160); fillRect(0, 0, 1200, 800); color = java.awt.Color.ORANGE; fillOval(400, 200, 400, 400); dispose() }
        }
        val jpeg = profilePhoto(img)
        phone.sync.setName("  Rifqi   Dyas ")
        phone.sync.setPhoto(jpeg)
        assertEquals("Rifqi Dyas", phone.account.signedIn?.name)
        laptop.sync.syncNow()
        eventually("laptop has the new name and photo") {
            laptop.account.signedIn?.name == "Rifqi Dyas" && laptop.sync.photo.value?.contentEquals(jpeg) == true
        }
        val user = fake.user(phone.account.signedIn!!.uid)!!
        assertEquals("Rifqi Dyas", user["profile"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertTrue(user["photo"]!!.jsonObject["d"]!!.jsonPrimitive.content.length > 100)
        // Device reports don't overwrite the name.
        assertEquals("profil@example.com", user["profile"]!!.jsonObject["email"]!!.jsonPrimitive.content)

        // Photo removed on the laptop: gone on the phone too.
        laptop.sync.setPhoto(null)
        phone.sync.syncNow()
        eventually("photo removed on the phone") { phone.sync.photo.value == null }
        assertEquals(null, fake.user(phone.account.signedIn!!.uid)!!["photo"])

        // A name that's too short is refused with a clear message.
        val e = runCatching { phone.sync.setName(" a ") }.exceptionOrNull()
        assertTrue(e is AccountException && e.code == "NAME")

        // Signing out removes the account's photo from the device.
        laptop.sync.setPhoto(jpeg)
        phone.sync.syncNow()
        eventually("photo back on the phone") { phone.sync.photo.value != null }
        phone.account.signOut()
        eventually("photo gone after signing out") { phone.sync.photo.value == null }
    }

    /** "Atur foto" later: the original stays on this device, and only as long as it belongs to the photo shown. */
    @Test fun theOriginalPhotoStaysOnThisDeviceOnly() = runBlocking {
        val (phone, laptop) = pair("asli@example.com")
        val jpeg = profilePhoto(java.awt.image.BufferedImage(600, 400, java.awt.image.BufferedImage.TYPE_INT_RGB))
        val crop = dev.spooteer.data.account.PhotoCrop(zoom = 2f, x = 0.25f, turns = 1)
        phone.sync.setPhoto(jpeg, dev.spooteer.data.account.PhotoSource(byteArrayOf(1, 2, 3), crop))
        assertEquals(crop, phone.sync.photoSource(jpeg)!!.crop)
        assertTrue(phone.sync.photoSource(jpeg)!!.jpeg.contentEquals(byteArrayOf(1, 2, 3)))
        laptop.sync.syncNow()
        eventually("photo on the laptop") { laptop.sync.photo.value?.contentEquals(jpeg) == true }
        assertEquals("not sent to the account", null, laptop.sync.photoSource(jpeg))

        // Another photo from the laptop: the phone's original no longer fits.
        val other = profilePhoto(java.awt.image.BufferedImage(50, 50, java.awt.image.BufferedImage.TYPE_INT_ARGB))
        laptop.sync.setPhoto(other)
        phone.sync.syncNow()
        eventually("the laptop's photo on the phone") { phone.sync.photo.value?.contentEquals(other) == true }
        assertEquals(null, phone.sync.photoSource(other)); assertEquals(null, phone.sync.photoSource(jpeg))

        phone.sync.setPhoto(jpeg, dev.spooteer.data.account.PhotoSource(byteArrayOf(1), crop))
        phone.account.signOut()
        eventually("gone after signing out") { phone.sync.photoSource(jpeg) == null }
    }

    @Test fun profilePhotosAreMadeSmallAndSquare() {
        for ((w, h) in listOf(4000 to 3000, 300 to 900, 50 to 50)) {
            val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            val r = java.util.Random(1)
            for (x in 0 until w step 7) for (y in 0 until h step 7) img.setRGB(x, y, r.nextInt())
            val jpeg = profilePhoto(img)
            val back = javax.imageio.ImageIO.read(jpeg.inputStream())
            assertEquals(384, back.width); assertEquals(384, back.height)
            assertTrue("${jpeg.size} bytes", jpeg.size <= LibrarySync.MAX_PHOTO_BYTES)
        }
    }

    @Test fun wrongPasswordAndExistingEmailGiveClearMessages() = runBlocking {
        val a = Device("a")
        a.account.signUp("x@example.com", "rahasia1", "Teman")
        a.account.signOut()
        val wrong = runCatching { a.account.signIn("x@example.com", "salah") }.exceptionOrNull()
        assertTrue(wrong is AccountException && wrong.code == "INVALID_LOGIN_CREDENTIALS")
        val exists = runCatching { a.account.signUp("x@example.com", "rahasia2", "Teman") }.exceptionOrNull()
        assertTrue(exists is AccountException && exists.code == "EMAIL_EXISTS")
        assertNotNull(exists!!.message)
    }
}

/** Just enough of Firebase Authentication + Realtime Database REST for the tests. */
internal class FakeFirebase {
    enum class Mode { OK, WIFI_LOGIN_PAGE, ERROR_503, NO_CONNECTION }

    /** How the database answers (sign-in keeps working). */
    @Volatile var mode = Mode.OK
        set(value) { field = value; if (value != Mode.OK) streams.forEach { it.second.put(STOP) } }

    /** Written by another device right before the next upload; nobody is listening for changes until then. */
    @Volatile var justBeforeUpload: String? = null

    private val json = Json
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val base: String get() = "http://127.0.0.1:${server.address.port}"

    private var root: JsonElement = JsonNull
    private val lock = Any()
    private var clock = 0L

    private data class User(val uid: String, val email: String, val password: String, val name: String? = null)
    private val users = ConcurrentHashMap<String, User>() // by email
    private val refresh = ConcurrentHashMap<String, String>() // refresh token -> uid
    private val streams = CopyOnWriteArrayList<Pair<String, LinkedBlockingQueue<String>>>()

    fun start() {
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/") { ex -> runCatching { handle(ex) }.onFailure { runCatching { ex.close() } } }
        server.start()
    }

    fun stop() {
        streams.forEach { it.second.put(STOP) }
        server.stop(0)
        (server.executor as java.util.concurrent.ExecutorService).shutdownNow()
    }

    fun user(uid: String): JsonObject? = synchronized(lock) { at(root, listOf("users", uid)) as? JsonObject }
    fun dump(): String = synchronized(lock) { root.toString() }

    private fun now(): Long = synchronized(lock) { maxOf(System.currentTimeMillis(), clock + 1).also { clock = it } }

    private fun token(uid: String): String {
        val claims = buildJsonObject { put("user_id", uid); put("auth_time", System.currentTimeMillis() / 1000) }
        return "h." + Base64.getUrlEncoder().withoutPadding().encodeToString(claims.toString().toByteArray()) + ".s"
    }

    private fun uidOf(token: String?): String? = runCatching {
        json.parseToJsonElement(String(Base64.getUrlDecoder().decode(token!!.split('.')[1]))).jsonObject["user_id"]!!.jsonPrimitive.content
    }.getOrNull()

    private fun handle(ex: HttpExchange) {
        val path = ex.requestURI.rawPath
        val query = (ex.requestURI.rawQuery ?: "").split("&").filter { "=" in it }
            .associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
        val body = ex.requestBody.readBytes().decodeToString()
        when {
            path.startsWith("/identity/") -> identity(ex, path.substringAfter("/identity/"), body)
            path == "/token" -> tokenRefresh(ex, body)
            path.startsWith("/db/") && mode == Mode.NO_CONNECTION -> ex.close() // connection drops without an answer
            path.startsWith("/db/") && mode == Mode.ERROR_503 -> send(ex, 503, "Service Unavailable")
            path.startsWith("/db/") && mode == Mode.WIFI_LOGIN_PAGE -> send(ex, 200, "<html><body>Login Wi-Fi Kampus</body></html>")
            path.startsWith("/db/") -> database(ex, path.removePrefix("/db/").removeSuffix(".json"), query, body)
            else -> send(ex, 404, "{}")
        }
    }

    private fun error(ex: HttpExchange, message: String) = send(ex, 400, """{"error":{"code":400,"message":"$message"}}""")

    private fun session(ex: HttpExchange, u: User) {
        val r = "r-" + java.util.UUID.randomUUID()
        refresh[r] = u.uid
        send(ex, 200, buildJsonObject {
            put("localId", u.uid); put("email", u.email); put("idToken", token(u.uid)); put("refreshToken", r); put("expiresIn", "3600")
            u.name?.let { put("displayName", it) }
        }.toString())
    }

    private fun identity(ex: HttpExchange, method: String, body: String) {
        val req = json.parseToJsonElement(body).jsonObject
        val email = req["email"]?.jsonPrimitive?.content
        val password = req["password"]?.jsonPrimitive?.content
        when (method) {
            "accounts:signUp" -> {
                if (email == null || users.containsKey(email)) return error(ex, "EMAIL_EXISTS")
                if ((password ?: "").length < 6) return error(ex, "WEAK_PASSWORD : Password should be at least 6 characters")
                val u = User("uid${users.size + 1}x${System.nanoTime() % 1000}", email, password!!)
                users[email] = u
                session(ex, u)
            }
            "accounts:signInWithPassword" -> {
                val u = users[email]
                if (u == null || u.password != password) return error(ex, "INVALID_LOGIN_CREDENTIALS")
                session(ex, u)
            }
            "accounts:update" -> {
                val uid = uidOf(req["idToken"]?.jsonPrimitive?.content) ?: return error(ex, "INVALID_ID_TOKEN")
                val name = req["displayName"]?.jsonPrimitive?.content
                val u = users.values.firstOrNull { it.uid == uid } ?: return error(ex, "USER_NOT_FOUND")
                users[u.email] = u.copy(name = name)
                send(ex, 200, buildJsonObject { put("localId", uid); name?.let { put("displayName", it) } }.toString())
            }
            "accounts:sendOobCode" -> send(ex, 200, buildJsonObject { put("email", email ?: "") }.toString())
            "accounts:delete" -> {
                val uid = uidOf(req["idToken"]?.jsonPrimitive?.content) ?: return error(ex, "INVALID_ID_TOKEN")
                users.values.removeIf { it.uid == uid }
                refresh.values.removeIf { it == uid }
                send(ex, 200, "{}")
            }
            else -> error(ex, "OPERATION_NOT_ALLOWED")
        }
    }

    private fun tokenRefresh(ex: HttpExchange, body: String) {
        val r = body.split("&").associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }["refresh_token"]
        val uid = refresh[r] ?: return error(ex, "INVALID_REFRESH_TOKEN")
        if (users.values.none { it.uid == uid }) return error(ex, "USER_NOT_FOUND")
        send(ex, 200, buildJsonObject {
            put("id_token", token(uid)); put("refresh_token", r); put("expires_in", "3600"); put("user_id", uid)
        }.toString())
    }

    private fun database(ex: HttpExchange, rawPath: String, query: Map<String, String>, body: String) {
        val segs = rawPath.split("/").filter { it.isNotEmpty() }
        val uid = uidOf(query["auth"])
        // Rules: users/<uid> only for that user.
        if (segs.size < 2 || segs[0] != "users" || segs[1] != uid) return send(ex, 401, """{"error":"Permission denied"}""")
        when (ex.requestMethod) {
            "GET" -> if (ex.requestHeaders.getFirst("Accept") == "text/event-stream") stream(ex, segs) else {
                var v = synchronized(lock) { at(root, segs) }
                val startAt = query["startAt"]?.toLong()
                if (query["orderBy"] == "\"u\"" && startAt != null && v is JsonObject) {
                    v = JsonObject(v.filterValues { ((it as? JsonObject)?.get("u") as? JsonPrimitive)?.content?.toLongOrNull() ?: 0 >= startAt })
                }
                send(ex, 200, v.toString())
            }
            "PATCH" -> {
                val values = json.parseToJsonElement(body).jsonObject
                // Like the real rules: profile, photo and devices only next to "stamp".
                val needsStamp = values.keys.any { k -> listOf("profile", "photo", "devices").any { k == it || k.startsWith("$it/") } }
                val hasStamp = "stamp" in values || synchronized(lock) { at(root, segs + "stamp") } !is JsonNull
                if (needsStamp && !hasStamp && values["stamp"] == null) return send(ex, 401, """{"error":"Permission denied"}""")
                synchronized(lock) {
                    justBeforeUpload?.takeIf { "stamp" in values }?.let { other ->
                        val t = now()
                        for ((k, v) in json.parseToJsonElement(other).jsonObject) root = put(root, segs + k.split("/"), resolve(v, t))
                        justBeforeUpload = null
                    }
                    val t = now()
                    for ((k, v) in values) root = put(root, segs + k.split("/"), resolve(v, t))
                }
                notify(segs[1])
                send(ex, 200, body)
            }
            "DELETE" -> {
                synchronized(lock) { root = put(root, segs, JsonNull) }
                notify(segs[1])
                send(ex, 200, "null")
            }
            else -> send(ex, 405, "{}")
        }
    }

    private fun stream(ex: HttpExchange, segs: List<String>) {
        while (justBeforeUpload != null) Thread.sleep(20)
        val queue = LinkedBlockingQueue<String>()
        val key = segs.joinToString("/")
        streams += key to queue
        ex.responseHeaders.add("Content-Type", "text/event-stream")
        ex.sendResponseHeaders(200, 0)
        val out = ex.responseBody
        try {
            queue.put(event(segs))
            while (true) {
                val e = queue.take()
                if (e == STOP) break
                out.write(e.toByteArray()); out.flush()
            }
        } catch (_: IOException) {
        } catch (_: InterruptedException) {
        } finally {
            streams.removeIf { it.second === queue }
            runCatching { ex.close() }
        }
    }

    private fun event(segs: List<String>): String {
        val data = synchronized(lock) { at(root, segs) }
        return "event: put\ndata: {\"path\":\"/\",\"data\":$data}\n\n"
    }

    private fun notify(uid: String) {
        for ((key, queue) in streams) if (key.startsWith("users/$uid/")) queue.put(event(key.split("/")))
    }

    private fun resolve(e: JsonElement, t: Long): JsonElement = when (e) {
        is JsonObject -> if ((e[".sv"] as? JsonPrimitive)?.content == "timestamp") JsonPrimitive(t) else JsonObject(e.mapValues { resolve(it.value, t) })
        else -> e
    }

    private fun at(e: JsonElement, segs: List<String>): JsonElement =
        segs.fold(e) { cur, s -> (cur as? JsonObject)?.get(s) ?: return JsonNull }

    private fun put(e: JsonElement, segs: List<String>, v: JsonElement): JsonElement {
        if (segs.isEmpty()) return v
        val obj = (e as? JsonObject)?.toMutableMap() ?: mutableMapOf()
        val child = put(obj[segs[0]] ?: JsonNull, segs.drop(1), v)
        if (child is JsonNull || (child is JsonObject && child.isEmpty())) obj.remove(segs[0]) else obj[segs[0]] = child
        return if (obj.isEmpty()) JsonNull else JsonObject(obj)
    }

    private fun send(ex: HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    companion object { private const val STOP = "\u0000stop" }
}

/** A picture as the app makes a profile photo of it when nothing is adjusted. */
internal fun profilePhoto(image: java.awt.image.BufferedImage): ByteArray {
    val bytes = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(image, "png", it) }.toByteArray()
    val ready = dev.spooteer.ui.components.PhotoDrawing.prepare(dev.spooteer.ui.screens.ProfilePhoto.decode(bytes)!!)
    return dev.spooteer.ui.screens.ProfilePhoto.encode(
        dev.spooteer.ui.components.PhotoDrawing.render(ready, dev.spooteer.data.account.PhotoCrop(), androidx.compose.ui.graphics.Color.White, dev.spooteer.ui.screens.ProfilePhoto.SIZE),
    )
}
