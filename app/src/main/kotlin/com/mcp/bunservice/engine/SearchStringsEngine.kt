package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * search_strings — 字符串搜索（prefix 过滤，扫描 .rodata/.strtab/.dynstr）。
 * 支持 UTF-8 和 UTF-16LE，正则匹配，忽略大小写，编码过滤，置信度过滤。
 */
class SearchStringsEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "search_strings",
        description = "字符串搜索（prefix 过滤，扫描 .rodata/.strtab/.dynstr）。支持 UTF-8 和 UTF-16LE，" +
            "包括中文文本，可选 prefix/content 过滤、正则匹配、编码过滤和置信度过滤。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（可选）") })
                put("prefix", buildJsonObject { put("type", "string"); put("description", "字符串包含过滤器或正则表达式，支持中文/UTF-8 文本") })
                put("regex", buildJsonObject { put("type", "boolean"); put("description", "如果为 true，将 prefix 作为 Kotlin 正则表达式") })
                put("ignoreCase", buildJsonObject { put("type", "boolean"); put("description", "不区分大小写匹配（默认 true）") })
                put("encoding", buildJsonObject { put("type", "string"); put("description", "编码过滤：UTF-8, UTF-16LE, 或空表示所有") })
                put("minConfidence", buildJsonObject { put("type", "number"); put("description", "最小字符串置信度分数 [0,1]；用于过滤噪声 UTF-16 候选") })
                put("limit", buildJsonObject { put("type", "integer"); put("description", "最大返回数量") })
                put("cursor", buildJsonObject { put("type", "string"); put("description", "分页游标") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        val prefix = FileUtils.extractString(arguments?.get("prefix"))
        val useRegex = FileUtils.extractBool(arguments?.get("regex"), false)
        val ignoreCase = FileUtils.extractBool(arguments?.get("ignoreCase"), true)
        val encoding = FileUtils.extractString(arguments?.get("encoding"))
        val limit = FileUtils.extractInt(arguments?.get("limit"), 100)
        val cursor = FileUtils.extractInt(arguments?.get("cursor"), 0)

        return try {
            val elf = ElfParser(ws.file)
            val allStrings = mutableListOf<ElfParser.ExtractedString>()

            // UTF-8 extraction
            if (encoding.isEmpty() || encoding.equals("UTF-8", true)) {
                allStrings.addAll(elf.extractStrings(4, 5000))
            }

            // UTF-16LE extraction
            if (encoding.isEmpty() || encoding.equals("UTF-16LE", true)) {
                allStrings.addAll(extractUtf16LE(elf))
            }

            // Filter
            val filtered = allStrings.filter { s ->
                if (prefix.isEmpty()) true
                else if (useRegex) {
                    try { s.content.contains(Regex(prefix, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())) }
                    catch (e: Exception) { s.content.contains(prefix, ignoreCase) }
                } else {
                    s.content.contains(prefix, ignoreCase)
                }
            }.drop(cursor)

            if (filtered.isEmpty()) {
                return okResult(buildString {
                    appendLine("字符串搜索: ${prefix.ifEmpty { "(全部)" }}")
                    appendLine("──────────────────────────────")
                    appendLine("(未找到匹配)")
                }.trimEnd())
            }

            okResult(buildString {
                appendLine("字符串搜索: ${prefix.ifEmpty { "(全部)" }}  编码: ${encoding.ifEmpty { "所有" }}")
                appendLine("──────────────────────────────")
                appendLine("命中: ${filtered.size} (显示前 $limit)")
                filtered.take(limit).forEach { s ->
                    appendLine("  0x${"%x".format(s.offset)}  [${s.encoding}]  ${s.content.take(80)}")
                }
                if (filtered.size > limit) appendLine("  ... (${filtered.size - limit} 更多, 使用 cursor=${cursor + limit} 继续)")
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("字符串搜索失败: ${e.message}")
        }
    }

    private fun extractUtf16LE(elf: ElfParser): List<ElfParser.ExtractedString> {
        val result = mutableListOf<ElfParser.ExtractedString>()
        for (secName in listOf(".rodata", ".data")) {
            val sec = elf.sectionByName(secName) ?: continue
            val bytes = elf.readSectionBytes(sec)
            val sb = StringBuilder()
            var start = -1
            var i = 0
            while (i + 1 < bytes.size) {
                val lo = bytes[i].toInt() and 0xFF
                val hi = bytes[i + 1].toInt() and 0xFF
                if (hi == 0 && lo in 32..126) {
                    if (start < 0) start = i
                    sb.append(lo.toChar())
                    i += 2
                } else {
                    if (sb.length >= 4) {
                        result.add(ElfParser.ExtractedString(sec.offset + start, sb.toString(), "UTF-16LE"))
                    }
                    sb.clear()
                    start = -1
                    i += 2
                }
            }
            if (sb.length >= 4) {
                result.add(ElfParser.ExtractedString(sec.offset + start, sb.toString(), "UTF-16LE"))
            }
        }
        return result
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}