package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL

class HttpFetchEngine : ToolEngine {

    override val tool = McpTool(
        name = "http_fetch",
        description = "Fetch content from a URL via HTTP GET. Returns response body as text.",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("url", buildJsonObject {
                    put("type", "string")
                    put("description", "The URL to fetch")
                })
            })
            put("required", kotlinx.serialization.json.JsonArray(
                listOf(kotlinx.serialization.json.JsonPrimitive("url"))
            ))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val url = FileUtils.extractString(arguments?.get("url"))
        if (url.isEmpty()) {
            return McpToolResult(
                content = listOf(McpContent(type = "text", text = "Error: url is required")),
                isError = true
            )
        }
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 30000
            conn.requestMethod = "GET"
            try {
                val code = conn.responseCode
                val body = conn.inputStream?.bufferedReader()?.use { it.readText() }
                    ?: conn.errorStream?.bufferedReader()?.use { it.readText() }
                    ?: ""
                val result = "Status: $code\n\n$body"
                McpToolResult(content = listOf(McpContent(type = "text", text = result)))
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            McpToolResult(
                content = listOf(McpContent(type = "text", text = "Error: ${e.message}")),
                isError = true
            )
        }
    }
}