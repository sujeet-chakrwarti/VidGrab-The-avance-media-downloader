package com.videodownloader.app.ui.downloadmanager

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.videodownloader.app.data.model.DownloadItem
import com.videodownloader.app.data.model.DownloadStatus
import com.videodownloader.app.data.repository.DownloadRepository
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

enum class DownloadFilter { ALL, ACTIVE, COMPLETED, FAILED }

data class DownloadManagerUiState(
    val filter: DownloadFilter = DownloadFilter.ALL,
    val items: List<DownloadItem> = emptyList(),
)

class DownloadManagerViewModel(
    private val repository: DownloadRepository,
    private val appContext: android.content.Context,
) : ViewModel() {

    private val filter = MutableStateFlow(DownloadFilter.ALL)

    val uiState: StateFlow<DownloadManagerUiState> = combine(filter, repository.allItems) { f, items ->
        val filtered = when (f) {
            DownloadFilter.ALL -> items
            DownloadFilter.ACTIVE -> items.filter { it.status == DownloadStatus.ACTIVE || it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.PAUSED }
            DownloadFilter.COMPLETED -> items.filter { it.status == DownloadStatus.COMPLETED }
            DownloadFilter.FAILED -> items.filter { it.status == DownloadStatus.FAILED }
        }
        DownloadManagerUiState(filter = f, items = filtered)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DownloadManagerUiState())

    fun onFilterSelected(f: DownloadFilter) { filter.value = f }

    fun onPauseResume(item: DownloadItem) = viewModelScope.launch {
        if (item.status == DownloadStatus.ACTIVE) {
            val intent = android.content.Intent(appContext, com.videodownloader.app.service.DownloadForegroundService::class.java).apply {
                action = com.videodownloader.app.service.DownloadForegroundService.ACTION_PAUSE
                putExtra(com.videodownloader.app.service.DownloadForegroundService.EXTRA_DOWNLOAD_ID, item.id)
            }
            runCatching { androidx.core.content.ContextCompat.startForegroundService(appContext, intent) }
        } else {
            repository.updateStatus(item.id, DownloadStatus.QUEUED)
            val intent = android.content.Intent(appContext, com.videodownloader.app.service.DownloadForegroundService::class.java).apply {
                action = com.videodownloader.app.service.DownloadForegroundService.ACTION_RESUME
                putExtra(com.videodownloader.app.service.DownloadForegroundService.EXTRA_DOWNLOAD_ID, item.id)
            }
            runCatching { androidx.core.content.ContextCompat.startForegroundService(appContext, intent) }
        }
    }

    fun onRetry(item: DownloadItem) = viewModelScope.launch {
        repository.updateStatus(item.id, DownloadStatus.QUEUED)
        val intent = android.content.Intent(appContext, com.videodownloader.app.service.DownloadForegroundService::class.java).apply {
            action = com.videodownloader.app.service.DownloadForegroundService.ACTION_START_QUEUE
        }
        runCatching { androidx.core.content.ContextCompat.startForegroundService(appContext, intent) }
    }

    fun onCancelOrDelete(item: DownloadItem) = viewModelScope.launch {
        if (item.status == DownloadStatus.ACTIVE || item.status == DownloadStatus.QUEUED) {
            val intent = android.content.Intent(appContext, com.videodownloader.app.service.DownloadForegroundService::class.java).apply {
                action = com.videodownloader.app.service.DownloadForegroundService.ACTION_CANCEL
                putExtra(com.videodownloader.app.service.DownloadForegroundService.EXTRA_DOWNLOAD_ID, item.id)
            }
            runCatching { androidx.core.content.ContextCompat.startForegroundService(appContext, intent) }
        }
        repository.delete(item.id)
    }
}
