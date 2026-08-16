package com.mcp.bunservice.dexmodule

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import com.reandroid.apk.ApkModule
import kotlinx.serialization.json.*
import java.io.File

/**
 * apk_decode — APK 资源/清单解析（ARSCLib，aapt 无关）。
 * 解析 APK 的 AndroidManifest.xml、资源表等基本信息。
 */
class ApkDecodeEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "apk_decode",
        description = "【APK 资源/清单解析】用 ARSCLib 解析 APK 的 AndroidManifest 和资源表（aapt 无关）。" +
                "返回包名、版本、权限、资源文件清单等。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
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
                    put("description", "输出目录路径（可选，默认不写文件只返回文本）")
                })
                put("pretty", buildJsonObject {
                    put("type", "boolean")
                    put("description", "是否格式化输出（默认 true）")
                })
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
            val apk = ApkModule.loadApkFile(input)
            val manifest = apk.androidManifest

            val sb = StringBuilder()
            sb.appendLine("=== AndroidManifest ===")
            runCatching { sb.appendLine("包名: ${manifest.packageName}") }
            runCatching { sb.appendLine("版本: ${manifest.versionName} (${manifest.versionCode})") }
            runCatching { sb.appendLine("minSdk: ${manifest.minSdkVersion}, targetSdk: ${manifest.targetSdkVersion}") }
            runCatching { sb.appendLine("主 Activity: ${manifest.mainActivityClassName}") }
            sb.appendLine()

            runCatching {
                sb.appendLine("=== 权限 (${manifest.usesPermissions.size}) ===")
                manifest.usesPermissions.forEach { sb.appendLine("  $it") }
                sb.appendLine()
            }

            // 资源文件清单
            runCatching {
                val resFiles = apk.listResFiles()
                sb.appendLine("=== 资源文件 (${resFiles.size}) ===")
                resFiles.take(100).forEach { sb.appendLine("  ${it.filePath}") }
                if (resFiles.size > 100) sb.appendLine("  ... 还有 ${resFiles.size - 100} 个")
                sb.appendLine()
            }

            // 可选的输出目录写文件
            val output = a.get("output")?.jsonPrimitive?.content?.let { File(it) }
            if (output != null) {
                output.parentFile?.mkdirs()
                output.writeText(sb.toString())
                sb.appendLine("\n已写入: ${output.absolutePath}")
            }

            McpToolResult(content = listOf(McpContent(type = "text", text = sb.toString())))
        } catch (e: Exception) {
            errorResult("apk_decode error: ${e.message}")
        }
    }

    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}