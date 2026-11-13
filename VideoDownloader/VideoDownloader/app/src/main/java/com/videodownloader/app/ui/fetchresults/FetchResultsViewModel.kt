package com.videodownloader.app.ui.fetchresults

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.videodownloader.app.data.engine.DownloadRouter
import com.videodownloader.app.data.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

data class FetchResultsUiState(
    val result: FetchResult? = null,
    val selection: StreamSelection = StreamSelection(),
    val multiAudioEnabled: Boolean = false,
    val isDownloading: Boolean = false,
)

class FetchResultsViewModel(
    private val router: DownloadRouter,
    private val onEnqueue: (DownloadItem) -> Unit,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FetchResultsUiState())
    val uiState: StateFlow<FetchResultsUiState> = _uiState.asStateFlow()

    fun load(result: FetchResult, multiAudioEnabled: Boolean) {
        _uiState.value = FetchResultsUiState(
            result = result,
            selection = StreamSelection(mix = result.mixStreams.firstOrNull()), // default = highest quality
            multiAudioEnabled = multiAudioEnabled,
        )
    }

    /** §4.3 selection rule: Mix clears/disables Video+Audio and vice versa. */
    fun onSelectMix(stream: StreamFormat) {
        _uiState.update { it.copy(selection = StreamSelection(mix = stream)) }
    }

    fun onSelectVideo(stream: StreamFormat?) {
        _uiState.update {
            it.copy(selection = it.selection.copy(mix = null, video = stream))
        }
    }

    fun onToggleAudio(stream: StreamFormat) {
        _uiState.update { state ->
            val current = state.selection.audio
            val newAudio = if (state.multiAudioEnabled) {
                if (current.contains(stream)) current - stream else current + stream
            } else {
                if (current.contains(stream)) emptyList() else listOf(stream)
            }
            state.copy(selection = state.selection.copy(mix = null, audio = newAudio))
        }
    }

    fun onToggleSubtitle(track: SubtitleTrack) {
        _uiState.update { state ->
            val current = state.selection.subtitles
            val newSubs = if (current.contains(track)) current - track else current + track
            state.copy(selection = state.selection.copy(subtitles = newSubs))
        }
    }

    fun onToggleChapters(checked: Boolean) =
        _uiState.update { it.copy(selection = it.selection.copy(includeChapters = checked)) }

    fun onToggleThumbnail(checked: Boolean) =
        _uiState.update { it.copy(selection = it.selection.copy(includeThumbnail = checked)) }

    fun onDownload(outputDir: String, threadCount: Int, context: android.content.Context) {
        val state = _uiState.value
        val result = state.result ?: return
        if (!state.selection.isValid) return

        _uiState.update { it.copy(isDownloading = true) }
        val item = DownloadItem(
            id = UUID.randomUUID().toString(),
            title = result.pageTitle ?: result.sourceUrl,
            thumbnailUrl = result.thumbnailUrl,
            sourceUrl = result.sourceUrl,
            selection = state.selection,
            headers = result.headers,
            status = DownloadStatus.QUEUED,
            outputContainer = pickContainer(state.selection),
        )
        onEnqueue(item)
        // Delegate to the foreground service so the download survives navigation/ViewModel clearing.
        val intent = android.content.Intent(context, com.videodownloader.app.service.DownloadForegroundService::class.java).apply {
            action = com.videodownloader.app.service.DownloadForegroundService.ACTION_START_QUEUE
        }
        runCatching { androidx.core.content.ContextCompat.startForegroundService(context, intent) }
    }

    private fun pickContainer(selection: StreamSelection): String {
        // §4.3: MP4 when selected streams are MP4-compatible, else MKV so the remux
        // never fails for lack of a compatible container. Multi-track audio always -> MKV.
        if (selection.audio.size > 1) return "mkv"
        val streams = listOfNotNull(selection.mix, selection.video) + selection.audio
        val allMp4 = streams.all { it.container in listOf("mp4", "m4a", "m4v") }
        return if (allMp4) "mp4" else "mkv"
    }
}

private fun <T> MutableStateFlow<T>.update(block: (T) -> T) { value = block(value) }
