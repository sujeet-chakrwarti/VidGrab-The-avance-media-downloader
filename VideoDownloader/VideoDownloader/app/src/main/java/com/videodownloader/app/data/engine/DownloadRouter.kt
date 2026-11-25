package com.videodownloader.app.data.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.videodownloader.app.data.model.FetchResult
import com.videodownloader.app.data.model.RequestHeaders
import com.videodownloader.app.data.model.StreamFormat
import com.videodownloader.app.data.model.StreamKind
import com.videodownloader.app.data.model.StreamSelection
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.schabi.newpipe.extractor.NewPipe
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.random.Random

sealed class RouteResult {
    data class Fetched(val result: FetchResult) : RouteResult()
    object UnrecognizedLink : RouteResult()       // §7 "Couldn't recognize this link"
    object EmptyFormatList : RouteResult()        // §7 "No downloadable streams found"
    object NoInternet : RouteResult()             // §7 "No internet connection"
    data class ExpiredLink(val rawMessage: String) : RouteResult() // HTTP 403/410 (§4.5, §4.9)
    data class PermanentError(
        val rawMessage: String,
        val isSignInOrAgeGate: Boolean = false,
    ) : RouteResult()                             // §7 "Can't download this video"
    data class ExtractorError(val rawMessage: String) : RouteResult() // §7 "Couldn't read this video"
}

private val DIRECT_MEDIA_EXTENSIONS = listOf(".mp4", ".m4v", ".webm", ".mkv", ".mov", ".flv", ".3gp", ".mp3", ".m4a", ".aac", ".ogg", ".opus", ".wav", ".flac")

/** Extracts numeric bitrate in kbps from quality label or bitrateBps. */
fun getAudioBitrateKbps(stream: StreamFormat): Int {
    if (stream.bitrateBps > 0) return (stream.bitrateBps / 1000L).toInt()
    val qMatch = Regex("(\\d+)").find(stream.qualityLabel)?.groupValues?.get(1)?.toIntOrNull()
    return qMatch ?: 0
}

/**
 * Synthesizes video+audio pairings for each distinct video resolution (§4.3 "virtual mix" rule):
 * - Synthesized ONLY for resolutions where no real Mix stream exists.
 * - Uses best audio-only stream: highest bitrate; with multiAudio off, default-language track.
 * - One pair per resolution: prefer H.264/MP4 if available, else highest bitrate.
 * - Sorted by effective resolution descending.
 */
fun synthesizeMixStreams(
    videoOnlyStreams: List<StreamFormat>,
    audioOnlyStreams: List<StreamFormat>,
    existingMix: List<StreamFormat> = emptyList(),
    multiAudioEnabled: Boolean = false,
): List<StreamFormat> {
    val realMix = existingMix.filter { !it.isSynthesized }
    val existingRealResolutions = realMix
        .map {
            it.effectiveResolutionPx.takeIf { r -> r > 0 }
                ?: Regex("(\\d{3,4})p").find(it.qualityLabel)?.groupValues?.get(1)?.toIntOrNull()
                ?: 0
        }
        .filter { it > 0 }
        .toSet()

    val audioCandidates = if (!multiAudioEnabled) {
        val defaults = audioOnlyStreams.filter { it.isDefaultLanguage }
        defaults.ifEmpty { audioOnlyStreams }
    } else {
        audioOnlyStreams
    }

    val bestAudio = audioCandidates.maxWithOrNull(
        compareBy<StreamFormat> { getAudioBitrateKbps(it) }
            .thenBy { it.estimatedSizeBytes ?: 0L }
    ) ?: audioOnlyStreams.firstOrNull()

    if (bestAudio == null) {
        return realMix.sortedByDescending { it.effectiveResolutionPx }
    }

    val synthesized = videoOnlyStreams
        .filter { it.effectiveResolutionPx > 0 }
        .groupBy { it.effectiveResolutionPx }
        .filterKeys { it !in existingRealResolutions }
        .mapNotNull { (_, streams) ->
            // §4.3: Prefer one that fits MP4 (H.264) when there is one, otherwise highest bitrate
            val mp4H264 = streams.filter {
                it.container.equals("mp4", ignoreCase = true) &&
                    (it.codec.contains("avc", ignoreCase = true) ||
                        it.codec.contains("h264", ignoreCase = true) ||
                        it.codec.contains("h.264", ignoreCase = true))
            }
            val videoStream = (mp4H264.ifEmpty { streams }).maxWithOrNull(
                compareBy<StreamFormat> { it.bitrateBps }
                    .thenBy { it.estimatedSizeBytes ?: 0L }
            ) ?: return@mapNotNull null

            val directUrl = if (videoStream.directUrl.isNotEmpty() && bestAudio.directUrl.isNotEmpty()) {
                "${videoStream.directUrl}:::${bestAudio.directUrl}:::${videoStream.container}:::${bestAudio.container}"
            } else {
                videoStream.directUrl.ifEmpty { bestAudio.directUrl }
            }

            val cleanQuality = videoStream.qualityLabel.replace(Regex("(?i)\\s*\\(auto-merged\\)"), "").trim()
            val combinedSize = if (videoStream.estimatedSizeBytes != null && bestAudio.estimatedSizeBytes != null) {
                videoStream.estimatedSizeBytes + bestAudio.estimatedSizeBytes
            } else {
                videoStream.estimatedSizeBytes ?: bestAudio.estimatedSizeBytes
            }

            val videoFitsMp4 = videoStream.container.equals("mp4", ignoreCase = true) &&
                !videoStream.codec.contains("av01", ignoreCase = true) &&
                !videoStream.codec.contains("vp9", ignoreCase = true)
            val audioFitsMp4 = bestAudio.container.lowercase() in listOf("m4a", "aac", "mp4")
            val container = if (videoFitsMp4 && audioFitsMp4) "mp4" else "mkv"

            val vCodec = formatFriendlyCodec(videoStream.codec.substringBefore('/').trim(), videoStream.container)
            val aCodec = formatFriendlyCodec(bestAudio.codec.substringAfter('/').trim(), bestAudio.container)

            StreamFormat(
                id = "synth_${videoStream.id}+${bestAudio.id}",
                kind = StreamKind.MIX,
                qualityLabel = "$cleanQuality (auto-merged)",
                codec = "$vCodec · $aCodec",
                container = container,
                estimatedSizeBytes = combinedSize,
                isSynthesized = true,
                effectiveResolutionPx = videoStream.effectiveResolutionPx,
                bitrateBps = videoStream.bitrateBps + bestAudio.bitrateBps,
                directUrl = directUrl,
                isAdaptiveManifest = videoStream.isAdaptiveManifest,
            )
        }

    return (realMix + synthesized)
        .sortedByDescending { it.effectiveResolutionPx }
}

private fun formatFriendlyCodec(raw: String, container: String): String {
    val low = raw.lowercase()
    return when {
        low.contains("avc") || low.contains("h264") || low.contains("h.264") -> "H.264"
        low.contains("hev") || low.contains("hvc") || low.contains("h265") -> "H.265"
        low.contains("vp9") || low.contains("vp09") -> "VP9"
        low.contains("av01") || low.contains("av1") -> "AV1"
        low.contains("mp4a") || low.contains("aac") -> "AAC"
        low.contains("opus") -> "OPUS"
        low.contains("vorbis") -> "Vorbis"
        raw == "-" || raw.isBlank() -> if (container == "mp4") "H.264" else container.uppercase()
        else -> raw
    }
}

/**
 * Implements the unified §2.1 Download Router shared by Home Fetch, Share Quick Download,
 * Browser Videos-found / Fetch this page, and Detected cards.
 */
class DownloadRouter(
    private val context: Context,
    private val ytDlpEngine: YtDlpEngine,
    private val n3u8Engine: N3u8DlEngine,
    private val ffmpegRemuxer: FfmpegRemuxer,
    private val newPipeEngine: NewPipeEngine,
) {
    companion object {
        private const val TAG = "DownloadRouter"
        private const val N3U8_PARSE_TIMEOUT_MS = 30_000L
        private const val NEWPIPE_PARSE_TIMEOUT_MS = 20_000L
        private const val YTDLP_PARSE_TIMEOUT_MS = 60_000L

        fun isTransientFailure(rawMessage: String): Boolean {
            val m = rawMessage.lowercase()
            return m.contains("timeout") ||
                m.contains("timed out") ||
                m.contains("unable to resolve host") ||
                m.contains("dns") ||
                m.contains("connection reset") ||
                m.contains("econnreset") ||
                m.contains("http 429") ||
                m.contains("429") ||
                m.contains("http error 5") ||
                m.contains("http 5") ||
                m.contains("502") ||
                m.contains("503") ||
                m.contains("504") ||
                m.contains("unable to download webpage")
        }

        fun classifyErrorMessage(rawMessage: String): RouteResult {
            val m = rawMessage.lowercase()
            if (m.contains("http 403") || m.contains("403 forbidden") || m.contains("http 410") || m.contains("410 gone")) {
                return RouteResult.ExpiredLink(rawMessage)
            }
            if (m.contains("unsupported url")) {
                return RouteResult.UnrecognizedLink
            }
            val isSignInOrAge = Regex("\\b(sign[- ]?in|login|cookies?)\\b").containsMatchIn(m) ||
                Regex("\\bage[- ]?(restricted|gated|verif(y|ication)|check)\\b").containsMatchIn(m) ||
                Regex("\\b(confirm|verify) your age\\b").containsMatchIn(m) ||
                m.contains("confirm you're not a bot")
            val isPermanent = isSignInOrAge ||
                m.contains("private video") ||
                Regex("\\bgeo[- ]?(blocked|restricted)\\b").containsMatchIn(m) ||
                m.contains("not available in your country") ||
                Regex("\\b(removed|unavailable|drm|widevine|copyright)\\b").containsMatchIn(m)
            if (isPermanent) {
                return RouteResult.PermanentError(rawMessage, isSignInOrAgeGate = isSignInOrAge)
            }
            if (m.contains("no video formats found") || m.contains("no downloadable streams")) {
                return RouteResult.EmptyFormatList
            }
            return RouteResult.ExtractorError(rawMessage)
        }
    }

    /** §2.1 exact rule: Case-insensitive substring test for `.m3u8` or `.mpd` on full URL string. */
    fun containsManifest(url: String): Boolean {
        return url.contains(".m3u8", ignoreCase = true) || url.contains(".mpd", ignoreCase = true)
    }

    fun isDirectMedia(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return DIRECT_MEDIA_EXTENSIONS.any { path.endsWith(it) }
    }

    /** §2.1 exact rule: `NewPipe.getServiceByUrl(url)` returns a service; exception means not supported. */
    fun isNewPipeSupported(url: String): Boolean {
        return try {
            NewPipeEngine.ensureInitialized()
            NewPipe.getServiceByUrl(url) != null
        } catch (_: Exception) {
            false
        }
    }

    fun isNetworkAvailable(): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    suspend fun fetch(
        url: String,
        headers: RequestHeaders,
        forceDirect: Boolean = false,
        maxRetries: Int = 2,
        multiAudioEnabled: Boolean = false,
        onRetry: ((attempt: Int, maxRetries: Int) -> Unit)? = null,
    ): RouteResult {
        if (!isNetworkAvailable()) {
            return RouteResult.NoInternet
        }

        if (forceDirect) {
            return synthesizeDirectMediaResult(url, headers)
        }

        // 1. Contains .m3u8 or .mpd -> N_m3u8DL-RE -> fallback yt-dlp (1 attempt, no retry)
        if (containsManifest(url)) {
            return parseManifest(url, headers, multiAudioEnabled)
        }

        // 2. Domain supported by NewPipe (unless Cookie/Authorization header present -> skip NewPipe)
        if (!headers.hasAuthOrCookie() && isNewPipeSupported(url)) {
            return parseNewPipeSupported(url, headers, multiAudioEnabled)
        }

        // 3. Other domains (or NewPipe domain with Cookie/Auth) -> yt-dlp with Retry with Backoff
        return parseWithYtDlpRetry(url, headers, maxRetries, multiAudioEnabled, onRetry)
    }

    private suspend fun parseManifest(
        url: String,
        headers: RequestHeaders,
        multiAudioEnabled: Boolean,
    ): RouteResult {
        Log.i(TAG, "Manifest (.m3u8/.mpd) -> N_m3u8DL-RE")
        val n3u8Result = try {
            withTimeout(N3U8_PARSE_TIMEOUT_MS) {
                n3u8Engine.probeManifest(url, headers)
            }
        } catch (e: Exception) {
            classifyException(e)
        }

        if (n3u8Result is RouteResult.Fetched && n3u8Result.hasStreams()) {
            val rawCount = n3u8Result.result.reportedStreamCount
            val synth = synthesizeMixStreams(
                n3u8Result.result.videoOnlyStreams,
                n3u8Result.result.audioOnlyStreams,
                n3u8Result.result.mixStreams,
                multiAudioEnabled = multiAudioEnabled,
            )
            return RouteResult.Fetched(n3u8Result.result.copy(mixStreams = synth, rawStreamCount = rawCount))
        }

        // Fallback to yt-dlp, one attempt, no retry (§2.1)
        Log.w(TAG, "N_m3u8DL-RE failed/empty -> fallback to yt-dlp (1 attempt)")
        val ytResult = try {
            withTimeout(YTDLP_PARSE_TIMEOUT_MS) {
                ytDlpEngine.extract(url, headers)
            }
        } catch (e: Exception) {
            classifyException(e)
        }

        if (ytResult is RouteResult.Fetched && ytResult.hasStreams()) {
            val rawCount = ytResult.result.reportedStreamCount
            val synth = synthesizeMixStreams(
                ytResult.result.videoOnlyStreams,
                ytResult.result.audioOnlyStreams,
                ytResult.result.mixStreams,
                multiAudioEnabled = multiAudioEnabled,
            )
            return RouteResult.Fetched(ytResult.result.copy(mixStreams = synth, rawStreamCount = rawCount))
        }

        return pickBestTerminalFailure(ytResult, n3u8Result)
    }

    private suspend fun parseNewPipeSupported(
        url: String,
        headers: RequestHeaders,
        multiAudioEnabled: Boolean,
    ): RouteResult {
        Log.i(TAG, "NewPipe-supported domain -> NewPipe Extractor")
        val npResult = try {
            withTimeout(NEWPIPE_PARSE_TIMEOUT_MS) {
                newPipeEngine.extract(url, headers)
            }
        } catch (e: Exception) {
            classifyException(e)
        }

        if (npResult is RouteResult.Fetched && npResult.hasStreams()) {
            val rawCount = npResult.result.reportedStreamCount
            val synth = synthesizeMixStreams(
                npResult.result.videoOnlyStreams,
                npResult.result.audioOnlyStreams,
                npResult.result.mixStreams,
                multiAudioEnabled = multiAudioEnabled,
            )
            return RouteResult.Fetched(npResult.result.copy(mixStreams = synth, rawStreamCount = rawCount))
        }

        // Fallback to yt-dlp, one attempt, no retry (§2.1)
        Log.w(TAG, "NewPipe failed -> fallback to yt-dlp (1 attempt)")
        val ytResult = try {
            withTimeout(YTDLP_PARSE_TIMEOUT_MS) {
                ytDlpEngine.extract(url, headers)
            }
        } catch (e: Exception) {
            classifyException(e)
        }

        if (ytResult is RouteResult.Fetched && ytResult.hasStreams()) {
            val rawCount = ytResult.result.reportedStreamCount
            val synth = synthesizeMixStreams(
                ytResult.result.videoOnlyStreams,
                ytResult.result.audioOnlyStreams,
                ytResult.result.mixStreams,
                multiAudioEnabled = multiAudioEnabled,
            )
            return RouteResult.Fetched(ytResult.result.copy(mixStreams = synth, rawStreamCount = rawCount))
        }

        return pickBestTerminalFailure(ytResult, npResult)
    }

    private suspend fun parseWithYtDlpRetry(
        url: String,
        headers: RequestHeaders,
        maxRetries: Int,
        multiAudioEnabled: Boolean,
        onRetry: ((attempt: Int, maxRetries: Int) -> Unit)?,
    ): RouteResult {
        Log.i(TAG, "Non-NewPipe domain -> yt-dlp (maxRetries=$maxRetries)")
        var lastResult: RouteResult = RouteResult.ExtractorError("yt-dlp not executed")
        val totalAttempts = maxRetries.coerceAtLeast(0) + 1

        for (attempt in 1..totalAttempts) {
            lastResult = try {
                withTimeout(YTDLP_PARSE_TIMEOUT_MS) {
                    ytDlpEngine.extract(url, headers)
                }
            } catch (e: Exception) {
                classifyException(e)
            }

            if (lastResult is RouteResult.Fetched && lastResult.hasStreams()) {
                val rawCount = lastResult.result.reportedStreamCount
                val synth = synthesizeMixStreams(
                    lastResult.result.videoOnlyStreams,
                    lastResult.result.audioOnlyStreams,
                    lastResult.result.mixStreams,
                    multiAudioEnabled = multiAudioEnabled,
                )
                return RouteResult.Fetched(lastResult.result.copy(mixStreams = synth, rawStreamCount = rawCount))
            }

            // Stop immediately on non-transient / permanent / offline / empty outcomes
            val msg = when (lastResult) {
                is RouteResult.PermanentError -> return lastResult
                is RouteResult.NoInternet -> return lastResult
                is RouteResult.ExpiredLink -> return lastResult
                is RouteResult.EmptyFormatList -> return lastResult
                is RouteResult.UnrecognizedLink -> return lastResult
                is RouteResult.ExtractorError -> lastResult.rawMessage
                is RouteResult.Fetched -> return RouteResult.EmptyFormatList
            }

            if (!isTransientFailure(msg)) {
                if (isDirectMedia(url)) {
                    probeDirectMediaFallback(url, headers)?.let { return it }
                }
                return classifyErrorMessage(msg)
            }

            if (attempt < totalAttempts) {
                val retryIndex = attempt // 1 or 2
                onRetry?.invoke(retryIndex, maxRetries)
                val baseWait = if (retryIndex == 1) 2000L else 5000L
                val jitter = Random.nextLong(0L, 501L)
                delay(baseWait + jitter)
            }
        }

        if (!isNetworkAvailable()) return RouteResult.NoInternet
        if (isDirectMedia(url)) {
            probeDirectMediaFallback(url, headers)?.let { return it }
        }
        return lastResult
    }

    private fun probeDirectMediaFallback(url: String, headers: RequestHeaders): RouteResult? {
        return runCatching {
            val client = okhttp3.OkHttpClient.Builder()
                .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
            val req = okhttp3.Request.Builder().url(url).apply {
                header("Range", "bytes=0-0")
                headers.toHeaderMap().forEach { (k, v) -> header(k, v) }
            }.build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 403 || resp.code == 410) {
                    return RouteResult.ExpiredLink("HTTP ${resp.code}")
                }
                if (!resp.isSuccessful && resp.code != 206) return null
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                if (ct.startsWith("text/html") || ct.startsWith("application/xhtml")) return null
                val totalLen = resp.header("Content-Range")
                    ?.substringAfter('/')
                    ?.trim()
                    ?.toLongOrNull()
                    ?: resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 1L }
                synthesizeDirectMediaResult(url, headers, totalLen)
            }
        }.getOrNull()
    }

    private fun pickBestTerminalFailure(fallback: RouteResult, primary: RouteResult): RouteResult {
        if (!isNetworkAvailable()) return RouteResult.NoInternet
        return when {
            fallback is RouteResult.PermanentError -> fallback
            primary is RouteResult.PermanentError -> primary
            fallback is RouteResult.ExpiredLink -> fallback
            primary is RouteResult.ExpiredLink -> primary
            fallback is RouteResult.NoInternet -> fallback
            fallback is RouteResult.EmptyFormatList && primary is RouteResult.EmptyFormatList -> RouteResult.EmptyFormatList
            fallback is RouteResult.ExtractorError -> classifyErrorMessage(fallback.rawMessage)
            primary is RouteResult.ExtractorError -> classifyErrorMessage(primary.rawMessage)
            else -> fallback
        }
    }

    private fun classifyException(e: Exception): RouteResult {
        if (!isNetworkAvailable()) return RouteResult.NoInternet
        return when (e) {
            is UnknownHostException, is ConnectException -> {
                if (!isNetworkAvailable()) RouteResult.NoInternet
                else RouteResult.ExtractorError(e.message ?: e.toString())
            }
            is SocketTimeoutException, is kotlinx.coroutines.TimeoutCancellationException ->
                RouteResult.ExtractorError("Connection timed out")
            else -> classifyErrorMessage(e.message ?: e.toString())
        }
    }

    private fun synthesizeDirectMediaResult(
        url: String,
        headers: RequestHeaders,
        estimatedSizeBytes: Long? = null,
    ): RouteResult {
        val fileName = url.substringBefore('?').substringAfterLast('/').ifBlank { "video.mp4" }
        val ext = fileName.substringAfterLast('.', "mp4").lowercase()
        val isAudio = ext in listOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac")
        val stream = StreamFormat(
            id = "direct",
            kind = if (isAudio) StreamKind.AUDIO_ONLY else StreamKind.MIX,
            qualityLabel = ext.uppercase(),
            codec = if (isAudio) ext.uppercase() else "H.264 / AAC",
            container = ext,
            estimatedSizeBytes = estimatedSizeBytes,
            directUrl = url,
        )
        return RouteResult.Fetched(
            FetchResult(
                sourceUrl = url,
                pageTitle = fileName,
                thumbnailUrl = null,
                mixStreams = if (isAudio) emptyList() else listOf(stream),
                videoOnlyStreams = emptyList(),
                audioOnlyStreams = if (isAudio) listOf(stream) else emptyList(),
                subtitles = emptyList(),
                headers = headers,
                rawStreamCount = 1,
            )
        )
    }

    private fun RouteResult.hasStreams(): Boolean {
        if (this !is RouteResult.Fetched) return false
        return result.mixStreams.isNotEmpty() ||
            result.videoOnlyStreams.isNotEmpty() ||
            result.audioOnlyStreams.isNotEmpty()
    }

    /**
     * Dispatches selected stream(s) to the right engine into staging directory [outputDir],
     * reporting phase transition via [onMerging] and download progress via [onProgress].
     */
    suspend fun startDownload(
        downloadId: String,
        title: String = "",
        selection: StreamSelection,
        headers: RequestHeaders,
        outputDir: String,
        threadCount: Int,
        onProgress: (percent: Int, speedBps: Long, etaSec: Long?) -> Unit,
        onMerging: (() -> Unit)? = null,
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

        if (streamsToFetch.isEmpty()) {
            return@coroutineScope DownloadOutcome.Failure("No stream selected")
        }

        val deferredParts = streamsToFetch.map { stream ->
            async {
                if (stream.isAdaptiveManifest) {
                    n3u8Engine.download(stream, headers, outputDir, threadCount, onProgress)
                } else if (stream.directUrl.isNotEmpty() && stream.id.startsWith("np_")) {
                    // Try yt-dlp direct downloader first per §2.1, falling back to NewPipeEngine HTTP chunker if unavailable
                    val ytRes = ytDlpEngine.downloadDirect(downloadId, stream, headers, outputDir, threadCount, onProgress)
                    if (ytRes is EngineDownloadResult.Success) ytRes
                    else newPipeEngine.download(downloadId, stream, headers, outputDir, threadCount, onProgress)
                } else if (stream.directUrl.isNotEmpty()) {
                    newPipeEngine.download(downloadId, stream, headers, outputDir, threadCount, onProgress)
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
            selection.audio.size > 1 -> "mkv"
            selection.mix != null -> selection.mix.container
            selection.video != null && selection.audio.isNotEmpty() -> {
                val vOk = selection.video.container.equals("mp4", true) &&
                    !selection.video.codec.contains("av1", true) &&
                    !selection.video.codec.contains("vp9", true)
                val aOk = selection.audio.first().container.lowercase() in listOf("m4a", "aac", "mp4")
                if (vOk && aOk) "mp4" else "mkv"
            }
            selection.video != null -> selection.video.container
            selection.audio.isNotEmpty() -> selection.audio.first().container
            else -> "mp4"
        }

        if (downloadedParts.size > 1) {
            onMerging?.invoke()
        }

        ffmpegRemuxer.remux(
            inputPaths = downloadedParts,
            outputDir = outputDir,
            preferredTitle = title,
            targetContainer = targetContainer,
        )
    }
}

sealed class EngineDownloadResult {
    data class Success(val filePath: String) : EngineDownloadResult()
    data class Failure(val message: String) : EngineDownloadResult()
}

sealed class DownloadOutcome {
    data class Success(val filePath: String) : DownloadOutcome()
    data class Failure(val message: String) : DownloadOutcome()
}
