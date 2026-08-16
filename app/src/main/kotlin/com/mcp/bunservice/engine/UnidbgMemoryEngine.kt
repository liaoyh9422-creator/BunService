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
 * unidbg_memory — Unidbg 内存工具（map/read/write/protect/unmap/maps）。
 * 对齐 SOMCP ToolCatalog.unidbgMemory。
 */
class UnidbgMemoryEngine(
    private val dispatch: UnidbgDispatch,
) : ToolEngine {

    override val heavy = true

    override val tool = McpTool(
        name = "unidbg_memory",
        description = "Unidbg 内存工具（map/read/write/protect/unmap/maps）",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("description", "map | read | write | protect | unmap | maps")
                    put("enum", JsonArray(listOf(
                        JsonPrimitive("map"), JsonPrimitive("read"), JsonPrimitive("write"),
                        JsonPrimitive("protect"), JsonPrimitive("unmap"), JsonPrimitive("maps"),
                    )))
                })
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "Workspace ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "Edit session ID") })
                put("emulatorSessionId", buildJsonObject { put("type", "string"); put("description", "Live Unidbg emulator session ID") })
                put("addr", buildJsonObject { put("type", "string"); put("description", "Hex virtual address") })
                put("size", buildJsonObject { put("type", "integer"); put("description", "Size in bytes") })
                put("prot", buildJsonObject { put("type", "integer"); put("description", "Memory protection flags: 1=r, 2=w, 4=x") })
                put("hex", buildJsonObject { put("type", "string"); put("description", "Hex bytes for write") })
            })
            put("required", JsonArray(listOf(JsonPrimitive("action"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        if (!dispatch.available()) return errorResult("EMULATOR_UNAVAILABLE: Unidbg native libraries not loaded.")

        val action = FileUtils.extractString(arguments?.get("action"), "maps")
        val workspaceId = FileUtils.extractString(arguments?.get("workspaceId"))
        val editSessionId = FileUtils.extractString(arguments?.get("editSessionId"))
        val emulatorSessionId = FileUtils.extractString(arguments?.get("emulatorSessionId"))
        val addr = FileUtils.extractString(arguments?.get("addr"))
        val size = FileUtils.extractInt(arguments?.get("size"), 4096)
        val prot = FileUtils.extractInt(arguments?.get("prot"), 3)
        val hex = FileUtils.extractString(arguments?.get("hex"))

        val dispatchArgs = when (action) {
            "map" -> JSONArray().put(emulatorSessionId).put(addr).put(size).put(prot)
            "read" -> JSONArray().put(emulatorSessionId).put(addr).put(FileUtils.extractInt(arguments?.get("size"), 256))
            "write" -> JSONArray().put(emulatorSessionId).put(addr).put(hex)
            "protect" -> JSONArray().put(emulatorSessionId).put(addr).put(size).put(prot)
            "unmap" -> JSONArray().put(emulatorSessionId).put(addr).put(size)
            "maps" -> JSONArray().put(emulatorSessionId)
            else -> return errorResult("未知 action: $action")
        }
        val op = when (action) {
            "map" -> "session_memory_map"
            "read" -> "session_dump"
            "write" -> "session_memory_write"
            "protect" -> "session_memory_protect"
            "unmap" -> "session_memory_unmap"
            "maps" -> "session_memory_maps"
            else -> action
        }

        val result = dispatch.dispatch(workspaceId, editSessionId, op, "", dispatchArgs)
        return okResult(result.toString())
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}