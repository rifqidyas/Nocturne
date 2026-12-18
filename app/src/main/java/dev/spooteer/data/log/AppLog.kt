package dev.spooteer.data.log

import dev.spooteer.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class LogLevel { INFO, WARN, ERROR }

enum class LogArea { APP, PLAYBACK, DOWNLOAD, ACCOUNT, LINK, IMPORT, RECOGNIZE, UPDATE, NETWORK }

/** One line of the log. The same thing again soon after counts up [times] instead of filling the log. */
@Serializable
data class LogEntry(
    val id: Long,
    val at: Long,
    val level: LogLevel,
    val area: LogArea,
    val text: String,
    val detail: String? = null,
    val times: Int = 1,
    val last: Long = at,
) {
    val isProblem: Boolean get() = level != LogLevel.INFO
}

/**
 * "Log aktivitas": what Nocturne did and what went wrong, kept on this device only (a week, at most
 * two files of [MAX_FILE]). It leaves the device only when the user shares it. Everything goes
 * through [LogPrivacy] before it is kept.
 */
class LogBook(private val dir: File, private val now: () -> Long = System::currentTimeMillis) {
    private val file = File(dir, "log.jsonl")
    private val old = File(dir, "log.old.jsonl")
    private val lock = Any()
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    /** Oldest first. */
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    // Files are read and written on one thread of their own: logging never holds up the app.
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "Nocturne-log").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }

    init {
        io.execute {
            runCatching {
                val since = now() - KEEP_MS
                val saved = LinkedHashMap<Long, LogEntry>()
                for (f in listOf(old, file)) if (f.exists()) f.forEachLine { line ->
                    // (A half-written last line, after a crash, is left out.)
                    runCatching { json.decodeFromString<LogEntry>(line) }.getOrNull()?.let { if (it.last >= since) saved[it.id] = it }
                }
                // The next entry must not be glued to a half-written line.
                if (file.length() > 0 && java.io.RandomAccessFile(file, "r").use { it.seek(it.length() - 1); it.read() } != '\n'.code) file.appendText("\n")
                synchronized(lock) { _entries.value = (saved.values + _entries.value).takeLast(MAX_ENTRIES) }
            }
        }
    }

    fun add(level: LogLevel, area: LogArea, text: String, detail: String? = null, at: Long = now()) {
        val line = put(level, area, text, detail, at)
        runCatching { io.execute { write(line) } }
    }

    /** The app is about to close: written before this returns. */
    fun addNow(level: LogLevel, area: LogArea, text: String, detail: String?) {
        val line = put(level, area, text, detail, now())
        runCatching { io.submit { write(line) }.get(2, TimeUnit.SECONDS) }
    }

    private fun put(level: LogLevel, area: LogArea, text: String, detail: String?, at: Long): LogEntry {
        val t = LogPrivacy.clean(text, MAX_TEXT); val d = detail?.let { LogPrivacy.clean(it, MAX_DETAIL) }?.ifBlank { null }
        return synchronized(lock) {
            val list = _entries.value
            val same = list.takeLast(SAME_WITHIN).lastOrNull { it.level == level && it.area == area && it.text == t && it.detail == d && at - it.last in 0 until SAME_MS }
            if (same != null) {
                val again = same.copy(times = same.times + 1, last = at)
                _entries.value = list.map { if (it.id == same.id) again else it }
                again
            } else {
                val e = LogEntry(maxOf(at * 1000 + kotlin.random.Random.nextInt(1000), (list.maxOfOrNull { it.id } ?: 0) + 1), at, level, area, t, d)
                _entries.value = (list + e).takeLast(MAX_ENTRIES)
                e
            }
        }
    }

    private fun write(e: LogEntry) {
        runCatching {
            dir.mkdirs()
            if (file.length() > MAX_FILE) { old.delete(); file.renameTo(old) }
            file.appendText(json.encodeToString(LogEntry.serializer(), e) + "\n")
        }
    }

    fun clear() {
        synchronized(lock) { _entries.value = emptyList() }
        runCatching { io.execute { file.delete(); old.delete() } }
    }

    /** Waits until everything so far is read and written (tests). */
    fun flush() { io.submit {}.get(10, TimeUnit.SECONDS) }

    /** The log as a text file to share. [about]: app version and device. */
    fun asText(about: String): String = buildString {
        append("Nocturne log\n").append(LogPrivacy.clean(about)).append("\n\n")
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        for (e in entries.value) {
            append(time.format(Date(e.at))).append("  ").append(e.level.name.padEnd(5)).append(' ').append(e.area.name.padEnd(9)).append(' ').append(e.text)
            if (e.times > 1) append("  (${e.times}x, ").append(time.format(Date(e.last))).append(')')
            append('\n')
            e.detail?.lines()?.forEach { append("    ").append(it).append('\n') }
        }
    }

    companion object {
        const val KEEP_MS = 7 * 24 * 60 * 60_000L
        const val MAX_ENTRIES = 1000
        const val MAX_FILE = 256 * 1024L
        private const val MAX_TEXT = 300
        private const val MAX_DETAIL = 2500
        private const val SAME_WITHIN = 20
        private const val SAME_MS = 10 * 60_000L
        private val json = Json { ignoreUnknownKeys = true }
    }
}

/** What never belongs in a log that may be shared: addresses, keys, accounts, the name in a Windows folder. */
object LogPrivacy {
    private val rules = listOf(
        // Only the site: paths and queries carry keys, account ids and what was searched for.
        Regex("""(?i)\b(https?|wss?)://(?:[^\s/@"']*@)?([^\s/?#"'<>()]+)[^\s"'<>()]*""") to "$1://$2/…",
        Regex("""(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]++@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+""") to "[email]",
        Regex("""(?i)\b(authorization|cookie|set-cookie)\b["']?\s*[:=][^\n]*""") to "$1: […]",
        Regex("""(?i)\bbearer\s+\S+""") to "Bearer […]",
        Regex("""(?i)((?<![\w-])[\w-]*(?:token|password|passwd|secret|sapisid|api_?key)|\bkey|\bauth|\bsid)(["']?\s*[:=]\s*["']?)[^\s"',;&)}]+""") to "$1$2[…]",
        Regex("""(?i)([a-z]:\\+users\\+)[^\\/:*?"<>|\r\n]+""") to "$1…",
        // IPv6 (four groups or more, or with "::"), then IPv4.
        Regex("""(?i)(?<![\w:])(?:(?:[0-9a-f]{1,4}:){3,}[0-9a-f:]*|[0-9a-f]{1,4}(?::[0-9a-f]{1,4})*::[0-9a-f:]*)(?:%\w+)?""") to "[ip]",
        Regex("""(?<![\w.])\d{1,3}(?:\.\d{1,3}){3}(?![\w.])""") to "[ip]",
        // Long random-looking words: tokens, account ids.
        Regex("""(?<![\w-])(?=[A-Za-z_-]*\d)[A-Za-z0-9_-]{28,}(?:\.[A-Za-z0-9_-]+)*""") to "[…]",
    )

    /** At most [max] characters. Cut before cleaning too (a server may answer with a whole page), but never inside a word: half a key isn't recognized. */
    fun clean(s: String, max: Int): String {
        val part = if (s.length <= max * 2) s else s.take(max * 2).let { p -> p.indexOfLast { it.isWhitespace() }.let { if (it > 0) p.take(it) else p } }
        return clean(part).take(max)
    }

    fun clean(s: String): String = rules.fold(s) { text, (find, with) -> find.replace(text, with) }
}

/** Where the whole app writes its log. Does nothing until [open] (tests don't write one). */
object AppLog {
    @Volatile var book: LogBook? = null
        private set

    fun open(dir: File) { if (book == null) book = LogBook(dir) }

    fun info(area: LogArea, text: String, detail: String? = null) { book?.add(LogLevel.INFO, area, text, detail) }
    fun warn(area: LogArea, text: String, e: Throwable? = null) = problem(LogLevel.WARN, area, text, e)
    fun error(area: LogArea, text: String, e: Throwable? = null) = problem(LogLevel.ERROR, area, text, e)

    private fun problem(level: LogLevel, area: LogArea, text: String, e: Throwable?) {
        if (e is CancellationException) return // stopped on purpose
        book?.add(level, area, text, e?.let { causes(it) })
    }

    /** Nocturne closing because of an error is written down before the system's own handling. */
    fun catchCrashes(text: () -> String) {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { book?.addNow(LogLevel.ERROR, LogArea.APP, text(), causes(e) + "\n" + places(e)) }
            if (before != null) before.uncaughtException(thread, e) else e.printStackTrace()
        }
    }

    /** "IOException: …" and what caused it, one per line. */
    fun causes(e: Throwable): String = generateSequence(e) { it.cause.takeIf { c -> c !== it } }.take(5)
        .map { it.javaClass.name.substringAfterLast('.') + (it.message?.let { m -> ": $m" } ?: "") }.distinct().joinToString("\n")

    /** Where the innermost error happened. */
    private fun places(e: Throwable): String {
        val inner = generateSequence(e) { it.cause.takeIf { c -> c !== it } }.take(20).last()
        return inner.stackTrace.take(14).joinToString("\n") { "at $it" }
    }
}

/** A song in the log: "Title, Artist". */
val dev.spooteer.data.model.Track.logName: String get() = (listOf(title) + artists.take(2)).filter { it.isNotBlank() }.joinToString(", ").ifBlank { id }

/** Requests that failed: which site and why, never the address itself. */
object LogRequests : okhttp3.Interceptor {
    override fun intercept(chain: okhttp3.Interceptor.Chain): okhttp3.Response {
        val host = site(chain.request().url.host)
        val r = try {
            chain.proceed(chain.request())
        } catch (e: java.io.IOException) {
            // Stopped by Nocturne itself (another song, a closed screen) isn't a problem; a time limit is.
            if (!chain.call().isCanceled() || e is java.io.InterruptedIOException && e.message == "timeout") AppLog.warn(LogArea.NETWORK, tr("Tidak bisa terhubung ke ", "Couldn't connect to ") + host, e)
            throw e
        }
        // (LRCLib answers 404 for every song without lyrics.)
        if (r.code >= 400 && !(r.code == 404 && host == "lrclib.net")) AppLog.warn(LogArea.NETWORK, tr("$host menjawab dengan error ${r.code}", "$host answered with error ${r.code}"))
        return r
    }

    /** YouTube's audio servers have thousands of names; a home network address stays private. */
    fun site(host: String): String = if (host.endsWith(".googlevideo.com")) "googlevideo.com" else host
}
