package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * read_hexdump — 十六进制转储（按偏移/地址读取原始字节）。
 */
class ReadHexdumpEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "read_hexdump",
        description = "十六进制转储（按偏移/地址读取原始字节）。支持节区 locator 或地址定位。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（可选）") })
                put("locator", buildJsonObject { put("type", "string"); put("description", "节区 locator。接受 analyze_elf sections 返回的完整 locator、so_section:.text 或短节区名如 .text。") })
                put("byteOffset", buildJsonObject { put("type", "integer"); put("description", "节区内字节偏移") })
                put("maxBytes", buildJsonObject { put("type", "integer"); put("description", "最大转储字节数，默认 4096") })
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
        val byteOffset = FileUtils.extractInt(arguments?.get("byteOffset"), 0)
        val maxBytes = FileUtils.extractInt(arguments?.get("maxBytes"), 4096)

        return try {
            val elf = ElfParser(ws.file)

            // 解析 locator → section
            val section = resolveSection(elf, locator)
                ?: return errorResult("未找到节区: $locator")

            val readSize = minOf(maxBytes.toLong(), section.size - byteOffset).toInt()
            if (readSize <= 0) return errorResult("偏移超出节区范围")

            val bytes = elf.readBytes(section.offset + byteOffset, readSize.toLong())

            okResult(buildString {
                appendLine("十六进制转储: $locator")
                appendLine("节区: ${section.name}  偏移: $byteOffset  读取: ${bytes.size} bytes")
                appendLine("VA: 0x${"%x".format(section.addr + byteOffset)}")
                appendLine("──────────────────────────────")

                var i = 0
                while (i < bytes.size) {
                    val va = section.addr + byteOffset + i
                    val hex = StringBuilder()
                    val ascii = StringBuilder()
                    for (j in 0 until 16) {
                        if (i + j < bytes.size) {
                            val b = bytes[i + j]
                            hex.append("%02x ".format(b))
                            ascii.append(if (b in 32..126) b.toInt().toChar() else '.')
                        } else {
                            hex.append("   ")
                        }
                        if (j == 7) hex.append(" ")
                    }
                    appendLine("  0x${"%08x".format(va)}  ${hex}  ${ascii}")
                    i += 16
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("十六进制转储失败: ${e.message}")
        }
    }

    private fun resolveSection(elf: ElfParser, locator: String): ElfParser.Section? {
        // Strip prefix
        val name = locator.removePrefix("so_section:")
        return elf.sectionByName(name) ?: elf.sections.find { it.name.contains(name) }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}