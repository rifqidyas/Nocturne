package dev.spooteer.data.account

import dev.spooteer.i18n.tr
import java.text.Normalizer

/**
 * Basic rules for the name you choose when you sign up or change it in "Edit profil". Names don't
 * have to be unique (like Spotify's display names); these rules keep them readable and stop the
 * obvious misuse: links, pretending to be Nocturne, and rude words.
 *
 * Names that come from Google, or that were set before these rules, keep working; the rules apply
 * when you type a name.
 */
object NameRules {
    const val MIN = 2
    const val MAX = 30

    /** Marks allowed between words: "Rifqi D.", "dj_kip", "Jean-Luc", "O'Neil". */
    private const val MARKS = "._-'"

    /** Trimmed, single spaces, letters in one form (é typed two ways is the same é). */
    fun clean(name: String): String =
        Normalizer.normalize(name, Normalizer.Form.NFC).trim().replace(Regex("\\s+"), " ")

    /** What's wrong with [name] (as typed), or null when it can be used. */
    fun problem(name: String): String? {
        val n = clean(name)
        val length = n.codePointCount(0, n.length)
        if (length < MIN) return tr("Nama minimal $MIN karakter", "Name must be at least $MIN characters")
        if (length > MAX) return tr("Nama maksimal $MAX karakter", "Name can be at most $MAX characters")
        val points = codePoints(n)
        if (!points.all(::allowed)) {
            return tr("Nama hanya boleh berisi huruf, angka, spasi, dan tanda . _ - '",
                "Names can only have letters, numbers, spaces and . _ - '")
        }
        if (points.none { Character.isLetter(it) }) return tr("Nama harus berisi huruf", "Names need at least one letter")
        if (!Character.isLetterOrDigit(n.codePointAt(0))) return tr("Nama harus diawali huruf atau angka", "Names must start with a letter or number")
        if (Regex("[${Regex.escape(MARKS)}]{2}").containsMatchIn(n)) {
            return tr("Tanda . _ - ' tidak boleh berurutan", "The marks . _ - ' can't be next to each other")
        }
        if (Regex("""(\S)\1{3}""", RegexOption.IGNORE_CASE).containsMatchIn(n)) {
            return tr("Huruf yang sama paling banyak 3 kali berturut-turut", "The same letter can appear at most 3 times in a row")
        }
        if (looksLikeLink(n)) return tr("Nama tidak boleh berisi link atau alamat web", "Names can't contain links or web addresses")
        if (pretendsOfficial(n)) return tr("Nama ini mirip nama resmi Nocturne, pilih nama lain", "This looks like an official Nocturne name, choose another")
        if (rude(n)) return tr("Nama mengandung kata yang tidak pantas", "This name contains an inappropriate word")
        return null
    }

    private fun codePoints(s: String): List<Int> {
        val out = ArrayList<Int>(s.length)
        var i = 0
        while (i < s.length) { val cp = s.codePointAt(i); out += cp; i += Character.charCount(cp) }
        return out
    }

    private fun allowed(cp: Int): Boolean {
        if (Character.isLetterOrDigit(cp) || cp == ' '.code || MARKS.indexOf(cp.toChar()) >= 0 && cp < 0x80) return true
        // Accents and vowel signs of scripts like Hindi or Thai.
        val type = Character.getType(cp)
        return type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt()
    }

    private val LINK = Regex("""(^|[^a-z])(www|https?)([^a-z]|$)|\.(com|net|org|id|io|co|me|xyz|gg|tv|app|link|site|online|info|biz|ly)($|[^a-z])""", RegexOption.IGNORE_CASE)
    private fun looksLikeLink(n: String) = LINK.containsMatchIn(n)

    /** Lower case, look-alike digits as letters ("4dm1n" is "admin"). */
    private fun plain(s: String): String = s.lowercase().map {
        when (it) { '0' -> 'o'; '1' -> 'i'; '3' -> 'e'; '4' -> 'a'; '5' -> 's'; '7' -> 't'; else -> it }
    }.joinToString("")

    /** Words of the name, plain, without marks. */
    private fun words(n: String) = plain(n).split(Regex("[\\s._'-]+")).filter { it.isNotEmpty() }

    /** "fuuuck" -> "fuck": letters typed more than once in a row count once. */
    private fun squeeze(s: String) = s.replace(Regex("(.)\\1+"), "$1")

    private val OFFICIAL_WORDS = setOf(
        "admin", "administrator", "moderator", "mod", "support", "official", "resmi", "staff", "system", "sistem",
        "developer", "helpdesk", "owner", "root",
    )

    private fun pretendsOfficial(n: String): Boolean {
        val joined = squeeze(plain(n).filter { it.isLetterOrDigit() })
        if ("nocturne" in joined) return true
        val w = words(n)
        // "Admin", "Tim Support", "Official" — but "Badminton" or "Modern" are fine.
        return w.any { it in OFFICIAL_WORDS } || w.joinToString("") in setOf("customerservice", "teamsupport", "timsupport")
    }

    /** Whole words only: short words hide inside ordinary names ("Mashita", "Cocok"). */
    private val RUDE_WORDS = setOf(
        // Indonesian / Javanese
        "kontol", "memek", "ngentot", "entot", "ngewe", "bangsat", "bajingan", "jancok", "jancuk", "cok", "pepek", "peler",
        "jembut", "pantek", "puki", "lonte", "pelacur", "perek", "sundal", "goblok", "tolol", "asu", "babi", "anjing",
        "bokep", "titit", "pukimak", "kampang",
        // English
        "fuck", "fucker", "fucking", "shit", "bitch", "asshole", "cunt", "pussy", "whore", "slut", "porn",
        "nigger", "nigga", "faggot", "retard", "rape", "rapist",
    )

    /** Long enough to look for anywhere in the name ("xXkontolXx"). */
    private val RUDE_ANYWHERE = listOf(
        "kontol", "ngentot", "memek", "jancok", "jancuk", "bangsat", "bajingan", "pukimak", "fuck", "nigger", "nigga",
        "faggot", "asshole", "bitch", "lonte", "bokep",
    )

    private fun rude(n: String): Boolean {
        val w = words(n)
        if (w.any { it in RUDE_WORDS || squeeze(it) in RUDE_WORDS }) return true
        val joined = plain(n).filter { it.isLetter() }
        val squeezed = squeeze(joined)
        return RUDE_ANYWHERE.any { it in joined || squeeze(it) in squeezed }
    }
}
