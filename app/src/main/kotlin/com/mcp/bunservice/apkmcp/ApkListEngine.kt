package com.mcp.bunservice.apkmcp

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * mt_apk_list — 列出打开的 APK 工作区内容。
 * 支持 view=zip_entries / dex_classes / resource_table
 */
class ApkListEngine : ToolEngine {

    override val tool = McpTool(
        name = "mt_apk_list",
        description = "列出打开的 APK 工作区中的内容：ZIP 文件条目、DEX 类或资源表条目。",
        inputSchema = JsonObject(mapOf(
            "type" to JsonPrimitive("object"),
            "properties" to JsonObject(mapOf(
                "workspaceId" to JsonObject(mapOf(
                    "type" to JsonPrimitive("string"),
                    "description" to JsonPrimitive("工作区 ID"),
                )),
                "view" to JsonObject(mapOf(
                    "type" to JsonPrimitive("string"),
                    "description" to JsonPrimitive("视图：zip_entries | dex_classes | resource_table"),
                )),
                "prefix" to JsonObject(mapOf(
                    "type" to JsonPrimitive("string"),
                    "description" to JsonPrimitive("过滤前缀"),
                )),
                "limit" to JsonObject(mapOf(
                    "type" to JsonPrimitive("integer"),
                    "description" to JsonPrimitive("最大返回数"),
                )),
            )),
            "required" to JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("view"))),
        )),
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return error("Missing arguments")
        val wsId = a.get("workspaceId")?.jsonPrimitive?.content
            ?: return error("Missing workspaceId")
        val view = a.get("view")?.jsonPrimitive?.content ?: "zip_entries"
        val prefix = a.get("prefix")?.jsonPrimitive?.content ?: ""
        val limit = a.get("limit")?.jsonPrimitive?.content?.toIntOrNull() ?: 200

        val zip = ApkWorkspaceRegistry.useZip(wsId) ?: return error("Workspace not found or closed: $wsId")

        return try {
            when (view) {
                "zip_entries" -> listZipEntries(zip, prefix, limit)
                "dex_classes" -> listDexClasses(zip, prefix, limit)
                "resource_table" -> listResourceTable(zip, prefix, limit)
                else -> error("Invalid view: $view. Supported: zip_entries, dex_classes, resource_table")
            }
        } catch (e: Exception) {
            error("Error: ${e.message}")
        }
    }

    private fun listZipEntries(zip: java.util.zip.ZipFile, prefix: String, limit: Int): McpToolResult {
        val sb = StringBuilder()
        sb.appendLine("ZIP 条目 (prefix=$prefix, limit=$limit):")
        var count = 0
        zip.entries().asSequence().forEach { entry ->
            if (count >= limit) return@forEach
            if (entry.name.contains(prefix)) {
                val dir = if (entry.isDirectory) "[DIR] " else ""
                sb.appendLine("  $dir${entry.name} (${entry.size} bytes)")
                count++
            }
        }
        if (count == 0) sb.appendLine("  无匹配条目")
        sb.appendLine("共 $count 个")
        return McpToolResult(listOf(McpContent("text", sb.toString().trimEnd())))
    }

    private fun listDexClasses(zip: java.util.zip.ZipFile, prefix: String, limit: Int): McpToolResult {
        val sb = StringBuilder()
        sb.appendLine("DEX 类 (prefix=$prefix, limit=$limit):")
        var count = 0
        zip.entries().asSequence().filter { it.name.endsWith(".dex") }.forEach { dexEntry ->
            if (count >= limit) return@forEach
            try {
                val data = zip.getInputStream(dexEntry).readBytes()
                val parser = DexParser(data)
                val classes = parser.getClasses()
                for (cls in classes) {
                    if (count >= limit) break
                    if (cls.descriptor.contains(prefix)) {
                        sb.appendLine("  ${cls.descriptor}")
                        count++
                    }
                }
            } catch (_: Exception) { }
        }
        if (count == 0) sb.appendLine("  无匹配类")
        sb.appendLine("共 $count 个")
        return McpToolResult(listOf(McpContent("text", sb.toString().trimEnd())))
    }

    private fun listResourceTable(zip: java.util.zip.ZipFile, prefix: String, limit: Int): McpToolResult {
        val sb = StringBuilder()
        sb.appendLine("资源表 (prefix=$prefix, limit=$limit):")
        try {
            val entry = zip.getEntry("resources.arsc")
            if (entry == null) {
                sb.appendLine("  未找到 resources.arsc")
                return McpToolResult(listOf(McpContent("text", sb.toString().trimEnd())))
            }
            val data = zip.getInputStream(entry).readBytes()
            val parser = ArscParser(data)
            val entries = parser.extractEntries()
            var count = 0
            for (res in entries) {
                if (count >= limit) break
                if (res.name.contains(prefix) || res.value.contains(prefix)) {
                    sb.appendLine("  ${res.name} = ${res.value}")
                    count++
                }
            }
            if (count == 0) sb.appendLine("  无匹配资源")
            sb.appendLine("共 $count 个")
        } catch (e: Exception) {
            sb.appendLine("  解析错误: ${e.message}")
        }
        return McpToolResult(listOf(McpContent("text", sb.toString().trimEnd())))
    }

    private fun error(msg: String) = McpToolResult(
        listOf(McpContent("text", msg)), true
    )
}