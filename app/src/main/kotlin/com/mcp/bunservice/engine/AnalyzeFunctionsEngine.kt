package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * analyze_functions — 列出 ELF 动态符号表中的所有函数（地址/大小/导入导出）。
 */
class AnalyzeFunctionsEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "analyze_functions",
        description = "列出自动分析发现的所有函数（含地址/大小/导入导出标记）。支持分页。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（可选）") })
                put("limit", buildJsonObject { put("type", "integer"); put("description", "最大返回数量，默认 200") })
                put("cursor", buildJsonObject { put("type", "string"); put("description", "分页游标") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        val limit = FileUtils.extractInt(arguments?.get("limit"), 200)

        return try {
            val elf = ElfParser(ws.file)
            val funcs = elf.listFunctions().take(limit)

            if (funcs.isEmpty()) return okResult("(无函数符号)")

            val lines = funcs.map { f ->
                val tag = when { f.isExported -> "EXP" ; f.isImported -> "IMP" ; else -> "LOC" }
                "  %-4s 0x%-12x %-8d %s".format(tag, f.addr, f.size, f.name)
            }
            val exportedCount = funcs.count { it.isExported }
            val importedCount = funcs.count { it.isImported }

            okResult(buildString {
                appendLine("函数列表 (${funcs.size}/${elf.listFunctions().size}): 导出 $exportedCount  导入 $importedCount")
                appendLine("──────────────────────────────")
                appendLine(lines.joinToString("\n"))
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("函数列表失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}