package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * search_bytes — 十六进制模式搜索。
 * 支持紧凑 hex、nibble 通配符(.)、bytes:mask、空格分隔 hex 和 ?? 通配符。
 */
class SearchBytesEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "search_bytes",
        description = "十六进制模式搜索（byte pattern：紧凑 hex，如 5F2403D5；nibble 通配符 . 如 5F24..D5；" +
            "bytes:mask 如 5F2403D5:FFFF00FF；空格分隔 hex 如 '5F 24 ?? D5' 会规范化后匹配）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（可选，留空使用原始 SO）") })
                put("pattern", buildJsonObject { put("type", "string"); put("description", "Hex pattern：紧凑 hex 如 5F2403D5，nibble 通配符 . 如 5F24..D5，bytes:mask 如 5F2403D5:FFFF00FF；空格分隔 hex 和 ?? 会规范化") })
                put("fromVa", buildJsonObject { put("type", "string"); put("description", "起始 VA hex（空/0 = 从头开始）") })
                put("toVa", buildJsonObject { put("type", "string"); put("description", "结束 VA hex（空/0 = 到末尾）") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("pattern"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        val pattern = FileUtils.extractString(arguments?.get("pattern"))
        if (pattern.isEmpty()) return errorResult("缺少 pattern 参数")
        val fromVa = parseHex(FileUtils.extractString(arguments?.get("fromVa")))
        val toVa = parseHex(FileUtils.extractString(arguments?.get("toVa")))

        return try {
            val elf = ElfParser(ws.file)
            val searchBytes = normalizePattern(pattern) ?: return errorResult("无效的 hex pattern: $pattern")
            val hits = mutableListOf<String>()

            for (section in elf.sections) {
                if (section.type == ElfParser.SHT_NOBITS || section.size == 0L) continue
                if (fromVa > 0 && section.addr + section.size < fromVa) continue
                if (toVa > 0 && section.addr > toVa) continue

                val bytes = elf.readSectionBytes(section)
                var idx = 0
                while (idx <= bytes.size - searchBytes.size) {
                    if (matchBytes(bytes, idx, searchBytes)) {
                        val va = section.addr + idx
                        if ((fromVa == 0L || va >= fromVa) && (toVa == 0L || va <= toVa)) {
                            hits.add("  0x${"%x".format(va)}  [${section.name}]  offset=0x${"%x".format(section.offset + idx)}  ${bytesToHex(bytes, idx, minOf(searchBytes.size, 16))}")
                        }
                        idx += searchBytes.size
                    } else {
                        idx++
                    }
                }
            }

            if (hits.isEmpty()) {
                okResult(buildString {
                    appendLine("字节搜索: $pattern")
                    appendLine("──────────────────────────────")
                    appendLine("(未找到匹配)")
                }.trimEnd())
            } else {
                okResult(buildString {
                    appendLine("字节搜索: $pattern")
                    appendLine("──────────────────────────────")
                    appendLine("命中: ${hits.size}")
                    hits.take(200).forEach { appendLine(it) }
                    if (hits.size > 200) appendLine("  ... (${hits.size - 200} 更多)")
                }.trimEnd())
            }
        } catch (e: Exception) {
            errorResult("搜索失败: ${e.message}")
        }
    }

    private data class SearchByte(val value: Int, val mask: Int)

    private fun normalizePattern(pattern: String): List<SearchByte>? {
        // Handle bytes:mask format
        if (pattern.contains(":")) {
            val parts = pattern.split(":")
            if (parts.size != 2) return null
            val bytesHex = parts[0].replace(" ", "")
            val maskHex = parts[1].replace(" ", "")
            if (bytesHex.length != maskHex.length || bytesHex.length % 2 != 0) return null
            val result = mutableListOf<SearchByte>()
            for (i in bytesHex.indices step 2) {
                val b = bytesHex.substring(i, i + 2).toIntOrNull(16) ?: return null
                val m = maskHex.substring(i, i + 2).toIntOrNull(16) ?: return null
                result.add(SearchByte(b, m))
            }
            return result
        }

        // Normalize: replace spaced hex and ?? to compact
        var p = pattern.replace(" ", "").replace("??", "..")
        // Convert ?? already handled; . is nibble wildcard
        val result = mutableListOf<SearchByte>()
        var i = 0
        while (i < p.length) {
            if (i + 1 < p.length && p[i] == '.' && p[i + 1] == '.') {
                result.add(SearchByte(0, 0))
                i += 2
            } else if (i + 1 < p.length) {
                val h1 = p[i].toString()
                val h2 = p[i + 1].toString()
                if (h1 == ".") {
                    // Upper nibble wildcard
                    val low = h2.toIntOrNull(16) ?: return null
                    result.add(SearchByte(low, 0x0F))
                    i += 2
                } else if (h2 == ".") {
                    val high = h1.toIntOrNull(16) ?: return null
                    result.add(SearchByte(high shl 4, 0xF0))
                    i += 2
                } else {
                    val b = (h1 + h2).toIntOrNull(16) ?: return null
                    result.add(SearchByte(b, 0xFF))
                    i += 2
                }
            } else {
                return null
            }
        }
        return if (result.isNotEmpty()) result else null
    }

    private fun matchBytes(data: ByteArray, offset: Int, pattern: List<SearchByte>): Boolean {
        if (offset + pattern.size > data.size) return false
        for (i in pattern.indices) {
            val sb = pattern[i]
            if ((data[offset + i].toInt() and 0xFF) and sb.mask != sb.value and sb.mask) return false
        }
        return true
    }

    private fun parseHex(s: String): Long {
        if (s.isEmpty() || s == "0") return 0L
        return s.removePrefix("0x").removePrefix("0X").toLongOrNull(16) ?: 0L
    }

    private fun bytesToHex(bytes: ByteArray, offset: Int, length: Int): String {
        val sb = StringBuilder()
        for (i in offset until minOf(offset + length, bytes.size)) {
            sb.append("%02x ".format(bytes[i]))
        }
        return sb.toString().trim()
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}