package com.vdl.android.data

import java.io.File

/** 视频库中的一条视频记录，直接由下载目录中的文件生成。 */
data class VideoItem(
    val file: File,
    val title: String,
    val timestamp: Long,
    val sizeBytes: Long,
    val creator: String = "",
    val platform: String = "",
    val durationSeconds: Long = 0L,
    val likeCount: Long = 0L,
    val webpageUrl: String? = null,
    val thumbnailUrl: String? = null,
    val remoteId: String? = null,
    val cloudId: String? = null,
) {
    companion object {
        private val ID_SUFFIX = Regex("\\s*\\[[A-Za-z0-9_-]{6,}\\]\\s*$")
        private val GENERIC_VIDEO_BY = Regex("^Video by\\s+(.+)$", RegexOption.IGNORE_CASE)

        fun fromFile(file: File): VideoItem = VideoItem(
            file = file,
            title = titleFromFileName(file.name),
            timestamp = file.lastModified(),
            sizeBytes = file.length(),
        )

        fun titleFromFileName(fileName: String): String {
            val base = fileName.substringBeforeLast('.', fileName)
            return base.replace(ID_SUFFIX, "").trim().ifBlank { base }
        }

        /** “Video by xxx” 这类通用标题无法区分视频，退回使用创作者名。 */
        fun creatorFromGenericTitle(title: String): String =
            GENERIC_VIDEO_BY.matchEntire(title.trim())
                ?.groupValues
                ?.get(1)
                ?.trim()
                .orEmpty()
    }
}
