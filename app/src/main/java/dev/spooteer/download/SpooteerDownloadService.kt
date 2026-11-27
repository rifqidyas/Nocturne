package dev.spooteer.download

import android.app.Notification
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import dev.spooteer.R
import dev.spooteer.container

/** Foreground service that keeps downloads running while the app is in the background. */
@OptIn(UnstableApi::class)
class SpooteerDownloadService : DownloadService(
    NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    R.string.download_channel,
    0,
) {
    private val helper by lazy { DownloadNotificationHelper(this, CHANNEL_ID) }

    override fun getDownloadManager(): DownloadManager = container.downloads.manager

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification {
        val active = downloads.count { it.state == Download.STATE_DOWNLOADING || it.state == Download.STATE_QUEUED }
        return helper.buildProgressNotification(
            this, R.drawable.ic_wave_mark, null, dev.spooteer.i18n.tr("Mengunduh $active lagu", "Downloading $active songs"), downloads, notMetRequirements,
        )
    }

    companion object {
        private const val NOTIFICATION_ID = 42
        private const val CHANNEL_ID = "spooteer_downloads"
    }
}
