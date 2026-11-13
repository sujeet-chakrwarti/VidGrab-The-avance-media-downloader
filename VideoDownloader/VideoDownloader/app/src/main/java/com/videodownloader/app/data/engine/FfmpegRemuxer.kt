package com.videodownloader.app.data.engine

import android.content.Context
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

            val args = mutableListOf(binaryPath, "-y")
            inputPaths.forEach { 
                args.add("-i")
                args.add(it)
            }
            
            args.add("-c")
            args.add("copy")
            
            if (inputPaths.size >= 2) {
                args.add("-map")
                args.add("0:v")
                for (i in 1 until inputPaths.size) {
                    args.add("-map")
                    args.add("$i:a")
                }
            } else if (inputPaths.size == 1 && outContainer in listOf("m4a", "opus", "mp3", "aac")) {
                args.add("-vn")
            }

            args.add(outputFile.absolutePath)
            
            val process = ProcessBuilder(args).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()
            
            if (exitCode == 0 && outputFile.exists() && outputFile.length() > 0) {
                inputPaths.forEach { path ->
                    try { File(path).delete() } catch (_: Exception) {}
                }
                DownloadOutcome.Success(outputFile.absolutePath)
            } else {
                // If single file remux/copy fails, fallback to renaming the downloaded part
                if (inputPaths.size == 1) {
                    val single = File(inputPaths.first())
                    if (single.exists() && single.length() > 0) {
                        val fallbackFile = File(outputDir, "$cleanTitle.${single.extension}")
                        single.renameTo(fallbackFile)
                        return@withContext DownloadOutcome.Success(fallbackFile.absolutePath)
                    }
                }
                DownloadOutcome.Failure("FFmpeg exited with code $exitCode\nOutput: $output")
            }
        } catch (e: Exception) {
            if (inputPaths.size == 1) {
                val single = File(inputPaths.first())
                if (single.exists() && single.length() > 0) {
                    val fallbackFile = File(outputDir, "$cleanTitle.${single.extension}")
                    single.renameTo(fallbackFile)
                    return@withContext DownloadOutcome.Success(fallbackFile.absolutePath)
                }
            }
            DownloadOutcome.Failure(e.message ?: "Remux failed")
        }
    }

    private fun pickContainer(inputPaths: List<String>): String {
        val allMp4Compatible = inputPaths.all {
            it.endsWith(".mp4") || it.endsWith(".m4a") || it.endsWith(".m4v")
        }
        return if (allMp4Compatible) "mp4" else "mkv"
    }
}
