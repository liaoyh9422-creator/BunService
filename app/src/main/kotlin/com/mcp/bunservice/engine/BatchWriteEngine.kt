package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class BatchWriteEngine : ToolEngine {

    override val tool = McpTool(
        name = "batch_write",
        description = "批量写入多个文件。支持自动备份、自动创建父目录、每文件独立错误处理、统一 diff 输出。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("files", buildJsonObject {
                    put("type", "array")
                    put("description", "文件列表，每项含 path 和 content")
                    put("items", buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {
                            put("path", buildJsonObject {
                                put("type", "string")
                                put("description", "文件路径，支持 ~ 和相对路径")
                            })
                            put("content", buildJsonObject {
                                put("type", "string")
                                put("description", "文件内容（覆盖写入）")
                            })
                        })
                    })
                })
                put("backup", buildJsonObject {
                    put("type", "boolean")
                    put("description", "已存在的文件自动 .bak 备份，默认 true")
                })
                put("create_dirs", buildJsonObject {
                    put("type", "boolean")
                    put("description", "自动创建父目录，默认 true")
                })
                put("show_diff", buildJsonObject {
                    put("type", "boolean")
                    put("description", "对已存在文件输出 unified diff，默认 true")
                })
                put("truncate_limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "输出截断长度上限，默认 10240")
                })
            })
            put("required", kotlinx.serialization.json.JsonArray(
                listOf(JsonPrimitive("files"))
            ))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val filesArray = arguments?.get("files") as? JsonArray
        if (filesArray == null || filesArray.isEmpty()) {
            return errorResult("files 不能为空")
        }

        val backup = FileUtils.extractBool(arguments.get("backup"), true)
        val createDirs = FileUtils.extractBool(arguments.get("create_dirs"), true)
        val showDiff = FileUtils.extractBool(arguments.get("show_diff"), true)
        val truncateLimit = FileUtils.extractInt(arguments.get("truncate_limit"), FileUtils.TRUNCATE_LIMIT)

        // 解析文件列表
        val files = mutableListOf<Pair<String, String>>()
        for (item in filesArray) {
            val obj = item as? JsonObject ?: continue
            val filePath = FileUtils.extractString(obj["path"])
            val content = FileUtils.extractString(obj["content"])
            if (filePath.isEmpty()) {
                return errorResult("files 列表中有项缺少 path")
            }
            files.add(filePath to content)
        }

        if (files.isEmpty()) {
            return errorResult("没有有效的文件项")
        }

        // 对已存在的文件先读取内容（用于 diff）
        val oldContents = mutableMapOf<String, String>()
        if (showDiff) {
            for ((rawPath, _) in files) {
                val expandedPath = FileUtils.expandPath(rawPath)
                val f = java.io.File(expandedPath)
                if (f.exists() && f.isFile) {
                    oldContents[rawPath] = f.readText()
                }
            }
        }

        // 执行批量写入
        val results = FileUtils.batchWrite(files, backup, createDirs)

        val successCount = results.count { it.success }
        val failCount = results.count { !it.success }
        val newCount = results.count { !it.existed }
        val overwriteCount = results.count { it.existed && it.success }
        val totalBytes = results.filter { it.success }.sumOf { it.bytes }

        // 构建结果文本
        val lines = results.map { r ->
            val status = if (r.success) "OK" else "FAIL"
            val type = if (r.existed) "覆盖" else "新建"
            val errStr = r.error?.let { " [${it}]" } ?: ""
            "$status $type ${FileUtils.formatSize(r.bytes.toLong())}  ${r.path}$errStr"
        }

        // 构建 diff
        val diffParts = mutableListOf<String>()
        if (showDiff) {
            for (r in results) {
                if (!r.success || !r.existed) continue
                val oldText = oldContents[r.path] ?: continue
                val diff = FileUtils.unifiedDiff(oldText, r.content, r.path, r.path)
                if (diff.isNotEmpty()) {
                    diffParts.add("--- ${r.path} ---\n$diff")
                }
            }
        }

        val content = buildString {
            append("批量写入完成：成功 $successCount")
            if (failCount > 0) append(" 失败 $failCount")
            append("（新建 $newCount 覆盖 $overwriteCount）\n")
            append("总写入：${FileUtils.formatSize(totalBytes.toLong())}\n\n")
            append(lines.joinToString("\n"))
            if (diffParts.isNotEmpty()) {
                append("\n\n=== DIFF ===\n")
                append(diffParts.joinToString("\n\n"))
            }
        }

        val (truncated, wasCut, _) = FileUtils.truncateText(content, truncateLimit)

        return okResult(FileUtils.formatMixedOutput(truncated, buildJsonObject {
            put("文件总数", files.size)
            put("成功数", successCount)
            if (failCount > 0) put("失败数", failCount)
            put("新建数", newCount)
            put("覆盖数", overwriteCount)
            put("总写入字节", totalBytes)
            put("已备份", backup)
            put("截断", wasCut)
            if (wasCut) put("截断限制", truncateLimit)
        }))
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