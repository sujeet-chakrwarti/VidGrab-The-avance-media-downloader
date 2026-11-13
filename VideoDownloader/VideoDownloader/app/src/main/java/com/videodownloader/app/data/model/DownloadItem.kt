package com.videodownloader.app.data.model

enum class DownloadStatus { QUEUED, ACTIVE, PAUSED, COMPLETED, FAILED }

/** One row in the Download Manager (§4.6). Persisted so it survives process death (§7). */
data class DownloadItem(
    val id: String,
    val title: String,
    val thumbnailUrl: String?,
    val sourceUrl: String,
    val selection: StreamSelection,
    val headers: RequestHeaders,
    val status: DownloadStatus,
    val progressPercent: Int = 0,
    val speedBytesPerSec: Long = 0,
    val etaSeconds: Long? = null,
    val finalSizeBytes: Long? = null,
    val outputFilePath: String? = null,
    val outputContainer: String = "mp4", // falls back to "mkv" per §4.3 container rule
    val retryCount: Int = 0,
    val errorMessage: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
)
