package com.videodownloader.app.data.browser

import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Custom WebViewClient implementing:
 * - Network observer via shouldInterceptRequest (Rule B1: classify and return null)
 * - Page group tracking on onPageStarted and doUpdateVisitedHistory (§3.4)
 * - Safe navigation (Rule B9: never call proceed() on SSL errors, block intent/market/tel/mailto/file/content)
 */
class BrowserWebViewClient(
    private val detector: MediaDetector,
    private val userAgentProvider: () -> String = { "" },
    private val onPageUrlChanged: (String) -> Unit,
    private val onPageTitleChanged: (String) -> Unit,
    private val onLoadingStateChanged: (Boolean) -> Unit,
    private val onSslErrorEncountered: () -> Unit,
    private val onBlockedSchemeEncountered: () -> Unit,
    private val onPageErrorEncountered: (String) -> Unit
) : WebViewClient() {

    @Volatile
    private var currentUrl: String = ""

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest
    ): WebResourceResponse? {
        val requestUrl = request.url?.toString() ?: return null
        val method = request.method ?: "GET"

        // Augment headers per §3.5
        val headers = mutableMapOf<String, String>()
        request.requestHeaders?.forEach { (k, v) -> headers[k] = v }

        try {
            val cookie = CookieManager.getInstance().getCookie(requestUrl)
            if (!cookie.isNullOrEmpty()) {
                headers["Cookie"] = cookie
            }
        } catch (_: Exception) {}

        val ua = if (headers.containsKey("User-Agent")) headers["User-Agent"] else userAgentProvider()
        if (!ua.isNullOrEmpty()) {
            headers["User-Agent"] = ua
        }
        val topUrl = currentUrl
        if (!headers.containsKey("Referer") && topUrl.isNotEmpty()) {
            headers["Referer"] = topUrl
        }

        // Rule B1: classify and return null immediately. No blocking, no I/O on this thread.
        detector.classifyRequest(
            requestUrl = requestUrl,
            method = method,
            headers = headers,
            topFrameUrl = topUrl
        )

        return null
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url?.toString() ?: return true
        val scheme = request.url?.scheme?.lowercase() ?: return true

        // Rule B9: Block intent:, market:, tel:, mailto:, file:, content:
        if (scheme != "http" && scheme != "https") {
            onBlockedSchemeEncountered()
            return true
        }

        return false
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        val validUrl = url ?: ""
        currentUrl = validUrl
        onPageUrlChanged(validUrl)
        onLoadingStateChanged(true)
    }

    override fun onPageFinished(view: WebView, url: String?) {
        super.onPageFinished(view, url)
        val validUrl = url ?: ""
        currentUrl = validUrl
        onPageUrlChanged(validUrl)
        view.title?.let { onPageTitleChanged(it) }
        onLoadingStateChanged(false)
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
        super.doUpdateVisitedHistory(view, url, isReload)
        val validUrl = url ?: ""
        if (validUrl.isNotEmpty() && validUrl != currentUrl) {
            currentUrl = validUrl
            onPageUrlChanged(validUrl)
        }
    }

    override fun onReceivedSslError(
        view: WebView,
        handler: SslErrorHandler,
        error: SslError
    ) {
        // Rule B9: Never call SslErrorHandler.proceed()
        handler.cancel()
        onSslErrorEncountered()
    }

    @Deprecated("Deprecated in Java")
    override fun onReceivedError(
        view: WebView,
        errorCode: Int,
        description: String?,
        failingUrl: String?
    ) {
        super.onReceivedError(view, errorCode, description, failingUrl)
        onPageErrorEncountered(description ?: "Failed to load page")
    }
}
