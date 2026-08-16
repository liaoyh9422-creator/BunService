package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * read_stats — SO 快速统计（analyze_elf view=stats 的直观别名）。
 */
class ReadStatsEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "read_stats",
        description = "SO 快速统计（analyze_elf view=stats 的直观别名）：ELF 类型、位数、机器、入口点、节区大小、符号统计、依赖库。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject {
                    put("type", "string")
                    put("description", "工作区 ID")
                })
                put("editSessionId", buildJsonObject {
                    put("type", "string")
                    put("description", "编辑会话 ID（可选）")
                })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")

        return try {
            val elf = ElfParser(ws.file)
            val textSec = elf.sectionByName(".text")
            val rodataSec = elf.sectionByName(".rodata")
            val exported = elf.dynamicSymbols.count { it.isExported }
            val imported = elf.dynamicSymbols.count { it.isImported }
            val funcCount = elf.dynamicSymbols.count { it.isFunc }

            okResult(buildString {
                appendLine("SO 统计: ${ws.file.name}")
                appendLine("──────────────────────────────")
                appendLine("文件大小: ${FileUtils.formatSize(ws.size)}")
                appendLine("ELF 类型: ${ElfParser.typeName(elf.elfType)} (${if (elf.is64bit) "64-bit" else "32-bit"})")
                appendLine("机器: ${ElfParser.machineName(elf.machine)}")
                appendLine("入口点: 0x${"%x".format(elf.entryPoint)}")
                appendLine("节区数: ${elf.sections.size}")
                appendLine("程序头数: ${elf.programHeaders.size}")
                if (textSec != null) appendLine(".text: ${FileUtils.formatSize(textSec.size)} (0x${"%x".format(textSec.addr)})")
                if (rodataSec != null) appendLine(".rodata: ${FileUtils.formatSize(rodataSec.size)} (0x${"%x".format(rodataSec.addr)})")
                appendLine("导出符号: $exported")
                appendLine("导入符号: $imported")
                appendLine("函数符号: $funcCount")
                if (elf.neededLibs.isNotEmpty()) {
                    appendLine("依赖库 (${elf.neededLibs.size}):")
                    elf.neededLibs.forEach { appendLine("  $it") }
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("统计失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}