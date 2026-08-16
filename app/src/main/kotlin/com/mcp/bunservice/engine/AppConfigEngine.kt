package com.mcp.bunservice.engine

import com.mcp.bunservice.core.config.AppSettings
import com.mcp.bunservice.core.config.SettingsManager
import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.SecureRandom

/**
 * AppConfigEngine — app_config 工具。
 *
 * 对齐 SOMCP ToolCatalog.appConfig：
 *  action: get | set | schema | reset_token
 *
 * 需要注入 AppSettings（由 McpServer.currentSettings 提供）。
 * snapshot/schema/applyPatch 委托给 SettingsManager。
 */
class AppConfigEngine(
    private val settingsManager: SettingsManager? = null,
) : ToolEngine {

    override val tool = McpTool(
        name = "app_config",
        description = "读写应用全部配置（服务/引擎/安全/治理）",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("description", "get (默认) | set | schema | reset_token")
                    put("enum", JsonArray(listOf(
                        JsonPrimitive("get"), JsonPrimitive("set"), JsonPrimitive("schema"), JsonPrimitive("reset_token"),
                    )))
                })
                put("maskSecrets", buildJsonObject { put("type", "boolean"); put("description", "Mask tokens in get output (default true)") })
                put("allowSecrets", buildJsonObject { put("type", "boolean"); put("description", "Allow writing secret fields on set (default true)") })
                put("config", buildJsonObject { put("type", "string"); put("description", "JSON object string for set (service/engine or flat keys)") })
                put("port", buildJsonObject { put("type", "integer"); put("description", "Flat set helper") })
                put("authEnabled", buildJsonObject { put("type", "boolean"); put("description", "Flat set helper") })
                put("bearerToken", buildJsonObject { put("type", "string"); put("description", "Flat set helper") })
                put("maxConcurrentTools", buildJsonObject { put("type", "integer"); put("description", "Flat set helper") })
                put("toolCallRateLimitPerMin", buildJsonObject { put("type", "integer"); put("description", "Flat set helper") })
                put("disabledTools", buildJsonObject { put("type", "string"); put("description", "Flat set helper") })
                put("maxRequestKb", buildJsonObject { put("type", "integer"); put("description", "Flat set helper") })
                put("toolResultMaxChars", buildJsonObject { put("type", "integer"); put("description", "Flat set helper") })
                put("requestTimeoutMs", buildJsonObject { put("type", "integer"); put("description", "Flat set helper") })
            })
            put("required", JsonArray(listOf(JsonPrimitive("action"))))
        }
    )

    /**
     * Execute with injected settings. Called from McpServer which has access to currentSettings.
     */
    suspend fun executeWithSettings(arguments: JsonObject?, settings: AppSettings): McpToolResult {
        val action = FileUtils.extractString(arguments?.get("action"), "get")

        return when (action) {
            "get" -> {
                val maskSecrets = FileUtils.extractBool(arguments?.get("maskSecrets"), true)
                val snap = if (settingsManager != null) settingsManager.snapshot(settings, maskSecrets)
                           else snapshotLocal(settings, maskSecrets)
                okResult(snap.toString())
            }
            "set" -> {
                if (settingsManager != null) {
                    val configStr = FileUtils.extractString(arguments?.get("config"))
                    val allowSecrets = FileUtils.extractBool(arguments?.get("allowSecrets"), true)
                    val patch = if (configStr.isNotEmpty()) {
                        try { kotlinx.serialization.json.Json.parseToJsonElement(configStr) as JsonObject }
                        catch (e: Exception) { return errorResult("config 必须是 JSON 对象: ${e.message}") }
                    } else {
                        // Use the arguments directly as flat keys
                        arguments ?: JsonObject(emptyMap())
                    }
                    val result = settingsManager.applyPatch(patch, allowSecrets)
                    okResult(result.toString())
                } else {
                    okResult(buildJsonObject {
                        put("ok", true)
                        put("message", "Settings persistence not available. Config changes require app UI.")
                        put("current", snapshotLocal(settings, maskSecrets = true))
                    }.toString())
                }
            }
            "schema" -> {
                val result = if (settingsManager != null) settingsManager.schema() else schemaLocal()
                okResult(result.toString())
            }
            "reset_token" -> {
                val newToken = generateToken()
                okResult(buildJsonObject {
                    put("ok", true)
                    put("bearerToken", newToken)
                    put("authEnabled", settings.authEnabled)
                    put("hint", "Token generated. Update the bearer token in app settings to apply.")
                }.toString())
            }
            else -> errorResult("未知 action: $action")
        }
    }

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        // Fallback without settings — should not be called directly
        return errorResult("app_config requires settings injection. Use tools/call via MCP server.")
    }

    private fun snapshotLocal(settings: AppSettings, maskSecrets: Boolean): JsonObject {
        fun mask(value: String): String {
            if (!maskSecrets || value.isBlank()) return value
            if (value.length <= 8) return "****"
            return value.take(4) + "…" + value.takeLast(4)
        }
        return buildJsonObject {
            put("service", buildJsonObject {
                put("port", settings.port)
                put("bearerToken", mask(settings.bearerToken))
                put("authEnabled", settings.authEnabled)
            })
            put("engine", buildJsonObject {
                put("maxConcurrentTools", settings.maxConcurrentTools)
                put("toolCallRateLimitPerMin", settings.toolCallRateLimitPerMin)
                put("disabledTools", settings.disabledTools)
                put("maxRequestKb", settings.maxRequestKb)
                put("toolResultMaxChars", settings.toolResultMaxChars)
                put("requestTimeoutMs", settings.requestTimeoutMs)
            })
            put("appearance", buildJsonObject {
                put("darkMode", settings.darkMode)
                put("accentColorIndex", settings.accentColorIndex)
            })
        }
    }

    private fun schemaLocal(): JsonObject = buildJsonObject {
        put("service", buildJsonObject {
            put("port", "integer (1024-65535, default 8080)")
            put("bearerToken", "string (masked on get)")
            put("authEnabled", "boolean (default false, fail-closed)")
        })
        put("engine", buildJsonObject {
            put("maxConcurrentTools", "integer (1-16, default 1)")
            put("toolCallRateLimitPerMin", "integer (0-60000, default 0 = disabled)")
            put("disabledTools", "string (comma-separated tool names)")
            put("maxRequestKb", "integer (64-16384, default 1024)")
            put("toolResultMaxChars", "integer (0-1000000, default 0 = no truncation)")
            put("requestTimeoutMs", "integer (5000-300000, default 30000)")
        })
        put("notes", "Use app_config action=get|set|schema|reset_token. Secret fields are masked on get.")
    }

    private fun generateToken(): String {
        val bytes = ByteArray(18)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}