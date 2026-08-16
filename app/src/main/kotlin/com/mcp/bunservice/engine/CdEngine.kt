package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

class CdEngine : ToolEngine {

    override val tool = McpTool(
        name = "cd",
        description = "设置工作目录。设置后，所有工具的相对路径将基于此目录解析。支持 ~ 展开。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "目标目录路径，支持 ~ 展开。传空字符串重置为默认。")
                })
            })
            put("required", kotlinx.serialization.json.JsonArray(
                listOf(JsonPrimitive("path"))
            ))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val path = FileUtils.extractString(arguments?.get("path"))

        // 空路径 → 重置工作目录
        if (path.isEmpty()) {
            val old = FileUtils.workDir
            FileUtils.workDir = null
            return okResult(FileUtils.formatMixedOutput("已重置工作目录（之前: ${old ?: "无"}）", buildJsonObject {
                put("工作目录", "默认（~ 展开为 /sdcard）")
                put("之前", old ?: "无")
            }))
        }

        val expandedPath = FileUtils.expandPath(path)
        val file = File(expandedPath)

        if (!file.exists()) {
            return errorResult("目录不存在: $path")
        }
        if (!file.isDirectory) {
            return errorResult("不是目录: $path")
        }

        val old = FileUtils.workDir
        FileUtils.workDir = file.absolutePath

        return okResult(FileUtils.formatMixedOutput("工作目录已切换", buildJsonObject {
            put("当前目录", file.absolutePath)
            if (old != null) put("之前目录", old)
            put("绝对路径", file.absolutePath)
        }))
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}