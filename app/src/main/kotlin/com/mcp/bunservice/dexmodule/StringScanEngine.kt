package com.mcp.bunservice.dexmodule

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import kotlinx.serialization.json.*
import java.io.File
import java.util.zip.ZipFile

/**
 * string_scan — 敏感信息扫描。
 * 从 APK/DEX/SO/任意文件里提取可打印字符串，用正则匹配常见敏感目标。
 * APK 会遍历内部所有条目流式扫描，不一次性加载全部到内存。
 */
class StringScanEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "string_scan",
        description = "【敏感信息扫描】从 APK/DEX/SO/任意文件里提取可打印字符串，" +
                "用正则匹配常见敏感目标：URL/IP/域名/邮箱/JWT/私钥/云 AK-SK/密钥密码等。" +
                "APK 会遍历内部所有条目流式扫描。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "文件或 APK 绝对路径")
                })
                put("filePath", buildJsonObject {
                    put("type", "string")
                    put("description", "path 的别名")
                })
                put("minLen", buildJsonObject {
                    put("type", "integer")
                    put("description", "最小字符串长度（默认 8）")
                })
                put("categories", buildJsonObject {
                    put("type", "string")
                    put("description", "扫描类别，逗号分隔：url,ip,domain,email,jwt,private_key,aksk,secret,all（默认 all）")
                })
                put("limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "每类最多返回条数（默认 50）")
                })
            })
        }
    )

    private val patterns: List<Pair<String, Regex>> = listOf(
        "url" to Regex("""https?://[\w\-.~:/?#\[\]@!$&'()*+,;=%]+""", RegexOption.IGNORE_CASE),
        "ip" to Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b"""),
        "domain" to Regex("""\b(?:[a-zA-Z0-9-]+\.)+[a-zA-Z]{2,}\b"""),
        "email" to Regex("""\b[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}\b"""),
        "jwt" to Regex("""eyJ[a-zA-Z0-9_-]+\.[a-zA-Z0-9_-]+\.[a-zA-Z0-9_-]+"""),
        "private_key" to Regex("""-----BEGIN(?: RSA)? PRIVATE KEY-----"""),
        "aksk" to Regex("""(?:AKIA[0-9A-Z]{16}|accessKey|secretKey|access_key|secret_key)[\s=:'"]+[a-zA-Z0-9+/=]{8,}""", RegexOption.IGNORE_CASE),
        "secret" to Regex("""(?:password|passwd|pwd|secret|token|api_key|apikey)[\s=:'"]+[a-zA-Z0-9_!@#\$%^&*()+=]{8,}""", RegexOption.IGNORE_CASE),
    )

    private fun extractStrings(bytes: ByteArray, minLen: Int): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            if (c in 0x20..0x7E) {
                sb.append(c.toChar())
            } else {
                if (sb.length >= minLen) out.add(sb.toString())
                sb.setLength(0)
            }
        }
        if (sb.length >= minLen) out.add(sb.toString())
        return out
    }

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return errorResult("Missing arguments")
        val inputPath = a.get("path")?.jsonPrimitive?.content?.ifBlank { a.get("filePath")?.jsonPrimitive?.content.orEmpty() }.orEmpty()
        if (inputPath.isBlank()) return errorResult("缺少参数 path")
        val input = File(inputPath)
        if (!input.exists()) return errorResult("路径不存在: $inputPath")

        val minLen = a.get("minLen")?.jsonPrimitive?.content?.toIntOrNull() ?: 8
        val categories = a.get("categories")?.jsonPrimitive?.content?.ifBlank { "all" } ?: "all"
        val limit = a.get("limit")?.jsonPrimitive?.content?.toIntOrNull() ?: 50
        val selectedPatterns = if (categories == "all") patterns
            else patterns.filter { categories.split(",").any { c -> it.first.contains(c.trim(), ignoreCase = true) } }

        return try {
            val matched = mutableMapOf<String, MutableSet<String>>()
            selectedPatterns.forEach { (cat, _) -> matched[cat] = mutableSetOf() }

            val processBytes: (ByteArray) -> Unit = { bytes ->
                val strings = extractStrings(bytes, minLen)
                selectedPatterns.forEach { (cat, regex) ->
                    strings.filter { regex.containsMatchIn(it) }.forEach { matched[cat]?.add(it) }
                }
            }

            if (input.name.endsWith(".apk", ignoreCase = true)) {
                ZipFile(input).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (!entry.isDirectory && entry.size < 5 * 1024 * 1024) {
                            runCatching {
                                zip.getInputStream(entry).use { processBytes(it.readBytes()) }
                            }
                        }
                    }
                }
            } else {
                processBytes(input.readBytes())
            }

            val sb = StringBuilder()
            sb.appendLine("=== 敏感信息扫描结果 ===")
            sb.appendLine("文件: ${input.absolutePath}")
            sb.appendLine()

            selectedPatterns.forEach { (cat, _) ->
                val matches = matched[cat]?.take(limit) ?: emptyList()
                if (matches.isNotEmpty()) {
                    sb.appendLine("[$cat] 找到 ${matches.size} 个：")
                    matches.forEach { sb.appendLine("  $it") }
                    sb.appendLine()
                }
            }

            if (sb.length < 80) sb.appendLine("（未发现敏感信息）")

            McpToolResult(content = listOf(McpContent(type = "text", text = sb.toString())))
        } catch (e: Exception) {
            errorResult("string_scan error: ${e.message}")
        }
    }

    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}