package dev.spooteer

import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowRgb565
import coil3.request.crossfade
import dev.spooteer.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okio.Path.Companion.toOkioPath

class SpooteerApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // The log first: it also writes down a crash while starting.
        val log = dev.spooteer.data.log.AppLog
        log.open(filesDir.resolve("log"))
        log.catchCrashes { tr("Nocturne tertutup karena error", "Nocturne closed because of an error") }
        container = AppContainer(this)
        // Warm up on a background thread while the first screen is being drawn:
        // saved data (JSON), the YouTube extractor and the HTTP client.
        Thread({
            runCatching {
                // Language first, so the first Home request is already in the right language.
                dev.spooteer.i18n.Lang.apply(container.store.state.value.settings.language)
                container.youtubeMusic
                container.audio
                container.http
            }
            log.info(dev.spooteer.data.log.LogArea.APP, tr("Nocturne dibuka, versi ", "Nocturne opened, version ") + BuildConfig.VERSION_NAME)
            runCatching { logLastExit() }
            runCatching { dev.spooteer.data.log.LogWatch.start(container, CoroutineScope(SupervisorJob() + Dispatchers.IO)) }
            runCatching { container.endOldYouTubeSession() }
            // Old Spotify cache entries may contain a wrong match's audio: remove them.
            runCatching { container.dropLegacyStreamCache() }
            // Downloads made with an old (unverified) match are downloaded again, correctly.
            runCatching { container.downloads.recheckSpotifyDownloads() }
        }, "Nocturne-warmup").apply { priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    /** Endings Nocturne can't write down itself: frozen, a crash in native code, closed for memory (Android 11+). */
    private fun logLastExit() {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        val seen = getSharedPreferences("log", MODE_PRIVATE)
        val last = getSystemService(android.app.ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 5)
            .filter { it.timestamp > seen.getLong("exit", 0) }.sortedBy { it.timestamp }
        if (last.isEmpty()) return
        seen.edit().putLong("exit", last.last().timestamp).apply()
        for (e in last) {
            // (Closed for memory in the background is everyday; only while it was playing or on screen it matters.)
            val text = when (e.reason) {
                ApplicationExitInfo.REASON_ANR -> tr("Sebelumnya Nocturne ditutup karena macet", "Nocturne was closed earlier because it froze")
                ApplicationExitInfo.REASON_CRASH_NATIVE -> tr("Sebelumnya Nocturne tertutup karena error sistem", "Nocturne closed earlier because of a system error")
                ApplicationExitInfo.REASON_LOW_MEMORY ->
                    if (e.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE) tr("Sebelumnya Nocturne ditutup Android karena memori penuh", "Android closed Nocturne earlier because memory was full") else null
                else -> null
            } ?: continue
            dev.spooteer.data.log.AppLog.book?.add(dev.spooteer.data.log.LogLevel.ERROR, dev.spooteer.data.log.LogArea.APP, text, e.description, at = e.timestamp)
        }
    }

    /**
     * One shared, bounded image loader (120 MB on disk). Normal phones: 15% of app
     * memory and soft fade-ins. Lite mode (slower phones): 8% of memory, 16-bit images
     * (half the memory per cover) and no fade animation.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val lite = runCatching { container.isLiteMode() }.getOrDefault(container.lowEndDevice)
        return ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.http })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, if (lite) 0.08 else 0.15).build() }
            .diskCache {
                DiskCache.Builder().directory(context.cacheDir.resolve("images").toOkioPath())
                    .maxSizeBytes(120L * 1024 * 1024).build()
            }
            // Soft fade-in also in lite mode: it costs almost nothing and avoids images popping in.
            .apply { if (lite) allowRgb565(true) }
            .crossfade(if (lite) 140 else 200)
            .build()
    }
}

val Context.container: AppContainer get() = (applicationContext as SpooteerApp).container
