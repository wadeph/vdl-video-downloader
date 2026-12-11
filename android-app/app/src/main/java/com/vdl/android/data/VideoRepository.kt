package com.vdl.android.data

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * 视频库数据源。
 *
 * Android 10 及以上以系统媒体库 Movies/VDL 为准；下载先落到应用专属暂存目录，
 * 完成后发布到媒体库并删除暂存文件。低版本仍以暂存目录中的文件为准。
 */
class VideoRepository(context: Context) {

    private val appContext = context.applicationContext
    private val metadataStore = VideoMetadataStore(appContext)

    /** 下载暂存目录。发布到媒体库后，这里的文件会被删除。 */
    val downloadDirectory: File
        get() {
            val base = appContext.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                ?: File(appContext.filesDir, "videos")
            return File(base, "VDL").apply { if (!exists()) mkdirs() }
        }

    fun listVideos(): List<VideoItem> {
        val metadata = metadataStore.readAll()
        val present = buildList {
            if (MediaLibrary.isSupported()) {
                addAll(MediaLibrary.query(appContext).map { toItem(it, metadata[it.displayName]) })
            }
            addAll(legacyItems(metadata))
        }
        // 文件被文件管理器/相册删除后，元数据仍在：保留卡片并标记为不可用。
        val missing = MissingVideoIndex.from(metadataStore.readAll(), present)
        return (present + missing).sortedWith(
            compareByDescending<VideoItem> { it.timestamp }.thenBy { it.title },
        )
    }

    fun findByRemoteId(remoteId: String, platform: String? = null): VideoItem? {
        if (remoteId.isBlank()) return null
        return listVideos().firstOrNull {
            it.hasSource && matchesRemoteId(it, remoteId, platform)
        }
    }

    /**
     * 把刚下载完成的文件发布到媒体库，并按最终文件名保存元数据。
     * 发布失败或系统低于 Android 10 时保留文件本身，视频库仍可正常使用。
     */
    fun publishDownloaded(
        file: File,
        metadata: VideoMetadata,
        dateMillis: Long = file.lastModified(),
    ): VideoItem {
        if (!MediaLibrary.isSupported()) {
            saveMetadata(file.name, metadata)
            removeStaleMissingMetadata(file.name, metadata)
            return VideoItem.fromFile(file)
        }
        val taken = MediaLibrary.query(appContext).map { it.displayName }.toSet()
        val name = MediaLibrary.uniqueName(file.name, taken)
        val entry = MediaLibrary.publish(appContext, file, name, dateMillis)
            ?: return run {
                saveMetadata(file.name, metadata)
                removeStaleMissingMetadata(file.name, metadata)
                VideoItem.fromFile(file)
            }
        saveMetadata(entry.displayName, metadata)
        removeStaleMissingMetadata(entry.displayName, metadata)
        file.delete()
        return toItem(entry, metadata)
    }

    fun saveMetadata(displayName: String, metadata: VideoMetadata) {
        if (displayName.isBlank()) return
        metadataStore.put(displayName, metadata)
    }

    /** 上传预约成功后记录云端视频 ID，供视频库合并本机与云端记录。 */
    fun updateCloudId(displayName: String, cloudId: String) {
        if (displayName.isBlank() || cloudId.isBlank()) return
        metadataStore.update(displayName) { existing ->
            existing?.copy(cloudId = cloudId) ?: VideoMetadata(
                title = VideoItem.titleFromFileName(displayName),
                cloudId = cloudId,
            )
        }
    }

    fun deleteVideo(item: VideoItem): Boolean {
        if (!item.hasSource) {
            if (item.name.isBlank()) return false
            return runCatching { metadataStore.remove(item.name) }.isSuccess
        }
        val uri = item.uri
        if (uri != null) {
            val deleted = MediaLibrary.delete(appContext, uri)
            runCatching { metadataStore.remove(item.name) }
            // 已被其他应用删除时同样视为成功，避免卡片残留。
            return deleted || !MediaLibrary.exists(appContext, uri)
        }
        val file = item.file ?: return false
        return deleteLegacyFile(file)
    }

    /**
     * 重新下载同名/同 ID 的视频后，清掉指向旧文件名、且文件已不存在的元数据，
     * 避免视频库里同时出现一个可用卡片和一个灰色占位。
     */
    private fun removeStaleMissingMetadata(keepName: String, metadata: VideoMetadata) {
        val remoteId = metadata.remoteId.trim()
        if (remoteId.isBlank()) return
        val presentNames = buildSet {
            if (MediaLibrary.isSupported()) {
                addAll(MediaLibrary.query(appContext).map { it.displayName })
            }
            downloadDirectory.listFiles()?.forEach { file ->
                if (file.isFile) add(file.name)
            }
        }
        metadataStore.readAll().forEach { (name, stored) ->
            if (name == keepName || name in presentNames) return@forEach
            if (matchesRemoteId(MissingVideoIndex.of(name, stored), remoteId, metadata.platform)) {
                runCatching { metadataStore.remove(name) }
            }
        }
    }

    /** 只允许删除暂存目录内的视频源文件，避免任意路径删除。 */
    private fun deleteLegacyFile(file: File): Boolean {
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
        // Orphaned metadata is ignored by listVideos(), whose source of truth is media entries.
        if (deleted) runCatching { metadataStore.remove(target.name) }
        return deleted
    }

    /**
     * 旧版本留下的文件：Android 10 及以上自动迁移到媒体库后删除原文件；
     * 迁移失败的继续以文件形式展示，下次刷新再试。
     */
    private fun legacyItems(metadata: Map<String, VideoMetadata>): List<VideoItem> {
        val files = downloadDirectory.listFiles() ?: return emptyList()
        val mediaFiles = files.asSequence()
            .filter { it.isFile && !it.name.startsWith(".") && MediaLibrary.isMediaFileName(it.name) }
            .toList()
        if (mediaFiles.isEmpty()) return emptyList()
        if (!MediaLibrary.isSupported()) {
            return mediaFiles.map { toItem(it, metadata[it.name]) }
        }
        synchronized(MIGRATION_LOCK) {
            val taken = MediaLibrary.query(appContext).map { it.displayName }.toMutableSet()
            val now = System.currentTimeMillis()
            return mediaFiles.mapNotNull { file ->
                // 刚下载完成的文件可能正被发布流程使用，先跳过，下次刷新再迁移。
                if (now - file.lastModified() < MIGRATION_GRACE_MS) {
                    return@mapNotNull toItem(file, metadata[file.name])
                }
                val name = MediaLibrary.uniqueName(file.name, taken)
                val entry = MediaLibrary.publish(appContext, file, name, file.lastModified())
                if (entry == null) {
                    toItem(file, metadata[file.name])
                } else {
                    taken += entry.displayName
                    if (entry.displayName != file.name) {
                        metadata[file.name]?.let { metadataStore.put(entry.displayName, it) }
                        runCatching { metadataStore.remove(file.name) }
                    }
                    file.delete()
                    toItem(entry, metadataStore.readAll()[entry.displayName] ?: metadata[file.name])
                }
            }
        }
    }

    private fun toItem(entry: MediaEntry, metadata: VideoMetadata?): VideoItem {
        val fileTitle = VideoItem.titleFromFileName(entry.displayName)
        val storedTitle = metadata?.title?.trim().orEmpty()
        val genericFromTitle = VideoItem.creatorFromGenericTitle(storedTitle)
            .ifBlank { VideoItem.creatorFromGenericTitle(fileTitle) }
        val creator = metadata?.creator?.trim().orEmpty().ifBlank { genericFromTitle }
        val title = resolveTitle(storedTitle, creator, fileTitle, genericFromTitle)
        return VideoItem(
            file = null,
            title = title,
            timestamp = entry.dateMillis,
            sizeBytes = entry.sizeBytes,
            creator = creator,
            platform = metadata?.platform?.trim().orEmpty(),
            durationSeconds = metadata?.durationSeconds ?: 0L,
            likeCount = metadata?.likeCount ?: 0L,
            webpageUrl = metadata?.webpageUrl?.takeIf { it.isNotBlank() },
            thumbnailUrl = metadata?.thumbnailUrl?.takeIf { it.isNotBlank() },
            remoteId = metadata?.remoteId?.takeIf { it.isNotBlank() },
            cloudId = metadata?.cloudId?.takeIf { it.isNotBlank() },
            uri = entry.uri,
            displayName = entry.displayName,
        )
    }

    private fun toItem(file: File, metadata: VideoMetadata?): VideoItem {
        val fileTitle = VideoItem.titleFromFileName(file.name)
        val storedTitle = metadata?.title?.trim().orEmpty()
        val genericFromTitle = VideoItem.creatorFromGenericTitle(storedTitle)
            .ifBlank { VideoItem.creatorFromGenericTitle(fileTitle) }
        val creator = metadata?.creator?.trim().orEmpty().ifBlank { genericFromTitle }
        val title = resolveTitle(storedTitle, creator, fileTitle, genericFromTitle)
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
            displayName = file.name,
        )
    }

    private fun resolveTitle(
        storedTitle: String,
        creator: String,
        fileTitle: String,
        genericFromTitle: String,
    ): String = when {
        storedTitle.isBlank() -> creator.ifBlank { fileTitle }
        genericFromTitle.isNotBlank() -> creator.ifBlank { genericFromTitle }
        else -> storedTitle
    }

    companion object {
        private val MIGRATION_LOCK = Any()
        private const val MIGRATION_GRACE_MS = 2 * 60 * 1000L

        internal fun matchesRemoteId(item: VideoItem, remoteId: String, platform: String?): Boolean {
            if (remoteId.isBlank()) return false
            if (item.remoteId != remoteId && !item.name.contains("[$remoteId]")) return false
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
    }
}
