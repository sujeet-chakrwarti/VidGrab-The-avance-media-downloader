package com.videodownloader.app.data.notification

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import com.videodownloader.app.MainActivity
import com.videodownloader.app.R
import com.videodownloader.app.data.model.DownloadItem
import com.videodownloader.app.data.model.DownloadStatus
import com.videodownloader.app.service.DownloadForegroundService
import java.io.File

class DownloadNotificationManager(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    fun updateProgress(item: DownloadItem) {
        // Prevent race condition: do not post progress notifications if already completed or failed
        if (item.status != DownloadStatus.ACTIVE && item.status != DownloadStatus.PAUSED) {
            return
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open_downloads", true)
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseResumeAction = if (item.status == DownloadStatus.PAUSED) {
            val resumeIntent = Intent(context, DownloadForegroundService::class.java).apply {
                action = DownloadForegroundService.ACTION_RESUME
                putExtra(DownloadForegroundService.EXTRA_DOWNLOAD_ID, item.id)
            }
            val resumePendingIntent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    context, item.id.hashCode() + 1, resumeIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    context, item.id.hashCode() + 1, resumeIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            NotificationCompat.Action.Builder(0, "Resume", resumePendingIntent).build()
        } else {
            val pauseIntent = Intent(context, DownloadForegroundService::class.java).apply {
                action = DownloadForegroundService.ACTION_PAUSE
                putExtra(DownloadForegroundService.EXTRA_DOWNLOAD_ID, item.id)
            }
            val pausePendingIntent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    context, item.id.hashCode() + 2, pauseIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    context, item.id.hashCode() + 2, pauseIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            NotificationCompat.Action.Builder(0, "Pause", pausePendingIntent).build()
        }

        val cancelIntent = Intent(context, DownloadForegroundService::class.java).apply {
            action = DownloadForegroundService.ACTION_CANCEL
            putExtra(DownloadForegroundService.EXTRA_DOWNLOAD_ID, item.id)
        }
        val cancelPendingIntent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                context, item.id.hashCode() + 3, cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                context, item.id.hashCode() + 3, cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val cancelAction = NotificationCompat.Action.Builder(0, "Cancel", cancelPendingIntent).build()

        val notification = NotificationCompat.Builder(context, CHANNEL_DOWNLOAD_PROGRESS)
            .setContentTitle(item.title)
            .setContentText(
                context.getString(
                    R.string.status_downloading,
                    item.progressPercent,
                    formatSpeed(item.speedBytesPerSec),
                    formatEta(item.etaSeconds),
                )
            )
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(100, item.progressPercent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .addAction(pauseResumeAction)
            .addAction(cancelAction)
            .build()
        try {
            manager.notify(item.id.hashCode(), notification)
        } catch (_: SecurityException) {
            // Notification permission revoked or missing on Android 13+
        }
    }

    fun notifyFinished(item: DownloadItem) {
        // Dismiss the ongoing progress notification first
        manager.cancel(item.id.hashCode())

        val body = when (item.status) {
            DownloadStatus.COMPLETED -> {
                val sizeStr = if ((item.finalSizeBytes ?: 0L) > 0) {
                    formatSize(item.finalSizeBytes!!)
                } else ""
                if (sizeStr.isNotEmpty()) {
                    context.getString(R.string.status_completed, sizeStr)
                } else {
                    "Download completed"
                }
            }
            DownloadStatus.FAILED -> context.getString(R.string.status_failed)
            else -> return
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_DOWNLOAD_COMPLETE)
            .setContentTitle(item.title)
            .setContentText(body)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOngoing(false)
            .setAutoCancel(true)

        if (item.status == DownloadStatus.COMPLETED && item.outputFilePath != null) {
            val file = File(item.outputFilePath)
            if (file.exists()) {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                val ext = file.extension.lowercase()
                val mimeType = when (ext) {
                    "m4a", "aac" -> "audio/mp4"
                    "mp3" -> "audio/mpeg"
                    "opus", "ogg" -> "audio/ogg"
                    "wav" -> "audio/wav"
                    "flac" -> "audio/flac"
                    "webm" -> if (item.selection.video != null || item.selection.mix != null) "video/webm" else "audio/webm"
                    else -> if (ext in listOf("mp4", "mkv", "avi", "mov", "3gp")) "video/*" else "*/*"
                }
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mimeType)
                    flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                }
                val pendingIntent = PendingIntent.getActivity(
                    context, item.id.hashCode() + 10, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.setContentIntent(pendingIntent)
            }
        }

        try {
            manager.notify(item.id.hashCode(), builder.build())
        } catch (_: SecurityException) {
            // Notification permission revoked or missing on Android 13+
        }
    }

    fun cancel(notificationId: Int) {
        manager.cancel(notificationId)
    }

    private fun formatSpeed(bytesPerSec: Long): String =
        "%.1f MB/s".format(bytesPerSec / 1024.0 / 1024.0)

    private fun formatEta(seconds: Long?): String {
        if (seconds == null) return "--:--"
        val m = seconds / 60
        val s = seconds % 60
        return "%d:%02d".format(m, s)
    }

    private fun formatSize(bytes: Long): String =
        "%.1f MB".format(bytes / 1024.0 / 1024.0)
}
