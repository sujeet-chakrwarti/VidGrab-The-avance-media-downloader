package com.videodownloader.app.data.engine

import android.content.Context
import com.videodownloader.app.data.model.*
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Wraps `io.github.junkfood02.youtubedl-android`. Handles:
 *  - page-URL extraction -> FetchResult (§2.1)
 *  - direct progressive downloads (yt-dlp's own downloader)
 *
 * NOTE: youtubedl-android's exact API surface shifts between releases — verify method
 * names (`YoutubeDL.getInfo`, `YoutubeDLRequest`, `VideoInfo.formats`) against whatever
 * version is pinned in app/build.gradle.kts before first compile.
 */
class YtDlpEngine(private val appContext: Context) {

    private var initialized = false

    suspend fun ensureInitialized() = withContext(Dispatchers.IO) {
        if (!initialized) {
            try {
                YoutubeDL.getInstance().init(appContext)
                initialized = true
            } catch (e: Exception) {
                throw RuntimeException(
                    "yt-dlp engine failed to initialize. This device's CPU architecture may not be supported. Error: ${e.message}",
                    e
                )
            }
        }
    }

    /**
     * Updates yt-dlp to the latest nightly build in the background.
     * YouTube frequently breaks older yt-dlp versions; keeping it fresh
     * is critical for extracting all available formats (especially HD+).
     */
    suspend fun updateYtDlp() = withContext(Dispatchers.IO) {
        try {
            ensureInitialized()
            val result = YoutubeDL.getInstance().updateYoutubeDL(
                appContext,
                YoutubeDL.UpdateChannel.STABLE
            )
            if (result == com.yausername.youtubedl_android.YoutubeDL.UpdateStatus.DONE) {
                android.util.Log.i("YtDlpEngine", "yt-dlp updated successfully")
            } else {
                android.util.Log.d("YtDlpEngine", "yt-dlp already up to date")
            }
        } catch (e: Exception) {
            android.util.Log.w("YtDlpEngine", "yt-dlp update failed (non-fatal): ${e.message}")
        }
    }

    suspend fun extract(url: String, headers: RequestHeaders): RouteResult = withContext(Dispatchers.IO) {
        try {
            ensureInitialized()
            val request = YoutubeDLRequest(url).apply {
                addOption("--no-playlist")
                addOption("--no-check-certificates")
                addOption("--socket-timeout", "10")
                addOption("--extractor-retries", "1")
                addOption("--no-warnings")
                headers.userAgent?.let { addOption("--user-agent", it) }
                headers.referer?.let { addOption("--referer", it) }
                headers.cookie?.let { addOption("--add-header", "Cookie:$it") }
                headers.origin?.let { addOption("--add-header", "Origin:$it") }
                headers.custom.forEach { h -> addOption("--add-header", "${h.key}:${h.value}") }
            }
            val info = YoutubeDL.getInstance().getInfo(request)
            val formats: List<VideoFormat> = info.formats.orEmpty()

            if (formats.isEmpty()) return@withContext RouteResult.EmptyFormatList

            val mix = mutableListOf<StreamFormat>()
            val videoOnly = mutableListOf<StreamFormat>()
            val audioOnly = mutableListOf<StreamFormat>()

            for (f in formats) {
                // Ignore storyboard / mhtml images / non-media formats (§7)
                if (f.ext.equals("mhtml", ignoreCase = true)) continue
                if (f.formatId?.startsWith("sb") == true) continue
                val hasVideo = !f.vcodec.isNullOrEmpty() && f.vcodec != "none"
                val hasAudio = !f.acodec.isNullOrEmpty() && f.acodec != "none"
                if (!hasVideo && !hasAudio) continue
                val isManifest = f.url?.let { u -> u.contains(".m3u8") || u.contains(".mpd") } ?: false

                val parsedHeight = when {
                    f.height > 0 -> f.height
                    f.formatId == "18" -> 360
                    f.formatId == "22" -> 720
                    else -> Regex("(\\d{3,4})p").find(f.formatNote.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
                        ?: Regex("(\\d{3,4})p").find(f.format.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
                        ?: 0
                }

                val qualityLabel: String = when {
                    parsedHeight > 0 -> "${parsedHeight}p"
                    !f.formatNote.isNullOrBlank() -> f.formatNote ?: "media"
                    f.abr > 0 -> "${f.abr}kbps"
                    else -> "media"
                }

                val estimatedSize = when {
                    f.fileSize > 0 -> f.fileSize
                    f.fileSizeApproximate > 0 -> f.fileSizeApproximate
                    else -> {
                        val clen = Regex("[?&]clen=([0-9]+)").find(f.url.orEmpty())?.groupValues?.get(1)?.toLongOrNull()
                        if (clen != null && clen > 0) {
                            clen
                        } else {
                            val totalBitrate = if (f.tbr > 0) f.tbr else if (f.abr > 0) f.abr else 0
                            val durationSec = info.duration.toLong()
                            if (totalBitrate > 0 && durationSec > 0) {
                                (totalBitrate.toLong() * 1000L * durationSec) / 8L
                            } else null
                        }
                    }
                }

                val sf = StreamFormat(
                    id = f.formatId.orEmpty(),
                    kind = when {
                        hasVideo && hasAudio -> StreamKind.MIX
                        hasVideo -> StreamKind.VIDEO_ONLY
                        else -> StreamKind.AUDIO_ONLY
                    },
                    qualityLabel = qualityLabel,
                    codec = "${f.vcodec ?: "-"} / ${f.acodec ?: "-"}",
                    container = f.ext.orEmpty(),
                    estimatedSizeBytes = estimatedSize,
                    effectiveResolutionPx = parsedHeight,
                    directUrl = f.url.orEmpty(),
                    isAdaptiveManifest = isManifest,
                )
                when (sf.kind) {
                    StreamKind.MIX -> mix += sf
                    StreamKind.VIDEO_ONLY -> videoOnly += sf
                    StreamKind.AUDIO_ONLY -> audioOnly += sf
                }
            }

            // "Virtual mix" rule (§4.3, §0.2): synthesize video+audio pairings for each resolution
            // so Mix isn't capped at whatever low-res combined stream the site actually serves.
            val allMix = synthesizeMixStreams(videoOnly, audioOnly, mix)

            val subtitles = emptyList<SubtitleTrack>()

            val sortedAudioOnly = audioOnly.sortedWith(
                compareByDescending<StreamFormat> {
                    Regex("(\\d+)").find(it.qualityLabel)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                }.thenByDescending { it.estimatedSizeBytes ?: 0L }
            )

            RouteResult.Fetched(
                FetchResult(
                    sourceUrl = url,
                    pageTitle = info.title,
                    thumbnailUrl = info.thumbnail,
                    mixStreams = allMix,
                    videoOnlyStreams = videoOnly.sortedByDescending { it.effectiveResolutionPx },
                    audioOnlyStreams = sortedAudioOnly,
                    subtitles = subtitles,
                    headers = headers,
                )
            )
        } catch (e: Exception) {
            // §7: "Surface the underlying yt-dlp error message directly, don't paraphrase it"
            RouteResult.ExtractorError(e.message ?: e.toString())
        }
    }

    suspend fun probeDirectUrl(url: String, headers: RequestHeaders): RouteResult = withContext(Dispatchers.IO) {
        // A bare direct-media URL still needs to go through yt-dlp's generic extractor
        // to build a single-entry format list consistent with FetchResult's shape.
        extract(url, headers)
    }

    suspend fun download(
        downloadId: String,
        stream: StreamFormat,
        headers: RequestHeaders,
        outputDir: String,
        threadCount: Int,
        onProgress: (percent: Int, speedBps: Long, etaSec: Long?) -> Unit,
    ): EngineDownloadResult = withContext(Dispatchers.IO) {
        ensureInitialized()
        try {
            val outDir = File(outputDir).apply { mkdirs() }
            val downloadTarget = stream.directUrl.ifEmpty { stream.id }
            val effectiveThreads = threadCount.coerceIn(1, 32)

            val ext = stream.container.ifBlank { "mp4" }
            val safeName = stream.qualityLabel.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val partType = stream.kind.name.lowercase()
            val expectedOutputFile = File(outDir, "dl_${downloadId}_${partType}_${safeName}.$ext")

            val request = YoutubeDLRequest(downloadTarget).apply {
                if (stream.directUrl.isEmpty()) {
                    addOption("-f", stream.id)
                }
                addOption("-N", effectiveThreads.toString())
                addOption("--concurrent-fragments", effectiveThreads.toString())
                addOption("-c") // --continue: resume partial .part files
                addOption("-o", expectedOutputFile.absolutePath)
                headers.userAgent?.let { addOption("--user-agent", it) }
                headers.referer?.let { addOption("--referer", it) }
                headers.cookie?.let { addOption("--add-header", "Cookie:$it") }
            }

            val speedRegex = Regex("(?i)([0-9.]+)(K|M|G)?i?B/s")
            YoutubeDL.getInstance().execute(request) { progress, etaSeconds, line ->
                var speedBps = 0L
                val match = speedRegex.find(line ?: "")
                if (match != null) {
                    val value = match.groupValues[1].toFloatOrNull() ?: 0f
                    val multiplier = when (match.groupValues.getOrNull(2)?.uppercase()) {
                        "K" -> 1024L
                        "M" -> 1024L * 1024L
                        "G" -> 1024L * 1024L * 1024L
                        else -> 1L
                    }
                    speedBps = (value * multiplier).toLong()
                }
                onProgress(progress.toInt(), speedBps, etaSeconds)
            }

            if (expectedOutputFile.exists() && expectedOutputFile.length() > 0) {
                EngineDownloadResult.Success(expectedOutputFile.absolutePath)
            } else {
                // If named with title or alternate extension by yt-dlp, find the newest file
                val newest = outDir.listFiles()?.filter { it.lastModified() >= expectedOutputFile.lastModified() - 10000 }
                    ?.maxByOrNull { it.lastModified() }
                if (newest != null && newest.exists() && newest.length() > 0) {
                    EngineDownloadResult.Success(newest.absolutePath)
                } else {
                    EngineDownloadResult.Failure("Downloaded file not found in $outputDir")
                }
            }
        } catch (e: Exception) {
            EngineDownloadResult.Failure(e.message ?: e.toString())
        }
    }
}
