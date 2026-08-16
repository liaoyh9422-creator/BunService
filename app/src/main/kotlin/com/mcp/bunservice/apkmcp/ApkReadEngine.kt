package com.mcp.bunservice.apkmcp

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

class ApkReadTextEngine : ToolEngine {
    override val tool = McpTool(
        name = "mt_apk_read_text",
        description = "读取 APK 工作区中的文本内容：ZIP 文件文本、smali 代码或 AXML 解码文本。",
        inputSchema = JsonObject(mapOf(
            "type" to JsonPrimitive("object"),
            "properties" to JsonObject(mapOf(
                "workspaceId" to JsonObject(mapOf("type" to JsonPrimitive("string"))),
                "locator" to JsonObject(mapOf(
                    "type" to JsonPrimitive("string"),
                    "description" to JsonPrimitive("定位符：zip_entry:路径, axml:路径, dex_class:Lcom/example/Foo;"),
                )),
                "limit" to JsonObject(mapOf("type" to JsonPrimitive("integer"), "description" to JsonPrimitive("行数限制"))),
                "maxChars" to JsonObject(mapOf("type" to JsonPrimitive("integer"), "description" to JsonPrimitive("字符数限制"))),
            )),
            "required" to JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("locator"))),
        )),
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return error("Missing arguments")
        val wsId = a.get("workspaceId")?.jsonPrimitive?.content ?: return error("Missing workspaceId")
        val locator = a.get("locator")?.jsonPrimitive?.content ?: return error("Missing locator")
        val maxChars = a.get("maxChars")?.jsonPrimitive?.content?.toIntOrNull() ?: 49152

        val zip = ApkWorkspaceRegistry.useZip(wsId) ?: return error("Workspace not found or closed: $wsId")

        return try {
            when {
                locator.startsWith("zip_entry:") -> {
                    val path = locator.removePrefix("zip_entry:")
                    val entry = zip.getEntry(path) ?: return error("ZIP entry not found: $path")
                    if (entry.isDirectory) return error("$path is a directory")
                    val data = zip.getInputStream(entry).readBytes()
                    val text = if (isBinaryData(data)) {
                        "(NOT_TEXT_ENTRY) 二进制文件，使用 mt_apk_read_zip_bytes 查看原始字节"
                    } else {
                        data.decodeToString().take(maxChars)
                    }
                    success(text)
                }

                locator.startsWith("axml:") -> {
                    val path = locator.removePrefix("axml:")
                    val entry = zip.getEntry(path) ?: return error("AXML entry not found: $path")
                    val data = zip.getInputStream(entry).readBytes()
                    // 使用增强版 extractText() 解析标签和属性
                    val text = try {
                        AxmlParser(data).extractText()
                    } catch (_: Exception) { "(AXML parse failed)" }
                    success(text.take(maxChars))
                }

                locator.startsWith("dex_class:") -> {
                    val descriptor = locator.removePrefix("dex_class:")
                    val sb = StringBuilder()
                    zip.entries().asSequence().filter { it.name.endsWith(".dex") }.forEach { dexEntry ->
                        val data = zip.getInputStream(dexEntry).readBytes()
                        val parser = DexParser(data)
                        val classes = parser.getClasses()
                        for (cls in classes) {
                            if (cls.descriptor == descriptor) {
                                sb.appendLine("// 类: ${cls.descriptor}")
                                sb.appendLine("// accessFlags: 0x${cls.accessFlags.toString(16)}")
                                val methods = parser.searchMethods("")
                                for ((c, m, _) in methods) {
                                    if (c == descriptor) {
                                        sb.appendLine("  .method $m")
                                    }
                                }
                            }
                        }
                    }
                    if (sb.isEmpty()) return error("Class not found: $descriptor")
                    success(sb.toString().trimEnd().take(maxChars))
                }

                locator.startsWith("dex_method:") -> {
                    val methodRef = locator.removePrefix("dex_method:")
                    val cls = methodRef.substringBefore("->")
                    val method = methodRef.substringAfter("->")
                    val sb = StringBuilder()
                    zip.entries().asSequence().filter { it.name.endsWith(".dex") }.forEach { dexEntry ->
                        val data = zip.getInputStream(dexEntry).readBytes()
                        val parser = DexParser(data)
                        val classes = parser.getClasses()
                        for (c in classes) {
                            if (c.descriptor == cls) {
                                val methods = parser.searchMethods(method.substringBefore("("))
                                for ((cl, mn, _) in methods) {
                                    if (cl == cls && mn == method.substringBefore("(")) {
                                        sb.appendLine("// $cls -> $method")
                                        sb.appendLine("  .method $mn")
                                    }
                                }
                            }
                        }
                    }
                    if (sb.isEmpty()) return error("Method not found: $locator")
                    success(sb.toString().trimEnd().take(maxChars))
                }

                else -> error("Invalid locator format. Use zip_entry:, axml:, dex_class:, or dex_method:")
            }
        } catch (e: Exception) {
            error("Error: ${e.message}")
        }
    }

    private fun isBinaryData(data: ByteArray): Boolean {
        var binaryCount = 0
        for (i in 0 until minOf(data.size, 4096)) {
            val b = data[i].toInt() and 0xFF
            if (b == 0) return true
            if (b < 32 && b != 9 && b != 10 && b != 13) binaryCount++
        }
        return binaryCount > 32
    }

    private fun success(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun error(msg: String) = McpToolResult(listOf(McpContent("text", msg)), true)
}

class ApkReadZipBytesEngine : ToolEngine {
    override val tool = McpTool(
        name = "mt_apk_read_zip_bytes",
        description = "读取 ZIP 条目的原始字节（十六进制格式）。适用于非文本文件。",
        inputSchema = JsonObject(mapOf(
            "type" to JsonPrimitive("object"),
            "properties" to JsonObject(mapOf(
                "workspaceId" to JsonPrimitive("string"),
                "locator" to JsonPrimitive("string"),
                "byteOffset" to JsonPrimitive("0"),
                "maxBytes" to JsonPrimitive("256"),
            )),
            "required" to JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("locator"))),
        )),
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return error("Missing arguments")
        val wsId = a.get("workspaceId")?.jsonPrimitive?.content ?: return error("Missing workspaceId")
        val locator = a.get("locator")?.jsonPrimitive?.content ?: return error("Missing locator")
        val byteOffset = a.get("byteOffset")?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        val maxBytes = a.get("maxBytes")?.jsonPrimitive?.content?.toIntOrNull() ?: 256

        if (!locator.startsWith("zip_entry:")) return error("Only zip_entry: locators supported")
        val path = locator.removePrefix("zip_entry:")

        val zip = ApkWorkspaceRegistry.useZip(wsId) ?: return error("Workspace not found")
        val entry = zip.getEntry(path) ?: return error("Entry not found: $path")
        val data = zip.getInputStream(entry).readBytes()

        val sb = StringBuilder()
        sb.appendLine("Hex dump of $path (offset=$byteOffset, size=${data.size} bytes):")
        val end = minOf(byteOffset + maxBytes, data.size)
        for (i in byteOffset until end step 16) {
            val hex = (i until minOf(i + 16, data.size)).joinToString(" ") { "%02x".format(data[it]) }
            val ascii = (i until minOf(i + 16, data.size)).joinToString("") {
                val c = data[it].toInt() and 0xFF
                if (c in 32..126) c.toChar().toString() else "."
            }
            sb.appendLine("  %04x: %-48s %s".format(i, hex, ascii))
        }
        return McpToolResult(listOf(McpContent("text", sb.toString().trimEnd())))
    }

    private fun error(msg: String) = McpToolResult(listOf(McpContent("text", msg)), true)
}

class ApkReadResourceEngine : ToolEngine {
    override val tool = McpTool(
        name = "mt_apk_read_resource",
        description = "读取 resources.arsc 中的资源值。",
        inputSchema = JsonObject(mapOf(
            "type" to JsonPrimitive("object"),
            "properties" to JsonObject(mapOf(
                "workspaceId" to JsonPrimitive("string"),
            )),
            "required" to JsonArray(listOf(JsonPrimitive("workspaceId"))),
        )),
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = arguments?.get("workspaceId")?.jsonPrimitive?.content ?: return error("Missing workspaceId")
        val zip = ApkWorkspaceRegistry.useZip(wsId) ?: return error("Workspace not found")

        val entry = zip.getEntry("resources.arsc") ?: return error("resources.arsc not found")
        val data = zip.getInputStream(entry).readBytes()
        val parser = ArscParser(data)
        val allEntries = parser.extractEntries()

        val sb = StringBuilder()
        sb.appendLine("资源表 (${allEntries.size} 项):")
        allEntries.forEach { res ->
            sb.appendLine("  ${res.name} = ${res.value}")
        }
        return McpToolResult(listOf(McpContent("text", sb.toString().trimEnd())))
    }

    private fun error(msg: String) = McpToolResult(listOf(McpContent("text", msg)), true)
}