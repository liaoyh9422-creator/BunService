package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

class RevertBackupEngine : ToolEngine {

    override val tool = McpTool(
        name = "revert_to_backup",
        description = "从 .bak 备份文件恢复原文件。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "文件路径，支持 ~ 展开")
                })
                put("truncate_limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "输出截断长度上限，默认 10240")
                })
            })
            put("required", kotlinx.serialization.json.JsonArray(
                listOf(kotlinx.serialization.json.JsonPrimitive("path"))
            ))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val path = FileUtils.extractString(arguments?.get("path"))
        if (path.isEmpty()) return errorResult("path 不能为空")

        val truncateLimit = FileUtils.extractInt(arguments?.get("truncate_limit"), FileUtils.TRUNCATE_LIMIT)
        val expandedPath = FileUtils.expandPath(path)
        val backupPath = expandedPath + ".bak"

        if (!File(backupPath).exists()) {
            return errorResult("没有找到备份文件 $backupPath")
        }

        return try {
            FileUtils.copyFile(backupPath, expandedPath)
            val backupContent = FileUtils.readFileContent(backupPath)
            val (preview, _, origLen) = FileUtils.truncateText(backupContent, truncateLimit)

            okResult(FileUtils.formatMixedOutput("已恢复备份", buildJsonObject {
                put("路径", path)
                put("备份路径", backupPath)
                put("内容长度", origLen)
                put("保留备份", true)
                put("消息", "备份文件已保留，可再次恢复同一版本")
            }))
        } catch (e: Exception) {
            errorResult("恢复失败: ${e.message}")
        }
    }

    private fun intArg(args: JsonObject?, key: String, default: Int): Int {
        val el = args?.get(key) ?: return default
        return el.toString().trim('"').toIntOrNull() ?: default
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}