package com.mcp.bunservice.dexmodule

import com.android.tools.smali.smali.Smali
import com.android.tools.smali.smali.SmaliOptions
import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.BunApp
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import kotlinx.serialization.json.*
import java.io.File

class SmaliAssembleEngine : ToolEngine {
    override val heavy = true
    override val tool = McpTool(
        name = "smali_assemble",
        description = "【smali→DEX 回编】用 smali 把 smali 源码目录回编成 dex 文件。配合 baksmali_decode 使用，形成 DEX↔smali 闭环。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject { put("type", "string"); put("description", "smali 源码目录路径") })
                put("dir", buildJsonObject { put("type", "string"); put("description", "path 的别名") })
                put("output", buildJsonObject { put("type", "string"); put("description", "输出 DEX 文件路径（可选，默认自动生成到 filesDir/smali-out/）") })
                put("apiLevel", buildJsonObject { put("type", "integer"); put("description", "smali api 级别（默认 0=自动检测）") })
            })
        }
    )
    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return errorResult("Missing arguments")
        val inputPath = a.get("path")?.jsonPrimitive?.content?.ifBlank { a.get("dir")?.jsonPrimitive?.content.orEmpty() }.orEmpty()
        if (inputPath.isBlank()) return errorResult("Missing required parameter: path")
        val input = File(inputPath)
        if (!input.isDirectory) return errorResult("Directory not found: $inputPath")
        return try {
            val output = a.get("output")?.jsonPrimitive?.content?.let { File(it) }
                ?: File(BunApp.instance.filesDir, "smali-out/${input.name}.dex")
            output.parentFile?.mkdirs()
            val opts = SmaliOptions().apply {
                outputDexFile = output.absolutePath
                val apiLevel = a.get("apiLevel")?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                if (apiLevel > 0) this.apiLevel = apiLevel
                jobs = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
            }
            val success = Smali.assemble(opts, listOf(input.absolutePath))
            val text = "回编完成！\n输入: ${input.absolutePath}\n输出: ${output.absolutePath}\n大小: ${output.length()} bytes\n成功: $success"
            McpToolResult(content = listOf(McpContent(type = "text", text = text)))
        } catch (e: Exception) {
            errorResult("smali assemble error: ${e.message}")
        }
    }
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}
