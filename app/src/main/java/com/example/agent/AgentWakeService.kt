package com.example.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.AsistenteAiApplication
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AgentWakeService : Service() {

    private var overlayController: AgentOverlayController? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            val app = application as? AsistenteAiApplication
            app?.container?.let { c ->
                c.agentManager.dismissBackgroundOverlayAndContinueListening()
                CoroutineScope(Dispatchers.IO).launch {
                    c.settingsStore.update { it.copy(agentBackgroundEnabled = false) }
                }
            }
            stopSelf()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val app = application as? AsistenteAiApplication
        app?.container?.let { container ->
            if (overlayController == null) {
                overlayController = AgentOverlayController(this, container).also { it.start() }
            }
            container.agentManager.setBackgroundServiceRunning(true)
            container.agentManager.startWakeWordLoop()
        }

        return START_STICKY
    }

    override fun onDestroy() {
        overlayController?.release()
        overlayController = null
        val app = application as? AsistenteAiApplication
        app?.container?.agentManager?.setBackgroundServiceRunning(false)
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "AsistenteAI Voice Assistant",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Background wake-word listener for your voice assistant"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this,
            101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, AgentWakeService::class.java).apply {
            action = ACTION_STOP
        }
        val pendingStop = PendingIntent.getService(
            this,
            102,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("AsistenteAI Assistant Active")
            .setContentText("Listening in background for your assistant wake name")
            .setOngoing(true)
            .setContentIntent(pendingOpen)
            .addAction(0, "Stop", pendingStop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "agent_wake_channel"
        private const val NOTIFICATION_ID = 4401
        private const val ACTION_STOP = "com.example.agent.STOP_WAKE_SERVICE"

        fun start(context: Context) {
            val intent = Intent(context, AgentWakeService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, AgentWakeService::class.java))
            }
        }
    }
}
