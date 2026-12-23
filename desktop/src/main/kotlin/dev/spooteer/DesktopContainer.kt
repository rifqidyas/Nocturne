package dev.spooteer

import android.content.Context
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.local.PlainStore
import dev.spooteer.data.local.SecureStore
import dev.spooteer.data.lyrics.LrcLibProvider
import dev.spooteer.data.model.Track
import dev.spooteer.data.source.MetadataProvider
import dev.spooteer.data.youtube.NewPipeDownloader
import dev.spooteer.data.youtube.YouTubeAudioProvider
import dev.spooteer.data.youtube.YouTubeMusicMetadataProvider
import dev.spooteer.download.DownloadCenter
import dev.spooteer.playback.AudioFiles
import dev.spooteer.playback.StreamResolver
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/** App version and update source (the Android build gets these from Gradle). */
object BuildConfig {
    const val VERSION_NAME = DesktopVersion.NAME
    const val UPDATE_REPO = "rifqidyas/Nocturne"
    const val FIREBASE_API_KEY = DesktopVersion.APIKEY
    const val FIREBASE_DATABASE_URL = DesktopVersion.DATABASEURL
    const val FIREBASE_GOOGLE_WEB_CLIENT_ID = DesktopVersion.GOOGLEWEBCLIENTID
    const val FIREBASE_GOOGLE_DESKTOP_CLIENT_ID = DesktopVersion.GOOGLEDESKTOPCLIENTID
    const val FIREBASE_GOOGLE_DESKTOP_CLIENT_SECRET = DesktopVersion.GOOGLEDESKTOPCLIENTSECRET
}

/** The one container of the running app (Android: the Application object). */
object DesktopApp {
    lateinit var container: AppContainer
}

val Context.container: AppContainer get() = DesktopApp.container

/**
 * Windows version of the Android AppContainer: same names, so the shared screens and
 * data classes work unchanged. Playback and downloads are Windows-specific.
 */
class AppContainer(private val context: Context) {
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor(dev.spooteer.data.log.LogRequests)
            .build()
    }

    /** Updates from GitHub Releases (the Windows installer asset). */
    val updater by lazy {
        dev.spooteer.data.update.AppUpdater(context, http, BuildConfig.VERSION_NAME, BuildConfig.UPDATE_REPO)
    }

    val store by lazy {
        LocalStore(context).also { it.upgradeMatchRules(dev.spooteer.data.match.TrackMatcher.RULES_VERSION) }
    }
    val secure by lazy { SecureStore(context) }

    /** One instance: on Windows each one keeps its own copy of the file. */
    val plain by lazy { dev.spooteer.data.local.PlainStore(context) }

    /** Nocturne account (Firebase): playlists and liked songs synced with the phone. */
    val account by lazy { dev.spooteer.data.account.NocturneAccount(http, secure, plain) }
    val sync by lazy {
        dev.spooteer.data.account.LibrarySync(
            context.filesDir, store, account, dev.spooteer.data.account.AccountDatabase(http, account), plain,
            dev.spooteer.data.account.DeviceInfo(
                "Windows", System.getenv("COMPUTERNAME")?.takeIf { it.isNotBlank() } ?: "Windows", BuildConfig.VERSION_NAME,
            ),
        )
    }

    /** "Hubungkan HP": the phone sees and controls this laptop, and hands music over (QR pairing). */
    val link by lazy {
        val name = System.getenv("COMPUTERNAME")?.takeIf { it.isNotBlank() } ?: "Windows"
        dev.spooteer.data.connect.DeviceLink(
            secure, isWindows = true, deviceName = name,
            volumeOf = { it.volume }, setVolume = { p, v -> p.setVolume(v) },
        )
    }

    /** "Dengar bersama": same song, same moment, with friends on phones and laptops (join with a code). */
    val together by lazy { dev.spooteer.data.together.ListenTogether(http, beforeStart = { link.select(null) }) { videoIdOf(it) } }

    val legacyYouTubeMusic: YouTubeMusicMetadataProvider by lazy {
        initNewPipe()
        YouTubeMusicMetadataProvider()
    }

    val youtubeMusic: dev.spooteer.data.ytmusic.YtMusicProvider by lazy {
        val locale = Locale.getDefault()
        dev.spooteer.data.ytmusic.YtMusicProvider(
            dev.spooteer.data.ytmusic.InnerTube(http, dev.spooteer.i18n.Lang.youtubeCode, locale.country.ifBlank { "ID" }),
            legacyYouTubeMusic,
            diskCacheDir = File(context.cacheDir, "home").apply { mkdirs() },
        )
    }

    val recommender by lazy {
        dev.spooteer.data.ytmusic.Recommender(
            youtubeMusic, { store.state.value },
            // A Spotify song this device never played (it came with your account) is looked up once.
            videoId = { t -> videoIdOf(t) ?: runCatching { trackMatcher.match(t) }.getOrNull() },
            File(context.cacheDir, "home/for_you.json"),
        )
    }

    /** A PC with little memory or few cores: lite mode on by default there. */
    val lowEndDevice: Boolean by lazy {
        Runtime.getRuntime().availableProcessors() <= 2 || Runtime.getRuntime().maxMemory() < 400L * 1024 * 1024
    }

    fun isLiteMode(s: dev.spooteer.data.local.AppSettings = store.state.value.settings): Boolean = s.liteMode ?: lowEndDevice

    fun applyLanguage(setting: String) {
        dev.spooteer.i18n.Lang.apply(setting)
        youtubeMusic.setLanguage(dev.spooteer.i18n.Lang.youtubeCode)
    }

    val spotifyLinkImporter by lazy { dev.spooteer.data.spotify.SpotifyLinkImporter(http, store) }

    fun videoIdOf(track: Track): String? =
        if (track.isYouTube) track.sourceId else store.state.value.matches[track.id]

    val trackMatcher by lazy {
        dev.spooteer.data.match.TrackMatcher(
            search = { q, filter -> youtubeMusic.searchPage(q, filter, null).results.let { it.tracks + it.videos } },
            store = store,
            lookup = { id -> youtubeMusic.askSongInfo(id) },
        )
    }

    val genreArt by lazy { dev.spooteer.data.ytmusic.GenreArt(youtubeMusic, File(context.cacheDir, "genre_art.json")) }

    val pendingSearch = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val matchPicker = kotlinx.coroutines.flow.MutableStateFlow<Track?>(null)
    val playlistPicker = kotlinx.coroutines.flow.MutableStateFlow<List<Track>?>(null)

    val audio by lazy {
        initNewPipe()
        YouTubeAudioProvider(
            cachedMatch = { id -> store.verifiedMatch(id) },
            matchTrack = { t -> trackMatcher.match(t) },
        )
    }
    val lyrics by lazy { LrcLibProvider(http) }

    /** Korean / Japanese / Chinese lyrics in Latin letters (offline; pinyin from ICU4J). */
    private val romanizer by lazy {
        val han by lazy { com.ibm.icu.text.Transliterator.getInstance("Han-Latin") }
        dev.spooteer.data.lyrics.Romanizer(
            japanese = { dev.spooteer.data.lyrics.KuromojiJapanese.get() },
            pinyin = { s: String -> han.transliterate(s) },
        )
    }
    private val romanizedCache = object : LinkedHashMap<String, List<String?>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String?>>?) = size > 24
    }

    suspend fun romanizedLyrics(trackId: String, lines: List<String>): List<String?> =
        synchronized(romanizedCache) { romanizedCache[trackId] } ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { romanizer.romanize(lines) }.getOrDefault(emptyList())
        }.also { synchronized(romanizedCache) { romanizedCache[trackId] = it } }

    val metadata: MetadataProvider get() = youtubeMusic

    val appScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)

    val trackRegistry = java.util.concurrent.ConcurrentHashMap<String, Track>()
    fun findTrack(id: String): Track? = trackRegistry[id] ?: store.findTrack(id)

    val resolver by lazy { StreamResolver(this) }

    /** Song audio files: downloads (kept) and the streaming cache (size-limited). */
    val audioFiles by lazy {
        AudioFiles(
            this,
            offlineDir = File(context.filesDir, "offline_audio"),
            streamDir = File(context.cacheDir, "stream_audio"),
        )
    }

    val downloads by lazy { DownloadCenter(this) }

    fun clearStreamCache() = audioFiles.clearStreamCache()

    @Volatile private var newPipeReady = false
    @Synchronized private fun initNewPipe() {
        if (newPipeReady) return
        val locale = Locale.getDefault()
        NewPipe.init(
            NewPipeDownloader(http),
            Localization(youtubeLanguage(locale), locale.country.ifBlank { null }),
            ContentCountry(locale.country.ifBlank { "ID" }),
        )
        newPipeReady = true
    }

    companion object {
        fun youtubeLanguage(locale: Locale): String = when (val l = locale.language) {
            "in" -> "id"
            "iw" -> "he"
            "ji" -> "yi"
            "" -> "en"
            else -> l
        }

        /** Same keys as on Android: a Spotify song's key names the YouTube video it plays. */
        fun cacheKey(trackId: String, highQuality: Boolean, videoId: String? = null): String {
            val q = if (highQuality) "hq" else "std"
            if (trackId.startsWith(Track.YT)) return "$trackId#$q"
            val v = videoId ?: "pending-${System.nanoTime()}"
            return "$trackId@$v#$q"
        }

        fun isLegacySpotifyKey(key: String) = !key.startsWith(Track.YT) && '@' !in key

        fun videoOfKey(key: String): String? =
            key.substringAfter('@', "").substringBefore('#').takeIf { it.isNotEmpty() && !it.startsWith("pending-") }
    }
}
