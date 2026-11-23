package com.videodownloader.app.data.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView

/**
 * Holds and manages the single WebView per browser session (§3.2, Rule B12).
 * Created with a MutableContextWrapper so it survives rotation and navigation.
 */
class BrowserSession(context: Context) {

    val contextWrapper = MutableContextWrapper(context)
    val detector = MediaDetector(context)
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
        try {
            webView.stopLoading()
            webView.clearHistory()
            webView.removeAllViews()
            webView.destroy()
        } catch (_: Exception) {}
    }
}
