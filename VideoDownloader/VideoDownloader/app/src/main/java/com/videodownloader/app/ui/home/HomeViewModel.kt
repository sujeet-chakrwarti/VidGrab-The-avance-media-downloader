package com.videodownloader.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.videodownloader.app.data.engine.DownloadRouter
import com.videodownloader.app.data.engine.RouteResult
import com.videodownloader.app.data.model.RequestHeaders
import com.videodownloader.app.data.model.CustomHeader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import android.net.Uri

data class CustomHeaderRow(val key: String = "", val value: String = "")

data class HomeUiState(
    val url: String = "",
    val advancedExpanded: Boolean = false,
    val origin: String = "",
    val referer: String = "",
    val userAgent: String = "",
    val cookie: String = "",
    val customHeaders: List<CustomHeaderRow> = emptyList(),
    val isFetching: Boolean = false,
    val errorMessage: String? = null,
    val unrecognizedLink: Boolean = false,
)

class HomeViewModel(
    private val router: DownloadRouter,
    private val fetchResultCache: MutableMap<String, com.videodownloader.app.data.model.FetchResult>,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    fun onUrlChanged(value: String) = _uiState.update { it.copy(url = value, errorMessage = null, unrecognizedLink = false) }
    fun onToggleAdvanced() = _uiState.update { it.copy(advancedExpanded = !it.advancedExpanded) }
    fun onOriginChanged(v: String) = _uiState.update { it.copy(origin = v) }
    fun onRefererChanged(v: String) = _uiState.update { it.copy(referer = v) }
    fun onUserAgentChanged(v: String) = _uiState.update { it.copy(userAgent = v) }
    fun onCookieChanged(v: String) = _uiState.update { it.copy(cookie = v) }

    fun onAddHeaderRow() = _uiState.update { it.copy(customHeaders = it.customHeaders + CustomHeaderRow()) }
    fun onRemoveHeaderRow(index: Int) = _uiState.update {
        it.copy(customHeaders = it.customHeaders.toMutableList().apply { removeAt(index) })
    }
    fun onHeaderRowChanged(index: Int, key: String, value: String) = _uiState.update {
        it.copy(customHeaders = it.customHeaders.toMutableList().apply { set(index, CustomHeaderRow(key, value)) })
    }

    fun onFetch(forceDirect: Boolean = false, onSuccess: (String) -> Unit) {
        val state = _uiState.value
        if (state.url.isBlank() || state.isFetching) return

        val cleanedUrl = cleanVideoUrl(state.url.trim())

        _uiState.update { it.copy(isFetching = true, errorMessage = null, unrecognizedLink = false) }
        viewModelScope.launch {
            var successFetchId: String? = null
            try {
                val headers = RequestHeaders(
                    origin = state.origin.ifBlank { null },
                    referer = state.referer.ifBlank { null },
                    userAgent = state.userAgent.ifBlank { null },
                    cookie = state.cookie.ifBlank { null },
                    custom = state.customHeaders.filter { it.key.isNotBlank() }.map { CustomHeader(it.key, it.value) },
                )
                when (val result = if (forceDirect) {
                    router.fetch(cleanedUrl, headers, forceDirect = true)
                } else {
                    router.fetch(cleanedUrl, headers)
                }) {
                    is RouteResult.Fetched -> {
                        val id = System.currentTimeMillis().toString()
                        fetchResultCache[id] = result.result
                        _uiState.update { it.copy(isFetching = false) }
                        successFetchId = id
                    }
                    RouteResult.UnrecognizedLink -> _uiState.update {
                        it.copy(isFetching = false, unrecognizedLink = true)
                    }
                    RouteResult.EmptyFormatList -> _uiState.update {
                        it.copy(isFetching = false, errorMessage = "No downloadable streams found")
                    }
                    is RouteResult.ExtractorError -> _uiState.update {
                        it.copy(isFetching = false, errorMessage = result.rawMessage) // §7: shown verbatim
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isFetching = false, errorMessage = e.message ?: "An unexpected error occurred")
                }
            }

            // Execute navigation callback outside the extraction error catch block
            successFetchId?.let { id ->
                try {
                    onSuccess(id)
                } catch (navEx: Exception) {
                    android.util.Log.w("HomeViewModel", "Navigation error: ${navEx.message}")
                }
            }
        }
    }

    /**
     * Cleans video URLs by stripping playlist/queue/tracking parameters that
     * confuse extractors. For YouTube, keeps only the `v` param (the video ID).
     * For other sites, returns the URL unchanged.
     */
    private fun cleanVideoUrl(url: String): String {
        try {
            val uri = Uri.parse(url)
            val host = uri.host?.lowercase() ?: return url

            // YouTube: strip list, index, start_radio, etc. — keep only v= param
            if (host.contains("youtube.com") || host.contains("youtu.be")) {
                // youtu.be/VIDEO_ID format — strip query entirely
                if (host.contains("youtu.be")) {
                    val path = uri.path ?: return url
                    return "https://youtu.be$path"
                }

                // youtube.com/watch?v=VIDEO_ID — keep only v param
                val videoId = uri.getQueryParameter("v")
                if (videoId != null) {
                    return "https://www.youtube.com/watch?v=$videoId"
                }

                // youtube.com/shorts/VIDEO_ID or /embed/VIDEO_ID — no query cleanup needed
                val path = uri.path ?: return url
                if (path.startsWith("/shorts/") || path.startsWith("/embed/")) {
                    return "https://www.youtube.com$path"
                }
            }
        } catch (_: Exception) {
            // If URL parsing fails, return as-is and let the extractor handle it
        }
        return url
    }
}

private fun MutableStateFlow<HomeUiState>.update(block: (HomeUiState) -> HomeUiState) {
    value = block(value)
}
