package com.videodownloader.app.data.browser

import android.view.View
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView

/**
 * Custom WebChromeClient implementing:
 * - Fullscreen video overlay (Rule B13)
 * - Permission denial (Rule B9: camera, mic, location, notifications silently denied)
 * - Load progress reporting
 */
class BrowserWebChromeClient(
    private val onProgressChanged: (Int) -> Unit,
    private val onTitleReceived: (String) -> Unit,
    private val onShowFullscreen: (View, WebChromeClient.CustomViewCallback) -> Unit,
    private val onHideFullscreen: () -> Unit
) : WebChromeClient() {

    override fun onProgressChanged(view: WebView?, newProgress: Int) {
        super.onProgressChanged(view, newProgress)
        onProgressChanged(newProgress)
    }

    override fun onReceivedTitle(view: WebView?, title: String?) {
        super.onReceivedTitle(view, title)
        title?.let { onTitleReceived(it) }
    }

    // Rule B13: Fullscreen video support
    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
        if (view != null && callback != null) {
            onShowFullscreen(view, callback)
        }
    }

    override fun onHideCustomView() {
        onHideFullscreen()
    }

    // Rule B9: Deny camera, mic, location, notifications
    override fun onPermissionRequest(request: PermissionRequest?) {
        try {
            request?.deny()
        } catch (_: Exception) {}
    }

    // Rule B9: Deny file chooser
    override fun onShowFileChooser(
        webView: WebView?,
        filePathCallback: ValueCallback<Array<android.net.Uri>>?,
        fileChooserParams: FileChooserParams?
    ): Boolean {
        filePathCallback?.onReceiveValue(null)
        return true
    }

    // Rule B9: Window popups load in same view only if user gesture
    override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: android.os.Message?
    ): Boolean {
        if (isUserGesture && view != null) {
            val href = view.handler?.obtainMessage()
            view.requestFocusNodeHref(href)
            val url = href?.data?.getString("url")
            if (!url.isNullOrEmpty()) {
                view.loadUrl(url)
                return true
            }
        }
        return false
    }
}
