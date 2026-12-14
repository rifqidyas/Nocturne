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

    /** Accent marks stacked on one letter: real scripts need 1–3, "Zalgo" text uses dozens. */
    private const val MAX_STACKED_MARKS = 3

    /**
     * The name as it is saved: one form for every letter (é typed two ways, full-width "Ａ", or
     * "𝐀" from a fancy-font keyboard all become plain letters), the phone keyboard's ’ and – as
     * ' and -, any kind of space as one plain space, trimmed.
     */
    fun clean(name: String): String =
        Normalizer.normalize(name, Normalizer.Form.NFKC)
            .replace(Regex("[‘’‛ʼ`´]"), "'")
            .replace(Regex("[‐‑‒–—−]"), "-")
            .replace(Regex("[\\s   　]+"), " ")
            .trim()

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
        if (stackedMarks(points) > MAX_STACKED_MARKS) {
            return tr("Terlalu banyak tanda aksen bertumpuk pada satu huruf", "Too many accent marks stacked on one letter")
        }
        if (points.none { Character.isLetter(it) }) return tr("Nama harus berisi huruf", "Names need at least one letter")
        if (!Character.isLetterOrDigit(points[0])) return tr("Nama harus diawali huruf atau angka", "Names must start with a letter or number")
        if (Regex("[${Regex.escape(MARKS)}]{2}").containsMatchIn(n)) {
            return tr("Tanda . _ - ' tidak boleh berurutan", "The marks . _ - ' can't be next to each other")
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

    private fun isMark(cp: Int): Boolean {
        val type = Character.getType(cp)
        return type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    private fun allowed(cp: Int): Boolean =
        Character.isLetterOrDigit(cp) || cp == ' '.code || (cp < 0x80 && MARKS.indexOf(cp.toChar()) >= 0) ||
            // Accents and vowel signs of scripts like Hindi or Thai (not enclosing circles).
            (isMark(cp) && Character.getType(cp) != Character.ENCLOSING_MARK.toInt())

    /** The most accent marks in a row. */
    private fun stackedMarks(points: List<Int>): Int {
        var most = 0
        var run = 0
        for (cp in points) { run = if (isMark(cp)) run + 1 else 0; if (run > most) most = run }
        return most
    }

    private val LINK = Regex("""(^|[^a-z])(www|https?)([^a-z]|$)|\.(com|net|org|id|io|co|me|xyz|gg|tv|app|link|site|online|info|biz|ly)($|[^a-z])""", RegexOption.IGNORE_CASE)
    private fun looksLikeLink(n: String) = LINK.containsMatchIn(n)

    /**
     * Lower case, with look-alikes as Latin letters: digits ("4dm1n") and Cyrillic/Greek letters
     * that look the same ("Аdmin" with a Cyrillic А). Only for the checks below, never saved.
     */
    private fun plain(s: String): String = buildString {
        for (c in s.lowercase()) append(LOOK_ALIKE[c] ?: c)
    }

    private val LOOK_ALIKE: Map<Char, Char> = mapOf(
        '0' to 'o', '1' to 'i', '3' to 'e', '4' to 'a', '5' to 's', '7' to 't',
        // Cyrillic
        'а' to 'a', 'в' to 'b', 'е' to 'e', 'ё' to 'e', 'і' to 'i', 'ї' to 'i', 'ј' to 'j', 'к' to 'k', 'м' to 'm', 'н' to 'h',
        'о' to 'o', 'р' to 'p', 'с' to 'c', 'т' to 't', 'у' to 'y', 'х' to 'x', 'ѕ' to 's', 'ԁ' to 'd', 'ո' to 'n',
        // Greek
        'α' to 'a', 'β' to 'b', 'ε' to 'e', 'ι' to 'i', 'κ' to 'k', 'ν' to 'v', 'ο' to 'o', 'ρ' to 'p', 'τ' to 't',
        'υ' to 'u', 'χ' to 'x', 'μ' to 'm',
    )

    /** Words of the name, plain, without marks. */
    private fun words(n: String) = plain(n).split(Regex("[\\s._'-]+")).filter { it.isNotEmpty() }

    /** "fuuuck" -> "fuck": a letter typed 3+ times in a row counts once (doubles stay: "Pukki"). */
    private fun squeezeRuns(s: String) = s.replace(Regex("(.)\\1{2,}"), "$1")

    /** Every repeat counts once: for long words that ordinary names don't contain. */
    private fun squeezeAll(s: String) = s.replace(Regex("(.)\\1+"), "$1")

    private val OFFICIAL_WORDS = setOf(
        "admin", "administrator", "moderator", "mod", "support", "official", "resmi", "staff", "system", "sistem",
        "developer", "helpdesk", "owner", "root",
    )

    private fun pretendsOfficial(n: String): Boolean {
        val joined = squeezeAll(plain(n).filter { it.isLetterOrDigit() })
        if ("nocturne" in joined) return true
        val w = words(n).map(::squeezeRuns)
        // "Admin", "Tim Support", "Official" — but "Badminton" or "Modern" are fine.
        return w.any { it in OFFICIAL_WORDS } || w.joinToString("") in setOf("customerservice", "teamsupport", "timsupport")
    }

    /** Whole words only: short words hide inside ordinary names ("Mashita", "Cocok", "Asuka"). */
    private val RUDE_WORDS = setOf(
        // Indonesian / Javanese
        "kontol", "memek", "ngentot", "entot", "ngewe", "bangsat", "bajingan", "jancok", "jancuk", "pepek", "peler",
        "jembut", "pantek", "puki", "lonte", "pelacur", "perek", "sundal", "goblok", "tolol", "asu", "babi", "anjing",
        "bokep", "titit", "pukimak", "kampang",
        // English
        "fuck", "fucker", "fucking", "shit", "bitch", "asshole", "cunt", "pussy", "whore", "slut", "porn",
        "nigger", "nigga", "faggot", "retard", "rape", "rapist",
    )

    /** Long enough to look for anywhere in the name ("xXkontolXx", "k o n t o l"). */
    private val RUDE_ANYWHERE = listOf(
        "kontol", "ngentot", "memek", "jancok", "jancuk", "bangsat", "bajingan", "pukimak", "fuck", "nigger", "nigga",
        "faggot", "asshole", "bitch", "lonte", "bokep",
    )

    private fun rude(n: String): Boolean {
        if (words(n).any { it in RUDE_WORDS || squeezeRuns(it) in RUDE_WORDS }) return true
        val joined = plain(n).filter { it.isLetter() }
        val squeezed = squeezeAll(joined)
        return RUDE_ANYWHERE.any { it in joined || squeezeAll(it) in squeezed }
    }
}
