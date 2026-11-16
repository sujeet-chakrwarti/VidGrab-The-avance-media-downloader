package com.videodownloader.app.data.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build

const val CHANNEL_DOWNLOAD_PROGRESS = "download_progress"
const val CHANNEL_VIDEO_DETECTED = "video_detected"
const val CHANNEL_DOWNLOAD_COMPLETE = "download_complete"
const val CHANNEL_VPN_SERVICE = "vpn_service"

/** Creates the four channels from §5, called once from Application.onCreate(). */
fun registerNotificationChannels(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = context.getSystemService(NotificationManager::class.java)

    manager.createNotificationChannel(
        NotificationChannel(
            CHANNEL_DOWNLOAD_PROGRESS, "Download Progress", NotificationManager.IMPORTANCE_LOW
        ).apply { setSound(null, null) }
    )
    manager.createNotificationChannel(
        NotificationChannel(
            CHANNEL_VIDEO_DETECTED, "Video Detected", NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Video stream detected in monitored apps"
            enableVibration(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
            setShowBadge(true)
        }
    )
    manager.createNotificationChannel(
        NotificationChannel(
            CHANNEL_DOWNLOAD_COMPLETE, "Download Complete", NotificationManager.IMPORTANCE_DEFAULT
        )
    )
    manager.createNotificationChannel(
        NotificationChannel(
            CHANNEL_VPN_SERVICE, "Background Fetching Active", NotificationManager.IMPORTANCE_LOW
        )
    )
}
