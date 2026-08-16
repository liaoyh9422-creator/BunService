package com.mcp.bunservice.core.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.mcp.bunservice.BunApp
import com.mcp.bunservice.MainActivity
import com.mcp.bunservice.R
import com.mcp.bunservice.core.config.AppSettings
import com.mcp.bunservice.core.server.NetworkUtil
import com.mcp.bunservice.core.server.ServerManager
import com.mcp.bunservice.core.tunnel.TunnelConfig
import com.mcp.bunservice.core.tunnel.TunnelManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class McpService : Service() {

    companion object {
        const val CHANNEL_ID = "mcp_service_channel"
        const val NOTIFICATION_ID = 1001
        const val EXTRA_PORT = "port"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_AUTH_ENABLED = "auth_enabled"
        const val EXTRA_MAX_REQUEST_KB = "max_request_kb"
        const val EXTRA_MAX_CONCURRENT = "max_concurrent"
        const val EXTRA_RATE_LIMIT = "rate_limit"
        const val EXTRA_DISABLED_TOOLS = "disabled_tools"
        const val EXTRA_RESULT_MAX_CHARS = "result_max_chars"
        const val EXTRA_REQUEST_TIMEOUT = "request_timeout"
        // Tunnel extras
        const val EXTRA_TUNNEL_ENABLED = "tunnel_enabled"
        const val EXTRA_TUNNEL_HOST = "tunnel_host"
        const val EXTRA_TUNNEL_PORT = "tunnel_port"
        const val EXTRA_TUNNEL_REMOTE_PORT = "tunnel_remote_port"
        const val EXTRA_TUNNEL_SECRET = "tunnel_secret"
        const val EXTRA_TUNNEL_TLS = "tunnel_tls"
        const val EXTRA_TUNNEL_AUTO_RECONNECT = "tunnel_auto_reconnect"
        const val EXTRA_TUNNEL_MAX_RECONNECT = "tunnel_max_reconnect"
        const val EXTRA_TUNNEL_RECONNECT_DELAY = "tunnel_reconnect_delay"
        const val EXTRA_TUNNEL_HEARTBEAT_TIMEOUT = "tunnel_heartbeat_timeout"

        /** 静态引用，供 AppViewModel 观察隧道状态和动态启停 */
        @Volatile
        var tunnelManager: TunnelManager? = null
            private set

        fun start(context: Context, settings: AppSettings) {
            val intent = Intent(context, McpService::class.java).apply {
                putExtra(EXTRA_PORT, settings.port)
                putExtra(EXTRA_TOKEN, settings.bearerToken)
                putExtra(EXTRA_AUTH_ENABLED, settings.authEnabled)
                putExtra(EXTRA_MAX_REQUEST_KB, settings.maxRequestKb)
                putExtra(EXTRA_MAX_CONCURRENT, settings.maxConcurrentTools)
                putExtra(EXTRA_RATE_LIMIT, settings.toolCallRateLimitPerMin)
                putExtra(EXTRA_DISABLED_TOOLS, settings.disabledTools)
                putExtra(EXTRA_RESULT_MAX_CHARS, settings.toolResultMaxChars)
                putExtra(EXTRA_REQUEST_TIMEOUT, settings.requestTimeoutMs)
                // Tunnel
                putExtra(EXTRA_TUNNEL_ENABLED, settings.tunnelEnabled)
                putExtra(EXTRA_TUNNEL_HOST, settings.tunnelServerHost)
                putExtra(EXTRA_TUNNEL_PORT, settings.tunnelServerPort)
                putExtra(EXTRA_TUNNEL_REMOTE_PORT, settings.tunnelRequestedRemotePort)
                putExtra(EXTRA_TUNNEL_SECRET, settings.tunnelSecret)
                putExtra(EXTRA_TUNNEL_TLS, settings.tunnelUseTls)
                putExtra(EXTRA_TUNNEL_AUTO_RECONNECT, settings.tunnelAutoReconnect)
                putExtra(EXTRA_TUNNEL_MAX_RECONNECT, settings.tunnelMaxReconnectAttempts)
                putExtra(EXTRA_TUNNEL_RECONNECT_DELAY, settings.tunnelReconnectDelayMs)
                putExtra(EXTRA_TUNNEL_HEARTBEAT_TIMEOUT, settings.tunnelHeartbeatTimeoutMs)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, McpService::class.java))
        }
    }

    private var serverManager: ServerManager? = null
    private var tunnelManager: TunnelManager? = null
    private val serviceScope = CoroutineScope(SupervisorJob())

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val settings = AppSettings(
            port = intent?.getIntExtra(EXTRA_PORT, 8080) ?: 8080,
            bearerToken = intent?.getStringExtra(EXTRA_TOKEN) ?: "",
            authEnabled = intent?.getBooleanExtra(EXTRA_AUTH_ENABLED, false) ?: false,
            maxConcurrentTools = intent?.getIntExtra(EXTRA_MAX_CONCURRENT, 1) ?: 1,
            toolCallRateLimitPerMin = intent?.getIntExtra(EXTRA_RATE_LIMIT, 0) ?: 0,
            disabledTools = intent?.getStringExtra(EXTRA_DISABLED_TOOLS) ?: "",
            maxRequestKb = intent?.getIntExtra(EXTRA_MAX_REQUEST_KB, 1024) ?: 1024,
            toolResultMaxChars = intent?.getIntExtra(EXTRA_RESULT_MAX_CHARS, 0) ?: 0,
            requestTimeoutMs = intent?.getIntExtra(EXTRA_REQUEST_TIMEOUT, 30000) ?: 30000,
            // Tunnel
            tunnelEnabled = intent?.getBooleanExtra(EXTRA_TUNNEL_ENABLED, false) ?: false,
            tunnelServerHost = intent?.getStringExtra(EXTRA_TUNNEL_HOST) ?: "bore.pub",
            tunnelServerPort = intent?.getIntExtra(EXTRA_TUNNEL_PORT, 7835) ?: 7835,
            tunnelRequestedRemotePort = intent?.getIntExtra(EXTRA_TUNNEL_REMOTE_PORT, 0) ?: 0,
            tunnelSecret = intent?.getStringExtra(EXTRA_TUNNEL_SECRET) ?: "",
            tunnelUseTls = intent?.getBooleanExtra(EXTRA_TUNNEL_TLS, false) ?: false,
            tunnelAutoReconnect = intent?.getBooleanExtra(EXTRA_TUNNEL_AUTO_RECONNECT, true) ?: true,
            tunnelMaxReconnectAttempts = intent?.getIntExtra(EXTRA_TUNNEL_MAX_RECONNECT, 10) ?: 10,
            tunnelReconnectDelayMs = intent?.getLongExtra(EXTRA_TUNNEL_RECONNECT_DELAY, 3000L) ?: 3000L,
            tunnelHeartbeatTimeoutMs = intent?.getLongExtra(EXTRA_TUNNEL_HEARTBEAT_TIMEOUT, 30_000L) ?: 30_000L,
        )

        startForeground(NOTIFICATION_ID, buildNotification(settings.port))

        if (serverManager != null) {
            // 服务已运行 — 检查是否需要动态启停隧道
            if (settings.tunnelEnabled && (tunnelManager == null || !tunnelManager!!.isRunning)) {
                startTunnel(settings)
            } else if (!settings.tunnelEnabled && tunnelManager != null) {
                tunnelManager?.stop()
                tunnelManager = null
                McpService.tunnelManager = null
            }
            return START_STICKY
        }

        runCatching {
            val toolRegistry = BunApp.instance.toolRegistry
            serverManager = ServerManager(toolRegistry)
            val url = serverManager?.start(settings).orEmpty()
            android.util.Log.i("McpService", "Server started: $url")

            // ── 隧道自动启动 ──
            if (settings.tunnelEnabled) {
                startTunnel(settings)
            }
        }.onFailure {
            android.util.Log.e("McpService", "Failed to start server", it)
            serverManager = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }

        return START_STICKY
    }

    override fun onDestroy() {
        try {
            tunnelManager?.stop()
            tunnelManager = null
            McpService.tunnelManager = null
        } catch (e: Throwable) {
            android.util.Log.e("McpService", "tunnel.stop() failed during destroy", e)
        }
        try {
            serverManager?.stop()
        } catch (e: Throwable) {
            android.util.Log.e("McpService", "server.stop() failed during destroy", e)
        }
        serverManager = null
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startTunnel(settings: AppSettings) {
        // 停止旧的隧道（如有）
        tunnelManager?.stop()
        tunnelManager = null
        McpService.tunnelManager = null

        val config = TunnelConfig(
            enabled = true,
            serverHost = settings.tunnelServerHost,
            serverPort = settings.tunnelServerPort,
            requestedRemotePort = settings.tunnelRequestedRemotePort,
            secret = settings.tunnelSecret,
            useTls = settings.tunnelUseTls,
            autoReconnect = settings.tunnelAutoReconnect,
            maxReconnectAttempts = settings.tunnelMaxReconnectAttempts,
            reconnectDelayMs = settings.tunnelReconnectDelayMs,
            heartbeatTimeoutMs = settings.tunnelHeartbeatTimeoutMs,
            localPort = settings.port,
        )
        tunnelManager = TunnelManager(serviceScope)
        tunnelManager?.start(config)
        McpService.tunnelManager = tunnelManager  // 暴露给 ViewModel
        android.util.Log.i("McpService", "Tunnel started for port ${settings.port}")
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.service_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.service_channel_desc)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(port: Int): Notification {
        val ip = NetworkUtil.getLocalIpAddress()
        val pendingIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText("http://127.0.0.1:$port/mcp")
            .setSubText(if (ip != "0.0.0.0") "局域网: $ip:$port" else null)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }
}