package com.mcp.bunservice.apkmcp

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

class ApkSearchEngine : ToolEngine {

    override val tool = McpTool(
        name = "mt_apk_search",
        description = "在 APK 工作区中搜索 ZIP 文件路径、DEX 字符串、方法名、资源名等。",
        inputSchema = JsonObject(mapOf(
            "type" to JsonPrimitive("object"),
            "properties" to JsonObject(mapOf(
                "workspaceId" to JsonObject(mapOf("type" to JsonPrimitive("string"))),
                "target" to JsonObject(mapOf(
                    "type" to JsonPrimitive("string"),
                    "description" to JsonPrimitive("搜索目标: overview | files | dex_strings | dex_names | resource_table_names | smali"),
                )),
                "query" to JsonObject(mapOf("type" to JsonPrimitive("string"))),
                "prefix" to JsonObject(mapOf("type" to JsonPrimitive("string"))),
                "limit" to JsonObject(mapOf("type" to JsonPrimitive("integer"))),
                "caseSensitive" to JsonObject(mapOf("type" to JsonPrimitive("boolean"))),
            )),
            "required" to JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("target"), JsonPrimitive("query"))),
        )),
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return error("Missing arguments")
        val wsId = a.get("workspaceId")?.jsonPrimitive?.content ?: return error("Missing workspaceId")
        val target = a.get("target")?.jsonPrimitive?.content ?: "overview"
        val query = a.get("query")?.jsonPrimitive?.content ?: return error("Missing query")
        val prefix = a.get("prefix")?.jsonPrimitive?.content ?: ""
        val limit = a.get("limit")?.jsonPrimitive?.content?.toIntOrNull() ?: 50
        val caseSensitive = a.get("caseSensitive")?.jsonPrimitive?.content?.toBoolean() ?: false

        val zip = ApkWorkspaceRegistry.useZip(wsId) ?: return error("Workspace not found")
        val sb = StringBuilder()
        var count = 0

        return try {
            when (target) {
                "overview" -> {
                    sb.appendLine("全局搜索 \"$query\":")
                    zip.entries().asSequence().forEach { entry ->
                        if (count >= limit) return@forEach
                        if (entry.name.contains(query, ignoreCase = !caseSensitive)) {
                            sb.appendLine("  [ZIP] ${entry.name}")
                            count++
                        }
                    }
                    zip.entries().asSequence().filter { it.name.endsWith(".dex") }.forEach { dexEntry ->
                        if (count >= limit) return@forEach
                        try {
                            val data = zip.getInputStream(dexEntry).readBytes()
                            val parser = DexParser(data)
                            val results = parser.searchStrings(query, caseSensitive)
                            for ((idx, str) in results) {
                                if (count >= limit) break
                                sb.appendLine("  [DEX:${dexEntry.name}] #$idx: $str")
                                count++
                            }
                        } catch (_: Exception) { }
                    }
                    if (count == 0) sb.appendLine("  无匹配结果")
                    sb.appendLine("共 $count 个")
                }

                "files" -> {
                    sb.appendLine("搜索文件路径 \"$query\" (prefix=$prefix):")
                    zip.entries().asSequence().forEach { entry ->
                        if (count >= limit) return@forEach
                        if (entry.name.contains(prefix) && entry.name.contains(query, ignoreCase = !caseSensitive)) {
                            sb.appendLine("  ${entry.name} (${entry.size} bytes)")
                            count++
                        }
                    }
                    if (count == 0) sb.appendLine("  无匹配文件")
                    sb.appendLine("共 $count 个")
                }

                "dex_strings" -> {
                    sb.appendLine("DEX 字符串搜索 \"$query\" (prefix=$prefix):")
                    zip.entries().asSequence().filter { it.name.endsWith(".dex") }.forEach { dexEntry ->
                        if (count >= limit) return@forEach
                        try {
                            val data = zip.getInputStream(dexEntry).readBytes()
                            val parser = DexParser(data)
                            val results = parser.searchStrings(query, caseSensitive)
                            for ((idx, str) in results) {
                                if (count >= limit) break
                                if (str.contains(prefix)) {
                                    sb.appendLine("  [${dexEntry.name}] $str")
                                    count++
                                }
                            }
                        } catch (_: Exception) { }
                    }
                    if (count == 0) sb.appendLine("  无匹配字符串")
                    sb.appendLine("共 $count 个")
                }

                "dex_names" -> {
                    sb.appendLine("DEX 方法名搜索 \"$query\" (prefix=$prefix):")
                    zip.entries().asSequence().filter { it.name.endsWith(".dex") }.forEach { dexEntry ->
                        if (count >= limit) return@forEach
                        try {
                            val data = zip.getInputStream(dexEntry).readBytes()
                            val parser = DexParser(data)
                            val methods = parser.searchMethods(query)
                            for ((cls, method, _) in methods) {
                                if (count >= limit) break
                                if (cls.contains(prefix)) {
                                    sb.appendLine("  [${dexEntry.name}] $cls -> $method")
                                    count++
                                }
                            }
                        } catch (_: Exception) { }
                    }
                    if (count == 0) sb.appendLine("  无匹配方法")
                    sb.appendLine("共 $count 个")
                }

                "resource_table_names" -> {
                    sb.appendLine("资源名搜索 \"$query\" (prefix=$prefix):")
                    try {
                        val entry = zip.getEntry("resources.arsc")
                        if (entry != null) {
                            val data = zip.getInputStream(entry).readBytes()
                            val parser = ArscParser(data)
                            val entries = parser.extractEntries()
                            for (res in entries) {
                                if (count >= limit) break
                                if (res.name.contains(query, ignoreCase = !caseSensitive) ||
                                    res.value.contains(query, ignoreCase = !caseSensitive)) {
                                    sb.appendLine("  ${res.name} = ${res.value}")
                                    count++
                                }
                            }
                        }
                    } catch (e: Exception) {
                        sb.appendLine("  解析错误: ${e.message}")
                    }
                    if (count == 0) sb.appendLine("  无匹配资源")
                    sb.appendLine("共 $count 个")
                }

                "smali" -> {
                    sb.appendLine("Smali 搜索 \"$query\" (在 DEX 字符串中搜索):")
                    zip.entries().asSequence().filter { it.name.endsWith(".dex") }.forEach { dexEntry ->
                        if (count >= limit) return@forEach
                        try {
                            val data = zip.getInputStream(dexEntry).readBytes()
                            val parser = DexParser(data)
                            val results = parser.searchStrings(query, caseSensitive)
                            for ((idx, str) in results) {
                                if (count >= limit) break
                                if (str.length > 3) {
                                    sb.appendLine("  [${dexEntry.name}] $str")
                                    count++
                                }
                            }
                        } catch (_: Exception) { }
                    }
                    if (count == 0) sb.appendLine("  无匹配内容")
                    sb.appendLine("共 $count 个")
                }

                else -> return error("Unsupported target: $target")
            }

            McpToolResult(listOf(McpContent("text", sb.toString().trimEnd())))
        } catch (e: Exception) {
            error("Error: ${e.message}")
        }
    }

    private fun error(msg: String) = McpToolResult(listOf(McpContent("text", msg)), true)
}