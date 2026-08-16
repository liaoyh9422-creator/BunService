package com.mcp.bunservice.core.tunnel

/**
 * Bore 隧道配置。
 * 与 AppSettings 中的隧道字段一一对应，但独立为数据类以便多 profile 扩展。
 */
data class TunnelConfig(
    val enabled: Boolean = false,
    val serverHost: String = "bore.pub",
    val serverPort: Int = 7835,
    val requestedRemotePort: Int = 0,
    val secret: String = "",
    val useTls: Boolean = false,
    val autoReconnect: Boolean = true,
    val reconnectDelayMs: Long = 3000,
    val maxReconnectAttempts: Int = 10,
    val connectTimeoutMs: Int = 5000,
    val heartbeatTimeoutMs: Long = 30_000,
    val localPort: Int = 0,
)

/**
 * 隧道运行状态
 */
sealed class TunnelState {
    data object Idle : TunnelState()
    data class Connecting(val attempt: Int = 1) : TunnelState()
    data class Connected(
        val publicUrl: String,
        val mcpUrl: String,
        val assignedPort: Int,
        val connectedAt: Long = System.currentTimeMillis(),
    ) : TunnelState()
    data class Reconnecting(
        val attempt: Int,
        val reason: String,
        val nextRetryInMs: Long,
    ) : TunnelState()
    data class Error(val message: String) : TunnelState()
    data object Disconnected : TunnelState()
}

/**
 * 隧道统计 (补全精细度: 原版无统计)
 */
data class TunnelStats(
    val bytesForwarded: Long = 0,
    val activeConnections: Int = 0,
    val totalConnections: Long = 0,
    val reconnectCount: Int = 0,
    val uptimeMs: Long = 0,
)
