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

class DownloadException(
    message: String,
    cause: Throwable? = null,
    val needsLogin: Boolean = false,
) : Exception(message, cause)

class DownloadCancelledException : Exception()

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

        val request = YoutubeDLRequest(url).apply {
            addOption("--dump-single-json")
            addOption("--no-playlist")
            addOption("--quiet")
            addOption("--no-warnings")
            addOption("--socket-timeout", 15)
            addOption("--retries", 2)
            if (cookieStore.hasCookies()) {
                addOption("--cookies", cookieStore.cookieFile.absolutePath)
            }
        }

        val response = try {
            YoutubeDL.getInstance().execute(
                request = request,
                processId = PROCESS_INFO,
                redirectErrorStream = false,
            )
        } catch (e: YoutubeDL.CanceledException) {
            throw DownloadCancelledException()
        } catch (e: InterruptedException) {
            throw DownloadCancelledException()
        } catch (e: Exception) {
            Log.e(TAG, "yt-dlp info failed: ${e.message}", e)
            throw failure(e.message)
        }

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

        val existingFiles = repository.listVideos().associateBy { it.file.canonicalPath }
        val template = File(downloadDir, "%(title).80s [%(id)s].%(ext)s").absolutePath
        val request = YoutubeDLRequest(url).apply {
            addOption("-o", template)
            addOption("-f", "bv*+ba/b")
            addOption("--merge-output-format", "mp4")
            addOption("--no-playlist")
            addOption("--no-mtime")
            addOption("--trim-filenames", "120")
            addOption("--newline")
            // Ask yt-dlp for the actual final path after merging/moving. Another
            // cloud download may finish concurrently, so directory order is unsafe.
            addOption("--print", "after_move:VDL_FILE:%(filepath)s")
            addOption("--no-simulate")
            addOption("--progress")
            if (cookieStore.hasCookies()) {
                addOption("--cookies", cookieStore.cookieFile.absolutePath)
                Log.i(TAG, "using imported cookies")
            }
        }

        val response = try {
            YoutubeDL.getInstance().execute(
                request = request,
                processId = PROCESS_DOWNLOAD,
                redirectErrorStream = false,
                callback = { progress, etaSeconds, _ ->
                    onProgress(progress, etaSeconds)
                },
            )
        } catch (e: YoutubeDL.CanceledException) {
            throw DownloadCancelledException()
        } catch (e: DownloadException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "yt-dlp download failed: ${e.message}", e)
            throw failure(e.message)
        }

        currentCoroutineContext().ensureActive()
        val completedFile = DownloadOutput.findFile(response.out, downloadDir)
            ?: throw DownloadException(appContext.getString(R.string.download_error_no_file))
        existingFiles[completedFile.canonicalPath]?.let { existing ->
            return@withContext DownloadOutcome(existing, alreadyExisted = true)
        }

        repository.saveMetadata(completedFile, info.toMetadata())
        val enriched = repository.listVideos()
            .firstOrNull { it.file.canonicalPath == completedFile.canonicalPath }
            ?: VideoItem.fromFile(completedFile)
        DownloadOutcome(enriched, alreadyExisted = false)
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

    private fun failure(raw: String?): DownloadException {
        val cleaned = raw.orEmpty()
            .replace(ANSI_PATTERN, "")
            .replace(Regex("^ERROR:\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank()) {
            return DownloadException(appContext.getString(R.string.download_error_generic))
        }

        val text = cleaned.lowercase(Locale.ROOT)
        val needsLogin = LOGIN_HINTS.any { it in text }
        val message = when {
            needsLogin -> appContext.getString(R.string.download_error_login_required)
            GEO_HINTS.any { it in text } ->
                appContext.getString(R.string.download_error_region)
            UNAVAILABLE_HINTS.any { it in text } ->
                appContext.getString(R.string.download_error_unavailable)
            "unsupported url" in text ->
                appContext.getString(R.string.download_error_unrecognized_link)
            RATE_LIMIT_HINTS.any { it in text } ->
                appContext.getString(R.string.download_error_rate_limited)
            NETWORK_HINTS.any { it in text } ->
                appContext.getString(R.string.download_error_network)
            "ffmpeg" in text && "not" in text ->
                appContext.getString(R.string.download_error_ffmpeg)
            else -> appContext.getString(R.string.download_error_detail, cleaned.take(240))
        }
        return DownloadException(message, needsLogin = needsLogin)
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
        private val ANSI_PATTERN = Regex("\u001B\\[[0-9;]*m")
        private val LOGIN_HINTS = listOf(
            "sign in", "log in", "login", "cookies", "not a bot", "confirm you",
            "authentication", "private account", "age-restricted",
        )
        private val GEO_HINTS = listOf(
            "not available in your country", "geo-restricted", "not available in your region",
        )
        private val UNAVAILABLE_HINTS = listOf(
            "private video", "video unavailable", "requested content is not available",
            "content is not available", "has been removed", "does not exist", "no video",
        )
        private val RATE_LIMIT_HINTS = listOf("429", "rate limit", "too many requests")
        private val NETWORK_HINTS = listOf(
            "timed out", "timeout", "network", "connection", "unable to download",
            "urlopen", "getaddrinfo",
        )
    }
}
