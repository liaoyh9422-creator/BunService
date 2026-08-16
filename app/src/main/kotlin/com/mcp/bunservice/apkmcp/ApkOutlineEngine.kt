package com.mcp.bunservice.apkmcp

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import kotlinx.serialization.json.*

/**
 * mt_apk_outline_class — 查看 DEX 类的详细结构（字段、方法、原型）。
 */
class ApkOutlineClassEngine : ToolEngine {
    override val tool = McpTool(
        name = "mt_apk_outline_class",
        description = "查看 DEX 类的字段、方法、原型等详细信息。",
        inputSchema = JsonObject(mapOf(
            "type" to JsonPrimitive("object"),
            "properties" to JsonObject(mapOf(
                "workspaceId" to JsonObject(mapOf("type" to JsonPrimitive("string"))),
                "locator" to JsonObject(mapOf("type" to JsonPrimitive("string"), "description" to JsonPrimitive("如 dex_class:Lcom/example/Foo;"))),
                "limit" to JsonObject(mapOf("type" to JsonPrimitive("integer"))),
            )),
            "required" to JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("locator"))),
        )),
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return error("Missing arguments")
        val wsId = a.get("workspaceId")?.jsonPrimitive?.content ?: return error("Missing workspaceId")
        val locator = a.get("locator")?.jsonPrimitive?.content ?: return error("Missing locator")
        val limit = a.get("limit")?.jsonPrimitive?.content?.toIntOrNull() ?: 200
        if (!locator.startsWith("dex_class:")) return error("Must use dex_class: prefix")
        val descriptor = locator.removePrefix("dex_class:")

        val zip = ApkWorkspaceRegistry.useZip(wsId) ?: return error("Workspace not found")
        val sb = StringBuilder()
        var count = 0

        zip.entries().asSequence().filter { it.name.endsWith(".dex") }.forEach { dexEntry ->
            if (count >= limit) return@forEach
            try {
                val data = zip.getInputStream(dexEntry).readBytes()
                val parser = DexParser(data)
                for (cls in parser.getClasses()) {
                    if (cls.descriptor == descriptor) {
                        sb.appendLine("=== ${cls.descriptor} ===")
                        sb.appendLine("accessFlags: 0x${cls.accessFlags.toString(16)}")
                        if (cls.superclassIdx > 0) {
                            sb.appendLine("superclass: ${parser.getTypeDescriptor(cls.superclassIdx)}")
                        }
                        if (cls.sourceFileIdx > 0) {
                            sb.appendLine("sourceFile: ${parser.getString(cls.sourceFileIdx)}")
                        }

                        val cd = parser.getClassData(cls.classDataOff)
                        if (cd != null) {
                            if (cd.staticFields.isNotEmpty()) {
                                sb.appendLine("\n-- static fields --")
                                for (f in cd.staticFields) {
                                    sb.appendLine("  ${f.type} ${f.name} (0x${f.accessFlags.toString(16)})")
                                    count++
                                }
                            }
                            if (cd.instanceFields.isNotEmpty()) {
                                sb.appendLine("\n-- instance fields --")
                                for (f in cd.instanceFields) {
                                    sb.appendLine("  ${f.type} ${f.name} (0x${f.accessFlags.toString(16)})")
                                    count++
                                }
                            }
                            if (cd.directMethods.isNotEmpty()) {
                                sb.appendLine("\n-- direct methods --")
                                for (m in cd.directMethods) {
                                    if (count >= limit) break
                                    sb.appendLine("  ${m.name}${m.prototype} (0x${m.accessFlags.toString(16)})")
                                    count++
                                }
                            }
                            if (cd.virtualMethods.isNotEmpty()) {
                                sb.appendLine("\n-- virtual methods --")
                                for (m in cd.virtualMethods) {
                                    if (count >= limit) break
                                    sb.appendLine("  ${m.name}${m.prototype} (0x${m.accessFlags.toString(16)})")
                                    count++
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) { }
        }
        if (sb.isEmpty()) return error("Class not found: $descriptor")
        return McpToolResult(listOf(McpContent("text", sb.toString().trimEnd())))
    }

    private fun error(msg: String) = McpToolResult(listOf(McpContent("text", msg)), true)
}