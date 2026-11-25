package com.videodownloader.app.data.browser

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.WebView
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * Manages document-start JavaScript injection and WebMessageListener (§3.1, §3.9, rule B7, B8).
 */
class PageObserverHook(
    private val context: Context,
    private val detector: MediaDetector
) {
    private var scriptContent: String? = null
    private val messageCounter = AtomicInteger(0)
    @Volatile
    private var lastCounterReset = System.currentTimeMillis()

    init {
        try {
            scriptContent = context.assets.open("detect_hook.js").bufferedReader().use { it.readText() }
        } catch (_: Exception) {}
    }

    fun attach(webView: WebView, getTopFrameUrl: () -> String) {
        val script = scriptContent ?: return
        val originRules = setOf("*")

        val docStartSupported = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        val msgSupported = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)

        if (!docStartSupported || !msgSupported) {
            Log.i("VidGrabCounter", "hook.unsupported")
            return
        }

        runCatching {
            WebViewCompat.addDocumentStartJavaScript(webView, script, originRules)
        }.onFailure {
            Log.i("VidGrabCounter", "hook.unsupported")
        }

        runCatching {
            WebViewCompat.addWebMessageListener(
                webView,
                "VidGrabDetector",
                originRules
            ) { _, message, _, _, _ ->
                handleMessage(message, getTopFrameUrl())
            }
        }.onFailure {
            Log.i("VidGrabCounter", "hook.unsupported")
        }
    }

    private fun handleMessage(message: WebMessageCompat, topFrameUrl: String) {
        val data = message.data ?: return

        // Rule B8: Messages are untrusted. Length <= 8 KB
        if (data.length > 8192) return

        // Rule B8: Rate limit <= 20 messages per second
        val now = System.currentTimeMillis()
        if (now - lastCounterReset > 1000) {
            lastCounterReset = now
            messageCounter.set(0)
        }
        if (messageCounter.incrementAndGet() > 20) return

        try {
            val json = JSONObject(data)
            when (json.optString("type")) {
                "CONTENT_TYPE" -> {
                    val url = json.optString("url")
                    val ct = json.optString("contentType")
                    val cl = json.optLong("contentLength", 0L)
                    if (isValidHttpUrl(url)) {
                        detector.onContentTypeDetected(url, ct, cl, topFrameUrl)
                    }
                }
                "MEDIA_PLAYING" -> {
                    val src = json.optString("src")
                    val durationMs = json.optLong("durationMs", 0L)
                    val poster = json.optString("posterUrl")
                    val mediaTitle = json.optString("mediaTitle")
                    val isAudio = json.optBoolean("isAudio", false)
                    detector.onMediaPlaying(src, durationMs, poster, mediaTitle, isAudio, topFrameUrl)
                }
                "DRM_REQUESTED" -> {
                    detector.onDrmRequested(topFrameUrl)
                }
                "PAGE_METADATA" -> {
                    val title = json.optString("title")
                    val poster = json.optString("posterUrl")
                    detector.onPageMetadata(title, poster, topFrameUrl)
                }
            }
        } catch (_: Exception) {}
    }

    private fun isValidHttpUrl(url: String): Boolean {
        if (url.isBlank()) return false
        val uri = try { Uri.parse(url) } catch (_: Exception) { return false }
        val scheme = uri.scheme?.lowercase() ?: return false
        return scheme == "http" || scheme == "https"
    }
}
