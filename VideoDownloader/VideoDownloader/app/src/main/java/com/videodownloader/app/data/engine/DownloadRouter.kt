package com.videodownloader.app.data.engine

import android.util.Log
import com.videodownloader.app.data.model.FetchResult
import com.videodownloader.app.data.model.RequestHeaders
import com.videodownloader.app.data.model.StreamFormat
import com.videodownloader.app.data.model.StreamKind
import com.videodownloader.app.data.model.StreamSelection
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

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
    }

    fun classifyUrl(url: String): UrlKind {
        val lower = url.substringBefore('?').lowercase()
        return when {
            MANIFEST_EXTENSIONS.any { lower.endsWith(it) } -> UrlKind.ADAPTIVE_MANIFEST
            DIRECT_MEDIA_EXTENSIONS.any { lower.endsWith(it) } -> UrlKind.DIRECT_PROGRESSIVE
            else -> UrlKind.PAGE_URL
        }
    }

    suspend fun fetch(url: String, headers: RequestHeaders, forceDirect: Boolean = false): RouteResult {
        val kind = if (forceDirect) UrlKind.DIRECT_PROGRESSIVE else classifyUrl(url)
        return when (kind) {
            UrlKind.PAGE_URL -> extractWithFallback(url, headers)
            UrlKind.DIRECT_PROGRESSIVE -> extractWithFallback(url, headers)
            UrlKind.ADAPTIVE_MANIFEST -> n3u8Engine.probeManifest(url, headers)
        }
    }

    /**
     * Checks if the given URL is natively supported by NewPipe Extractor
     * (YouTube, SoundCloud, Bandcamp, PeerTube, media.ccc.de).
     * These services run via NewPipe in 1-2 seconds directly on ART with zero Python overhead.
     */
    fun isNewPipeSupported(url: String): Boolean {
        val host = runCatching {
            android.net.Uri.parse(url).host?.lowercase()
        }.getOrNull() ?: return false
        return host.contains("youtube.com") ||
                host.contains("youtu.be") ||
                host.contains("soundcloud.com") ||
                host.contains("bandcamp.com") ||
                host.contains("media.ccc.de") ||
                host.contains("peertube")
    }

    /**
     * Smart Fast-Path Routing:
     * - For NewPipe-supported services (YouTube, etc.), run NewPipe Extractor FIRST.
     *   This completes in ~1 second with full resolutions (4K, 1080p, 720p, audio, subtitles).
     *   Falls back to yt-dlp only if NewPipe encounters an error or empty streams.
     *
     * - For non-NewPipe sites (1000+ sites like Instagram, TikTok, Twitter/X, Reddit, Facebook, etc.),
     *   run yt-dlp first, then fall back to NewPipe if needed.
     */
    private suspend fun extractWithFallback(url: String, headers: RequestHeaders): RouteResult {
        if (isNewPipeSupported(url)) {
            Log.i(TAG, "Fast-path: Routing to NewPipe Extractor for supported service: $url")
            val npResult = newPipeEngine.extract(url, headers)
            if (npResult is RouteResult.Fetched) {
                val fetched = npResult.result
                if (fetched.mixStreams.isNotEmpty() || fetched.videoOnlyStreams.isNotEmpty() || fetched.audioOnlyStreams.isNotEmpty()) {
                    Log.i(TAG, "NewPipe fast extraction completed in ~1s!")
                    return npResult
                }
            }
            Log.w(TAG, "NewPipe fast extraction yielded no streams, falling back to yt-dlp: $npResult")
            val ytResult = ytDlpEngine.extract(url, headers)
            if (ytResult is RouteResult.Fetched) {
                val synthesizedMix = synthesizeMixStreams(ytResult.result.videoOnlyStreams, ytResult.result.audioOnlyStreams, ytResult.result.mixStreams)
                return RouteResult.Fetched(ytResult.result.copy(mixStreams = synthesizedMix))
            }
            return if (npResult is RouteResult.Fetched) npResult else ytResult
        }

        // For 1000+ other sites (Instagram, TikTok, Twitter/X, Reddit, Facebook, etc.)
        Log.i(TAG, "Routing to yt-dlp for multi-platform URL: $url")
        val ytResult = ytDlpEngine.extract(url, headers)

        if (ytResult is RouteResult.Fetched) {
            val fetched = ytResult.result
            val hasHighQuality = fetched.videoOnlyStreams.any { it.effectiveResolutionPx >= 720 }
                    || fetched.mixStreams.any { it.effectiveResolutionPx >= 720 }

            if (!hasHighQuality || fetched.videoOnlyStreams.isEmpty()) {
                Log.w(TAG, "yt-dlp returned only low-quality streams, checking NewPipe supplemental")
                try {
                    val npResult = newPipeEngine.extract(url, headers)
                    if (npResult is RouteResult.Fetched) {
                        return RouteResult.Fetched(mergeResults(fetched, npResult.result))
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "NewPipe supplemental extraction failed: ${e.message}")
                }
            }

            val synthesizedMix = synthesizeMixStreams(fetched.videoOnlyStreams, fetched.audioOnlyStreams, fetched.mixStreams)
            return RouteResult.Fetched(fetched.copy(mixStreams = synthesizedMix))
        }

        // If yt-dlp failed, try NewPipe as fallback
        Log.w(TAG, "yt-dlp failed, trying NewPipe Extractor as fallback")
        val newPipeResult = newPipeEngine.extract(url, headers)
        return if (newPipeResult is RouteResult.Fetched) {
            newPipeResult
        } else {
            ytResult
        }
    }

    /**
     * Merges yt-dlp results with NewPipe results, taking the best of both.
     * yt-dlp results are preferred for muxed streams; NewPipe supplements
     * with video-only and audio-only streams if yt-dlp is missing them.
     */
    private fun mergeResults(primary: FetchResult, supplemental: FetchResult): FetchResult {
        val existingVideoResolutions = primary.videoOnlyStreams.map { it.effectiveResolutionPx }.toSet()
        val existingAudioBitrates = primary.audioOnlyStreams.map { it.qualityLabel }.toSet()

        // Add NewPipe video-only streams that aren't already in yt-dlp results
        val additionalVideo = supplemental.videoOnlyStreams.filter {
            it.effectiveResolutionPx !in existingVideoResolutions
        }
        // Add NewPipe audio-only streams that aren't already in yt-dlp results
        val additionalAudio = supplemental.audioOnlyStreams.filter {
            it.qualityLabel !in existingAudioBitrates
        }

        val mergedVideoOnly = (primary.videoOnlyStreams + additionalVideo)
            .sortedByDescending { it.effectiveResolutionPx }
        val mergedAudioOnly = (primary.audioOnlyStreams + additionalAudio)
            .sortedWith(
                compareByDescending<StreamFormat> { getAudioBitrate(it) }
                    .thenByDescending { it.estimatedSizeBytes ?: 0L }
            )

        // Combine all real mux streams and synthesize mix for all resolutions
        val allRealMix = (primary.mixStreams + supplemental.mixStreams).filter { !it.isSynthesized }
        val mergedMix = synthesizeMixStreams(mergedVideoOnly, mergedAudioOnly, allRealMix)

        return primary.copy(
            pageTitle = primary.pageTitle ?: supplemental.pageTitle,
            thumbnailUrl = primary.thumbnailUrl ?: supplemental.thumbnailUrl,
            mixStreams = mergedMix,
            videoOnlyStreams = mergedVideoOnly,
            audioOnlyStreams = mergedAudioOnly,
        )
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
