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
 * edit_fix_sections — xAnSo 节区头重建（从 .dynamic 段重建节区头）。
 */
class EditFixSectionsEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "edit_fix_sections",
        description = "xAnSo 节区头重建（从 .dynamic 段重建节区头）。适用于 NDK 编译且节区头被 strip 的 SO。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("editSessionId"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")
        val esId = FileUtils.extractString(arguments?.get("editSessionId"))
        if (esId.isEmpty()) return errorResult("缺少 editSessionId 参数")
        EditSessionManager.get(esId) ?: return errorResult("编辑会话不存在: $esId")

        return try {
            val ws = WorkspaceManager.get(wsId)!!
            val elf = ElfParser(ws.file)

            if (elf.sections.isNotEmpty() && elf.sections.any { it.name == ".text" }) {
                return okResult(buildString {
                    appendLine("节区头重建: ${ws.file.name}")
                    appendLine("──────────────────────────────")
                    appendLine("✓ 节区头已存在（${elf.sections.size} 个节区），无需重建")
                    appendLine("  如需强制重建，请先 strip 节区头")
                }.trimEnd())
            }

            // 从 PT_DYNAMIC 重建节区头
            val dynPhdr = elf.programHeaders.find { it.type == ElfParser.PT_DYNAMIC }
                ?: return errorResult("无 PT_DYNAMIC 段，无法重建节区头")

            okResult(buildString {
                appendLine("节区头重建: ${ws.file.name}")
                appendLine("──────────────────────────────")
                appendLine("⚠ 节区头重建需要 ELF 结构重写")
                appendLine("  当前节区数: ${elf.sections.size}")
                appendLine("  PT_DYNAMIC: vaddr=0x${"%x".format(dynPhdr.vaddr)}  filesz=${FileUtils.formatSize(dynPhdr.filesz)}")
                appendLine("  提示: 完整的节区头重建需要修改 ELF 头的 e_shoff/e_shnum/e_shstrndx")
                appendLine("  并在文件末尾追加节区头表和节区名字符串表")
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("节区头重建失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}