package dev.spooteer

import com.ibm.icu.text.Transliterator
import dev.spooteer.data.lyrics.Hangul
import dev.spooteer.data.lyrics.Japanese
import dev.spooteer.data.lyrics.KuromojiJapanese
import dev.spooteer.data.lyrics.Romanizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class RomanizerTest {
    private val pinyin: (String) -> String = Transliterator.getInstance("Han-Latin")::transliterate
    private val romanizer = Romanizer(japanese = { KuromojiJapanese.get() }, pinyin = pinyin)

    @Test fun korean() {
        assertEquals("annyeonghaseyo", Hangul.romanize("안녕하세요"))
        assertEquals("saranghae", Hangul.romanize("사랑해"))
        assertEquals("eumak", Hangul.romanize("음악"))       // final moves to the vowel
        assertEquals("joa", Hangul.romanize("좋아"))          // ㅎ is silent before a vowel
        assertEquals("ppalli", Hangul.romanize("빨리"))       // ㄹ+ㄹ
        assertEquals("haneul", Hangul.romanize("하늘"))
        assertEquals("oneul nal", Hangul.romanize("오늘 날"))
    }

    @Test fun kana() {
        assertEquals("arigatou", Japanese.kana("ありがとう"))
        assertEquals("kyou", Japanese.kana("きょう"))
        assertEquals("chotto", Japanese.kana("ちょっと"))
        assertEquals("matcha", Japanese.kana("まっちゃ"))
        assertEquals("raamen", Japanese.kana("ラーメン"))
        assertEquals("faito", Japanese.kana("ファイト"))
        assertEquals("shashin", Japanese.kana("しゃしん"))
    }

    @Test fun japaneseWithDictionary() {
        val lines = romanizer.romanize(listOf("君の名は", "夢ならばどれほどよかったでしょう", "Hello"))
        assertEquals("kimi no na wa", lines[0])
        assertEquals("yume naraba dorehodo yokatta deshou", lines[1])
        assertNull(lines[2]) // nothing to romanize
    }

    @Test fun japaneseDetails() {
        val r = romanizer.romanize(listOf("二人だけの空が広がる夜に", "「さよなら」だけだった", "その一言で全てが分かった", "鳴る世界で何度だってさ"))
        assertEquals("futari dake no sora ga hirogaru yoru ni", r[0])
        assertEquals("“sayonara” dake datta", r[1])
        assertEquals("sono hitokoto de subete ga wakatta", r[2]) // small っ across word parts
        assertEquals("naru sekai de nando datte sa", r[3])
        val s = romanizer.romanize(listOf("言えずに隠してた昏い過去も", "フェンス越しに重なっていた"))
        assertEquals("iezu ni kakushiteta kurai kako mo", s[0])
        assertEquals("fensu goshi ni kasanatte ita", s[1])
    }

    @Test fun chinese() {
        val out = romanizer.romanize(listOf("故事的小黄花"))[0]!!
        assertEquals("gù shì de xiǎo huáng huā", out)
    }

    /** Prints real songs (LRCLib) romanized, to judge accuracy by eye. Skipped if absent. */
    @Test fun realLyricsPrinted() {
        val dir = File(YtmParserRecordedTest.DEFAULT_DIR).parentFile!!.resolve("lyrics")
        assumeTrue(dir.isDirectory)
        dir.listFiles()!!.sortedBy { it.name }.forEach { f ->
            val lines = f.readLines().filter { it.isNotBlank() }.take(12)
            val start = System.nanoTime()
            val out = romanizer.romanize(lines)
            println("==== ${f.name} (${(System.nanoTime() - start) / 1_000_000} ms)")
            lines.zip(out).forEach { (o, r) -> println("  $o\n    $r") }
        }
    }
}
