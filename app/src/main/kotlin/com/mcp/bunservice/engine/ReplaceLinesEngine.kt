package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

class ReplaceLinesEngine : ToolEngine {

    override val tool = McpTool(
        name = "replace_lines",
        description = "替换文件中指定行范围（0-based，包含两端）。自动创建文件及父目录，自动 .bak 备份，输出 unified diff。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "文件路径，支持 ~ 展开")
                })
                put("start_line", buildJsonObject {
                    put("type", "integer")
                    put("description", "起始行号（包含）")
                })
                put("end_line", buildJsonObject {
                    put("type", "integer")
                    put("description", "结束行号（包含），-1 表示到文件末尾")
                })
                put("new_content", buildJsonObject {
                    put("type", "string")
                    put("description", "替换后的新内容")
                })
                put("auto_fix", buildJsonObject {
                    put("type", "boolean")
                    put("description", "自动修复换行 + 相邻行重复跳过（默认 true）")
                })
                put("truncate_limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "输出截断长度上限，默认 10240")
                })
            })
            put("required", kotlinx.serialization.json.JsonArray(
                listOf(
                    kotlinx.serialization.json.JsonPrimitive("path"),
                    kotlinx.serialization.json.JsonPrimitive("start_line"),
                    kotlinx.serialization.json.JsonPrimitive("end_line"),
                    kotlinx.serialization.json.JsonPrimitive("new_content"),
                )
            ))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val path = FileUtils.extractString(arguments?.get("path"))
        if (path.isEmpty()) return errorResult("path 不能为空")

        val startLine = FileUtils.extractInt(arguments?.get("start_line"), 0)
        var endLine = FileUtils.extractInt(arguments?.get("end_line"), -1)
        var newContent = FileUtils.extractString(arguments?.get("new_content"))
        val autoFix = FileUtils.extractBool(arguments?.get("auto_fix"), true)
        val truncateLimit = FileUtils.extractInt(arguments?.get("truncate_limit"), FileUtils.TRUNCATE_LIMIT)

        val expandedPath = FileUtils.expandPath(path)
        val backupPath = expandedPath + ".bak"
        val warnings = mutableListOf<String>()

        // 自动创建文件
        var createdFile = false
        if (!File(expandedPath).exists()) {
            try {
                File(expandedPath).parentFile?.mkdirs()
                File(expandedPath).createNewFile()
                createdFile = true
                warnings.add("目标文件不存在，已自动创建空文件。")
            } catch (e: Exception) {
                return errorResult("无法创建文件: ${e.message}")
            }
        }

        return try {
            val lines = FileUtils.readFileLines(expandedPath).toMutableList()
            val total = lines.size

            // 空文件处理
            if (total == 0) {
                if (!createdFile) warnings.add("文件为空，将继续替换（将插入新内容）。")
                if (startLine != 0) return errorResult("文件为空，起始行必须为 0")
                if (endLine != -1 && endLine != 0) {
                    warnings.add("范围不符合预期：文件为空，结束行必须为 -1 或 0，已自动修复")
                }
                endLine = -1
            }

            // 参数校验
            if (startLine < 0) return errorResult("起始行号必须 >= 0")
            if (endLine < -1) return errorResult("结束行号必须 >= -1")
            if (endLine == -1 || endLine >= total) endLine = if (total > 0) total - 1 else 0
            if (total > 0 && startLine > endLine) return errorResult("起始行 $startLine 大于结束行 $endLine")
            if (total > 0 && startLine >= total) return errorResult("起始行 $startLine 超出文件范围（共 $total 行）")

            // 获取旧内容
            val oldLines = if (total == 0) emptyList() else lines.subList(startLine, endLine + 1)
            val oldContent = oldLines.joinToString("")

            // auto_fix 换行修复
            val newlineWarnings = mutableListOf<String>()
            if (autoFix && oldLines.isNotEmpty()) {
                if (oldContent.endsWith('\n') && !newContent.endsWith('\n')) {
                    newContent += '\n'
                    newlineWarnings.add("已自动在末尾补换行（原内容以换行结尾）")
                }
                if (oldContent.startsWith('\n') && !newContent.startsWith('\n')) {
                    newContent = '\n' + newContent
                    newlineWarnings.add("已自动在开头补换行（原内容以换行开头）")
                }
            }

            // 备份
            FileUtils.copyFile(expandedPath, backupPath)

            // 构建新行列表
            val newLines = if (newContent.isEmpty()) {
                emptyList()
            } else {
                val rawLines = newContent.split("(?<=\n)".toRegex())
                if (newContent.endsWith('\n')) rawLines else {
                    if (rawLines.isNotEmpty()) rawLines.dropLast(1) + listOf(rawLines.last().trimEnd('\n')) else emptyList()
                }
            }

            // 相邻行重复检查
            val adjacentWarnings = mutableListOf<String>()
            var finalNewLines = newLines.toMutableList()
            if (autoFix && startLine > 0 && total > 0 && finalNewLines.isNotEmpty()) {
                val prevStripped = lines[startLine - 1].trim()
                if (finalNewLines.first().trim() == prevStripped) {
                    val skipped = finalNewLines.removeAt(0)
                    adjacentWarnings.add("新内容第一行与上一行重复，已跳过: ${skipped.trim()}")
                }
                if (finalNewLines.isNotEmpty() && finalNewLines.last().trim() == prevStripped) {
                    val skipped = finalNewLines.removeAt(finalNewLines.lastIndex)
                    adjacentWarnings.add("新内容最后一行与上一行重复，已跳过: ${skipped.trim()}")
                }
            }

            // 组合新文件
            val newFileLines = if (total == 0) {
                finalNewLines
            } else {
                lines.subList(0, startLine) + finalNewLines + lines.subList(endLine + 1, total)
            }
            FileUtils.writeFileLines(expandedPath, newFileLines)

            // diff
            val diffText = FileUtils.unifiedDiff(oldContent, newContent)

            // 构建输出
            var contentMain = "替换成功（行 $startLine ~ $endLine）"
            if (warnings.isNotEmpty()) contentMain += " [警告] " + warnings.joinToString("; ")
            if (newlineWarnings.isNotEmpty()) contentMain += " [换行提示] " + newlineWarnings.joinToString("; ")
            if (adjacentWarnings.isNotEmpty()) contentMain += " [相邻行重复] " + adjacentWarnings.joinToString("; ")
            val contentFull = "$contentMain\n${if (diffText.isNotEmpty()) diffText else "（无差异）"}"

            val (truncated, _, _) = FileUtils.truncateText(contentFull, truncateLimit)

            okResult(FileUtils.formatMixedOutput(truncated, buildJsonObject {
                put("范围", buildJsonObject {
                    put("起始", startLine)
                    put("结束", endLine)
                    put("数量", if (total > 0) endLine - startLine + 1 else 0)
                })
                put("自动修复", autoFix)
                put("旧内容长度", oldContent.length)
                put("新内容长度", newContent.length)
                put("删除旧行数", oldLines.size)
                put("插入新行数", finalNewLines.size)
                put("自动创建文件", createdFile)
                if (newlineWarnings.isEmpty()) put("换行修补警告", JsonNull)
                else put("换行修补警告", newlineWarnings.joinToString("; "))
                if (adjacentWarnings.isEmpty()) put("相邻行重复跳过", JsonNull)
                else put("相邻行重复跳过", adjacentWarnings.joinToString("; "))
            }))
        } catch (e: java.io.FileNotFoundException) {
            errorResult("文件未找到 $path")
        } catch (e: Exception) {
            FileUtils.copyFile(backupPath, expandedPath)
            errorResult("替换失败，已恢复备份: ${e.message}")
        }
    }

    private fun intArg(args: JsonObject?, key: String, default: Int): Int {
        val el = args?.get(key) ?: return default
        return el.toString().trim('"').toIntOrNull() ?: default
    }

    private fun boolArg(args: JsonObject?, key: String, default: Boolean): Boolean {
        val el = args?.get(key) ?: return default
        val s = el.toString().trim('"').lowercase()
        return s == "true" || s == "1" || s == "yes"
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}