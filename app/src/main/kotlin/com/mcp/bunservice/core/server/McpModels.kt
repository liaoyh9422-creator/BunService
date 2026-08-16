package com.mcp.bunservice.core.server

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class McpRequest(
    val jsonrpc: String = "2.0",
    val id: JsonElement? = null,
    val method: String,
    val params: JsonObject? = null,
)

@Serializable
data class McpResponse(
    val jsonrpc: String = "2.0",
    val id: JsonElement? = null,
    val result: JsonObject? = null,
    val error: McpError? = null,
)

@Serializable
data class McpError(
    val code: Int,
    val message: String,
    val data: JsonElement? = null,
)

@Serializable
data class McpTool(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
)

@Serializable
data class McpToolCall(
    val name: String,
    val arguments: JsonObject? = null,
)

@Serializable
data class McpToolResult(
    val content: List<McpContent>,
    val isError: Boolean = false,
)

@Serializable
data class McpContent(
    val type: String,
    val text: String? = null,
)

@Serializable
data class ServerInfo(
    val name: String = "BunService MCP Server",
    val version: String = "1.0.0",
)

@Serializable
data class ServerCapabilities(
    val tools: JsonObject = JsonObject(mapOf("listChanged" to JsonPrimitive(false))),
    val resources: JsonObject = JsonObject(emptyMap()),
    val prompts: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class InitializeResult(
    val protocolVersion: String = "2025-06-18",
    val capabilities: ServerCapabilities = ServerCapabilities(),
    val serverInfo: ServerInfo = ServerInfo(),
    val _meta: JsonObject? = null,
)