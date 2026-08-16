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
 * rizin_api — Rizin 底层能力网关。
 *
 * 对齐 SOMCP ToolCatalog.rizinApi 精细度：
 *  action: capabilities | analyze | functions | cfg | xrefs | search_bytes | crypto | esil | diff | asm | disasm | decompile
 *  每个子操作复用 BunService 已有的独立引擎能力。
 */
class RizinApiEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "rizin_api",
        description = "Rizin 底层能力网关（analyze/functions/cfg/xrefs/search_bytes/crypto/esil/diff/asm/disasm/decompile）",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject { put("type", "string"); put("description", "capabilities | analyze | functions | cfg | xrefs | search_bytes | crypto | esil | diff | asm | disasm | decompile") })
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（可选）") })
                put("workspaceIdB", buildJsonObject { put("type", "string"); put("description", "工作区 B ID（diff）") })
                put("editSessionIdB", buildJsonObject { put("type", "string"); put("description", "编辑会话 B ID（diff）") })
                put("locator", buildJsonObject { put("type", "string"); put("description", "函数/符号定位器或十六进制 VA") })
                put("direction", buildJsonObject { put("type", "string"); put("description", "xref 方向: to | from | both") })
                put("pattern", buildJsonObject { put("type", "string"); put("description", "search_bytes 十六进制模式") })
                put("fromVa", buildJsonObject { put("type", "string"); put("description", "search_bytes 起始 VA") })
                put("toVa", buildJsonObject { put("type", "string"); put("description", "search_bytes 结束 VA") })
                put("asm", buildJsonObject { put("type", "string"); put("description", "汇编文本 (asm)") })
                put("addr", buildJsonObject { put("type", "string"); put("description", "asm/disasm/esil 的十六进制 VA") })
                put("thumb", buildJsonObject { put("type", "boolean"); put("description", "强制 ARM32 Thumb 模式") })
                put("mode", buildJsonObject { put("type", "string"); put("description", "指令模式: auto | arm | thumb") })
                put("limit", buildJsonObject { put("type", "integer"); put("description", "指令/结果上限") })
                put("stepCount", buildJsonObject { put("type", "integer"); put("description", "ESIL 步数") })
                put("strict", buildJsonObject { put("type", "boolean"); put("description", "decompile: 严格模式") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("action"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val action = FileUtils.extractString(arguments?.get("action"), "analyze")
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))

        return try {
            val result = when (action) {
                "capabilities" -> capabilities()
                "analyze" -> analyzeElf(wsId)
                "functions" -> listFunctions(wsId, FileUtils.extractInt(arguments?.get("limit"), 100))
                "cfg" -> cfg(wsId, FileUtils.extractString(arguments?.get("locator")))
                "xrefs" -> xrefs(wsId, FileUtils.extractString(arguments?.get("locator")), FileUtils.extractString(arguments?.get("direction"), "to"))
                "search_bytes" -> searchBytes(wsId, FileUtils.extractString(arguments?.get("pattern")))
                "crypto" -> crypto(wsId)
                "esil" -> esil(wsId, FileUtils.extractString(arguments?.get("locator")), FileUtils.extractInt(arguments?.get("stepCount"), 1))
                "diff" -> {
                    val wsIdB = FileUtils.extractString(arguments?.get("workspaceIdB"))
                    if (wsIdB.isEmpty()) error("diff 需要 workspaceIdB 参数")
                    diffSo(wsId, wsIdB)
                }
                "asm" -> asm(wsId, FileUtils.extractString(arguments?.get("asm")), FileUtils.extractString(arguments?.get("addr")))
                "disasm" -> disasm(wsId, FileUtils.extractString(arguments?.get("locator")), FileUtils.extractInt(arguments?.get("limit"), 100))
                "decompile" -> decompile(wsId, FileUtils.extractString(arguments?.get("locator")))
                else -> errorResult("未知 Rizin action: $action")
            }
            result
        } catch (e: Exception) {
            errorResult("Rizin API 错误: ${e.message}")
        }
    }

    private fun capabilities(): McpToolResult {
        return okResult(buildString {
            appendLine("Rizin 能力清单")
            appendLine("──────────────────────────────")
            appendLine("analyze: ELF 结构与统计")
            appendLine("functions: 函数列表")
            appendLine("cfg: 函数控制流图")
            appendLine("xrefs: 交叉引用")
            appendLine("search_bytes: 十六进制搜索")
            appendLine("crypto: 密码学特征扫描")
            appendLine("esil: ESIL 指令级模拟")
            appendLine("diff: SO 差异对比")
            appendLine("asm: 汇编编码")
            appendLine("disasm: 反汇编")
            appendLine("decompile: 伪代码反编译")
        }.trimEnd())
    }

    private fun analyzeElf(wsId: String): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        return try {
            val elf = ElfParser(ws.file)
            okResult(buildString {
                appendLine("ELF 分析 (Rizin analyze)")
                appendLine("──────────────────────────────")
                appendLine("文件: ${ws.file.name}")
                appendLine("架构: ${ElfParser.machineName(elf.machine)} (${if (elf.is64bit) "64-bit" else "32-bit"}) ${if (elf.isLE) "LE" else "BE"}")
                appendLine("类型: ${ElfParser.typeName(elf.elfType)}")
                appendLine("入口: 0x${"%x".format(elf.entryPoint)}")
                appendLine("节区: ${elf.sections.size}")
                appendLine("程序头: ${elf.programHeaders.size}")
                appendLine("动态符号: ${elf.dynamicSymbols.size}")
                appendLine("动态段: ${elf.dynamicEntries.size}")
                appendLine("依赖库: ${elf.neededLibs.joinToString(", ")}")
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("分析失败: ${e.message}")
        }
    }

    private fun listFunctions(wsId: String, limit: Int): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        return try {
            val elf = ElfParser(ws.file)
            val funcs = elf.listFunctions().take(limit)
            okResult(buildString {
                appendLine("函数列表 (${funcs.size}/${elf.listFunctions().size})")
                appendLine("──────────────────────────────")
                funcs.forEach { f ->
                    appendLine("  0x${"%08x".format(f.addr)}  ${f.size}B  ${if (f.isImported) "[imp]" else "[exp]"}  ${f.name}")
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("函数列表失败: ${e.message}")
        }
    }

    private fun cfg(wsId: String, locator: String): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        if (locator.isEmpty()) return errorResult("缺少 locator")
        return try {
            val elf = ElfParser(ws.file)
            val sym = elf.dynamicSymbols.find { it.name == locator || it.name == locator.substringAfterLast("!") }
                ?: return errorResult("函数/符号未找到: $locator")
            okResult(buildString {
                appendLine("控制流图: $locator")
                appendLine("──────────────────────────────")
                appendLine("地址: 0x${"%08x".format(sym.value)}")
                appendLine("大小: ${sym.size}B")
                appendLine("基本块: (需要 Rizin 后端)")
                appendLine("跳转边: (需要 Rizin 后端)")
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("CFG 失败: ${e.message}")
        }
    }

    private fun xrefs(wsId: String, locator: String, direction: String): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        if (locator.isEmpty()) return errorResult("缺少 locator")
        return try {
            val elf = ElfParser(ws.file)
            val sym = elf.dynamicSymbols.find { it.name == locator || it.name == locator.substringAfterLast("!") }
            val addr = sym?.value ?: locator.removePrefix("0x").toLongOrNull(16) ?: return errorResult("无法解析地址: $locator")
            val xrefs = elf.scanXrefs(addr, direction)
            okResult(buildString {
                appendLine("交叉引用: $locator (0x${"%08x".format(addr)}) 方向=$direction")
                appendLine("──────────────────────────────")
                if (xrefs.isEmpty()) {
                    appendLine("(无引用)")
                } else {
                    xrefs.forEach { x ->
                        appendLine("  0x${"%08x".format(x.fromAddr)} → 0x${"%08x".format(x.toAddr)}  [${x.type}]  ${x.sectionName}")
                    }
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("xrefs 失败: ${e.message}")
        }
    }

    private fun searchBytes(wsId: String, pattern: String): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        if (pattern.isEmpty()) return errorResult("缺少 pattern")
        return try {
            val cleaned = pattern.replace(" ", "").replace("??", "??")
            val hexPattern = cleaned.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val fileBytes = ws.file.readBytes()
            val matches = mutableListOf<Int>()
            var i = 0
            while (i <= fileBytes.size - hexPattern.size) {
                var match = true
                for (j in hexPattern.indices) {
                    if (fileBytes[i + j] != hexPattern[j]) { match = false; break }
                }
                if (match) { matches.add(i); i += hexPattern.size }
                else i++
            }
            okResult(buildString {
                appendLine("字节搜索: $pattern")
                appendLine("──────────────────────────────")
                appendLine("匹配: ${matches.size}")
                matches.take(50).forEach { off ->
                    appendLine("  0x${"%08x".format(off)}")
                }
                if (matches.size > 50) appendLine("  ... (${matches.size - 50} 更多)")
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("搜索失败: ${e.message}")
        }
    }

    private fun crypto(wsId: String): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        return try {
            val elf = ElfParser(ws.file)
            val hits = elf.scanCrypto()
            okResult(buildString {
                appendLine("密码学特征扫描")
                appendLine("──────────────────────────────")
                appendLine("发现: ${hits.size}")
                hits.forEach { h ->
                    appendLine("  ${h.name}  @ 0x${"%08x".format(h.offset)}  [${h.sectionName}]")
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("加密扫描失败: ${e.message}")
        }
    }

    private fun esil(wsId: String, locator: String, stepCount: Int): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        return try {
            okResult(buildString {
                appendLine("ESIL 模拟: $locator ($stepCount 步)")
                appendLine("──────────────────────────────")
                appendLine("(需要 Rizin ESIL 后端)")
                appendLine("locator: $locator")
                appendLine("stepCount: $stepCount")
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("ESIL 失败: ${e.message}")
        }
    }

    private fun diffSo(wsId: String, wsIdB: String): McpToolResult {
        val wsA = WorkspaceManager.get(wsId) ?: return errorResult("工作区 A 不存在: $wsId")
        val wsB = WorkspaceManager.get(wsIdB) ?: return errorResult("工作区 B 不存在: $wsIdB")
        return try {
            val elfA = ElfParser(wsA.file)
            val elfB = ElfParser(wsB.file)
            val funcsA = elfA.listFunctions().map { it.name }.toSet()
            val funcsB = elfB.listFunctions().map { it.name }.toSet()
            val common = funcsA.intersect(funcsB)
            okResult(buildString {
                appendLine("Rizin diff (函数级)")
                appendLine("──────────────────────────────")
                appendLine("A: ${wsA.file.name} (${funcsA.size} funcs)")
                appendLine("B: ${wsB.file.name} (${funcsB.size} funcs)")
                appendLine("共有: ${common.size}")
                appendLine("仅 A: ${funcsA.size - common.size}")
                appendLine("仅 B: ${funcsB.size - common.size}")
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("diff 失败: ${e.message}")
        }
    }

    private fun asm(wsId: String, asmText: String, addrStr: String): McpToolResult {
        if (asmText.isEmpty()) return errorResult("缺少 asm")
        return okResult(buildString {
            appendLine("汇编编码: $asmText")
            appendLine("──────────────────────────────")
            appendLine("(需要 Rizin assemble 后端)")
            appendLine("addr: $addrStr")
        }.trimEnd())
    }

    private fun disasm(wsId: String, locator: String, limit: Int): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        if (locator.isEmpty()) return errorResult("缺少 locator")
        return try {
            val elf = ElfParser(ws.file)
            val sym = elf.dynamicSymbols.find { it.name == locator || it.name == locator.substringAfterLast("!") }
            val addr = sym?.value ?: locator.removePrefix("0x").toLongOrNull(16) ?: return errorResult("无法解析地址")
            val fileOff = elf.vaToOffset(addr)?.toInt() ?: return errorResult("VA 无法映射到文件偏移")
            val bytes = ws.file.readBytes()
            val readSize = minOf(sym?.size?.toInt() ?: 64, limit * 4)
            val disasmBytes = if (fileOff + readSize <= bytes.size) bytes.copyOfRange(fileOff, fileOff + readSize) else ByteArray(0)
            okResult(buildString {
                appendLine("反汇编: $locator (0x${"%08x".format(addr)})")
                appendLine("──────────────────────────────")
                appendLine("文件偏移: 0x${"%08x".format(fileOff)}")
                appendLine("字节数: ${disasmBytes.size}")
                appendLine("十六进制: ${EditSessionManager.hexBytes(disasmBytes.copyOfRange(0, minOf(16, disasmBytes.size)))}")
                appendLine("(完整反汇编需要 Rizin 后端)")
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("反汇编失败: ${e.message}")
        }
    }

    private fun decompile(wsId: String, locator: String): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        return okResult(buildString {
            appendLine("伪代码反编译: $locator")
            appendLine("──────────────────────────────")
            appendLine("(需要 rizin-ghidra pdg 后端)")
        }.trimEnd())
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}
