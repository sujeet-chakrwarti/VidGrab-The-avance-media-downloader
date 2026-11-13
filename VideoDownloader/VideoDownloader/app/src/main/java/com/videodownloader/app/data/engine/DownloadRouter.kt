package com.videodownloader.app.data.engine

import android.util.Log
import com.videodownloader.app.data.model.FetchResult
import com.videodownloader.app.data.model.RequestHeaders
import com.videodownloader.app.data.model.StreamFormat
import com.videodownloader.app.data.model.StreamKind
import com.videodownloader.app.data.model.StreamSelection
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

sealed class RouteResult {
    data class Fetched(val result: FetchResult) : RouteResult()
    object UnrecognizedLink : RouteResult()       // §7 "Couldn't recognize this link"
    object EmptyFormatList : RouteResult()        // §7 "No downloadable streams found"
    data class ExtractorError(val rawMessage: String) : RouteResult() // surfaced verbatim, §7
}

private val MANIFEST_EXTENSIONS = listOf(".m3u8", ".mpd", ".ism")
private val DIRECT_MEDIA_EXTENSIONS = listOf(".mp4", ".webm", ".mkv", ".m4a", ".mp3", ".aac")

/** Extracts numeric bitrate in kbps from quality label (e.g. "160kbps" -> 160, "128 kbps" -> 128) */
fun getAudioBitrate(stream: StreamFormat): Int {
    val qMatch = Regex("(\\d+)").find(stream.qualityLabel)?.groupValues?.get(1)?.toIntOrNull()
    if (qMatch != null && qMatch > 0) return qMatch
    return 0
}

/**
 * Synthesizes video+audio pairings for each distinct video resolution (§4.3 "virtual mix" rule).
 * Avoids capping Mix at low-res muxed streams (e.g. 360p).
 */
fun synthesizeMixStreams(
    videoOnlyStreams: List<StreamFormat>,
    audioOnlyStreams: List<StreamFormat>,
    existingMix: List<StreamFormat> = emptyList(),
): List<StreamFormat> {
    val bestAudio = audioOnlyStreams.maxWithOrNull(
        compareBy<StreamFormat> { getAudioBitrate(it) }
            .thenBy { it.estimatedSizeBytes ?: 0L }
    ) ?: audioOnlyStreams.firstOrNull()

    val realMix = existingMix.filter { !it.isSynthesized }
    val existingRealResolutions = realMix
        .map { it.effectiveResolutionPx.takeIf { r -> r > 0 } ?: Regex("(\\d{3,4})p").find(it.qualityLabel)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
        .filter { it > 0 }
        .toSet()

    if (bestAudio == null) {
        return realMix.sortedByDescending { it.effectiveResolutionPx }
    }

    val synthesized = videoOnlyStreams
        .filter { it.effectiveResolutionPx > 0 }
        .groupBy { it.effectiveResolutionPx }
        .filterKeys { it !in existingRealResolutions }
        .mapNotNull { (_, streams) ->
            // Prefer mp4 container for player compatibility
            val videoStream = streams.find { it.container.equals("mp4", ignoreCase = true) }
                ?: streams.firstOrNull()
                ?: return@mapNotNull null

            val directUrl = if (videoStream.directUrl.isNotEmpty() && bestAudio.directUrl.isNotEmpty()) {
                "${videoStream.directUrl}:::${bestAudio.directUrl}:::${videoStream.container}:::${bestAudio.container}"
            } else {
                videoStream.directUrl.ifEmpty { bestAudio.directUrl }
            }

            val cleanQuality = videoStream.qualityLabel.replace(" (auto-merged)", "").trim()
            val combinedSize = if (videoStream.estimatedSizeBytes != null && bestAudio.estimatedSizeBytes != null) {
                videoStream.estimatedSizeBytes + bestAudio.estimatedSizeBytes
            } else {
                videoStream.estimatedSizeBytes ?: bestAudio.estimatedSizeBytes
            }

            StreamFormat(
                id = "synth_${videoStream.id}+${bestAudio.id}",
                kind = StreamKind.MIX,
                qualityLabel = "$cleanQuality (auto-merged)",
                codec = "${videoStream.codec.substringBefore('/')} / ${bestAudio.codec.substringAfter('/')}",
                container = if (videoStream.container == "mp4" && bestAudio.container in listOf("m4a", "aac")) "mp4" else "mkv",
                estimatedSizeBytes = combinedSize,
                isSynthesized = true,
                effectiveResolutionPx = videoStream.effectiveResolutionPx,
                directUrl = directUrl,
                isAdaptiveManifest = videoStream.isAdaptiveManifest,
            )
        }

    return (existingMix.filter { !it.isSynthesized } + synthesized)
        .sortedByDescending { it.effectiveResolutionPx }
}

/**
 * Implements the routing table from §2.1:
 *   page URL              -> yt-dlp extractor resolves to a format list
 *   direct adaptive URL   -> N_m3u8DL-RE
 *   direct progressive URL-> yt-dlp's own downloader
 *
 * Falls back to NewPipe Extractor when yt-dlp can't run (e.g. on x86_64
 * emulators where the ARM64 Python interpreter fails to load).
 */
class DownloadRouter(
    private val ytDlpEngine: YtDlpEngine,
    private val n3u8Engine: N3u8DlEngine,
    private val ffmpegRemuxer: FfmpegRemuxer,
    private val newPipeEngine: NewPipeEngine,
) {
    companion object {
        private const val TAG = "DownloadRouter"
        private val NEWPIPE_HOST_PATTERNS = listOf(
            "youtube.com", "youtu.be", "m.youtube.com", "music.youtube.com", "hooktube.com",
            "soundcloud.com", "m.soundcloud.com", "bandcamp.com", "media.ccc.de", "peertube",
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
     * Checks if the given URL is natively supported by NewPipe Extractor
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

    fun classifyUrl(url: String): UrlKind {
        val lower = url.substringBefore('?').lowercase()
        return when {
            MANIFEST_EXTENSIONS.any { lower.endsWith(it) } || containsManifest(url) -> UrlKind.ADAPTIVE_MANIFEST
            DIRECT_MEDIA_EXTENSIONS.any { lower.endsWith(it) } -> UrlKind.DIRECT_PROGRESSIVE
            else -> UrlKind.PAGE_URL
        }
    }

    /**
     * Unified URL Parsing Rule (Applies to shared URL, detected URL, and pasted URL):
     *
     * 1. url contains .m3u8/.mpd
     *    -> parse with N_m3u8DL-RE
     *    -> if failed, fallback to yt-dlp
     *
     * 2. if domain supported by NewPipe
     *    -> parse with NewPipe Extractor
     *    -> if failed, fallback to yt-dlp
     *
     * 3. if domain not supported by NewPipe (except .mpd/.m3u8 url)
     *    -> parse with yt-dlp
     *    -> if failed, retry with backoff (max 2 retries, no fallback)
     */
    suspend fun fetch(url: String, headers: RequestHeaders, forceDirect: Boolean = false): RouteResult {
        if (forceDirect && isDirectMedia(url)) {
            return synthesizeDirectMediaResult(url, headers)
        }

        // 1. url contains .m3u8/.mpd parse with n_m3u8dl_re ----> if failed fallback to yt-dlp
        if (containsManifest(url)) {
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

        // Fallback for direct manifest URLs on environments where native probing binary fails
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

        // Direct media (.mp4, .webm, .mkv) fallback if yt-dlp binary cannot run on current CPU architecture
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

    /** Dispatches an already-selected format set to the correct engine(s) + optional remux. */
    suspend fun startDownload(
        downloadId: String,
        title: String = "",
        selection: StreamSelection,
        headers: RequestHeaders,
        outputDir: String,
        threadCount: Int,
        onProgress: (percent: Int, speedBps: Long, etaSec: Long?) -> Unit,
    ): DownloadOutcome = coroutineScope {
        val streamsToFetch = mutableListOf<StreamFormat>()

        if (selection.mix?.isSynthesized == true) {
            val mix = selection.mix
            val idStr = mix.id.removePrefix("synth_")
            val parts = if (idStr.contains(":::")) idStr.split(":::") else if (idStr.contains("+")) idStr.split("+") else idStr.split("_")
            val videoId = parts.getOrNull(0) ?: ""
            val audioId = parts.getOrNull(1) ?: ""

            val urlParts = if (mix.directUrl.contains(":::")) mix.directUrl.split(":::") else emptyList()
            val videoUrl = urlParts.getOrNull(0) ?: ""
            val audioUrl = urlParts.getOrNull(1) ?: ""
            val videoContainer = urlParts.getOrNull(2) ?: if (mix.container == "mp4") "mp4" else "webm"
            val audioContainer = urlParts.getOrNull(3) ?: if (mix.container == "mp4") "m4a" else "webm"

            if (videoId.isNotEmpty()) {
                streamsToFetch.add(
                    mix.copy(
                        id = videoId,
                        directUrl = videoUrl,
                        container = videoContainer,
                        isSynthesized = false,
                        kind = StreamKind.VIDEO_ONLY
                    )
                )
            }
            if (audioId.isNotEmpty()) {
                streamsToFetch.add(
                    mix.copy(
                        id = audioId,
                        directUrl = audioUrl,
                        container = audioContainer,
                        isSynthesized = false,
                        kind = StreamKind.AUDIO_ONLY
                    )
                )
            }
        } else {
            selection.mix?.let { streamsToFetch.add(it) }
        }

        selection.video?.let { streamsToFetch.add(it) }
        streamsToFetch.addAll(selection.audio)

        val deferredParts = streamsToFetch.map { stream ->
            async {
                // If stream has a direct URL, download directly using parallel chunk downloader with user thread setting
                if (stream.directUrl.isNotEmpty() && !stream.isAdaptiveManifest) {
                    newPipeEngine.download(downloadId, stream, headers, outputDir, threadCount, onProgress)
                } else if (stream.isAdaptiveManifest) {
                    n3u8Engine.download(stream, headers, outputDir, threadCount, onProgress)
                } else {
                    ytDlpEngine.download(downloadId, stream, headers, outputDir, threadCount, onProgress)
                }
            }
        }

        val downloadedParts = mutableListOf<String>()
        for (deferred in deferredParts) {
            when (val enginePath = deferred.await()) {
                is EngineDownloadResult.Success -> downloadedParts += enginePath.filePath
                is EngineDownloadResult.Failure -> return@coroutineScope DownloadOutcome.Failure(enginePath.message)
            }
        }

        val targetContainer = when {
            selection.mix != null -> selection.mix.container
            selection.video != null -> selection.video.container
            selection.audio.isNotEmpty() -> selection.audio.first().container
            else -> "mp4"
        }

        ffmpegRemuxer.remux(
            inputPaths = downloadedParts,
            outputDir = outputDir,
            preferredTitle = title,
            targetContainer = targetContainer,
        )
    }
}

enum class UrlKind { PAGE_URL, DIRECT_PROGRESSIVE, ADAPTIVE_MANIFEST }

sealed class EngineDownloadResult {
    data class Success(val filePath: String) : EngineDownloadResult()
    data class Failure(val message: String) : EngineDownloadResult()
}

sealed class DownloadOutcome {
    data class Success(val filePath: String) : DownloadOutcome()
    data class Failure(val message: String) : DownloadOutcome()
}
