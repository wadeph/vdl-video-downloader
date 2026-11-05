package com.vdl.android.data

import android.content.Context
import android.os.Environment
import java.io.File
import java.util.Locale

/** 管理下载目录与视频列表，不依赖数据库，目录即数据源。 */
class VideoRepository(context: Context) {

    private val appContext = context.applicationContext
    private val metadataStore = VideoMetadataStore(appContext)

    val downloadDirectory: File
        get() {
            val base = appContext.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                ?: File(appContext.filesDir, "videos")
            return File(base, "VDL").apply { if (!exists()) mkdirs() }
        }

    fun listVideos(): List<VideoItem> {
        val files = downloadDirectory.listFiles() ?: return emptyList()
        val metadata = metadataStore.readAll()
        return files.asSequence()
            .filter { it.isFile && !it.name.startsWith(".") }
            .filter { it.extension.lowercase(Locale.ROOT) in MEDIA_EXTENSIONS }
            .map { toItem(it, metadata[it.name]) }
            .sortedWith(compareByDescending<VideoItem> { it.timestamp }.thenBy { it.title })
            .toList()
    }

    fun findByRemoteId(remoteId: String, platform: String? = null): VideoItem? {
        if (remoteId.isBlank()) return null
        return listVideos().firstOrNull { matchesRemoteId(it, remoteId, platform) }
    }

    fun saveMetadata(file: File, metadata: VideoMetadata) {
        metadataStore.put(file.name, metadata)
    }

    /** 上传预约成功后记录云端视频 ID，供视频库合并本机与云端记录。 */
    fun updateCloudId(file: File, cloudId: String) {
        if (cloudId.isBlank()) return
        metadataStore.update(file.name) { existing ->
            existing?.copy(cloudId = cloudId) ?: VideoMetadata(
                title = VideoItem.titleFromFileName(file.name),
                cloudId = cloudId,
            )
        }
    }

    /** 只允许删除下载目录内的视频源文件，避免任意路径删除。 */
    fun deleteVideo(file: File): Boolean {
        val directory = runCatching { downloadDirectory.canonicalFile }.getOrNull() ?: return false
        val target = runCatching { file.canonicalFile }.getOrNull() ?: return false
        if (target.parentFile != directory) return false
        if (!target.isFile && target.exists()) return false
        if (!target.exists()) {
            runCatching { metadataStore.remove(target.name) }
            return true
        }
        val deleted = target.delete()
        // Deletion succeeded even if a damaged/unwritable index cannot be cleaned.
        // Orphaned metadata is ignored by listVideos(), whose source of truth is files.
        if (deleted) runCatching { metadataStore.remove(target.name) }
        return deleted
    }

    private fun toItem(file: File, metadata: VideoMetadata?): VideoItem {
        val fileTitle = VideoItem.titleFromFileName(file.name)
        val storedTitle = metadata?.title?.trim().orEmpty()
        val genericFromTitle = VideoItem.creatorFromGenericTitle(storedTitle)
            .ifBlank { VideoItem.creatorFromGenericTitle(fileTitle) }
        val creator = metadata?.creator?.trim().orEmpty().ifBlank { genericFromTitle }
        val title = when {
            storedTitle.isBlank() -> creator.ifBlank { fileTitle }
            genericFromTitle.isNotBlank() -> creator.ifBlank { genericFromTitle }
            else -> storedTitle
        }
        return VideoItem(
            file = file,
            title = title,
            timestamp = file.lastModified(),
            sizeBytes = file.length(),
            creator = creator,
            platform = metadata?.platform?.trim().orEmpty(),
            durationSeconds = metadata?.durationSeconds ?: 0L,
            likeCount = metadata?.likeCount ?: 0L,
            webpageUrl = metadata?.webpageUrl?.takeIf { it.isNotBlank() },
            thumbnailUrl = metadata?.thumbnailUrl?.takeIf { it.isNotBlank() },
            remoteId = metadata?.remoteId?.takeIf { it.isNotBlank() },
            cloudId = metadata?.cloudId?.takeIf { it.isNotBlank() },
        )
    }

    companion object {
        internal fun matchesRemoteId(item: VideoItem, remoteId: String, platform: String?): Boolean {
            if (remoteId.isBlank()) return false
            if (item.remoteId != remoteId && !item.file.name.contains("[$remoteId]")) return false
            if (platform.isNullOrBlank()) return true
            val itemPlatform = item.platform.ifBlank {
                val link = item.webpageUrl?.let(LinkParser::parse) as? LinkResult.Valid
                when (link?.link?.kind) {
                    LinkKind.YOUTUBE_SHORT, LinkKind.YOUTUBE_VIDEO -> "YouTube"
                    LinkKind.INSTAGRAM_REEL, LinkKind.INSTAGRAM_POST, LinkKind.INSTAGRAM_IGTV -> "Instagram"
                    LinkKind.X_VIDEO -> "X"
                    null -> ""
                }
            }
            return itemPlatform.equals(platform.trim(), ignoreCase = true)
        }

        val MEDIA_EXTENSIONS = setOf(
            "mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "ts",
        )
    }
}
