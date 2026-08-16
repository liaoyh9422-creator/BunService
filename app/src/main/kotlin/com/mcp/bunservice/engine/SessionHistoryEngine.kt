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
 * session_history — 编辑历史管理（snapshot/rollback/undo/redo/reset/check）。
 */
class SessionHistoryEngine : ToolEngine {

    override val tool = McpTool(
        name = "session_history",
        description = "编辑会话历史管理：snapshot（快照）、rollback（回滚）、undo（撤销）、redo（重做）、reset（重置）、check（检查完整性）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject { put("type", "string"); put("description", "snapshot（默认）| rollback | undo | redo | reset | check") })
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID") })
                put("label", buildJsonObject { put("type", "string"); put("description", "快照标签（action=snapshot）") })
                put("snapshotIndex", buildJsonObject { put("type", "integer"); put("description", "回滚的快照索引（-1=最新，action=rollback）") })
                put("count", buildJsonObject { put("type", "integer"); put("description", "撤销/重做次数（action=undo|redo）") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("editSessionId"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val esId = FileUtils.extractString(arguments?.get("editSessionId"))
        if (esId.isEmpty()) return errorResult("缺少 editSessionId 参数")
        EditSessionManager.get(esId) ?: return errorResult("编辑会话不存在: $esId")
        val action = FileUtils.extractString(arguments?.get("action"), "snapshot")

        return try {
            val result = when (action) {
                "snapshot" -> {
                    val label = FileUtils.extractString(arguments?.get("label"), "snapshot-${System.currentTimeMillis()}")
                    val snap = EditSessionManager.snapshot(esId, label)
                    buildString {
                        appendLine("✓ 快照已创建")
                        appendLine("  ID: ${snap.id}")
                        appendLine("  标签: '${snap.label}'")
                        appendLine("  revision: ${snap.revision}")
                        appendLine("  patches: ${snap.patchCount}")
                        appendLine("  时间: ${FileUtils.formatTime(snap.timestamp)}")
                        appendLine("  sha256: ${EditSessionManager.sha256(snap.bytes).take(16)}...")
                        appendLine("  总快照数: ${EditSessionManager.get(esId)?.snapshots?.size ?: 0}")
                    }.trimEnd()
                }
                "rollback" -> {
                    val idx = FileUtils.extractInt(arguments?.get("snapshotIndex"), -1)
                    EditSessionManager.rollback(esId, idx)
                }
                "undo" -> {
                    val count = FileUtils.extractInt(arguments?.get("count"), 1)
                    EditSessionManager.undo(esId, count)
                }
                "redo" -> {
                    val count = FileUtils.extractInt(arguments?.get("count"), 1)
                    EditSessionManager.redo(esId, count)
                }
                "reset" -> EditSessionManager.reset(esId)
                "check" -> {
                    val checkResult = EditSessionManager.check(esId, deep = true)
                    buildString {
                        appendLine("编辑会话完整性检查: $esId")
                        appendLine("──────────────────────────────")
                        appendLine("状态: ${checkResult.status}")
                        appendLine("声明 patches: ${checkResult.claimedPatches}")
                        appendLine("有效 patches: ${checkResult.effectivePatches}")
                        appendLine("空 patches: ${checkResult.emptyPatches}")
                        appendLine("过期 patches: ${checkResult.stalePatches}")
                        appendLine("差异范围数: ${checkResult.diffRanges.size}")
                        appendLine("目标 sha256: ${checkResult.targetSha256}")
                        if (checkResult.failures.isNotEmpty()) {
                            appendLine()
                            appendLine("── 失败项 (${checkResult.failures.size}) ──")
                            checkResult.failures.take(10).forEach { appendLine("  ✗ $it") }
                        }
                        if (checkResult.warnings.isNotEmpty()) {
                            appendLine()
                            appendLine("── 警告 (${checkResult.warnings.size}) ──")
                            checkResult.warnings.take(10).forEach { appendLine("  ⚠ $it") }
                        }
                        if (checkResult.diffRanges.isNotEmpty()) {
                            appendLine()
                            appendLine("── 差异范围 (${checkResult.diffRanges.size}) ──")
                            checkResult.diffRanges.take(20).forEach { dr ->
                                appendLine("  0x${"%08x".format(dr.fileOffset)} (${dr.length}B)")
                            }
                        }
                    }.trimEnd()
                }
                else -> return errorResult("未知 action: $action")
            }
            okResult(result)
        } catch (e: Exception) {
            errorResult("历史管理失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}