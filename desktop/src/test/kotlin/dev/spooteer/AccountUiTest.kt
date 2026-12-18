package dev.spooteer

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.runComposeUiTest
import dev.spooteer.data.account.AccountDatabase
import dev.spooteer.data.account.AccountState
import dev.spooteer.data.account.LibrarySync
import dev.spooteer.data.account.NocturneAccount
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.local.PlainStore
import dev.spooteer.data.local.SecureStore
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import dev.spooteer.i18n.Lang
import dev.spooteer.ui.screens.NocturneAccountCard
import okhttp3.OkHttpClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Settings > "Akun Nocturne", clicked and typed through like a person would. */
@OptIn(ExperimentalTestApi::class)
class AccountUiTest {
    private lateinit var fake: FakeFirebase
    private lateinit var dir: File
    private val http = OkHttpClient()

    @Before fun setUp() {
        fake = FakeFirebase().also { it.start() }
        dir = Files.createTempDirectory("nocturne-ui").toFile()
        Lang.apply("ID")
    }

    @After fun tearDown() {
        Thread.sleep(800) // the last saves finish before the folder goes
        fake.stop()
        dir.deleteRecursively()
    }

    private class Setup(val ctx: Context, val store: LocalStore, val account: NocturneAccount, val sync: LibrarySync)

    private fun setup(configured: Boolean = true): Setup {
        val ctx = Context(File(dir, "files").apply { mkdirs() }, File(dir, "cache").apply { mkdirs() })
        val store = LocalStore(ctx)
        val plain = PlainStore(ctx)
        val account = NocturneAccount(
            http, SecureStore(ctx), plain, apiKey = "k", configured = configured,
            identityUrl = "${fake.base}/identity", tokenUrl = "${fake.base}/token",
        )
        val sync = LibrarySync(ctx.filesDir, store, account, AccountDatabase(http, account, "${fake.base}/db"), plain, retryDelays = listOf(200L))
        sync.start(); sync.setForeground(true)
        return Setup(ctx, store, account, sync)
    }

    private fun ComposeUiTest.show(s: Setup) = setContent {
        // The app's window provides a lifecycle; a test scene doesn't.
        val owner = object : androidx.lifecycle.LifecycleOwner {
            val registry = androidx.lifecycle.LifecycleRegistry.createUnsafe(this).apply { currentState = androidx.lifecycle.Lifecycle.State.RESUMED }
            override val lifecycle: androidx.lifecycle.Lifecycle get() = registry
        }
        CompositionLocalProvider(LocalContext provides s.ctx, androidx.lifecycle.compose.LocalLifecycleOwner provides owner) {
            MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme()) {
                androidx.compose.material3.Surface(color = androidx.compose.ui.graphics.Color(0xFF0B0F17), contentColor = androidx.compose.ui.graphics.Color(0xFFE6EEF8)) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) { NocturneAccountCard(account = s.account, sync = s.sync) }
                }
            }
        }
    }

    private fun ComposeUiTest.waitForText(text: String, substring: Boolean = false) =
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    /** Saves what's on screen as a PNG next to the test results (to look at). */
    private fun ComposeUiTest.shot(name: String) {
        // A dialog is its own layer: the last one is what's on top.
        val img = onAllNodes(androidx.compose.ui.test.isRoot()).onLast().captureToImage()
        val out = File("build/test-shots").apply { mkdirs() }.resolve("$name.png")
        val awt = java.awt.image.BufferedImage(img.width, img.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val px = IntArray(img.width * img.height)
        img.readPixels(px)
        awt.setRGB(0, 0, img.width, img.height, px, 0, img.width)
        javax.imageio.ImageIO.write(awt, "png", out)
    }

    private fun ComposeUiTest.type(email: String, password: String) {
        onAllNodes(hasSetTextAction())[0].performTextInput(email)
        onAllNodes(hasSetTextAction())[1].performTextInput(password)
    }

    @Test fun signUpSyncSignOutAndWrongPassword() = runComposeUiTest {
        val s = setup()
        s.store.update { it.copy(playlists = listOf(LocalPlaylist("p1", "Santai", LocalStore.SOURCE_WAVE, listOf(Track("yt:A", "A", listOf("X")))))) }
        show(s)
        onNodeWithText("Akun Nocturne").assertExists()

        // Sign up.
        onNodeWithText("Masuk").performClick()
        onNodeWithText("Masuk ke Nocturne").assertExists()
        onNodeWithText("Belum punya akun? Daftar").performClick()
        onNodeWithText("Buat akun Nocturne").assertExists()
        // Sign-up asks for a name first.
        onAllNodes(hasSetTextAction())[0].performTextInput("Pengguna UI")
        onAllNodes(hasSetTextAction())[1].performTextInput("ui@example.com")
        onAllNodes(hasSetTextAction())[2].performTextInput("rahasia1")
        onNodeWithText("Daftar").performClick()
        waitForText("ui@example.com")
        waitForText("Pengguna UI")
        shot("kartu-akun")

        // Edit profile: rename.
        onNodeWithText("Edit profil").performClick()
        onNodeWithText("Pilih foto").assertExists()
        shot("edit-profil")
        onAllNodes(hasSetTextAction())[0].performTextClearance()
        onAllNodes(hasSetTextAction())[0].performTextInput("Nama Baru")
        onNodeWithText("Simpan").performClick()
        // The field shows the new name at once; wait for the save itself.
        waitUntil(timeoutMillis = 15_000) { s.account.signedIn?.name == "Nama Baru" }
        waitForText("Nama Baru")
        waitForText("Tersinkron", substring = true)
        assert(fake.dump().contains("Santai")) { "the playlist was uploaded" }

        // A photo set on this device can be adjusted again without choosing it anew.
        val big = java.awt.image.BufferedImage(900, 300, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val original = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(big, "png", it) }.toByteArray()
        kotlinx.coroutines.runBlocking { s.sync.setPhoto(profilePhoto(big), dev.spooteer.data.account.PhotoSource(original, dev.spooteer.data.account.PhotoCrop(zoom = 2f))) }
        onNodeWithText("Edit profil").performClick()
        waitForText("Atur foto")
        onNodeWithText("Atur foto").performClick()
        waitForText("Pakai foto")
        onNodeWithText("Putar").performClick()
        shot("atur-foto-di-profil")
        onNodeWithText("Pakai foto").performClick()
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("Pakai foto").fetchSemanticsNodes().isEmpty() }
        waitUntil(timeoutMillis = 15_000) { runCatching { onNodeWithText("Simpan").assertIsEnabled() }.isSuccess }
        onNodeWithText("Simpan").performClick()
        waitUntil(timeoutMillis = 15_000) { s.sync.photo.value?.let(s.sync::photoSource)?.crop == dev.spooteer.data.account.PhotoCrop(zoom = 2f, turns = 1) }
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("Simpan").fetchSemanticsNodes().isEmpty() }

        // Sign out (confirm in the dialog).
        onNodeWithText("Keluar").performClick()
        onNodeWithText("Keluar dari akun?").assertExists()
        onAllNodesWithText("Keluar").onLast().performClick()
        waitForText("Masuk")
        assertEquals(AccountState.SignedOut, s.account.state.value)
        assertEquals(listOf("Santai"), s.store.state.value.playlists.map { it.name }) // still on this device

        // Wrong password: a clear message, the dialog stays open, nothing crashes.
        onNodeWithText("Masuk").performClick()
        type("ui@example.com", "salah123")
        onAllNodes(hasText("Masuk") and androidx.compose.ui.test.hasClickAction()).onLast().performClick()
        waitForText("Email atau password salah")
        onNodeWithText("Masuk ke Nocturne").assertExists()

        // Right password.
        onNodeWithText("Tutup").performClick()
        onNodeWithText("Masuk").performClick()
        type("ui@example.com", "rahasia1")
        onAllNodes(hasText("Masuk") and androidx.compose.ui.test.hasClickAction()).onLast().performClick()
        waitForText("ui@example.com")
    }

    @Test fun forgotPasswordAndEmptyEmail() = runComposeUiTest {
        val s = setup()
        show(s)
        onNodeWithText("Masuk").performClick()
        onNodeWithText("Lupa password?").performClick()
        onNodeWithText("Isi email dulu, lalu tekan Lupa password").assertExists()
        onAllNodes(hasSetTextAction())[0].performTextInput("lupa@example.com")
        onNodeWithText("Lupa password?").performClick()
        waitForText("Link untuk mengganti password sudah dikirim ke lupa@example.com")
    }

    @Test fun nameRulesShowWhileTypingAndBlockSignUp() = runComposeUiTest {
        val s = setup()
        show(s)
        onNodeWithText("Masuk").performClick()
        onNodeWithText("Belum punya akun? Daftar").performClick()
        onAllNodes(hasSetTextAction())[1].performTextInput("aturan@example.com")
        onAllNodes(hasSetTextAction())[2].performTextInput("rahasia1")
        // A name that breaks a rule: the reason shows under the field and Daftar stays off.
        onAllNodes(hasSetTextAction())[0].performTextInput("Admin")
        waitForText("mirip nama resmi", substring = true)
        shot("nama-ditolak")
        onAllNodes(hasText("Daftar") and androidx.compose.ui.test.hasClickAction()).onLast().assertIsNotEnabled()
        // Fixed: the hint is back and Daftar works.
        onAllNodes(hasSetTextAction())[0].performTextClearance()
        onAllNodes(hasSetTextAction())[0].performTextInput("Rifqi D.")
        waitForText("2–30 karakter", substring = true)
        onAllNodes(hasText("Daftar") and androidx.compose.ui.test.hasClickAction()).onLast().assertIsEnabled()
        // (Signing up itself is covered by signUpSyncSignOutAndWrongPassword.)
        assertEquals("Rifqi D.", NocturneAccount.checkName("  Rifqi   D. "))
    }

    @Test fun editProfileKeepsAnOldNameThatBreaksTheRules() = runComposeUiTest {
        val s = setup()
        kotlinx.coroutines.runBlocking { s.account.signUp("lama@example.com", "rahasia1", "Pengguna Lama") }
        // A name from Google (or from before the rules): too long and with an emoji.
        val google = "Rifqi Dyas Pratama Nugraha Putra Wijaya 🎵"
        s.account.applyName(google)
        show(s)
        waitForText(google)
        onNodeWithText("Edit profil").performClick()
        // Not edited: no rule message, and Simpan works (e.g. to change only the photo).
        assertEquals(0, onAllNodesWithText("Nama maksimal", substring = true).fetchSemanticsNodes().size)
        onNodeWithText("Simpan").assertIsEnabled()
        // Shortening it by deleting works, even though it's longer than the typing limit.
        onAllNodes(hasSetTextAction())[0].performTextReplacement(google.dropLast(3))
        onAllNodes(hasSetTextAction())[0].assert(hasText(google.dropLast(3)))
        // Now it was edited, so the rules apply: still too long.
        waitForText("Nama maksimal 30", substring = true)
        onNodeWithText("Simpan").assertIsNotEnabled()
        onAllNodes(hasSetTextAction())[0].performTextReplacement("Rifqi Dyas")
        onNodeWithText("Simpan").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 15_000) { s.account.signedIn?.name == "Rifqi Dyas" }
        kotlinx.coroutines.runBlocking { s.account.signOut() }
    }

    @Test fun withoutAFirebaseProjectTheCardJustSaysSo() = runComposeUiTest {
        val s = setup(configured = false)
        show(s)
        onNodeWithText("Belum tersedia di versi ini").assertExists()
        assertEquals(0, onAllNodesWithText("Masuk").fetchSemanticsNodes().size)
    }
}
