package com.vdl.android.download

import com.vdl.android.data.ParsedLink
import com.vdl.android.data.platformName
import com.vdl.android.data.queueKey
import java.util.UUID

enum class QueuedDownloadState {
    PENDING,
    ACTIVE,
    FAILED,
    INTERRUPTED,
}

/** 下载队列中的一项。列表顺序即添加顺序，同一时间只有一项处于 ACTIVE。 */
data class QueuedDownload(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val videoId: String,
    val platform: String,
    val title: String = "",
    val state: QueuedDownloadState = QueuedDownloadState.PENDING,
    val error: String = "",
    val needsLogin: Boolean = false,
    /** 单链接快速下载沿用“下载完成自动分享到关注者”的现有行为；批量项保持本机。 */
    val autoShare: Boolean = false,
    /** 进程恢复的中断项在重试前先查本机视频库，避免重复下载。 */
    val checkLibraryBeforeStart: Boolean = false,
    val addedAt: Long = 0L,
) {
    val key: String get() = queueKey(platform, videoId)
}

internal fun ParsedLink.toQueuedDownload(autoShare: Boolean, now: Long): QueuedDownload =
    QueuedDownload(
        url = url,
        videoId = videoId,
        platform = kind.platformName(),
        autoShare = autoShare,
        addedAt = now,
    )

/** 下载页展示的队列状态（不含正在下载的项，正在下载由状态卡展示）。 */
data class DownloadQueueUiState(
    val items: List<QueuedDownload> = emptyList(),
    val resumeRequired: Boolean = false,
) {
    val unfinishedCount: Int
        get() = items.count {
            it.state == QueuedDownloadState.PENDING || it.state == QueuedDownloadState.INTERRUPTED
        }
}
