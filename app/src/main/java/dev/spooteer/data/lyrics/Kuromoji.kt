package dev.spooteer.data.lyrics

import com.atilika.kuromoji.ipadic.Tokenizer

/**
 * The offline Japanese dictionary (Kuromoji, IPADIC). Loaded on first use only
 * (a Japanese song with lyrics), on a background thread; then kept for the session.
 */
object KuromojiJapanese {
    /**
     * Words common in lyrics that the dictionary splits or reads the textbook way
     * (二人 -> "ni nin" instead of "futari"). Format: surface,segmentation,reading,type.
     */
    private val LYRIC_WORDS = """
        二人,二人,フタリ,カスタム名詞
        一人,一人,ヒトリ,カスタム名詞
        一人きり,一人きり,ヒトリキリ,カスタム名詞
        独り,独り,ヒトリ,カスタム名詞
        二人きり,二人きり,フタリキリ,カスタム名詞
        今日,今日,キョウ,カスタム名詞
        明日,明日,アシタ,カスタム名詞
        昨日,昨日,キノウ,カスタム名詞
        大人,大人,オトナ,カスタム名詞
        何処,何処,ドコ,カスタム名詞
        昏い,昏い,クライ,カスタム名詞
    """.trimIndent()

    @Volatile private var tokenizer: Tokenizer? = null

    fun get(): Romanizer.JapaneseTokenizer? = runCatching {
        val t = tokenizer ?: synchronized(this) {
            tokenizer ?: run {
                val built: Tokenizer = Tokenizer.Builder().userDictionary(LYRIC_WORDS.byteInputStream()).build()
                built.also { tokenizer = it }
            }
        }
        Romanizer.JapaneseTokenizer { text ->
            t.tokenize(text).map { Romanizer.Word(it.surface, it.reading, it.partOfSpeechLevel1, it.partOfSpeechLevel2) }
        }
    }.getOrNull()
}
