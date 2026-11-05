package com.vdl.android.download

import java.io.File
import java.util.Locale

/** Resolves only yt-dlp's explicitly reported final media file. */
object DownloadOutput {
    private const val PREFIX = "VDL_FILE:"
    private val extensions = setOf("mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "ts")

    fun findFile(output: String, directory: File): File? {
        val root = directory.canonicalFile
        return output.lineSequence()
            .filter { it.startsWith(PREFIX) }
            .mapNotNull { line ->
                runCatching { File(line.removePrefix(PREFIX).trim()).canonicalFile }.getOrNull()
            }
            .filter { it.parentFile == root && it.isFile }
            .filter { it.extension.lowercase(Locale.ROOT) in extensions }
            .lastOrNull()
    }
}
