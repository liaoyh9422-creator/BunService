package com.mcp.bunservice.engine

import com.mcp.bunservice.core.PublicReachability
import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.core.service.McpService
import com.mcp.bunservice.core.tunnel.TunnelState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * system_control — 系统控制工具。
 *
 * 对齐 SOMCP ToolCatalog.systemControl，适配 Bore 隧道：
 *  action: status | tunnel_status | tunnel_stats | probe | apk_status | apk_probe | apk_ping
 *
 * status — 返回运行时信息 + nativeBackends + Bore 隧道状态 + APK 桥接占位
 * tunnel_status — 返回 Bore 隧道实时状态 (state/URL/port/uptime)
 * tunnel_stats — 返回 Bore 隧道统计 (bytes/connections/reconnects)
 * probe — 使用 PublicReachability 探测公网端点可达性
 * apk_* — 返回 NOT_AVAILABLE (ApkMcpBridge 不打包)
 */
class SystemControlEngine(
    private val dispatch: com.mcp.bunservice.unidbg.UnidbgDispatch? = null,
) : ToolEngine {

    override val tool = McpTool(
        name = "system_control",
        description = "系统控制（tunnel/status/probe/apk_mcp）",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("description", "status | tunnel_status | tunnel_stats | probe | apk_status | apk_probe | apk_ping")
                    put("enum", JsonArray(listOf(
                        JsonPrimitive("status"), JsonPrimitive("tunnel_status"), JsonPrimitive("tunnel_stats"),
                        JsonPrimitive("probe"),
                        JsonPrimitive("apk_status"), JsonPrimitive("apk_probe"), JsonPrimitive("apk_ping"),
                    )))
                })
                put("probe", buildJsonObject { put("type", "boolean"); put("description", "在 status 中执行公网可达性探测") })
                put("url", buildJsonObject { put("type", "string"); put("description", "探测的自定义 URL (probe action)") })
            })
            put("required", JsonArray(listOf(JsonPrimitive("action"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val action = FileUtils.extractString(arguments?.get("action"), "status")
        val probe = FileUtils.extractBool(arguments?.get("probe"), false)

        return when (action) {
            "status" -> status(probe)
            "tunnel_status" -> tunnelStatus()
            "tunnel_stats" -> tunnelStats()
            "probe" -> {
                val url = FileUtils.extractString(arguments?.get("url"))
                probeReachability(url)
            }
            "apk_status", "apk_probe", "apk_ping" ->
                notAvailable("apkBridge", action)
            else -> errorResult("未知 action: $action")
        }
    }

    // ── status ──

    private suspend fun status(doProbe: Boolean): McpToolResult {
        val runtime = runtimeInfo()
        val emuAvail = dispatch?.available() ?: false
        val nativeBackends = buildJsonObject {
            put("rizin", buildJsonObject { put("available", false); put("loadStatus", "not bundled") })
            put("lief", buildJsonObject { put("available", false); put("loadStatus", "not bundled") })
            put("emulation", buildJsonObject { put("available", emuAvail); put("enabled", emuAvail) })
        }

        // Bore tunnel status
        val tm = McpService.tunnelManager
        val tunnelJson = tunnelStateJson(tm)

        // Optional public reachability probe
        var probeResult: JsonObject? = null
        if (doProbe) {
            val tunnelState = tm?.state?.value
            if (tunnelState is TunnelState.Connected) {
                val probeJson = PublicReachability.probe(tunnelState.mcpUrl)
                probeResult = kotlinx.serialization.json.Json.parseToJsonElement(probeJson) as JsonObject
            }
        }

        val apkMcp = buildJsonObject {
            put("online", false)
            put("url", "")
            put("message", "ApkMcpBridge not bundled")
        }
        val result = buildJsonObject {
            put("ok", true)
            put("soMcp", buildJsonObject {
                put("running", true)
                put("host", "0.0.0.0")
            })
            put("runtime", runtime)
            put("nativeBackends", nativeBackends)
            put("apkMcp", apkMcp)
            put("tunnel", tunnelJson)
            if (probeResult != null) put("probeResult", probeResult)
            put("integration", buildJsonObject {
                put("online", tunnelJson["connected"]?.toString()?.toBoolean() ?: false)
                put("hint", if (tunnelJson["connected"]?.toString()?.toBoolean() == true)
                    "Bore tunnel is connected. Use system_control (action=probe) to verify public reachability."
                else
                    "Bore tunnel is not connected. Enable tunnel in settings to expose MCP publicly.")
            })
        }
        return okResult(result.toString())
    }

    // ── tunnel_status ──

    private fun tunnelStatus(): McpToolResult {
        val tm = McpService.tunnelManager
        val result = tunnelStateJson(tm)
        return okResult(buildJsonObject {
            put("ok", true)
            put("tunnel", result)
        }.toString())
    }

    // ── tunnel_stats ──

    private fun tunnelStats(): McpToolResult {
        val tm = McpService.tunnelManager
        val stats = tm?.stats?.value
        val result = buildJsonObject {
            put("ok", true)
            put("tunnel", buildJsonObject {
                put("running", tm?.isRunning == true)
                if (stats != null) {
                    put("bytesForwarded", stats.bytesForwarded)
                    put("activeConnections", stats.activeConnections)
                    put("totalConnections", stats.totalConnections)
                    put("reconnectCount", stats.reconnectCount)
                    put("uptimeMs", stats.uptimeMs)
                }
                put("logs", buildJsonArray {
                    tm?.logs?.value?.takeLast(20)?.forEach { add(JsonPrimitive(it)) }
                })
            })
        }
        return okResult(result.toString())
    }

    // ── probe ──

    private suspend fun probeReachability(customUrl: String): McpToolResult {
        val url = if (customUrl.isNotEmpty()) {
            customUrl
        } else {
            val tm = McpService.tunnelManager
            val state = tm?.state?.value
            if (state is TunnelState.Connected) state.mcpUrl
            else return errorResult("隧道未连接，无法探测。请先启动隧道，或提供 url 参数。")
        }

        val probeJson = PublicReachability.probe(url)
        val result = buildJsonObject {
            put("ok", true)
            put("url", url)
            put("probe", kotlinx.serialization.json.Json.parseToJsonElement(probeJson))
        }
        return okResult(result.toString())
    }

    // ── helpers ──

    private fun tunnelStateJson(tm: com.mcp.bunservice.core.tunnel.TunnelManager?): JsonObject {
        val state = tm?.state?.value
        return when (state) {
            is TunnelState.Idle -> buildJsonObject {
                put("state", "IDLE")
                put("connected", false)
                put("running", false)
                put("message", "隧道未启动")
            }
            is TunnelState.Connecting -> buildJsonObject {
                put("state", "CONNECTING")
                put("connected", false)
                put("running", true)
                put("attempt", state.attempt)
                put("message", "正在连接中继服务器...")
            }
            is TunnelState.Connected -> buildJsonObject {
                put("state", "CONNECTED")
                put("connected", true)
                put("running", true)
                put("publicUrl", state.publicUrl)
                put("mcpUrl", state.mcpUrl)
                put("assignedPort", state.assignedPort)
                put("connectedAt", state.connectedAt)
                put("uptimeMs", System.currentTimeMillis() - state.connectedAt)
            }
            is TunnelState.Reconnecting -> buildJsonObject {
                put("state", "RECONNECTING")
                put("connected", false)
                put("running", true)
                put("attempt", state.attempt)
                put("reason", state.reason)
                put("nextRetryInMs", state.nextRetryInMs)
            }
            is TunnelState.Error -> buildJsonObject {
                put("state", "ERROR")
                put("connected", false)
                put("running", false)
                put("message", state.message)
            }
            is TunnelState.Disconnected -> buildJsonObject {
                put("state", "DISCONNECTED")
                put("connected", false)
                put("running", false)
                put("message", "隧道已断开")
            }
            null -> buildJsonObject {
                put("state", "IDLE")
                put("connected", false)
                put("running", false)
                put("message", "隧道未启动")
            }
        }
    }

    private fun runtimeInfo(): JsonObject = buildJsonObject {
        put("packageName", "com.mcp.bunservice")
        put("versionName", "1.0.0")
        put("supportedAbis", JsonArray(android.os.Build.SUPPORTED_ABIS.toList().map { JsonPrimitive(it) }))
    }

    private fun notAvailable(module: String, action: String): McpToolResult {
        val result = buildJsonObject {
            put("ok", false)
            put("error", buildJsonObject {
                put("code", "NOT_AVAILABLE")
                put("message", "$module is not bundled in BunService. Action '$action' is not available.")
            })
        }
        return McpToolResult(listOf(McpContent("text", result.toString())), isError = true)
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}