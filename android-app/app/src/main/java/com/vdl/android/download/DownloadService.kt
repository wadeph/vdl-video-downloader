package com.vdl.android.download

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.vdl.android.MainActivity
import com.vdl.android.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 下载期间的前台服务。yt-dlp 是应用进程内的子进程；没有前台服务时，
 * 应用切到后台后进程可能被系统回收，下载随之被取消。
 *
 * 服务本身不执行下载，只负责通知栏与进程优先级；[DownloadController]
 * 仍是唯一的状态源。用户也可以通过通知里的“取消”停止下载。
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var foregroundStarted = false
    private var lastPercent = -1
    private var lastUpdateAt = 0L

    override fun onCreate() {
        super.onCreate()
        ensureChannel()

        val controller = DownloadController.get(this)
        if (controller.running.value) {
            enterForeground(controller.state.value)
        }

        // 串行队列仍在推进时保持前台；队列清空后才结束服务。
        scope.launch {
            controller.running.collect { running ->
                if (!running) {
                    stopSelfSafely()
                    return@collect
                }
                enterForeground(controller.state.value)
                updateNotification(controller.state.value)
            }
        }
        scope.launch {
            controller.state.collect { state ->
                if (!controller.running.value) return@collect
                enterForeground(state)
                updateNotification(state)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            DownloadController.get(this).cancel()
            return START_NOT_STICKY
        }
        enterForeground(DownloadController.get(this).state.value)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        stopForegroundSafely()
        super.onDestroy()
    }

    private fun enterForeground(state: DownloadUiState) {
        val notification = buildNotification(state)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundStarted = true
        } catch (error: Throwable) {
            // 个别系统会因通知权限/前台服务限制拒绝；下载本身仍应继续。
            Log.w(TAG, "could not enter download foreground", error)
            stopSelf()
        }
    }

    private fun updateNotification(state: DownloadUiState) {
        if (state is DownloadUiState.Downloading) {
            val percent = state.progress.toInt().coerceIn(0, 100)
            val now = SystemClock.elapsedRealtime()
            if (percent == lastPercent && now - lastUpdateAt < 1_000L) return
            lastPercent = percent
            lastUpdateAt = now
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            NotificationManagerCompat.from(this)
                .notify(NOTIFICATION_ID, buildNotification(state))
        } catch (_: SecurityException) {
            // 用户可能在下载途中撤销了通知权限。
        }
    }

    private fun buildNotification(state: DownloadUiState): Notification {
        val detail = when (state) {
            is DownloadUiState.Downloading ->
                state.title.ifBlank { getString(R.string.app_name) }

            else -> getString(R.string.download_notification_preparing)
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(getString(R.string.download_notification_title))
            .setContentText(detail)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openAppIntent())
            .addAction(0, getString(R.string.cancel), cancelIntent())
        if (state is DownloadUiState.Downloading) {
            builder.setProgress(100, state.progress.toInt().coerceIn(0, 100), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun cancelIntent(): PendingIntent = PendingIntent.getService(
        this,
        1,
        Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun ensureChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.download_notification_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
    }

    private fun stopSelfSafely() {
        stopForegroundSafely()
        stopSelf()
    }

    private fun stopForegroundSafely() {
        if (!foregroundStarted) return
        foregroundStarted = false
        runCatching {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    companion object {
        private const val TAG = "VDL"
        private const val CHANNEL_ID = "vdl_downloads"
        private const val NOTIFICATION_ID = 4101
        private const val ACTION_CANCEL = "com.vdl.android.download.CANCEL"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, DownloadService::class.java),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DownloadService::class.java))
        }
    }
}
