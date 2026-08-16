package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class TreeEngine : ToolEngine {

    override val tool = McpTool(
        name = "tree",
        description = "生成目录树。支持深度/数量限制、隐藏文件、排除目录、显示文件大小、仅目录模式、统计摘要。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "目录路径，默认当前工作目录或 .")
                })
                put("max_depth", buildJsonObject {
                    put("type", "integer")
                    put("description", "最大递归深度，默认 8")
                })
                put("max_items", buildJsonObject {
                    put("type", "integer")
                    put("description", "最大条目数，默认 500，超出截断")
                })
                put("show_size", buildJsonObject {
                    put("type", "boolean")
                    put("description", "是否在文件名后显示大小，默认 true")
                })
                put("show_hidden", buildJsonObject {
                    put("type", "boolean")
                    put("description", "是否显示隐藏文件，默认 false")
                })
                put("dirs_only", buildJsonObject {
                    put("type", "boolean")
                    put("description", "仅显示目录，默认 false")
                })
                put("exclude", buildJsonObject {
                    put("type", "string")
                    put("description", "排除的目录名，逗号分隔，如 .git,build,.gradle")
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
        val maxDepth = FileUtils.extractInt(arguments?.get("max_depth"), 8)
        val maxItems = FileUtils.extractInt(arguments?.get("max_items"), 500)
        val showSize = FileUtils.extractBool(arguments?.get("show_size"), true)
        val showHidden = FileUtils.extractBool(arguments?.get("show_hidden"), false)
        val dirsOnly = FileUtils.extractBool(arguments?.get("dirs_only"), false)
        val excludeStr = FileUtils.extractString(arguments?.get("exclude"))
        val excludeDirs = excludeStr.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val truncateLimit = FileUtils.extractInt(arguments?.get("truncate_limit"), FileUtils.TRUNCATE_LIMIT)

        return try {
            val (items, truncated) = FileUtils.buildTree(
                path, maxDepth, maxItems, showSize, showHidden, excludeDirs
            )

            // dirs_only 过滤
            val displayItems = if (dirsOnly) items.filter { it.isDirectory } else items

            if (displayItems.isEmpty()) {
                return okResult(FileUtils.formatMixedOutput("(空)", buildJsonObject {
                    put("路径", path)
                }))
            }

            // 构建文本
            val lines = displayItems.map { item ->
                val sizeStr = if (showSize && !item.isDirectory && item.size > 0) {
                    "(${FileUtils.formatSize(item.size)})"
                } else ""
                "${item.prefix}${item.name}${if (sizeStr.isNotEmpty()) " $sizeStr" else ""}"
            }
            var content = lines.joinToString("\n")

            val dirCount = items.count { it.isDirectory } - 1 // 减去 root
            val fileCount = items.count { !it.isDirectory }
            val totalSize = items.filter { !it.isDirectory }.sumOf { it.size }

            val (truncatedText, wasCut, _) = FileUtils.truncateText(content, truncateLimit)

            val summary = buildString {
                append("$dirCount 目录  $fileCount 文件")
                if (fileCount > 0 && showSize) append("  总计 ${FileUtils.formatSize(totalSize)}")
                if (truncated) append("  [已截断: 超过 $maxItems 项]")
            }

            okResult(FileUtils.formatMixedOutput("$summary\n$truncatedText", buildJsonObject {
                put("路径", path)
                put("目录数", dirCount)
                put("文件数", fileCount)
                if (fileCount > 0) put("总大小", totalSize)
                put("最大深度", maxDepth)
                put("条目上限", maxItems)
                put("树被截断", truncated)
                put("输出被截断", wasCut)
                if (wasCut) put("截断限制", truncateLimit)
                if (excludeDirs.isNotEmpty()) put("排除目录", excludeStr)
            }))
        } catch (e: java.io.FileNotFoundException) {
            errorResult("路径不存在: $path")
        } catch (e: Exception) {
            errorResult("生成目录树失败: ${e.message}")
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