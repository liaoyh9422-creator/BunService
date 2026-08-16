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
 * dex_dump — DEX 脱壳/提取。
 * 从 APK 中提取 DEX 文件，或对已加载的 DEX 进行内存转储。
 */
class DexDumpEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "dex_dump",
        description = "【DEX 脱壳/提取】从 APK 中提取 DEX 文件到目录。" +
                "action=extract 从 APK 提取所有 classes*.dex；" +
                "action=list 列出 APK 中的 DEX 条目。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("description", "操作类型: extract（默认，提取 DEX）| list（列出 DEX 条目）")
                    put("enum", JsonArray(listOf(
                        JsonPrimitive("extract"), JsonPrimitive("list")
                    )))
                })
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "APK 文件绝对路径")
                })
                put("filePath", buildJsonObject {
                    put("type", "string")
                    put("description", "path 的别名")
                })
                put("output", buildJsonObject {
                    put("type", "string")
                    put("description", "输出目录路径（action=extract，可选，默认自动生成）")
                })
                put("dex", buildJsonObject {
                    put("type", "string")
                    put("description", "指定要提取的 DEX 条目名（如 classes2.dex，可选，默认提取全部）")
                })
            })
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return errorResult("Missing arguments")
        val action = a.get("action")?.jsonPrimitive?.content?.ifBlank { "extract" } ?: "extract"
        val inputPath = a.get("path")?.jsonPrimitive?.content?.ifBlank { a.get("filePath")?.jsonPrimitive?.content.orEmpty() }.orEmpty()
        if (inputPath.isBlank()) return errorResult("Missing required parameter: path")
        val input = File(inputPath)
        if (!input.isFile) return errorResult("File not found: $inputPath")

        return try {
            ZipFile(input).use { zip ->
                val dexEntries = zip.entries().asSequence()
                    .filter { !it.isDirectory && it.name.matches(Regex("^classes(?:[2-9][0-9]*)?\\.dex$")) }
                    .toList()

                if (action == "list") {
                    val sb = StringBuilder()
                    sb.appendLine("APK: ${input.name}")
                    sb.appendLine("DEX 文件数: ${dexEntries.size}")
                    dexEntries.forEachIndexed { i, e ->
                        sb.appendLine("${i + 1}. ${e.name} (${e.size} bytes)")
                    }
                    McpToolResult(content = listOf(McpContent(type = "text", text = sb.toString())))
                } else {
                    val outDir = a.get("output")?.jsonPrimitive?.content?.let { File(it) }
                        ?: File(BunApp.instance.filesDir, "dex-dump/${input.name.hashCode().toString(16)}")
                    outDir.mkdirs()

                    val targetDex = a.get("dex")?.jsonPrimitive?.content?.ifBlank { null }
                    val toExtract = if (targetDex != null) dexEntries.filter { it.name == targetDex } else dexEntries

                    val sb = StringBuilder()
                    sb.appendLine("提取 DEX 到: ${outDir.absolutePath}")
                    toExtract.forEach { entry ->
                        val file = File(outDir, entry.name)
                        zip.getInputStream(entry).use { input ->
                            file.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                        sb.appendLine("  ${entry.name} -> ${file.absolutePath} (${file.length()} bytes)")
                    }
                    sb.appendLine("共提取 ${toExtract.size} 个 DEX 文件")
                    McpToolResult(content = listOf(McpContent(type = "text", text = sb.toString())))
                }
            }
        } catch (e: Exception) {
            errorResult("dex_dump error: ${e.message}")
        }
    }

    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}