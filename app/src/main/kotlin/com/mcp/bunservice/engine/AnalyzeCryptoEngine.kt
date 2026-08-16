package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * analyze_crypto — 密码学特征扫描。
 *
 * 扫描已知加密常量（AES S-Box / SHA-256 / MD5 / DES / CRC32 等）
 * 和高熵区域（Shannon 熵 > 7.0）。
 */
class AnalyzeCryptoEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "analyze_crypto",
        description = "密码学特征扫描（AES/RSA/ECC 常量 + 熵分析）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（可选）") })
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
            val hits = elf.scanCrypto()

            if (hits.isEmpty()) {
                return okResult(buildString {
                    appendLine("加密特征扫描: ${ws.file.name}")
                    appendLine("──────────────────────────────")
                    appendLine("(未发现已知加密常量或高熵区域)")
                }.trimEnd())
            }

            // 分类
            val knownConstants = hits.filter { !it.name.startsWith("高熵") }
            val highEntropy = hits.filter { it.name.startsWith("高熵") }

            okResult(buildString {
                appendLine("加密特征扫描: ${ws.file.name}")
                appendLine("──────────────────────────────")
                appendLine("命中: ${hits.size} (已知常量 ${knownConstants.size} + 高熵区域 ${highEntropy.size})")
                appendLine()

                if (knownConstants.isNotEmpty()) {
                    appendLine("── 已知加密常量 ──")
                    knownConstants.forEach { hit ->
                        appendLine("  %-24s @ 0x%-12x [%s]".format(hit.name, hit.offset, hit.sectionName))
                    }
                    appendLine()
                }

                if (highEntropy.isNotEmpty()) {
                    appendLine("── 高熵区域 (前 20) ──")
                    highEntropy.take(20).forEach { hit ->
                        appendLine("  %-24s @ 0x%-12x [%s]".format(hit.name, hit.offset, hit.sectionName))
                    }
                    if (highEntropy.size > 20) appendLine("  ... (${highEntropy.size - 20} 更多)")
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("加密扫描失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}