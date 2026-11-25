package com.videodownloader.app.data.engine

import android.content.Context
import android.os.Build
import android.util.Log
import com.videodownloader.app.data.model.FetchResult
import com.videodownloader.app.data.model.RequestHeaders
import com.videodownloader.app.data.model.StreamFormat
import com.videodownloader.app.data.model.StreamKind
import com.videodownloader.app.data.model.SubtitleTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.StringReader
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * Wraps N_m3u8DL-RE's Bionic-linked binary (bundled in jniLibs or staged in engines/nm3u8dlre/current),
 * with a pure-Kotlin HLS/DASH manifest parser fallback for architectures or environments where
 * executing the ARM64 binary isn't supported. Also extracts child variant manifest URLs for
 * MediaDetector master-manifest deduplication (§3.3 rule 5, §3.5).
 */
class N3u8DlEngine(private val appContext: Context) {

    private val bundledBinaryPath: String
        get() = File(appContext.applicationInfo.nativeLibraryDir, "libnm3u8dlre.so").absolutePath

    private val bundledFfmpegPath: String
        get() = File(appContext.applicationInfo.nativeLibraryDir, "libffmpeg.so").absolutePath

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val progressPattern: Pattern =
        Pattern.compile("""(\d+\.?\d*)MB/(\d+\.?\d*)MB\s+(\d+\.?\d*)MBps""")

    /** Resolves active binary path and whether /system/bin/linker64 wrapper is required (§8.1 exec probe). */
    fun resolveExecutable(): Pair<String, Boolean> {
        val stagedDir = File(appContext.filesDir, "engines/nm3u8dlre/current")
        val stagedBin = File(stagedDir, "N_m3u8DL-RE")
        val probeFlag = File(stagedDir, "probe_mode")
        if (stagedBin.exists() && stagedBin.length() > 0 && probeFlag.exists()) {
            val mode = runCatching { probeFlag.readText().trim() }.getOrDefault("")
            if (mode == "linker64") return stagedBin.absolutePath to true
            if (mode == "direct") return stagedBin.absolutePath to false
        }
        return bundledBinaryPath to false
    }

    private fun buildCommand(args: List<String>, binPath: String, useLinker: Boolean): List<String> {
        return if (useLinker) {
            listOf("/system/bin/linker64", binPath) + args
        } else {
            listOf(binPath) + args
        }
    }

    suspend fun probeManifest(url: String, headers: RequestHeaders): RouteResult = withContext(Dispatchers.IO) {
        val (binPath, useLinker) = resolveExecutable()

        // Try native binary first
        val binaryResult = runCatching {
            val args = mutableListOf(url, "--auto-select", "--skip-download", "--ffmpeg-binary-path", bundledFfmpegPath)
            headers.toHeaderMap().forEach { (k, v) -> args += listOf("-H", "$k: $v") }
            val process = ProcessBuilder(buildCommand(args, binPath, useLinker))
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()
            exitCode to output
        }

        // Also fetch raw manifest text in parallel/when needed to extract exact child variant URLs (§3.5)
        val parsedManifest = parseManifestDirect(url, headers)

        if (binaryResult.isSuccess) {
            val (exitCode, output) = binaryResult.getOrThrow()
            if (exitCode == 0) {
                val parsedCli = parseCliProbeOutput(url, headers, output, parsedManifest?.childUrls.orEmpty())
                if (parsedCli != null) return@withContext RouteResult.Fetched(parsedCli)
            } else {
                Log.w("N3u8DlEngine", "CLI probe failed with code $exitCode")
            }
        }

        // If native binary couldn't run (e.g. x86_64 host without ARM exec) or parsed empty,
        // use the HTTP manifest parser result (fails cleanly on 403/404/network/invalid manifest).
        if (parsedManifest != null) {
            if (parsedManifest.result != null) {
                return@withContext RouteResult.Fetched(parsedManifest.result)
            }
            if (parsedManifest.error != null) {
                return@withContext parsedManifest.error
            }
        }

        val errMsg = binaryResult.exceptionOrNull()?.message
            ?: binaryResult.getOrNull()?.let { "N_m3u8DL-RE exited with code ${it.first}" }
            ?: "Failed to parse manifest"
        RouteResult.ExtractorError(errMsg)
    }

    private fun parseCliProbeOutput(
        url: String,
        headers: RequestHeaders,
        output: String,
        childUrls: List<String>,
    ): FetchResult? {
        val videoOnly = mutableListOf<StreamFormat>()
        val audioOnly = mutableListOf<StreamFormat>()
        val subtitles = mutableListOf<SubtitleTrack>()

        val vidRegex = Regex("(?i)(?:vid).*\\b(\\d+)x(\\d+)\\b")
        val resRegex = Regex("\\b(\\d+)x(\\d+)\\b")
        val kbpsRegex = Regex("(?i)\\b(\\d+(?:\\.\\d+)?(?:k|M)bps)\\b")

        var streamIndex = 0
        output.lines().forEach { line ->
            val trLine = line.trim()
            if (trLine.isEmpty()) return@forEach

            if (vidRegex.containsMatchIn(trLine) || (trLine.contains("Vid") && resRegex.containsMatchIn(trLine))) {
                val match = resRegex.find(trLine)
                val height = match?.groupValues?.get(2)?.toIntOrNull() ?: 0
                val kbpsMatch = kbpsRegex.find(trLine)?.groupValues?.get(1)
                val bitrate = parseBitrateToBps(kbpsMatch)
                videoOnly.add(
                    StreamFormat(
                        id = "vid_${streamIndex++}",
                        kind = StreamKind.VIDEO_ONLY,
                        qualityLabel = if (height > 0) "${height}p" else (match?.value ?: "Video"),
                        codec = "H.264",
                        container = "mp4",
                        estimatedSizeBytes = null,
                        effectiveResolutionPx = height,
                        bitrateBps = bitrate,
                        directUrl = url,
                        isAdaptiveManifest = true
                    )
                )
            } else if (trLine.contains("Aud") || kbpsRegex.containsMatchIn(trLine)) {
                val match = kbpsRegex.find(trLine)
                val bitrate = parseBitrateToBps(match?.groupValues?.get(1))
                audioOnly.add(
                    StreamFormat(
                        id = "aud_${streamIndex++}",
                        kind = StreamKind.AUDIO_ONLY,
                        qualityLabel = match?.value ?: "Audio",
                        codec = "AAC",
                        container = "m4a",
                        estimatedSizeBytes = null,
                        effectiveResolutionPx = 0,
                        bitrateBps = bitrate,
                        directUrl = url,
                        isAdaptiveManifest = true
                    )
                )
            } else if (trLine.contains("Sub")) {
                subtitles.add(
                    SubtitleTrack(
                        languageCode = "und",
                        languageLabel = trLine.split("\\s+".toRegex()).lastOrNull() ?: "Subtitle",
                        isAutoGenerated = false,
                        url = url
                    )
                )
            }
        }

        if (videoOnly.isEmpty() && audioOnly.isEmpty() && subtitles.isEmpty()) return null
        return FetchResult(
            sourceUrl = url,
            pageTitle = null,
            thumbnailUrl = null,
            mixStreams = emptyList(),
            videoOnlyStreams = videoOnly.sortedByDescending { it.effectiveResolutionPx },
            audioOnlyStreams = audioOnly.sortedByDescending { it.bitrateBps },
            subtitles = subtitles,
            headers = headers,
            rawStreamCount = videoOnly.size + audioOnly.size + subtitles.size,
            childManifestUrls = childUrls,
        )
    }

    private data class ManifestParseOutcome(
        val result: FetchResult? = null,
        val error: RouteResult? = null,
        val childUrls: List<String> = emptyList(),
    )

    private fun parseManifestDirect(url: String, headers: RequestHeaders): ManifestParseOutcome? {
        return try {
            val reqBuilder = Request.Builder().url(url)
            headers.toHeaderMap().forEach { (k, v) -> reqBuilder.header(k, v) }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 403 || resp.code == 410) {
                    return ManifestParseOutcome(error = RouteResult.ExpiredLink("HTTP ${resp.code}: ${resp.message}"))
                }
                if (!resp.isSuccessful) {
                    return ManifestParseOutcome(error = RouteResult.ExtractorError("HTTP ${resp.code}: ${resp.message}"))
                }
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) {
                    return ManifestParseOutcome(error = RouteResult.EmptyFormatList)
                }

                if (body.contains("#EXTM3U")) {
                    parseHlsPlaylist(url, headers, body)
                } else if (body.contains("<MPD", ignoreCase = true)) {
                    parseDashMpd(url, headers, body)
                } else {
                    ManifestParseOutcome(error = RouteResult.EmptyFormatList)
                }
            }
        } catch (e: Exception) {
            ManifestParseOutcome(error = RouteResult.ExtractorError(e.message ?: "Manifest request failed"))
        }
    }

    private fun parseHlsPlaylist(rootUrl: String, headers: RequestHeaders, body: String): ManifestParseOutcome {
        val lines = body.lines().map { it.trim() }
        val childUrls = mutableListOf<String>()
        val mix = mutableListOf<StreamFormat>()
        val videoOnly = mutableListOf<StreamFormat>()
        val audioOnly = mutableListOf<StreamFormat>()
        val subtitles = mutableListOf<SubtitleTrack>()

        var hasAudioRenditions = false
        lines.forEach { line ->
            if (line.startsWith("#EXT-X-MEDIA:")) {
                val type = extractAttr(line, "TYPE")
                val uri = extractAttr(line, "URI")
                val name = extractAttr(line, "NAME") ?: extractAttr(line, "LANGUAGE") ?: "Track"
                val lang = extractAttr(line, "LANGUAGE") ?: "und"
                val isDefault = extractAttr(line, "DEFAULT").equals("YES", true)
                val absUri = uri?.let { resolveRelativeUrl(rootUrl, it) }
                if (absUri != null) childUrls += absUri

                if (type.equals("AUDIO", true) && absUri != null) {
                    hasAudioRenditions = true
                    audioOnly += StreamFormat(
                        id = "hls_aud_${audioOnly.size}",
                        kind = StreamKind.AUDIO_ONLY,
                        qualityLabel = "128 kbps",
                        codec = "AAC",
                        container = "m4a",
                        estimatedSizeBytes = null,
                        languageTag = lang,
                        languageLabel = name,
                        isDefaultLanguage = isDefault || audioOnly.isEmpty(),
                        bitrateBps = 128_000L,
                        directUrl = rootUrl,
                        isAdaptiveManifest = true,
                    )
                } else if (type.equals("SUBTITLES", true) && absUri != null) {
                    subtitles += SubtitleTrack(
                        languageCode = lang,
                        languageLabel = name,
                        isAutoGenerated = false,
                        url = absUri,
                    )
                }
            }
        }

        var idx = 0
        while (idx < lines.size) {
            val line = lines[idx]
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                val nextUrlLine = lines.drop(idx + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                val absUri = nextUrlLine?.let { resolveRelativeUrl(rootUrl, it) }
                if (absUri != null) childUrls += absUri

                val resAttr = extractAttr(line, "RESOLUTION")
                val height = resAttr?.substringAfter('x')?.toIntOrNull() ?: 0
                val bw = extractAttr(line, "BANDWIDTH")?.toLongOrNull() ?: 0L
                val codecs = extractAttr(line, "CODECS").orEmpty()
                val hasAudioGroup = extractAttr(line, "AUDIO") != null

                val fmt = StreamFormat(
                    id = "hls_vid_${mix.size + videoOnly.size}",
                    kind = if (hasAudioRenditions || (codecs.isNotEmpty() && !codecs.contains("mp4a") && !codecs.contains("opus"))) {
                        StreamKind.VIDEO_ONLY
                    } else {
                        StreamKind.MIX
                    },
                    qualityLabel = if (height >= 2160) "4K" else if (height > 0) "${height}p" else if (bw > 0) "${bw / 1000} kbps" else "HLS",
                    codec = if (codecs.isNotBlank()) codecs else "H.264",
                    container = "mp4",
                    estimatedSizeBytes = null,
                    effectiveResolutionPx = height,
                    bitrateBps = bw,
                    directUrl = absUri ?: rootUrl,
                    isAdaptiveManifest = true,
                )
                if (fmt.kind == StreamKind.MIX || (!hasAudioGroup && !hasAudioRenditions)) {
                    mix += fmt.copy(kind = StreamKind.MIX)
                } else {
                    videoOnly += fmt.copy(kind = StreamKind.VIDEO_ONLY)
                }
            }
            idx++
        }

        // Media playlist directly (no master variants)
        if (mix.isEmpty() && videoOnly.isEmpty() && audioOnly.isEmpty() && body.contains("#EXTINF:")) {
            mix += StreamFormat(
                id = "hls_media",
                kind = StreamKind.MIX,
                qualityLabel = "HLS",
                codec = "H.264 · AAC",
                container = "mp4",
                estimatedSizeBytes = null,
                directUrl = rootUrl,
                isAdaptiveManifest = true,
            )
        }

        if (mix.isEmpty() && videoOnly.isEmpty() && audioOnly.isEmpty() && subtitles.isEmpty()) {
            return ManifestParseOutcome(error = RouteResult.EmptyFormatList, childUrls = childUrls)
        }

        val rawCount = mix.size + videoOnly.size + audioOnly.size + subtitles.size
        return ManifestParseOutcome(
            result = FetchResult(
                sourceUrl = rootUrl,
                pageTitle = null,
                thumbnailUrl = null,
                mixStreams = mix.sortedByDescending { it.effectiveResolutionPx },
                videoOnlyStreams = videoOnly.sortedByDescending { it.effectiveResolutionPx },
                audioOnlyStreams = audioOnly.sortedByDescending { it.bitrateBps },
                subtitles = subtitles,
                headers = headers,
                rawStreamCount = rawCount,
                childManifestUrls = childUrls.distinct(),
            ),
            childUrls = childUrls.distinct(),
        )
    }

    private fun parseDashMpd(rootUrl: String, headers: RequestHeaders, body: String): ManifestParseOutcome {
        val videoOnly = mutableListOf<StreamFormat>()
        val audioOnly = mutableListOf<StreamFormat>()
        val childUrls = mutableListOf<String>()

        runCatching {
            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(StringReader(body))
            var currentMime = ""
            var currentLang = "und"
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "AdaptationSet" -> {
                            currentMime = parser.getAttributeValue(null, "mimeType").orEmpty()
                            currentLang = parser.getAttributeValue(null, "lang") ?: "und"
                        }
                        "Representation" -> {
                            val mime = parser.getAttributeValue(null, "mimeType") ?: currentMime
                            val bw = parser.getAttributeValue(null, "bandwidth")?.toLongOrNull() ?: 0L
                            val height = parser.getAttributeValue(null, "height")?.toIntOrNull() ?: 0
                            val codecs = parser.getAttributeValue(null, "codecs").orEmpty()
                            val id = parser.getAttributeValue(null, "id") ?: "rep_${videoOnly.size + audioOnly.size}"
                            if (mime.startsWith("audio/") || (height == 0 && (codecs.contains("mp4a") || codecs.contains("opus")))) {
                                val kbps = if (bw > 0) (bw / 1000L).toInt() else 128
                                audioOnly += StreamFormat(
                                    id = id,
                                    kind = StreamKind.AUDIO_ONLY,
                                    qualityLabel = "${kbps} kbps",
                                    codec = codecs.ifBlank { "AAC" },
                                    container = if (codecs.contains("opus")) "webm" else "m4a",
                                    estimatedSizeBytes = null,
                                    languageTag = currentLang,
                                    isDefaultLanguage = audioOnly.isEmpty(),
                                    bitrateBps = bw,
                                    directUrl = rootUrl,
                                    isAdaptiveManifest = true,
                                )
                            } else {
                                videoOnly += StreamFormat(
                                    id = id,
                                    kind = StreamKind.VIDEO_ONLY,
                                    qualityLabel = if (height >= 2160) "4K" else if (height > 0) "${height}p" else "${bw / 1000} kbps",
                                    codec = codecs.ifBlank { "H.264" },
                                    container = "mp4",
                                    estimatedSizeBytes = null,
                                    effectiveResolutionPx = height,
                                    bitrateBps = bw,
                                    directUrl = rootUrl,
                                    isAdaptiveManifest = true,
                                )
                            }
                        }
                        "BaseURL" -> {
                            val text = parser.nextText().trim()
                            if (text.isNotEmpty() && !text.startsWith("http")) {
                                childUrls += resolveRelativeUrl(rootUrl, text)
                            } else if (text.startsWith("http")) {
                                childUrls += text
                            }
                        }
                    }
                }
                parser.next()
            }
        }

        if (videoOnly.isEmpty() && audioOnly.isEmpty()) {
            return ManifestParseOutcome(error = RouteResult.EmptyFormatList, childUrls = childUrls)
        }

        val rawCount = videoOnly.size + audioOnly.size
        return ManifestParseOutcome(
            result = FetchResult(
                sourceUrl = rootUrl,
                pageTitle = null,
                thumbnailUrl = null,
                mixStreams = emptyList(),
                videoOnlyStreams = videoOnly.sortedByDescending { it.effectiveResolutionPx },
                audioOnlyStreams = audioOnly.sortedByDescending { it.bitrateBps },
                subtitles = emptyList(),
                headers = headers,
                rawStreamCount = rawCount,
                childManifestUrls = childUrls.distinct(),
            ),
            childUrls = childUrls.distinct(),
        )
    }

    private fun extractAttr(line: String, attr: String): String? {
        val quoted = Regex("""$attr="([^"]*)"""").find(line)?.groupValues?.get(1)
        if (quoted != null) return quoted
        return Regex("""$attr=([^,\s]+)""").find(line)?.groupValues?.get(1)
    }

    private fun resolveRelativeUrl(baseUrl: String, rel: String): String {
        return runCatching { URI(baseUrl).resolve(rel).toString() }.getOrDefault(rel)
    }

    private fun parseBitrateToBps(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val m = Regex("(?i)(\\d+(?:\\.\\d+)?)(k|M)bps").find(raw) ?: return 0L
        val num = m.groupValues[1].toDoubleOrNull() ?: return 0L
        return if (m.groupValues[2].equals("M", true)) (num * 1_000_000.0).toLong() else (num * 1_000.0).toLong()
    }

    suspend fun download(
        stream: StreamFormat,
        headers: RequestHeaders,
        outputDir: String,
        threadCount: Int,
        onProgress: (percent: Int, speedBps: Long, etaSec: Long?) -> Unit,
    ): EngineDownloadResult = withContext(Dispatchers.IO) {
        try {
            val (binPath, useLinker) = resolveExecutable()
            val args = mutableListOf(
                stream.directUrl,
                "--thread-count", threadCount.coerceIn(1, 32).toString(),
                "--save-dir", outputDir,
                "--save-name", stream.id,
                "--ffmpeg-binary-path", bundledFfmpegPath,
                "--auto-select",
            )
            headers.toHeaderMap().forEach { (k, v) -> args += listOf("-H", "$k: $v") }

            val process = ProcessBuilder(buildCommand(args, binPath, useLinker))
                .redirectErrorStream(true)
                .start()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val matcher = progressPattern.matcher(line ?: "")
                    if (matcher.find()) {
                        val done = matcher.group(1)?.toFloatOrNull() ?: 0f
                        val total = matcher.group(2)?.toFloatOrNull() ?: 1f
                        val speedMBps = matcher.group(3)?.toFloatOrNull() ?: 0f
                        val percent = ((done / total) * 100).toInt().coerceIn(0, 100)
                        onProgress(percent, (speedMBps * 1024 * 1024).toLong(), null)
                    }
                }
            }
            val exitCode = process.waitFor()
            if (exitCode == 0) {
                val dir = File(outputDir)
                val outFiles = dir.listFiles { _, name -> name.startsWith(stream.id) && !name.endsWith(".part") }
                val actualOutFile = outFiles?.maxByOrNull { it.lastModified() }
                if (actualOutFile != null && actualOutFile.length() > 0L) {
                    return@withContext EngineDownloadResult.Success(actualOutFile.absolutePath)
                }
            }
            Log.w("N3u8DlEngine", "N_m3u8DL-RE CLI exited with code $exitCode; trying Kotlin HLS fallback")
            downloadHlsKotlin(stream, headers, outputDir, onProgress)
        } catch (e: Exception) {
            Log.w("N3u8DlEngine", "N_m3u8DL-RE CLI failed (${e.message}); trying Kotlin HLS fallback")
            downloadHlsKotlin(stream, headers, outputDir, onProgress)
        }
    }

    private fun downloadHlsKotlin(
        stream: StreamFormat,
        headers: RequestHeaders,
        outputDir: String,
        onProgress: (percent: Int, speedBps: Long, etaSec: Long?) -> Unit,
    ): EngineDownloadResult {
        return try {
            var playlistUrl = stream.directUrl
            var body = fetchUrlText(playlistUrl, headers)
                ?: return EngineDownloadResult.Failure("Failed to fetch playlist")

            // If pointed at a master playlist, pick best matching variant URL
            if (body.contains("#EXT-X-STREAM-INF:")) {
                val lines = body.lines().map { it.trim() }
                val firstVariant = lines.dropWhile { !it.startsWith("#EXT-X-STREAM-INF:") }
                    .drop(1)
                    .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                    ?: return EngineDownloadResult.Failure("No variant stream in master playlist")
                playlistUrl = resolveRelativeUrl(playlistUrl, firstVariant)
                body = fetchUrlText(playlistUrl, headers)
                    ?: return EngineDownloadResult.Failure("Failed to fetch variant playlist")
            }

            if (body.contains("#EXT-X-KEY:") && body.contains("SAMPLE-AES", ignoreCase = true)) {
                return EngineDownloadResult.Failure("DRM-protected stream cannot be downloaded")
            }

            val segments = mutableListOf<String>()
            var initMapUrl: String? = null
            for (rawLine in body.lines()) {
                val line = rawLine.trim()
                if (line.startsWith("#EXT-X-MAP:")) {
                    extractAttr(line, "URI")?.let { initMapUrl = resolveRelativeUrl(playlistUrl, it) }
                } else if (line.isNotEmpty() && !line.startsWith("#")) {
                    segments += resolveRelativeUrl(playlistUrl, line)
                }
            }
            if (segments.isEmpty()) {
                return EngineDownloadResult.Failure("No segments found in HLS playlist")
            }

            val isFmp4 = initMapUrl != null || segments.first().substringBefore('?').endsWith(".m4s", true)
            val ext = if (isFmp4) "mp4" else "ts"
            val outFile = File(outputDir, "${stream.id}.$ext")
            val allParts = buildList {
                if (initMapUrl != null) add(initMapUrl!!)
                addAll(segments)
            }

            val startTime = System.currentTimeMillis()
            var totalBytes = 0L
            outFile.outputStream().use { out ->
                allParts.forEachIndexed { idx, segUrl ->
                    if (Thread.currentThread().isInterrupted) throw InterruptedException("Cancelled")
                    val req = Request.Builder().url(segUrl).apply {
                        headers.toHeaderMap().forEach { (k, v) -> header(k, v) }
                    }.build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw java.io.IOException("Segment HTTP ${resp.code}")
                        val bytes = resp.body?.bytes() ?: ByteArray(0)
                        out.write(bytes)
                        totalBytes += bytes.size
                    }
                    val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000.0).coerceAtLeast(0.1)
                    val speedBps = (totalBytes / elapsedSec).toLong()
                    val pct = (((idx + 1) * 100) / allParts.size).coerceIn(0, 100)
                    val rem = if (idx + 1 < allParts.size && pct > 0) {
                        ((elapsedSec * (allParts.size - idx - 1)) / (idx + 1)).toLong()
                    } else 0L
                    onProgress(pct, speedBps, rem)
                }
                out.flush()
            }

            if (outFile.exists() && outFile.length() > 0L) {
                EngineDownloadResult.Success(outFile.absolutePath)
            } else {
                EngineDownloadResult.Failure("Downloaded HLS file is empty")
            }
        } catch (e: Exception) {
            EngineDownloadResult.Failure(e.message ?: e.toString())
        }
    }

    private fun fetchUrlText(url: String, headers: RequestHeaders): String? {
        val req = Request.Builder().url(url).apply {
            headers.toHeaderMap().forEach { (k, v) -> header(k, v) }
        }.build()
        return httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }
}
