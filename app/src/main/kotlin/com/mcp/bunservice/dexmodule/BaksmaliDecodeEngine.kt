package com.mcp.bunservice.dexmodule

import com.android.tools.smali.baksmali.Baksmali
import com.android.tools.smali.baksmali.BaksmaliOptions
import com.android.tools.smali.dexlib2.DexFileFactory
import com.android.tools.smali.dexlib2.Opcodes
import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.BunApp
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import kotlinx.serialization.json.*
import java.io.File

class BaksmaliDecodeEngine : ToolEngine {
    override val heavy = true
    override val tool = McpTool(
        name = "baksmali_decode",
        description = "【DEX→smali 反汇编】用 baksmali 把 dex 反汇编成 smali 源码，导出到目录。适合看/改字节码逻辑。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject { put("type", "string"); put("description", "DEX 文件绝对路径（classes.dex 等）") })
                put("filePath", buildJsonObject { put("type", "string"); put("description", "path 的别名") })
                put("output", buildJsonObject { put("type", "string"); put("description", "输出目录路径（可选，默认自动生成到 filesDir/baksmali-out/）") })
                put("apiLevel", buildJsonObject { put("type", "integer"); put("description", "smali api 级别（默认 0=自动检测）") })
            })
        }
    )
    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return errorResult("Missing arguments")
        val inputPath = a.get("path")?.jsonPrimitive?.content?.ifBlank { a.get("filePath")?.jsonPrimitive?.content.orEmpty() }.orEmpty()
        if (inputPath.isBlank()) return errorResult("Missing required parameter: path")
        val input = File(inputPath)
        if (!input.isFile) return errorResult("File not found: $inputPath")
        return try {
            val api = a.get("apiLevel")?.jsonPrimitive?.content?.toIntOrNull() ?: 0
            val opcodes = if (api > 0) Opcodes.forApi(api) else Opcodes.getDefault()
            val dexFile = DexFileFactory.loadDexFile(input, opcodes)
            val baseName = input.nameWithoutExtension.replace(Regex("[^A-Za-z0-9_.-]"), "_")
            val outDir = a.get("output")?.jsonPrimitive?.content?.let { File(it) }
                ?: File(BunApp.instance.filesDir, "baksmali-out/$baseName").apply { if (exists()) deleteRecursively(); mkdirs() }
            if (outDir.exists()) outDir.deleteRecursively()
            outDir.mkdirs()
            val options = BaksmaliOptions()
            val jobs = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
            val okDone = Baksmali.disassembleDexFile(dexFile, outDir, jobs, options)
            val fileCount = outDir.walkTopDown().count { it.isFile && it.extension == "smali" }
            val text = "反汇编完成！\n输入: ${input.absolutePath}\n输出: ${outDir.absolutePath}\nsmali 文件数: $fileCount\n成功: $okDone"
            McpToolResult(content = listOf(McpContent(type = "text", text = text)))
        } catch (e: Exception) {
            errorResult("baksmali error: ${e.message}")
        }
    }
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}
