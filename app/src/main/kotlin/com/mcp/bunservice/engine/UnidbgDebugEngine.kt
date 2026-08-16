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
 * unidbg_debug — Unidbg 调试生命周期（trace/breakpoint/step/stop/status）。
 * 对齐 SOMCP ToolCatalog.unidbgDebug。
 */
class UnidbgDebugEngine(
    private val dispatch: UnidbgDispatch,
) : ToolEngine {

    override val heavy = true

    override val tool = McpTool(
        name = "unidbg_debug",
        description = "Unidbg 调试生命周期（trace/breakpoint/step/stop/status）",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("description", "trace_code | trace_start | trace_events | trace_stop | trace_clear | hook_start | hook_list | hook_stop | breakpoint_add | breakpoint_remove | status | single_step | stop | debugger_plan | trace_plan | breakpoints_plan")
                    put("enum", JsonArray(listOf(
                        JsonPrimitive("trace_code"), JsonPrimitive("trace_start"), JsonPrimitive("trace_events"),
                        JsonPrimitive("trace_stop"), JsonPrimitive("trace_clear"),
                        JsonPrimitive("hook_start"), JsonPrimitive("hook_list"), JsonPrimitive("hook_stop"),
                        JsonPrimitive("breakpoint_add"), JsonPrimitive("breakpoint_remove"),
                        JsonPrimitive("status"), JsonPrimitive("single_step"), JsonPrimitive("stop"),
                        JsonPrimitive("debugger_plan"), JsonPrimitive("trace_plan"), JsonPrimitive("breakpoints_plan"),
                    )))
                })
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "Workspace ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "Edit session ID") })
                put("emulatorSessionId", buildJsonObject { put("type", "string"); put("description", "Live Unidbg emulator session ID") })
                put("begin", buildJsonObject { put("type", "string"); put("description", "Trace begin address") })
                put("end", buildJsonObject { put("type", "string"); put("description", "Trace end address") })
                put("addr", buildJsonObject { put("type", "string"); put("description", "Breakpoint address") })
                put("count", buildJsonObject { put("type", "integer"); put("description", "Single-step instruction count") })
                put("traceType", buildJsonObject { put("type", "string"); put("description", "Trace callback type: code | read | write") })
                put("traceId", buildJsonObject { put("type", "string"); put("description", "Trace hook ID") })
                put("cursor", buildJsonObject { put("type", "integer"); put("description", "Trace event cursor") })
                put("limit", buildJsonObject { put("type", "integer"); put("description", "Trace event page size, max 1000") })
                put("hookType", buildJsonObject { put("type", "string"); put("description", "Backend hook type: syscall | interrupt | code | read | write") })
                put("hookId", buildJsonObject { put("type", "string"); put("description", "Backend hook ID") })
            })
            put("required", JsonArray(listOf(JsonPrimitive("action"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val action = FileUtils.extractString(arguments?.get("action"), "debugger_plan")

        // Static plan templates — available even without emulator
        if (action in setOf("debugger_plan", "trace_plan", "breakpoints_plan")) {
            val workspaceId = FileUtils.extractString(arguments?.get("workspaceId"))
            val editSessionId = FileUtils.extractString(arguments?.get("editSessionId"))
            val result = dispatch.dispatch(workspaceId, editSessionId, action, "", JSONArray())
            return okResult(result.toString())
        }

        if (!dispatch.available()) return errorResult("EMULATOR_UNAVAILABLE: Unidbg native libraries not loaded.")

        val workspaceId = FileUtils.extractString(arguments?.get("workspaceId"))
        val editSessionId = FileUtils.extractString(arguments?.get("editSessionId"))
        val emulatorSessionId = FileUtils.extractString(arguments?.get("emulatorSessionId"))
        val begin = FileUtils.extractString(arguments?.get("begin"))
        val end = FileUtils.extractString(arguments?.get("end"))
        val addr = FileUtils.extractString(arguments?.get("addr"))
        val count = FileUtils.extractInt(arguments?.get("count"), 1)
        val traceType = FileUtils.extractString(arguments?.get("traceType"), "code")
        val traceId = FileUtils.extractString(arguments?.get("traceId"))
        val cursor = FileUtils.extractInt(arguments?.get("cursor"), 0)
        val limit = FileUtils.extractInt(arguments?.get("limit"), 100)
        val hookType = FileUtils.extractString(arguments?.get("hookType"), "syscall")
        val hookId = FileUtils.extractString(arguments?.get("hookId"))

        val op = when (action) {
            "trace_code" -> "session_trace_code"
            "trace_start" -> "session_trace_start"
            "trace_events" -> "session_trace_events"
            "trace_stop" -> "session_trace_stop"
            "trace_clear" -> "session_trace_clear"
            "hook_start" -> "session_hook_start"
            "hook_list" -> "session_hook_list"
            "hook_stop" -> "session_hook_stop"
            "breakpoint_add" -> "session_breakpoint_add"
            "breakpoint_remove" -> "session_breakpoint_remove"
            "status" -> "session_debugger_status"
            "single_step" -> "session_single_step"
            "stop" -> "session_emu_stop"
            else -> return errorResult("未知 action: $action")
        }

        val dispatchArgs = when (action) {
            "trace_code" -> JSONArray().put(emulatorSessionId).put(begin).put(end)
            "trace_start" -> JSONArray().put(emulatorSessionId).put(traceType).put(begin).put(end)
            "trace_events" -> JSONArray().put(emulatorSessionId).put(cursor).put(limit)
            "trace_stop" -> JSONArray().put(emulatorSessionId).put(traceId)
            "trace_clear" -> JSONArray().put(emulatorSessionId)
            "hook_start" -> JSONArray().put(emulatorSessionId).put(hookType).put(begin).put(end)
            "hook_list" -> JSONArray().put(emulatorSessionId)
            "hook_stop" -> JSONArray().put(emulatorSessionId).put(hookId)
            "breakpoint_add" -> JSONArray().put(emulatorSessionId).put(addr)
            "breakpoint_remove" -> JSONArray().put(emulatorSessionId).put(addr)
            "status", "stop" -> JSONArray().put(emulatorSessionId)
            "single_step" -> JSONArray().put(emulatorSessionId).put(count)
            else -> JSONArray()
        }

        val result = dispatch.dispatch(workspaceId, editSessionId, op, "", dispatchArgs)
        return okResult(result.toString())
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}