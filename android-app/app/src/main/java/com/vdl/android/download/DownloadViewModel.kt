package com.vdl.android.download

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vdl.android.R
import com.vdl.android.cloud.CloudException
import com.vdl.android.cloud.CloudTexts
import com.vdl.android.cloud.SocialRepository
import com.vdl.android.data.BatchPreview
import com.vdl.android.data.LibraryEntry
import com.vdl.android.data.LinkParser
import com.vdl.android.data.ParsedLink
import com.vdl.android.data.VideoRepository
import com.vdl.android.data.buildBatchPreview
import com.vdl.android.data.parseBatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 视频库数据源（Firebase Lite）：只包含本机视频。
 * 云备份/云端视频库已移除，账号与社交由 [SocialRepository] 负责。
 */
class DownloadViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = VideoRepository(application)
    private val socialRepository = SocialRepository.get(application)
    private val downloadController = DownloadController.get(application)

    /** 下载状态由应用级控制器持有，Activity 退出/重建不会清除。 */
    val state: StateFlow<DownloadUiState> = downloadController.state

    /** 队列（不含正在下载的项）。 */
    val queue: StateFlow<DownloadQueueUiState> = downloadController.queueUi

    private val _localVideos = MutableStateFlow<List<LibraryEntry>>(emptyList())
    private val _refreshing = MutableStateFlow(false)

    val entries: StateFlow<List<LibraryEntry>> = _localVideos.asStateFlow()

    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** 分享确认页传来的链接；由 DownloadFragment 消费，避免依赖页面是否已创建。 */
    private val _pendingSharedLink = MutableStateFlow<String?>(null)
    val pendingSharedLink: StateFlow<String?> = _pendingSharedLink.asStateFlow()

    init {
        refreshVideos()
        viewModelScope.launch {
            downloadController.completed.collect {
                // 下载在后台完成时 ViewModel 可能不在；重新进入后由初始刷新兜底。
                refreshVideos()
            }
        }
    }

    fun refreshVideos() {
        viewModelScope.launch {
            _refreshing.value = true
            try {
                val items = withContext(Dispatchers.IO) {
                    repository.listVideos().map(::LibraryEntry)
                }
                _localVideos.value = items
            } finally {
                _refreshing.value = false
            }
        }
    }

    /** 下拉刷新与重试统一入口。 */
    fun refreshAll() {
        refreshVideos()
        viewModelScope.launch { runCatching { socialRepository.refreshProfile() } }
    }

    fun startDownload(rawInput: String) = downloadController.start(rawInput)

    /** 解析批量输入并剔除队列中已有的链接，用于加入队列前的预览。 */
    fun previewBatch(rawInput: String): BatchPreview =
        buildBatchPreview(LinkParser.parseBatch(rawInput), downloadController.queuedKeys())

    fun enqueueBatch(links: List<ParsedLink>) = downloadController.enqueueBatch(links)

    fun enqueueSharedBatch(links: List<ParsedLink>) {
        downloadController.enqueueBatch(links)
    }

    fun removeQueued(id: String) = downloadController.removeQueued(id)

    fun retryQueued(id: String) = downloadController.retryFailed(id)

    fun resumeQueue() = downloadController.resumeQueue()

    fun queueSharedLink(url: String) {
        _pendingSharedLink.value = url
    }

    fun consumeSharedLink() {
        _pendingSharedLink.value = null
    }

    fun retry() = downloadController.retry()

    fun cancelDownload() = downloadController.cancel()

    /** 手动把已下载的视频分享到关注者动态（自动分享关闭或失败后的补充入口）。 */
    fun shareToFollowers(entry: LibraryEntry) {
        if (!socialRepository.isConfigured || socialRepository.account.value == null) {
            emitMessage(R.string.cloud_error_not_configured)
            return
        }
        viewModelScope.launch {
            try {
                val shared = socialRepository.publishDownload(entry, force = true)
                emitMessage(
                    if (shared) {
                        R.string.share_to_followers_done
                    } else {
                        R.string.share_to_followers_disabled
                    },
                )
            } catch (error: CloudException) {
                emitMessage(CloudTexts.error(getApplication(), error.error))
            }
        }
    }

    fun deleteLocalCopy(entry: LibraryEntry) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { repository.deleteVideo(entry.local) }
            if (deleted) {
                refreshVideos()
                emitMessage(R.string.video_deleted)
            } else {
                emitMessage(R.string.video_delete_failed)
            }
        }
    }

    private fun emitMessage(resId: Int) {
        _messages.tryEmit(getApplication<Application>().getString(resId))
    }

    private fun emitMessage(text: String) {
        _messages.tryEmit(text)
    }
}
