package com.vdl.android.download

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.vdl.android.R
import com.vdl.android.cloud.SocialRepository
import com.vdl.android.data.CookieStore
import com.vdl.android.data.CookieText
import com.vdl.android.data.LibraryEntry
import com.vdl.android.data.LinkParser
import com.vdl.android.data.LinkResult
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
 * 应用级下载会话。下载任务不再属于 Activity/ViewModel，切换后台、Activity
 * 被销毁或重新创建都不会取消；前台服务负责让进程在下载期间保持存活。
 *
 * 如果进程仍被系统回收，[DownloadSessionStore] 中的会话会在下次启动时恢复为
 * [DownloadUiState.Interrupted]，用户可继续重试（yt-dlp 会复用已有临时文件）。
 */
class DownloadController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val repository = VideoRepository(appContext)
    private val engine = YtDlpEngine(appContext, repository, CookieStore(appContext))
    private val socialRepository = SocialRepository.get(appContext)
    private val sessionStore = DownloadSessionStore(appContext)
    private val sessionPersistence = DownloadSessionPersistence(sessionStore)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow<DownloadUiState>(DownloadUiState.Idle)
    val state: StateFlow<DownloadUiState> = _state.asStateFlow()

    private val _completed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val completed: SharedFlow<Unit> = _completed.asSharedFlow()

    private sealed interface PersistOp {
        data class Save(val attempt: DownloadAttempt, val session: DownloadSession) : PersistOp
        data class Clear(val attempt: DownloadAttempt?) : PersistOp
    }

    private val persistOps = Channel<PersistOp>(Channel.UNLIMITED)

    private var job: Job? = null

    @Volatile
    private var activeAttempt: DownloadAttempt? = null

    private var lastUrl: String? = null

    init {
        sessionStore.load()?.let { saved ->
            lastUrl = saved.url
            _state.value = DownloadUiState.Interrupted(
                title = saved.title,
                progress = saved.progress,
            )
        }
        scope.launch(Dispatchers.IO) {
            for (operation in persistOps) {
                runCatching {
                    when (operation) {
                        is PersistOp.Save -> sessionPersistence.save(operation.attempt, operation.session)
                        is PersistOp.Clear -> sessionPersistence.clear(operation.attempt)
                    }
                }.onFailure {
                    Log.w(TAG, "could not persist download session", it)
                }
            }
        }
    }

    fun start(rawInput: String) {
        if (job?.isCompleted == false) return
        when (val result = LinkParser.parse(rawInput)) {
            is LinkResult.Invalid -> {
                if (_state.value is DownloadUiState.Interrupted) {
                    enqueueClear()
                }
                _state.value = DownloadUiState.Error(
                    LinkTexts.error(appContext, result.error),
                )
            }

            is LinkResult.Valid -> startUrl(result.link.url)
        }
    }

    fun retry() {
        lastUrl?.let(::startUrl)
    }

    /**
     * 用户为失败链接保存了平台会话。只标记状态，不自动开始下载：
     * 用户仍需在失败卡片上确认“重试这个视频”，避免设置页返回时突然偷跑。
     */
    fun onPlatformSessionSaved(platform: String, requestUrl: String?) {
        val state = _state.value as? DownloadUiState.Error ?: return
        if (!RecoveryGate.canOfferRetry(state, lastUrl, platform, requestUrl)) return
        _state.value = state.copy(retryAfterSetup = true)
    }

    /** 只重试刚补过会话的那条失败链接；期间换过链接或已在下载则忽略。 */
    fun retryFailedVideo() {
        val state = _state.value as? DownloadUiState.Error ?: return
        val running = job?.isCompleted == false
        if (!RecoveryGate.canStartRetry(state, lastUrl, running)) return
        state.failedUrl?.let(::startUrl)
    }

    /** 用户取消当前下载；已中断但未重试的持久化会话也会被清除。 */
    fun cancel() {
        val attempt = activeAttempt
        if (job?.isActive != true || attempt == null) {
            if (_state.value is DownloadUiState.Interrupted) {
                enqueueClear()
                _state.value = DownloadUiState.Cancelled
            }
            return
        }
        attempt.cancel()
        activeAttempt = null
        engine.cancel()
        job?.cancel()
        enqueueClear(attempt)
        _state.value = DownloadUiState.Cancelled
        DownloadService.stop(appContext)
    }

    private fun startUrl(url: String) {
        if (job?.isCompleted == false) return

        lastUrl = url
        val attempt = DownloadAttempt()
        activeAttempt = attempt
        _state.value = DownloadUiState.Preparing

        // 必须在启动服务/下载前落盘，进程随后被回收时才能恢复中断状态。
        runCatching { sessionPersistence.begin(attempt, DownloadSession(url)) }
            .onFailure { Log.w(TAG, "could not save pending download", it) }

        runCatching { DownloadService.start(appContext) }
            .onFailure { Log.w(TAG, "could not start download service", it) }

        val newJob = scope.launch {
            runDownload(url, attempt)
        }
        job = newJob
        newJob.invokeOnCompletion {
            // 旧任务不能清除新任务的引用。
            if (job === newJob) job = null
            if (activeAttempt === attempt) activeAttempt = null
        }
    }

    private suspend fun runDownload(
        url: String,
        attempt: DownloadAttempt,
    ) {
        var lastProgressAt = 0L
        var lastSavedAt = 0L
        try {
            val info = engine.fetchInfo(url)
            attempt.ensureLive()

            val existing = withContext(Dispatchers.IO) {
                repository.findByRemoteId(info.id, info.platform)
            }
            attempt.ensureLive()
            if (existing != null) {
                succeed(attempt, DownloadUiState.Success(existing, alreadyExisted = true))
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
            persist(attempt, DownloadSession(url, info.title, 0f))
            attempt.ensureLive()

            val outcome = engine.download(url, info) { progress, etaSeconds ->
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
                    if (now - lastSavedAt >= 1_000L || normalized >= 100f) {
                        lastSavedAt = now
                        persist(attempt, DownloadSession(url, info.title, normalized))
                    }
                }
            }
            attempt.ensureLive()

            succeed(
                attempt,
                DownloadUiState.Success(
                    outcome.video,
                    alreadyExisted = outcome.alreadyExisted,
                ),
            )

            // 新下载完成且用户开启自动分享时，发布到关注者动态；失败不影响下载结果。
            if (!outcome.alreadyExisted) {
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
                attempt,
                errorState(
                    url = url,
                    kind = e.kind,
                    message = e.message ?: appContext.getString(R.string.download_failed_fallback),
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(
                attempt,
                errorState(
                    url = url,
                    kind = FailureKind.OTHER,
                    message = appContext.getString(
                        R.string.download_error_detail,
                        e.message ?: appContext.getString(R.string.download_error_unknown),
                    ),
                ),
            )
        }
    }

    private fun errorState(
        url: String,
        kind: FailureKind,
        message: String,
    ): DownloadUiState.Error {
        val platform = DownloadRecoveryRouter.platformOfLink(url)
        return DownloadUiState.Error(
            message = when {
                kind == FailureKind.AUDIENCE ->
                    appContext.getString(R.string.download_error_audience_restricted)
                kind == FailureKind.LOGIN -> loginMessage(platform)
                else -> message
            },
            retryable = DownloadRecoveryRouter.retryable(kind),
            platform = platform,
            recovery = DownloadRecoveryRouter.route(kind, platform),
            failedUrl = url,
        )
    }

    /** 鉴权失败时给出对应平台的具体入口，而不是笼统地指向账号设置。 */
    private fun loginMessage(platform: String?): String = appContext.getString(
        when (platform) {
            CookieText.PLATFORM_YOUTUBE -> R.string.download_error_login_youtube
            CookieText.PLATFORM_INSTAGRAM -> R.string.download_error_login_instagram
            CookieText.PLATFORM_X -> R.string.download_error_login_x
            else -> R.string.download_error_login_required
        },
    )

    private fun succeed(attempt: DownloadAttempt, state: DownloadUiState.Success) {
        if (!attempt.isLive(activeAttempt)) return
        attempt.retire()
        activeAttempt = null
        enqueueClear(attempt)
        _state.value = state
        DownloadService.stop(appContext)
        _completed.tryEmit(Unit)
    }

    private fun fail(attempt: DownloadAttempt, state: DownloadUiState.Error) {
        if (!attempt.isLive(activeAttempt)) return
        attempt.retire()
        activeAttempt = null
        enqueueClear(attempt)
        _state.value = state
        DownloadService.stop(appContext)
    }

    private fun finishCancelled(attempt: DownloadAttempt) {
        if (!attempt.isLive(activeAttempt)) return
        attempt.retire()
        activeAttempt = null
        enqueueClear(attempt)
        _state.value = DownloadUiState.Cancelled
        DownloadService.stop(appContext)
    }

    private fun persist(attempt: DownloadAttempt, session: DownloadSession) {
        persistOps.trySend(PersistOp.Save(attempt, session))
    }

    private fun enqueueClear(attempt: DownloadAttempt? = null) {
        persistOps.trySend(PersistOp.Clear(attempt))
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
