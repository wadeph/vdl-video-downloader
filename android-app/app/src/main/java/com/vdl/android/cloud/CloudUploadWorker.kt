package com.vdl.android.cloud

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.firebase.storage.StorageMetadata
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.UploadTask
import com.vdl.android.MainActivity
import com.vdl.android.R
import com.vdl.android.auth.AuthRepository
import com.vdl.android.data.VideoItem
import com.vdl.android.data.VideoMetadata
import com.vdl.android.data.VideoMetadataStore
import com.vdl.android.data.VideoRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

/**
 * 后台上传 worker：
 * 1. 计算文件 SHA-256 → 调用 beginUpload 预约配额并取得目标路径；
 * 2. Firebase Storage 断点续传上传（SDK 内部使用 resumable upload）；
 * 3. 生成并上传缩略图（尽力而为）；
 * 4. finalizeUpload 由后端校验大小/哈希，确认后才标记 available。
 *
 * 失败时本机文件始终保留；网络错误返回 retry，永久错误返回 failure 供界面显示“上传失败 · 重试”。
 */
class CloudUploadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    private val repository = VideoRepository(appContext)
    private val metadataStore = VideoMetadataStore(appContext)
    private val api = CloudApi(appContext)
    private val auth = AuthRepository.get(appContext)

    @Volatile
    private var activeUpload: UploadTask? = null

    private var lastPercent = -1
    private var lastUpdateAt = 0L
    private val progressChannel = Channel<Int>(Channel.CONFLATED)

    override suspend fun doWork(): Result {
        val uid = inputData.getString(CloudUploadScheduler.KEY_UID).orEmpty()
        val localPath = inputData.getString(CloudUploadScheduler.KEY_LOCAL_PATH).orEmpty()
        if (uid.isBlank() || localPath.isBlank()) {
            return failure(R.string.cloud_error_invalid)
        }

        val user = auth.currentUser()
        if (user == null || user.uid != uid) {
            return failure(R.string.cloud_error_signed_out)
        }
        if (!api.isConfigured) {
            return failure(R.string.cloud_error_not_configured)
        }

        val file = File(localPath)
        if (!isSafeLocalFile(file)) {
            return failure(R.string.cloud_error_invalid)
        }

        return try {
            coroutineScope {
                val title = inputData.getString(CloudUploadScheduler.KEY_TITLE).orEmpty()
                val progressJob = launch {
                    for (percent in progressChannel) {
                        setProgress(progress(file, percent))
                        updateNotification(percent, title)
                    }
                }
                try {
                    upload(file, uid)
                } finally {
                    progressChannel.close()
                    progressJob.cancel()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: CloudException) {
            when (error.error) {
                CloudError.OFFLINE, CloudError.SERVER -> Result.retry()
                else -> failure(error.error)
            }
        } catch (error: StorageException) {
            if (error.isRecoverableException) {
                Result.retry()
            } else {
                when (error.errorCode) {
                    StorageException.ERROR_NOT_AUTHORIZED,
                    StorageException.ERROR_NOT_AUTHENTICATED,
                    -> failure(CloudError.PERMISSION_DENIED)
                    StorageException.ERROR_QUOTA_EXCEEDED -> failure(CloudError.QUOTA_EXCEEDED)
                    else -> failure(CloudError.STORAGE)
                }
            }
        } catch (error: IOException) {
            Result.retry()
        } catch (error: Throwable) {
            failure(CloudError.UNKNOWN)
        }
    }

    private suspend fun upload(file: File, uid: String): Result {
        val metadata = metadataStore.readAll()[file.name]
            ?: VideoMetadata(title = VideoItem.titleFromFileName(file.name))
        val title = metadata.title.ifBlank { VideoItem.titleFromFileName(file.name) }
        val sha256 = withContext(Dispatchers.IO) { sha256(file) }
        requireUser(uid)
        val videoId = sha256.take(32)
        val contentType = contentTypeOf(file.name)
        val sizeBytes = file.length()
        if (sizeBytes <= 0L) {
            return failure(R.string.cloud_error_invalid)
        }

        setProgress(
            workDataOf(
                CloudUploadScheduler.KEY_LOCAL_PATH to file.absolutePath,
                CloudUploadScheduler.KEY_PROGRESS to 0,
            ),
        )
        requireUser(uid)
        val begin = api.beginUpload(
            CloudUploadRequest(
                videoId = videoId,
                sha256 = sha256,
                fileName = file.name,
                title = title,
                creator = metadata.creator,
                platform = metadata.platform,
                durationSeconds = metadata.durationSeconds,
                likeCount = metadata.likeCount,
                webpageUrl = metadata.webpageUrl,
                sourceId = metadata.remoteId,
                sizeBytes = sizeBytes,
                contentType = contentType,
                downloadedAt = file.lastModified(),
            ),
            expectedUid = uid,
        )
        requireUser(uid)
        repository.updateCloudId(file, videoId)

        if (begin.alreadyAvailable) {
            setProgress(progress(file, 100))
            return Result.success(workDataOf(CloudUploadScheduler.KEY_PROGRESS to 100))
        }

        setForegroundSafely(createForegroundInfo(0, title))

        val storagePath = begin.uploadPath
        if (storagePath.isBlank()) {
            return failure(R.string.cloud_error_invalid)
        }
        val videoRef = api.storageReference(storagePath)
        requireUser(uid)
        val storageMetadata = StorageMetadata.Builder()
            .setContentType(contentType)
            .setCustomMetadata("sha256", sha256)
            .setCustomMetadata("videoId", videoId)
            .setCustomMetadata("uid", uid)
            .build()

        val task = videoRef.putFile(Uri.fromFile(file), storageMetadata)
        activeUpload = task
        task.addOnProgressListener { snapshot ->
            if (snapshot.totalByteCount <= 0L) return@addOnProgressListener
            val percent = ((snapshot.bytesTransferred * 100L) / snapshot.totalByteCount)
                .toInt()
                .coerceIn(0, 99)
            val now = System.currentTimeMillis()
            if (percent >= lastPercent + 3 || now - lastUpdateAt >= 700L) {
                lastPercent = percent
                lastUpdateAt = now
                progressChannel.trySend(percent)
            }
        }
        val snapshot = try {
            task.await()
        } catch (cancelled: CancellationException) {
            task.cancel()
            throw cancelled
        } finally {
            activeUpload = null
        }
        if (snapshot.bytesTransferred != file.length()) {
            throw CloudException(CloudError.HASH_MISMATCH)
        }

        uploadThumbnailBestEffort(file, videoId, begin.thumbnailPath, uid)

        requireUser(uid)
        val completed = api.finalizeUpload(videoId, uid)
        if (!completed) {
            throw CloudException(CloudError.INVALID_DATA)
        }
        setProgress(progress(file, 100))
        return Result.success(workDataOf(CloudUploadScheduler.KEY_PROGRESS to 100))
    }

    private suspend fun uploadThumbnailBestEffort(
        file: File,
        videoId: String,
        thumbnailPath: String?,
        uid: String,
    ) {
        if (thumbnailPath.isNullOrBlank()) return
        requireUser(uid)
        val thumbnail = withContext(Dispatchers.IO) { createThumbnail(file, videoId) } ?: return
        requireUser(uid)
        try {
            val ref = api.storageReference(thumbnailPath)
            val task = ref.putFile(
                Uri.fromFile(thumbnail),
                StorageMetadata.Builder()
                    .setContentType("image/jpeg")
                    .setCustomMetadata("videoId", videoId)
                    .setCustomMetadata("uid", uid)
                    .build(),
            )
            try {
                task.await()
            } catch (cancelled: CancellationException) {
                task.cancel()
                throw cancelled
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            // 缩略图上传失败不影响视频入库。
        }
    }

    private fun progress(file: File, percent: Int): Data = workDataOf(
        CloudUploadScheduler.KEY_LOCAL_PATH to file.absolutePath,
        CloudUploadScheduler.KEY_PROGRESS to percent,
    )

    private fun failure(error: CloudError): Result {
        val message = CloudTexts.error(applicationContext, error)
        return Result.failure(workDataOf(CloudUploadScheduler.KEY_ERROR to message))
    }

    private fun failure(stringRes: Int): Result =
        Result.failure(
            workDataOf(
                CloudUploadScheduler.KEY_ERROR to applicationContext.getString(stringRes),
            ),
        )

    private fun isSafeLocalFile(file: File): Boolean {
        if (!file.isFile) return false
        val directory = runCatching { repository.downloadDirectory.canonicalFile }.getOrNull()
            ?: return false
        val target = runCatching { file.canonicalFile }.getOrNull() ?: return false
        return target.parentFile == directory
    }

    private suspend fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun requireUser(uid: String) {
        if (auth.currentUser()?.uid != uid) throw CloudException(CloudError.UNAUTHENTICATED)
    }

    private fun contentTypeOf(fileName: String): String {
        val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (extension) {
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "m4v" -> "video/x-m4v"
            "avi" -> "video/x-msvideo"
            "flv" -> "video/x-flv"
            "ts" -> "video/mp2t"
            else -> "video/mp4"
        }
    }

    private fun createThumbnail(file: File, videoId: String): File? {
        val directory = File(applicationContext.cacheDir, "cloud_thumbnails")
        if (!directory.exists() && !directory.mkdirs()) return null
        val target = File(directory, "$videoId.jpg")
        if (target.isFile && target.length() > 0) return target

        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val frame = retriever.getFrameAtTime(
                1_000_000L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            ) ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null
            val width = frame.width
            val height = frame.height
            val maxWidth = 720
            val bitmap = if (width > maxWidth && width > 0 && height > 0) {
                val scaledHeight = (height.toFloat() * maxWidth / width).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(frame, maxWidth, scaledHeight, true)
                    .also { if (it !== frame) frame.recycle() }
            } else {
                frame
            }
            FileOutputStream(target).use { output ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 80, output)
            }
            if (bitmap !== frame) bitmap.recycle() else frame.recycle()
            target
        } catch (_: Throwable) {
            target.delete()
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun createForegroundInfo(percent: Int, title: String): ForegroundInfo {
        ensureChannel()
        val notification = buildNotification(percent, title)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(percent: Int, title: String) =
        NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(applicationContext.getString(R.string.cloud_notification_title))
            .setContentText(title)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, percent, false)
            .setContentIntent(
                PendingIntent.getActivity(
                    applicationContext,
                    0,
                    Intent(applicationContext, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()

    private fun updateNotification(percent: Int, title: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        try {
            NotificationManagerCompat.from(applicationContext)
                .notify(NOTIFICATION_ID, buildNotification(percent, title))
        } catch (_: SecurityException) {
            // The user can revoke notification permission while an upload runs.
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = applicationContext
            .getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    applicationContext.getString(R.string.cloud_notification_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
    }

    private suspend fun setForegroundSafely(info: ForegroundInfo) {
        try {
            setForeground(info)
        } catch (_: Throwable) {
            // 通知权限被拒绝等情况下仍继续后台上传。
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val title = inputData.getString(CloudUploadScheduler.KEY_TITLE).orEmpty()
        return createForegroundInfo(0, title)
    }

    private companion object {
        const val CHANNEL_ID = "vdl_cloud_uploads"
        const val NOTIFICATION_ID = 4102
    }
}
