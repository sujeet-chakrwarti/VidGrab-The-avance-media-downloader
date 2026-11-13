package com.videodownloader.app.data.sniffer

import android.accessibilityservice.AccessibilityService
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
 * Optional accessibility service to detect media playback and clicks in native apps
 * (e.g. YouTube, Instagram, Facebook, Twitter/X) where TLS MITM may be blocked
 * by certificate pinning.
 *
 * Scans UI events for:
 *  1. Direct video/manifest/post URLs in text or content descriptions.
 *  2. Video titles clicked or viewed in YouTube / YouTube Music, resolving them
 *     to canonical URLs via NewPipe / YouTube search.
 */
class MediaDetectionAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "MediaDetectA11y"
        private const val DEBOUNCE_WINDOW_MS = 25_000L

        // Regex patterns for video URLs that may appear in UI or share text
        private val URL_PATTERN = Pattern.compile(
            """https?://[^\s<>"{}|\\^`]+""",
            Pattern.CASE_INSENSITIVE
        )

        private val SUPPORTED_URL_PATTERNS = listOf(
            Regex("""(?:www\.|m\.)?youtube\.com/watch\?.*v=[\w-]+"""),
            Regex("""youtu\.be/[\w-]+"""),
            Regex("""(?:www\.|m\.)?youtube\.com/shorts/[\w-]+"""),
            Regex("""music\.youtube\.com/watch\?.*v=[\w-]+"""),
            Regex("""(?:www\.)?instagram\.com/(?:reel|reels|p|tv)/[\w-]+"""),
            Regex("""(?:www\.|m\.)?facebook\.com/(?:watch|reel)/?\??.*"""),
            Regex("""fb\.watch/[\w-]+"""),
            Regex("""(?:www\.|m\.)?facebook\.com/.+/videos/\d+"""),
            Regex("""(?:www\.)?(?:twitter|x)\.com/.+/status/\d+"""),
            Regex("""(?:www\.)?threads\.net/@[\w.]+/post/[\w-]+"""),
            Regex("""(?:www\.)?tiktok\.com/@[\w.]+/video/\d+"""),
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
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val pkgName = event.packageName?.toString() ?: return
        if (pkgName == packageName) return // Ignore events from our own app

        // Do NOT monitor if background fetching is off or app is not in the monitored packages list
        if (!currentSettings.backgroundFetchingEnabled) return
        if (!currentSettings.monitoredPackageNames.contains(pkgName)) return

        val eventType = event.eventType
        if (eventType != AccessibilityEvent.TYPE_VIEW_CLICKED &&
            eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        ) {
            return
        }

        // 1. Look for explicit URLs in event text and content description
        val textCandidates = mutableListOf<String>()
        event.text?.forEach { textCandidates.add(it.toString()) }
        event.contentDescription?.let { textCandidates.add(it.toString()) }

        val rootNode = rootInActiveWindow
        val sourceNode = event.source

        // Check text candidates for direct URLs
        for (candidate in textCandidates) {
            val extractedUrl = extractSupportedUrl(candidate)
            if (extractedUrl != null) {
                emitIfNew(extractedUrl, pkgName, null, null)
                return
            }
        }

        // 2. Specific handling for native YouTube / YouTube Music
        if (pkgName == "com.google.android.youtube" || pkgName == "com.google.android.apps.youtube.music") {
            handleYouTubeEvent(event, sourceNode, rootNode, pkgName)
        }
    }

    private fun handleYouTubeEvent(
        event: AccessibilityEvent,
        sourceNode: AccessibilityNodeInfo?,
        rootNode: AccessibilityNodeInfo?,
        pkgName: String,
    ) {
        // Collect text and content descriptions from source and surrounding nodes
        val descriptions = mutableListOf<String>()
        event.contentDescription?.let { descriptions.add(it.toString()) }
        event.text?.forEach { descriptions.add(it.toString()) }

        sourceNode?.let { node ->
            node.contentDescription?.let { descriptions.add(it.toString()) }
            node.text?.let { descriptions.add(it.toString()) }
            // Check direct child nodes for title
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

    /**
     * Cleans up YouTube accessibility strings into a pure video title.
     * YouTube typically formats item contentDescription as:
     * "[Title] by [Channel] [Time/Views] ... Play video" or "[Title] - [Channel] - [Views]".
     */
    private fun cleanYouTubeTitle(raw: String): String? {
        if (raw.isBlank() || raw.length < 3) return null

        var cleaned = raw
            .replace(Regex("""(?i)\s*-\s*play video.*"""), "")
            .replace(Regex("""(?i)\s*play video.*"""), "")
            .replace(Regex("""(?i)\s*action menu.*"""), "")
            .trim()

        // If formatted as "Title by Channel ...", extract Title
        val byMatch = Regex("""^(.*?)\s+by\s+.*""").find(cleaned)
        if (byMatch != null) {
            cleaned = byMatch.groupValues[1].trim()
        } else if (cleaned.contains(" - ")) {
            // Take first part if separated by dashes
            cleaned = cleaned.substringBefore(" - ").trim()
        }

        // Avoid common UI labels
        val ignoredLabels = listOf(
            "youtube", "home", "subscriptions", "library", "explore",
            "search", "notifications", "shorts", "cast", "account",
            "play", "pause", "next", "previous"
        )
        if (cleaned.lowercase() in ignoredLabels) return null

        return cleaned.ifBlank { null }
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
                Log.i(TAG, "Searching YouTube for title: $title")
                val search = ServiceList.YouTube.getSearchExtractor(title)
                search.fetchPage()
                val items = search.initialPage?.items ?: emptyList()
                val firstVideo = items.filterIsInstance<StreamInfoItem>().firstOrNull()

                if (firstVideo != null) {
                    val resolvedUrl = firstVideo.url
                    val resolvedTitle = firstVideo.name
                    val thumb = firstVideo.thumbnails?.firstOrNull()?.url
                    Log.i(TAG, "Resolved YouTube title '$title' to URL: $resolvedUrl ($resolvedTitle)")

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

    private fun extractSupportedUrl(text: String): String? {
        val matcher = URL_PATTERN.matcher(text)
        while (matcher.find()) {
            val candidate = matcher.group()
            if (SUPPORTED_URL_PATTERNS.any { it.containsMatchIn(candidate) }) {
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

    private fun guessAppLabel(pkg: String): String = when (pkg) {
        "com.google.android.youtube" -> "YouTube"
        "com.google.android.apps.youtube.music" -> "YouTube Music"
        "com.instagram.android" -> "Instagram"
        "com.facebook.katana" -> "Facebook"
        "com.twitter.android" -> "Twitter/X"
        "com.instagram.barcelona" -> "Threads"
        "com.zhiliaoapp.musically" -> "TikTok"
        "com.android.chrome" -> "Chrome"
        else -> "App"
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
