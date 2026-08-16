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
 * edit_hex — 字节级补丁。
 * 使用 edits[] 进行偏移补丁，或 va+patchHex 进行 VA 补丁。
 */
class EditHexEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "edit_hex",
        description = "字节级补丁（edits[] 写 newHex；或 va+patchHex 通过虚拟地址补丁）。dryRun 预览不实际修改。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID") })
                put("locator", buildJsonObject { put("type", "string"); put("description", "节区 locator。接受 so_section:.text 或短节区名如 .text。") })
                put("edits", buildJsonObject { put("type", "array"); put("description", "hex 编辑数组，每项含 byteOffset 和 newHex") })
                put("va", buildJsonObject { put("type", "string"); put("description", "虚拟地址（hex，如 0x1234）用于 VA 补丁") })
                put("patchHex", buildJsonObject { put("type", "string"); put("description", "写入 va 的 hex 字节（如 '20 00 80 52'）") })
                put("dryRun", buildJsonObject { put("type", "boolean"); put("description", "如果为 true，返回预览而不实际修改") })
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
        val dryRun = FileUtils.extractBool(arguments?.get("dryRun"), false)
        val vaStr = FileUtils.extractString(arguments?.get("va"))

        return try {
            val elf = ElfParser(WorkspaceManager.get(wsId)!!.file)

            if (vaStr.isNotEmpty()) {
                // VA-based patching
                val va = vaStr.removePrefix("0x").removePrefix("0X").toLongOrNull(16)
                    ?: return errorResult("va 必须是十六进制地址: $vaStr")
                val patchHex = FileUtils.extractString(arguments?.get("patchHex"))
                val patchBytes = parseHexBytes(patchHex) ?: return errorResult("patchHex 必须包含有效字节对: $patchHex")

                val fileOffset = elf.vaToOffset(va) ?: return errorResult("VA 0x${"%x".format(va)} 不在任何 LOAD 段内")

                if (dryRun) {
                    // Read current bytes for preview
                    val current = elf.readBytes(fileOffset, patchBytes.size.toLong())
                    return okResult(buildString {
                        appendLine("dryRun 预览: VA 补丁")
                        appendLine("  VA: 0x${"%x".format(va)}  文件偏移: 0x${"%x".format(fileOffset)}")
                        appendLine("  当前: ${current.joinToString(" ") { "%02x".format(it) }}")
                        appendLine("  新值: ${patchBytes.joinToString(" ") { "%02x".format(it) }}")
                        appendLine("  大小: ${patchBytes.size} bytes")
                    }.trimEnd())
                }

                val msg = EditSessionManager.patchBytes(esId, fileOffset, patchBytes, "hex-va", "va:0x${"%x".format(va)}", "edit_hex VA")
                okResult(buildString {
                    appendLine("✓ VA 补丁已应用")
                    appendLine("  VA: 0x${"%x".format(va)}  文件偏移: 0x${"%x".format(fileOffset)}")
                    appendLine("  $msg")
                }.trimEnd())
            } else {
                // Offset-based patching via edits[]
                val locator = FileUtils.extractString(arguments?.get("locator"))
                if (locator.isEmpty()) return errorResult("缺少 locator 或 va 参数")
                val section = elf.sectionByName(locator.removePrefix("so_section:"))
                    ?: elf.sections.find { it.name.contains(locator) }
                    ?: return errorResult("未找到节区: $locator")

                val editsArray = arguments?.get("edits") as? kotlinx.serialization.json.JsonArray
                    ?: return errorResult("缺少 edits[] 数组")

                val patches = mutableListOf<Triple<Long, ByteArray, ByteArray>>()
                for (editElem in editsArray) {
                    val edit = editElem as? JsonObject ?: continue
                    val byteOffset = FileUtils.extractInt(edit.get("byteOffset"), 0).toLong()
                    val newHex = FileUtils.extractString(edit.get("newHex"))
                    val newBytes = parseHexBytes(newHex) ?: return errorResult("无效 hex: $newHex")
                    val fileOffset = section.offset + byteOffset
                    val current = elf.readBytes(fileOffset, newBytes.size.toLong())
                    patches.add(Triple(fileOffset, current, newBytes))
                }

                if (dryRun) {
                    return okResult(buildString {
                        appendLine("dryRun 预览: 节区偏移补丁 (${patches.size} edits)")
                        patches.forEachIndexed { i, (offset, old, new) ->
                            appendLine("  [$i] offset=0x${"%x".format(offset)}")
                            appendLine("      当前: ${old.joinToString(" ") { "%02x".format(it) }}")
                            appendLine("      新值: ${new.joinToString(" ") { "%02x".format(it) }}")
                        }
                    }.trimEnd())
                }

                val sb = StringBuilder()
                sb.appendLine("✓ 节区补丁已应用 (${patches.size} edits)")
                patches.forEachIndexed { i, (offset, _, new) ->
                    val msg = EditSessionManager.patchBytes(esId, offset, new, "hex", locator, "edit_hex section")
                    sb.appendLine("  [$i] $msg")
                }
                okResult(sb.toString().trimEnd())
            }
        } catch (e: Exception) {
            errorResult("字节补丁失败: ${e.message}")
        }
    }

    private fun parseHexBytes(hex: String): ByteArray? {
        val clean = hex.replace(" ", "").replace("\n", "")
        if (clean.isEmpty() || clean.length % 2 != 0) return null
        return try {
            ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        } catch (e: Exception) { null }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}