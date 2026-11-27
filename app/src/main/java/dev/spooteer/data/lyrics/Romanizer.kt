package dev.spooteer.data.lyrics

/**
 * Romanized lyrics, shown under each original line:
 *  - Korean (Hangul)  -> Revised Romanization, built in (exact, instant, offline).
 *  - Japanese         -> Hepburn romaji. Kana built in; kanji readings from the
 *                        offline Kuromoji dictionary (most common reading per word).
 *  - Chinese (Hanzi)  -> Hanyu Pinyin with tones, from Android's own ICU data (Android 10+).
 *
 * A song counts as Japanese when any line has kana, so its kanji-only lines are read as
 * Japanese (not as Chinese).
 */
class Romanizer(
    /** Japanese words -> (surface, katakana reading, part of speech); null = dictionary unavailable. */
    private val japanese: (() -> JapaneseTokenizer?)?,
    /** Han characters -> pinyin; null on Android 9 and older. */
    private val pinyin: ((String) -> String)?,
) {
    /** One entry per line: the romanized line, or null when the line needs none. */
    fun romanize(lines: List<String>): List<String?> {
        val isJapanese = lines.any { Script.hasKana(it) }
        val tokenizer by lazy { japanese?.invoke() }
        return lines.map { line ->
            val out = when {
                line.isBlank() -> null
                Script.hasHangul(line) -> Hangul.romanize(line)
                isJapanese && (Script.hasKana(line) || Script.hasHan(line)) ->
                    tokenizer?.let { Japanese.romanize(line, it) } ?: Japanese.romanizeKanaOnly(line)
                // Lines written in zhuyin (ㄅㄆㄇ) are already a phonetic spelling.
                Script.hasHan(line) && line.none { it in '㄀'..'ㄯ' } -> pinyin?.invoke(line)?.let(::tidy)
                else -> null
            }
            out?.takeIf { it.isNotBlank() && it != line }
        }
    }

    private fun tidy(s: String) = s.replace(Regex("\\s+"), " ").replace(" ,", ",").trim()

    /** A word from the Japanese dictionary. */
    data class Word(val surface: String, val reading: String?, val pos1: String, val pos2: String)

    fun interface JapaneseTokenizer {
        fun tokenize(text: String): List<Word>
    }
}

object Script {
    fun hasHangul(s: String) = s.any { it in '가'..'힣' || it in 'ᄀ'..'ᇿ' || it in '㄰'..'㆏' }
    fun hasKana(s: String) = s.any { it in 'ぁ'..'ゖ' || it in 'ァ'..'ヺ' }
    fun hasHan(s: String) = s.any { it in '一'..'鿿' || it in '㐀'..'䶿' }
}

/** Korean Revised Romanization, syllable by syllable, with the most common sound changes. */
object Hangul {
    private val INITIAL = arrayOf("g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h")
    private val MEDIAL = arrayOf("a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i")
    /** Final consonant at the end of a word / before another consonant. */
    private val FINAL = arrayOf("", "k", "k", "k", "n", "n", "n", "t", "l", "k", "m", "l", "l", "l", "p", "l", "m", "p", "p", "t", "t", "ng", "t", "t", "k", "t", "p", "t")
    /** Final consonant carried over to a following vowel (연음): (stays, moves). */
    private val LIAISON = arrayOf(
        "" to "", "" to "g", "" to "kk", "k" to "s", "" to "n", "n" to "j", "n" to "", "" to "d", "" to "r",
        "l" to "g", "l" to "m", "l" to "b", "l" to "s", "l" to "t", "l" to "p", "l" to "", "" to "m", "" to "b",
        "p" to "s", "" to "s", "" to "ss", "ng" to "", "" to "j", "" to "ch", "" to "k", "" to "t", "" to "p", "" to "",
    )

    private fun isSyllable(c: Char?) = c != null && c in '가'..'힣'

    fun romanize(text: String): String {
        val sb = StringBuilder()
        // Sound moved from the previous syllable's final into this syllable's initial (연음).
        var carry: String? = null
        for (i in text.indices) {
            val ch = text[i]
            if (!isSyllable(ch)) { carry = null; sb.append(ch); continue }
            val code = ch - '가'
            val ini = code / 588
            val med = (code % 588) / 28
            val fin = code % 28
            val nextIni = text.getOrNull(i + 1)?.takeIf(::isSyllable)?.let { (it - '가') / 588 }
            sb.append(carry ?: INITIAL[ini]).append(MEDIAL[med])
            carry = null
            if (fin == 0) continue
            when {
                // Next syllable starts with a silent ㅇ: the final is pronounced there (음악 eumak, 좋아 joa).
                nextIni == 11 -> { val (stay, move) = LIAISON[fin]; sb.append(stay); carry = move }
                // ㄹ + ㄹ -> ll (빨리 ppalli).
                fin == 8 && nextIni == 5 -> { sb.append("l"); carry = "l" }
                else -> sb.append(FINAL[fin])
            }
        }
        return sb.toString()
    }
}

/** Japanese -> Hepburn romaji. */
object Japanese {
    private val BASE = mapOf(
        'ア' to "a", 'イ' to "i", 'ウ' to "u", 'エ' to "e", 'オ' to "o",
        'カ' to "ka", 'キ' to "ki", 'ク' to "ku", 'ケ' to "ke", 'コ' to "ko",
        'ガ' to "ga", 'ギ' to "gi", 'グ' to "gu", 'ゲ' to "ge", 'ゴ' to "go",
        'サ' to "sa", 'シ' to "shi", 'ス' to "su", 'セ' to "se", 'ソ' to "so",
        'ザ' to "za", 'ジ' to "ji", 'ズ' to "zu", 'ゼ' to "ze", 'ゾ' to "zo",
        'タ' to "ta", 'チ' to "chi", 'ツ' to "tsu", 'テ' to "te", 'ト' to "to",
        'ダ' to "da", 'ヂ' to "ji", 'ヅ' to "zu", 'デ' to "de", 'ド' to "do",
        'ナ' to "na", 'ニ' to "ni", 'ヌ' to "nu", 'ネ' to "ne", 'ノ' to "no",
        'ハ' to "ha", 'ヒ' to "hi", 'フ' to "fu", 'ヘ' to "he", 'ホ' to "ho",
        'バ' to "ba", 'ビ' to "bi", 'ブ' to "bu", 'ベ' to "be", 'ボ' to "bo",
        'パ' to "pa", 'ピ' to "pi", 'プ' to "pu", 'ペ' to "pe", 'ポ' to "po",
        'マ' to "ma", 'ミ' to "mi", 'ム' to "mu", 'メ' to "me", 'モ' to "mo",
        'ヤ' to "ya", 'ユ' to "yu", 'ヨ' to "yo",
        'ラ' to "ra", 'リ' to "ri", 'ル' to "ru", 'レ' to "re", 'ロ' to "ro",
        'ワ' to "wa", 'ヰ' to "i", 'ヱ' to "e", 'ヲ' to "o", 'ン' to "n", 'ヴ' to "vu",
        'ァ' to "a", 'ィ' to "i", 'ゥ' to "u", 'ェ' to "e", 'ォ' to "o",
        'ヵ' to "ka", 'ヶ' to "ke", 'ヮ' to "wa",
    )
    private val SMALL_Y = mapOf('ャ' to "a", 'ュ' to "u", 'ョ' to "o")
    private val SMALL_V = mapOf('ァ' to "a", 'ィ' to "i", 'ゥ' to "u", 'ェ' to "e", 'ォ' to "o")
    private val PUNCT = mapOf('、' to ",", '。' to ".", '「' to "\"", '」' to "\"", '！' to "!", '？' to "?", '　' to " ", '・' to " ", '〜' to "~", '…' to "…")

    private fun toKatakana(s: String) = buildString {
        for (c in s) append(if (c in 'ぁ'..'ゖ') c + 0x60 else c)
    }

    /** Kana (hiragana or katakana) -> romaji; anything else is kept. */
    fun kana(text: String): String {
        val s = toKatakana(text)
        val out = StringBuilder()
        var double = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == 'ッ') { double = true; i++; continue }
            if (c == 'ー') { out.lastOrNull { it in "aeiou" }?.let(out::append); i++; continue }
            var syl = BASE[c]
            if (syl == null) { out.append(PUNCT[c] ?: c.toString()); double = false; i++; continue }
            val n = s.getOrNull(i + 1)
            if (n != null && SMALL_Y[n] != null && syl.endsWith("i") && syl.length > 1) {
                val v = SMALL_Y.getValue(n)
                syl = if (syl == "shi" || syl == "chi" || syl == "ji") syl.dropLast(1) + v else syl.dropLast(1) + "y" + v
                i++
            } else if (n != null && SMALL_V[n] != null && c !in "ァィゥェォ") {
                val v = SMALL_V.getValue(n)
                syl = when (syl) {
                    "u" -> "w$v"
                    "fu" -> "f$v"
                    "tsu" -> "ts$v"
                    "vu" -> "v$v"
                    else -> syl.dropLast(1) + v
                }
                i++
            }
            if (double) {
                out.append(if (syl.startsWith("ch")) "t" else syl.take(1))
                double = false
            }
            out.append(syl)
            i++
        }
        return out.toString()
    }

    /** Without a dictionary: kana becomes romaji, kanji stay as written. */
    fun romanizeKanaOnly(line: String): String = kana(line)

    private val OPENING = setOf('「', '『', '（', '(', '【', '“')
    private val VERBISH = setOf("動詞", "形容詞", "助動詞")
    private val CONNECTIVE = setOf("て", "で", "ば", "ちゃ", "じゃ", "ても", "でも", "たり", "だり")

    /**
     * Word by word with readings from the dictionary: particles は/へ/を read wa/e/o, and
     * verb endings stay on their verb (食べ+まし+た -> tabemashita, よかっ+た -> yokatta).
     */
    fun romanize(line: String, tokenizer: Romanizer.JapaneseTokenizer): String {
        val out = StringBuilder()
        val word = StringBuilder() // katakana of the current word, endings included (so っ doubles correctly)
        var noSpace = false        // right after an opening quote
        var prev: Romanizer.Word? = null

        fun put(text: String) {
            if (out.isNotEmpty() && out.last() != ' ' && !noSpace) out.append(' ')
            out.append(text)
            noSpace = false
        }
        fun flush() {
            if (word.isNotEmpty()) { put(kana(word.toString())); word.clear() }
        }

        for (w in tokenizer.tokenize(line)) {
            val p = prev
            prev = w
            val ch = w.surface.singleOrNull()
            when {
                w.pos1 == "記号" || (ch != null && PUNCT[ch] != null) -> {
                    flush()
                    val mark = PUNCT[ch] ?: w.surface
                    when {
                        ch == '　' || ch == ' ' || mark.isBlank() -> if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
                        ch in OPENING -> { put("“"); noSpace = true }
                        ch == '」' || ch == '』' -> out.append("”")
                        else -> out.append(mark) // 、。！？ stick to the word before
                    }
                    continue
                }
                w.pos1 == "助詞" && w.surface in setOf("は", "へ", "を") -> {
                    flush(); put(mapOf("は" to "wa", "へ" to "e", "を" to "o").getValue(w.surface)); continue
                }
            }
            // Kana-only words: read as written (keeps lyric spellings like ゆく); kanji: dictionary reading.
            val reading = if (!Script.hasHan(w.surface)) toKatakana(w.surface) else w.reading?.takeIf { it != "*" }
            if (reading == null || !reading.any { BASE.containsKey(it) || it == 'ッ' || it == 'ー' }) {
                // Unknown kanji or Latin text: keep as written.
                flush(); put(w.surface); continue
            }
            // "desu / deshou / da(tta)" stay separate words: yokatta deshou, dake datta.
            val copula = w.surface.startsWith("で") || w.surface.startsWith("だ")
            val attach = word.isNotEmpty() && p != null && (
                (w.pos1 == "助動詞" && p.pos1 in VERBISH && !copula) ||
                    (w.pos1 == "助詞" && w.pos2 == "接続助詞" && w.surface in CONNECTIVE) ||
                    // Spoken contractions: 隠して+た -> kakushiteta, 消えちゃう -> kiechau.
                    (w.pos1 == "動詞" && w.pos2 == "非自立" && listOf("て", "で", "ちゃ", "じゃ").any { w.surface.startsWith(it) }) ||
                    // Counters: 何+度 -> nando, 三+人 -> sannin.
                    (w.pos2 == "接尾" && (p.pos2 == "数" || p.surface == "何"))
                )
            if (!attach) flush()
            word.append(reading)
        }
        flush()
        return out.toString().replace(Regex("\\s+"), " ").trim()
    }
}
