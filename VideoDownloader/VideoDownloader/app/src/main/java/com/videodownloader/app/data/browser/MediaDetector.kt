package com.videodownloader.app.data.browser

import android.content.Context
import android.net.Uri
import com.videodownloader.app.VideoDownloaderApp
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.StreamingService
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Core MediaDetector implementing the 9 Network Observer rules (§3.3)
 * and Page Observer signals (§3.3), deduplication (§3.4), and bounded probes (§3.7 B2).
 */
class MediaDetector(
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val database = (context.applicationContext as VideoDownloaderApp).database
    private val capturedVideoDao = database.capturedVideoDao()
    private val detectPolicy = DetectPolicy.get(context)

    // Probe concurrency tracking: max 3 concurrent across app, max 20 per page group
    private val activeProbes = AtomicInteger(0)
    private val pageProbeCounts = ConcurrentHashMap<String, AtomicInteger>()

    // Page metadata cache: pageUrl -> Pair(title, posterUrl)
    private val pageMetadata = ConcurrentHashMap<String, Pair<String?, String?>>()

    // Fallback jobs for non-NewPipe HTML5 media playing
    private val fallbackJobs = ConcurrentHashMap<String, Job>()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    // ── Network Observer ──────────────────────────────────────────────

    /**
     * Inspects a network request on WebView's background thread (rule B1: never blocks).
     * Returns immediately.
     */
    fun classifyRequest(
        requestUrl: String,
        method: String,
        headers: Map<String, String>,
        topFrameUrl: String
    ) {
        val uri = try { Uri.parse(requestUrl) } catch (_: Exception) { return }
        val scheme = uri.scheme?.lowercase() ?: return

        // Rule 1: Scheme must be http or https
        if (scheme != "http" && scheme != "https") return

        val host = uri.host?.lowercase() ?: return

        // Rule 2: Ignore hosts from policy (ads, trackers)
        if (detectPolicy.isIgnored(host)) return

        val cleanPageGroup = cleanPageGroup(topFrameUrl)

        // Rule 3: If current page is a NewPipe stream page, ensure single PAGE capture and ignore subrequests
        if (isNewPipeStreamPage(cleanPageGroup)) {
            ensureNewPipePageCapture(cleanPageGroup)
            return
        }

        // Rule 4: Host *.googlevideo.com or segment URL -> ignore (rule B3)
        if (host.endsWith(".googlevideo.com") || isSegmentUrl(requestUrl, uri.path ?: "")) {
            return
        }

        val urlLower = requestUrl.lowercase()
        val path = uri.path ?: ""
        val pathLower = path.lowercase()

        // Rule 5: .m3u8 or .mpd in full URL -> HLS or DASH capture
        if (urlLower.contains(".m3u8")) {
            recordCapture(requestUrl, CaptureKind.HLS, headers, cleanPageGroup, host)
            return
        }
        if (urlLower.contains(".mpd")) {
            recordCapture(requestUrl, CaptureKind.DASH, headers, cleanPageGroup, host)
            return
        }

        // Rule 6: Path ends in video extensions -> FILE
        if (VIDEO_EXTENSIONS.any { pathLower.endsWith(it) }) {
            recordCapture(requestUrl, CaptureKind.FILE, headers, cleanPageGroup, host)
            return
        }

        // Rule 7: Path ends in audio extensions -> AUDIO
        if (AUDIO_EXTENSIONS.any { pathLower.endsWith(it) }) {
            recordCapture(requestUrl, CaptureKind.AUDIO, headers, cleanPageGroup, host)
            return
        }

        // Rule 8: GET with Range: bytes=N- header and not non-media extension -> Probe
        if (method.equals("GET", ignoreCase = true) && headers.keys.any { it.equals("range", ignoreCase = true) }) {
            if (!NON_MEDIA_EXTENSIONS.any { pathLower.endsWith(it) }) {
                scheduleProbe(requestUrl, headers, cleanPageGroup, host)
            }
        }
    }

    // ── Page Observer Signals ─────────────────────────────────────────

    fun onContentTypeDetected(
        url: String,
        contentType: String,
        contentLength: Long,
        topFrameUrl: String
    ) {
        val uri = try { Uri.parse(url) } catch (_: Exception) { return }
        val scheme = uri.scheme?.lowercase() ?: return
        if (scheme != "http" && scheme != "https") return

        val host = uri.host?.lowercase() ?: return
        if (detectPolicy.isIgnored(host)) return

        val cleanPageGroup = cleanPageGroup(topFrameUrl)
        if (isNewPipeStreamPage(cleanPageGroup)) return
        if (host.endsWith(".googlevideo.com") || isSegmentUrl(url, uri.path ?: "")) return

        // 300 KB minimum size filter for FILE/AUDIO (rule B6)
        if (contentLength in 1L..299_999L) return

        val ct = contentType.lowercase()
        val kind = when {
            ct.contains("application/vnd.apple.mpegurl") || ct.contains("application/x-mpegurl") -> CaptureKind.HLS
            ct.contains("application/dash+xml") -> CaptureKind.DASH
            ct.startsWith("video/") -> CaptureKind.FILE
            ct.startsWith("audio/") -> CaptureKind.AUDIO
            else -> return
        }

        recordCapture(
            url = url,
            kind = kind,
            headers = emptyMap(),
            pageUrl = cleanPageGroup,
            host = host,
            sizeBytes = if (contentLength > 0) contentLength else null
        )
    }

    fun onMediaPlaying(
        src: String,
        durationMs: Long,
        posterUrl: String,
        isAudio: Boolean,
        topFrameUrl: String
    ) {
        val cleanPageGroup = cleanPageGroup(topFrameUrl)
        if (isNewPipeStreamPage(cleanPageGroup)) {
            ensureNewPipePageCapture(cleanPageGroup)
            return
        }

        // If src is a valid direct link, classify it
        if (src.isNotEmpty() && (src.startsWith("http://") || src.startsWith("https://"))) {
            val uri = try { Uri.parse(src) } catch (_: Exception) { null }
            val host = uri?.host?.lowercase() ?: ""
            if (host.isNotEmpty() && !detectPolicy.isIgnored(host) && !isSegmentUrl(src, uri?.path ?: "")) {
                val kind = if (isAudio) CaptureKind.AUDIO else CaptureKind.FILE
                recordCapture(src, kind, emptyMap(), cleanPageGroup, host, poster = posterUrl, duration = durationMs)
                return
            }
        }

        // If blob: or unknown, start 5-second countdown to fallback PAGE capture (§3.3)
        fallbackJobs[cleanPageGroup]?.cancel()
        fallbackJobs[cleanPageGroup] = scope.launch {
            delay(5000)
            val nonPageCount = capturedVideoDao.countNonPageCaptures(cleanPageGroup)
            if (nonPageCount == 0) {
                val uri = try { Uri.parse(cleanPageGroup) } catch (_: Exception) { null }
                val host = uri?.host ?: "web"
                recordCapture(
                    url = cleanPageGroup,
                    kind = CaptureKind.PAGE,
                    headers = emptyMap(),
                    pageUrl = cleanPageGroup,
                    host = host,
                    poster = posterUrl,
                    duration = durationMs
                )
            }
        }
    }

    fun onDrmRequested(topFrameUrl: String) {
        val cleanPageGroup = cleanPageGroup(topFrameUrl)
        scope.launch {
            try {
                capturedVideoDao.markDrm(cleanPageGroup)
            } catch (_: Exception) {}
        }
    }

    fun onPageMetadata(title: String, posterUrl: String, topFrameUrl: String) {
        val cleanPageGroup = cleanPageGroup(topFrameUrl)
        pageMetadata[cleanPageGroup] = Pair(title.ifBlank { null }, posterUrl.ifBlank { null })
        scope.launch {
            try {
                val existing = capturedVideoDao.findByKey(cleanPageGroup)
                if (existing != null) {
                    capturedVideoDao.update(
                        existing.copy(
                            pageTitle = title.ifBlank { existing.pageTitle },
                            posterUrl = posterUrl.ifBlank { existing.posterUrl }
                        )
                    )
                }
            } catch (_: Exception) {}
        }
    }

    // ── Probe execution (rule B2) ─────────────────────────────────────

    private fun scheduleProbe(
        url: String,
        headers: Map<String, String>,
        pageUrl: String,
        host: String
    ) {
        val pageProbes = pageProbeCounts.computeIfAbsent(pageUrl) { AtomicInteger(0) }
        if (pageProbes.get() >= 20) return // Max 20 per page group
        if (activeProbes.get() >= 3) return // Max 3 concurrent globally

        activeProbes.incrementAndGet()
        pageProbes.incrementAndGet()

        scope.launch {
            try {
                withTimeout<Unit>(5000) {
                    val reqBuilder = Request.Builder().url(url).head()
                    headers.forEach { (k, v) ->
                        if (!k.equals("range", ignoreCase = true)) {
                            reqBuilder.header(k, v)
                        }
                    }
                    reqBuilder.header("Range", "bytes=0-0")

                    val response = httpClient.newCall(reqBuilder.build()).execute()
                    response.use { resp ->
                        val ct = resp.header("Content-Type")?.lowercase() ?: ""
                        val clHeader = resp.header("Content-Length") ?: resp.header("Content-Range")
                        val size = parseProbeSize(clHeader)

                        // Discard if < 300 KB
                        if (size != null && size in 1L..299_999L) return@withTimeout

                        val kind = when {
                            ct.startsWith("video/") -> CaptureKind.FILE
                            ct.startsWith("audio/") -> CaptureKind.AUDIO
                            ct.contains("mpegurl") -> CaptureKind.HLS
                            ct.contains("dash+xml") -> CaptureKind.DASH
                            else -> null
                        }
                        if (kind != null) {
                            recordCapture(url, kind, headers, pageUrl, host, sizeBytes = size)
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                activeProbes.decrementAndGet()
            }
        }
    }

    private fun parseProbeSize(headerVal: String?): Long? {
        if (headerVal.isNullOrEmpty()) return null
        return try {
            if (headerVal.contains("/")) {
                headerVal.substringAfterLast("/").trim().toLongOrNull()
            } else {
                headerVal.trim().toLongOrNull()
            }
        } catch (_: Exception) {
            null
        }
    }

    // ── Capture Recording & Dedup ─────────────────────────────────────

    private fun recordCapture(
        url: String,
        kind: CaptureKind,
        headers: Map<String, String>,
        pageUrl: String,
        host: String,
        poster: String? = null,
        duration: Long? = null,
        sizeBytes: Long? = null
    ) {
        val key = if (kind == CaptureKind.PAGE) pageUrl else generateKey(url)
        val meta = pageMetadata[pageUrl]
        val resolvedTitle = meta?.first ?: "Video from $host"
        val resolvedPoster = poster ?: meta?.second

        scope.launch {
            try {
                // If this is a real stream capture, cancel any fallback PAGE job and delete fallback PAGE cards
                if (kind != CaptureKind.PAGE) {
                    fallbackJobs[pageUrl]?.cancel()
                    capturedVideoDao.deleteFallbackPages(pageUrl)
                }

                val encHeaders = HeaderEncryption.encrypt(headers)
                val item = CapturedVideo(
                    key = key,
                    pageUrl = pageUrl,
                    pageTitle = resolvedTitle,
                    host = host,
                    kind = kind,
                    url = url,
                    headersEnc = encHeaders,
                    posterUrl = resolvedPoster,
                    durationMs = duration,
                    sizeBytes = sizeBytes
                )

                capturedVideoDao.upsertCapture(item)
                capturedVideoDao.trimPageGroup(pageUrl, 30)
            } catch (_: Exception) {}
        }
    }

    private fun ensureNewPipePageCapture(pageUrl: String) {
        val uri = try { Uri.parse(pageUrl) } catch (_: Exception) { null }
        val host = uri?.host ?: "youtube.com"
        val meta = pageMetadata[pageUrl]
        val title = meta?.first ?: "Video from $host"
        val poster = meta?.second

        scope.launch {
            try {
                val item = CapturedVideo(
                    key = pageUrl,
                    pageUrl = pageUrl,
                    pageTitle = title,
                    host = host,
                    kind = CaptureKind.PAGE,
                    url = pageUrl,
                    headersEnc = null, // No headers passed for NewPipe stream pages (§3.5)
                    posterUrl = poster,
                    durationMs = null,
                    sizeBytes = null
                )
                capturedVideoDao.upsertCapture(item)
            } catch (_: Exception) {}
        }
    }

    // ── Helper Utilities ──────────────────────────────────────────────

    companion object {
        private val VIDEO_EXTENSIONS = listOf(".mp4", ".m4v", ".webm", ".mkv", ".mov", ".flv", ".3gp")
        private val AUDIO_EXTENSIONS = listOf(".mp3", ".m4a", ".aac", ".ogg", ".opus", ".wav", ".flac")
        private val NON_MEDIA_EXTENSIONS = listOf(
            ".js", ".css", ".html", ".json", ".png", ".jpg", ".jpeg",
            ".gif", ".webp", ".svg", ".ico", ".woff", ".woff2", ".ttf"
        )
        private val SEGMENT_EXTENSIONS = listOf(
            ".ts", ".m4s", ".cmfv", ".cmfa", ".vtt", ".webvtt", ".srt", ".key"
        )
        private val VOLATILE_QUERY_PARAMS = setOf(
            "token", "expires", "expire", "exp", "sig", "signature",
            "hmac", "hdnts", "policy", "key-pair-id", "_", "t", "ts"
        )

        fun cleanPageGroup(url: String): String {
            val idx = url.indexOf('#')
            return if (idx != -1) url.substring(0, idx) else url
        }

        fun isSegmentUrl(url: String, path: String): Boolean {
            val pathLower = path.lowercase()
            if (SEGMENT_EXTENSIONS.any { pathLower.endsWith(it) }) return true
            val urlLower = url.lowercase()
            return urlLower.contains("/seg-") || urlLower.contains("/segment") || urlLower.contains("videoplayback")
        }

        fun isNewPipeStreamPage(url: String): Boolean {
            return try {
                val service = NewPipe.getServiceByUrl(url)
                service.getLinkTypeByUrl(url) == StreamingService.LinkType.STREAM
            } catch (_: Exception) {
                val u = Uri.parse(url)
                val host = u.host?.lowercase() ?: ""
                if (host.contains("youtube.com") || host.contains("youtu.be")) {
                    val path = u.path ?: ""
                    path.contains("/watch") || path.contains("/shorts/") || host == "youtu.be"
                } else false
            }
        }

        /**
         * Key calculation (§3.4): origin + path + sorted non-volatile query params.
         */
        fun generateKey(urlString: String): String {
            return try {
                val uri = URI(urlString)
                val base = "${uri.scheme}://${uri.host ?: ""}${if (uri.port != -1) ":${uri.port}" else ""}${uri.path ?: ""}"
                val query = uri.query
                if (query.isNullOrEmpty()) return base

                val pairs = query.split('&')
                    .mapNotNull {
                        val eq = it.indexOf('=')
                        if (eq == -1) null
                        else it.substring(0, eq) to it.substring(eq + 1)
                    }
                    .filter { (k, _) ->
                        val lower = k.lowercase()
                        !VOLATILE_QUERY_PARAMS.contains(lower) && !lower.startsWith("x-amz-")
                    }
                    .sortedBy { it.first }

                if (pairs.isEmpty()) base else "$base?${pairs.joinToString("&") { "${it.first}=${it.second}" }}"
            } catch (_: Exception) {
                urlString
            }
        }
    }
}
