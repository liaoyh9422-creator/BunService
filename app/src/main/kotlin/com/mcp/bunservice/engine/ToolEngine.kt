package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject

interface ToolEngine {
    val tool: McpTool
    suspend fun execute(arguments: JsonObject?): McpToolResult

    /**
     * Heavy tools are serialized through a concurrency gate (Semaphore).
     * Override to true for analysis/edit/emulation tools that may consume
     * significant memory or CPU. Lightweight tools (echo, ls, readme, etc.)
     * should remain false so they can run in parallel with a heavy task.
     */
    val heavy: Boolean get() = false
}