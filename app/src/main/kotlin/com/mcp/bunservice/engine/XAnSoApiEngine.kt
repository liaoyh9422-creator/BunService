package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * xanso_api — xAnSo 上游能力网关。
 *
 * 对齐 SOMCP ToolCatalog.xansoApi 精细度：
 *  action: capabilities | status | help | build-section | fix_sections
 */
class XAnSoApiEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "xanso_api",
        description = "xAnSo 上游能力网关（status/help/build-section/fix_sections）",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject { put("type", "string"); put("description", "capabilities | status | help | build-section | fix_sections") })
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID") })
                put("force", buildJsonObject { put("type", "boolean"); put("description", "强制重建即使节区表已可解析") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("action"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val action = FileUtils.extractString(arguments?.get("action"), "status")
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        val force = FileUtils.extractBool(arguments?.get("force"), false)

        return try {
            when (action) {
                "capabilities" -> capabilities()
                "status" -> status()
                "help" -> help()
                "build-section", "fix_sections" -> buildSections(wsId, FileUtils.extractString(arguments?.get("editSessionId")), force)
                else -> errorResult("未知 xAnSo action: $action")
            }
        } catch (e: Exception) {
            errorResult("xAnSo API 错误: ${e.message}")
        }
    }

    private fun capabilities(): McpToolResult {
        return okResult(buildString {
            appendLine("xAnSo 能力清单")
            appendLine("──────────────────────────────")
            appendLine("status: xAnSo 后端状态")
            appendLine("help: 帮助文档")
            appendLine("build-section: 从 .dynamic 段重建节区头")
            appendLine("fix_sections: build-section 别名")
            appendLine()
            appendLine("后端: LIEF Builder (xAnSo 算法)")
        }.trimEnd())
    }

    private fun status(): McpToolResult {
        return okResult(buildString {
            appendLine("xAnSo 状态")
            appendLine("──────────────────────────────")
            appendLine("backend: LIEF Builder")
            appendLine("available: false (需要 LIEF native 后端)")
            appendLine("version: (需要 native 初始化)")
        }.trimEnd())
    }

    private fun help(): McpToolResult {
        return okResult(buildString {
            appendLine("xAnSo 帮助")
            appendLine("──────────────────────────────")
            appendLine("xAnSo 是一个从 .dynamic 段重建 ELF 节区头的工具。")
            appendLine("适用于 NDK 编译的 SO 文件（节区头被 strip 的情况）。")
            appendLine()
            appendLine("用法:")
            appendLine("  xanso_api action=build-section workspaceId=xxx editSessionId=xxx")
            appendLine("  xanso_api action=fix_sections workspaceId=xxx force=true")
            appendLine()
            appendLine("参数:")
            appendLine("  workspaceId: 工作区 ID")
            appendLine("  editSessionId: 编辑会话 ID（可选）")
            appendLine("  force: 强制重建即使节区表已存在")
        }.trimEnd())
    }

    private fun buildSections(wsId: String, esId: String, force: Boolean): McpToolResult {
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        return try {
            val elf = ElfParser(ws.file)
            val hasSections = elf.sections.isNotEmpty()
            okResult(buildString {
                appendLine("xAnSo build-section")
                appendLine("──────────────────────────────")
                appendLine("文件: ${ws.file.name}")
                appendLine("当前节区数: ${elf.sections.size}")
                appendLine("程序头数: ${elf.programHeaders.size}")
                appendLine("动态段条目: ${elf.dynamicEntries.size}")
                appendLine("force: $force")
                appendLine()
                if (hasSections && !force) {
                    appendLine("节区头已存在且可解析，跳过重建 (使用 force=true 强制)")
                } else {
                    appendLine("(需要 LIEF native 后端来重建节区头)")
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("build-section 失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}