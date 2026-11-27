package dev.spooteer

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowRgb565
import coil3.request.crossfade
import okio.Path.Companion.toOkioPath

class SpooteerApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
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
            // Old Spotify cache entries may contain a wrong match's audio: remove them.
            runCatching { container.dropLegacyStreamCache() }
            // Downloads made with an old (unverified) match are downloaded again, correctly.
            runCatching { container.downloads.recheckSpotifyDownloads() }
        }, "Nocturne-warmup").apply { priority = Thread.NORM_PRIORITY - 1 }.start()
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
