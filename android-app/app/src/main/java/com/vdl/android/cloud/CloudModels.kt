package com.vdl.android.cloud

/** 云端 API 的错误类型；界面据此显示可本地化的中文/英文提示。 */
enum class CloudError {
    NOT_CONFIGURED,
    UNAUTHENTICATED,
    PERMISSION_DENIED,
    NOT_FOUND,
    QUOTA_EXCEEDED,
    FILE_TOO_LARGE,
    INVALID_DATA,
    CONFLICT,
    OFFLINE,
    SERVER,
    STORAGE,
    HASH_MISMATCH,
    UNKNOWN,
}

class CloudException(
    val error: CloudError,
    cause: Throwable? = null,
    val serverMessage: String? = null,
) : Exception(serverMessage, cause)

data class CloudVideo(
    val id: String,
    val status: String,
    val fileName: String,
    val title: String,
    val creator: String,
    val platform: String,
    val durationSeconds: Long,
    val likeCount: Long = 0L,
    val webpageUrl: String,
    val sourceId: String,
    val sizeBytes: Long,
    val contentType: String,
    val downloadedAt: Long,
    val sha256: String = "",
    val thumbnailUrl: String? = null,
    val hasPrivateThumbnail: Boolean = false,
) {
    val isAvailable: Boolean get() = status == "available"
    val isPending: Boolean get() = status == "pending_upload"
}

data class CloudUsage(
    val usedBytes: Long = 0L,
    val reservedBytes: Long = 0L,
) {
    val totalBytes: Long get() = usedBytes + reservedBytes
}

data class CloudLimits(
    val maxFileBytes: Long = 0L,
    val maxThumbnailBytes: Long = 0L,
    val userQuotaBytes: Long = 0L,
    val playbackUrlTtlMinutes: Long = 60L,
)

data class CloudLibrary(
    val videos: List<CloudVideo>,
    val usage: CloudUsage,
    val limits: CloudLimits,
    val syncedAt: Long,
)

data class CloudBegin(
    val videoId: String,
    val status: String,
    val alreadyAvailable: Boolean,
    val uploadPath: String,
    val thumbnailPath: String?,
    val usage: CloudUsage,
    val limits: CloudLimits,
)

data class CloudMediaUrl(
    val videoId: String,
    val url: String,
    val thumbnailUrl: String?,
    val fileName: String,
    val contentType: String,
    val sizeBytes: Long,
    val expiresAt: Long,
)

data class CloudUploadRequest(
    val videoId: String,
    val sha256: String,
    val fileName: String,
    val title: String,
    val creator: String,
    val platform: String,
    val durationSeconds: Long,
    val likeCount: Long = 0L,
    val webpageUrl: String,
    val sourceId: String,
    val sizeBytes: Long,
    val contentType: String,
    val downloadedAt: Long,
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "videoId" to videoId,
        "sha256" to sha256,
        "fileName" to fileName,
        "title" to title,
        "creator" to creator,
        "platform" to platform,
        "durationSeconds" to durationSeconds,
        "likeCount" to likeCount,
        "webpageUrl" to webpageUrl,
        "sourceId" to sourceId,
        "sizeBytes" to sizeBytes,
        "contentType" to contentType,
        "downloadedAt" to downloadedAt,
    )
}

enum class CloudSyncStatus {
    LOCAL_ONLY,
    QUEUED,
    UPLOADING,
    SYNCED,
    FAILED,
}

enum class UploadWorkState {
    QUEUED,
    UPLOADING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
}

data class UploadProgress(
    val localPath: String,
    val state: UploadWorkState,
    val progress: Int = 0,
    val error: String = "",
)
