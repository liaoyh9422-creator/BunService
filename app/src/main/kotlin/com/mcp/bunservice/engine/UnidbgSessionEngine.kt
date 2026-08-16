package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.unidbg.UnidbgDispatch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONArray

/**
 * unidbg_session — Unidbg 会话工具（open/list/close/call/dump/modules/exports/registers/maps）。
 *
 * 对齐 SOMCP ToolCatalog.unidbgSession。
 * 所有 action 委托给 UnidbgDispatch，由其调用真实 UnidbgEmulator。
 */
class UnidbgSessionEngine(
    private val dispatch: UnidbgDispatch,
) : ToolEngine {

    override val heavy = true

    override val tool = McpTool(
        name = "unidbg_session",
        description = "Unidbg 会话工具（open/list/close/call/dump/modules/exports/registers/maps）",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("description", "open | list | close | call | call_address | dump | modules | exports | registers | memory_maps")
                    put("enum", JsonArray(listOf(
                        JsonPrimitive("open"), JsonPrimitive("list"), JsonPrimitive("close"),
                        JsonPrimitive("call"), JsonPrimitive("call_address"), JsonPrimitive("dump"),
                        JsonPrimitive("modules"), JsonPrimitive("exports"),
                        JsonPrimitive("registers"), JsonPrimitive("memory_maps"),
                    )))
                })
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "Workspace ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "Edit session ID") })
                put("emulatorSessionId", buildJsonObject { put("type", "string"); put("description", "Live Unidbg emulator session ID") })
                put("symbolName", buildJsonObject { put("type", "string"); put("description", "Symbol to call") })
                put("addr", buildJsonObject { put("type", "string"); put("description", "Hex address for call_address or dump") })
                put("args", buildJsonObject { put("type", "array"); put("description", "Function arguments") })
                put("trace", buildJsonObject { put("type", "boolean"); put("description", "Enable trace for call") })
                put("size", buildJsonObject { put("type", "integer"); put("description", "Dump size") })
                put("callJniOnLoad", buildJsonObject { put("type", "boolean"); put("description", "Call JNI_OnLoad when opening the session") })
            })
            put("required", JsonArray(listOf(JsonPrimitive("action"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        if (!dispatch.available()) return errorResult("EMULATOR_UNAVAILABLE: Unidbg native libraries not loaded. Check app_config emulationEnabled and nativeBackend settings.")

        val action = FileUtils.extractString(arguments?.get("action"), "open")
        val workspaceId = FileUtils.extractString(arguments?.get("workspaceId"))
        val editSessionId = FileUtils.extractString(arguments?.get("editSessionId"))
        val emulatorSessionId = FileUtils.extractString(arguments?.get("emulatorSessionId"))
        val symbolName = FileUtils.extractString(arguments?.get("symbolName"))
        val addr = FileUtils.extractString(arguments?.get("addr"))
        val trace = FileUtils.extractBool(arguments?.get("trace"), false)
        val size = FileUtils.extractInt(arguments?.get("size"), 256)
        val callJniOnLoad = FileUtils.extractBool(arguments?.get("callJniOnLoad"), true)
        val argsArray = arguments?.get("args") as? JsonArray

        // Build dispatch args — matches SOMCP ToolCatalog.unidbgSession mapping
        val dispatchArgs = when (action) {
            "open" -> JSONArray().put(editSessionId).put(callJniOnLoad)
            "list" -> JSONArray()
            "close" -> JSONArray().put(emulatorSessionId)
            "call" -> JSONArray().put(emulatorSessionId).put(symbolName).put(argsArray ?: JSONArray()).put(trace)
            "call_address" -> JSONArray().put(emulatorSessionId).put(addr).put(argsArray ?: JSONArray())
            "dump" -> JSONArray().put(emulatorSessionId).put(addr).put(size)
            "modules", "exports", "registers", "memory_maps" -> JSONArray().put(emulatorSessionId)
            else -> return errorResult("未知 action: $action")
        }
        val op = when (action) {
            "open" -> "session_open"
            "list" -> "session_list"
            "close" -> "session_close"
            "call" -> "session_call"
            "call_address" -> "session_call_address"
            "dump" -> "session_dump"
            "modules" -> "session_modules"
            "exports" -> "session_exports"
            "registers" -> "session_registers"
            "memory_maps" -> "session_memory_maps"
            else -> action
        }

        val result = dispatch.dispatch(workspaceId, editSessionId, op, symbolName, dispatchArgs)
        return okResult(result.toString())
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}