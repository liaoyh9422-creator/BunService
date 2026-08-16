package com.mcp.bunservice.dexmodule

import com.mcp.bunservice.BunApp
import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import jadx.api.JadxArgs
import jadx.api.JadxDecompiler
import jadx.api.impl.NoOpCodeCache
import jadx.api.impl.SimpleCodeWriter
import jadx.core.plugins.files.IJadxFilesGetter
import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Path

class JadxDecompileEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "jadx_decompile",
        description = "【DEX→Java 反编译】用 jadx 把 APK/DEX/JAR 反编译成可读 Java 源码。" +
                "action=save 导出全部到目录；action=class 反编译单个类直接返回源码；action=list 列出所有类名。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("description", "操作类型: save（默认导出全部）| class（单类反编译）| list（列出类名）")
                    put("enum", JsonArray(listOf(JsonPrimitive("save"), JsonPrimitive("class"), JsonPrimitive("list"))))
                })
                put("path", buildJsonObject { put("type", "string"); put("description", "APK/DEX/JAR 文件绝对路径") })
                put("filePath", buildJsonObject { put("type", "string"); put("description", "path 的别名") })
                put("className", buildJsonObject { put("type", "string"); put("description", "完整类名（action=class），如 com.example.Foo") })
                put("limit", buildJsonObject { put("type", "integer"); put("description", "最多返回的类名数量（action=list，默认 500）") })
            })
        }
    )

    private fun buildArgs(input: File, outDir: File, appCache: File): JadxArgs {
        return JadxArgs().apply {
            setInputFile(input)
            this.outDir = outDir
            codeWriterProvider = java.util.function.Function { SimpleCodeWriter(it) }
            codeCache = NoOpCodeCache()
            setCfgOutput(false)
            setShowInconsistentCode(false)
            setThreadsCount(1)
            setFilesGetter(object : IJadxFilesGetter {
                override fun getConfigDir(): Path = File(appCache, "jadx-config").apply { mkdirs() }.toPath()
                override fun getCacheDir(): Path = File(appCache, "jadx-cache").apply { mkdirs() }.toPath()
                override fun getTempDir(): Path = File(appCache, "jadx-tmp").apply { mkdirs() }.toPath()
            })
        }
    }

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return errorResult("Missing arguments")
        val action = a.get("action")?.jsonPrimitive?.content?.ifBlank { "save" } ?: "save"
        val inputPath = a.get("path")?.jsonPrimitive?.content?.ifBlank { a.get("filePath")?.jsonPrimitive?.content.orEmpty() }.orEmpty()
        if (inputPath.isBlank()) return errorResult("缺少参数 path")
        val input = File(inputPath)
        if (!input.isFile) return errorResult("文件不存在: $inputPath")

        return try {
            val appCache = File(BunApp.instance.filesDir, "jadx-cache").apply { mkdirs() }
            val outDir = File(appCache, "out-" + input.name.hashCode().toString(16)).apply { mkdirs() }
            val args = buildArgs(input, outDir, appCache)
            JadxDecompiler(args).use { jadx ->
                jadx.load()
                when (action) {
                    "list" -> {
                        val limit = a.get("limit")?.jsonPrimitive?.content?.toIntOrNull()?.coerceIn(1, 20000) ?: 500
                        val names = jadx.classes.map { it.fullName }.take(limit)
                        val sb = StringBuilder()
                        sb.appendLine("共 ${jadx.classes.size} 个类，显示 ${names.size} 个：")
                        names.forEachIndexed { i, name -> sb.appendLine("${i + 1}. $name") }
                        McpToolResult(content = listOf(McpContent(type = "text", text = sb.toString())))
                    }
                    "class" -> {
                        val className = a.get("className")?.jsonPrimitive?.content ?: return errorResult("缺少参数 className")
                        val cls = jadx.classes.find { it.fullName == className }
                        if (cls == null) return errorResult("类未找到: $className")
                        val code = cls.code
                        val text = if (code != null) code else "(无源码)"
                        McpToolResult(content = listOf(McpContent(type = "text", text = text)))
                    }
                    else -> {
                        jadx.classes.forEach { runCatching { it.decompile() } }
                        val total = jadx.classes.size
                        val text = "反编译完成！输出目录: ${outDir.absolutePath}\n共 $total 个类"
                        McpToolResult(content = listOf(McpContent(type = "text", text = text)))
                    }
                }
            }
        } catch (e: OutOfMemoryError) {
            errorResult("内存不足！文件过大 (${input.length() / 1024 / 1024}MB)。请用 dex_dump 提取单个 DEX 后单独反编译。")
        } catch (e: Exception) {
            errorResult("jadx error: ${e.message}")
        }
    }

    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}
