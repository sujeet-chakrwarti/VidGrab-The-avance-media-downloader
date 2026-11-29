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
import kotlin.math.roundToInt

internal data class N3u8CliProgress(
    val percent: Int,
    val speedBps: Long,
    val etaSec: Long? = null,
)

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

    companion object {
        private val ANSI_REGEX = Regex("""\u001B\[[0-9;?]*[A-Za-z]""")
        private val PCT_REGEX = Regex("""(\d{1,3}(?:\.\d+)?)\s*%""")
        private val SIZE_RATIO_REGEX = Regex("""(?i)(\d+(?:\.\d+)?)\s*(K|M|G)?B\s*/\s*(\d+(?:\.\d+)?)\s*(K|M|G)?B""")
        private val SEG_RATIO_REGEX = Regex("""\b(\d+)\s*/\s*(\d+)\b""")
        private val SPEED_REGEX = Regex("""(?i)(\d+(?:\.\d+)?)\s*(K|M|G)?B(?:/s|ps)\b""")
        private val ETA_HMS_REGEX = Regex("""\b(\d{1,2}):(\d{2}):(\d{2})\b""")
        private val ETA_MS_REGEX = Regex("""(?<!:)\b(\d{1,2}):(\d{2})\b(?!:)""")

        private fun unitScale(prefix: String?): Double = when (prefix?.uppercase()) {
            "K" -> 1024.0
            "M" -> 1024.0 * 1024.0
            "G" -> 1024.0 * 1024.0 * 1024.0
            else -> 1.0
        }

        internal fun parseCliProgressLine(rawLine: String): N3u8CliProgress? {
            val clean = rawLine.replace(ANSI_REGEX, " ").trim()
            if (clean.isEmpty()) return null
            val hasMediaMarker = clean.contains('%') ||
                SPEED_REGEX.containsMatchIn(clean) ||
                SIZE_RATIO_REGEX.containsMatchIn(clean)
            if (!hasMediaMarker) return null

            var percent: Int? = PCT_REGEX.find(clean)?.groupValues?.get(1)?.toDoubleOrNull()
                ?.roundToInt()?.coerceIn(0, 100)

            if (percent == null) {
                SIZE_RATIO_REGEX.find(clean)?.let { m ->
                    val done = (m.groupValues[1].toDoubleOrNull() ?: 0.0) * unitScale(m.groupValues[2])
                    val total = (m.groupValues[3].toDoubleOrNull() ?: 0.0) * unitScale(m.groupValues[4])
                    if (total > 0.0) {
                        percent = ((done * 100.0) / total).roundToInt().coerceIn(0, 100)
                    }
                }
            }

            if (percent == null && (clean.contains("Vid", true) || clean.contains("Aud", true) || clean.contains('/'))) {
                val segMatches = SEG_RATIO_REGEX.findAll(clean).toList()
                val segMatch = segMatches.lastOrNull()
                if (segMatch != null) {
                    val done = segMatch.groupValues[1].toLongOrNull() ?: 0L
                    val total = segMatch.groupValues[2].toLongOrNull() ?: 0L
                    if (total in 1L..100_000L && done <= total) {
                        percent = ((done * 100L) / total).toInt().coerceIn(0, 100)
                    }
                }
            }

            val finalPct = percent ?: return null
            val speedBps = SPEED_REGEX.find(clean)?.let { m ->
                val value = m.groupValues[1].toDoubleOrNull() ?: 0.0
                (value * unitScale(m.groupValues[2])).toLong()
            } ?: 0L

            val tailForEta = if (clean.contains('%')) {
                clean.substringAfterLast('%')
            } else {
                clean.replace(Regex("""\b\d{2}:\d{2}:\d{2}\.\d+\b"""), " ")
            }
            val etaSec = ETA_HMS_REGEX.findAll(tailForEta).lastOrNull()?.let { m ->
                val h = m.groupValues[1].toLongOrNull() ?: 0L
                val min = m.groupValues[2].toLongOrNull() ?: 0L
                val s = m.groupValues[3].toLongOrNull() ?: 0L
                h * 3600L + min * 60L + s
            } ?: ETA_MS_REGEX.findAll(tailForEta).lastOrNull()?.let { m ->
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val s = m.groupValues[2].toLongOrNull() ?: 0L
                min * 60L + s
            }

            return N3u8CliProgress(percent = finalPct, speedBps = speedBps, etaSec = etaSec)
        }
    }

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
        if (!isHttpUrl(url)) {
            return@withContext RouteResult.ExtractorError("Unsupported manifest URL scheme")
        }
        val (binPath, useLinker) = resolveExecutable()

        // Fetch raw manifest text to check DRM, extract child variant URLs (§3.5), and provide Kotlin parser fallback
        val parsedManifest = parseManifestDirect(url, headers)
        if (parsedManifest?.error is RouteResult.PermanentError) {
            return@withContext parsedManifest.error
        }
        val directRes = parsedManifest?.result
        if (directRes != null && (directRes.mixStreams.isNotEmpty() || directRes.videoOnlyStreams.isNotEmpty() || directRes.audioOnlyStreams.isNotEmpty())) {
            return@withContext RouteResult.Fetched(directRes)
        }

        // Try native binary only when available and not blocked by binfmt_misc ARM translation
        val binaryResult = if (File(binPath).exists() && !FfmpegRemuxer.isRunningTranslatedArm(appContext)) {
            runCatching {
                val args = mutableListOf(
                    url,
                    "--auto-select",
                    "--skip-download",
                    "--no-log",
                    "--ffmpeg-binary-path", bundledFfmpegPath,
                )
                headers.toHeaderMap().forEach { (k, v) -> args += listOf("-H", "$k: $v") }
                val pb = ProcessBuilder(buildCommand(args, binPath, useLinker))
                    .directory(appContext.cacheDir)
                    .redirectErrorStream(true)
                FfmpegRemuxer.configureFfmpegEnv(appContext, pb)
                val process = pb.start()
                val output = process.inputStream.bufferedReader().readText()
                val exitCode = process.waitFor()
                exitCode to output
            }
        } else {
            Result.failure(IllegalStateException("Native N_m3u8DL-RE binary unavailable for current ABI"))
        }

        if (binaryResult.isSuccess) {
            val (exitCode, output) = binaryResult.getOrThrow()
            if (exitCode == 0) {
                val parsedCli = parseCliProbeOutput(url, headers, output, parsedManifest?.childUrls.orEmpty())
                if (parsedCli != null) return@withContext RouteResult.Fetched(parsedCli)
            } else {
                Log.w("N3u8DlEngine", "CLI probe failed with code $exitCode")
            }
        }

        // If native binary couldn't run or parsed empty, use the HTTP manifest parser result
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
        val kbpsRegex = Regex("(?i)\\b(\\d+(?:\\.\\d+)?\\s*(?:k|M)bps)\\b")

        var streamIndex = 0
        // N_m3u8DL-RE can concatenate ANSI-stripped log lines without newlines when stdout is redirected
        val logLines = output.split(Regex("""\r?\n|(?=\d{2}:\d{2}:\d{2}\.\d{3}\s+(?:INFO|WARN|ERROR)\s*:)"""))
        logLines.forEach { line ->
            val trLine = line.trim()
            if (trLine.isEmpty()) return@forEach

            if (vidRegex.containsMatchIn(trLine) || (trLine.contains("Vid") && resRegex.containsMatchIn(trLine))) {
                val match = resRegex.find(trLine)
                val height = match?.groupValues?.get(2)?.toIntOrNull() ?: 0
                val kbpsMatch = kbpsRegex.find(trLine)?.groupValues?.get(1)?.replace(" ", "")
                val bitrate = parseBitrateToBps(kbpsMatch)
                videoOnly.add(
                    StreamFormat(
                        id = "vid_${streamIndex++}",
                        kind = StreamKind.VIDEO_ONLY,
                        qualityLabel = if (height >= 2160) "4K" else if (height > 0) "${height}p" else (match?.value ?: "Video"),
                        codec = "H.264",
                        container = "mp4",
                        estimatedSizeBytes = null,
                        effectiveResolutionPx = height,
                        bitrateBps = bitrate,
                        directUrl = url,
                        isAdaptiveManifest = true
                    )
                )
            } else if (trLine.contains("Aud") || (kbpsRegex.containsMatchIn(trLine) && !trLine.contains("Selected"))) {
                val match = kbpsRegex.find(trLine)
                val kbpsStr = match?.groupValues?.get(1)?.replace(" ", "")
                val bitrate = parseBitrateToBps(kbpsStr)
                audioOnly.add(
                    StreamFormat(
                        id = "aud_${streamIndex++}",
                        kind = StreamKind.AUDIO_ONLY,
                        qualityLabel = kbpsStr ?: "Audio",
                        codec = "AAC",
                        container = "m4a",
                        estimatedSizeBytes = null,
                        effectiveResolutionPx = 0,
                        bitrateBps = bitrate,
                        directUrl = url,
                        isAdaptiveManifest = true
                    )
                )
            } else if (trLine.contains("Sub") && !trLine.contains("subtitle streams", ignoreCase = true)) {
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

                val rawId = "hls_aud_${audioOnly.size}"
                var audId = rawId
                var dup = 1
                while (audioOnly.any { it.id == audId }) audId = "${rawId}_${dup++}"
                if (type.equals("AUDIO", true) && absUri != null) {
                    hasAudioRenditions = true
                    audioOnly += StreamFormat(
                        id = audId,
                        kind = StreamKind.AUDIO_ONLY,
                        qualityLabel = "128 kbps",
                        codec = "AAC",
                        container = "m4a",
                        estimatedSizeBytes = null,
                        languageTag = lang,
                        languageLabel = name,
                        isDefaultLanguage = isDefault || audioOnly.isEmpty(),
                        bitrateBps = 128_000L,
                        directUrl = absUri,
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

                val baseVidId = "hls_vid_${mix.size + videoOnly.size}"
                var vidId = baseVidId
                var vDup = 1
                while (mix.any { it.id == vidId } || videoOnly.any { it.id == vidId } || audioOnly.any { it.id == vidId }) {
                    vidId = "${baseVidId}_${vDup++}"
                }

                val fmt = StreamFormat(
                    id = vidId,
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
                            val rawId = (parser.getAttributeValue(null, "id") ?: "rep_${videoOnly.size + audioOnly.size}")
                                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                .ifBlank { "rep_${videoOnly.size + audioOnly.size}" }
                            var id = rawId
                            var dupSeq = 1
                            while (videoOnly.any { it.id == id } || audioOnly.any { it.id == id }) {
                                id = "${rawId}_${dupSeq++}"
                            }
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

        val hasDrmMarkers = body.contains("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed", ignoreCase = true) ||
            body.contains("9a04f079-9840-4286-ab92-e65be0885f95", ignoreCase = true) ||
            body.contains("urn:mpeg:dash:mp4protection:2011", ignoreCase = true) ||
            (body.contains("<ContentProtection", ignoreCase = true) && !body.contains("e2719d58-a985-b3c9-781a-b030af78d30e", ignoreCase = true))

        if (hasDrmMarkers) {
            return ManifestParseOutcome(
                error = RouteResult.PermanentError("This stream is DRM-protected and can't be downloaded"),
                childUrls = childUrls.distinct(),
            )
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
        if (!isHttpUrl(stream.directUrl)) {
            return@withContext EngineDownloadResult.Failure("Unsupported URL: ${stream.directUrl.take(40)}")
        }
        val safeSaveName = stream.id.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "stream" }
        try {
            val outDirFile = File(outputDir).apply { mkdirs() }
            val (binPath, useLinker) = resolveExecutable()
            if (!File(binPath).exists() || FfmpegRemuxer.isRunningTranslatedArm(appContext)) {
                return@withContext downloadManifestKotlin(stream, safeSaveName, headers, outputDir, onProgress)
            }
            val args = mutableListOf(
                stream.directUrl,
                "--thread-count", threadCount.coerceIn(1, 32).toString(),
                "--save-dir", outputDir,
                "--save-name", safeSaveName,
                "--tmp-dir", outputDir,
                "--no-log",
                "--force-ansi-console",
                "--no-ansi-color",
                "--ffmpeg-binary-path", bundledFfmpegPath,
                "--auto-select",
            )
            if (FfmpegRemuxer.isX86Host()) {
                args += "--binary-merge"
            }
            headers.toHeaderMap().forEach { (k, v) -> args += listOf("-H", "$k: $v") }

            val pb = ProcessBuilder(buildCommand(args, binPath, useLinker))
                .directory(outDirFile)
                .redirectErrorStream(true)
            FfmpegRemuxer.configureFfmpegEnv(appContext, pb)
            val process = pb.start()
            onProgress(0, 0L, null)
            InputStreamReader(process.inputStream).use { reader ->
                val sb = StringBuilder()
                var lastReportedPct = -1
                var lastReportMs = 0L
                while (true) {
                    val ch = reader.read()
                    if (ch == -1) break
                    if (ch == '\r'.code || ch == '\n'.code) {
                        if (sb.isNotEmpty()) {
                            parseCliProgressLine(sb.toString())?.let { parsed ->
                                val now = System.currentTimeMillis()
                                if (parsed.percent != lastReportedPct || now - lastReportMs >= 250L) {
                                    lastReportedPct = parsed.percent
                                    lastReportMs = now
                                    onProgress(parsed.percent, parsed.speedBps, parsed.etaSec)
                                }
                            }
                            sb.setLength(0)
                        }
                    } else if (sb.length < 512) {
                        sb.append(ch.toChar())
                    }
                }
                if (sb.isNotEmpty()) {
                    parseCliProgressLine(sb.toString())?.let { parsed ->
                        onProgress(parsed.percent, parsed.speedBps, parsed.etaSec)
                    }
                }
            }
            val exitCode = process.waitFor()
            if (exitCode == 0) {
                val outFiles = outDirFile.listFiles { _, name ->
                    name.startsWith(safeSaveName) &&
                        !name.endsWith(".part", true) &&
                        !name.endsWith(".seg", true) &&
                        !name.endsWith(".json", true) &&
                        !name.startsWith(".hls_segs_") &&
                        !name.startsWith(".dash_segs_")
                }
                val actualOutFile = outFiles?.maxByOrNull { it.lastModified() }
                if (actualOutFile != null && actualOutFile.length() > 0L) {
                    return@withContext EngineDownloadResult.Success(actualOutFile.absolutePath)
                }
            }
            Log.w("N3u8DlEngine", "N_m3u8DL-RE CLI exited with code $exitCode; using Kotlin manifest downloader")
            downloadManifestKotlin(stream, safeSaveName, headers, outputDir, onProgress)
        } catch (e: Exception) {
            Log.w("N3u8DlEngine", "N_m3u8DL-RE CLI failed (${e.message}); using Kotlin manifest downloader")
            downloadManifestKotlin(stream, safeSaveName, headers, outputDir, onProgress)
        }
    }

    private fun downloadManifestKotlin(
        stream: StreamFormat,
        safeSaveName: String,
        headers: RequestHeaders,
        outputDir: String,
        onProgress: (percent: Int, speedBps: Long, etaSec: Long?) -> Unit,
    ): EngineDownloadResult {
        return try {
            val req = Request.Builder().url(stream.directUrl).apply {
                headers.toHeaderMap().forEach { (k, v) -> header(k, v) }
            }.build()
            val (code, contentType, body) = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val msg = if (resp.code == 403) "HTTP 403: Forbidden" else if (resp.code == 410) "HTTP 410: Gone" else "HTTP ${resp.code}"
                    return EngineDownloadResult.Failure(msg)
                }
                Triple(
                    resp.code,
                    resp.header("Content-Type").orEmpty().lowercase(),
                    resp.body?.string().orEmpty(),
                )
            }
            if (code !in 200..299 || body.isBlank()) {
                return EngineDownloadResult.Failure("Failed to fetch stream manifest")
            }

            if (body.contains("#EXTM3U") || contentType.contains("mpegurl")) {
                downloadHlsKotlin(stream, safeSaveName, headers, outputDir, body, onProgress)
            } else if (body.contains("<MPD", ignoreCase = true) || contentType.contains("dash+xml")) {
                downloadDashKotlin(stream, safeSaveName, headers, outputDir, body, onProgress)
            } else {
                // Direct media URL (non-manifest)
                val ext = stream.container.ifBlank { "mp4" }
                val dest = File(outputDir, "$safeSaveName.$ext")
                downloadSingleHttpFileResumable(stream.directUrl, headers, dest, onProgress)
            }
        } catch (e: Exception) {
            Log.e("N3u8DlEngine", "Kotlin manifest download failed for ${stream.directUrl}", e)
            EngineDownloadResult.Failure(e.message ?: e.toString())
        }
    }

    private fun downloadDashKotlin(
        stream: StreamFormat,
        safeSaveName: String,
        headers: RequestHeaders,
        outputDir: String,
        mpdXml: String,
        onProgress: (percent: Int, speedBps: Long, etaSec: Long?) -> Unit,
    ): EngineDownloadResult {
        val hasDrm = mpdXml.contains("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed", ignoreCase = true) ||
            mpdXml.contains("9a04f079-9840-4286-ab92-e65be0885f95", ignoreCase = true) ||
            mpdXml.contains("urn:mpeg:dash:mp4protection:2011", ignoreCase = true) ||
            (mpdXml.contains("<ContentProtection", ignoreCase = true) && !mpdXml.contains("e2719d58-a985-b3c9-781a-b030af78d30e", ignoreCase = true))
        if (hasDrm) {
            return EngineDownloadResult.Failure("This stream is DRM-protected and can't be downloaded")
        }

        data class RepCandidate(
            val id: String,
            val mime: String,
            val height: Int,
            val bandwidth: Long,
            val baseUrl: String?,
            val segmentUrls: List<String>,
        )

        val candidates = mutableListOf<RepCandidate>()
        val usedIds = mutableSetOf<String>()
        var mpdBaseUrl: String? = null
        var periodBaseUrl: String? = null
        var adaptBaseUrl: String? = null
        var currentMime = ""
        var currentInitTpl: String? = null
        var currentMediaTpl: String? = null
        var currentStartNum = 1
        var currentTimescale = 1L
        var currentSegDuration = 0L
        val periodDurSec = parseIsoDurationSec(Regex("""mediaPresentationDuration="([^"]+)"""").find(mpdXml)?.groupValues?.get(1))

        var insideRep = false
        var insideAdapt = false
        var insidePeriod = false
        var repRawId = ""
        var repMime = ""
        var repHeight = 0
        var repBw = 0L
        var repBaseUrl: String? = null
        var repInitTpl: String? = null
        var repMediaTpl: String? = null
        var repStartNum = 1
        var repTimescale = 1L
        var repSegDuration = 0L
        val repSegmentListUrls = mutableListOf<String>()
        val timelineSegmentTimes = mutableListOf<Pair<Long, Long>>() // (startT, d)
        var lastTimeT = 0L
        var totalIndex = 0

        runCatching {
            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(StringReader(mpdXml))
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                when (parser.eventType) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "Period" -> {
                            insidePeriod = true
                            periodBaseUrl = null
                        }
                        "AdaptationSet" -> {
                            insideAdapt = true
                            adaptBaseUrl = null
                            currentMime = parser.getAttributeValue(null, "mimeType").orEmpty()
                            currentInitTpl = null
                            currentMediaTpl = null
                            currentStartNum = 1
                            currentTimescale = 1L
                            currentSegDuration = 0L
                        }
                        "Representation" -> {
                            insideRep = true
                            repRawId = (parser.getAttributeValue(null, "id") ?: "rep_$totalIndex")
                                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                .ifBlank { "rep_$totalIndex" }
                            repMime = parser.getAttributeValue(null, "mimeType") ?: currentMime
                            repHeight = parser.getAttributeValue(null, "height")?.toIntOrNull() ?: 0
                            repBw = parser.getAttributeValue(null, "bandwidth")?.toLongOrNull() ?: 0L
                            repBaseUrl = null
                            repInitTpl = currentInitTpl
                            repMediaTpl = currentMediaTpl
                            repStartNum = currentStartNum
                            repTimescale = currentTimescale
                            repSegDuration = currentSegDuration
                            repSegmentListUrls.clear()
                            timelineSegmentTimes.clear()
                            lastTimeT = 0L
                            totalIndex++
                        }
                        "BaseURL" -> {
                            val raw = parser.nextText().trim()
                            if (raw.isNotEmpty()) {
                                val resolved = resolveRelativeUrl(stream.directUrl, raw)
                                when {
                                    insideRep -> repBaseUrl = resolved
                                    insideAdapt -> adaptBaseUrl = resolved
                                    insidePeriod -> periodBaseUrl = resolved
                                    else -> mpdBaseUrl = resolved
                                }
                            }
                        }
                        "SegmentTemplate" -> {
                            val init = parser.getAttributeValue(null, "initialization")
                            val med = parser.getAttributeValue(null, "media")
                            val sn = parser.getAttributeValue(null, "startNumber")?.toIntOrNull()
                            val ts = parser.getAttributeValue(null, "timescale")?.toLongOrNull()
                            val dur = parser.getAttributeValue(null, "duration")?.toLongOrNull()
                            if (insideRep) {
                                if (init != null) repInitTpl = init
                                if (med != null) repMediaTpl = med
                                if (sn != null) repStartNum = sn
                                if (ts != null) repTimescale = ts
                                if (dur != null) repSegDuration = dur
                            } else {
                                if (init != null) currentInitTpl = init
                                if (med != null) currentMediaTpl = med
                                if (sn != null) currentStartNum = sn
                                if (ts != null) currentTimescale = ts
                                if (dur != null) currentSegDuration = dur
                            }
                        }
                        "SegmentURL" -> {
                            val med = parser.getAttributeValue(null, "media")
                            if (!med.isNullOrBlank()) {
                                val base = repBaseUrl ?: adaptBaseUrl ?: periodBaseUrl ?: mpdBaseUrl ?: stream.directUrl
                                repSegmentListUrls += resolveRelativeUrl(base, med)
                            }
                        }
                        "S" -> {
                            val t = parser.getAttributeValue(null, "t")?.toLongOrNull() ?: lastTimeT
                            val d = parser.getAttributeValue(null, "d")?.toLongOrNull() ?: 0L
                            val r = parser.getAttributeValue(null, "r")?.toIntOrNull() ?: 0
                            var curT = t
                            for (rep in 0..r.coerceAtMost(5000)) {
                                timelineSegmentTimes += curT to d
                                curT += d
                            }
                            lastTimeT = curT
                        }
                    }
                    XmlPullParser.END_TAG -> when (parser.name) {
                        "Representation" -> {
                            var uniqueId = repRawId
                            var seq = 1
                            while (!usedIds.add(uniqueId)) {
                                uniqueId = "${repRawId}_${seq++}"
                            }
                            val base = repBaseUrl ?: adaptBaseUrl ?: periodBaseUrl ?: mpdBaseUrl ?: stream.directUrl
                            val expandedSegs = mutableListOf<String>()
                            if (repSegmentListUrls.isNotEmpty()) {
                                expandedSegs += repSegmentListUrls.filter { isHttpUrl(it) }
                            } else if (!repMediaTpl.isNullOrBlank()) {
                                val expandVars = { tpl: String, num: Int, timeVal: Long ->
                                    tpl.replace("\$RepresentationID\$", repRawId)
                                        .replace("\$Bandwidth\$", repBw.toString())
                                        .replace("\$Number\$", num.toString())
                                        .replace("\$Time\$", timeVal.toString())
                                }
                                repInitTpl?.let { init ->
                                    val resolvedInit = resolveRelativeUrl(base, expandVars(init, repStartNum, 0L))
                                    if (isHttpUrl(resolvedInit)) expandedSegs += resolvedInit
                                }
                                if (timelineSegmentTimes.isNotEmpty()) {
                                    timelineSegmentTimes.forEachIndexed { idx, (tVal, _) ->
                                        val u = resolveRelativeUrl(base, expandVars(repMediaTpl!!, repStartNum + idx, tVal))
                                        if (isHttpUrl(u)) expandedSegs += u
                                    }
                                } else if (repSegDuration > 0L && repTimescale > 0L && periodDurSec > 0.0) {
                                    val segSec = repSegDuration.toDouble() / repTimescale.toDouble()
                                    val count = Math.ceil(periodDurSec / segSec).toInt().coerceIn(1, 5000)
                                    for (i in 0 until count) {
                                        val u = resolveRelativeUrl(base, expandVars(repMediaTpl!!, repStartNum + i, i * repSegDuration))
                                        if (isHttpUrl(u)) expandedSegs += u
                                    }
                                }
                            }
                            candidates += RepCandidate(
                                id = uniqueId,
                                mime = repMime,
                                height = repHeight,
                                bandwidth = repBw,
                                baseUrl = base.takeIf { it != stream.directUrl && isHttpUrl(it) },
                                segmentUrls = expandedSegs,
                            )
                            insideRep = false
                        }
                        "AdaptationSet" -> insideAdapt = false
                        "Period" -> insidePeriod = false
                    }
                }
                parser.next()
            }
        }

        if (candidates.isEmpty()) {
            return EngineDownloadResult.Failure("No downloadable streams found in DASH manifest")
        }

        val target = candidates.firstOrNull { it.id == stream.id }
            ?: candidates.firstOrNull {
                val wantAudio = stream.kind == StreamKind.AUDIO_ONLY
                val isAud = it.mime.startsWith("audio/") || it.height == 0
                wantAudio == isAud && (wantAudio || it.height == stream.effectiveResolutionPx)
            }
            ?: candidates.first()

        val ext = if (target.mime.contains("audio/") || stream.kind == StreamKind.AUDIO_ONLY) "m4a" else "mp4"
        val destFile = File(outputDir, "$safeSaveName.$ext")

        if (target.segmentUrls.isNotEmpty()) {
            return downloadSegmentsResumable(
                urls = target.segmentUrls,
                ckptDir = File(outputDir, ".dash_segs_$safeSaveName"),
                headers = headers,
                destFile = destFile,
                onProgress = onProgress,
            )
        }

        val directBase = target.baseUrl
        if (directBase != null && isHttpUrl(directBase)) {
            return downloadSingleHttpFileResumable(directBase, headers, destFile, onProgress)
        }
        return EngineDownloadResult.Failure("DASH manifest uses an unsupported segment addressing scheme")
    }

    private fun downloadHlsKotlin(
        stream: StreamFormat,
        safeSaveName: String,
        headers: RequestHeaders,
        outputDir: String,
        initialBody: String? = null,
        onProgress: (percent: Int, speedBps: Long, etaSec: Long?) -> Unit,
    ): EngineDownloadResult {
        return try {
            var playlistUrl = stream.directUrl
            var body = initialBody ?: fetchUrlText(playlistUrl, headers)
                ?: return EngineDownloadResult.Failure("Failed to fetch playlist")

            // If pointed at a master playlist, pick best matching variant URL
            if (body.contains("#EXT-X-STREAM-INF:")) {
                val lines = body.lines().map { it.trim() }
                val firstVariant = lines.dropWhile { !it.startsWith("#EXT-X-STREAM-INF:") }
                    .drop(1)
                    .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                    ?: return EngineDownloadResult.Failure("No variant stream in master playlist")
                playlistUrl = resolveRelativeUrl(playlistUrl, firstVariant)
                if (!isHttpUrl(playlistUrl)) return EngineDownloadResult.Failure("Invalid variant URL in HLS playlist")
                body = fetchUrlText(playlistUrl, headers)
                    ?: return EngineDownloadResult.Failure("Failed to fetch variant playlist")
            }

            if (body.contains("#EXT-X-KEY:") && body.contains("SAMPLE-AES", ignoreCase = true)) {
                return EngineDownloadResult.Failure("This stream is DRM-protected and can't be downloaded")
            }

            val segments = mutableListOf<String>()
            var initMapUrl: String? = null
            for (rawLine in body.lines()) {
                val line = rawLine.trim()
                if (line.startsWith("#EXT-X-MAP:")) {
                    extractAttr(line, "URI")?.let {
                        val abs = resolveRelativeUrl(playlistUrl, it)
                        if (isHttpUrl(abs)) initMapUrl = abs
                    }
                } else if (line.isNotEmpty() && !line.startsWith("#")) {
                    val abs = resolveRelativeUrl(playlistUrl, line)
                    if (isHttpUrl(abs)) segments += abs
                }
            }
            if (segments.isEmpty()) {
                return EngineDownloadResult.Failure("No segments found in HLS playlist")
            }

            val isFmp4 = initMapUrl != null || segments.first().substringBefore('?').endsWith(".m4s", true)
            val ext = if (isFmp4) "mp4" else "ts"
            val outFile = File(outputDir, "$safeSaveName.$ext")
            val allParts = buildList {
                if (initMapUrl != null) add(initMapUrl!!)
                addAll(segments)
            }
            downloadSegmentsResumable(
                urls = allParts,
                ckptDir = File(outputDir, ".hls_segs_$safeSaveName"),
                headers = headers,
                destFile = outFile,
                onProgress = onProgress,
            )
        } catch (e: Exception) {
            Log.e("N3u8DlEngine", "Kotlin manifest download failed for ${stream.directUrl}", e)
            EngineDownloadResult.Failure(e.message ?: e.toString())
        }
    }

    private fun downloadSegmentsResumable(
        urls: List<String>,
        ckptDir: File,
        headers: RequestHeaders,
        destFile: File,
        onProgress: (percent: Int, speedBps: Long, etaSec: Long?) -> Unit,
    ): EngineDownloadResult {
        ckptDir.mkdirs()
        val startTime = System.currentTimeMillis()
        var sessionBytes = 0L
        val segFiles = ArrayList<File>(urls.size)
        var lastEmitMs = 0L
        onProgress(0, 0L, null)

        urls.forEachIndexed { idx, segUrl ->
            if (Thread.currentThread().isInterrupted) throw InterruptedException("Cancelled")
            val segFile = File(ckptDir, "seg_${idx.toString().padStart(6, '0')}.bin")
            segFiles += segFile
            if (!segFile.exists() || segFile.length() == 0L) {
                val tmpSeg = File(ckptDir, "seg_${idx.toString().padStart(6, '0')}.part")
                val req = Request.Builder().url(segUrl).apply {
                    headers.toHeaderMap().forEach { (k, v) -> header(k, v) }
                }.build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val msg = if (resp.code == 403) "HTTP 403: Forbidden" else if (resp.code == 410) "HTTP 410: Gone" else "Segment HTTP ${resp.code}"
                        return EngineDownloadResult.Failure(msg)
                    }
                    val body = resp.body ?: return EngineDownloadResult.Failure("Empty segment body")
                    val segTotal = body.contentLength()
                    var segDownloaded = 0L
                    tmpSeg.outputStream().use { out ->
                        body.byteStream().use { inp ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                if (Thread.currentThread().isInterrupted) throw InterruptedException("Cancelled")
                                val n = inp.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                segDownloaded += n
                                sessionBytes += n
                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 200L) {
                                    lastEmitMs = now
                                    val elapsedSec = ((now - startTime) / 1000.0).coerceAtLeast(0.1)
                                    val speedBps = (sessionBytes / elapsedSec).toLong()
                                    val segFrac = if (segTotal > 0) (segDownloaded.toDouble() / segTotal).coerceIn(0.0, 0.99) else 0.5
                                    val exactProgress = (idx + segFrac) / urls.size.toDouble()
                                    val pct = (exactProgress * 100.0).toInt().coerceIn(0, 99)
                                    val rem = if (exactProgress > 0.01) ((elapsedSec * (1.0 - exactProgress)) / exactProgress).toLong() else null
                                    onProgress(pct, speedBps, rem)
                                }
                            }
                        }
                        out.flush()
                    }
                    tmpSeg.renameTo(segFile)
                }
            }
            val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000.0).coerceAtLeast(0.1)
            val speedBps = (sessionBytes / elapsedSec).toLong()
            val pct = (((idx + 1) * 100) / urls.size).coerceIn(0, 100)
            val rem = if (idx + 1 < urls.size && pct > 0) {
                ((elapsedSec * (urls.size - idx - 1)) / (idx + 1)).toLong()
            } else 0L
            lastEmitMs = System.currentTimeMillis()
            onProgress(pct, speedBps, rem)
        }

        destFile.parentFile?.mkdirs()
        destFile.outputStream().use { out ->
            val buf = ByteArray(64 * 1024)
            segFiles.forEach { sf ->
                sf.inputStream().use { inp ->
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
            out.flush()
        }
        runCatching { ckptDir.deleteRecursively() }
        return if (destFile.exists() && destFile.length() > 0L) {
            EngineDownloadResult.Success(destFile.absolutePath)
        } else {
            EngineDownloadResult.Failure("Assembled stream file is empty")
        }
    }

    private fun downloadSingleHttpFileResumable(
        url: String,
        headers: RequestHeaders,
        destFile: File,
        onProgress: (percent: Int, speedBps: Long, etaSec: Long?) -> Unit,
    ): EngineDownloadResult {
        if (!isHttpUrl(url)) return EngineDownloadResult.Failure("Unsupported URL")
        destFile.parentFile?.mkdirs()
        val partFile = File("${destFile.absolutePath}.part")
        var existingBytes = if (partFile.exists()) partFile.length() else 0L

        val reqBuilder = Request.Builder().url(url)
        headers.toHeaderMap().forEach { (k, v) -> reqBuilder.header(k, v) }
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code == 416) {
                // Server rejected range; reset partial file and restart cleanly once
                partFile.delete()
                existingBytes = 0L
                val retryReq = Request.Builder().url(url).apply {
                    headers.toHeaderMap().forEach { (k, v) -> header(k, v) }
                }.build()
                httpClient.newCall(retryReq).execute().use { r2 ->
                    if (!r2.isSuccessful) {
                        val msg = if (r2.code == 403) "HTTP 403: Forbidden" else if (r2.code == 410) "HTTP 410: Gone" else "HTTP ${r2.code}"
                        return EngineDownloadResult.Failure(msg)
                    }
                    streamResponseToFile(r2, partFile, 0L, append = false, onProgress = onProgress)
                }
            } else {
                if (!resp.isSuccessful) {
                    val msg = if (resp.code == 403) "HTTP 403: Forbidden" else if (resp.code == 410) "HTTP 410: Gone" else "HTTP ${resp.code}"
                    return EngineDownloadResult.Failure(msg)
                }
                val isPartial = resp.code == 206 && existingBytes > 0L
                if (!isPartial) existingBytes = 0L
                streamResponseToFile(resp, partFile, existingBytes, append = isPartial, onProgress = onProgress)
            }
        }

        if (destFile.exists()) destFile.delete()
        if (partFile.renameTo(destFile) && destFile.length() > 0L) {
            return EngineDownloadResult.Success(destFile.absolutePath)
        }
        return EngineDownloadResult.Failure("Failed to finalize downloaded file")
    }

    private fun streamResponseToFile(
        resp: okhttp3.Response,
        partFile: File,
        startOffset: Long,
        append: Boolean,
        onProgress: (percent: Int, speedBps: Long, etaSec: Long?) -> Unit,
    ) {
        val body = resp.body ?: return
        val contentLen = body.contentLength()
        val totalBytes = if (contentLen > 0) startOffset + contentLen else -1L
        var downloaded = startOffset
        val startMs = System.currentTimeMillis()
        java.io.FileOutputStream(partFile, append).use { out ->
            body.byteStream().use { inp ->
                val buf = ByteArray(64 * 1024)
                var lastReportMs = 0L
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException("Cancelled")
                    val n = inp.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    downloaded += n
                    val now = System.currentTimeMillis()
                    if (now - lastReportMs >= 250L || (totalBytes > 0 && downloaded >= totalBytes)) {
                        lastReportMs = now
                        val elapsedSec = ((now - startMs) / 1000.0).coerceAtLeast(0.1)
                        val speed = ((downloaded - startOffset) / elapsedSec).toLong()
                        val pct = if (totalBytes > 0) {
                            ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 100)
                        } else {
                            // Incremental progress when Content-Length is omitted on chunked HLS/DASH streams
                            ((10L + (downloaded / (128L * 1024L)) * 3L)).toInt().coerceIn(5, 95)
                        }
                        val rem = if (totalBytes > 0 && speed > 0) ((totalBytes - downloaded) / speed) else null
                        onProgress(pct, speed, rem)
                    }
                }
            }
            out.flush()
        }
    }

    private fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    private fun parseIsoDurationSec(iso: String?): Double {
        if (iso.isNullOrBlank()) return 0.0
        val m = Regex("""^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$""").find(iso.trim()) ?: return 0.0
        val h = m.groupValues[1].toDoubleOrNull() ?: 0.0
        val min = m.groupValues[2].toDoubleOrNull() ?: 0.0
        val s = m.groupValues[3].toDoubleOrNull() ?: 0.0
        return h * 3600.0 + min * 60.0 + s
    }

    private fun fetchUrlText(url: String, headers: RequestHeaders): String? {
        if (!isHttpUrl(url)) return null
        val req = Request.Builder().url(url).apply {
            headers.toHeaderMap().forEach { (k, v) -> header(k, v) }
        }.build()
        return httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }
}
