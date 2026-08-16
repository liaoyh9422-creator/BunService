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
 * lief_api — LIEF 全格式能力网关。
 *
 * 对齐 SOMCP ToolCatalog.liefApi 精细度：
 *  action: capabilities | parse | list | patch_address | add_export | remove_symbol | build | fix_sections | report
 */
class LiefApiEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "lief_api",
        description = "LIEF 全格式能力网关（ELF/PE/Mach-O 解析、patch_address、add_export、remove_symbol、build、fix_sections、report）",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject { put("type", "string"); put("description", "capabilities | parse | list | patch_address | add_export | remove_symbol | build | fix_sections | report") })
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID") })
                put("subView", buildJsonObject { put("type", "string"); put("description", "list 子视图: sections | symbols | dynsyms | functions | relocations | strings | imports") })
                put("query", buildJsonObject { put("type", "string"); put("description", "过滤查询") })
                put("limit", buildJsonObject { put("type", "integer"); put("description", "最大列表结果数") })
                put("va", buildJsonObject { put("type", "string"); put("description", "patch/add-export 的十六进制 VA") })
                put("patchHex", buildJsonObject { put("type", "string"); put("description", "patch_address 的十六进制字节") })
                put("name", buildJsonObject { put("type", "string"); put("description", "符号/导出名") })
                put("outputName", buildJsonObject { put("type", "string"); put("description", "构建输出名") })
                put("conflictStrategy", buildJsonObject { put("type", "string"); put("description", "构建冲突策略: skip | overwrite | rename") })
                put("writeReport", buildJsonObject { put("type", "boolean"); put("description", "写入补丁报告") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("action"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val action = FileUtils.extractString(arguments?.get("action"), "parse")
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        val esId = FileUtils.extractString(arguments?.get("editSessionId"))

        return try {
            when (action) {
                "capabilities" -> capabilities()
                "parse" -> parse(wsId, esId)
                "list" -> list(wsId, esId, FileUtils.extractString(arguments?.get("subView"), "sections"), FileUtils.extractString(arguments?.get("query")), FileUtils.extractInt(arguments?.get("limit"), 100))
                "patch_address" -> patchAddress(wsId, esId, FileUtils.extractString(arguments?.get("va")), FileUtils.extractString(arguments?.get("patchHex")))
                "add_export" -> addExport(wsId, esId, FileUtils.extractString(arguments?.get("va")), FileUtils.extractString(arguments?.get("name")))
                "remove_symbol" -> removeSymbol(wsId, esId, FileUtils.extractString(arguments?.get("name")))
                "build" -> build(wsId, esId, FileUtils.extractString(arguments?.get("outputName")), FileUtils.extractString(arguments?.get("conflictStrategy"), "rename"), FileUtils.extractBool(arguments?.get("writeReport"), true))
                "fix_sections" -> fixSections(wsId, esId)
                "report" -> report(wsId, esId)
                else -> errorResult("未知 LIEF action: $action")
            }
        } catch (e: Exception) {
            errorResult("LIEF API 错误: ${e.message}")
        }
    }

    private fun capabilities(): McpToolResult {
        return okResult(buildString {
            appendLine("LIEF 能力清单")
            appendLine("──────────────────────────────")
            appendLine("parse: ELF 结构与统计")
            appendLine("list: 列举 sections/symbols/dynsyms/functions/relocations/strings/imports")
            appendLine("patch_address: VA 地址字节补丁")
            appendLine("add_export: 添加导出函数")
            appendLine("remove_symbol: 移除符号")
            appendLine("build: 构建补丁后的 SO")
            appendLine("fix_sections: 节区头重建")
            appendLine("report: 生成分析报告")
        }.trimEnd())
    }

    private fun parse(wsId: String, esId: String): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        return try {
            val elf = ElfParser(ws.file)
            val bytes = if (esId.isNotEmpty()) EditSessionManager.get(esId)?.file?.readBytes() ?: ws.file.readBytes() else ws.file.readBytes()
            val cs = EditSessionManager.checksums(bytes)
            okResult(buildString {
                appendLine("LIEF parse — ELF 结构与统计")
                appendLine("──────────────────────────────")
                appendLine("文件: ${ws.file.name}")
                appendLine("架构: ${ElfParser.machineName(elf.machine)} (${if (elf.is64bit) "64-bit" else "32-bit"}) ${if (elf.isLE) "LE" else "BE"}")
                appendLine("类型: ${ElfParser.typeName(elf.elfType)}")
                appendLine("入口: 0x${"%x".format(elf.entryPoint)}")
                appendLine("大小: ${FileUtils.formatSize(bytes.size.toLong())}")
                appendLine("sha256: ${cs.sha256}")
                appendLine("md5: ${cs.md5}")
                appendLine("crc32: ${cs.crc32}")
                appendLine()
                appendLine("节区: ${elf.sections.size}")
                elf.sections.take(20).forEach { s ->
                    appendLine("  ${s.name.padEnd(20)} ${ElfParser.sectionTypeName(s.type).padEnd(12)} 0x${"%08x".format(s.offset)}  ${s.size}B")
                }
                appendLine()
                appendLine("程序头: ${elf.programHeaders.size}")
                elf.programHeaders.take(10).forEach { ph ->
                    appendLine("  ${ElfParser.phdrTypeName(ph.type).padEnd(16)} 0x${"%08x".format(ph.vaddr)}  ${ph.filesz}B/${ph.memsz}B")
                }
                appendLine()
                appendLine("动态符号: ${elf.dynamicSymbols.size}")
                appendLine("动态段: ${elf.dynamicEntries.size}")
                appendLine("依赖库: ${elf.neededLibs.joinToString(", ")}")
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("parse 失败: ${e.message}")
        }
    }

    private fun list(wsId: String, esId: String, subView: String, query: String, limit: Int): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        return try {
            val elf = ElfParser(ws.file)
            okResult(buildString {
                appendLine("LIEF list — subView=$subView (query='$query', limit=$limit)")
                appendLine("──────────────────────────────")
                when (subView) {
                    "sections" -> {
                        elf.sections.filter { query.isEmpty() || it.name.contains(query) }.take(limit).forEach { s ->
                            appendLine("  ${s.name.padEnd(24)} ${ElfParser.sectionTypeName(s.type).padEnd(12)} off=0x${"%08x".format(s.offset)} size=${s.size}B")
                        }
                    }
                    "symbols", "dynsyms" -> {
                        elf.dynamicSymbols.filter { query.isEmpty() || it.name.contains(query) }.take(limit).forEach { s ->
                            appendLine("  ${s.name.padEnd(40)} 0x${"%08x".format(s.value)}  ${s.size}B  ${if (s.isImported) "imp" else if (s.isExported) "exp" else "local"}")
                        }
                    }
                    "functions" -> {
                        elf.listFunctions().filter { query.isEmpty() || it.name.contains(query) }.take(limit).forEach { f ->
                            appendLine("  ${f.name.padEnd(40)} 0x${"%08x".format(f.addr)}  ${f.size}B  ${if (f.isImported) "imp" else "exp"}")
                        }
                    }
                    "relocations" -> {
                        appendLine("  (relocations 需要 LIEF native 后端)")
                    }
                    "strings" -> {
                        elf.extractStrings(4, limit).filter { query.isEmpty() || it.content.contains(query) }.forEach { s ->
                            appendLine("  0x${"%08x".format(s.offset)}  [${s.encoding}]  ${s.content.take(80)}")
                        }
                    }
                    "imports" -> {
                        elf.dynamicSymbols.filter { it.isImported }.take(limit).forEach { s ->
                            appendLine("  ${s.name}")
                        }
                    }
                    else -> appendLine("未知 subView: $subView")
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("list 失败: ${e.message}")
        }
    }

    private fun patchAddress(wsId: String, esId: String, vaStr: String, patchHex: String): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        if (esId.isEmpty()) return errorResult("缺少 editSessionId")
        if (vaStr.isEmpty()) return errorResult("缺少 va")
        if (patchHex.isEmpty()) return errorResult("缺少 patchHex")
        val va = vaStr.removePrefix("0x").toLongOrNull(16) ?: return errorResult("va 不是有效的十六进制地址")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        val session = EditSessionManager.get(esId) ?: return errorResult("编辑会话不存在: $esId")

        return try {
            val elf = ElfParser(ws.file)
            val fileOff = elf.vaToOffset(va) ?: return errorResult("VA 0x${"%x".format(va)} 无法映射到文件偏移")
            val patchBytes = EditSessionManager.parseHex(patchHex)
            val msg = EditSessionManager.patchBytes(esId, fileOff, patchBytes, "hex-va", "va:0x${"%x".format(va)}", "LIEF patch_address")
            okResult(buildString {
                appendLine("✓ LIEF patch_address")
                appendLine("  VA: 0x${"%x".format(va)}")
                appendLine("  文件偏移: 0x${"%08x".format(fileOff)}")
                appendLine("  补丁: ${EditSessionManager.hexBytes(patchBytes)} (${"%d".format(patchBytes.size)}B)")
                appendLine("  $msg")
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("patch_address 失败: ${e.message}")
        }
    }

    private fun addExport(wsId: String, esId: String, vaStr: String, name: String): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        if (vaStr.isEmpty()) return errorResult("缺少 va")
        if (name.isEmpty()) return errorResult("缺少 name")
        return okResult(buildString {
            appendLine("LIEF add_export")
            appendLine("──────────────────────────────")
            appendLine("VA: $vaStr")
            appendLine("Name: $name")
            appendLine("(需要 LIEF native 后端来添加导出函数)")
        }.trimEnd())
    }

    private fun removeSymbol(wsId: String, esId: String, name: String): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        if (name.isEmpty()) return errorResult("缺少 name")
        return okResult(buildString {
            appendLine("LIEF remove_symbol")
            appendLine("──────────────────────────────")
            appendLine("Name: $name")
            appendLine("(需要 LIEF native 后端来移除符号)")
        }.trimEnd())
    }

    private fun build(wsId: String, esId: String, outputName: String, strategy: String, writeReport: Boolean): McpToolResult {
        if (esId.isEmpty()) return errorResult("缺少 editSessionId")
        val session = EditSessionManager.get(esId) ?: return errorResult("编辑会话不存在: $esId")
        return try {
            val outFile = EditSessionManager.build(esId, outputName, strategy)
            val sessionBytes = session.file.readBytes()
            val cs = EditSessionManager.checksums(sessionBytes)
            val sb = StringBuilder()
            sb.appendLine("✓ LIEF build")
            sb.appendLine("  输出: ${outFile.absolutePath}")
            sb.appendLine("  大小: ${FileUtils.formatSize(outFile.length())}")
            sb.appendLine("  策略: $strategy")
            sb.appendLine("  sha256: ${cs.sha256}")
            sb.appendLine("  md5: ${cs.md5}")
            sb.appendLine("  crc32: ${cs.crc32}")
            if (writeReport) {
                val reportFile = java.io.File(outFile.parentFile, "${outFile.name}.report.json")
                val report = buildString {
                    appendLine("{")
                    appendLine("  \"output\": \"${outFile.name}\",")
                    appendLine("  \"size\": ${outFile.length()},")
                    appendLine("  \"sessionId\": \"${session.id}\",")
                    appendLine("  \"workspaceId\": \"${session.workspaceId}\",")
                    appendLine("  \"revision\": ${session.revision},")
                    appendLine("  \"activePatches\": ${session.patches.size},")
                    appendLine("  \"sha256\": \"${cs.sha256}\",")
                    appendLine("  \"builtAt\": ${System.currentTimeMillis()}")
                    appendLine("}")
                }
                reportFile.writeText(report)
                sb.appendLine("  报告: ${reportFile.name}")
            }
            okResult(sb.toString().trimEnd())
        } catch (e: Exception) {
            errorResult("build 失败: ${e.message}")
        }
    }

    private fun fixSections(wsId: String, esId: String): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        return okResult(buildString {
            appendLine("LIEF fix_sections (xAnSo 节区头重建)")
            appendLine("──────────────────────────────")
            appendLine("(需要 LIEF native 后端来重建节区头)")
        }.trimEnd())
    }

    private fun report(wsId: String, esId: String): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        return try {
            val elf = ElfParser(ws.file)
            okResult(buildString {
                appendLine("LIEF 分析报告")
                appendLine("──────────────────────────────")
                appendLine("文件: ${ws.file.name}")
                appendLine("架构: ${ElfParser.machineName(elf.machine)} (${if (elf.is64bit) "64-bit" else "32-bit"})")
                appendLine("类型: ${ElfParser.typeName(elf.elfType)}")
                appendLine("入口: 0x${"%x".format(elf.entryPoint)}")
                appendLine("节区数: ${elf.sections.size}")
                appendLine("程序头数: ${elf.programHeaders.size}")
                appendLine("动态符号: ${elf.dynamicSymbols.size}")
                appendLine("导入函数: ${elf.dynamicSymbols.count { it.isImported }}")
                appendLine("导出函数: ${elf.dynamicSymbols.count { it.isExported }}")
                appendLine("依赖库: ${elf.neededLibs.size}")
                elf.neededLibs.forEach { appendLine("  - $it") }
                val crypto = elf.scanCrypto()
                if (crypto.isNotEmpty()) {
                    appendLine()
                    appendLine("密码学特征:")
                    crypto.take(10).forEach { appendLine("  ${it.name} @ 0x${"%08x".format(it.offset)} [${it.sectionName}]") }
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("报告失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}