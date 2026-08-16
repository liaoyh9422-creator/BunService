package com.mcp.bunservice.dexmodule

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import kotlinx.serialization.json.*
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindClass
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.enums.StringMatchType
import org.luckypray.dexkit.query.matchers.ClassMatcher
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.io.File

class DexSearchEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "dex_search",
        description = "【DexKit \u53cd\u6df7\u6dc6\u67e5\u627e】\u6df7\u6dc6 App \u91cc\u9760\u7279\u5f81\u53cd\u67e5\u88ab\u6df7\u6dc6\u7684\u771f\u5b9e\u7c7b/\u65b9\u6cd5\u3002" +
                "action=method_by_string \u67e5\u201c\u7528\u4e86\u67d0\u5b57\u7b26\u4e32\u7684\u65b9\u6cd5\u201d\uff08\u6700\u5e38\u7528\uff09\uff1b" +
                "class_by_string \u67e5\u7528\u4e86\u67d0\u5b57\u7b26\u4e32\u7684\u7c7b\uff1bmethod_by_name \u6309\u65b9\u6cd5\u540d\u67e5\uff1bclass_by_name \u6309\u7c7b\u540d\u67e5\u3002",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("description", "\u641c\u7d22\u7c7b\u578b: method_by_string | class_by_string | method_by_name | class_by_name")
                    put("enum", JsonArray(listOf(
                        JsonPrimitive("method_by_string"), JsonPrimitive("class_by_string"),
                        JsonPrimitive("method_by_name"), JsonPrimitive("class_by_name")
                    )))
                })
                put("path", buildJsonObject { put("type", "string"); put("description", "APK \u6587\u4ef6\u7edd\u5bf9\u8def\u5f84") })
                put("filePath", buildJsonObject { put("type", "string"); put("description", "path \u7684\u522b\u540d") })
                put("keyword", buildJsonObject { put("type", "string"); put("description", "\u8981\u67e5\u7684\u5b57\u7b26\u4e32/\u540d\u5b57") })
                put("matchType", buildJsonObject {
                    put("type", "string")
                    put("description", "\u5b57\u7b26\u4e32\u5339\u914d\u65b9\u5f0f: Contains | Equals | StartsWith | EndsWith")
                    put("enum", JsonArray(listOf(JsonPrimitive("Contains"), JsonPrimitive("Equals"), JsonPrimitive("StartsWith"), JsonPrimitive("EndsWith"))))
                })
                put("ignoreCase", buildJsonObject { put("type", "boolean"); put("description", "\u662f\u5426\u5ffd\u7565\u5927\u5c0f\u5199") })
                put("packagePrefix", buildJsonObject { put("type", "string"); put("description", "\u9650\u5b9a\u641c\u7d22\u5305\u540d\u524d\u7f00") })
                put("limit", buildJsonObject { put("type", "integer"); put("description", "\u6700\u591a\u8fd4\u56de\u6761\u6570") })
            })
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return errorResult("Missing arguments")
        val inputPath = a.get("path")?.jsonPrimitive?.content?.ifBlank { a.get("filePath")?.jsonPrimitive?.content.orEmpty() }.orEmpty()
        if (inputPath.isBlank()) return errorResult("\u7f3a\u5c11\u53c2\u6570 path")
        val input = File(inputPath)
        if (!input.isFile) return errorResult("\u6587\u4ef6\u4e0d\u5b58\u5728: $inputPath")

        val keyword = a.get("keyword")?.jsonPrimitive?.content ?: return errorResult("\u7f3a\u5c11\u53c2\u6570 keyword")
        val action = a.get("action")?.jsonPrimitive?.content?.ifBlank { "method_by_string" } ?: "method_by_string"
        val matchType = when (a.get("matchType")?.jsonPrimitive?.content?.ifBlank { "Contains" } ?: "Contains") {
            "Equals" -> StringMatchType.Equals
            "StartsWith" -> StringMatchType.StartsWith
            "EndsWith" -> StringMatchType.EndsWith
            else -> StringMatchType.Contains
        }
        val ignoreCase = a.get("ignoreCase")?.jsonPrimitive?.content?.toBoolean() ?: false
        val pkgPrefix = a.get("packagePrefix")?.jsonPrimitive?.content?.ifBlank { null }
        val limit = a.get("limit")?.jsonPrimitive?.content?.toIntOrNull()?.coerceIn(1, 2000) ?: 100

        return try {
            val bridge = DexKitBridge.create(input.absolutePath)
            if (bridge == null) {
                return errorResult("DexKit \u521d\u59cb\u5316\u5931\u8d25\u3002\u8bf7\u786e\u4fdd dexkit:2.0.4 \u4f9d\u8d56\u5df2\u6b63\u786e\u5f15\u5165\u3002")
            }
            bridge.use { dex ->
                val sb = StringBuilder()
                when (action) {
                    "method_by_string" -> {
                        val find = FindMethod.create().apply {
                            if (pkgPrefix != null) searchPackages(pkgPrefix)
                            matcher(MethodMatcher.create().usingStrings(listOf(keyword), matchType, ignoreCase))
                        }
                        val results = dex.findMethod(find).take(limit)
                        sb.appendLine("\u627e\u5230 ${results.size} \u4e2a\u5339\u914d\u65b9\u6cd5\uff1a")
                        results.forEachIndexed { i, r ->
                            sb.appendLine("${i + 1}. ${r.className}.${r.methodName}${r.descriptor}")
                        }
                    }
                    "class_by_string" -> {
                        val find = FindClass.create().apply {
                            if (pkgPrefix != null) searchPackages(pkgPrefix)
                            matcher(ClassMatcher.create().usingStrings(listOf(keyword), matchType, ignoreCase))
                        }
                        val results = dex.findClass(find).take(limit)
                        sb.appendLine("\u627e\u5230 ${results.size} \u4e2a\u5339\u914d\u7c7b\uff1a")
                        results.forEachIndexed { i, r -> sb.appendLine("${i + 1}. ${r.name}") }
                    }
                    "method_by_name" -> {
                        val find = FindMethod.create().apply {
                            if (pkgPrefix != null) searchPackages(pkgPrefix)
                            matcher(MethodMatcher.create().name(keyword, matchType, ignoreCase))
                        }
                        val results = dex.findMethod(find).take(limit)
                        sb.appendLine("\u627e\u5230 ${results.size} \u4e2a\u5339\u914d\u65b9\u6cd5\uff1a")
                        results.forEachIndexed { i, r ->
                            sb.appendLine("${i + 1}. ${r.className}.${r.methodName}${r.descriptor}")
                        }
                    }
                    "class_by_name" -> {
                        val find = FindClass.create().apply {
                            if (pkgPrefix != null) searchPackages(pkgPrefix)
                            matcher(ClassMatcher.create().className(keyword, matchType, ignoreCase))
                        }
                        val results = dex.findClass(find).take(limit)
                        sb.appendLine("\u627e\u5230 ${results.size} \u4e2a\u5339\u914d\u7c7b\uff1a")
                        results.forEachIndexed { i, r -> sb.appendLine("${i + 1}. ${r.name}") }
                    }
                    else -> return errorResult("\u672a\u77e5 action: $action")
                }
                McpToolResult(content = listOf(McpContent(type = "text", text = sb.toString())))
            }
        } catch (e: UnsatisfiedLinkError) {
            errorResult("DexKit native \u5e93\u672a\u52a0\u8f7d: ${e.message}")
        } catch (e: Exception) {
            errorResult("dex_search error: ${e.message}")
        }
    }

    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}