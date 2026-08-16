package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.edit.EditSessionManager
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * session_open — 打开编辑会话（基于当前工作区 SO 的副本）。
 */
class SessionOpenEngine : ToolEngine {

    override val tool = McpTool(
        name = "session_open",
        description = "打开编辑会话：创建工作区 SO 的可变副本用于补丁。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")
        WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")

        return try {
            val session = EditSessionManager.open(wsId)
            okResult(FileUtils.formatMixedOutput(buildString {
                appendLine("✓ 编辑会话已创建")
                appendLine("  会话 ID: ${session.id}")
                appendLine("  工作区: ${session.workspaceId}")
                appendLine("  副本: ${session.file.name}")
                appendLine("  创建时间: ${FileUtils.formatTime(session.createdAt)}")
            }.trimEnd(), buildJsonObject {
                put("editSessionId", session.id)
                put("workspaceId", session.workspaceId)
                put("copyFile", session.file.name)
                put("createdAt", session.createdAt)
            }))
        } catch (e: Exception) {
            errorResult("创建编辑会话失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}