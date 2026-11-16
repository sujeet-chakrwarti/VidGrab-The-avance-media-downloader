package com.videodownloader.app.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.videodownloader.app.R
import com.videodownloader.app.VideoDownloaderApp
import com.videodownloader.app.data.model.DownloadStatus
import com.videodownloader.app.data.notification.CHANNEL_DOWNLOAD_PROGRESS
import com.videodownloader.app.data.notification.DetectionRegistry
import com.videodownloader.app.data.notification.DownloadNotificationManager
import com.videodownloader.app.data.notification.EXTRA_DETECTION_ID
import com.videodownloader.app.data.notification.EXTRA_SELECTED_QUALITY_INDEX
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns the active download loop referenced throughout §4.6/§7 (progress notification,
 * pause/resume/retry, auto-retry with backoff on network drop).
 */
class DownloadForegroundService : Service() {

    private val serviceJob = Job()
    private val scope = CoroutineScope(Dispatchers.IO + serviceJob)
    private lateinit var notifications: DownloadNotificationManager
    private val activeJobs = ConcurrentHashMap<String, Job>()

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        notifications = DownloadNotificationManager(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                startForeground(
                    FOREGROUND_ID,
                    placeholderNotification(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(FOREGROUND_ID, placeholderNotification())
            }
        }.onFailure {
            android.util.Log.e("DownloadService", "startForeground failed: ${it.message}", it)
        }

        when (intent?.action) {
            ACTION_START_FROM_DETECTION -> handleStartFromDetection(intent)
            ACTION_START_QUEUE -> processQueue()
            ACTION_PAUSE -> intent.getStringExtra(EXTRA_DOWNLOAD_ID)?.let { handlePause(it) }
            ACTION_RESUME -> {
                intent.getStringExtra(EXTRA_DOWNLOAD_ID)?.let { id ->
                    scope.launch {
                        val app = application as VideoDownloaderApp
                        app.downloadRepository.updateStatus(id, DownloadStatus.QUEUED)
                        processQueue()
                    }
                }
            }
            ACTION_CANCEL -> intent.getStringExtra(EXTRA_DOWNLOAD_ID)?.let { handleCancel(it) }
        }
        return START_STICKY
    }

    private fun handleStartFromDetection(intent: Intent) {
        val detectionId = intent.getStringExtra(EXTRA_DETECTION_ID) ?: return
        val selectedIndex = intent.getIntExtra(EXTRA_SELECTED_QUALITY_INDEX, 0)
        val (request, qualities) = DetectionRegistry.get(detectionId) ?: return
        val stream = qualities.getOrNull(selectedIndex) ?: return
        val app = application as VideoDownloaderApp

        scope.launch {
            val item = com.videodownloader.app.data.model.DownloadItem(
                id = UUID.randomUUID().toString(),
                title = request.videoTitle ?: request.url,
                thumbnailUrl = request.thumbnailUrl,
                sourceUrl = request.url,
                selection = com.videodownloader.app.data.model.StreamSelection(mix = stream),
                headers = request.headers,
                status = DownloadStatus.QUEUED,
            )
            app.downloadRepository.upsert(item)
            processQueue()
        }
    }

    private fun getStorageDir(app: VideoDownloaderApp, customUriString: String?): String {
        if (!customUriString.isNullOrBlank() && !customUriString.startsWith("content://")) {
            val f = java.io.File(customUriString)
            if (f.exists() && f.canWrite()) return f.absolutePath
        }

        val publicDownloads = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
        val vidGrabDir = java.io.File(publicDownloads, "VidGrab")
        if (vidGrabDir.exists() || vidGrabDir.mkdirs()) {
            if (vidGrabDir.canWrite()) {
                return vidGrabDir.absolutePath
            }
        }

        return app.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)?.absolutePath ?: app.filesDir.absolutePath
    }

    private fun handlePause(downloadId: String) {
        val job = activeJobs.remove(downloadId)
        job?.cancel()
        scope.launch {
            val app = application as VideoDownloaderApp
            val all = app.downloadRepository.allItems.first()
            val existing = all.find { it.id == downloadId }
            if (existing != null && (existing.status == DownloadStatus.ACTIVE || existing.status == DownloadStatus.QUEUED)) {
                app.downloadRepository.updateStatus(downloadId, DownloadStatus.PAUSED)
            }
            checkStop()
        }
    }

    private fun handleCancel(downloadId: String) {
        val job = activeJobs.remove(downloadId)
        job?.cancel()
        scope.launch {
            val app = application as VideoDownloaderApp
            val all = app.downloadRepository.allItems.first()
            val existing = all.find { it.id == downloadId }
            if (existing != null && existing.status != DownloadStatus.COMPLETED) {
                app.downloadRepository.updateStatus(downloadId, DownloadStatus.FAILED)
                app.downloadRepository.delete(downloadId)
                notifications.cancel(downloadId.hashCode())

                // Clean up partial chunks/files
                runCatching {
                    val settings = app.settingsRepository.settingsFlow.first()
                    val outputDir = java.io.File(getStorageDir(app, settings.storageLocationUri))
                    outputDir.listFiles { _, name -> name.startsWith("dl_${downloadId}_") }?.forEach {
                        try { it.delete() } catch (_: Exception) {}
                    }
                }
            }
            checkStop()
        }
    }

    /** Auto-retry with backoff (§7 "Network drops mid-download" — 3 attempts). */
    private fun processQueue() {
        val app = application as VideoDownloaderApp
        scope.launch {
            val allItemsSnapshot = app.downloadRepository.allItems.first()
            val queued = allItemsSnapshot.filter { it.status == DownloadStatus.QUEUED }
            
            val settings = app.settingsRepository.settingsFlow.first()
            val outputDir = getStorageDir(app, settings.storageLocationUri)
            val threadCount = settings.threadCount

            for (item in queued) {
                if (activeJobs.containsKey(item.id)) continue
                
                app.downloadRepository.updateStatus(item.id, DownloadStatus.ACTIVE)
                
                val job = scope.launch {
                    val isFinished = java.util.concurrent.atomic.AtomicBoolean(false)
                    var lastProgressTime = 0L
                    try {
                        val outcome = app.downloadRouter.startDownload(
                            downloadId = item.id,
                            title = item.title,
                            selection = item.selection,
                            headers = item.headers,
                            outputDir = outputDir,
                            threadCount = threadCount,
                            onProgress = { percent, speed, eta ->
                                if (!isFinished.get() && activeJobs.containsKey(item.id)) {
                                    val now = System.currentTimeMillis()
                                    if (percent == 100 || now - lastProgressTime >= 250) {
                                        lastProgressTime = now
                                        val updatedItem = item.copy(
                                            status = DownloadStatus.ACTIVE,
                                            progressPercent = percent,
                                            speedBytesPerSec = speed,
                                            etaSeconds = eta
                                        )
                                        scope.launch {
                                            if (!isFinished.get() && activeJobs.containsKey(item.id)) {
                                                app.downloadRepository.updateProgress(item.id, percent, speed, eta)
                                                notifications.updateProgress(updatedItem)
                                            }
                                        }
                                    }
                                }
                            }
                        )
                        
                        if (outcome is com.videodownloader.app.data.engine.DownloadOutcome.Success) {
                            isFinished.set(true)
                            activeJobs.remove(item.id)
                            notifications.cancel(item.id.hashCode())
                            val f = java.io.File(outcome.filePath)
                            val fSize = if (f.exists() && f.length() > 0L) {
                                f.length()
                            } else {
                                item.selection.mix?.estimatedSizeBytes
                                    ?: item.selection.video?.estimatedSizeBytes
                                    ?: item.selection.audio.firstOrNull()?.estimatedSizeBytes
                            }
                            val completedItem = item.copy(
                                status = DownloadStatus.COMPLETED,
                                outputFilePath = outcome.filePath,
                                finalSizeBytes = fSize,
                                progressPercent = 100,
                                speedBytesPerSec = 0L,
                                etaSeconds = 0L
                            )
                            app.downloadRepository.upsert(completedItem)
                            notifications.notifyFinished(completedItem)
                        } else if (outcome is com.videodownloader.app.data.engine.DownloadOutcome.Failure) {
                            isFinished.set(true)
                            activeJobs.remove(item.id)
                            notifications.cancel(item.id.hashCode())
                            throw Exception(outcome.message)
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        isFinished.set(true)
                        activeJobs.remove(item.id)
                        notifications.cancel(item.id.hashCode())
                        throw e
                    } catch (e: Exception) {
                        android.util.Log.e("DownloadService", "Download failed for ${item.title}: ${e.message}", e)
                        isFinished.set(true)
                        activeJobs.remove(item.id)
                        notifications.cancel(item.id.hashCode())
                        var retryCount = item.retryCount
                        if (retryCount >= 3) {
                            val failedItem = item.copy(status = DownloadStatus.FAILED, errorMessage = e.message)
                            app.downloadRepository.upsert(failedItem)
                            notifications.notifyFinished(failedItem)
                        } else {
                            retryCount++
                            val delayMs = when (retryCount) {
                                1 -> 2000L
                                2 -> 8000L
                                3 -> 32000L
                                else -> 32000L
                            }
                            val retryingItem = item.copy(status = DownloadStatus.QUEUED, retryCount = retryCount)
                            app.downloadRepository.upsert(retryingItem)
                            delay(delayMs)
                            processQueue()
                        }
                    } finally {
                        activeJobs.remove(item.id)
                        checkStop()
                    }
                }
                activeJobs[item.id] = job
            }
            checkStop()
        }
    }
    
    private suspend fun checkStop() {
        val app = application as VideoDownloaderApp
        val allItemsSnapshot = app.downloadRepository.allItems.first()
        val hasQueuedOrActive = allItemsSnapshot.any { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.ACTIVE }
        if (!hasQueuedOrActive && activeJobs.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun placeholderNotification() =
        NotificationCompat.Builder(this, CHANNEL_DOWNLOAD_PROGRESS)
            .setContentTitle(getString(R.string.app_name))
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .build()

    override fun onDestroy() {
        isRunning = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        serviceJob.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile
        var isRunning = false
            private set

        const val ACTION_START_FROM_DETECTION = "com.videodownloader.app.action.START_FROM_DETECTION"
        const val ACTION_START_QUEUE = "com.videodownloader.app.action.START_QUEUE"
        const val ACTION_PAUSE = "com.videodownloader.app.action.PAUSE"
        const val ACTION_RESUME = "com.videodownloader.app.action.RESUME"
        const val ACTION_CANCEL = "com.videodownloader.app.action.CANCEL"
        const val EXTRA_DOWNLOAD_ID = "download_id"
        private const val FOREGROUND_ID = 4301
    }
}
