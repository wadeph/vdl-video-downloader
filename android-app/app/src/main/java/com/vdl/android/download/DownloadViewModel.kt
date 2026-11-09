package com.vdl.android.download

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.vdl.android.R
import com.vdl.android.auth.AuthUser
import com.vdl.android.cloud.CloudError
import com.vdl.android.cloud.CloudException
import com.vdl.android.cloud.CloudLibrary
import com.vdl.android.cloud.CloudRepository
import com.vdl.android.cloud.CloudTexts
import com.vdl.android.cloud.CloudUploadScheduler
import com.vdl.android.data.LibraryEntry
import com.vdl.android.data.LibraryMerger
import com.vdl.android.data.VideoItem
import com.vdl.android.data.VideoRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = VideoRepository(application)
    private val cloudRepository = CloudRepository.get(application)
    private val downloadController = DownloadController.get(application)
    private val workManager = WorkManager.getInstance(application)

    /** 下载状态由应用级控制器持有，Activity 退出/重建不会清除。 */
    val state: StateFlow<DownloadUiState> = downloadController.state

    private val _localVideos = MutableStateFlow<List<VideoItem>>(emptyList())
    private val _refreshingLocal = MutableStateFlow(false)

    private val workInfos = workManager.getWorkInfosByTagFlow(CloudUploadScheduler.TAG)
        .onStart { emit(emptyList()) }
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    private val uploadStates = combine(workInfos, cloudRepository.account) { infos, account ->
        CloudUploadScheduler.toProgress(infos, account?.uid)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** 本机 + 云端合并后的视频库；每张卡片只出现一次。 */
    val entries: StateFlow<List<LibraryEntry>> = combine(
        _localVideos,
        cloudRepository.library,
        uploadStates,
    ) { local, cloud, uploads ->
        LibraryMerger.merge(local, cloud?.videos.orEmpty(), uploads)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val refreshing: StateFlow<Boolean> = combine(
        _refreshingLocal,
        cloudRepository.loading,
    ) { local, cloud -> local || cloud }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val cloudAccount: StateFlow<AuthUser?> = cloudRepository.account
    val cloudLibrary: StateFlow<CloudLibrary?> = cloudRepository.library
    val cloudLoading: StateFlow<Boolean> = cloudRepository.loading
    val cloudOffline: StateFlow<Boolean> = cloudRepository.offline
    val cloudError: StateFlow<CloudError?> = cloudRepository.error

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var lastSucceededUploads = 0

    init {
        refreshVideos()
        viewModelScope.launch {
            downloadController.completed.collect {
                // 下载在后台完成时 ViewModel 可能不在；重新进入后由初始刷新兜底。
                refreshVideos()
                cloudRepository.refresh()
            }
        }
        viewModelScope.launch {
            workInfos.collect { infos ->
                val succeeded = infos.count { it.state == WorkInfo.State.SUCCEEDED }
                if (succeeded > lastSucceededUploads) {
                    // Worker 已把 cloudId 写回 video_metadata.json；重新扫描本机文件，
                    // 才能把本机卡片与云端记录合并为一张。
                    refreshVideos()
                    cloudRepository.refresh()
                }
                lastSucceededUploads = succeeded
            }
        }
        viewModelScope.launch {
            cloudRepository.sessionExpired.collect {
                emitMessage(getApplication<Application>().getString(R.string.cloud_error_signed_out))
            }
        }
    }

    fun cloudConfigured(): Boolean = cloudRepository.isCloudConfigured

    fun refreshVideos() {
        viewModelScope.launch {
            _refreshingLocal.value = true
            try {
                val items = withContext(Dispatchers.IO) { repository.listVideos() }
                _localVideos.value = items
            } finally {
                _refreshingLocal.value = false
            }
        }
    }

    /** 下拉刷新与重试统一入口：本机列表 + 云端列表。 */
    fun refreshAll() {
        refreshVideos()
        viewModelScope.launch { cloudRepository.refresh() }
    }

    fun startDownload(rawInput: String) = downloadController.start(rawInput)

    fun retry() = downloadController.retry()

    fun cancelDownload() = downloadController.cancel()

    fun backupToCloud(entry: LibraryEntry) {
        val local = entry.local ?: return
        if (!cloudRepository.isCloudConfigured) {
            emitMessage(getApplication<Application>().getString(R.string.cloud_error_not_configured))
            return
        }
        val queued = cloudRepository.enqueueBackup(local, replace = true)
        emitMessage(
            if (queued) R.string.cloud_upload_queued else R.string.cloud_error_signed_out,
        )
    }

    fun retryUpload(entry: LibraryEntry) {
        if (entry.uploadError.isNotBlank()) {
            _messages.tryEmit(entry.uploadError)
        }
        backupToCloud(entry)
    }

    /** 把已上传的视频手动分享到关注者动态（自动分享失败或关闭后的补充入口）。 */
    fun shareToFollowers(entry: LibraryEntry) {
        val cloud = entry.cloud ?: return
        val social = com.vdl.android.cloud.SocialRepository.get(getApplication())
        if (!social.isConfigured || social.account.value == null) {
            emitMessage(R.string.cloud_error_not_configured)
            return
        }
        viewModelScope.launch {
            try {
                val shared = social.shareToFeed(cloud.id)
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
        val item = entry.local ?: return
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { repository.deleteVideo(item) }
            if (deleted) {
                refreshVideos()
                emitMessage(
                    if (entry.cloud != null) {
                        R.string.local_copy_deleted_cloud_kept
                    } else {
                        R.string.video_deleted
                    },
                )
            } else {
                emitMessage(R.string.video_delete_failed)
            }
        }
    }

    fun deleteCloudVideo(entry: LibraryEntry) {
        val cloud = entry.cloud ?: return
        viewModelScope.launch {
            try {
                val deleted = cloudRepository.deleteCloudVideo(cloud.id)
                refreshVideos()
                emitMessage(
                    if (deleted) R.string.cloud_video_deleted else R.string.cloud_video_delete_failed,
                )
            } catch (error: com.vdl.android.cloud.CloudException) {
                emitMessage(CloudTexts.error(getApplication(), error.error))
            }
        }
    }

    fun downloadCloudCopy(entry: LibraryEntry) {
        val cloud = entry.cloud ?: return
        viewModelScope.launch {
            emitMessage(R.string.cloud_download_started)
            try {
                cloudRepository.downloadToLocal(cloud)
                refreshVideos()
                emitMessage(R.string.cloud_download_done)
            } catch (error: com.vdl.android.cloud.CloudException) {
                emitMessage(CloudTexts.error(getApplication(), error.error))
            } catch (error: Exception) {
                emitMessage(getApplication<Application>().getString(R.string.cloud_error_storage))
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
