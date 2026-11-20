package com.vdl.android.data

import java.io.File

/**
 * 视频库中的一张卡片。Firebase Lite 模式下视频只存在于本机，
 * 因此这里只包装一条 [VideoItem]，不再有云端记录与同步状态。
 */
data class LibraryEntry(val local: VideoItem) {

    val key: String get() = local.storageKey

    val file: File? get() = local.file

    val title: String
        get() = local.title.takeIf { it.isNotBlank() }
            ?: local.name

    val creator: String get() = local.creator

    val platform: String get() = local.platform

    val durationSeconds: Long get() = local.durationSeconds

    /** 平台返回的点赞数；旧下载或平台未提供时为 0，界面不显示。 */
    val likeCount: Long get() = local.likeCount

    val timestamp: Long get() = local.timestamp

    val sizeBytes: Long get() = local.sizeBytes

    val webpageUrl: String?
        get() = local.webpageUrl?.takeIf { it.isNotBlank() }

    val thumbnailUrl: String?
        get() = local.thumbnailUrl?.takeIf { it.isNotBlank() }

    val remoteId: String?
        get() = local.remoteId?.takeIf { it.isNotBlank() }

    /** 本机来源可用（媒体库条目或旧文件仍存在）。 */
    val offlineAvailable: Boolean get() = local.hasSource

    val canDeleteLocal: Boolean get() = local.hasSource
}
