package dev.spooteer

import android.content.Context
import dev.spooteer.data.account.AccountDatabase
import dev.spooteer.data.account.AccountException
import dev.spooteer.data.account.AccountState
import dev.spooteer.data.account.DeviceInfo
import dev.spooteer.data.account.LibrarySync
import dev.spooteer.data.account.NocturneAccount
import dev.spooteer.data.account.SyncStatus
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.local.PlainStore
import dev.spooteer.data.local.SecureStore
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * The real thing, locally: Google's Firebase Authentication and Realtime Database emulators with
 * Nocturne's own database rules (firebase/test-emulator.ps1 starts them). Skipped otherwise.
 */
class EmulatorSyncTest {
    private val authHost: String? = System.getenv("FIREBASE_AUTH_EMULATOR_HOST")
    private val dbHost: String? = System.getenv("FIREBASE_DATABASE_EMULATOR_HOST")
    private val ns = "demo-nocturne-default-rtdb"
    private val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
    private val devices = mutableListOf<Device>()
    private val run = System.nanoTime().toString().takeLast(6) // fresh emails each run

    @Before fun needsEmulators() = assumeTrue("emulators not running", authHost != null && dbHost != null)

    @After fun tearDown() = runBlocking {
        devices.forEach { runCatching { it.account.signOut() } }
        delay(800)
        devices.forEach { it.dir.deleteRecursively() }
    }

    private fun song(n: String) = Track("yt:$n", "Song $n", listOf("Artist"), artworkUrl = "https://i.ytimg.com/vi/$n/hq.jpg", durationMs = 200_000)

    private inner class Device(name: String) {
        val dir: File = Files.createTempDirectory("nocturne-emu-$name").toFile()
        val ctx = Context(File(dir, "files").apply { mkdirs() }, File(dir, "cache").apply { mkdirs() })
        val store = LocalStore(ctx)
        val plain = PlainStore(ctx)
        val account = NocturneAccount(
            http, SecureStore(ctx), plain, apiKey = "fake-api-key", configured = true,
            identityUrl = "http://$authHost/identitytoolkit.googleapis.com/v1",
            tokenUrl = "http://$authHost/securetoken.googleapis.com/v1/token",
        )
        val sync = LibrarySync(
            ctx.filesDir, store, account, AccountDatabase(http, account, "http://$dbHost?ns=$ns"), plain,
            DeviceInfo("Windows", name, "1.6.0"), retryDelays = listOf(300L, 600L, 1_000L),
        )
        fun names() = store.state.value.playlists.map { it.name }.toSet()
        fun songs(name: String) = store.state.value.playlists.firstOrNull { it.name == name }?.tracks?.map { it.id.removePrefix("yt:") }
        fun go() { sync.start(); sync.setForeground(true) }
        init { devices += this }
    }

    private suspend fun eventually(what: String, timeoutMs: Long = 20_000, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) { if (check()) return; delay(150) }
        fail("Timed out waiting for: $what\n" + devices.joinToString("\n") { "${it.dir.name}: ${it.account.state.value} ${it.sync.status.value} ${it.names()}" })
    }

    // ---- Raw REST, as someone poking at the database would -------------------------------------

    private fun dbUrl(path: String, token: String?) = "http://$dbHost/$path.json?ns=$ns" + (token?.let { "&auth=$it" } ?: "")
    private fun get(path: String, token: String?): Int = http.newCall(Request.Builder().url(dbUrl(path, token)).build()).execute().use { it.code }
    private fun getBody(path: String, token: String?): String = http.newCall(Request.Builder().url(dbUrl(path, token)).build()).execute().use { it.body!!.string() }
    /** As the emulator's owner (sees everything, ignores the rules). */
    private fun ownerGet(path: String): String =
        http.newCall(Request.Builder().url("http://$dbHost/$path.json?ns=$ns").header("Authorization", "Bearer owner").build()).execute().use { it.body!!.string() }
        private fun patch(path: String, token: String?, body: String): Int =
        http.newCall(Request.Builder().url(dbUrl(path, token)).patch(body.toRequestBody("application/json".toMediaType())).build()).execute().use { it.code }

    private fun authCall(method: String, body: String, owner: Boolean = false): JsonObject {
        val req = Request.Builder().url("http://$authHost/identitytoolkit.googleapis.com/v1/$method?key=fake-api-key")
            .post(body.toRequestBody("application/json".toMediaType()))
            .apply { if (owner) header("Authorization", "Bearer owner") }.build()
        return http.newCall(req).execute().use { Json.parseToJsonElement(it.body!!.string()).jsonObject }
    }

    // ---- Tests -------------------------------------------------------------------------------------

    @Test fun phoneAndLaptopSyncThroughTheRealRules() = runBlocking {
        val phone = Device("phone")
        val laptop = Device("laptop")
        phone.store.update { it.copy(playlists = listOf(LocalPlaylist("p1", "Santai", LocalStore.SOURCE_WAVE, listOf(song("A"), song("B")))), liked = listOf(song("L1"))) }
        laptop.store.update { it.copy(playlists = listOf(
            LocalPlaylist("p9", "santai", LocalStore.SOURCE_WAVE, listOf(song("C"))),
            LocalPlaylist("sp1", "Top Hits", "Spotify", listOf(song("H")), owner = "Spotify"),
        )) }
        val email = "emu$run@nocturne.test"
        phone.account.signUp(email, "rahasia1", "Teman Emulator")
        phone.go()
        eventually("phone synced") { phone.sync.status.value is SyncStatus.Synced }
        laptop.account.signIn(email, "rahasia1")
        laptop.go()

        eventually("merged on both") {
            listOf(phone, laptop).all { it.names() == setOf("Santai", "Top Hits") && it.songs("Santai")?.toSet() == setOf("A", "B", "C") }
        }
        eventually("name from sign-up") { laptop.account.signedIn?.name == "Teman Emulator" }

        // Live change, history and play counts, rename and photo: all through the rules.
        phone.store.addToPlaylist("p1", listOf(song("X")))
        phone.store.toggleLiked(song("L2"))
        phone.store.addHistory(song("A"), System.currentTimeMillis() - 120_000); phone.store.markHeard(song("A").id)
        laptop.store.addHistory(song("A")); laptop.store.markHeard(song("A").id)
        eventually("arrived") {
            laptop.songs("Santai")?.contains("X") == true && laptop.store.state.value.liked.size == 2 &&
                laptop.store.state.value.plays["yt:A"]?.count == 2 && phone.store.state.value.plays["yt:A"]?.count == 2
        }
        val photo = profilePhoto(java.awt.image.BufferedImage(900, 600, java.awt.image.BufferedImage.TYPE_INT_RGB))
        phone.sync.setName("Nama Baru")
        phone.sync.setPhoto(photo)
        laptop.sync.syncNow()
        eventually("profile on the laptop") { laptop.account.signedIn?.name == "Nama Baru" && laptop.sync.photo.value?.contentEquals(photo) == true }

        // Nothing failed on the way (a rule rejecting a write would show as Failed).
        eventually("both synced") { listOf(phone, laptop).all { it.sync.status.value is SyncStatus.Synced } }
        delay(1_500)
        assertTrue(listOf(phone, laptop).all { it.sync.status.value is SyncStatus.Synced })
    }

    @Test fun nobodyReadsOrWritesSomeoneElsesData() = runBlocking {
        val a = Device("a"); val b = Device("b")
        a.store.update { it.copy(playlists = listOf(LocalPlaylist("p1", "Rahasia A", LocalStore.SOURCE_WAVE, listOf(song("A"))))) }
        a.account.signUp("a$run@nocturne.test", "rahasia1", "Pengguna A"); a.go()
        b.account.signUp("b$run@nocturne.test", "rahasia1", "Pengguna B"); b.go()
        eventually("a synced") { a.sync.status.value is SyncStatus.Synced }
        val uidA = a.account.signedIn!!.uid
        val tokenA = a.account.idToken()
        val tokenB = b.account.idToken()

        assertEquals("own data", 200, get("users/$uidA", tokenA))
        assertEquals("someone else's data", 401, get("users/$uidA", tokenB))
        assertEquals("everyone's data", 401, get("users", tokenB))
        assertEquals("not signed in", 401, get("users/$uidA", null))
        assertEquals("write into someone else's", 401, patch("users/$uidA", tokenB, """{"stamp":{"by":"x"}}"""))

        // Only what Nocturne writes is accepted, with size limits.
        assertEquals("unknown part", 401, patch("users/$uidA", tokenA, """{"junk":{"x":1}}"""))
        assertEquals("unknown profile field", 401, patch("users/$uidA", tokenA, """{"profile/evil":"x"}"""))
        assertEquals("name too long", 401, patch("users/$uidA", tokenA, """{"profile/name":"${"x".repeat(61)}"}"""))
        assertEquals("photo too big", 401, patch("users/$uidA", tokenA, """{"photo":{"d":"${"A".repeat(300_001)}"}}"""))
        assertEquals("playlist without id", 401, patch("users/$uidA", tokenA, """{"playlists/x":{"name":"x"}}"""))
        assertEquals("non-https google photo", 401, patch("users/$uidA", tokenA, """{"profile/googlePhoto":"javascript:alert(1)"}"""))
        assertEquals("device with extra field", 401, patch("users/$uidA", tokenA, """{"devices/d1":{"platform":"x","name":"y","version":"1","evil":1}}"""))
        assertEquals("a valid write", 200, patch("users/$uidA", tokenA, """{"profile/name":"Nama Sah"}"""))
    }

    @Test fun onlyTheVerifiedAdminReadsEveryone() = runBlocking {
        val u = Device("user")
        u.account.signUp("user$run@nocturne.test", "rahasia1", "Pengguna"); u.go()
        eventually("user synced") { u.sync.status.value is SyncStatus.Synced }

        // Same email as the admin, not verified (anyone could sign up with it): no access.
        val admin = Device("admin")
        admin.account.signUp(ADMIN, "rahasia1", "Pemilik Dasbor")
        assertEquals("unverified admin email", 401, get("users", admin.account.idToken(forceRefresh = true)))

        // Verified (as with Google sign-in): reads everyone.
        authCall("accounts:update", """{"localId":"${admin.account.signedIn!!.uid}","emailVerified":true}""", owner = true)
        admin.account.signOut()
        admin.account.signIn(ADMIN, "rahasia1")
        val token = admin.account.idToken(forceRefresh = true)
        assertEquals("verified admin", 200, get("users", token))
        assertTrue(getBody("users", token).contains(u.account.signedIn!!.uid))
        // The admin can read, not write other accounts.
        assertEquals("admin writing", 401, patch("users/${u.account.signedIn!!.uid}", token, """{"stamp":{"by":"admin"}}"""))
    }

    @Test fun deletingTheAccountLeavesNothingBehind() = runBlocking {
        val phone = Device("del-p"); val laptop = Device("del-l")
        phone.store.update { it.copy(playlists = listOf(LocalPlaylist("p1", "Santai", LocalStore.SOURCE_WAVE, listOf(song("A"))))) }
        val email = "del$run@nocturne.test"
        phone.account.signUp(email, "rahasia1", "Hapus"); phone.go()
        laptop.account.signIn(email, "rahasia1"); laptop.go()
        eventually("laptop has it") { laptop.names() == setOf("Santai") }
        phone.sync.setPhoto(profilePhoto(java.awt.image.BufferedImage(300, 300, java.awt.image.BufferedImage.TYPE_INT_RGB)))
        val uid = phone.account.signedIn!!.uid

        val laptopToken = laptop.account.idToken() // still valid for a while after the deletion
        phone.account.requireRecentSignIn()
        phone.sync.deleteRemote()
        phone.account.deleteAccount()
        assertEquals(AccountState.SignedOut, phone.account.state.value)
        assertEquals("photo gone from the phone", null, phone.sync.photo.value)
        eventually("laptop signed out") { laptop.account.state.value == AccountState.SignedOut }
        delay(1_500)
        // Nothing re-uploaded into the deleted account (checked as a fresh admin-less look: the owner token is gone).
        val e = runCatching { phone.account.signIn(email, "rahasia1") }.exceptionOrNull()
        assertTrue("account gone", e is AccountException)
        assertEquals("data gone", "null", ownerGet("users/$uid").trim())
        // A device that hasn't noticed yet can't put a profile, photo or device back.
        assertEquals("profile into a deleted account", 401, patch("users/$uid", laptopToken, """{"profile/name":"Hantu"}"""))
        assertEquals("device into a deleted account", 401, patch("users/$uid", laptopToken, """{"devices/x":{"platform":"Windows","name":"x","version":"1"}}"""))
        assertEquals(setOf("Santai"), laptop.names()) // still on the laptop itself
    }

    companion object {
        /** test-emulator.ps1 builds the rules with this admin. */
        const val ADMIN = "admin@nocturne.test"
    }
}
