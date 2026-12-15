package com.shellbox.mcp.service

import com.shellbox.mcp.TokenStore

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.shellbox.mcp.AppLog
import com.shellbox.mcp.MainActivity
import com.shellbox.mcp.server.McpServer
import io.ktor.server.engine.EmbeddedServer
import java.util.UUID

class McpService : Service() {

    private val runId: String = UUID.randomUUID().toString().take(8)
    private var engine: EmbeddedServer<*, *>? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createChannel()
        startForeground(NOTIF_ID, buildNotification())
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ShellMCP:server").apply {
            setReferenceCounted(false)
            acquire()
        }
        AppLog.i(TAG, "MCP service #$runId starting")
        try {
            engine = McpServer.start(PORT, TokenStore.token(this))
            AppLog.i(TAG, "MCP #$runId listening on 127.0.0.1:$PORT/mcp")
        } catch (e: Exception) {
            AppLog.e(TAG, "MCP #$runId failed to start: ${e.message}")
        }
    }

    override fun onDestroy() {
        isRunning = false
        AppLog.i(TAG, "MCP #$runId stopped, releasing engine")
        engine?.stop(1_000, 2_000)
        engine = null
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "ShellMCP", NotificationManager.IMPORTANCE_LOW)
            channel.setSound(null, null)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val pending = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("ShellMCP")
            .setContentText("MCP server on 127.0.0.1:$PORT/mcp")
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "ShellMCP"
        private const val CHANNEL_ID = "shellmcp_server"
        private const val NOTIF_ID = 1
        const val PORT = 5556

        @Volatile
        var isRunning: Boolean = false
    }
}
