package com.videodownloader.app.data.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.videodownloader.app.data.model.StreamFormat
import com.videodownloader.app.data.vpn.DetectedMediaRequest
import com.videodownloader.app.service.DownloadForegroundService
import com.videodownloader.app.ui.quickpopup.ShareReceiverActivity

const val ACTION_DISMISS_NOTIFICATION = "com.videodownloader.app.action.DISMISS_NOTIFICATION"

/**
 * Handles taps on the §4.5 notification's actions:
 *  - Quality chip: cycles qualities in place
 *  - Download: starts download immediately
 *  - More Options: opens the Quick Download popup (Video & Audio tabs)
 *  - Dismiss: cancels the notification
 */
class NotificationActionReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "NotificationActionRecv"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val detectionId = intent.getStringExtra(EXTRA_DETECTION_ID) ?: return
        val selectedIndex = intent.getIntExtra(EXTRA_SELECTED_QUALITY_INDEX, 0)
        Log.i(TAG, "onReceive: action=${intent.action}, detectionId=$detectionId, index=$selectedIndex")

        when (intent.action) {
            ACTION_CYCLE_QUALITY -> {
                DetectionRegistry.cycleQuality(context, detectionId, selectedIndex)
            }
            ACTION_START_DOWNLOAD -> {
                val startIntent = Intent(context, DownloadForegroundService::class.java).apply {
                    action = DownloadForegroundService.ACTION_START_FROM_DETECTION
                    putExtra(EXTRA_DETECTION_ID, detectionId)
                    putExtra(EXTRA_SELECTED_QUALITY_INDEX, selectedIndex)
                }
                runCatching { androidx.core.content.ContextCompat.startForegroundService(context, startIntent) }
            }
            ACTION_MORE_OPTIONS -> {
                val popupIntent = Intent(context, ShareReceiverActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    putExtra(EXTRA_DETECTION_ID, detectionId)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                runCatching { context.startActivity(popupIntent) }
            }
            ACTION_DISMISS_NOTIFICATION -> {
                Log.i(TAG, "Dismissing notification for $detectionId")
                NotificationManagerCompat.from(context).cancel(detectionId.hashCode())
            }
        }
    }
}

/** In-memory lookup of the format list behind an active detection notification. */
object DetectionRegistry {
    private val pending = mutableMapOf<String, Pair<DetectedMediaRequest, List<StreamFormat>>>()

    fun register(id: String, request: DetectedMediaRequest, qualities: List<StreamFormat>) {
        pending[id] = request to qualities
    }

    fun cycleQuality(context: Context, id: String, currentIndex: Int) {
        val (request, qualities) = pending[id] ?: return
        if (qualities.isEmpty()) return
        val nextIndex = (currentIndex + 1) % qualities.size
        VideoDetectedNotification.show(context, id, request, qualities, nextIndex)
    }

    fun get(id: String): Pair<DetectedMediaRequest, List<StreamFormat>>? = pending[id]
}
