package com.videodownloader.app.data.engine

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Stream-copy remux only — never re-encodes (§2.2 "minimal ffmpeg, mixing only").
 */
class FfmpegRemuxer(private val appContext: Context) {

    private val binaryPath: String
        get() = File(appContext.applicationInfo.nativeLibraryDir, "libffmpeg.so").absolutePath

    /**
     * Merges [inputPaths] into one output file via `-c copy` (no re-encode).
     * Falls back to MKV container when inputs are codec-incompatible with MP4 (§4.3,
     * §7 "Silently fall back to MKV rather than failing the remux").
     */
    suspend fun remux(
        inputPaths: List<String>,
        outputDir: String,
        preferredTitle: String? = null,
        targetContainer: String? = null,
    ): DownloadOutcome = withContext(Dispatchers.IO) {
        val outContainer = targetContainer?.ifBlank { null } ?: pickContainer(inputPaths)
        var cleanTitle = preferredTitle?.replace(Regex("[\\\\/:*?\"<>|]"), "_")?.trim()?.take(80)?.ifEmpty { null }
            ?: "download_${System.currentTimeMillis()}"
        if (cleanTitle.endsWith(".$outContainer", ignoreCase = true)) {
            cleanTitle = cleanTitle.removeSuffix(".$outContainer")
        }

        val baseFile = File(outputDir, "$cleanTitle.$outContainer")
        val outputFile = if (baseFile.exists()) {
            File(outputDir, "$cleanTitle (${System.currentTimeMillis().toString().takeLast(4)}).$outContainer")
        } else {
            baseFile
        }

        try {
            // For a single file with matching extension, rename directly (instant, lossless, 100% reliable)
            if (inputPaths.size == 1) {
                val single = File(inputPaths.first())
                if (single.exists() && single.length() > 0) {
                    val singleExt = single.extension.lowercase()
                    if (singleExt == outContainer.lowercase() || (singleExt == "mp4" && outContainer == "m4v")) {
                        if (single.renameTo(outputFile)) {
                            return@withContext DownloadOutcome.Success(outputFile.absolutePath)
                        }
                    }
                }
            }

            runCatching { com.yausername.ffmpeg.FFmpeg.getInstance().init(appContext) }
            val args = mutableListOf(binaryPath, "-y")
            inputPaths.forEach { 
                args.add("-i")
                args.add(it)
            }
            
            args.add("-c")
            args.add("copy")
            
            if (inputPaths.isEmpty() || inputPaths.any { !File(it).exists() || File(it).length() <= 0L }) {
                return@withContext DownloadOutcome.Failure("Missing input stream file for remuxing")
            }

            if (inputPaths.size >= 2) {
                args.add("-map")
                args.add("0:v:0?")
                for (i in 1 until inputPaths.size) {
                    args.add("-map")
                    args.add("$i:a:0?")
                }
            } else if (inputPaths.size == 1 && outContainer in listOf("m4a", "opus", "mp3", "aac")) {
                args.add("-vn")
            }

            args.add("-hide_banner")
            args.add("-loglevel")
            args.add("error")
            args.add(outputFile.absolutePath)

            val pb = ProcessBuilder(args).redirectErrorStream(true)
            configureFfmpegEnv(appContext, pb)
            val process = pb.start()
            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()

            if (exitCode == 0 && outputFile.exists() && outputFile.length() > 0L) {
                inputPaths.forEach { path ->
                    try { File(path).delete() } catch (_: Exception) {}
                }
                DownloadOutcome.Success(outputFile.absolutePath)
            } else {
                runCatching { if (outputFile.exists() && outputFile.length() == 0L) outputFile.delete() }

                // §7 "Silently fall back to MKV rather than failing the remux"
                if (!outContainer.equals("mkv", ignoreCase = true) && inputPaths.size >= 2) {
                    val mkvFile = File(outputDir, "${outputFile.nameWithoutExtension}.mkv")
                    val mkvArgs = mutableListOf(binaryPath, "-y")
                    inputPaths.forEach { p ->
                        mkvArgs.add("-i")
                        mkvArgs.add(p)
                    }
                    mkvArgs.addAll(listOf("-c", "copy", "-map", "0:v:0?"))
                    for (i in 1 until inputPaths.size) {
                        mkvArgs.add("-map")
                        mkvArgs.add("$i:a:0?")
                    }
                    mkvArgs.addAll(listOf("-hide_banner", "-loglevel", "error", mkvFile.absolutePath))

                    val mkvSuccess = runCatching {
                        val mkvPb = ProcessBuilder(mkvArgs).redirectErrorStream(true)
                        configureFfmpegEnv(appContext, mkvPb)
                        val p = mkvPb.start()
                        p.inputStream.bufferedReader().readText()
                        p.waitFor() == 0 && mkvFile.exists() && mkvFile.length() > 0L
                    }.getOrDefault(false)

                    if (mkvSuccess) {
                        inputPaths.forEach { path ->
                            try { File(path).delete() } catch (_: Exception) {}
                        }
                        return@withContext DownloadOutcome.Success(mkvFile.absolutePath)
                    }
                    runCatching { if (mkvFile.exists() && mkvFile.length() == 0L) mkvFile.delete() }
                }

                // Native Android MediaMuxer fallback when FFmpeg binary fails or outputs 0 bytes
                if (inputPaths.size == 2) {
                    val muxedFallback = File(outputDir, "${outputFile.nameWithoutExtension}_mux.mp4")
                    if (remuxWithMediaMuxer(inputPaths[0], inputPaths[1], muxedFallback)) {
                        inputPaths.forEach { path ->
                            try { File(path).delete() } catch (_: Exception) {}
                        }
                        return@withContext DownloadOutcome.Success(muxedFallback.absolutePath)
                    }
                    runCatching { if (muxedFallback.exists()) muxedFallback.delete() }
                }

                // If single file remux/copy fails, fallback to renaming the downloaded part
                if (inputPaths.size == 1) {
                    val single = File(inputPaths.first())
                    if (single.exists() && single.length() > 0L) {
                        val fallbackFile = File(outputDir, "$cleanTitle.${single.extension}")
                        single.renameTo(fallbackFile)
                        return@withContext DownloadOutcome.Success(fallbackFile.absolutePath)
                    }
                }

                val tailError = output.lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("ffmpeg version", ignoreCase = true) }
                    .takeLast(3)
                    .joinToString(" | ")
                    .ifBlank { "FFmpeg exited with code $exitCode" }
                DownloadOutcome.Failure(tailError)
            }
        } catch (e: Exception) {
            if (inputPaths.size == 2) {
                val muxedFallback = File(outputDir, "${outputFile.nameWithoutExtension}_mux.mp4")
                if (remuxWithMediaMuxer(inputPaths[0], inputPaths[1], muxedFallback)) {
                    inputPaths.forEach { path ->
                        try { File(path).delete() } catch (_: Exception) {}
                    }
                    return@withContext DownloadOutcome.Success(muxedFallback.absolutePath)
                }
                runCatching { if (muxedFallback.exists()) muxedFallback.delete() }
            }
            if (inputPaths.size == 1) {
                val single = File(inputPaths.first())
                if (single.exists() && single.length() > 0L) {
                    val fallbackFile = File(outputDir, "$cleanTitle.${single.extension}")
                    single.renameTo(fallbackFile)
                    return@withContext DownloadOutcome.Success(fallbackFile.absolutePath)
                }
            }
            DownloadOutcome.Failure(e.message ?: "Remux failed")
        }
    }

    private fun remuxWithMediaMuxer(videoPath: String, audioPath: String, destFile: File): Boolean {
        val vExtractor = android.media.MediaExtractor()
        val aExtractor = android.media.MediaExtractor()
        var muxer: android.media.MediaMuxer? = null
        return try {
            vExtractor.setDataSource(videoPath)
            aExtractor.setDataSource(audioPath)
            var vTrackIdx = -1
            var vFormat: android.media.MediaFormat? = null
            for (i in 0 until vExtractor.trackCount) {
                val fmt = vExtractor.getTrackFormat(i)
                if (fmt.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                    vTrackIdx = i
                    vFormat = fmt
                    break
                }
            }
            var aTrackIdx = -1
            var aFormat: android.media.MediaFormat? = null
            for (i in 0 until aExtractor.trackCount) {
                val fmt = aExtractor.getTrackFormat(i)
                if (fmt.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    aTrackIdx = i
                    aFormat = fmt
                    break
                }
            }
            if (vFormat == null || aFormat == null) return false

            val vMime = vFormat.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
            val aMime = aFormat.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
            val useWebm = vMime.contains("vp8", ignoreCase = true) ||
                vMime.contains("vp9", ignoreCase = true) ||
                aMime.contains("opus", ignoreCase = true) ||
                aMime.contains("vorbis", ignoreCase = true)
            val formatCode = if (useWebm) {
                android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            } else {
                android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            }
            val finalDest = if (useWebm && !destFile.name.endsWith(".webm", ignoreCase = true)) {
                File(destFile.parentFile, "${destFile.nameWithoutExtension}.webm")
            } else {
                destFile
            }

            vExtractor.selectTrack(vTrackIdx)
            aExtractor.selectTrack(aTrackIdx)
            muxer = android.media.MediaMuxer(finalDest.absolutePath, formatCode)
            val outV = muxer.addTrack(vFormat)
            val outA = muxer.addTrack(aFormat)
            muxer.start()

            val buffer = java.nio.ByteBuffer.allocate(1024 * 1024)
            val info = android.media.MediaCodec.BufferInfo()
            while (true) {
                buffer.clear()
                val size = vExtractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = vExtractor.sampleTime
                @Suppress("DEPRECATION")
                info.flags = if ((vExtractor.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else 0
                muxer.writeSampleData(outV, buffer, info)
                vExtractor.advance()
            }
            while (true) {
                buffer.clear()
                val size = aExtractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = aExtractor.sampleTime
                info.flags = 0
                muxer.writeSampleData(outA, buffer, info)
                aExtractor.advance()
            }
            muxer.stop()
            if (finalDest != destFile && finalDest.exists() && finalDest.length() > 0L) {
                finalDest.renameTo(destFile)
            }
            destFile.exists() && destFile.length() > 0L
        } catch (_: Exception) {
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { vExtractor.release() }
            runCatching { aExtractor.release() }
        }
    }

    private fun pickContainer(inputPaths: List<String>): String {
        val allMp4Compatible = inputPaths.all {
            it.endsWith(".mp4") || it.endsWith(".m4a") || it.endsWith(".m4v")
        }
        return if (allMp4Compatible) "mp4" else "mkv"
    }

    companion object {
        fun isX86Host(): Boolean =
            Build.SUPPORTED_ABIS.any { it.contains("x86", ignoreCase = true) }

        /** True only when an x86/x86_64 host is running ARM-translated native libs via binfmt_misc. */
        fun isRunningTranslatedArm(context: Context): Boolean =
            isX86Host() && File(context.applicationInfo.nativeLibraryDir).name.startsWith("arm", ignoreCase = true)

        fun configureFfmpegEnv(context: Context, pb: ProcessBuilder) {
            // Avoid poisoning x86_64 host ndk_translation (binfmt_misc) with arm64 libandroid.so / libxml2.so
            if (isRunningTranslatedArm(context)) return
            runCatching { com.yausername.ffmpeg.FFmpeg.getInstance().init(context) }
            val ffmpegLibDir = File(context.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/lib")
            val pythonLibDir = File(context.noBackupFilesDir, "youtubedl-android/packages/python/usr/lib")
            val dirs = listOf(ffmpegLibDir, pythonLibDir).filter { it.exists() }.map { it.absolutePath }
            if (dirs.isNotEmpty()) {
                val env = pb.environment()
                val existing = env["LD_LIBRARY_PATH"].orEmpty()
                val joined = dirs.joinToString(":")
                env["LD_LIBRARY_PATH"] = if (existing.isBlank()) joined else "$joined:$existing"
            }
        }
    }
}
