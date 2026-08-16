package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.edit.EditSessionManager
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * session_audit — 审计日志（audit/persist/list/load）。
 */
class SessionAuditEngine : ToolEngine {

    override val tool = McpTool(
        name = "session_audit",
        description = "编辑会话审计日志：查看审计、持久化到文件、列出已保存审计、加载审计。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject { put("type", "string"); put("description", "audit（默认）| persist | list | load") })
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID（audit/persist）") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（audit/persist）") })
                put("prefix", buildJsonObject { put("type", "string"); put("description", "文件前缀过滤（list）") })
                put("limit", buildJsonObject { put("type", "integer"); put("description", "最大条目数（list）") })
                put("file", buildJsonObject { put("type", "string"); put("description", "审计文件路径（load）") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("editSessionId"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val esId = FileUtils.extractString(arguments?.get("editSessionId"))
        if (esId.isEmpty()) return errorResult("缺少 editSessionId 参数")
        val session = EditSessionManager.get(esId) ?: return errorResult("编辑会话不存在: $esId")
        val action = FileUtils.extractString(arguments?.get("action"), "audit")

        return try {
            when (action) {
                "audit" -> {
                    okResult(buildString {
                        appendLine("审计日志: $esId")
                        appendLine("──────────────────────────────")
                        appendLine("创建时间: ${FileUtils.formatTime(session.createdAt)}")
                        appendLine("revision: ${session.revision}")
                        appendLine("活跃 patches: ${session.patches.size}")
                        appendLine("已撤销 patches: ${session.undone.size}")
                        appendLine("快照数: ${session.snapshots.size}")
                        session.snapshots.forEachIndexed { i, snap ->
                            appendLine("  [$i] '${snap.label}' rev=${snap.revision} patches=${snap.patchCount} @ ${FileUtils.formatTime(snap.timestamp)} (${snap.bytes.size} bytes) id=${snap.id}")
                        }
                        appendLine()
                        appendLine("── Patch 记录 (${session.patches.size}) ──")
                        session.patches.forEachIndexed { i, p ->
                            appendLine("  [$i] ${p.kind} @ 0x${"%08x".format(p.fileOffset)} (${p.oldHex.length/3}B→${p.newHex.length/3}B) ${p.note}")
                        }
                        appendLine()
                        appendLine("sha256: ${EditSessionManager.sha256(session.file)}")
                    }.trimEnd())
                }
                "persist" -> {
                    val auditFile = EditSessionManager.persistAudit(esId)
                    okResult("✓ 审计已持久化: ${auditFile.absolutePath} (${FileUtils.formatSize(auditFile.length())})")
                }
                "list" -> {
                    val prefix = FileUtils.extractString(arguments?.get("prefix"))
                    val limit = FileUtils.extractInt(arguments?.get("limit"), 100)
                    val files = EditSessionManager.listAudits(esId, prefix, limit)
                    if (files.isEmpty()) {
                        okResult("(无已保存的审计文件)")
                    } else {
                        okResult(buildString {
                            appendLine("审计文件 (${files.size}):")
                            files.forEach { f -> appendLine("  ${f.name}  (${FileUtils.formatSize(f.length())})  ${FileUtils.formatTime(f.lastModified())}") }
                        }.trimEnd())
                    }
                }
                "load" -> {
                    val file = FileUtils.extractString(arguments?.get("file"))
                    if (file.isEmpty()) return errorResult("缺少 file 参数")
                    val auditFile = File(file)
                    if (!auditFile.exists()) return errorResult("审计文件不存在: $file")
                    val content = auditFile.readText()
                    okResult("审计文件内容:\n$content")
                }
                else -> errorResult("未知 action: $action")
            }
        } catch (e: Exception) {
            errorResult("审计操作失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}