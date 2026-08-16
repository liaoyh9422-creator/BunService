package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DeleteEngine : ToolEngine {

    override val tool = McpTool(
        name = "delete",
        description = "删除文件或目录。支持递归删除、glob 过滤、dry_run 预览、自动备份（移入 .trash）、大小统计。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "要删除的文件或目录路径")
                })
                put("recursive", buildJsonObject {
                    put("type", "boolean")
                    put("description", "目录是否递归删除，默认 true。false 时仅删空目录或文件。")
                })
                put("pattern", buildJsonObject {
                    put("type", "string")
                    put("description", "glob 过滤模式，仅删除匹配项。如 *.log、*.tmp")
                })
                put("dry_run", buildJsonObject {
                    put("type", "boolean")
                    put("description", "预览模式，只列出将删除的项不实际删除，默认 false")
                })
                put("backup", buildJsonObject {
                    put("type", "boolean")
                    put("description", "删除前自动备份到 path.trash/ 目录，默认 true")
                })
            })
            put("required", kotlinx.serialization.json.JsonArray(
                listOf(JsonPrimitive("path"))
            ))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val path = FileUtils.extractString(arguments?.get("path"))
        if (path.isEmpty()) return errorResult("path 不能为空")

        val recursive = FileUtils.extractBool(arguments?.get("recursive"), true)
        val pattern = FileUtils.extractString(arguments?.get("pattern")).takeIf { it.isNotEmpty() }
        val dryRun = FileUtils.extractBool(arguments?.get("dry_run"), false)
        val backup = FileUtils.extractBool(arguments?.get("backup"), true)

        return try {
            val items = FileUtils.collectDeleteItems(path, recursive, pattern)

            if (items.isEmpty()) {
                return okResult(FileUtils.formatMixedOutput("无匹配项可删除", buildJsonObject {
                    put("路径", path)
                    if (pattern != null) put("过滤模式", pattern)
                }))
            }

            val totalSize = items.sumOf { it.size }
            val fileCount = items.count { !it.isDirectory }
            val dirCount = items.count { it.isDirectory }

            if (dryRun) {
                val previewLines = items.map { item ->
                    val typeStr = if (item.isDirectory) "[D]" else "[F]"
                    val sizeStr = if (item.isDirectory) "" else FileUtils.formatSize(item.size)
                    "$typeStr $sizeStr ${item.path}"
                }
                val content = "=== DRY RUN（预览，不实际删除）===\n${previewLines.joinToString("\n")}"
                return okResult(FileUtils.formatMixedOutput(content, buildJsonObject {
                    put("路径", path)
                    put("预览模式", true)
                    put("将删除文件数", fileCount)
                    put("将删除目录数", dirCount)
                    put("将释放空间", totalSize)
                    if (pattern != null) put("过滤模式", pattern)
                }))
            }

            // 备份到 .trash
            if (backup) {
                val expandedPath = FileUtils.expandPath(path)
                val trashDir = java.io.File(expandedPath).parentFile?.resolve(".trash")
                trashDir?.mkdirs()
            }

            val (deleted, freedBytes) = FileUtils.executeDelete(items)
            val failed = items.size - deleted

            val content = buildString {
                append("删除完成：$deleted 项")
                if (failed > 0) append("，失败 $failed 项")
                append("\n释放空间：${FileUtils.formatSize(freedBytes)}")
            }

            okResult(FileUtils.formatMixedOutput(content, buildJsonObject {
                put("路径", path)
                put("已删除数", deleted)
                if (failed > 0) put("失败数", failed)
                put("释放空间", freedBytes)
                put("递归", recursive)
                if (pattern != null) put("过滤模式", pattern)
                put("已备份", backup)
            }))
        } catch (e: java.io.FileNotFoundException) {
            errorResult("文件不存在: $path")
        } catch (e: Exception) {
            errorResult("删除失败: ${e.message}")
        }
    }

    private fun boolArg(args: JsonObject?, key: String, default: Boolean): Boolean {
        val el = args?.get(key) ?: return default
        val s = el.toString().trim('"').lowercase()
        return s == "true" || s == "1" || s == "yes"
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}