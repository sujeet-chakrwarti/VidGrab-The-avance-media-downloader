package com.videodownloader.app.ui.browser

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import android.view.View
import android.webkit.WebChromeClient
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.videodownloader.app.VideoDownloaderApp
import com.videodownloader.app.data.browser.BrowserSession
import com.videodownloader.app.data.browser.BrowserWebChromeClient
import com.videodownloader.app.data.browser.BrowserWebViewClient
import com.videodownloader.app.data.browser.CapturedVideo
import com.videodownloader.app.data.engine.RouteResult
import com.videodownloader.app.data.model.FetchResult
import com.videodownloader.app.data.model.RequestHeaders
import com.videodownloader.app.data.model.SearchEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class BrowserQuickSheetState(
    val isOpen: Boolean = false,
    val reopenVideosFoundOnBack: Boolean = false,
    val targetEntry: CapturedVideo? = null,
    val targetUrl: String? = null,
    val fetchResult: FetchResult? = null,
    val routeError: RouteResult? = null,
    val isLoading: Boolean = false,
    val retryStatus: Pair<Int, Int>? = null,
    val selectedTabName: String? = null,
    val selectedStreamId: String? = null,
)

enum class BrowserErrorType {
    OFFLINE,
    PAGE_ERROR,
    INVALID_CERTIFICATE
}

data class BrowserUiState(
    val url: String = "",
    val title: String = "",
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isDesktopMode: Boolean = false,
    val error: BrowserErrorType? = null,
    val errorMessage: String? = null,
    val sessionEntries: List<CapturedVideo> = emptyList(),
    val entryCount: Int = 0,
    val isFullscreen: Boolean = false,
    val isAddressEditing: Boolean = true,
)

class BrowserViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
) : AndroidViewModel(application) {

    private val app = application as VideoDownloaderApp
    private val dao = app.capturedVideoDao
    private val settingsRepo = app.settingsRepository

    val session = BrowserSession(application)

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _quickSheet = MutableStateFlow(BrowserQuickSheetState())
    val quickSheet: StateFlow<BrowserQuickSheetState> = _quickSheet.asStateFlow()

    private var initialUrlHandled = false

    private val _snackbarEvent = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarEvent: SharedFlow<String> = _snackbarEvent.asSharedFlow()

    var fullscreenCustomView: View? = null
        private set
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private var currentEngine: SearchEngine = SearchEngine.GOOGLE
    private var observeSessionJob: Job? = null

    init {
        viewModelScope.launch {
            settingsRepo.settingsFlow.collect { settings ->
                currentEngine = settings.searchEngine
            }
        }

        // §3.4: Observe entries belonging to the current browser session (newest first, max 30)
        observeSessionJob = viewModelScope.launch {
            dao.observeBySessionId(session.sessionId).collect { entries ->
                _uiState.update {
                    it.copy(
                        sessionEntries = entries,
                        entryCount = entries.size
                    )
                }
            }
        }

        session.webView.webViewClient = BrowserWebViewClient(
            detector = session.detector,
            userAgentProvider = { session.currentUserAgent },
            onPageUrlChanged = { newUrl ->
                session.currentUrl = newUrl
                savedStateHandle["browser_url"] = newUrl
                _uiState.update {
                    it.copy(
                        url = newUrl,
                        canGoBack = session.webView.canGoBack(),
                        canGoForward = session.webView.canGoForward(),
                        error = null,
                        errorMessage = null
                    )
                }
            },
            onPageTitleChanged = { title ->
                _uiState.update { it.copy(title = title) }
            },
            onLoadingStateChanged = { loading ->
                _uiState.update {
                    it.copy(
                        isLoading = loading,
                        canGoBack = session.webView.canGoBack(),
                        canGoForward = session.webView.canGoForward()
                    )
                }
            },
            onSslErrorEncountered = {
                _uiState.update { it.copy(error = BrowserErrorType.INVALID_CERTIFICATE) }
            },
            onBlockedSchemeEncountered = {
                emitSnackbar("Blocked a link that tries to open another app")
            },
            onPageErrorEncountered = { _, desc ->
                val isOffline = !isOnline()
                _uiState.update {
                    it.copy(
                        error = if (isOffline) BrowserErrorType.OFFLINE else BrowserErrorType.PAGE_ERROR,
                        errorMessage = desc
                    )
                }
            }
        )

        session.webView.webChromeClient = BrowserWebChromeClient(
            onProgressChanged = { progress ->
                _uiState.update { it.copy(progress = progress) }
            },
            onTitleReceived = { title ->
                _uiState.update { it.copy(title = title) }
            },
            onShowFullscreen = { view, callback ->
                fullscreenCustomView = view
                customViewCallback = callback
                _uiState.update { it.copy(isFullscreen = true) }
            },
            onHideFullscreen = {
                fullscreenCustomView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                _uiState.update { it.copy(isFullscreen = false) }
            }
        )

        // Rule B14: WebView never writes files itself
        session.webView.setDownloadListener { url, _, _, mimetype, contentLength ->
            val mt = mimetype?.lowercase() ?: ""
            if (mt.startsWith("video/") || mt.startsWith("audio/") ||
                mt.contains("mpegurl") || mt.contains("dash+xml")
            ) {
                session.detector.onContentTypeDetected(
                    url = url,
                    contentType = mt,
                    contentLength = contentLength,
                    topFrameUrl = _uiState.value.url
                )
            } else {
                Log.i("VidGrabCounter", "download.blocked")
                emitSnackbar("VidGrab only downloads video and audio")
            }
        }

        // Restore URL after process death if SavedStateHandle has one (§3.6)
        savedStateHandle.get<String>("browser_url")?.takeIf { it.isNotBlank() }?.let { saved ->
            initialUrlHandled = true
            _uiState.update { it.copy(isAddressEditing = false) }
            session.webView.loadUrl(saved)
        }
    }

    fun initWithUrlIfNeeded(initialUrl: String?) {
        if (initialUrlHandled) return
        initialUrlHandled = true
        if (!initialUrl.isNullOrBlank()) {
            _uiState.update { it.copy(isAddressEditing = false) }
            loadInput(initialUrl)
        }
    }

    fun setAddressEditing(editing: Boolean) {
        _uiState.update { it.copy(isAddressEditing = editing) }
    }

    fun openQuickSheetForEntry(
        entry: CapturedVideo,
        fromList: Boolean,
        streams: FetchResult?,
        headers: RequestHeaders,
        defaultTabName: String,
    ) {
        _quickSheet.value = BrowserQuickSheetState(
            isOpen = true,
            reopenVideosFoundOnBack = fromList,
            targetEntry = entry,
            targetUrl = entry.url,
            fetchResult = streams?.copy(headers = headers),
            isLoading = streams == null,
            selectedTabName = defaultTabName,
            selectedStreamId = null,
        )
    }

    fun openQuickSheetForPageFetch(pageUrl: String, defaultTabName: String) {
        _quickSheet.value = BrowserQuickSheetState(
            isOpen = true,
            reopenVideosFoundOnBack = false,
            targetEntry = null,
            targetUrl = pageUrl,
            fetchResult = null,
            isLoading = true,
            selectedTabName = defaultTabName,
            selectedStreamId = null,
        )
    }

    fun setQuickLoading(loading: Boolean, retry: Pair<Int, Int>? = null) {
        _quickSheet.update { it.copy(isLoading = loading, retryStatus = retry) }
    }

    fun setQuickRetryStatus(retry: Pair<Int, Int>?) {
        _quickSheet.update { it.copy(retryStatus = retry) }
    }

    fun setQuickResult(result: FetchResult?, error: RouteResult?) {
        _quickSheet.update { it.copy(fetchResult = result, routeError = error, isLoading = false, retryStatus = null) }
    }

    fun setQuickSelection(tabName: String? = null, streamId: String? = null) {
        _quickSheet.update {
            it.copy(
                selectedTabName = tabName ?: it.selectedTabName,
                selectedStreamId = streamId ?: it.selectedStreamId,
            )
        }
    }

    fun closeQuickSheet() {
        _quickSheet.update { it.copy(isOpen = false) }
    }

    fun loadInput(input: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return
        _uiState.update { it.copy(isAddressEditing = false) }

        val urlToLoad = if (isLikelyUrl(trimmed)) {
            if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
                "https://$trimmed"
            } else {
                trimmed
            }
        } else {
            currentEngine.buildSearchUrl(trimmed)
        }

        if (!isOnline()) {
            _uiState.update {
                it.copy(
                    url = urlToLoad,
                    error = BrowserErrorType.OFFLINE,
                    errorMessage = null
                )
            }
            return
        }

        _uiState.update { it.copy(error = null, errorMessage = null) }
        session.webView.loadUrl(urlToLoad)
    }

    fun recordManualPageFetch(pageUrl: String, result: FetchResult) {
        session.detector.recordFetchedPageEntry(pageUrl, result)
    }

    fun goBack(): Boolean {
        if (_uiState.value.isFullscreen) {
            exitFullscreen()
            return true
        }
        if (session.webView.canGoBack()) {
            session.webView.goBack()
            return true
        }
        return false
    }

    fun goForward() {
        if (session.webView.canGoForward()) {
            session.webView.goForward()
        }
    }

    fun reload() {
        if (!isOnline()) {
            _uiState.update { it.copy(error = BrowserErrorType.OFFLINE) }
            return
        }
        _uiState.update { it.copy(error = null, errorMessage = null) }
        session.webView.reload()
    }

    fun toggleDesktopMode() {
        val newMode = session.toggleDesktopMode()
        _uiState.update { it.copy(isDesktopMode = newMode) }
    }

    fun exitFullscreen() {
        customViewCallback?.onCustomViewHidden()
        fullscreenCustomView = null
        customViewCallback = null
        _uiState.update { it.copy(isFullscreen = false) }
    }

    fun emitSnackbar(message: String) {
        viewModelScope.launch {
            _snackbarEvent.emit(message)
        }
    }

    override fun onCleared() {
        super.onCleared()
        observeSessionJob?.cancel()
        session.destroy()
    }

    private fun isOnline(): Boolean {
        return runCatching {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    private fun isLikelyUrl(input: String): Boolean {
        if (input.contains(" ")) return false
        val uri = try { Uri.parse(input) } catch (_: Exception) { return false }
        val scheme = uri.scheme?.lowercase()
        if (scheme == "http" || scheme == "https") return true
        return input.contains(".") && !input.endsWith(".")
    }
}
