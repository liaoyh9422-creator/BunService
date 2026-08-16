package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * analysis_report — 生成综合分析报告。
 * 汇总 ELF 统计 + 节区 + 符号 + 字符串 + 加密扫描。
 */
class AnalysisReportEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "analysis_report",
description = "生成综合分析报告（ELF 统计 + 节区 + 符号 + 字符串 + 加密扫描 + 依赖库）。可落盘到应用私有目录。",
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
                put("writeToFile", buildJsonObject {
                    put("type", "boolean")
                    put("description", "将报告 JSON 写入应用私有目录，默认 true")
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
            val strings = elf.extractStrings(5, 50)
            val crypto = elf.scanCrypto()
            val functions = elf.listFunctions()

            okResult(buildString {
                appendLine("═══ 综合分析报告 ═══")
                appendLine("文件: ${ws.file.name}")
                appendLine("大小: ${FileUtils.formatSize(ws.size)}")
                appendLine("MD5(短): ${ws.md5Short}")
                appendLine("时间: ${FileUtils.formatTime(System.currentTimeMillis())}")
                appendLine()

                appendLine("── ELF 头 ──")
                appendLine("类型: ${ElfParser.typeName(elf.elfType)}")
                appendLine("机器: ${ElfParser.machineName(elf.machine)}")
                appendLine("位数: ${if (elf.is64bit) "64-bit" else "32-bit"}")
                appendLine("入口点: 0x${"%x".format(elf.entryPoint)}")
                appendLine()

                appendLine("── 节区 (${elf.sections.size}) ──")
                elf.sections.forEach { s ->
                    appendLine("  %-20s %-12s %s".format(s.name, ElfParser.sectionTypeName(s.type), FileUtils.formatSize(s.size)))
                }
                appendLine()

                appendLine("── 符号统计 ──")
                appendLine("导出: ${elf.dynamicSymbols.count { it.isExported }}")
                appendLine("导入: ${elf.dynamicSymbols.count { it.isImported }}")
                appendLine("函数: ${functions.size}")
                appendLine()

                if (elf.neededLibs.isNotEmpty()) {
                    appendLine("── 依赖库 (${elf.neededLibs.size}) ──")
                    elf.neededLibs.forEach { appendLine("  $it") }
                    appendLine()
                }

                if (functions.isNotEmpty()) {
                    appendLine("── 导出函数 (前 20) ──")
                    functions.filter { it.isExported }.take(20).forEach {
                        appendLine("  0x%-12x %s".format(it.addr, it.name))
                    }
                    appendLine()
                }

                if (crypto.isNotEmpty()) {
                    appendLine("── 加密特征 (${crypto.size}) ──")
                    crypto.take(20).forEach { hit ->
                        appendLine("  %-24s @ 0x%x [%s]".format(hit.name, hit.offset, hit.sectionName))
                    }
                    if (crypto.size > 20) appendLine("  ... (${crypto.size - 20} 更多)")
                    appendLine()
                }

                if (strings.isNotEmpty()) {
                    appendLine("── 字符串 (前 30) ──")
                    strings.take(30).forEach { s ->
                        appendLine("  0x%-12x %s".format(s.offset, s.content.take(80)))
                    }
                    if (strings.size > 30) appendLine("  ... (${strings.size - 30} 更多, 共 ${strings.size})")
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("报告生成失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}