package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * analyze_elf — ELF 结构与统计（节区/符号/重定位/程序头/动态段）。
 * 纯 Kotlin 实现，不依赖 LIEF。
 *
 * view=full   完整 ELF 信息
 * view=stats  快速统计
 * view=list   列出子视图（sections/symbols/dynsyms/functions/relocations/strings/imports）
 */
class AnalyzeElfEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "analyze_elf",
        description = "ELF 结构与统计（节区/符号/重定位/程序头/动态段）。view=full（默认，完整）| stats（统计）| list（子视图：sections/symbols/dynsyms/functions/relocations/strings/imports）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject {
                    put("type", "string")
                    put("description", "工作区 ID（由 so_open 返回）")
                })
                put("editSessionId", buildJsonObject {
                    put("type", "string")
                    put("description", "编辑会话 ID（可选，留空使用原始 SO）")
                })
                put("view", buildJsonObject {
                    put("type", "string")
                    put("description", "full（默认）| stats | list")
                })
                put("subView", buildJsonObject {
                    put("type", "string")
                    put("description", "view=list 时的子视图：sections/symbols/dynsyms/functions/relocations/strings/imports")
                })
                put("prefix", buildJsonObject {
                    put("type", "string")
                    put("description", "名称前缀过滤（view=list）")
                })
                put("limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "最大返回数量（view=list），默认 100")
                })
            })
            put("required", kotlinx.serialization.json.JsonArray(
                listOf(JsonPrimitive("workspaceId"))
            ))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")

        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        val view = FileUtils.extractString(arguments?.get("view"), "full")
        val limit = FileUtils.extractInt(arguments?.get("limit"), 100)
        val prefix = FileUtils.extractString(arguments?.get("prefix"))

        return try {
            val elf = ElfParser(ws.file)

            when (view) {
                "stats" -> okResult(formatStats(ws, elf))
                "list" -> {
                    val subView = FileUtils.extractString(arguments?.get("subView"), "sections")
                    okResult(formatList(elf, subView, prefix, limit))
                }
                else -> okResult(formatFull(ws, elf))
            }
        } catch (e: Exception) {
            errorResult("ELF 解析失败: ${e.message}")
        }
    }

    private fun formatFull(ws: WorkspaceManager.Workspace, elf: ElfParser): String {
        return buildString {
            appendLine("ELF 分析: ${ws.file.name}")
            appendLine("──────────────────────────────")
            appendLine("类型: ${ElfParser.typeName(elf.elfType)}")
            appendLine("机器: ${ElfParser.machineName(elf.machine)}")
            appendLine("位数: ${if (elf.is64bit) "64-bit" else "32-bit"}")
            appendLine("字节序: ${if (elf.isLE) "Little Endian" else "Big Endian"}")
            appendLine("入口点: 0x${"%016x".format(elf.entryPoint)}")
            appendLine("节区数: ${elf.sections.size}")
            appendLine("程序头数: ${elf.programHeaders.size}")
            appendLine("动态符号数: ${elf.dynamicSymbols.size}")
            appendLine("依赖库数: ${elf.neededLibs.size}")
            if (elf.neededLibs.isNotEmpty()) {
                appendLine("依赖库: ${elf.neededLibs.joinToString(", ")}")
            }
            appendLine()
            appendLine("── 节区 (${elf.sections.size}) ──")
            elf.sections.take(30).forEach { s ->
                appendLine("  ${"%-20s".format(s.name)} ${ElfParser.sectionTypeName(s.type)}  addr=0x${"%x".format(s.addr)}  size=${FileUtils.formatSize(s.size)}")
            }
            if (elf.sections.size > 30) appendLine("  ... (${elf.sections.size - 30} 更多)")

            appendLine()
            appendLine("── 程序头 (${elf.programHeaders.size}) ──")
            elf.programHeaders.forEach { ph ->
                appendLine("  ${"%-16s".format(ElfParser.phdrTypeName(ph.type))} vaddr=0x${"%x".format(ph.vaddr)}  filesz=${FileUtils.formatSize(ph.filesz)}  memsz=${FileUtils.formatSize(ph.memsz)}")
            }

            val exported = elf.dynamicSymbols.filter { it.isExported }
            val imported = elf.dynamicSymbols.filter { it.isImported }
            appendLine()
            appendLine("── 符号摘要 ──")
            appendLine("  导出: ${exported.size}")
            appendLine("  导入: ${imported.size}")
            if (exported.isNotEmpty()) {
                appendLine("  导出函数:")
                exported.filter { it.isFunc }.take(15).forEach {
                    appendLine("    0x${"%x".format(it.value)}  ${it.name}")
                }
            }
        }.trimEnd()
    }

    private fun formatStats(ws: WorkspaceManager.Workspace, elf: ElfParser): String {
        val textSec = elf.sectionByName(".text")
        val rodataSec = elf.sectionByName(".rodata")
        val dataSec = elf.sectionByName(".data")
        val bssSec = elf.sectionByName(".bss")

        return buildString {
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
            if (dataSec != null) appendLine(".data: ${FileUtils.formatSize(dataSec.size)} (0x${"%x".format(dataSec.addr)})")
            if (bssSec != null) appendLine(".bss: ${FileUtils.formatSize(bssSec.size)} (0x${"%x".format(bssSec.addr)})")
            appendLine("导出符号: ${elf.dynamicSymbols.count { it.isExported }}")
            appendLine("导入符号: ${elf.dynamicSymbols.count { it.isImported }}")
            appendLine("函数符号: ${elf.dynamicSymbols.count { it.isFunc }}")
            if (elf.neededLibs.isNotEmpty()) {
                appendLine("依赖库: ${elf.neededLibs.size}")
                elf.neededLibs.forEach { appendLine("  $it") }
            }
        }.trimEnd()
    }

    private fun formatList(elf: ElfParser, subView: String, prefix: String, limit: Int): String {
        val items = when (subView) {
            "sections" -> elf.sections
                .filter { prefix.isEmpty() || it.name.contains(prefix) }
                .take(limit)
                .map { "%-24s %-12s 0x%-12x %s".format(it.name, ElfParser.sectionTypeName(it.type), it.addr, FileUtils.formatSize(it.size)) }

            "symbols", "dynsyms" -> elf.dynamicSymbols
                .filter { prefix.isEmpty() || it.name.contains(prefix) }
                .take(limit)
                .map { "%-6s 0x%-12x %-8s %s".format(
                    if (it.isExported) "EXP" else if (it.isImported) "IMP" else "LOC",
                    it.value,
                    if (it.isFunc) "FUNC" else "OBJ",
                    it.name
                )}

            "functions" -> elf.listFunctions()
                .filter { prefix.isEmpty() || it.name.contains(prefix) }
                .take(limit)
                .map { "%-6s 0x%-12x %-8d %s".format(
                    if (it.isExported) "EXP" else "IMP",
                    it.addr,
                    it.size,
                    it.name
                )}

            "imports" -> elf.dynamicSymbols
                .filter { it.isImported && (prefix.isEmpty() || it.name.contains(prefix)) }
                .take(limit)
                .map { "0x%-12x %-8s %s".format(it.value, if (it.isFunc) "FUNC" else "OBJ", it.name) }

            "relocations" -> elf.dynamicEntries
                .filter { prefix.isEmpty() || it.tag.toString().contains(prefix) }
                .take(limit)
                .map { "tag=0x%-4x value=0x%x".format(it.tag, it.value) }

            "strings" -> elf.extractStrings(4, limit)
                .filter { prefix.isEmpty() || it.content.contains(prefix) }
                .map { "0x%-12x %s".format(it.offset, it.content.take(80)) }

            else -> listOf("(未知子视图: $subView)")
        }

        if (items.isEmpty()) return "(空)"

        return "${subView} (${items.size}):\n" + items.joinToString("\n")
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}