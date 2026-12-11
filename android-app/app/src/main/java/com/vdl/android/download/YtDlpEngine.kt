package com.vdl.android.download

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.vdl.android.data.CookieStore
import com.vdl.android.data.VideoItem
import com.vdl.android.data.VideoMetadata
import com.vdl.android.data.VideoRepository
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.YoutubeDLResponse
import com.vdl.android.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal class DownloadException(
    message: String,
    cause: Throwable? = null,
    val kind: FailureKind = FailureKind.OTHER,
) : Exception(message, cause)

class DownloadCancelledException : Exception()

/**
 * X（Twitter）同时提供直链 MP4 与 HLS 分片；HLS 需要逐片下载再合并，
 * 在移动网络下容易超时。X 优先选带音轨的直链 MP4，其他平台仍优先最佳画质。
 */
internal fun formatSelector(platform: String): String =
    if (platform.equals("X", ignoreCase = true)) "b[ext=mp4]/b/bv*+ba" else "bv*+ba/b"

/** 下载前获取的视频信息，用于下载中展示与视频库归档。 */
data class VideoInfo(
    val id: String,
    val title: String,
    val creator: String,
    val platform: String,
    val durationSeconds: Long,
    val likeCount: Long = 0L,
    val webpageUrl: String,
    val thumbnailUrl: String?,
) {
    fun toMetadata(): VideoMetadata = VideoMetadata(
        title = title,
        creator = creator,
        platform = platform,
        durationSeconds = durationSeconds,
        likeCount = likeCount,
        webpageUrl = webpageUrl,
        thumbnailUrl = thumbnailUrl.orEmpty(),
        remoteId = id,
    )
}

data class DownloadOutcome(
    val video: VideoItem,
    val alreadyExisted: Boolean,
)

/**
 * yt-dlp 的进程内封装：负责初始化、信息获取、下载选项、进度回调与结果定位。
 * 所有阻塞操作都在 Dispatchers.IO 上执行。
 */
class YtDlpEngine(
    context: Context,
    private val repository: VideoRepository,
    private val cookieStore: CookieStore,
) {

    private val appContext = context.applicationContext
    private val initMutex = Mutex()

    @Volatile
    private var initialized = false

    suspend fun fetchInfo(url: String): VideoInfo = withContext(Dispatchers.IO) {
        ensureInitialized()
        currentCoroutineContext().ensureActive()

        val response = executeWithFallback(url, PROCESS_INFO, ::infoRequest)

        val json = try {
            JSONObject(response.out)
        } catch (e: Exception) {
            Log.e(TAG, "cannot parse video info: ${e.message}", e)
            throw DownloadException(appContext.getString(R.string.download_error_parse_info), e)
        }
        buildInfo(json, url)
    }

    suspend fun download(
        url: String,
        info: VideoInfo,
        onProgress: (progress: Float, etaSeconds: Long) -> Unit,
    ): DownloadOutcome = withContext(Dispatchers.IO) {
        ensureInitialized()
        currentCoroutineContext().ensureActive()

        val downloadDir = repository.downloadDirectory
        if (!downloadDir.exists() && !downloadDir.mkdirs()) {
            throw DownloadException(appContext.getString(R.string.download_error_storage))
        }

        val existingPaths = repository.listVideos()
            .mapNotNull { it.file?.canonicalPath }
            .toSet()
        val template = File(downloadDir, "%(title).80s [%(id)s].%(ext)s").absolutePath

        val response = executeWithFallback(url, PROCESS_DOWNLOAD, { target, plan ->
            downloadRequest(target, plan, template, info.platform)
        }) { progress, etaSeconds, _ ->
            onProgress(progress, etaSeconds)
        }

        currentCoroutineContext().ensureActive()
        val completedFile = DownloadOutput.findFile(response.out, downloadDir)
            ?: throw DownloadException(appContext.getString(R.string.download_error_no_file))
        if (completedFile.canonicalPath in existingPaths) {
            repository.listVideos()
                .firstOrNull { it.file?.canonicalPath == completedFile.canonicalPath }
                ?.let { existing ->
                    return@withContext DownloadOutcome(existing, alreadyExisted = true)
                }
        }

        // 发布到系统媒体库（Android 10+），文件管理器/相册可直接看到。
        val published = repository.publishDownloaded(completedFile, info.toMetadata())
        DownloadOutcome(published, alreadyExisted = false)
    }

    fun cancel() {
        runCatching { YoutubeDL.getInstance().destroyProcessById(PROCESS_DOWNLOAD) }
        runCatching { YoutubeDL.getInstance().destroyProcessById(PROCESS_INFO) }
    }

    private fun buildInfo(json: JSONObject, url: String): VideoInfo {
        val creator = listOf(
            json.optString("uploader"),
            json.optString("channel"),
            json.optString("creator"),
            json.optString("uploader_id").removePrefix("@"),
        ).firstOrNull { it.isNotBlank() }?.trim().orEmpty()

        val rawTitle = json.optString("title").trim()
        val title = VideoItem.creatorFromGenericTitle(rawTitle)
            .let { generic -> if (generic.isNotBlank()) creator.ifBlank { generic } else rawTitle }
            .ifBlank { creator }

        return VideoInfo(
            id = json.optString("id"),
            title = title,
            creator = creator,
            platform = platformName(
                json.optString("extractor_key"),
                json.optString("extractor"),
            ),
            durationSeconds = json.optDouble("duration", 0.0).toLong().coerceAtLeast(0),
            likeCount = json.optLong("like_count", 0L).coerceAtLeast(0L),
            webpageUrl = json.optString("webpage_url")
                .takeIf { it.startsWith("http") } ?: url,
            thumbnailUrl = json.optString("thumbnail").takeIf { it.startsWith("http") },
        )
    }

    private fun platformName(extractorKey: String?, extractor: String?): String {
        val key = (extractorKey.orEmpty().ifBlank { extractor.orEmpty() }).lowercase(Locale.ROOT)
        return when {
            "youtube" in key -> "YouTube"
            "instagram" in key -> "Instagram"
            "twitter" in key || key == "x" -> "X"
            else -> extractorKey.orEmpty().ifBlank { extractor.orEmpty() }.trim()
        }
    }

    private suspend fun ensureInitialized() {
        if (initialized) return
        initMutex.withLock {
            if (initialized) return@withLock
            try {
                refreshBundledYtDlpIfNeeded()
                YoutubeDL.getInstance().init(appContext)
                FFmpeg.getInstance().init(appContext)
                initialized = true
                Log.i(
                    TAG,
                    "components initialized, yt-dlp=${YoutubeDL.getInstance().version(appContext) ?: "bundled"}",
                )
                maybeUpdateYtDlp()
            } catch (e: Exception) {
                Log.e(TAG, "component initialization failed", e)
                throw DownloadException(
                    appContext.getString(
                        R.string.download_error_init,
                        e.message ?: appContext.getString(R.string.download_error_unknown),
                    ),
                    e,
                )
            }
        }
    }

    /**
     * youtubedl-android 只在目标文件不存在时才从 res/raw 复制内置 yt-dlp，
     * 因此升级 APK 后需要删除旧副本，内置的新版本才会生效。
     */
    private fun refreshBundledYtDlpIfNeeded() {
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_BUNDLED_YTDLP, null) == BUNDLED_YTDLP_VERSION) return
        val binary = File(
            File(appContext.noBackupFilesDir, "youtubedl-android"),
            "yt-dlp",
        ).resolve(BUNDLED_YTDLP_BIN)
        runCatching { binary.delete() }
        prefs.edit { putString(KEY_BUNDLED_YTDLP, BUNDLED_YTDLP_VERSION) }
    }

    /**
     * 尽力而为地更新 yt-dlp：平台改版后旧提取器会失效。
     * 每 7 天检查一次，失败或超时则 1 天后再试，并继续使用内置版本。
     */
    private fun maybeUpdateYtDlp() {
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now < prefs.getLong(KEY_NEXT_UPDATE_CHECK, 0L)) return

        val executor = Executors.newSingleThreadExecutor()
        val future = executor.submit<Boolean> {
            try {
                val status = YoutubeDL.getInstance().updateYoutubeDL(
                    appContext,
                    YoutubeDL.UpdateChannel.STABLE,
                )
                Log.i(TAG, "yt-dlp update: $status")
                true
            } catch (e: Throwable) {
                Log.w(TAG, "yt-dlp update failed", e)
                false
            }
        }

        val success = try {
            future.get(UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            Log.w(TAG, "yt-dlp update timed out")
            future.cancel(true)
            false
        } catch (e: Exception) {
            Log.w(TAG, "yt-dlp update interrupted", e)
            false
        } finally {
            executor.shutdownNow()
        }

        val nextCheck = now + if (success) UPDATE_INTERVAL_MS else RETRY_INTERVAL_MS
        prefs.edit().putLong(KEY_NEXT_UPDATE_CHECK, nextCheck).apply()
    }

    private fun infoRequest(url: String, plan: RequestPlan): YoutubeDLRequest =
        YoutubeDLRequest(url).apply {
            addOption("--dump-single-json")
            addOption("--no-playlist")
            addOption("--quiet")
            addOption("--no-warnings")
            addOption("--socket-timeout", 15)
            addOption("--retries", 2)
            applyNetworkPlan(this, plan)
        }

    private fun downloadRequest(
        url: String,
        plan: RequestPlan,
        template: String,
        platform: String,
    ): YoutubeDLRequest = YoutubeDLRequest(url).apply {
        addOption("-o", template)
        addOption("-f", formatSelector(platform))
        addOption("--merge-output-format", "mp4")
        addOption("--no-playlist")
        addOption("--no-mtime")
        addOption("--trim-filenames", "120")
        addOption("--newline")
        addOption("--socket-timeout", 15)
        addOption("--retries", 3)
        addOption("--fragment-retries", 5)
        // Ask yt-dlp for the actual final path after merging/moving. Another
        // cloud download may finish concurrently, so directory order is unsafe.
        addOption("--print", "after_move:VDL_FILE:%(filepath)s")
        addOption("--no-simulate")
        addOption("--progress")
        applyNetworkPlan(this, plan)
    }

    private fun applyNetworkPlan(request: YoutubeDLRequest, plan: RequestPlan) {
        if (plan.useCookies && cookieStore.hasCookies()) {
            request.addOption("--cookies", cookieStore.cookieFile.absolutePath)
        }
        if (plan.forceIpv4) {
            request.addOption("--force-ipv4")
        }
    }

    /**
     * 执行 yt-dlp，并按 [DownloadFailureClassifier] 的策略在失败后换一种请求方式重试：
     * 失效 Cookie 导致 401/403 时退回匿名请求；网络类失败时再强制 IPv4。
     */
    private suspend fun executeWithFallback(
        url: String,
        processId: String,
        build: (String, RequestPlan) -> YoutubeDLRequest,
        onProgress: ((Float, Long, String) -> Unit)? = null,
    ): YoutubeDLResponse {
        var plan = RequestPlan(useCookies = cookieStore.hasCookies(), forceIpv4 = false)
        var lastError: String? = null
        var attempts = 0

        while (attempts < MAX_ATTEMPTS) {
            currentCoroutineContext().ensureActive()
            attempts += 1
            try {
                val request = build(url, plan)
                return if (onProgress == null) {
                    YoutubeDL.getInstance().execute(request, processId, false)
                } else {
                    YoutubeDL.getInstance().execute(request, processId, false, onProgress)
                }
            } catch (e: YoutubeDL.CanceledException) {
                throw DownloadCancelledException()
            } catch (e: InterruptedException) {
                throw DownloadCancelledException()
            } catch (e: Exception) {
                lastError = e.message
                Log.e(TAG, "yt-dlp $processId attempt $attempts failed: ${e.message}", e)
            }

            val next = DownloadFailureClassifier.nextPlan(plan, lastError) ?: break
            Log.i(TAG, "retrying $processId: cookies=${next.useCookies}, ipv4=${next.forceIpv4}")
            plan = next
        }
        throw failure(lastError)
    }

    private fun failure(raw: String?): DownloadException {
        val cleaned = DownloadFailureClassifier.message(raw)
        if (cleaned.isBlank()) {
            return DownloadException(appContext.getString(R.string.download_error_generic))
        }
        val kind = DownloadFailureClassifier.classify(cleaned)
        val message = when (kind) {
            FailureKind.LOGIN -> appContext.getString(R.string.download_error_login_required)
            FailureKind.AUDIENCE ->
                appContext.getString(R.string.download_error_audience_restricted)
            FailureKind.REGION -> appContext.getString(R.string.download_error_region)
            FailureKind.UNAVAILABLE -> appContext.getString(R.string.download_error_unavailable)
            FailureKind.UNSUPPORTED ->
                appContext.getString(R.string.download_error_unrecognized_link)
            FailureKind.RATE_LIMIT -> appContext.getString(R.string.download_error_rate_limited)
            FailureKind.FFMPEG -> appContext.getString(R.string.download_error_ffmpeg)
            FailureKind.NETWORK -> appContext.getString(R.string.download_error_network)
            FailureKind.OTHER ->
                appContext.getString(R.string.download_error_detail, cleaned.take(240))
        }
        return DownloadException(message, kind = kind)
    }

    companion object {
        private const val TAG = "VDL"
        private const val PROCESS_DOWNLOAD = "vdl-download"
        private const val PROCESS_INFO = "vdl-info"
        private const val PREFS = "vdl_prefs"
        private const val KEY_NEXT_UPDATE_CHECK = "next_ytdlp_update_check"
        private const val KEY_BUNDLED_YTDLP = "bundled_ytdlp_version"
        private const val BUNDLED_YTDLP_VERSION = "2026.10.26"
        private const val BUNDLED_YTDLP_BIN = "yt-dlp"
        private const val UPDATE_TIMEOUT_SECONDS = 30L
        private const val UPDATE_INTERVAL_MS = 7L * 24 * 60 * 60 * 1000
        private const val RETRY_INTERVAL_MS = 24L * 60 * 60 * 1000
        private const val MAX_ATTEMPTS = 3
    }
}
