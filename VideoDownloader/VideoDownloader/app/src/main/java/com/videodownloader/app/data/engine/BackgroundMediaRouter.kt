package com.videodownloader.app.data.engine

import android.util.Log
import com.videodownloader.app.data.model.FetchResult
import com.videodownloader.app.data.model.RequestHeaders
import com.videodownloader.app.data.model.StreamFormat
import com.videodownloader.app.data.model.StreamKind
import com.videodownloader.app.data.sniffer.SniffedKind
import kotlinx.coroutines.delay

/**
 * Smart routing for URLs detected by Background Fetching.
 *
 * Routing rules (per user requirement):
 *  • url contains .m3u8/.mpd
 *    → parse with N_m3u8DL-RE (n_m3u8dl_re)
 *    → if failed, fallback to yt-dlp
 *
 *  • domain supported by NewPipe
 *    → parse with NewPipe Extractor
 *    → if failed, fallback to yt-dlp
 *
 *  • domain not supported by NewPipe (except .mpd/.m3u8 url)
 *    → parse with yt-dlp
 *    → if failed, retry (no fallback to other engines)
 */
class BackgroundMediaRouter(
    private val newPipeEngine: NewPipeEngine,
    private val ytDlpEngine: YtDlpEngine,
    private val n3u8Engine: N3u8DlEngine,
    private val downloadRouter: DownloadRouter? = null,
) {
    companion object {
        private const val TAG = "BackgroundMediaRouter"

        private val NEWPIPE_HOST_PATTERNS = listOf(
            "youtube.com", "youtu.be", "m.youtube.com", "music.youtube.com", "hooktube.com",
            "soundcloud.com", "m.soundcloud.com", "bandcamp.com", "media.ccc.de", "peertube",
        )

        private val DIRECT_MEDIA_EXTENSIONS = listOf(
            ".mp4", ".webm", ".mkv", ".m4v", ".mov", ".flv",
            ".m4a", ".mp3", ".aac", ".ogg", ".opus",
        )
    }

    /**
     * Checks if URL contains .m3u8 or .mpd (adaptive streaming manifests).
     */
    fun containsManifest(url: String): Boolean {
        val clean = url.substringBefore('?').substringBefore('#').lowercase()
        return clean.contains(".m3u8") || clean.contains(".mpd") || clean.contains(".ism") ||
                url.contains(".m3u8", ignoreCase = true) || url.contains(".mpd", ignoreCase = true)
    }

    /**
     * Checks if the URL points to a direct progressive media file (.mp4, .webm, etc.).
     */
    fun isDirectMedia(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return DIRECT_MEDIA_EXTENSIONS.any { path.endsWith(it) }
    }

    /**
     * Checks if the domain is natively supported by NewPipe Extractor
     * (YouTube, SoundCloud, Bandcamp, PeerTube, media.ccc.de).
     */
    fun isNewPipeSupported(url: String): Boolean {
        val host = runCatching {
            android.net.Uri.parse(url).host?.lowercase()
        }.getOrNull()

        if (host != null && NEWPIPE_HOST_PATTERNS.any { host.contains(it) }) {
            return true
        }

        return try {
            NewPipeEngine.ensureInitialized()
            org.schabi.newpipe.extractor.NewPipe.getServiceByUrl(url) != null
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Fetches stream info for a detected URL using background fetching routing rules.
     *
     * @param url       The detected video URL
     * @param headers   Captured request headers (Cookie, Referer, Origin, UA)
     * @param kind      Optional sniffed kind (HLS, DASH, PROGRESSIVE) from network sniffer
     */
    suspend fun fetch(
        url: String,
        headers: RequestHeaders,
        kind: SniffedKind? = null,
    ): RouteResult {
        if (downloadRouter != null) {
            return downloadRouter.fetch(url, headers)
        }
        // 1. url contains .m3u8/.mpd parse with n_m3u8dl_re ----> if failed fallback to yt-dlp
        if (kind?.isManifest == true || containsManifest(url)) {
            return parseManifest(url, headers)
        }

        // 2. if domain supported by newpipe parse with newpipe extractor -----> if failed fallback to yt-dlp
        if (isNewPipeSupported(url)) {
            return parseNewPipeSupported(url, headers)
        }

        // 3. if domain not supported by newpipe then parse with yt-dlp (except .mpd/.m3u8 url) ---> if fail retry (no fallback)
        return parseWithYtDlpRetry(url, headers)
    }

    /**
     * Rule: url contains .m3u8/.mpd -> parse with N_m3u8DL-RE -> if failed fallback to yt-dlp
     */
    private suspend fun parseManifest(
        url: String,
        headers: RequestHeaders,
    ): RouteResult {
        Log.i(TAG, "Manifest detected (.m3u8/.mpd), routing to N_m3u8DL-RE: $url")
        val n3u8Result = try {
            n3u8Engine.probeManifest(url, headers)
        } catch (e: Exception) {
            Log.w(TAG, "N_m3u8DL-RE manifest probe threw exception: ${e.message}")
            RouteResult.ExtractorError(e.message ?: "N_m3u8DL-RE error")
        }

        if (n3u8Result.hasStreams() && n3u8Result is RouteResult.Fetched) {
            Log.i(TAG, "N_m3u8DL-RE manifest extraction succeeded: $url")
            val synth = synthesizeMixStreams(
                n3u8Result.result.videoOnlyStreams,
                n3u8Result.result.audioOnlyStreams,
                n3u8Result.result.mixStreams,
            )
            return RouteResult.Fetched(n3u8Result.result.copy(mixStreams = synth))
        }

        Log.w(TAG, "N_m3u8DL-RE probe failed or empty, falling back to yt-dlp for manifest: $url")
        val ytResult = try {
            ytDlpEngine.extract(url, headers)
        } catch (e: Exception) {
            Log.w(TAG, "yt-dlp manifest fallback threw exception: ${e.message}")
            RouteResult.ExtractorError(e.message ?: "yt-dlp error")
        }

        if (ytResult.hasStreams() && ytResult is RouteResult.Fetched) {
            Log.i(TAG, "yt-dlp manifest fallback succeeded: $url")
            val synth = synthesizeMixStreams(
                ytResult.result.videoOnlyStreams,
                ytResult.result.audioOnlyStreams,
                ytResult.result.mixStreams,
            )
            return RouteResult.Fetched(ytResult.result.copy(mixStreams = synth))
        }

        // Fallback for direct manifest URLs on environments where native probing binary fails (e.g. x86_64 emulator)
        if (containsManifest(url)) {
            Log.w(TAG, "Both engines failed to probe manifest; synthesizing adaptive stream format: $url")
            val isHls = url.contains(".m3u8", ignoreCase = true)
            val label = if (isHls) "HLS" else "DASH"
            val stream = StreamFormat(
                id = "manifest_direct",
                kind = StreamKind.MIX,
                qualityLabel = label,
                codec = "video/audio",
                container = "mp4",
                estimatedSizeBytes = null,
                directUrl = url,
                isAdaptiveManifest = true,
            )
            return RouteResult.Fetched(
                FetchResult(
                    sourceUrl = url,
                    pageTitle = url.substringBefore('?').substringAfterLast('/').ifBlank { "Stream ($label)" },
                    thumbnailUrl = null,
                    mixStreams = listOf(stream),
                    videoOnlyStreams = emptyList(),
                    audioOnlyStreams = emptyList(),
                    subtitles = emptyList(),
                    headers = headers,
                )
            )
        }

        return if (n3u8Result is RouteResult.Fetched) n3u8Result else ytResult
    }

    /**
     * Rule: if domain supported by newpipe parse with newpipe extractor -----> if failed fallback to yt-dlp
     */
    private suspend fun parseNewPipeSupported(
        url: String,
        headers: RequestHeaders,
    ): RouteResult {
        Log.i(TAG, "NewPipe-supported domain, trying NewPipe Extractor first: $url")
        val npResult = try {
            newPipeEngine.extract(url, headers)
        } catch (e: Exception) {
            Log.w(TAG, "NewPipe extraction threw exception: ${e.message}")
            RouteResult.ExtractorError(e.message ?: "NewPipe extraction error")
        }

        if (npResult.hasStreams() && npResult is RouteResult.Fetched) {
            Log.i(TAG, "NewPipe extraction succeeded: $url")
            val synth = synthesizeMixStreams(
                npResult.result.videoOnlyStreams,
                npResult.result.audioOnlyStreams,
                npResult.result.mixStreams,
            )
            return RouteResult.Fetched(npResult.result.copy(mixStreams = synth))
        }

        Log.w(TAG, "NewPipe extraction failed or returned no streams, falling back to yt-dlp: $url")
        val ytResult = try {
            ytDlpEngine.extract(url, headers)
        } catch (e: Exception) {
            Log.w(TAG, "yt-dlp fallback threw exception: ${e.message}")
            RouteResult.ExtractorError(e.message ?: "yt-dlp fallback error")
        }

        if (ytResult.hasStreams() && ytResult is RouteResult.Fetched) {
            Log.i(TAG, "yt-dlp fallback succeeded: $url")
            val synth = synthesizeMixStreams(
                ytResult.result.videoOnlyStreams,
                ytResult.result.audioOnlyStreams,
                ytResult.result.mixStreams,
            )
            return RouteResult.Fetched(ytResult.result.copy(mixStreams = synth))
        }

        return if (npResult is RouteResult.Fetched) npResult else ytResult
    }

    /**
     * Rule: if domain not supported by newpipe then parse with yt-dlp (except .mpd/.m3u8 url) ---> if fail retry (no fallback)
     */
    private suspend fun parseWithYtDlpRetry(
        url: String,
        headers: RequestHeaders,
        maxRetries: Int = 2,
    ): RouteResult {
        Log.i(TAG, "Non-NewPipe domain, parsing with yt-dlp (maxRetries=$maxRetries, no fallback): $url")
        var ytResult: RouteResult = RouteResult.ExtractorError("yt-dlp not executed")
        var attempt = 0

        while (attempt <= maxRetries) {
            attempt++
            Log.i(TAG, "yt-dlp extraction attempt $attempt/${maxRetries + 1} for: $url")
            ytResult = try {
                ytDlpEngine.extract(url, headers)
            } catch (e: Exception) {
                Log.w(TAG, "yt-dlp attempt $attempt threw exception: ${e.message}")
                RouteResult.ExtractorError(e.message ?: "yt-dlp extraction error")
            }

            if (ytResult.hasStreams() && ytResult is RouteResult.Fetched) {
                Log.i(TAG, "yt-dlp extraction succeeded on attempt $attempt: $url")
                val synth = synthesizeMixStreams(
                    ytResult.result.videoOnlyStreams,
                    ytResult.result.audioOnlyStreams,
                    ytResult.result.mixStreams,
                )
                return RouteResult.Fetched(ytResult.result.copy(mixStreams = synth))
            }

            Log.w(TAG, "yt-dlp attempt $attempt failed for $url: $ytResult")
            if (attempt <= maxRetries) {
                delay(attempt * 500L) // Backoff: 500ms, 1000ms
            }
        }

        // Direct media (.mp4, .webm, .mkv) fallback if yt-dlp binary cannot run on current CPU architecture (e.g. x86_64 emulator)
        if (isDirectMedia(url)) {
            Log.w(TAG, "yt-dlp failed after $maxRetries retries for direct progressive media; synthesizing stream format: $url")
            return synthesizeDirectMediaResult(url, headers)
        }

        // No fallback to NewPipe or other engines per user requirement
        Log.e(TAG, "yt-dlp failed after all $maxRetries retries for $url with no fallback: $ytResult")
        return ytResult
    }

    private fun synthesizeDirectMediaResult(url: String, headers: RequestHeaders): RouteResult {
        val fileName = url.substringBefore('?').substringAfterLast('/').ifBlank { "video.mp4" }
        val ext = fileName.substringAfterLast('.', "mp4")
        val stream = StreamFormat(
            id = "direct",
            kind = StreamKind.MIX,
            qualityLabel = ext.uppercase(),
            codec = "video/audio",
            container = ext,
            estimatedSizeBytes = null,
            directUrl = url,
        )
        return RouteResult.Fetched(
            FetchResult(
                sourceUrl = url,
                pageTitle = fileName,
                thumbnailUrl = null,
                mixStreams = listOf(stream),
                videoOnlyStreams = emptyList(),
                audioOnlyStreams = emptyList(),
                subtitles = emptyList(),
                headers = headers,
            )
        )
    }

    private fun RouteResult.hasStreams(): Boolean {
        if (this !is RouteResult.Fetched) return false
        return result.mixStreams.isNotEmpty() ||
                result.videoOnlyStreams.isNotEmpty() ||
                result.audioOnlyStreams.isNotEmpty()
    }
}
