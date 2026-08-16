package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ListDirEngine : ToolEngine {

    override val tool = McpTool(
        name = "ls",
        description = "列出目录内容。支持 glob 过滤、隐藏文件、排序、详细信息（大小/权限/修改时间）、仅目录/仅文件、递归统计。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "目录路径，默认当前工作目录或 .")
                })
                put("pattern", buildJsonObject {
                    put("type", "string")
                    put("description", "glob 过滤模式，如 *.kt、*.txt，默认不过滤")
                })
                put("show_hidden", buildJsonObject {
                    put("type", "boolean")
                    put("description", "是否显示隐藏文件（.开头），默认 false")
                })
                put("long_format", buildJsonObject {
                    put("type", "boolean")
                    put("description", "是否显示详细信息（大小/权限/修改时间），默认 true")
                })
                put("dirs_only", buildJsonObject {
                    put("type", "boolean")
                    put("description", "仅显示目录，默认 false")
                })
                put("files_only", buildJsonObject {
                    put("type", "boolean")
                    put("description", "仅显示文件，默认 false")
                })
                put("sort_by", buildJsonObject {
                    put("type", "string")
                    put("description", "排序方式：name（默认）、size、date。desc 后缀降序，如 size_desc")
                })
                put("truncate_limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "输出截断长度上限，默认 10240")
                })
            })
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val path = FileUtils.extractString(arguments?.get("path"), ".")
        val pattern = FileUtils.extractString(arguments?.get("pattern")).takeIf { it.isNotEmpty() }
        val showHidden = FileUtils.extractBool(arguments?.get("show_hidden"), false)
        val longFormat = FileUtils.extractBool(arguments?.get("long_format"), true)
        val dirsOnly = FileUtils.extractBool(arguments?.get("dirs_only"), false)
        val filesOnly = FileUtils.extractBool(arguments?.get("files_only"), false)
        val sortBy = FileUtils.extractString(arguments?.get("sort_by"), "name")
        val truncateLimit = FileUtils.extractInt(arguments?.get("truncate_limit"), FileUtils.TRUNCATE_LIMIT)

        return try {
            var entries = FileUtils.listDirectory(path, showHidden, pattern, dirsOnly, filesOnly)

            // 排序
            val descending = sortBy.endsWith("_desc")
            val sortKey = if (descending) sortBy.removeSuffix("_desc") else sortBy
            entries = when (sortKey) {
                "size" -> if (descending) entries.sortedByDescending { it.size }
                          else entries.sortedBy { it.size }
                "date" -> if (descending) entries.sortedByDescending { it.lastModified }
                          else entries.sortedBy { it.lastModified }
                else -> if (descending) entries.sortedByDescending { it.name }
                        else entries.sortedWith(
                            compareByDescending<FileUtils.DirEntry> { it.isDirectory }.thenBy { it.name }
                        )
            }

            if (entries.isEmpty()) {
                return okResult(FileUtils.formatMixedOutput("(空目录)", buildJsonObject {
                    put("路径", path)
                    put("条目数", 0)
                }))
            }

            val dirCount = entries.count { it.isDirectory }
            val fileCount = entries.count { !it.isDirectory }
            val totalSize = entries.filter { !it.isDirectory }.sumOf { it.size }

            val lines = entries.map { e ->
                if (longFormat) {
                    val typeStr = if (e.isDirectory) "[D]" else "[F]"
                    val sizeStr = if (e.isDirectory) "" else FileUtils.formatSize(e.size)
                    val dateStr = FileUtils.formatTime(e.lastModified)
                    "%-4s %-5s %-9s %s  %-16s".format(typeStr, e.permissions, sizeStr, dateStr, e.name)
                } else {
                    (if (e.isDirectory) "[D] " else "[F] ") + e.name
                }
            }

            var content = lines.joinToString("\n")
            val (truncated, wasCut, _) = FileUtils.truncateText(content, truncateLimit)

            val summary = if (longFormat) {
                "目录 $dirCount  文件 $fileCount  总计 ${FileUtils.formatSize(totalSize)}"
            } else {
                "目录 $dirCount  文件 $fileCount"
            }

            okResult(FileUtils.formatMixedOutput("$summary\n$truncated", buildJsonObject {
                put("路径", path)
                put("目录数", dirCount)
                put("文件数", fileCount)
                if (fileCount > 0) put("总大小", totalSize)
                put("过滤模式", pattern ?: "无")
                put("截断", wasCut)
                if (wasCut) put("截断限制", truncateLimit)
            }))
        } catch (e: java.io.FileNotFoundException) {
            errorResult("目录不存在: $path")
        } catch (e: Exception) {
            errorResult("列出目录失败: ${e.message}")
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