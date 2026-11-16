package com.videodownloader.app.data.sniffer

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.videodownloader.app.data.engine.NewPipeEngine
import com.videodownloader.app.data.model.RequestHeaders
import com.videodownloader.app.data.vpn.DetectedMediaRequest
import com.videodownloader.app.data.vpn.VideoDetectionBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

/**
 * High-reliability accessibility service to detect media playback, active URLs in browsers (e.g. Chrome),
 * and playing videos in native media apps (e.g. YouTube, Instagram, Facebook, Twitter/X).
 *
 * Scans:
 *  1. Browser URL address bars (com.android.chrome:id/url_bar, etc.) for video URLs.
 *  2. Playing media titles from native apps and media notifications.
 *  3. Clicked video items in YouTube, resolving them to canonical URLs via NewPipe Extractor.
 *  4. Direct media/manifest URLs in accessibility nodes and descriptions.
 */
class MediaDetectionAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "MediaDetectA11y"
        private const val DEBOUNCE_WINDOW_MS = 20_000L

        private val BROWSER_PACKAGES = setOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.canary",
            "com.chrome.dev",
            "org.chromium.chrome",
            "com.sec.android.app.sbrowser",
            "org.mozilla.firefox",
            "com.brave.browser",
            "com.microsoft.emmx",
            "com.opera.browser",
        )

        private val BROWSER_URL_BAR_IDS = listOf(
            "com.android.chrome:id/url_bar",
            "org.chromium.chrome:id/url_bar",
            "com.chrome.beta:id/url_bar",
            "com.chrome.canary:id/url_bar",
            "com.chrome.dev:id/url_bar",
            "com.sec.android.app.sbrowser:id/location_bar_edit_text",
            "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
            "com.brave.browser:id/url_bar",
            "com.microsoft.emmx:id/url_bar",
            "com.opera.browser:id/url_field",
        )

        private val YOUTUBE_TITLE_VIEW_IDS = listOf(
            "com.google.android.youtube:id/video_title",
            "com.google.android.youtube:id/title",
            "com.google.android.youtube:id/watch_title",
            "com.google.android.youtube:id/next_video_title",
            "com.google.android.youtube:id/playlist_name",
        )

        private val URL_PATTERN = Pattern.compile(
            """https?://[^\s<>"{}|\\^`]+""",
            Pattern.CASE_INSENSITIVE
        )

        private val SUPPORTED_URL_PATTERNS = listOf(
            Regex("""(?:www\.|m\.)?youtube\.com/watch\?.*v=[\w-]+"""),
            Regex("""youtu\.be/[\w-]+"""),
            Regex("""(?:www\.|m\.)?youtube\.com/shorts/[\w-]+"""),
            Regex("""(?:www\.|m\.)?youtube\.com/live/[\w-]+"""),
            Regex("""music\.youtube\.com/watch\?.*v=[\w-]+"""),
            Regex("""(?:www\.)?instagram\.com/(?:reel|reels|p|tv)/[\w-]+"""),
            Regex("""(?:www\.|m\.)?facebook\.com/(?:watch|reel)/?\??.*"""),
            Regex("""fb\.watch/[\w-]+"""),
            Regex("""(?:www\.|m\.)?facebook\.com/.+/videos/\d+"""),
            Regex("""(?:www\.)?(?:twitter|x)\.com/.+/status/\d+"""),
            Regex("""(?:www\.)?threads\.net/@[\w.]+/post/[\w-]+"""),
            Regex("""(?:www\.)?tiktok\.com/@[\w.]+/video/\d+"""),
            Regex("""(?:www\.)?vimeo\.com/\d+"""),
            Regex("""(?:www\.)?dailymotion\.com/video/[\w-]+"""),
            Regex(""".*\.(?:mp4|mkv|webm|m4v|mov|flv|m3u8|mpd)(\?.*)?${'$'}""", RegexOption.IGNORE_CASE)
        )
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val recentDetections = ConcurrentHashMap<String, Long>()
    private var currentSettings = com.videodownloader.app.data.model.AppSettings()

    override fun onCreate() {
        super.onCreate()
        serviceScope.launch {
            val settingsRepo = com.videodownloader.app.data.repository.SettingsRepository(applicationContext)
            settingsRepo.settingsFlow.collect { settings ->
                currentSettings = settings
            }
        }
        Log.i(TAG, "MediaDetectionAccessibilityService created")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val pkgName = event.packageName?.toString() ?: return
        if (pkgName == packageName) return // Ignore events from our own app

        // Check if monitoring is active
        val monitored = if (currentSettings.monitoredPackageNames.isNotEmpty()) {
            currentSettings.monitoredPackageNames
        } else {
            setOf("com.android.chrome", "com.google.android.youtube")
        }

        // If package is not monitored and not a known browser/YouTube, skip
        val isBrowser = BROWSER_PACKAGES.contains(pkgName) || pkgName.contains("chrome") || pkgName.contains("browser")
        val isYouTube = pkgName == "com.google.android.youtube" || pkgName == "com.google.android.apps.youtube.music"

        if (!monitored.contains(pkgName) && !isBrowser && !isYouTube) {
            return
        }

        val eventType = event.eventType

        // 1. Check Media / Playback Notifications (e.g. YouTube / Chrome background playback)
        if (eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            handleNotificationEvent(event, pkgName)
            return
        }

        if (eventType != AccessibilityEvent.TYPE_VIEW_CLICKED &&
            eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        ) {
            return
        }

        val rootNode = try { rootInActiveWindow } catch (_: Exception) { null }
        val sourceNode = try { event.source } catch (_: Exception) { null }

        // 2. Check Browser Address Bar (Chrome, Chromium, etc.)
        if (isBrowser) {
            handleBrowserEvent(event, rootNode, sourceNode, pkgName)
            return
        }

        // 3. Check YouTube app UI
        if (isYouTube) {
            handleYouTubeEvent(event, sourceNode, rootNode, pkgName)
            return
        }

        // 4. Check for direct video/media URLs in text/content description for other apps
        val textCandidates = mutableListOf<String>()
        event.text?.forEach { textCandidates.add(it.toString()) }
        event.contentDescription?.let { textCandidates.add(it.toString()) }

        for (candidate in textCandidates) {
            val extractedUrl = extractSupportedUrl(candidate)
            if (extractedUrl != null) {
                emitIfNew(extractedUrl, pkgName, null, null)
                return
            }
        }
    }

    private fun handleNotificationEvent(event: AccessibilityEvent, pkgName: String) {
        val parcelable = event.parcelableData as? Notification ?: return
        val extras = parcelable.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: return
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()

        if (isIgnoredLabel(title)) return

        Log.d(TAG, "Notification received from $pkgName: '$title' (sub: '$subText')")

        if (pkgName.contains("youtube")) {
            val cleanTitle = cleanYouTubeTitle(title) ?: title
            resolveYouTubeTitleAndEmit(cleanTitle, pkgName)
        } else if (BROWSER_PACKAGES.contains(pkgName) && subText != null && isSupportedDomain(subText)) {
            val cleanTitle = cleanYouTubeTitle(title) ?: title
            resolveYouTubeTitleAndEmit(cleanTitle, pkgName)
        }
    }

    private fun handleBrowserEvent(
        event: AccessibilityEvent,
        rootNode: AccessibilityNodeInfo?,
        sourceNode: AccessibilityNodeInfo?,
        pkgName: String,
    ) {
        // Try known browser URL bar IDs
        if (rootNode != null) {
            for (id in BROWSER_URL_BAR_IDS) {
                try {
                    val nodes = rootNode.findAccessibilityNodeInfosByViewId(id)
                    for (node in nodes) {
                        val rawText = node.text?.toString()?.trim()
                        if (!rawText.isNullOrBlank()) {
                            val candidate = normalizeUrl(rawText)
                            if (isSupportedVideoUrl(candidate)) {
                                Log.i(TAG, "Found video URL in browser bar: $candidate")
                                emitIfNew(candidate, pkgName, null, null)
                                return
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        // Check text / description candidates
        val textCandidates = mutableListOf<String>()
        event.text?.forEach { textCandidates.add(it.toString()) }
        event.contentDescription?.let { textCandidates.add(it.toString()) }

        for (candidate in textCandidates) {
            val extractedUrl = extractSupportedUrl(candidate)
            if (extractedUrl != null) {
                emitIfNew(extractedUrl, pkgName, null, null)
                return
            }
        }
    }

    private fun handleYouTubeEvent(
        event: AccessibilityEvent,
        sourceNode: AccessibilityNodeInfo?,
        rootNode: AccessibilityNodeInfo?,
        pkgName: String,
    ) {
        // Look up YouTube video title IDs in the window
        if (rootNode != null) {
            for (id in YOUTUBE_TITLE_VIEW_IDS) {
                try {
                    val nodes = rootNode.findAccessibilityNodeInfosByViewId(id)
                    for (node in nodes) {
                        val text = node.text?.toString()?.trim()
                        if (!text.isNullOrBlank()) {
                            val clean = cleanYouTubeTitle(text)
                            if (clean != null && clean.length >= 3) {
                                resolveYouTubeTitleAndEmit(clean, pkgName)
                                return
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        // Collect text and content descriptions from source and surrounding nodes
        val descriptions = mutableListOf<String>()
        event.contentDescription?.let { descriptions.add(it.toString()) }
        event.text?.forEach { descriptions.add(it.toString()) }

        sourceNode?.let { node ->
            node.contentDescription?.let { descriptions.add(it.toString()) }
            node.text?.let { descriptions.add(it.toString()) }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { child ->
                    child.contentDescription?.let { descriptions.add(it.toString()) }
                    child.text?.let { descriptions.add(it.toString()) }
                }
            }
        }

        for (desc in descriptions) {
            val title = cleanYouTubeTitle(desc)
            if (title != null && title.length >= 3) {
                resolveYouTubeTitleAndEmit(title, pkgName)
                break
            }
        }
    }

    private fun cleanYouTubeTitle(raw: String): String? {
        if (raw.isBlank() || raw.length < 3) return null

        var cleaned = raw
            .replace(Regex("""(?i)\s*-\s*play video.*"""), "")
            .replace(Regex("""(?i)\s*play video.*"""), "")
            .replace(Regex("""(?i)\s*action menu.*"""), "")
            .replace(Regex("""(?i)\s*go to channel.*"""), "")
            .trim()

        // If formatted as "Title by Channel ...", extract Title
        val byMatch = Regex("""^(.*?)\s+by\s+.*""").find(cleaned)
        if (byMatch != null) {
            cleaned = byMatch.groupValues[1].trim()
        } else if (cleaned.contains(" - ")) {
            cleaned = cleaned.substringBefore(" - ").trim()
        }

        if (isIgnoredLabel(cleaned)) return null

        return cleaned.ifBlank { null }
    }

    private fun isIgnoredLabel(label: String): Boolean {
        val lower = label.lowercase().trim()
        val ignoredLabels = listOf(
            "youtube", "youtube music", "home", "subscriptions", "library", "explore",
            "search", "notifications", "shorts", "cast", "account", "you",
            "play", "pause", "next", "previous", "chrome", "google chrome", "browser",
            "new tab", "close tab", "tap to see tabs", "more options"
        )
        return lower in ignoredLabels || lower.length < 3
    }

    private fun resolveYouTubeTitleAndEmit(title: String, pkgName: String) {
        val now = System.currentTimeMillis()
        val lastSeen = recentDetections[title]
        if (lastSeen != null && now - lastSeen < DEBOUNCE_WINDOW_MS) {
            return
        }
        recentDetections[title] = now

        serviceScope.launch {
            try {
                NewPipeEngine.ensureInitialized()
                Log.i(TAG, "Resolving YouTube title via NewPipe: '$title'")
                val search = ServiceList.YouTube.getSearchExtractor(title)
                search.fetchPage()
                val items = search.initialPage?.items ?: emptyList()
                val firstVideo = items.filterIsInstance<StreamInfoItem>().firstOrNull()

                if (firstVideo != null) {
                    val resolvedUrl = firstVideo.url
                    val resolvedTitle = firstVideo.name
                    val thumb = firstVideo.thumbnails?.firstOrNull()?.url
                    Log.i(TAG, "Resolved '$title' -> $resolvedUrl ($resolvedTitle)")

                    emitIfNew(
                        url = resolvedUrl,
                        pkgName = pkgName,
                        title = resolvedTitle,
                        thumbnail = thumb
                    )
                } else {
                    Log.d(TAG, "No YouTube search results found for: $title")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to resolve YouTube title '$title': ${e.message}")
            }
        }
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            "https://$trimmed"
        } else {
            trimmed
        }
    }

    private fun isSupportedVideoUrl(url: String): Boolean {
        return SUPPORTED_URL_PATTERNS.any { it.containsMatchIn(url) }
    }

    private fun isSupportedDomain(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("youtube.com") || lower.contains("youtu.be") ||
                lower.contains("instagram.com") || lower.contains("facebook.com") ||
                lower.contains("twitter.com") || lower.contains("x.com") ||
                lower.contains("tiktok.com") || lower.contains("vimeo.com") ||
                lower.contains("dailymotion.com")
    }

    private fun extractSupportedUrl(text: String): String? {
        val matcher = URL_PATTERN.matcher(text)
        while (matcher.find()) {
            val candidate = matcher.group()
            if (isSupportedVideoUrl(candidate)) {
                return candidate
            }
        }
        return null
    }

    private fun emitIfNew(
        url: String,
        pkgName: String,
        title: String?,
        thumbnail: String?,
    ) {
        val now = System.currentTimeMillis()
        val lastSeen = recentDetections[url]
        if (lastSeen != null && now - lastSeen < DEBOUNCE_WINDOW_MS) {
            return
        }
        recentDetections[url] = now

        val appLabel = guessAppLabel(pkgName)
        val request = DetectedMediaRequest(
            sourcePackageName = pkgName,
            sourceAppLabel = appLabel,
            videoTitle = title,
            url = url,
            headers = RequestHeaders(),
            thumbnailUrl = thumbnail,
        )

        VideoDetectionBus.emit(request)
        Log.i(TAG, "Accessibility service emitted detection: $url ($appLabel)")
    }

    private fun guessAppLabel(pkg: String): String = when {
        pkg.contains("youtube.music") -> "YouTube Music"
        pkg.contains("youtube") -> "YouTube"
        pkg.contains("instagram") -> "Instagram"
        pkg.contains("facebook") -> "Facebook"
        pkg.contains("twitter") -> "Twitter/X"
        pkg.contains("threads") -> "Threads"
        pkg.contains("tiktok") -> "TikTok"
        pkg.contains("chrome") -> "Chrome"
        else -> "Browser"
    }

    override fun onInterrupt() {
        Log.d(TAG, "MediaDetectionAccessibilityService interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        Log.i(TAG, "MediaDetectionAccessibilityService destroyed")
    }
}
