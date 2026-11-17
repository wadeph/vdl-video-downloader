package com.vdl.android.cloud

import android.content.Context
import com.vdl.android.auth.AuthRepository
import com.vdl.android.auth.AuthUser
import com.vdl.android.data.VideoItem
import com.vdl.android.data.VideoMetadata
import com.vdl.android.data.VideoRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 云端视频库的应用级仓库：监听账号切换、同步云端列表、维护离线缓存、
 * 调度后台上传，并执行播放/下载/删除等需要后端鉴权的操作。
 *
 * 退出登录或切换账号时会立即清空内存列表与该账号的缓存，取消上传任务，
 * 但不删除本机视频文件，也不会把上一个账号的云端库展示给新账号。
 */
class CloudRepository private constructor(
    private val context: Context,
    private val auth: AuthRepository,
) {

    private val api = CloudApi(context)
    private val cache = CloudLibraryCache(context)
    private val localRepository = VideoRepository(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionLock = Any()
    private var session: Session? = null

    // A new object is created even when the same user signs out and back in.
    // In-flight results from the previous login must never repopulate its cache.
    private class Session(val uid: String, val refreshMutex: Mutex = Mutex())

    private val _account = MutableStateFlow<AuthUser?>(null)
    val account: StateFlow<AuthUser?> = _account.asStateFlow()

    private val _library = MutableStateFlow<CloudLibrary?>(null)
    val library: StateFlow<CloudLibrary?> = _library.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _offline = MutableStateFlow(false)
    val offline: StateFlow<Boolean> = _offline.asStateFlow()

    private val _error = MutableStateFlow<CloudError?>(null)
    val error: StateFlow<CloudError?> = _error.asStateFlow()

    private val _sessionExpired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val sessionExpired: SharedFlow<Unit> = _sessionExpired.asSharedFlow()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    val isCloudConfigured: Boolean get() = api.isConfigured

    init {
        scope.launch {
            auth.observeAuthState().collect(::onAuthChanged)
        }
    }

    private fun onAuthChanged(user: AuthUser?) {
        val changed = synchronized(sessionLock) {
            // A queued logout must invalidate the old session even if the user
            // already signed in again. Always publish the actual current user.
            val active = auth.currentUser()
            val superseded = active?.uid != user?.uid
            val previous = session
            if (!superseded && previous?.uid == active?.uid) {
                _account.value = active
                return
            }
            session = active?.let { Session(it.uid) }
            // Clear old data before exposing the new account to observers.
            _library.value = null
            _offline.value = false
            _error.value = null
            _loading.value = false
            previous?.let {
                cache.clear(it.uid)
                CloudUploadScheduler.cancelForUser(context, it.uid)
            }
            _account.value = active
            if (active != null) {
                _library.value = cache.load(active.uid)
                _offline.value = _library.value != null
            }
            active != null
        }
        // Auth-state collection must never wait for the network: otherwise logout
        // cannot clear private data while a library request is in flight.
        if (changed) scope.launch { refresh() }
    }

    suspend fun refresh() {
        val current = currentSession() ?: return
        current.refreshMutex.withLock {
            if (!isCurrent(current)) return
            if (!api.isConfigured) {
                updateIfCurrent(current) {
                    _error.value = CloudError.NOT_CONFIGURED
                    _loading.value = false
                }
                return
            }
            updateIfCurrent(current) { _loading.value = true }
            try {
                val library = api.getLibrary(current.uid)
                updateIfCurrent(current) {
                    _library.value = library
                    _offline.value = false
                    _error.value = null
                    cache.save(current.uid, library)
                }
            } catch (error: CloudException) {
                if (error.error == CloudError.UNAUTHENTICATED) {
                    handleSessionError(error, current)
                } else {
                    updateIfCurrent(current) {
                        _error.value = error.error
                        _offline.value = _library.value != null
                    }
                }
            } finally {
                updateIfCurrent(current) { _loading.value = false }
            }
        }
    }

    /** 排队后台上传；返回 false 表示未登录、云服务未配置或文件无效。 */
    fun enqueueBackup(
        video: VideoItem,
        replace: Boolean = false,
        expectedUid: String? = null,
    ): Boolean {
        val current = currentSession() ?: return false
        if (expectedUid != null && current.uid != expectedUid) return false
        if (!api.isConfigured || !video.hasSource) return false
        CloudUploadScheduler.enqueue(
            context = context,
            uid = current.uid,
            localKey = video.storageKey,
            title = video.title,
            displayName = video.name,
            downloadedAt = video.timestamp,
            replace = replace,
        )
        return true
    }

    fun cancelUploads() {
        CloudUploadScheduler.cancelAll(context)
    }

    suspend fun getMediaUrl(videoId: String): CloudMediaUrl {
        val current = requireSession()
        return try {
            api.getMediaUrl(videoId, current.uid).also { requireCurrent(current) }
        } catch (error: CloudException) {
            handleSessionError(error, current)
            throw error
        }
    }

    suspend fun deleteCloudVideo(videoId: String): Boolean {
        val current = requireSession()
        return try {
            val deleted = api.deleteVideo(videoId, current.uid)
            requireCurrent(current)
            refresh()
            deleted
        } catch (error: CloudException) {
            handleSessionError(error, current)
            throw error
        }
    }

    /**
     * 删除账号前清理云端文件与元数据。云服务未配置时视为没有云端数据。
     * 失败会抛给调用方，避免账号已删除但云端文件残留。
     */
    suspend fun deleteAccountCloudData(): Int {
        if (!api.isConfigured) return 0
        val current = requireSession()
        val deleted = try {
            api.deleteAccountCloudData(current.uid)
        } catch (error: CloudException) {
            handleSessionError(error, current)
            throw error
        }
        requireCurrent(current)
        updateIfCurrent(current) {
            _library.value = null
            _offline.value = false
            cache.clear(current.uid)
        }
        return deleted
    }

    /** 获取短期播放 URL 并把云端文件下载到应用专属目录。 */
    suspend fun downloadToLocal(
        cloud: CloudVideo,
        onProgress: (Int) -> Unit = {},
    ): VideoItem = withContext(Dispatchers.IO) {
        if (!api.isConfigured) throw CloudException(CloudError.NOT_CONFIGURED)
        val current = requireSession()
        val media = api.getMediaUrl(cloud.id, current.uid)
        requireCurrent(current)
        val directory = localRepository.downloadDirectory
        if (!directory.exists() && !directory.mkdirs()) {
            throw CloudException(CloudError.STORAGE)
        }
        // Concurrent downloads must not share or delete another transfer's part file.
        val part = File.createTempFile(".cloud-", ".part", directory)

        val request = Request.Builder().url(media.url).get().build()
        val transferContext = currentCoroutineContext()
        try {
            httpClient.newCall(request).consumeCancellable { response ->
                if (!response.isSuccessful) {
                    throw CloudException(CloudError.OFFLINE)
                }
                val body = response.body ?: throw CloudException(CloudError.OFFLINE)
                val digest = MessageDigest.getInstance("SHA-256")
                val total = media.sizeBytes.coerceAtLeast(body.contentLength())
                body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var written = 0L
                        while (true) {
                            transferContext.ensureActive()
                            requireCurrent(current)
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            written += read
                            if (total > 0L) {
                                onProgress(((written * 100L) / total).toInt().coerceIn(0, 100))
                            }
                        }
                        if (written <= 0L) throw CloudException(CloudError.OFFLINE)
                    }
                }
                val sha = digest.digest().joinToString("") { "%02x".format(it) }
                if (cloud.sha256.isNotBlank() && sha != cloud.sha256) {
                    throw CloudException(CloudError.HASH_MISMATCH)
                }
            }
            val downloadedAt = cloud.downloadedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
            val targetFile = synchronized(sessionLock) {
                requireCurrent(current)
                val target = LocalCopyNaming.uniqueTarget(
                    directory,
                    LocalCopyNaming.safeFileName(cloud),
                )
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = false)
                    part.delete()
                }
                target.setLastModified(downloadedAt)
                target
            }
            val item = localRepository.publishDownloaded(
                targetFile,
                VideoMetadata(
                    title = cloud.title,
                    creator = cloud.creator,
                    platform = cloud.platform,
                    durationSeconds = cloud.durationSeconds,
                    likeCount = cloud.likeCount,
                    webpageUrl = cloud.webpageUrl,
                    thumbnailUrl = cloud.thumbnailUrl.orEmpty(),
                    remoteId = cloud.sourceId,
                    cloudId = cloud.id,
                ),
                dateMillis = downloadedAt,
            )
            synchronized(sessionLock) { requireCurrent(current) }
            item
        } catch (error: Exception) {
            part.delete()
            throw error
        }
    }

    private fun handleSessionError(error: CloudException, current: Session) {
        if (error.error == CloudError.UNAUTHENTICATED) {
            updateIfCurrent(current) {
                _sessionExpired.tryEmit(Unit)
                auth.signOut()
                _library.value = null
                cache.clear(current.uid)
            }
        }
    }

    private fun currentSession(): Session? = synchronized(sessionLock) {
        session?.takeIf { auth.currentUser()?.uid == it.uid }
    }

    private fun requireSession(): Session =
        currentSession() ?: throw CloudException(CloudError.UNAUTHENTICATED)

    private fun isCurrent(current: Session): Boolean = synchronized(sessionLock) {
        session === current && auth.currentUser()?.uid == current.uid
    }

    private fun requireCurrent(current: Session) {
        if (!isCurrent(current)) throw CloudException(CloudError.UNAUTHENTICATED)
    }

    private inline fun updateIfCurrent(current: Session, update: () -> Unit) {
        synchronized(sessionLock) {
            if (session === current && auth.currentUser()?.uid == current.uid) update()
        }
    }

    companion object {
        @Volatile
        private var instance: CloudRepository? = null

        fun get(context: Context): CloudRepository =
            instance ?: synchronized(this) {
                instance ?: CloudRepository(
                    context.applicationContext,
                    AuthRepository.get(context.applicationContext),
                ).also { instance = it }
            }
    }
}

/**
 * Names a cloud download's local copy. Unique targets keep simultaneous
 * transfers from overwriting an existing file or each other.
 */
internal object LocalCopyNaming {

    private val allowedExtensions = setOf("mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "ts")

    fun safeFileName(cloud: CloudVideo): String {
        val raw = cloud.fileName.ifBlank {
            if (cloud.title.isNotBlank()) "${cloud.title}.mp4" else "video-${cloud.id}.mp4"
        }
        val cleaned = raw
            .substringAfterLast('/')
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(150)
        val extension = cleaned.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val name = if (extension in allowedExtensions) cleaned else "$cleaned.mp4"
        return name.ifBlank { "video-${cloud.id}.mp4" }
    }

    fun uniqueTarget(directory: File, fileName: String): File {
        val first = File(directory, fileName)
        if (!first.exists()) return first
        val base = fileName.substringBeforeLast('.', fileName)
        val extension = fileName.substringAfterLast('.', "")
        var index = 2
        while (true) {
            val suffix = " ($index)"
            val candidate = File(
                directory,
                if (extension.isBlank()) "$base$suffix" else "$base$suffix.$extension",
            )
            if (!candidate.exists()) return candidate
            index += 1
        }
    }
}
