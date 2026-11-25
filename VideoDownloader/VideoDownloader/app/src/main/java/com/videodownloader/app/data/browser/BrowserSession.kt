package com.videodownloader.app.data.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebViewFeature
import java.util.UUID

/**
 * Holds and manages the single WebView and random [sessionId] per browser session (§3.2, §3.4, Rule B11, B12).
 * Created with a MutableContextWrapper so it survives rotation and navigation.
 */
class BrowserSession(context: Context) {

    val sessionId: String = UUID.randomUUID().toString()
    val contextWrapper = MutableContextWrapper(context)
    val detector = MediaDetector(context, sessionId)
    val pageHook = PageObserverHook(context, detector)

    private var defaultMobileUserAgent: String = ""
    private var desktopUserAgent: String = ""

    var isDesktopMode: Boolean = false
        private set

    val currentUserAgent: String
        get() = if (isDesktopMode) desktopUserAgent else defaultMobileUserAgent

    @Volatile
    var currentUrl: String = ""

    @SuppressLint("SetJavaScriptEnabled")
    val webView: WebView = WebView(contextWrapper).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE

            // Rule B9: File access disabled
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            setSupportMultipleWindows(true)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }

            // §3.2 Clean User-Agent: remove '; wv' and 'Version/x.y'
            val rawUa = userAgentString
            defaultMobileUserAgent = rawUa.replace("; wv", "")
                .replace(Regex("Version/[0-9.]+ "), "")
            userAgentString = defaultMobileUserAgent

            desktopUserAgent = defaultMobileUserAgent
                .replace("Android", "X11; Linux x86_64")
                .replace("Mobile ", "")
        }

        // Accept 3rd-party cookies (§3.2)
        try {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(this, true)
        } catch (_: Exception) {}
    }

    init {
        pageHook.attach(webView) { currentUrl }

        // §3.1: ServiceWorkerClient.shouldInterceptRequest observes service-worker fetches
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) {
            runCatching {
                ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(
                    object : ServiceWorkerClientCompat() {
                        override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                            val reqUrl = request.url?.toString() ?: return null
                            val headers = BrowserWebViewClient.augmentHeaders(
                                request = request,
                                requestUrl = reqUrl,
                                topUrl = currentUrl,
                                userAgent = currentUserAgent,
                            )
                            detector.classifyRequest(
                                requestUrl = reqUrl,
                                method = request.method ?: "GET",
                                headers = headers,
                                topFrameUrl = currentUrl,
                            )
                            return null
                        }
                    }
                )
            }
        }
    }

    fun updateContext(newContext: Context) {
        contextWrapper.baseContext = newContext
    }

    fun toggleDesktopMode(): Boolean {
        isDesktopMode = !isDesktopMode
        webView.settings.apply {
            if (isDesktopMode) {
                userAgentString = desktopUserAgent
                useWideViewPort = true
                loadWithOverviewMode = true
            } else {
                userAgentString = defaultMobileUserAgent
                useWideViewPort = false
                loadWithOverviewMode = false
            }
        }
        webView.reload()
        return isDesktopMode
    }

    fun onPause() {
        try {
            webView.onPause()
            webView.pauseTimers()
        } catch (_: Exception) {}
    }

    fun onResume() {
        try {
            webView.onResume()
            webView.resumeTimers()
        } catch (_: Exception) {}
    }

    fun destroy() {
        // Rule B11 & B15: Stop all probes, resolutions, listeners, and destroy WebView
        detector.destroy()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) {
            runCatching {
                ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(null)
            }
        }
        try {
            webView.stopLoading()
            webView.clearHistory()
            webView.removeAllViews()
            webView.destroy()
        } catch (_: Exception) {}
    }
}
