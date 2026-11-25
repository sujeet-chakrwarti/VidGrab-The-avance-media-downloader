package com.videodownloader.app.data.model

import java.net.URLEncoder

enum class SearchEngine(val displayName: String, val searchUrlTemplate: String) {
    GOOGLE("Google", "https://www.google.com/search?q=%s"),
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    BING("Bing", "https://www.bing.com/search?q=%s");

    fun buildSearchUrl(query: String): String {
        val encoded = try {
            URLEncoder.encode(query, "UTF-8")
        } catch (_: Exception) {
            query
        }
        return String.format(searchUrlTemplate, encoded)
    }
}

data class AppSettings(
    val darkThemeEnabled: Boolean = false,              // §4.7 Theme — light is default
    val multiAudioTrackEnabled: Boolean = false,          // §4.7 Multiple Audio Tracks
    val threadCount: Int = 4,                             // §4.7 Number of Threads, range 1-32
    val storageLocationUri: String? = null,               // §4.7 Storage Location (SAF tree URI)
    val appVersionName: String = "1.0.0",
    val searchEngine: SearchEngine = SearchEngine.GOOGLE, // §4.7 Browser search engine
    val lastQuickTab: String = "VIDEO",                   // Design §7 remember last used tab
    val notificationPrompted: Boolean = false,            // Design §11 ask on first Download
)

const val MIN_THREAD_COUNT = 1
const val MAX_THREAD_COUNT = 32
const val DEFAULT_THREAD_COUNT = 4
