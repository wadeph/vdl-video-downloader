package com.vdl.android.download

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.vdl.android.R
import com.vdl.android.cloud.SocialRepository
import com.vdl.android.data.CookieStore
import com.vdl.android.data.LibraryEntry
import com.vdl.android.data.LinkParser
import com.vdl.android.data.LinkResult
import com.vdl.android.data.ParsedLink
import com.vdl.android.data.VideoRepository
import com.vdl.android.ui.LinkTexts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 应用级下载队列。下载任务不再属于 Activity/ViewModel，切换后台、Activity
 * 被销毁或重新创建都不会取消；前台服务负责让进程在下载期间保持存活。
 *
 * 队列按添加顺序串行执行，同一时间只有一项在下载。队列与下载会话都持久化到应用
 * 私有目录；进程被系统回收后，下次启动会恢复未完成项并等待用户点击“继续队列”。
 */
class DownloadController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val repository = VideoRepository(appContext)
    private val engine = YtDlpEngine(appContext, repository, CookieStore(appContext))
    private val socialRepository = SocialRepository.get(appContext)
    private val queueStore = DownloadQueueStore(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow<DownloadUiState>(DownloadUiState.Idle)
    val state: StateFlow<DownloadUiState> = _state.asStateFlow()

    private val _queueUi = MutableStateFlow(DownloadQueueUiState())
    val queueUi: StateFlow<DownloadQueueUiState> = _queueUi.asStateFlow()

    /** 串行队列是否仍在推进；前台服务据此保持/结束。 */
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _completed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val completed: SharedFlow<Unit> = _completed.asSharedFlow()

    private val queue = DownloadQueue(queueStore.load())
    private val queueWrites = Channel<List<QueuedDownload>>(Channel.CONFLATED)

    private var job: Job? = null

    @Volatile
    private var activeAttempt: DownloadAttempt? = null

    private var activeItemId: String? = null
    private var resumeRequired = false
    private var pumping = false
    private var lastFailedId: String? = null

    init {
        resumeRequired = queue.restoreAfterProcessDeath()
        publishQueue()
        if (queue.snapshot().isNotEmpty()) {
            persistQueue()
        }
        scope.launch(Dispatchers.IO) {
            for (snapshot in queueWrites) {
                runCatching { queueStore.save(snapshot) }
                    .onFailure { Log.w(TAG, "could not persist download queue", it) }
            }
        }
    }

    /** 单链接快速路径：空闲时立即开始，忙碌时按顺序加入队列。 */
    fun start(rawInput: String) {
        when (val result = LinkParser.parse(rawInput)) {
            is LinkResult.Invalid -> {
                _state.value = DownloadUiState.Error(
                    LinkTexts.error(appContext, result.error),
                )
            }

            is LinkResult.Valid -> enqueue(listOf(result.link), autoShare = true)
        }
    }

    /** 批量入队：不自动分享到关注者，下载完成后仍可从视频库手动分享。 */
    fun enqueueBatch(links: List<ParsedLink>) {
        enqueue(links, autoShare = false)
    }

    fun queuedKeys(): Set<String> = queue.existingKeys()

    fun removeQueued(id: String) {
        if (!queue.remove(id)) return
        if (lastFailedId == id) lastFailedId = null
        // 队列已没有未完成项时解除“暂停”，否则之后新增的链接永远不会启动。
        if (resumeRequired && !queue.hasUnfinished()) resumeRequired = false
        persistQueue()
        publishQueue()
    }

    fun retryFailed(id: String) {
        if (!queue.retry(id)) return
        if (lastFailedId == id) lastFailedId = null
        persistQueue()
        publishQueue()
        pump()
    }

    /** 状态卡上的“重试”只针对最近一次失败的项。 */
    fun retry() {
        lastFailedId?.let(::retryFailed)
    }

    /** 进程恢复后由用户确认：把中断项重新放回等待队列并继续。 */
    fun resumeQueue() {
        if (_running.value) return
        if (!queue.hasUnfinished()) {
            resumeRequired = false
            publishQueue()
            return
        }
        queue.resumeInterrupted()
        resumeRequired = false
        persistQueue()
        publishQueue()
        pump()
    }

    /** 取消当前项并继续下一项；被取消的项不会保留在队列中。 */
    fun cancel() {
        val attempt = activeAttempt ?: return
        val itemId = activeItemId
        attempt.cancel()
        activeAttempt = null
        activeItemId = null
        engine.cancel()
        job?.cancel()
        if (itemId != null && queue.remove(itemId)) {
            persistQueue()
            publishQueue()
        }
        lastFailedId = null
        _state.value = DownloadUiState.Cancelled
    }

    private fun enqueue(links: List<ParsedLink>, autoShare: Boolean) {
        val added = queue.add(links, autoShare, System.currentTimeMillis())
        if (added == 0) return
        persistQueue()
        publishQueue()
        pump()
    }

    /** 取下一个等待项；中断恢复的项先查本机视频库，已存在则直接跳过。 */
    private fun pump() {
        if (resumeRequired || pumping || job != null) return
        pumping = true
        scope.launch {
            var continuePumping = false
            try {
                val next = queue.firstPending()
                if (next == null) {
                    _running.value = false
                    return@launch
                }
                val alreadyDownloaded = next.checkLibraryBeforeStart &&
                    runCatching { alreadyInLibrary(next) }.getOrDefault(false)
                if (alreadyDownloaded) {
                    queue.remove(next.id)
                    persistQueue()
                    publishQueue()
                    continuePumping = true
                } else if (job == null) {
                    startItem(next)
                }            } finally {
                pumping = false
                if (continuePumping) pump()
            }
        }
    }

    private suspend fun alreadyInLibrary(item: QueuedDownload): Boolean =
        withContext(Dispatchers.IO) {
            repository.findByRemoteId(item.videoId, item.platform)
        } != null

    private fun startItem(item: QueuedDownload) {
        queue.markActive(item.id)
        persistQueue()
        publishQueue()
        _running.value = true

        val attempt = DownloadAttempt()
        activeAttempt = attempt
        activeItemId = item.id
        _state.value = DownloadUiState.Preparing

        runCatching { DownloadService.start(appContext) }
            .onFailure { Log.w(TAG, "could not start download service", it) }

        val newJob = scope.launch {
            runDownload(item, attempt)
        }
        job = newJob
        newJob.invokeOnCompletion {
            scope.launch {
                // 旧任务不能清除新任务的引用。
                if (job === newJob) job = null
                if (activeAttempt === attempt) activeAttempt = null
                if (activeItemId == item.id) activeItemId = null
                // 前一项确认停止后再开始下一项。
                pump()
            }
        }
    }

    private suspend fun runDownload(
        item: QueuedDownload,
        attempt: DownloadAttempt,
    ) {
        var lastProgressAt = 0L
        try {
            val info = engine.fetchInfo(item.url)
            attempt.ensureLive()
            if (queue.updateTitle(item.id, info.title)) {
                persistQueue()
                publishQueue()
            }

            val existing = withContext(Dispatchers.IO) {
                repository.findByRemoteId(info.id, info.platform)
            }
            attempt.ensureLive()
            if (existing != null) {
                succeed(item, attempt, DownloadUiState.Success(existing, alreadyExisted = true))
                return
            }

            val initial = DownloadUiState.Downloading(
                progress = 0f,
                etaSeconds = -1L,
                title = info.title,
                creator = info.creator,
                platform = info.platform,
                thumbnailUrl = info.thumbnailUrl,
                durationSeconds = info.durationSeconds,
            )
            attempt.publishIfLive(initial)

            val outcome = engine.download(item.url, info) { progress, etaSeconds ->
                if (!attempt.isLive(activeAttempt)) return@download
                if (progress < 0f) return@download
                val now = SystemClock.elapsedRealtime()
                if (now - lastProgressAt >= 120L || progress >= 100f) {
                    lastProgressAt = now
                    val normalized = progress.coerceIn(0f, 100f)
                    attempt.publishIfLive(
                        initial.copy(
                            progress = normalized,
                            etaSeconds = etaSeconds,
                        ),
                    )
                }
            }
            attempt.ensureLive()

            succeed(
                item,
                attempt,
                DownloadUiState.Success(
                    outcome.video,
                    alreadyExisted = outcome.alreadyExisted,
                ),
            )

            // 仅单链接快速路径保留“下载完成自动分享”；批量项保持本机。
            if (!outcome.alreadyExisted && item.autoShare) {
                runCatching {
                    socialRepository.publishDownload(LibraryEntry(outcome.video))
                }.onFailure {
                    Log.w(TAG, "could not publish download to followers", it)
                }
            }
        } catch (e: DownloadCancelledException) {
            finishCancelled(attempt)
        } catch (e: DownloadException) {
            fail(
                item,
                attempt,
                DownloadUiState.Error(
                    message = e.message
                        ?: appContext.getString(R.string.download_failed_fallback),
                    needsLogin = e.needsLogin,
                    retryable = true,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(
                item,
                attempt,
                DownloadUiState.Error(
                    appContext.getString(
                        R.string.download_error_detail,
                        e.message ?: appContext.getString(R.string.download_error_unknown),
                    ),
                    retryable = true,
                ),
            )
        }
    }

    private fun succeed(
        item: QueuedDownload,
        attempt: DownloadAttempt,
        state: DownloadUiState.Success,
    ) {
        if (!attempt.isLive(activeAttempt)) return
        attempt.retire()
        activeAttempt = null
        activeItemId = null
        if (queue.remove(item.id)) {
            persistQueue()
            publishQueue()
        }
        _state.value = state
        _completed.tryEmit(Unit)
    }

    private fun fail(
        item: QueuedDownload,
        attempt: DownloadAttempt,
        state: DownloadUiState.Error,
    ) {
        if (!attempt.isLive(activeAttempt)) return
        attempt.retire()
        activeAttempt = null
        activeItemId = null
        if (queue.markFailed(item.id, state.message, state.needsLogin)) {
            lastFailedId = item.id
        }
        persistQueue()
        publishQueue()
        _state.value = state
    }

    private fun finishCancelled(attempt: DownloadAttempt) {
        if (!attempt.isLive(activeAttempt)) return
        attempt.retire()
        activeAttempt = null
        activeItemId = null
        _state.value = DownloadUiState.Cancelled
    }

    private fun persistQueue() {
        queueWrites.trySend(queue.snapshot())
    }

    private fun publishQueue() {
        _queueUi.value = DownloadQueueUiState(
            items = queue.uiItems(),
            resumeRequired = resumeRequired && queue.hasUnfinished(),
        )
    }

    private fun DownloadAttempt.ensureLive() {
        if (!isLive(activeAttempt)) throw DownloadCancelledException()
    }

    private fun DownloadAttempt.publishIfLive(state: DownloadUiState) {
        if (isLive(activeAttempt)) _state.value = state
    }

    companion object {
        private const val TAG = "VDL"

        @Volatile
        private var instance: DownloadController? = null

        fun get(context: Context): DownloadController =
            instance ?: synchronized(this) {
                instance ?: DownloadController(context.applicationContext).also {
                    instance = it
                }
            }
    }
}

/**
 * 单次下载身份。取消或结束的尝试不能再发布进度/结果，迟到的回调会被忽略。
 */
internal class DownloadAttempt {
    @Volatile
    private var retired = false

    fun cancel() {
        retired = true
    }

    fun retire() {
        retired = true
    }

    fun isLive(current: DownloadAttempt?): Boolean = !retired && current === this
}
