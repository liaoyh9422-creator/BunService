package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * analyze_xrefs — 交叉引用扫描。
 *
 * direction=to   查找谁引用了目标地址
 * direction=from 查找目标地址引用了谁
 * direction=both 双向
 */
class AnalyzeXrefsEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "analyze_xrefs",
        description = "交叉引用（direction=to 入引用 / from 出引用 / both 双向）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（可选）") })
                put("locator", buildJsonObject { put("type", "string"); put("description", "符号/函数 locator。接受 analyze_elf/analyze_functions 返回的完整 locator 或短符号名。") })
                put("direction", buildJsonObject { put("type", "string"); put("description", "to（默认，入引用）| from（出引用）| both") })
                put("limit", buildJsonObject { put("type", "integer"); put("description", "最大返回数量，默认 100") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("locator"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        val locator = FileUtils.extractString(arguments?.get("locator"))
        if (locator.isEmpty()) return errorResult("缺少 locator 参数")
        val direction = FileUtils.extractString(arguments?.get("direction"), "to")
        val limit = FileUtils.extractInt(arguments?.get("limit"), 100)

        return try {
            val elf = ElfParser(ws.file)

            // 解析 locator → 地址
            val targetAddr = resolveAddress(elf, locator)
                ?: return errorResult("未找到符号或无效地址: $locator")

            val xrefs = elf.scanXrefs(targetAddr, direction).take(limit)

            if (xrefs.isEmpty()) {
                return okResult(buildString {
                    appendLine("交叉引用: $locator (0x${"%x".format(targetAddr)})")
                    appendLine("方向: $direction")
                    appendLine("──────────────────────────────")
                    appendLine("(无引用)")
                }.trimEnd())
            }

            okResult(buildString {
                appendLine("交叉引用: $locator (0x${"%x".format(targetAddr)})")
                appendLine("方向: $direction")
                appendLine("──────────────────────────────")
                appendLine("引用数: ${xrefs.size}")
                xrefs.forEach { x ->
                    val arrow = if (direction == "from") "-->" else "<--"
                    appendLine("  0x${"%x".format(x.fromAddr)} $arrow 0x${"%x".format(x.toAddr)} [${x.type}] [${x.sectionName}]")
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("交叉引用扫描失败: ${e.message}")
        }
    }

    private fun resolveAddress(elf: ElfParser, locator: String): Long? {
        val hexAddr = locator.removePrefix("0x").removePrefix("0X").toLongOrNull(16)
        if (hexAddr != null) return hexAddr

        val sym = elf.dynamicSymbols.find { it.name == locator }
        if (sym != null) return sym.value

        val match = elf.dynamicSymbols.find { it.name.contains(locator) }
        if (match != null) return match.value

        return null
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}