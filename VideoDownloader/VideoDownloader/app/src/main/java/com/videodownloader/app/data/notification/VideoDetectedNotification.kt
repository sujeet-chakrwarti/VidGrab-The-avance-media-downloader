package com.videodownloader.app.data.notification

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.util.Log
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import coil.ImageLoader
import coil.request.ImageRequest
import com.videodownloader.app.MainActivity
import com.videodownloader.app.R
import com.videodownloader.app.data.model.StreamFormat
import com.videodownloader.app.data.model.StreamKind
import com.videodownloader.app.data.vpn.DetectedMediaRequest
import com.videodownloader.app.service.DownloadForegroundService
import com.videodownloader.app.ui.quickpopup.ShareReceiverActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

const val ACTION_CYCLE_QUALITY = "com.videodownloader.app.action.CYCLE_QUALITY"
const val ACTION_START_DOWNLOAD = "com.videodownloader.app.action.START_DOWNLOAD"
const val ACTION_MORE_OPTIONS = "com.videodownloader.app.action.MORE_OPTIONS"
const val EXTRA_DETECTION_ID = "detection_id"
const val EXTRA_SELECTED_QUALITY_INDEX = "selected_quality_index"

/**
 * Builds and updates the Video Detected notification matching the design in
 * design/image/Detected notification.png and design/unpacked_frames/Detected_notification.html:
 *
 *  - Custom RemoteViews layout:
 *     • Top Row: 40dp rounded thumbnail with play badge (or video thumbnail),
 *                "• Video detected in <SourceApp> · now", video title, Dismiss (X)
 *     • Quality Row: Pill container with video icon, "Quality", and right-aligned selected quality label (e.g. 1080p · MP4 ▾)
 *     • Action Row: "More Options" outlined pill + "Download" gradient pill
 *  - Interactive taps:
 *     • Quality row cycles available streams in place
 *     • Download starts download immediately
 *     • More Options opens Quick Download popup
 *     • Dismiss cancels the notification
 *     • Body tap opens Quick Download popup or Detected screen
 */
object VideoDetectedNotification {

    private const val TAG = "VideoDetectedNotif"
    private val notifScope = CoroutineScope(Dispatchers.IO)

    fun show(
        context: Context,
        detectionId: String,
        request: DetectedMediaRequest,
        availableMixQualities: List<StreamFormat>,
        selectedIndex: Int,
    ) {
        try {
            // Register in registry so notification action broadcast receiver can cycle or download
            DetectionRegistry.register(detectionId, request, availableMixQualities)

            val selected = availableMixQualities.getOrNull(selectedIndex)
            val sourceApp = request.sourceAppLabel ?: "Browser"
            val videoTitle = request.videoTitle ?: request.url.substringBefore('?').substringAfterLast('/').ifBlank { "Video stream" }

            val qualityLabel = formatQualityText(selected)
            Log.i(TAG, "Showing notification for detectionId: $detectionId, app: $sourceApp, title: $videoTitle, quality: $qualityLabel")

            // Action PendingIntents
            val cycleIntent = actionPendingIntent(context, ACTION_CYCLE_QUALITY, detectionId, selectedIndex)
            val dismissIntent = actionPendingIntent(context, ACTION_DISMISS_NOTIFICATION, detectionId, selectedIndex)

            val downloadServiceIntent = Intent(context, DownloadForegroundService::class.java).apply {
                action = DownloadForegroundService.ACTION_START_FROM_DETECTION
                putExtra(EXTRA_DETECTION_ID, detectionId)
                putExtra(EXTRA_SELECTED_QUALITY_INDEX, selectedIndex)
            }
            val downloadIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    context,
                    ("download_$detectionId").hashCode(),
                    downloadServiceIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                actionPendingIntent(context, ACTION_START_DOWNLOAD, detectionId, selectedIndex)
            }

            // More Options opens ShareReceiverActivity popup (direct Activity PendingIntent to avoid trampoline restriction)
            val moreOptionsIntent = PendingIntent.getActivity(
                context,
                ("more_$detectionId").hashCode(),
                Intent(context, ShareReceiverActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    putExtra(EXTRA_DETECTION_ID, detectionId)
                    putExtra("url", request.url)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // Full-screen / tap content intent opens ShareReceiverActivity popup
            val popupIntent = Intent(context, ShareReceiverActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                putExtra(EXTRA_DETECTION_ID, detectionId)
                putExtra("url", request.url)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val contentPendingIntent = PendingIntent.getActivity(
                context,
                ("popup_$detectionId").hashCode(),
                popupIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // Build Custom RemoteViews
            val remoteViewsCollapsed = buildCollapsedRemoteViews(
                context = context,
                sourceApp = sourceApp,
                title = videoTitle,
                quality = qualityLabel,
                cycleIntent = cycleIntent,
                downloadIntent = downloadIntent,
                dismissIntent = dismissIntent,
                contentIntent = contentPendingIntent,
            )

            val remoteViewsExpanded = buildExpandedRemoteViews(
                context = context,
                sourceApp = sourceApp,
                title = videoTitle,
                quality = qualityLabel,
                cycleIntent = cycleIntent,
                downloadIntent = downloadIntent,
                moreOptionsIntent = moreOptionsIntent,
                dismissIntent = dismissIntent,
                contentIntent = contentPendingIntent,
            )

            val builder = NotificationCompat.Builder(context, CHANNEL_VIDEO_DETECTED)
                .setSmallIcon(R.drawable.ic_download_white)
                .setColor(0xFF5B47FF.toInt())
                .setContentTitle(context.getString(R.string.video_detected_title))
                .setContentText("Playing in $sourceApp: $videoTitle")
                .setContentIntent(contentPendingIntent)
                .setFullScreenIntent(contentPendingIntent, true)
                .setCustomContentView(remoteViewsCollapsed)
                .setCustomBigContentView(remoteViewsExpanded)
                .setCustomHeadsUpContentView(remoteViewsExpanded)
                .setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_EVENT)
                .setAutoCancel(true)

            val notifId = detectionId.hashCode()
            val notificationManager = NotificationManagerCompat.from(context)
            notificationManager.notify(notifId, builder.build())
            Log.i(TAG, "Notification successfully posted with id: $notifId")

            // Asynchronously load thumbnail image if provided and update RemoteViews
            val thumbUrl = request.thumbnailUrl
            if (!thumbUrl.isNullOrBlank()) {
                notifScope.launch {
                    val bitmap = loadThumbnailBitmap(context, thumbUrl)
                    if (bitmap != null) {
                        remoteViewsCollapsed.setImageViewBitmap(R.id.notif_thumbnail, bitmap)
                        remoteViewsExpanded.setImageViewBitmap(R.id.notif_thumbnail, bitmap)
                        val updated = builder
                            .setCustomContentView(remoteViewsCollapsed)
                            .setCustomBigContentView(remoteViewsExpanded)
                            .setCustomHeadsUpContentView(remoteViewsExpanded)
                            .build()
                        notificationManager.notify(notifId, updated)
                        Log.i(TAG, "Updated notification thumbnail for id: $notifId")
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error posting VideoDetectedNotification: ${e.message}", e)
        }
    }

    private fun buildCollapsedRemoteViews(
        context: Context,
        sourceApp: String,
        title: String,
        quality: String,
        cycleIntent: PendingIntent,
        downloadIntent: PendingIntent,
        dismissIntent: PendingIntent,
        contentIntent: PendingIntent,
    ): RemoteViews {
        return RemoteViews(context.packageName, R.layout.notification_video_detected).apply {
            setTextViewText(R.id.notif_source_app, "Video detected in $sourceApp")
            setTextViewText(R.id.notif_video_title, title)
            setTextViewText(R.id.notif_quality_label, quality)

            setOnClickPendingIntent(R.id.notif_btn_quality, cycleIntent)
            setOnClickPendingIntent(R.id.notif_btn_download, downloadIntent)
            setOnClickPendingIntent(R.id.notif_btn_dismiss, dismissIntent)
            setOnClickPendingIntent(R.id.notif_root, contentIntent)
        }
    }

    private fun buildExpandedRemoteViews(
        context: Context,
        sourceApp: String,
        title: String,
        quality: String,
        cycleIntent: PendingIntent,
        downloadIntent: PendingIntent,
        moreOptionsIntent: PendingIntent,
        dismissIntent: PendingIntent,
        contentIntent: PendingIntent,
    ): RemoteViews {
        return RemoteViews(context.packageName, R.layout.notification_video_detected_expanded).apply {
            setTextViewText(R.id.notif_source_app, "Video detected in $sourceApp")
            setTextViewText(R.id.notif_video_title, title)
            setTextViewText(R.id.notif_quality_label, quality)

            setOnClickPendingIntent(R.id.notif_btn_quality, cycleIntent)
            setOnClickPendingIntent(R.id.notif_btn_more_options, moreOptionsIntent)
            setOnClickPendingIntent(R.id.notif_btn_download, downloadIntent)
            setOnClickPendingIntent(R.id.notif_btn_dismiss, dismissIntent)
            setOnClickPendingIntent(R.id.notif_root, contentIntent)
        }
    }

    private fun formatQualityText(format: StreamFormat?): String {
        if (format == null) return "Default"
        val container = format.container.uppercase()
        return if (format.kind == StreamKind.AUDIO_ONLY || format.id.startsWith("popup_audio_") || format.id.startsWith("quick_audio_")) {
            "Audio · $container"
        } else {
            val label = format.qualityLabel.replace(Regex("(?i)video only.*"), "").trim()
            if (label.contains(container, ignoreCase = true)) label else "$label · $container"
        }
    }

    private suspend fun loadThumbnailBitmap(context: Context, url: String): Bitmap? {
        return runCatching {
            val loader = ImageLoader(context)
            val req = ImageRequest.Builder(context)
                .data(url)
                .size(120, 120)
                .allowHardware(false)
                .build()
            val result = loader.execute(req)
            (result.drawable as? BitmapDrawable)?.bitmap
        }.getOrNull()
    }

    private fun actionPendingIntent(
        context: Context,
        action: String,
        detectionId: String,
        selectedIndex: Int,
    ): PendingIntent {
        val intent = Intent(context, NotificationActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_DETECTION_ID, detectionId)
            putExtra(EXTRA_SELECTED_QUALITY_INDEX, selectedIndex)
        }
        return PendingIntent.getBroadcast(
            context,
            (action + detectionId).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun openAppIntent(context: Context, detectionId: String, openToMoreOptions: Boolean): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_DETECTION_ID, detectionId)
            putExtra("open_more_options", openToMoreOptions)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            (detectionId + openToMoreOptions).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
