package dev.spooteer

import dev.spooteer.data.account.AccountException
import dev.spooteer.data.account.NameRules
import dev.spooteer.data.account.NocturneAccount
import dev.spooteer.i18n.Lang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The name you pick at sign-up or in "Edit profil". */
class NameRulesTest {
    @Before fun lang() = Lang.apply("ID")

    private fun ok(name: String) = assertNull("\"$name\" should be allowed, got: ${NameRules.problem(name)}", NameRules.problem(name))
    private fun refused(name: String, containing: String) {
        val p = NameRules.problem(name)
        assertNotNull("\"$name\" should be refused", p)
        assertTrue("\"$name\": \"$p\" should mention \"$containing\"", p!!.contains(containing))
    }

    @Test fun `ordinary names are fine`() {
        listOf(
            "Rifqi", "Rifqi Dyas", "Rifqi D.", "dj_kip", "Jean-Luc", "O'Neil", "Kip 2005", "José", "Müller",
            "山田太郎", "Анна", "محمد", "नमस्ते", "Badminton Club", "Modern Talking", "Mashita", "Cocok Tanam", "Asuka",
            "Dev Patel", "Rr",
        ).forEach(::ok)
    }

    @Test fun `spaces are tidied`() {
        assertEquals("Rifqi Dyas", NameRules.clean("   Rifqi    Dyas  "))
        assertEquals("Rifqi Dyas", NocturneAccount.checkName("  Rifqi \t Dyas "))
        // é typed as e + accent is the same name as é.
        assertEquals("José", NameRules.clean("José"))
        // A line break typed in becomes a space.
        assertEquals("Ki p", NameRules.clean("Ki\np"))
    }

    @Test fun `length 2 to 30 characters`() {
        refused("a", "minimal 2")
        refused("   a   ", "minimal 2")
        ok("ab")
        val thirty = "Abcdefghij Klmnopqrst Uvwxyzab"
        assertEquals(30, thirty.length)
        ok(thirty)
        refused(thirty + "c", "maksimal 30")
        // Characters, not bytes: 30 Japanese letters are fine.
        ok("山田太郎".repeat(7) + "山田")
    }

    @Test fun `only letters, numbers, spaces and a few marks`() {
        listOf("Kip🎵", "Kip!", "Kip@home", "a/b", "Kip#1", "<b>Kip</b>", "Kip​x").forEach { refused(it, "hanya boleh") }
        refused("1234", "harus berisi huruf")
        refused("._-", "harus berisi huruf")
        refused(".Kip", "diawali huruf")
        refused("-Kip", "diawali huruf")
        refused("Kip..Dyas", "berurutan")
        refused("Kip._Dyas", "berurutan")
        ok("Kip. Dyas")
    }

    @Test fun `no long runs of one letter`() {
        ok("Riizky")
        ok("Zzz")
        refused("Riiiizky", "3 kali")
        refused("Kipaaaa", "3 kali")
        refused("AAAa", "3 kali")
    }

    @Test fun `no links`() {
        listOf("kip.com", "Kip.ID", "www kip", "Visit www.kip", "https kip", "musik.xyz").forEach { refused(it, "link") }
        ok("Dot Kom Band")
    }

    @Test fun `can't pretend to be Nocturne`() {
        listOf("Nocturne", "nocturne official", "N0CTURNE", "Tim Nocturne", "Admin", "4dm1n", "Moderator Kip", "Official",
            "Customer Service", "Tim Support", "Support", "Nocturne_Admin").forEach { refused(it, "resmi") }
        ok("Badminton")
        ok("Supporter Persib")
    }

    @Test fun `no rude words`() {
        listOf("Kontol", "xx kontol xx", "k0nt0l", "Bangsat", "dasar anjing", "Fuck", "fuuuck you", "B1tch",
            "Ngentot", "Jancok Rek", "asu").forEach { refused(it, "tidak pantas") }
        // Ordinary words with a short rude word inside stay fine.
        listOf("Mashita", "Cocok Tanam", "Asuka", "Pelangi", "Scunthorpe").forEach(::ok)
    }

    @Test fun `checkName refuses with a clear message`() {
        val e = runCatching { NocturneAccount.checkName("Admin") }.exceptionOrNull()
        assertTrue(e is AccountException && e.code == "NAME")
        assertTrue(e!!.message!!.contains("resmi"))
    }
}
