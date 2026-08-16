package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ReadLinesEngine : ToolEngine {

    override val tool = McpTool(
        name = "read_lines",
        description = "读取文件的指定行范围（0-based，与 Python 列表索引一致）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "文件路径，支持 ~ 展开")
                })
                put("start_line", buildJsonObject {
                    put("type", "integer")
                    put("description", "起始行号（包含），默认 0")
                })
                put("end_line", buildJsonObject {
                    put("type", "integer")
                    put("description", "结束行号（包含），-1 或不传表示到文件末尾")
                })
                put("max_lines", buildJsonObject {
                    put("type", "integer")
                    put("description", "限制返回的最大行数")
                })
                put("max_chars", buildJsonObject {
                    put("type", "integer")
                    put("description", "限制返回的最大字符数（保留尾部）")
                })
                put("tail_lines", buildJsonObject {
                    put("type", "integer")
                    put("description", "若指定，读取文件末尾最后 N 行，忽略 start_line/end_line")
                })
                put("truncate_limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "输出截断长度上限，默认 10240")
                })
            })
            put("required", kotlinx.serialization.json.JsonArray(
                listOf(kotlinx.serialization.json.JsonPrimitive("path"))
            ))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val path = FileUtils.extractString(arguments?.get("path"))
        if (path.isEmpty()) {
            return errorResult("path 不能为空")
        }

        val startLine = FileUtils.extractInt(arguments?.get("start_line"), 0)
        var endLine = FileUtils.extractInt(arguments?.get("end_line"), -1)
        val maxLines = FileUtils.extractInt(arguments?.get("max_lines"), -1)
        val maxChars = FileUtils.extractInt(arguments?.get("max_chars"), -1)
        val tailLines = FileUtils.extractInt(arguments?.get("tail_lines"), -1)
        val truncateLimit = FileUtils.extractInt(arguments?.get("truncate_limit"), FileUtils.TRUNCATE_LIMIT)

        return try {
            val lines = FileUtils.readFileLines(path)
            val total = lines.size

            if (total == 0) {
                return okResult(FileUtils.formatMixedOutput("文件为空", buildJsonObject {
                    put("路径", path)
                    put("总行数", 0)
                }))
            }

            var sLine = startLine
            var eLine = endLine

            if (tailLines > 0) {
                sLine = maxOf(0, total - tailLines)
                eLine = total - 1
            }

            if (sLine < 0) return errorResult("起始行号必须 >= 0")
            if (eLine < -1) return errorResult("结束行号必须 >= -1")
            if (eLine == -1 || eLine >= total) eLine = total - 1
            if (sLine > eLine) return errorResult("起始行 $sLine 大于结束行 $eLine")
            if (sLine >= total) return errorResult("起始行 $sLine 超出文件范围（共 $total 行）")

            var selected = lines.subList(sLine, eLine + 1)
            var actualEnd = eLine

            if (maxLines > 0 && selected.size > maxLines) {
                selected = selected.subList(0, maxLines)
                actualEnd = sLine + maxLines - 1
            }

            val contentLines = selected.mapIndexed { i, line ->
                "%4d | %s".format(sLine + i, line.trimEnd())
            }
            var fullContent = contentLines.joinToString("\n")

            if (maxChars > 0 && fullContent.length > maxChars) {
                fullContent = FileUtils.TRUNCATE_PREFIX + fullContent.takeLast(maxChars - FileUtils.TRUNCATE_PREFIX.length)
            }

            val (truncated, wasCut, _) = FileUtils.truncateText(fullContent, truncateLimit)

            okResult(FileUtils.formatMixedOutput(truncated, buildJsonObject {
                put("路径", path)
                put("总行数", total)
                put("起始行", sLine)
                put("结束行", actualEnd)
                put("实际返回行数", selected.size)
                put("截断", wasCut)
                if (wasCut) put("截断限制", truncateLimit)
            }))
        } catch (e: java.io.FileNotFoundException) {
            errorResult("文件未找到 $path")
        } catch (e: Exception) {
            errorResult("读取失败: ${e.message}")
        }
    }

    private fun intArg(args: JsonObject?, key: String, default: Int): Int {
        val el = args?.get(key) ?: return default
        return el.toString().trim('"').toIntOrNull() ?: default
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}