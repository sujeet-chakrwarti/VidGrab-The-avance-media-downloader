package com.videodownloader.app.data.engine

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import com.videodownloader.app.data.model.FetchResult
import com.videodownloader.app.data.model.StreamFormat
import com.videodownloader.app.data.notification.DetectionRegistry
import com.videodownloader.app.data.notification.EXTRA_DETECTION_ID
import com.videodownloader.app.data.notification.VideoDetectedNotification
import com.videodownloader.app.data.sniffer.SniffedKind
import com.videodownloader.app.data.vpn.DetectedMediaRequest
import com.videodownloader.app.data.vpn.VideoDetectionBus
import com.videodownloader.app.ui.quickpopup.ShareReceiverActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Listens for [VideoDetectionBus] events, routes them through [BackgroundMediaRouter]
 * to fetch stream formats, then posts the "Video Detected" notification with quality cycling,
 * updates the Detected screen history, and triggers the popup.
 */
class BackgroundFetchListener(
    private val context: Context,
    private val router: BackgroundMediaRouter,
    private val scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "BackgroundFetchListener"
    }

    private var listenerJob: Job? = null

    /** In-memory cache: detectionId → fetched result (for instant popup / notification actions). */
    val fetchCache = ConcurrentHashMap<String, CachedDetection>()

    data class CachedDetection(
        val request: DetectedMediaRequest,
        val result: FetchResult,
    )

    fun start() {
        if (listenerJob?.isActive == true) return
        listenerJob = scope.launch(Dispatchers.IO) {
            VideoDetectionBus.events.collect { request ->
                handleDetection(request)
            }
        }
        Log.i(TAG, "Background fetch listener started")
    }

    fun stop() {
        listenerJob?.cancel()
        listenerJob = null
        Log.i(TAG, "Background fetch listener stopped")
    }

    private suspend fun handleDetection(request: DetectedMediaRequest) {
        val url = request.url
        if (url.isBlank()) return

        // Skip naked domain homepages where no video path is present
        val clean = url.removePrefix("http://").removePrefix("https://").trimEnd('/')
        if (!clean.contains('/') && !clean.contains('?')) {
            Log.d(TAG, "Skipping bare domain without video path: $url")
            return
        }

        val detectionId = url.hashCode().toString()
        if (fetchCache.containsKey(detectionId)) {
            Log.d(TAG, "Already processed detection for $url, skipping duplicate fetch")
            return
        }

        Log.i(TAG, "Processing media detection: $url (from ${request.sourceAppLabel})")

        try {
            val sniffedKind = when (request.kind?.uppercase()) {
                "HLS" -> SniffedKind.HLS
                "DASH" -> SniffedKind.DASH
                "MP4" -> SniffedKind.PROGRESSIVE
                else -> null
            }

            val routeResult = router.fetch(url, request.headers, sniffedKind)

            when (routeResult) {
                is RouteResult.Fetched -> {
                    val result = routeResult.result
                    val qualities: List<StreamFormat> = when {
                        result.mixStreams.isNotEmpty() -> result.mixStreams
                        result.videoOnlyStreams.isNotEmpty() -> result.videoOnlyStreams
                        else -> result.audioOnlyStreams
                    }

                    if (qualities.isEmpty()) {
                        Log.w(TAG, "Fetch returned empty streams for: $url")
                        return
                    }

                    val updatedRequest = request.copy(
                        videoTitle = result.pageTitle ?: request.videoTitle,
                        thumbnailUrl = result.thumbnailUrl ?: request.thumbnailUrl,
                    )

                    // Cache the result for notification actions and popup
                    fetchCache[detectionId] = CachedDetection(updatedRequest, result)
                    DetectionRegistry.register(detectionId, updatedRequest, qualities)

                    // Update history for the Detected screen with title and thumbnail
                    VideoDetectionBus.updateHistory(updatedRequest)

                    // Show notification in top with quality cycling, Download, and More Options
                    VideoDetectedNotification.show(
                        context = context,
                        detectionId = detectionId,
                        request = updatedRequest,
                        availableMixQualities = qualities,
                        selectedIndex = 0,
                    )

                    // Show top popup notification card over the monitored app matching design/image/Detected notification.png
                    val popupIntent = Intent(context, ShareReceiverActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        putExtra(EXTRA_DETECTION_ID, detectionId)
                        putExtra("url", url)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }

                    try {
                        val options = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            android.app.ActivityOptions.makeBasic().apply {
                                pendingIntentBackgroundActivityStartMode =
                                    android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                            }.toBundle()
                        } else null
                        context.startActivity(popupIntent, options)
                        Log.i(TAG, "Launched top popup notification for detection: $detectionId")
                    } catch (e: Exception) {
                        Log.w(TAG, "Popup launch failed (notification remains in status bar): ${e.message}")
                    }

                    Log.i(TAG, "Detection successfully processed: ${result.pageTitle ?: url} — " +
                            "${qualities.size} streams available")
                }
                is RouteResult.UnrecognizedLink -> {
                    Log.w(TAG, "Unrecognized link: $url")
                }
                is RouteResult.EmptyFormatList -> {
                    Log.w(TAG, "No downloadable streams found: $url")
                }
                is RouteResult.ExtractorError -> {
                    Log.w(TAG, "Extractor error for $url: ${routeResult.rawMessage}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to process detection $url: ${e.message}", e)
        }
    }
}
