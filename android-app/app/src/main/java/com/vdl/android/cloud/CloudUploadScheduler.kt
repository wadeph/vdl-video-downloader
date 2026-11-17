package com.vdl.android.cloud

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 使用 Android WorkManager 在后台排队上传。
 *
 * - 每个本机文件一个唯一任务；网络恢复后继续，失败按指数退避重试。
 * - 任务名包含账号 uid 与文件路径，切换账号/退出登录时可整体取消。
 * - 上传目标路径由后端预约决定，重复请求落到同一个对象，天然去重。
 */
object CloudUploadScheduler {

    const val TAG = "vdl-cloud-upload"
    const val PATH_TAG_PREFIX = "vdl-path:"
    private const val UID_TAG_PREFIX = "vdl-user:"
    private const val CREATED_TAG_PREFIX = "vdl-created:"
    const val KEY_UID = "uid"
    const val KEY_LOCAL_PATH = "local_path"
    const val KEY_DISPLAY_NAME = "display_name"
    const val KEY_DOWNLOADED_AT = "downloaded_at"
    const val KEY_TITLE = "title"
    const val KEY_PROGRESS = "progress"
    const val KEY_ERROR = "error"

    fun enqueue(
        context: Context,
        uid: String,
        localKey: String,
        title: String,
        displayName: String,
        downloadedAt: Long,
        replace: Boolean = false,
    ) {
        if (uid.isBlank() || localKey.isBlank()) return
        val input = workDataOf(
            KEY_UID to uid,
            KEY_LOCAL_PATH to localKey,
            KEY_TITLE to title,
            KEY_DISPLAY_NAME to displayName,
            KEY_DOWNLOADED_AT to downloadedAt,
        )
        val request = OneTimeWorkRequestBuilder<CloudUploadWorker>()
            .setInputData(input)
            // 不使用 CONNECTED 约束：部分网络（含国内网络/仅局域网）会被系统标记为
            // 未验证（VALIDATED=false），导致任务永远不执行。Worker 自行在失败时重试。
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                    .build(),
            )
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                30,
                TimeUnit.SECONDS,
            )
            .addTag(TAG)
            .addTag(pathTag(localKey))
            .addTag(userTag(uid))
            .addTag("$CREATED_TAG_PREFIX${System.currentTimeMillis()}")
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            uniqueName(uid, localKey),
            if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request,
        )
    }

    fun cancelAll(context: Context) {
        val workManager = WorkManager.getInstance(context)
        workManager.cancelAllWorkByTag(TAG)
        // 清除上一个账号已完成/失败的任务历史，避免切换账号后状态串到新账号。
        workManager.pruneWork()
    }

    fun cancelForUser(context: Context, uid: String) {
        WorkManager.getInstance(context).cancelAllWorkByTag(userTag(uid))
    }

    fun uniqueName(uid: String, localKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$uid\u0000$localKey".toByteArray())
        val suffix = digest.joinToString("") { "%02x".format(it) }.take(20)
        return "vdl-cloud-upload-$suffix"
    }

    fun pathTag(localKey: String): String = "$PATH_TAG_PREFIX$localKey"

    private fun userTag(uid: String): String = "$UID_TAG_PREFIX$uid"

    /** 将 WorkManager 的任务状态转换成视频库需要的上传状态。 */
    fun toProgress(workInfos: List<WorkInfo>, uid: String?): Map<String, UploadProgress> {
        if (uid.isNullOrBlank()) return emptyMap()
        val byPath = LinkedHashMap<String, UploadProgress>()
        workInfos.filter { userTag(uid) in it.tags }
            .sortedWith(compareBy<WorkInfo> { info ->
                info.tags.firstOrNull { it.startsWith(CREATED_TAG_PREFIX) }
                    ?.removePrefix(CREATED_TAG_PREFIX)?.toLongOrNull() ?: 0L
            }.thenBy { it.id })
            .forEach { info ->
                val path = info.progress.getString(KEY_LOCAL_PATH)
                    ?: info.tags.firstOrNull { it.startsWith(PATH_TAG_PREFIX) }
                        ?.removePrefix(PATH_TAG_PREFIX)
                    ?: return@forEach
                val state = when (info.state) {
                    WorkInfo.State.ENQUEUED,
                    WorkInfo.State.BLOCKED,
                    -> UploadWorkState.QUEUED
                    WorkInfo.State.RUNNING -> UploadWorkState.UPLOADING
                    WorkInfo.State.SUCCEEDED -> UploadWorkState.SUCCEEDED
                    WorkInfo.State.FAILED -> UploadWorkState.FAILED
                    WorkInfo.State.CANCELLED -> UploadWorkState.CANCELLED
                }
                byPath[path] = UploadProgress(
                    localPath = path,
                    state = state,
                    progress = info.progress.getInt(KEY_PROGRESS, 0),
                    error = info.outputData.getString(KEY_ERROR).orEmpty(),
                )
            }
        return byPath
    }

    fun progressData(localKey: String, progress: Int): Data = workDataOf(
        KEY_LOCAL_PATH to localKey,
        KEY_PROGRESS to progress.coerceIn(0, 100),
    )
}
