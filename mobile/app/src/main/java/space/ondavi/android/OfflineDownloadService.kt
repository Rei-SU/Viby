package space.ondavi.android

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.PlatformScheduler

private const val DOWNLOAD_CHANNEL = "offline_downloads"

@OptIn(UnstableApi::class)
class OfflineDownloadService : DownloadService(
    41, DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL, DOWNLOAD_CHANNEL, R.string.download_channel, 0
) {
    private val notifications by lazy { DownloadNotificationHelper(this, DOWNLOAD_CHANNEL) }

    override fun getDownloadManager() = OfflineDownloads.get(this).manager
    override fun getScheduler() = PlatformScheduler(this, 41)

    override fun getForegroundNotification(downloads: List<Download>, notMetRequirements: Int): Notification {
        val openApp = PendingIntent.getActivity(
            this, 41, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return notifications.buildProgressNotification(
            this, android.R.drawable.stat_sys_download, openApp, null, downloads, notMetRequirements
        )
    }
}
