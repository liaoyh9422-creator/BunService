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
 * diff_so — 结构化差异对比（字节级 + 函数级相似度）。
 *
 * 对齐 SOMCP ToolCatalog.diffSo + EngineRuntimeRead.diff/rzDiff 精细度：
 *  - 支持编辑会话对比（editSessionId/editSessionIdB）
 *  - 字节级 diff hunks + diffRanges
 *  - 函数级相似度（函数集差异 + size 对比）
 *  - sha256 校验
 *  - limit 控制（0=全部）
 */
class DiffSoEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "diff_so",
        description = "结构化差异对比（字节级差异 + 函数级相似度）。对比两个 SO 版本，支持编辑会话。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 A ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 A ID（可选，对比补丁后的版本）") })
                put("workspaceIdB", buildJsonObject { put("type", "string"); put("description", "工作区 B ID") })
                put("editSessionIdB", buildJsonObject { put("type", "string"); put("description", "编辑会话 B ID（可选）") })
                put("limit", buildJsonObject { put("type", "integer"); put("description", "最大 diff hunks (0=全部)") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("workspaceIdB"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsIdA = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsIdA.isEmpty()) return errorResult("缺少 workspaceId 参数")
        val wsIdB = FileUtils.extractString(arguments?.get("workspaceIdB"))
        if (wsIdB.isEmpty()) return errorResult("缺少 workspaceIdB 参数")
        val esIdA = FileUtils.extractString(arguments?.get("editSessionId"))
        val esIdB = FileUtils.extractString(arguments?.get("editSessionIdB"))
        val limit = FileUtils.extractInt(arguments?.get("limit"), 100)

        val wsA = WorkspaceManager.get(wsIdA) ?: return errorResult("工作区 A 不存在: $wsIdA")
        val wsB = WorkspaceManager.get(wsIdB) ?: return errorResult("工作区 B 不存在: $wsIdB")

        // If editSessionId provided, use session bytes instead of workspace bytes
        val bytesA = if (esIdA.isNotEmpty()) {
            val session = EditSessionManager.get(esIdA) ?: return errorResult("编辑会话 A 不存在: $esIdA")
            session.file.readBytes()
        } else {
            wsA.file.readBytes()
        }

        val bytesB = if (esIdB.isNotEmpty()) {
            val session = EditSessionManager.get(esIdB) ?: return errorResult("编辑会话 B 不存在: $esIdB")
            session.file.readBytes()
        } else {
            wsB.file.readBytes()
        }

        return try {
            // Write session bytes to temp files for ElfParser (which takes File)
            val tempA = java.io.File.createTempFile("diff_a", ".so")
            val tempB = java.io.File.createTempFile("diff_b", ".so")
            tempA.writeBytes(bytesA)
            tempB.writeBytes(bytesB)
            try {
                val elfA = ElfParser(tempA)
                val elfB = ElfParser(tempB)

            // SHA-256 checksums
            val shaA = EditSessionManager.sha256(bytesA)
            val shaB = EditSessionManager.sha256(bytesB)

            // Byte-level diff with ranges
            val minLen = minOf(bytesA.size, bytesB.size)
            val diffRanges = mutableListOf<Triple<Int, Int, ByteArray>>() // offset, length, newBytes
            var i = 0
            while (i < minLen) {
                if (bytesA[i] != bytesB[i]) {
                    val start = i
                    while (i < minLen && bytesA[i] != bytesB[i]) i++
                    diffRanges.add(Triple(start, i - start, bytesB.copyOfRange(start, i)))
                } else {
                    i++
                }
            }
            // Handle size difference
            if (bytesA.size != bytesB.size) {
                val tailStart = minLen
                val tailLen = maxOf(0, bytesB.size - minLen)
                if (tailLen > 0) {
                    diffRanges.add(Triple(tailStart, tailLen, bytesB.copyOfRange(tailStart, bytesB.size)))
                }
            }

            // Function-level similarity
            val funcsA = elfA.listFunctions().map { it.name }.toSet()
            val funcsB = elfB.listFunctions().map { it.name }.toSet()
            val commonFuncs = funcsA.intersect(funcsB)
            val onlyA = funcsA - funcsB
            val onlyB = funcsB - funcsA

            // Compare common functions by size
            var sameSize = 0
            var diffSize = 0
            val diffFuncs = mutableListOf<Triple<String, Long, Long>>()
            for (name in commonFuncs) {
                val fa = elfA.dynamicSymbols.find { it.name == name }
                val fb = elfB.dynamicSymbols.find { it.name == name }
                if (fa != null && fb != null) {
                    if (fa.size == fb.size) {
                        sameSize++
                    } else {
                        diffSize++
                        diffFuncs.add(Triple(name, fa.size, fb.size))
                    }
                }
            }

            val similarity = if (commonFuncs.isNotEmpty()) sameSize.toDouble() / commonFuncs.size * 100 else 0.0

            // Section-level diff
            val sectionsA = elfA.sections.associate { it.name to it.size }
            val sectionsB = elfB.sections.associate { it.name to it.size }
            val commonSections = sectionsA.keys.intersect(sectionsB.keys)
            val sectionDiffs = commonSections.filter { sectionsA[it] != sectionsB[it] }

            val effectiveLimit = if (limit == 0) diffRanges.size else limit

            okResult(buildString {
                appendLine("SO 差异对比")
                appendLine("──────────────────────────────")
                appendLine("A: ${wsA.file.name} (${FileUtils.formatSize(bytesA.size.toLong())})  sha256: ${shaA.take(16)}...")
                if (esIdA.isNotEmpty()) appendLine("  (编辑会话: $esIdA)")
                appendLine("B: ${wsB.file.name} (${FileUtils.formatSize(bytesB.size.toLong())})  sha256: ${shaB.take(16)}...")
                if (esIdB.isNotEmpty()) appendLine("  (编辑会话: $esIdB)")
                appendLine()
                appendLine("── 字节级 ──")
                appendLine("A 大小: ${bytesA.size}  B 大小: ${bytesB.size}  差异: ${"%+d".format(bytesB.size - bytesA.size)}")
                appendLine("差异 ranges: ${diffRanges.size}")
                appendLine("差异字节总数: ${diffRanges.sumOf { it.second }}")
                diffRanges.take(effectiveLimit).forEach { (offset, len, newBytes) ->
                    val oldHex = EditSessionManager.hexBytes(bytesA.copyOfRange(offset.coerceAtMost(bytesA.size), minOf(offset + len, bytesA.size)))
                    val newHex = EditSessionManager.hexBytes(newBytes)
                    appendLine("  0x${"%08x".format(offset)} ($len B): $oldHex → $newHex")
                }
                if (diffRanges.size > effectiveLimit) {
                    appendLine("  ... (${diffRanges.size - effectiveLimit} 更多, 使用 limit=0 查看全部)")
                }
                appendLine()
                appendLine("── 函数级 ──")
                appendLine("A 函数: ${funcsA.size}  B 函数: ${funcsB.size}  共有: ${commonFuncs.size}")
                appendLine("相同大小: $sameSize  不同大小: $diffSize")
                appendLine("相似度: ${"%.1f".format(similarity)}%")
                if (onlyA.isNotEmpty()) {
                    appendLine("仅 A 有 (${onlyA.size}): ${onlyA.take(10).joinToString(", ")}")
                }
                if (onlyB.isNotEmpty()) {
                    appendLine("仅 B 有 (${onlyB.size}): ${onlyB.take(10).joinToString(", ")}")
                }
                if (diffFuncs.isNotEmpty()) {
                    appendLine("大小变化 (${diffFuncs.size}):")
                    diffFuncs.take(15).forEach { (name, sa, sb) ->
                        appendLine("  $name: $sa → $sb (${"%+d".format(sb - sa)})")
                    }
                }
                appendLine()
                appendLine("── 节区级 ──")
                appendLine("A 节区: ${sectionsA.size}  B 节区: ${sectionsB.size}  共有: ${commonSections.size}")
                if (sectionDiffs.isNotEmpty()) {
                    appendLine("大小变化 (${sectionDiffs.size}):")
                    sectionDiffs.take(10).forEach { name ->
                        appendLine("  $name: ${sectionsA[name]} → ${sectionsB[name]}")
                    }
                }
            }.trimEnd())
            } finally {
                tempA.delete()
                tempB.delete()
            }
        } catch (e: Exception) {
            errorResult("差异对比失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}