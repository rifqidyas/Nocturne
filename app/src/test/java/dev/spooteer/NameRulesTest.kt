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

    @Test fun `repeated letters are fine`() {
        ok("Riiiizky")
        ok("Zzzzz")
        ok("Kipaaaaaa")
        ok("Kip 10000")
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

    // ---- Found in the audit ------------------------------------------------------------------------

    @Test fun `phone keyboard apostrophes and dashes are the plain ones`() {
        // iPhone/Android keyboards type ’ and –: "O’Neil" must not be refused.
        assertEquals("O'Neil", NameRules.clean("O\u2019Neil"))
        ok("O\u2019Neil")
        assertEquals("Jean-Luc", NameRules.clean("Jean\u2013Luc"))
        ok("Jean\u2013Luc")
    }

    @Test fun `any kind of space is a plain space`() {
        assertEquals("Rifqi Dyas", NameRules.clean("Rifqi\u00A0Dyas"))   // no-break space (pasted names)
        assertEquals("Rifqi Dyas", NameRules.clean("Rifqi\u3000Dyas"))   // Japanese keyboard space
        assertEquals("Rifqi Dyas", NameRules.clean("\u202FRifqi Dyas\u2007"))
        ok("Rifqi\u00A0Dyas")
    }

    @Test fun `fancy fonts and full-width letters are plain letters`() {
        assertEquals("Kip", NameRules.clean("\uFF2B\uFF49\uFF50"))          // full-width Ｋｉｐ
        assertEquals("Kip", NameRules.clean("\uD835\uDC0A\uD835\uDC22\uD835\uDC29")) // bold 𝐊𝐢𝐩
        ok("\uFF2B\uFF49\uFF50")
        // ...so they can't slip past the other rules.
        refused("\uFF21\uFF44\uFF4D\uFF49\uFF4E", "resmi")               // Ａｄｍｉｎ
        refused("\uD835\uDC00\uD835\uDC1D\uD835\uDC26\uD835\uDC22\uD835\uDC27", "resmi") // 𝐀𝐝𝐦𝐢𝐧
    }

    @Test fun `look-alike letters from other alphabets are caught`() {
        refused("\u0410dmin", "resmi")          // Cyrillic А
        refused("N\u043Ecturne", "resmi")       // Cyrillic о
        refused("k\u043Entol", "tidak pantas")  // Cyrillic о
        // Real Russian and Greek names stay fine.
        ok("Анна Каренина")
        ok("Νίκος")
    }

    @Test fun `stacked accent marks are refused`() {
        ok("Nguyễn")      // Vietnamese, two marks on one letter
        ok("नमस्ते")
        ok("ภาษาไทย")
        refused("Ki" + "\u0301\u0302\u0303\u0304\u0305" + "p", "bertumpuk")   // "Zalgo" text
        refused("A\u20DD", "hanya boleh")     // enclosing circle mark
    }

    @Test fun `ordinary names with doubled letters are not mistaken for rude words`() {
        ok("Teemu Pukki")
        ok("Cok Gede")     // Balinese title
        ok("Babbi")
        refused("Puki", "tidak pantas")
        refused("Fuuuuck", "tidak pantas")
        refused("Adddmin", "resmi")
    }

    @Test fun `checkName saves the cleaned name`() {
        assertEquals("O'Neil", NocturneAccount.checkName(" O\u2019Neil "))
    }

    @Test fun `checkName refuses with a clear message`() {
        val e = runCatching { NocturneAccount.checkName("Admin") }.exceptionOrNull()
        assertTrue(e is AccountException && e.code == "NAME")
        assertTrue(e!!.message!!.contains("resmi"))
    }
}
