package com.mcp.bunservice.dexmodule

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.BunApp
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import kotlinx.serialization.json.*
import java.io.File
import java.util.zip.ZipFile

/**
 * apk_extract — APK/ZIP 资源提取。
 * 从 APK 里按路径/前缀/后缀把文件抠出来到目录。
 */
class ApkExtractEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "apk_extract",
        description = "【资源提取】从 APK/ZIP 里按条件把文件抠到目录。" +
                "action=list 先列条目（可配 filter 过滤）；" +
                "action=extract 提取匹配的文件。典型：抠 .so 喂给 so_open 分析、抠 assets 看配置、抠 dex 反编译。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("description", "操作类型: list（列条目，默认）| extract（提取）")
                    put("enum", JsonArray(listOf(
                        JsonPrimitive("list"), JsonPrimitive("extract")
                    )))
                })
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "APK/ZIP 绝对路径")
                })
                put("filePath", buildJsonObject {
                    put("type", "string")
                    put("description", "path 的别名")
                })
                put("filter", buildJsonObject {
                    put("type", "string")
                    put("description", "过滤：前缀(如 lib/)、后缀(如 .so)、或包含的关键字(如 assets)。空=全部")
                })
                put("output", buildJsonObject {
                    put("type", "string")
                    put("description", "提取输出目录（action=extract，可选，默认自动生成）")
                })
                put("limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "list 最多列条数（默认 500）/ extract 最多提取数（默认 200）")
                })
            })
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return errorResult("Missing arguments")
        val action = a.get("action")?.jsonPrimitive?.content?.ifBlank { "list" } ?: "list"
        val inputPath = a.get("path")?.jsonPrimitive?.content?.ifBlank { a.get("filePath")?.jsonPrimitive?.content.orEmpty() }.orEmpty()
        if (inputPath.isBlank()) return errorResult("Missing required parameter: path")
        val input = File(inputPath)
        if (!input.isFile) return errorResult("File not found: $inputPath")

        val filter = a.get("filter")?.jsonPrimitive?.content?.ifBlank { null }
        val limit = a.get("limit")?.jsonPrimitive?.content?.toIntOrNull() ?: if (action == "list") 500 else 200

        return try {
            ZipFile(input).use { zip ->
                val entries = zip.entries().asSequence()
                    .filter { !it.isDirectory }
                    .filter { e ->
                        filter == null || e.name.startsWith(filter) ||
                                e.name.endsWith(filter) || e.name.contains(filter)
                    }
                    .toList()

                if (action == "list") {
                    val shown = entries.take(limit)
                    val sb = StringBuilder()
                    sb.appendLine("APK: ${input.name}")
                    sb.appendLine("共 ${entries.size} 个匹配条目，显示 ${shown.size} 个：")
                    shown.forEachIndexed { i, e ->
                        sb.appendLine("${i + 1}. ${e.name} (${e.size} bytes)")
                    }
                    if (entries.size > limit) sb.appendLine("... 还有 ${entries.size - limit} 个")
                    McpToolResult(content = listOf(McpContent(type = "text", text = sb.toString())))
                } else {
                    val outDir = a.get("output")?.jsonPrimitive?.content?.let { File(it) }
                        ?: File(BunApp.instance.filesDir, "extracted/${input.name.hashCode().toString(16)}")

                    val toExtract = entries.take(limit)
                    val sb = StringBuilder()
                    sb.appendLine("提取到: ${outDir.absolutePath}")
                    var count = 0
                    toExtract.forEach { entry ->
                        val file = File(outDir, entry.name)
                        file.parentFile?.mkdirs()
                        zip.getInputStream(entry).use { input ->
                            file.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                        count++
                        sb.appendLine("  ${entry.name} -> ${file.absolutePath}")
                    }
                    sb.appendLine("\n共提取 $count 个文件")
                    McpToolResult(content = listOf(McpContent(type = "text", text = sb.toString())))
                }
            }
        } catch (e: Exception) {
            errorResult("apk_extract error: ${e.message}")
        }
    }

    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}