package dev.spooteer.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import dev.spooteer.data.model.Track

/**
 * Builds queue items and reads their flags. The flags travel in
 * requestMetadata.extras because that's what survives the MediaController <->
 * MediaSession boundary.
 */
object QueueItems {
    /** Play as music video (picture + audio). */
    const val EXTRA_VIDEO = "spooteer.video"
    /** Added by Autoplay ("Berikutnya dari Rekomendasi"); removed when the user queues songs. */
    const val EXTRA_AUTO = "spooteer.auto"
    /** Added with "Tambahkan ke antrean". */
    const val EXTRA_USER_QUEUED = "spooteer.userQueued"

    fun forTrack(t: Track, asVideo: Boolean = false, auto: Boolean = false, userQueued: Boolean = false): MediaItem =
        MediaItem.Builder()
            .setMediaId(t.id)
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder().setExtras(Bundle().apply {
                    putBoolean(EXTRA_VIDEO, asVideo)
                    putBoolean(EXTRA_AUTO, auto)
                    putBoolean(EXTRA_USER_QUEUED, userQueued)
                }).build(),
            )
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(t.title)
                    .setArtist(t.artistLine)
                    .setAlbumTitle(t.album)
                    .setArtworkUri(t.artworkUrl?.let(Uri::parse))
                    .build(),
            )
            .build()

    fun MediaItem.flag(key: String): Boolean = requestMetadata.extras?.getBoolean(key) == true
    val MediaItem.isAuto get() = flag(EXTRA_AUTO)
    val MediaItem.isUserQueued get() = flag(EXTRA_USER_QUEUED)
    val MediaItem.asVideo get() = flag(EXTRA_VIDEO)
}
