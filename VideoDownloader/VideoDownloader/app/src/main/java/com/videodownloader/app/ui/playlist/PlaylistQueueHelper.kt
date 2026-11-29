package com.videodownloader.app.ui.playlist

import com.videodownloader.app.VideoDownloaderApp
import com.videodownloader.app.data.engine.PlaylistSessionState
import com.videodownloader.app.data.model.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Enqueues playlist items in playlist order (§2.5, §4.10) into [DownloadRepository].
 * Uses [PLAYLIST_CHOICE_STREAM_ID] placeholder when resolution happens at download time.
 */
object PlaylistQueueHelper {

    private val json = Json { ignoreUnknownKeys = true }

    fun buildDownloadItemsFromSheet(
        session: PlaylistSessionState,
        choice: PlaylistQualityChoice,
    ): List<DownloadItem> {
        val now = System.currentTimeMillis()
        val choiceJson = json.encodeToString(choice)
        val placeholderStream = StreamFormat(
            id = PLAYLIST_CHOICE_STREAM_ID,
            kind = if (choice.kind == PlaylistQualityKind.AUDIO) StreamKind.AUDIO_ONLY else StreamKind.MIX,
            qualityLabel = choice.displayLabel,
            codec = choice.codecFamily.orEmpty(),
            container = if (choice.kind == PlaylistQualityKind.AUDIO) "m4a" else "mp4",
            estimatedSizeBytes = null,
            directUrl = choiceJson,
        )
        val selection = StreamSelection(
            mix = placeholderStream,
            includeChapters = session.includeChapters,
            includeThumbnail = session.includeThumbnail,
        )
        return session.info.entries.mapIndexed { idx, entry ->
            DownloadItem(
                id = UUID.randomUUID().toString(),
                title = entry.title,
                thumbnailUrl = entry.thumbnailUrl ?: session.info.firstThumbnailUrl,
                sourceUrl = entry.url,
                selection = selection,
                headers = session.headers,
                status = DownloadStatus.QUEUED,
                outputContainer = if (choice.kind == PlaylistQualityKind.AUDIO) "m4a" else "mp4",
                durationMs = entry.durationMs,
                createdAtMillis = now + session.info.entries.size - idx,
                playlistId = session.info.playlistId,
                playlistTitle = session.info.title,
            )
        }
    }

    fun buildDownloadItemsFromPlan(
        session: PlaylistSessionState,
    ): List<DownloadItem> {
        val now = System.currentTimeMillis()
        val common = session.selectedCommonQuality
        return session.info.entries.mapIndexed { idx, entry ->
            val createdMs = now + session.info.entries.size - idx
            val overrideSelection = session.perVideoOverrides[entry.id]
            val analysisState = session.analyses[entry.id]?.state

            when {
                overrideSelection != null && overrideSelection.isValid -> {
                    DownloadItem(
                        id = UUID.randomUUID().toString(),
                        title = entry.title,
                        thumbnailUrl = entry.thumbnailUrl ?: session.info.firstThumbnailUrl,
                        sourceUrl = entry.url,
                        selection = overrideSelection,
                        headers = session.headers,
                        status = DownloadStatus.QUEUED,
                        outputContainer = pickContainer(overrideSelection),
                        durationMs = entry.durationMs,
                        createdAtMillis = createdMs,
                        playlistId = session.info.playlistId,
                        playlistTitle = session.info.title,
                    )
                }
                analysisState == PlaylistVideoState.FAILED -> {
                    DownloadItem(
                        id = UUID.randomUUID().toString(),
                        title = entry.title,
                        thumbnailUrl = entry.thumbnailUrl ?: session.info.firstThumbnailUrl,
                        sourceUrl = entry.url,
                        selection = StreamSelection(),
                        headers = session.headers,
                        status = DownloadStatus.FAILED,
                        durationMs = entry.durationMs,
                        createdAtMillis = createdMs,
                        errorMessage = "Skipped · Video unavailable",
                        playlistId = session.info.playlistId,
                        playlistTitle = session.info.title,
                        isSkipped = true,
                        skipReason = "Video unavailable",
                    )
                }
                common != null -> {
                    val choiceJson = json.encodeToString(common)
                    val placeholderStream = StreamFormat(
                        id = PLAYLIST_CHOICE_STREAM_ID,
                        kind = if (common.kind == PlaylistQualityKind.AUDIO) StreamKind.AUDIO_ONLY else StreamKind.MIX,
                        qualityLabel = common.displayLabel,
                        codec = common.codecFamily.orEmpty(),
                        container = if (common.kind == PlaylistQualityKind.AUDIO) "m4a" else "mp4",
                        estimatedSizeBytes = null,
                        directUrl = choiceJson,
                    )
                    DownloadItem(
                        id = UUID.randomUUID().toString(),
                        title = entry.title,
                        thumbnailUrl = entry.thumbnailUrl ?: session.info.firstThumbnailUrl,
                        sourceUrl = entry.url,
                        selection = StreamSelection(
                            mix = placeholderStream,
                            includeChapters = session.includeChapters,
                            includeThumbnail = session.includeThumbnail,
                        ),
                        headers = session.headers,
                        status = DownloadStatus.QUEUED,
                        outputContainer = if (common.kind == PlaylistQualityKind.AUDIO) "m4a" else "mp4",
                        durationMs = entry.durationMs,
                        createdAtMillis = createdMs,
                        playlistId = session.info.playlistId,
                        playlistTitle = session.info.title,
                    )
                }
                else -> {
                    DownloadItem(
                        id = UUID.randomUUID().toString(),
                        title = entry.title,
                        thumbnailUrl = entry.thumbnailUrl ?: session.info.firstThumbnailUrl,
                        sourceUrl = entry.url,
                        selection = StreamSelection(),
                        headers = session.headers,
                        status = DownloadStatus.FAILED,
                        durationMs = entry.durationMs,
                        createdAtMillis = createdMs,
                        errorMessage = "Skipped · No quality chosen",
                        playlistId = session.info.playlistId,
                        playlistTitle = session.info.title,
                        isSkipped = true,
                        skipReason = "No quality chosen",
                    )
                }
            }
        }
    }

    suspend fun enqueueItems(app: VideoDownloaderApp, items: List<DownloadItem>) {
        items.forEach { app.downloadRepository.upsert(it) }
    }

    private fun pickContainer(selection: StreamSelection): String {
        if (selection.audio.size > 1) return "mkv"
        val streams = listOfNotNull(selection.mix, selection.video) + selection.audio
        val allMp4 = streams.all {
            val cont = it.container.lowercase()
            val vBad = it.codec.contains("vp9", true) || it.codec.contains("av1", true) || it.codec.contains("av01", true)
            cont in listOf("mp4", "m4a", "m4v") && !vBad
        }
        return if (allMp4) "mp4" else "mkv"
    }
}
