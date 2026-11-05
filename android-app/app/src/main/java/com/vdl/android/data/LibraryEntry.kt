package com.vdl.android.data

import com.vdl.android.cloud.CloudSyncStatus
import com.vdl.android.cloud.CloudVideo
import com.vdl.android.cloud.UploadProgress
import com.vdl.android.cloud.UploadWorkState
import java.io.File
import java.util.Locale

/**
 * 视频库中的一张卡片。可能只有本机文件、只有云端记录，或两者合并。
 * 合并后仍只显示一张卡片，并通过 [syncStatus] 表达上传/同步状态。
 */
data class LibraryEntry(
    val local: VideoItem?,
    val cloud: CloudVideo?,
    val syncStatus: CloudSyncStatus,
    val uploadProgress: Int? = null,
    val uploadError: String = "",
) {
    init {
        require(local != null || cloud != null) { "LibraryEntry needs a local or cloud video" }
    }

    val key: String
        get() = cloud?.id ?: local?.file?.absolutePath.orEmpty()

    val file: File? get() = local?.file

    val title: String
        get() = local?.title?.takeIf { it.isNotBlank() }
            ?: cloud?.title?.takeIf { it.isNotBlank() }
            ?: local?.file?.name
            ?: cloud?.fileName.orEmpty()

    val creator: String
        get() = local?.creator?.takeIf { it.isNotBlank() } ?: cloud?.creator.orEmpty()

    val platform: String
        get() = local?.platform?.takeIf { it.isNotBlank() } ?: cloud?.platform.orEmpty()

    val durationSeconds: Long
        get() = local?.durationSeconds?.takeIf { it > 0L } ?: cloud?.durationSeconds ?: 0L

    /** 平台返回的点赞数；旧下载或平台未提供时为 0，界面不显示。 */
    val likeCount: Long
        get() = local?.likeCount?.takeIf { it > 0L } ?: cloud?.likeCount ?: 0L

    val timestamp: Long
        get() = local?.timestamp?.takeIf { it > 0L } ?: cloud?.downloadedAt ?: 0L

    val sizeBytes: Long
        get() = local?.file?.takeIf { it.isFile }?.length()
            ?: local?.sizeBytes?.takeIf { it > 0L }
            ?: cloud?.sizeBytes
            ?: 0L

    val webpageUrl: String?
        get() = local?.webpageUrl?.takeIf { it.isNotBlank() }
            ?: cloud?.webpageUrl?.takeIf { it.isNotBlank() }

    val thumbnailUrl: String?
        get() = cloud?.thumbnailUrl?.takeIf { it.isNotBlank() }
            ?: local?.thumbnailUrl?.takeIf { it.isNotBlank() }

    val remoteId: String?
        get() = local?.remoteId?.takeIf { it.isNotBlank() }
            ?: cloud?.sourceId?.takeIf { it.isNotBlank() }

    /** 本机文件存在，可离线播放/分享。 */
    val offlineAvailable: Boolean get() = local != null && local.file.isFile

    /** 只有云端记录、本机没有文件。 */
    val cloudOnly: Boolean get() = local == null && cloud != null

    val cloudAvailable: Boolean get() = cloud?.isAvailable == true
    val canBackup: Boolean get() = local != null && cloud == null
    val canDeleteLocal: Boolean get() = local != null
    val canDeleteCloud: Boolean get() = cloud != null
}

object LibraryMerger {

    fun merge(
        localVideos: List<VideoItem>,
        cloudVideos: List<CloudVideo>,
        uploads: Map<String, UploadProgress> = emptyMap(),
    ): List<LibraryEntry> {
        val cloudById = cloudVideos.associateBy { it.id }
        val cloudBySource = cloudVideos
            .asSequence()
            .filter { it.sourceId.isNotBlank() && it.platform.isNotBlank() }
            .associateBy { it.platform.lowercase(Locale.ROOT) to it.sourceId }
        val matchedCloudIds = mutableSetOf<String>()

        val entries = localVideos.map { local ->
            val cloud = local.cloudId
                ?.takeIf { it.isNotBlank() }
                ?.let(cloudById::get)
                ?: local.remoteId
                    ?.takeIf { it.isNotBlank() && local.platform.isNotBlank() }
                    ?.let { cloudBySource[local.platform.lowercase(Locale.ROOT) to it] }
            if (cloud != null) matchedCloudIds += cloud.id

            val progress = uploads[local.file.absolutePath]
            val status = when {
                cloud?.isAvailable == true -> CloudSyncStatus.SYNCED
                progress?.state == UploadWorkState.UPLOADING -> CloudSyncStatus.UPLOADING
                progress?.state == UploadWorkState.FAILED -> CloudSyncStatus.FAILED
                progress?.state == UploadWorkState.QUEUED -> CloudSyncStatus.QUEUED
                progress?.state == UploadWorkState.SUCCEEDED ->
                    if (cloud != null) CloudSyncStatus.QUEUED else CloudSyncStatus.LOCAL_ONLY
                cloud != null -> CloudSyncStatus.QUEUED
                else -> CloudSyncStatus.LOCAL_ONLY
            }

            LibraryEntry(
                local = local,
                cloud = cloud,
                syncStatus = status,
                uploadProgress = progress?.progress?.takeIf {
                    status == CloudSyncStatus.UPLOADING
                },
                uploadError = progress?.error.orEmpty(),
            )
        }

        val cloudOnly = cloudVideos
            .filterNot { it.id in matchedCloudIds }
            .map { cloud ->
                LibraryEntry(
                    local = null,
                    cloud = cloud,
                    syncStatus = if (cloud.isAvailable) {
                        CloudSyncStatus.SYNCED
                    } else {
                        CloudSyncStatus.QUEUED
                    },
                )
            }

        return (entries + cloudOnly).sortedWith(
            compareByDescending<LibraryEntry> { it.timestamp }.thenBy { it.title },
        )
    }
}
