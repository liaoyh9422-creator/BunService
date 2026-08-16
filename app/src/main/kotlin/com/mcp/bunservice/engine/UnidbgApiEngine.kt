package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.edit.EditSessionManager
import com.mcp.bunservice.unidbg.UnidbgDispatch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * unidbg_api — Unidbg 底层能力网关。
 *
 * 对齐 SOMCP ToolCatalog.unidbgApi 精细度：
 *  action: capabilities | status | call | dump
 *  支持模拟会话管理、函数调用、内存转储。
 */
class UnidbgApiEngine(
    private val dispatch: UnidbgDispatch? = null,
) : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "unidbg_api",
        description = "Unidbg 底层能力网关（session/call/memory/registers/trace/breakpoints）",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject { put("type", "string"); put("description", "capabilities | status | call | dump") })
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（可选）") })
                put("symbolName", buildJsonObject { put("type", "string"); put("description", "导出符号名") })
                put("args", buildJsonObject { put("type", "array"); put("description", "整型/字符串参数") })
                put("trace", buildJsonObject { put("type", "boolean"); put("description", "启用追踪") })
                put("addr", buildJsonObject { put("type", "string"); put("description", "内存转储 VA (hex)") })
                put("size", buildJsonObject { put("type", "integer"); put("description", "转储大小") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("action"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val action = FileUtils.extractString(arguments?.get("action"), "status")
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        val esId = FileUtils.extractString(arguments?.get("editSessionId"))

        return try {
            when (action) {
                "capabilities" -> capabilities()
                "status" -> status()
                "call" -> {
                    if (dispatch == null || !dispatch.available()) return errorResult("EMULATOR_UNAVAILABLE: Unidbg native libraries not loaded.")
                    val symbolName = FileUtils.extractString(arguments?.get("symbolName"))
                    val trace = FileUtils.extractBool(arguments?.get("trace"), false)
                    val argsArray = arguments?.get("args") as? kotlinx.serialization.json.JsonArray
                    val dispatchArgs = org.json.JSONArray()
                        .put(symbolName)
                        .put(argsArray ?: org.json.JSONArray())
                        .put(trace)
                    val result = dispatch.dispatch(wsId, esId, "call", symbolName, dispatchArgs)
                    okResult(result.toString())
                }
                "dump" -> {
                    if (dispatch == null || !dispatch.available()) return errorResult("EMULATOR_UNAVAILABLE: Unidbg native libraries not loaded.")
                    val addrStr = FileUtils.extractString(arguments?.get("addr"))
                    val size = FileUtils.extractInt(arguments?.get("size"), 256)
                    val dispatchArgs = org.json.JSONArray()
                        .put(addrStr)
                        .put(size)
                    val result = dispatch.dispatch(wsId, esId, "dump", "", dispatchArgs)
                    okResult(result.toString())
                }
                else -> errorResult("未知 Unidbg action: $action")
            }
        } catch (e: Exception) {
            errorResult("Unidbg API 错误: ${e.message}")
        }
    }

    private fun capabilities(): McpToolResult {
        val avail = dispatch?.available() ?: false
        return okResult(buildString {
            appendLine("Unidbg 能力清单")
            appendLine("──────────────────────────────")
            appendLine("status: 模拟状态")
            appendLine("call: 函数模拟执行 (JNI_OnLoad/Java_*/导出函数)")
            appendLine("dump: 内存转储")
            appendLine()
            appendLine("后端: Unidbg + DalvikVM JNI 支持")
            appendLine("available: $avail")
        }.trimEnd())
    }

    private fun status(): McpToolResult {
        val status = dispatch?.emulationStatus() ?: org.json.JSONObject().put("available", false)
        return okResult(status.toString())
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}