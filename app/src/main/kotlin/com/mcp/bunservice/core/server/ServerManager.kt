package com.mcp.bunservice.core.server

import com.mcp.bunservice.core.config.AppSettings
import com.mcp.bunservice.tools.ToolRegistry
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket

object NetworkUtil {
    fun getLocalIpAddress(): String {
        return try {
            NetworkInterface.getNetworkInterfaces()
                .toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull()?.hostAddress ?: "0.0.0.0"
        } catch (e: Exception) {
            "0.0.0.0"
        }
    }

    fun isPortAvailable(port: Int): Boolean {
        return runCatching {
            ServerSocket(port).use { socket ->
                socket.reuseAddress = true
                true
            }
        }.getOrDefault(false)
    }
}

class ServerManager(
    private val toolRegistry: ToolRegistry,
) {
    private var mcpServer: McpServer? = null

    val isRunning: Boolean get() = mcpServer != null

    fun start(settings: AppSettings): String {
        if (mcpServer != null) return "Server already running"
        if (!NetworkUtil.isPortAvailable(settings.port)) {
            return "Port ${settings.port} is already in use"
        }
        mcpServer = McpServer(
            port = settings.port,
            bearerToken = settings.bearerToken,
            authEnabled = settings.authEnabled,
            maxRequestKb = settings.maxRequestKb,
            toolRegistry = toolRegistry,
        ).also { server ->
            server.currentSettings = settings
            toolRegistry.reconfigureHeavyPermits(settings.maxConcurrentTools)
        }
        mcpServer?.start()
        return "http://127.0.0.1:${settings.port}/mcp"
    }

    fun updateSettings(settings: AppSettings) {
        mcpServer?.currentSettings = settings
        toolRegistry.reconfigureHeavyPermits(settings.maxConcurrentTools)
    }

    fun stop() {
        mcpServer?.stop()
        mcpServer = null
    }
}