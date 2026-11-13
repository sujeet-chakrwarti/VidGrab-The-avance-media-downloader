package com.videodownloader.app.data.repository

import com.videodownloader.app.data.local.DownloadDao
import com.videodownloader.app.data.local.DownloadItemEntity
import com.videodownloader.app.data.model.DownloadItem
import com.videodownloader.app.data.model.DownloadStatus
import com.videodownloader.app.data.model.RequestHeaders
import com.videodownloader.app.data.model.StreamSelection
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

class DownloadRepository(private val dao: DownloadDao) {

    val allItems: Flow<List<DownloadItem>> = dao.observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun onAppStart() = dao.markStaleActiveAsPaused() // §7 resume-as-paused rule

    suspend fun upsert(item: DownloadItem) = dao.upsert(item.toEntity())

    suspend fun updateProgress(id: String, progress: Int, speed: Long, eta: Long?) =
        dao.updateProgress(id, progress, speed, eta)

    suspend fun updateStatus(id: String, status: DownloadStatus) = dao.updateStatus(id, status)

    suspend fun delete(id: String) = dao.delete(id)

    private fun DownloadItem.toEntity() = DownloadItemEntity(
        id = id, title = title, thumbnailUrl = thumbnailUrl, sourceUrl = sourceUrl,
        selectionJson = Json.encodeToString(selection),
        headersJson = Json.encodeToString(headers),
        status = status, progressPercent = progressPercent, speedBytesPerSec = speedBytesPerSec,
        etaSeconds = etaSeconds, finalSizeBytes = finalSizeBytes, outputFilePath = outputFilePath,
        outputContainer = outputContainer, retryCount = retryCount, errorMessage = errorMessage,
        createdAtMillis = createdAtMillis,
    )

    private fun DownloadItemEntity.toDomain() = DownloadItem(
        id = id, title = title, thumbnailUrl = thumbnailUrl, sourceUrl = sourceUrl,
        selection = try { Json.decodeFromString(selectionJson) } catch (_: Exception) { StreamSelection() },
        headers = try { Json.decodeFromString(headersJson) } catch (_: Exception) { RequestHeaders() },
        status = status, progressPercent = progressPercent, speedBytesPerSec = speedBytesPerSec,
        etaSeconds = etaSeconds, finalSizeBytes = finalSizeBytes, outputFilePath = outputFilePath,
        outputContainer = outputContainer, retryCount = retryCount, errorMessage = errorMessage,
        createdAtMillis = createdAtMillis,
    )
}
