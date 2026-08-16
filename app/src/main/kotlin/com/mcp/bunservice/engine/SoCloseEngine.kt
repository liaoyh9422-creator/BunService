package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * so_close — 关闭工作区。
 *
 * action=close  关闭指定 workspaceId
 * action=list   列出当前所有打开的工作区
 */
class SoCloseEngine : ToolEngine {

    override val tool = McpTool(
        name = "so_close",
        description = "关闭工作区。action=close（默认）关闭指定 workspaceId；action=list 列出当前所有打开的工作区。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("description", "close（默认）| list")
                })
                put("workspaceId", buildJsonObject {
                    put("type", "string")
                    put("description", "要关闭的工作区 ID（action=close）")
                })
            })
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val action = FileUtils.extractString(arguments?.get("action"), "close")

        return when (action) {
            "list" -> {
                val workspaces = WorkspaceManager.list()
                if (workspaces.isEmpty()) {
                    return okResult(FileUtils.formatMixedOutput("(无打开的工作区)", buildJsonObject {
                        put("数量", 0)
                    }))
                }

                val lines = workspaces.mapIndexed { idx, ws ->
                    "${"%3d".format(idx + 1)}. ${ws.id}  ${ws.file.name}  (${FileUtils.formatSize(ws.size)})"
                }
                val content = "当前 ${workspaces.size} 个工作区:\n" + lines.joinToString("\n")

                okResult(FileUtils.formatMixedOutput(content, buildJsonObject {
                    put("数量", workspaces.size)
                }))
            }

            else -> {
                val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
                if (wsId.isEmpty()) {
                    return errorResult("缺少 workspaceId 参数")
                }

                if (WorkspaceManager.close(wsId)) {
                    okResult(FileUtils.formatMixedOutput("✓ 工作区 $wsId 已关闭", buildJsonObject {
                        put("workspaceId", wsId)
                        put("已关闭", true)
                    }))
                } else {
                    errorResult("工作区不存在或已关闭: $wsId")
                }
            }
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}