package com.mcp.bunservice.apkmcp

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import kotlinx.serialization.json.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * mt_apk_xref_dex — DEX 交叉引用查询（方法调用者、字段引用者）。
 */
class ApkXrefDexEngine : ToolEngine {
    override val tool = McpTool(
        name = "mt_apk_xref_dex",
        description = "查询 DEX 中方法/字段的交叉引用（谁调用了这个方法、谁引用了这个字段）。",
        inputSchema = JsonObject(mapOf(
            "type" to JsonPrimitive("object"),
            "properties" to JsonObject(mapOf(
                "workspaceId" to JsonObject(mapOf("type" to JsonPrimitive("string"))),
                "locator" to JsonObject(mapOf("type" to JsonPrimitive("string"), "description" to JsonPrimitive("dex_method:Lcom/example/Foo;->bar()V 或 dex_field:Lcom/example/Foo;->field:Z"))),
                "limit" to JsonObject(mapOf("type" to JsonPrimitive("integer"))),
            )),
            "required" to JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("locator"))),
        )),
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return error("Missing arguments")
        val wsId = a.get("workspaceId")?.jsonPrimitive?.content ?: return error("Missing workspaceId")
        val locator = a.get("locator")?.jsonPrimitive?.content ?: return error("Missing locator")
        val limit = a.get("limit")?.jsonPrimitive?.content?.toIntOrNull() ?: 50
        val zip = ApkWorkspaceRegistry.useZip(wsId) ?: return error("Workspace not found")

        val sb = StringBuilder()
        sb.appendLine("交叉引用: $locator")

        val isMethod = locator.startsWith("dex_method:")
        val isField = locator.startsWith("dex_field:")
        if (!isMethod && !isField) return error("Use dex_method: or dex_field: prefix")

        val ref = if (isMethod) locator.removePrefix("dex_method:") else locator.removePrefix("dex_field:")
        val cls = ref.substringBefore("->")
        val targetName = ref.substringAfter("->").substringBefore("(").substringBefore(":")

        // 遍历所有 DEX 查找目标索引
        var targetIdx = -1
        val dexEntries = zip.entries().asSequence().filter { it.name.endsWith(".dex") }.toList()
        for (dexEntry in dexEntries) {
            if (targetIdx >= 0) break
            try {
                val data = zip.getInputStream(dexEntry).readBytes()
                val parser = DexParser(data)
                val h = parser.header
                val count = if (isMethod) h.methodIdsSize else h.fieldIdsSize
                val offBase = if (isMethod) h.methodIdsOff else h.fieldIdsOff
                for (i in 0 until count) {
                    val off = offBase + i * 8
                    val classIdx = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getShort(off).toInt() and 0xFFFF
                    val nameIdx = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt(off + 4)
                    val c = parser.getTypeDescriptor(classIdx)
                    val n = parser.getString(nameIdx)
                    if (c == cls && n == targetName) { targetIdx = i; break }
                }
            } catch (_: Exception) { }
        }

        if (targetIdx < 0) return error("${if (isMethod) "Method" else "Field"} not found: $locator")

        // 查找所有引用者
        var count = 0
        for (dexEntry in dexEntries) {
            if (count >= limit) break
            try {
                val parser = DexParser(zip.getInputStream(dexEntry).readBytes())
                val refs = if (isMethod) parser.findMethodReferences(targetIdx) else parser.findFieldReferences(targetIdx)
                for (r in refs) {
                    if (count >= limit) break
                    val callerClass = when (r) {
                        is DexParser.MethodRef -> r.callerClass
                        is DexParser.FieldRef -> r.callerClass
                        else -> "?"
                    }
                    val callerMethod = when (r) {
                        is DexParser.MethodRef -> r.callerMethod
                        is DexParser.FieldRef -> r.callerMethod
                        else -> "?"
                    }
                    sb.appendLine("  [${dexEntry.name}] $callerClass -> $callerMethod")
                    count++
                }
            } catch (_: Exception) { }
        }
        if (count == 0) sb.appendLine("  无引用者")
        sb.appendLine("共 $count 个")
        return McpToolResult(listOf(McpContent("text", sb.toString().trimEnd())))
    }

    private fun error(msg: String) = McpToolResult(listOf(McpContent("text", msg)), true)
}