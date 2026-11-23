package com.videodownloader.app.ui.browser

import android.app.Application
import android.net.Uri
import android.view.View
import android.webkit.WebChromeClient
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.videodownloader.app.VideoDownloaderApp
import com.videodownloader.app.data.browser.BrowserSession
import com.videodownloader.app.data.browser.BrowserWebChromeClient
import com.videodownloader.app.data.browser.BrowserWebViewClient
import com.videodownloader.app.data.browser.CapturedVideo
import com.videodownloader.app.data.browser.MediaDetector
import com.videodownloader.app.data.model.SearchEngine
import com.videodownloader.app.data.repository.SettingsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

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
    val activePageCaptures: List<CapturedVideo> = emptyList(),
    val captureCount: Int = 0,
    val isFullscreen: Boolean = false,
)

class BrowserViewModel(
    application: Application
) : AndroidViewModel(application) {

    private val app = application as VideoDownloaderApp
    private val dao = app.capturedVideoDao
    private val settingsRepo = app.settingsRepository

    val session = BrowserSession(application)

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _snackbarEvent = MutableSharedFlow<String>()
    val snackbarEvent: SharedFlow<String> = _snackbarEvent.asSharedFlow()

    var fullscreenCustomView: View? = null
        private set
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private var currentEngine: SearchEngine = SearchEngine.GOOGLE
    private var observeCapturesJob: Job? = null

    init {
        viewModelScope.launch {
            settingsRepo.settingsFlow.collect { settings ->
                currentEngine = settings.searchEngine
            }
        }

        session.webView.webViewClient = BrowserWebViewClient(
            detector = session.detector,
            userAgentProvider = { session.currentUserAgent },
            onPageUrlChanged = { newUrl ->
                session.currentUrl = newUrl
                _uiState.update {
                    it.copy(
                        url = newUrl,
                        canGoBack = session.webView.canGoBack(),
                        canGoForward = session.webView.canGoForward(),
                        error = null,
                        errorMessage = null
                    )
                }
                observeCapturesForPage(newUrl)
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
            onPageErrorEncountered = { desc ->
                _uiState.update {
                    it.copy(
                        error = BrowserErrorType.PAGE_ERROR,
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

        // Block non-media downloads (Rule B14)
        session.webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
            val mt = mimetype?.lowercase() ?: ""
            if (mt.startsWith("video/") || mt.startsWith("audio/") ||
                mt.contains("mpegurl") || mt.contains("dash+xml")) {
                session.detector.onContentTypeDetected(
                    url = url,
                    contentType = mt,
                    contentLength = contentLength,
                    topFrameUrl = _uiState.value.url
                )
            } else {
                emitSnackbar("VidGrab only downloads video and audio")
            }
        }
    }

    private fun observeCapturesForPage(pageUrl: String) {
        observeCapturesJob?.cancel()
        val cleanGroup = MediaDetector.cleanPageGroup(pageUrl)
        if (cleanGroup.isEmpty()) return

        observeCapturesJob = viewModelScope.launch {
            dao.observeByPageUrl(cleanGroup).collect { captures ->
                _uiState.update {
                    it.copy(
                        activePageCaptures = captures,
                        captureCount = captures.size
                    )
                }
            }
        }
    }

    fun loadInput(input: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return

        val urlToLoad = if (isLikelyUrl(trimmed)) {
            if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
                "https://$trimmed"
            } else {
                trimmed
            }
        } else {
            currentEngine.buildSearchUrl(trimmed)
        }

        _uiState.update { it.copy(error = null, errorMessage = null) }
        session.webView.loadUrl(urlToLoad)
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
        observeCapturesJob?.cancel()
        session.destroy()
    }

    private fun isLikelyUrl(input: String): Boolean {
        if (input.contains(" ")) return false
        val uri = try { Uri.parse(input) } catch (_: Exception) { return false }
        val scheme = uri.scheme?.lowercase()
        if (scheme == "http" || scheme == "https") return true
        return input.contains(".") && !input.endsWith(".")
    }
}
