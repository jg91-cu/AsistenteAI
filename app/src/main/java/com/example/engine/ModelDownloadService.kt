package com.example.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.AsistenteAiApplication
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ModelDownloadService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL_ALL) {
            val app = application as? AsistenteAiApplication
            app?.container?.modelDownloadManager?.cancelAllDownloads()
            stopSelf()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        acquireLocks()
        val initialNotification = buildNotification(
            title = "AsistenteAI",
            content = "Preparando descarga de modelos...",
            progressPct = 0,
            indeterminate = true
        )
        startForegroundCompat(initialNotification)

        if (observerJob == null) {
            val app = application as? AsistenteAiApplication
            val downloadsFlow = app?.container?.modelDownloadManager?.downloads
            if (downloadsFlow != null) {
                observerJob = serviceScope.launch {
                    downloadsFlow.collect { map ->
                        val activeEntries = map.values.filter { !it.statusLabel.startsWith("Error:") }
                        if (activeEntries.isEmpty()) {
                            stopSelf()
                            return@collect
                        }
                        val active = activeEntries.firstOrNull { !it.isQueued && !it.isExtracting }
                            ?: activeEntries.firstOrNull { it.isExtracting }
                            ?: activeEntries.first()
                        val extractingCount = activeEntries.count { it.isExtracting && it.modelId != active.modelId }
                        val queuedCount = activeEntries.count { it.isQueued }
                        val pct = (active.progress * 100f).toInt().coerceIn(0, 100)
                        val title = if (active.modelName.isNotBlank()) {
                            active.modelName
                        } else {
                            "Descargando modelo"
                        }
                        val detail = buildString {
                            append(active.statusLabel)
                            if (extractingCount > 0) {
                                append(" • Extrayendo: ")
                                append(extractingCount)
                            }
                            if (queuedCount > 0) {
                                append(" • En cola: ")
                                append(queuedCount)
                            }
                        }
                        val nm = getSystemService(NotificationManager::class.java)
                        nm?.notify(
                            NOTIFICATION_ID,
                            buildNotification(
                                title = title,
                                content = detail,
                                progressPct = pct,
                                indeterminate = active.totalBytes <= 0L || active.isQueued
                            )
                        )
                    }
                }
            }
        }

        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        releaseLocks()
        stopSelf()
    }

    override fun onDestroy() {
        observerJob?.cancel()
        observerJob = null
        serviceScope.cancel()
        releaseLocks()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun acquireLocks() {
        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AsistenteAI:DownloadWakeLock")
                    .apply { acquire(6 * 60 * 60 * 1000L) }
            } else if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(6 * 60 * 60 * 1000L)
            }
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "AsistenteAI:DownloadWifiLock")
                    .apply { acquire() }
            } else if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wakeLock = null
        wifiLock = null
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Model Downloads",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Keeps AI model downloads running in background and when screen is off"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(
        title: String,
        content: String,
        progressPct: Int,
        indeterminate: Boolean
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this,
            201,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(this, ModelDownloadService::class.java).apply {
            action = ACTION_CANCEL_ALL
        }
        val pendingCancel = PendingIntent.getService(
            this,
            202,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progressPct, indeterminate)
            .setContentIntent(pendingOpen)
            .addAction(0, "Cancel", pendingCancel)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "model_download_channel"
        private const val NOTIFICATION_ID = 4402
        private const val ACTION_CANCEL_ALL = "com.example.engine.CANCEL_ALL_DOWNLOADS"

        fun start(context: Context) {
            runCatching {
                val intent = Intent(context, ModelDownloadService::class.java)
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, ModelDownloadService::class.java))
            }
        }
    }
}
