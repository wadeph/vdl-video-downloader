package com.vdl.android.download

import com.vdl.android.data.VideoItem

sealed interface DownloadUiState {
    data object Idle : DownloadUiState

    /** 正在解析链接并获取视频信息。 */
    data object Preparing : DownloadUiState

    data class Downloading(
        val progress: Float,
        val etaSeconds: Long,
        val title: String,
        val creator: String,
        val platform: String,
        val thumbnailUrl: String?,
        val durationSeconds: Long,
    ) : DownloadUiState

    data class Success(
        val video: VideoItem,
        val alreadyExisted: Boolean,
    ) : DownloadUiState

    data object Cancelled : DownloadUiState

    /**
     * 应用进程在下载途中被系统回收；URL 与进度已保存，可继续重试。
     */
    data class Interrupted(
        val title: String = "",
        val progress: Float = 0f,
    ) : DownloadUiState

    data class Error(
        val message: String,
        val retryable: Boolean = false,
        /** 失败链接所属平台（YouTube / Instagram / X），用于选择恢复入口。 */
        val platform: String? = null,
        /** 卡片上的主操作：直接重试、设置 YouTube 会话、登录 Instagram/X 等。 */
        val recovery: DownloadRecovery = DownloadRecovery.NONE,
        /** 失败的规范化链接；设置会话返回后用于确认仍然是同一个视频。 */
        val failedUrl: String? = null,
        /** 用户已为对应平台保存会话，卡片改为提供“重试这个视频”。 */
        val retryAfterSetup: Boolean = false,
    ) : DownloadUiState
}
