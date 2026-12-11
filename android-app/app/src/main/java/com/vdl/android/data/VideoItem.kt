package com.vdl.android.data

import java.io.File

/**
 * 视频库中的一条视频记录。
 *
 * 新版本下载的视频发布在系统媒体库中，通过 [uri] 读取；[file] 仅用于 Android 10 以下
 * 或尚未迁移到媒体库的旧文件。
 */
data class VideoItem(
    val file: File?,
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
    /** 媒体库 content URI；为 null 时使用 [file]。 */
    val uri: String? = null,
    /** 媒体库中的文件名，也是元数据索引键。 */
    val displayName: String = file?.name.orEmpty(),
) {
    /** 文件名（媒体库条目与旧文件统一使用）。 */
    val name: String get() = displayName.ifBlank { file?.name.orEmpty() }

    /** 上传任务与卡片合并使用的稳定标识；文件被外部删除后仍保持稳定。 */
    val storageKey: String
        get() = uri ?: file?.absolutePath ?: "missing:${displayName.ifBlank { name }}"

    /** 有可读取的来源（媒体库条目或仍存在的文件）。 */
    val hasSource: Boolean get() = uri != null || file?.isFile == true

    companion object {
        private val ID_SUFFIX = Regex("\\s*\\[[A-Za-z0-9_-]{6,}\\]\\s*$")
        private val GENERIC_VIDEO_BY = Regex("^Video by\\s+(.+)$", RegexOption.IGNORE_CASE)

        fun fromFile(file: File): VideoItem = VideoItem(
            file = file,
            title = titleFromFileName(file.name),
            timestamp = file.lastModified(),
            sizeBytes = file.length(),
        )

        fun fromMedia(entry: MediaEntry): VideoItem = VideoItem(
            file = null,
            title = titleFromFileName(entry.displayName),
            timestamp = entry.dateMillis,
            sizeBytes = entry.sizeBytes,
            uri = entry.uri,
            displayName = entry.displayName,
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
