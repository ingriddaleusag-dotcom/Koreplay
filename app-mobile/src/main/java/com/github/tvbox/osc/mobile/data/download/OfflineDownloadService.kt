package com.github.tvbox.osc.mobile.data.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.github.tvbox.osc.mobile.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal class OfflineDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notifications by lazy { getSystemService(NotificationManager::class.java)!! }
    private var worker: Job? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "离线下载", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (worker?.isActive == true) return START_NOT_STICKY
        try {
            startForeground(ID, notification(null))
        } catch (_: Exception) {
            OfflineDownloads.stopQueue("无法启动前台下载服务")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        worker = scope.launch {
            val updates = launch {
                OfflineDownloads.items.collect { items ->
                    val active = items?.firstOrNull {
                        it.status == DownloadStatus.RESOLVING || it.status == DownloadStatus.DOWNLOADING
                    }
                    if (active != null) notifications.notify(ID, notification(active))
                }
            }
            try {
                OfflineDownloads.drain()
            } finally {
                updates.cancel()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(lastStartId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (worker?.isActive == true) OfflineDownloads.stopQueue("下载服务已停止，请重试")
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(item: DownloadItem?): Notification {
        val fraction = item?.progress?.fraction
        val intent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(item?.label ?: "离线下载")
            .setContentText(item?.status?.label ?: "正在准备下载")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(intent)
            .setProgress(100, ((fraction ?: 0f) * 100).toInt(), fraction == null)
            .build()
    }

    private companion object {
        const val CHANNEL = "offline_video"
        const val ID = 7105
    }
}
