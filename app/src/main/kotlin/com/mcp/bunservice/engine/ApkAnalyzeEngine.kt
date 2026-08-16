package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * apk_analyze — 独立解析本地 APK。
 *
 * 使用 java.util.zip 读取 ZIP 条目，识别 ABI、SO、DEX、Manifest、签名文件。
 * 不依赖外部 APK MCP，适合快速 APK 结构分析。
 */
class ApkAnalyzeEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "apk_analyze",
        description = "独立解析本地 APK：ZIP 条目、Manifest 格式、DEX 头、ABI/SO、资源与 v1 签名文件；不依赖外部 APK MCP。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "APK 文件路径，支持 ~ 展开。")
                })
                put("entryLimit", buildJsonObject {
                    put("type", "integer")
                    put("description", "最大 ZIP 条目数，1..5000，默认 500。超出会标记 truncated。")
                })
            })
            put("required", kotlinx.serialization.json.JsonArray(
                listOf(kotlinx.serialization.json.JsonPrimitive("path"))
            ))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val path = FileUtils.extractString(arguments?.get("path")).ifBlank {
            FileUtils.extractString(arguments?.get("filePath"))
        }
        if (path.isEmpty()) {
            return errorResult("缺少 path 参数")
        }

        val entryLimit = FileUtils.extractInt(arguments?.get("entryLimit"), 500).coerceIn(1, 5000)

        return try {
            val result = WorkspaceManager.analyzeApk(path, entryLimit)

            val soListText = if (result.soFiles.isEmpty()) {
                "(无)"
            } else {
                result.soFiles.joinToString("\n") { "  $it" }
            }

            val abiText = if (result.abiList.isEmpty()) {
                "(无 native 库)"
            } else {
                result.abiList.joinToString(", ")
            }

            val content = buildString {
                appendLine("APK 分析: ${result.fileName}")
                appendLine("──────────────────────────────")
                appendLine("文件大小: ${FileUtils.formatSize(result.fileSize)}")
                appendLine("ZIP 条目: ${result.entryCount}${if (result.truncated) " (已截断, 上限 $entryLimit)" else ""}")
                appendLine("DEX 数量: ${result.dexCount}")
                appendLine("ABI: $abiText")
                appendLine("SO 文件 (${result.soFiles.size}):")
                appendLine(soListText)
                appendLine("Manifest: ${if (result.manifestPresent) "✓ 存在" else "✗ 缺失"}")
                appendLine("v1 签名: ${if (result.signatureV1) "✓ 存在" else "✗ 无"}")
            }.trimEnd()

            okResult(FileUtils.formatMixedOutput(content, buildJsonObject {
                put("fileName", result.fileName)
                put("fileSize", result.fileSize)
                put("entryCount", result.entryCount)
                put("truncated", result.truncated)
                put("dexCount", result.dexCount)
                put("abiList", kotlinx.serialization.json.JsonArray(result.abiList.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                put("soCount", result.soFiles.size)
                put("manifestPresent", result.manifestPresent)
                put("signatureV1", result.signatureV1)
            }))
        } catch (e: Exception) {
            errorResult("APK 分析失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}