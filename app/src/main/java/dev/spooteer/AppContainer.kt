package dev.spooteer

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.local.SecureStore
import dev.spooteer.data.lyrics.LrcLibProvider
import dev.spooteer.data.model.Track
import dev.spooteer.data.source.MetadataProvider
import dev.spooteer.data.youtube.NewPipeDownloader
import dev.spooteer.data.youtube.YouTubeAudioProvider
import dev.spooteer.data.youtube.YouTubeMusicMetadataProvider
import dev.spooteer.download.DownloadCenter
import dev.spooteer.playback.StreamResolver
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Manual dependency container: no DI framework, nothing created until needed. */
@OptIn(UnstableApi::class)
class AppContainer(private val context: Context) {
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor(dev.spooteer.data.log.LogRequests)
            .build()
    }

    /** "Dengar bersama": same song, same moment, on friends' phones (join with a code). */
    val together by lazy {
        dev.spooteer.data.together.ListenTogether(
            http,
            // Its own hold on the player: the session goes on when the app's screen is closed or turned.
            keepPlayer = { dev.spooteer.playback.PlayerController(context.applicationContext).also { it.connect() } },
            dropPlayer = { it.release() },
            beforeStart = { link.select(null) },
        ) { videoIdOf(it) }
    }

    /** "Hubungkan ke Windows": see and control Nocturne on a laptop, and hand the music over. */
    val link by lazy { dev.spooteer.data.connect.DeviceLink(secure, isWindows = false, deviceName = deviceName) }

    /** The phone's name as set in Android settings (else its model). */
    val deviceName: String by lazy {
        runCatching { android.provider.Settings.Global.getString(context.contentResolver, "device_name") }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: android.os.Build.MODEL
    }

    /** In-app updates from GitHub Releases. */
    val updater by lazy {
        dev.spooteer.data.update.AppUpdater(context, http, BuildConfig.VERSION_NAME, BuildConfig.UPDATE_REPO)
    }

    val store by lazy {
        // Matches confirmed under older matching rules are checked again before anything plays.
        LocalStore(context).also { it.upgradeMatchRules(dev.spooteer.data.match.TrackMatcher.RULES_VERSION) }
    }
    val secure by lazy { SecureStore(context) }

    /** One instance: on Windows each one keeps its own copy of the file. */
    val plain by lazy { dev.spooteer.data.local.PlainStore(context) }

    /** Nocturne account (Firebase): playlists and liked songs synced with Windows. */
    val account by lazy { dev.spooteer.data.account.NocturneAccount(http, secure, plain) }
    val sync by lazy {
        dev.spooteer.data.account.LibrarySync(
            context.filesDir, store, account, dev.spooteer.data.account.AccountDatabase(http, account), plain,
            dev.spooteer.data.account.DeviceInfo("Android", deviceName, BuildConfig.VERSION_NAME),
        )
    }

    /** Older NewPipe-based catalog: fallback when InnerTube fails, and for old saved refs. */
    val legacyYouTubeMusic: YouTubeMusicMetadataProvider by lazy {
        initNewPipe()
        YouTubeMusicMetadataProvider()
    }

    /** Catalog via YouTube Music's InnerTube API (the way Echo Music does it). */
    val youtubeMusic: dev.spooteer.data.ytmusic.YtMusicProvider by lazy {
        val locale = Locale.getDefault()
        dev.spooteer.data.ytmusic.YtMusicProvider(
            dev.spooteer.data.ytmusic.InnerTube(http, dev.spooteer.i18n.Lang.youtubeCode, locale.country.ifBlank { "ID" }),
            legacyYouTubeMusic,
            diskCacheDir = File(context.cacheDir, "home").apply { mkdirs() },
        )
    }

    /** Removes a YouTube Music sign-in left by an older version (see [dev.spooteer.data.ytmusic.OldYouTubeSession]). */
    fun endOldYouTubeSession() {
        if (dev.spooteer.data.ytmusic.OldYouTubeSession(http, secure, plain, File(context.cacheDir, "home")).end()) {
            // What its login page left behind; nothing else in Nocturne shows web pages.
            File(context.dataDir, "app_webview").deleteRecursively()
            dev.spooteer.data.log.AppLog.info(dev.spooteer.data.log.LogArea.APP, dev.spooteer.i18n.tr("Login YouTube Music lama dihapus dari HP ini", "The old YouTube Music sign-in was removed from this phone"))
        }
    }

    /** Home's "Untukmu" from your own listening (artists and songs you play most). */
    val recommender by lazy {
        dev.spooteer.data.ytmusic.Recommender(
            youtubeMusic, { store.state.value },
            // A Spotify song this device never played (it came with your account) is looked up once.
            videoId = { t -> videoIdOf(t) ?: runCatching { trackMatcher.match(t) }.getOrNull() },
            File(context.cacheDir, "home/for_you.json"),
        )
    }

    /** Older / low-memory phone: lite mode is on by default there (the user can still switch it). */
    val lowEndDevice: Boolean by lazy {
        val am = context.getSystemService(android.app.ActivityManager::class.java)
        am == null || am.isLowRamDevice || am.memoryClass <= 192 || Runtime.getRuntime().availableProcessors() <= 4
    }

    fun isLiteMode(s: dev.spooteer.data.local.AppSettings = store.state.value.settings): Boolean = s.liteMode ?: lowEndDevice

    /** Nocturne's language (English / Indonesian / phone): texts switch at once, YouTube Music follows. */
    fun applyLanguage(setting: String) {
        dev.spooteer.i18n.Lang.apply(setting)
        youtubeMusic.setLanguage(dev.spooteer.i18n.Lang.youtubeCode)
    }

    /** Spotify playlists by link, from Spotify's public embed page (no login). */
    val spotifyLinkImporter by lazy { dev.spooteer.data.spotify.SpotifyLinkImporter(http, store) }

    /** YouTube video id of a track (Spotify imports: their cached YouTube match). */
    fun videoIdOf(track: Track): String? =
        if (track.isYouTube) track.sourceId else store.state.value.matches[track.id]
    /** Strict Spotify -> YouTube Music matching (same title, artist and length). */
    val trackMatcher by lazy {
        dev.spooteer.data.match.TrackMatcher(
            search = { q, filter -> youtubeMusic.searchPage(q, filter, null).results.let { it.tracks + it.videos } },
            store = store,
            lookup = { id -> youtubeMusic.askSongInfo(id) },
        )
    }

    /** Cover photos for the genre tiles in Search (kept a week). */
    val genreArt by lazy { dev.spooteer.data.ytmusic.GenreArt(youtubeMusic, File(context.cacheDir, "genre_art.json")) }

    /** "Kenali musik": microphone -> fingerprint -> song. */
    val recognizer by lazy { dev.spooteer.data.recognize.Recognizer(http) }

    /** "Kenali musik" for songs in other apps: what [dev.spooteer.identify.IdentifyService] is doing. */
    val identify = kotlinx.coroutines.flow.MutableStateFlow<dev.spooteer.data.recognize.IdentifyState>(dev.spooteer.data.recognize.IdentifyState.Off)

    /** A tab to show, asked for from outside the app's screen (the identify icon or its notification). */
    val pendingTab = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** A query handed to the Search tab from elsewhere (e.g. a recognized song). */
    val pendingSearch = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Song whose audio source the user is choosing ("Pilih sumber audio"); shown as a dialog by the root. */
    val matchPicker = kotlinx.coroutines.flow.MutableStateFlow<Track?>(null)

    /** Songs being added to one of your playlists ("Tambahkan ke playlist"); shown as a dialog by the root. */
    val playlistPicker = kotlinx.coroutines.flow.MutableStateFlow<List<Track>?>(null)

    val audio by lazy {
        initNewPipe()
        YouTubeAudioProvider(
            // Only matches the strict matcher (or you) confirmed; older ones are checked again on play.
            cachedMatch = { id -> store.verifiedMatch(id) },
            matchTrack = { t -> trackMatcher.match(t) },
        )
    }
    val lyrics by lazy { LrcLibProvider(http) }

    /** Korean / Japanese / Chinese lyrics in Latin letters (offline). */
    private val romanizer by lazy {
        dev.spooteer.data.lyrics.Romanizer(
            japanese = { dev.spooteer.data.lyrics.KuromojiJapanese.get() },
            // Android's own ICU data (no extra download); Android 10+.
            pinyin = if (android.os.Build.VERSION.SDK_INT >= 29) {
                val tr by lazy { android.icu.text.Transliterator.getInstance("Han-Latin") }
                ({ s: String -> tr.transliterate(s) })
            } else null,
        )
    }
    private val romanizedCache = android.util.LruCache<String, List<String?>>(24)

    /** One romanized line per lyric line (null = none needed); computed once per song, off the main thread. */
    suspend fun romanizedLyrics(trackId: String, lines: List<String>): List<String?> =
        romanizedCache.get(trackId) ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { romanizer.romanize(lines) }.getOrDefault(emptyList())
        }.also { romanizedCache.put(trackId, it) }

    /** Catalog, Home and search always come from YouTube Music. */
    val metadata: MetadataProvider get() = youtubeMusic

    /** App-wide scope for short UI-triggered jobs that should survive leaving a screen. */
    val appScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)

    /** Tracks the UI handed to the player, so the service can resolve them. */
    val trackRegistry = java.util.concurrent.ConcurrentHashMap<String, Track>()
    fun findTrack(id: String): Track? = trackRegistry[id] ?: store.findTrack(id)

    /** What the player says about the song that isn't playing now (slow internet, can't be played); null while it plays. */
    @Volatile var playbackMessage: String? = null

    val resolver by lazy { StreamResolver(this, context) }

    // ---- Media caches --------------------------------------------------------
    private val databaseProvider by lazy { StandaloneDatabaseProvider(context) }

    /** Offline downloads: app-private storage, never evicted, never visible as files. */
    val downloadCache by lazy {
        SimpleCache(File(context.filesDir, "offline_audio"), NoOpCacheEvictor(), databaseProvider)
    }

    /** Streaming cache: replays and seeks don't hit the network again. */
    private val streamCache by lazy {
        val mb = store.state.value.settings.streamCacheMb.coerceIn(64, 2048)
        SimpleCache(File(context.cacheDir, "stream_audio"), LeastRecentlyUsedCacheEvictor(mb * 1024L * 1024), databaseProvider)
    }

    private val httpDataSource by lazy {
        OkHttpDataSource.Factory(http).setUserAgent(NewPipeDownloader.USER_AGENT)
    }

    /** spooteer://track/<id>  ->  real (expiring) YouTube stream URL, resolved lazily. */
    val resolvingDataSource by lazy {
        ResolvingDataSource.Factory(httpDataSource) { spec -> resolver.resolveDataSpec(spec) }
    }

    /** Downloads: the same, but they leave YouTube alone while it refuses this connection. */
    val downloadDataSource by lazy {
        ResolvingDataSource.Factory(httpDataSource) { spec -> audio.pause.await(); resolver.resolveDataSpec(spec) }
    }

    /** Player reads: downloads first (read-only), then stream cache, then network. */
    val playerDataSourceFactory by lazy {
        val streaming = CacheDataSource.Factory()
            .setCache(streamCache)
            .setUpstreamDataSourceFactory(resolvingDataSource)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        CacheDataSource.Factory()
            .setCache(downloadCache)
            .setUpstreamDataSourceFactory(streaming)
            .setCacheWriteDataSinkFactory(null)
    }

    val downloads by lazy { DownloadCenter(context, this, databaseProvider) }

    fun clearStreamCache() {
        streamCache.keys.toList().forEach { streamCache.removeResource(it) }
    }

    /**
     * One-time cleanup (cheap afterwards): drop streamed audio cached under the old
     * Spotify keys, which may hold a wrongly matched song. Call off the main thread.
     */
    fun dropLegacyStreamCache() {
        streamCache.keys.toList().filter(::isLegacySpotifyKey).forEach { runCatching { streamCache.removeResource(it) } }
    }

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
        /**
         * Java's Locale still reports legacy ISO codes on many devices
         * (Indonesian = "in", Hebrew = "iw", Yiddish = "ji"); YouTube expects
         * the modern ones, otherwise results fall back to English.
         */
        fun youtubeLanguage(locale: Locale): String = when (val l = locale.language) {
            "in" -> "id"
            "iw" -> "he"
            "ji" -> "yi"
            "" -> "en"
            else -> l
        }

        /**
         * Cache key used for both streaming and downloads of a track.
         *
         * Spotify songs include the YouTube video they play ("sp:…@videoId#hq"): the
         * old key ("sp:…#hq") kept playing a wrong match's audio from the cache even
         * after the song was matched to the right recording. A song whose video isn't
         * known yet gets a one-off key, so nothing unverified is ever reused.
         */
        fun cacheKey(trackId: String, highQuality: Boolean, videoId: String? = null): String {
            val q = if (highQuality) "hq" else "std"
            if (trackId.startsWith(Track.YT)) return "$trackId#$q"
            val v = videoId ?: "pending-${System.nanoTime()}"
            return "$trackId@$v#$q"
        }

        /** Keys from before videos were part of the key ("sp:…#hq"): their audio may be a wrong match. */
        fun isLegacySpotifyKey(key: String) = !key.startsWith(Track.YT) && '@' !in key

        /** The video a Spotify song's key was made for, or null. */
        fun videoOfKey(key: String): String? =
            key.substringAfter('@', "").substringBefore('#').takeIf { it.isNotEmpty() && !it.startsWith("pending-") }
    }
}
