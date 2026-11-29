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

    data class Error(
        val message: String,
        val needsLogin: Boolean = false,
        val retryable: Boolean = false,
    ) : DownloadUiState
}
