package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class EchoEngine : ToolEngine {

    override val tool = McpTool(
        name = "echo",
        description = "Echo back the provided message. Useful for testing connectivity.",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("message", buildJsonObject {
                    put("type", "string")
                    put("description", "The message to echo back")
                })
            })
            put("required", kotlinx.serialization.json.JsonArray(
                listOf(kotlinx.serialization.json.JsonPrimitive("message"))
            ))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val message = FileUtils.extractString(arguments?.get("message"), "No message provided")
        return McpToolResult(
            content = listOf(McpContent(type = "text", text = message))
        )
    }
}