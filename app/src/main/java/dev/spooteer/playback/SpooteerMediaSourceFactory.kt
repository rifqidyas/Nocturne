package dev.spooteer.playback

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * Songs play as a single audio stream. Official videos are two YouTube streams
 * (video-only + audio) merged into one item. Each part is resolved lazily on
 * Media3's loader thread, and when no video surface is attached the player
 * deselects the video track, so the video part isn't even downloaded.
 */
@OptIn(UnstableApi::class)
class SpooteerMediaSourceFactory(dataSourceFactory: DataSource.Factory) : MediaSource.Factory {
    private val default = DefaultMediaSourceFactory(dataSourceFactory)
    private val progressive = ProgressiveMediaSource.Factory(dataSourceFactory)

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val uri = mediaItem.localConfiguration?.uri
        if (uri == null || uri.getQueryParameter(StreamResolver.WITH_VIDEO) != "1") {
            return default.createMediaSource(mediaItem)
        }
        val key = mediaItem.localConfiguration?.customCacheKey ?: mediaItem.mediaId
        val audio = mediaItem.buildUpon()
            .setUri(StreamResolver.partUri(uri, StreamResolver.PART_AUDIO))
            .setCustomCacheKey(key) // same cache entry as the song-only version
            .build()
        val video = mediaItem.buildUpon()
            .setUri(StreamResolver.partUri(uri, StreamResolver.PART_VIDEO))
            .setCustomCacheKey("$key#video")
            .build()
        return MergingMediaSource(
            /* adjustPeriodTimeOffsets = */ true,
            /* clipDurations = */ true,
            progressive.createMediaSource(video),
            progressive.createMediaSource(audio),
        )
    }

    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory {
        default.setDrmSessionManagerProvider(provider); progressive.setDrmSessionManagerProvider(provider); return this
    }

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory {
        default.setLoadErrorHandlingPolicy(policy); progressive.setLoadErrorHandlingPolicy(policy); return this
    }

    override fun getSupportedTypes(): IntArray = default.supportedTypes
}
