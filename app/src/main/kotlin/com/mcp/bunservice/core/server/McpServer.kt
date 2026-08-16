package com.mcp.bunservice.core.server

import com.mcp.bunservice.tools.ToolRegistry
import com.mcp.bunservice.core.config.AppSettings
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.request.uri
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.mcp.bunservice.engine.FileUtils
import org.slf4j.LoggerFactory
import java.security.MessageDigest

class McpServer(
    private val port: Int,
    private val bearerToken: String,
    private val authEnabled: Boolean,
    private val maxRequestKb: Int,
    private val toolRegistry: ToolRegistry,
) {
    private val logger = LoggerFactory.getLogger("McpServer")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private var engine: EmbeddedServer<*, *>? = null
    private val startedAt = System.currentTimeMillis()

    /**
     * Current governance settings snapshot. Updated by [updateSettings] before
     * each server start or when the UI changes them. The tools/call handler
     * reads this to apply disabledTools / rateLimit / heavyGate / truncation.
     */
    @Volatile
    var currentSettings: AppSettings = AppSettings()

    fun start() {
        if (engine != null) return
        engine = embeddedServer(CIO, host = "0.0.0.0", port = port) {
            install(ContentNegotiation) { json(json) }

            routing {
                get("/") {
                    call.respondText(serverDiscovery(), ContentType.Application.Json)
                }

                get("/.well-known/mcp") {
                    call.respondText(serverDiscovery(), ContentType.Application.Json)
                }

                get("/health") {
                    call.respondText(
                        buildJsonObject { put("ok", true); put("server", "BunService"); put("endpoint", "/mcp") }.toString(),
                        ContentType.Application.Json,
                    )
                }

                // MCP SSE (manual, no SSE plugin needed)
                get("/mcp") {
                    if (!call.authorized()) {
                        call.respondText(
                            jsonError(-32001, "Unauthorized").toString(),
                            ContentType.Application.Json,
                            HttpStatusCode.Unauthorized,
                        )
                        return@get
                    }
                    val accept = call.request.headers["Accept"].orEmpty()
                    if (accept.contains("text/event-stream")) {
                        call.respondText(sseHello(), ContentType.Text.EventStream)
                    } else {
                        call.respondText(serverDiscovery(), ContentType.Application.Json)
                    }
                }

                get("/sse") {
                    if (!call.authorized()) {
                        call.respondText(
                            jsonError(-32001, "Unauthorized").toString(),
                            ContentType.Application.Json,
                            HttpStatusCode.Unauthorized,
                        )
                        return@get
                    }
                    call.respondText(sseHello(), ContentType.Text.EventStream)
                }

                // MCP JSON-RPC POST endpoints — /mcp, /rpc, /messages all route to the same handler
                post("/mcp") { handleJsonRpcPost(call) }
                post("/rpc") { handleJsonRpcPost(call) }
                post("/messages") { handleJsonRpcPost(call) }
            }
        }.start(wait = false)
        logger.info("MCP Server started on port $port")
    }

    fun stop() {
        try {
            engine?.stop(gracePeriodMillis = 400, timeoutMillis = 1500)
        } catch (e: Exception) {
            logger.error("Error stopping server", e)
        }
        engine = null
        logger.info("MCP Server stopped")
    }

    private fun io.ktor.server.application.ApplicationCall.authorized(): Boolean {
        // Fail-closed: when authEnabled is true but no token is configured -> reject
        if (authEnabled && bearerToken.isBlank()) return false
        // When auth is not enabled, allow all
        if (!authEnabled && bearerToken.isEmpty()) return true
        val auth = request.headers["Authorization"].orEmpty()
        val bearer = auth.removePrefix("Bearer").trim()
        // Also check query parameter ?token=xxx for clients that pass token in URL
        val queryToken = request.uri.substringAfter("token=", "").substringBefore('&')
        return constantTimeEquals(bearer, bearerToken) || constantTimeEquals(queryToken, bearerToken)
    }

    private fun constantTimeEquals(candidate: String, secret: String): Boolean {
        if (candidate.isEmpty() || secret.isEmpty()) return false
        return MessageDigest.isEqual(candidate.toByteArray(Charsets.UTF_8), secret.toByteArray(Charsets.UTF_8))
    }

    private fun sseHello(): String {
        val endpoint = buildJsonObject { put("uri", "/messages"); put("method", "POST") }.toString()
        return "event: endpoint\ndata: $endpoint\n\n: BunService ready\n\n"
    }

    private fun serverDiscovery(): String = buildJsonObject {
        put("ok", true)
        put("name", "BunService")
        put("protocol", "MCP JSON-RPC 2.0")
        put("endpoint", "/mcp")
        put("sseEndpoint", "/sse")
        put("messagesEndpoint", "/messages")
        put("methods", JsonArray(listOf(
            JsonPrimitive("initialize"),
            JsonPrimitive("notifications/initialized"),
            JsonPrimitive("ping"),
            JsonPrimitive("tools/list"),
            JsonPrimitive("tools/call"),
            JsonPrimitive("resources/list"),
            JsonPrimitive("prompts/list"),
        )))
        put("hint", "POST JSON-RPC to /mcp. GET /mcp with Accept: text/event-stream returns an SSE compatibility hello.")
    }.toString()

    private suspend fun handleJsonRpcPost(call: io.ktor.server.application.ApplicationCall) {
        if (!call.authorized()) {
            call.respondText(
                jsonError(-32001, "Unauthorized").toString(),
                ContentType.Application.Json,
                HttpStatusCode.Unauthorized,
            )
            return
        }
        // ── Request body size limit ──
        val maxBytes = maxRequestKb * 1024
        val contentLength = call.request.headers["Content-Length"]?.toLongOrNull()
        if (contentLength != null && contentLength > maxBytes) {
            call.respondText(
                jsonError(-32002, "Request body is larger than configured limit").toString(),
                ContentType.Application.Json,
                HttpStatusCode.PayloadTooLarge,
            )
            return
        }
        val body = call.receiveText()
        if (body.toByteArray(Charsets.UTF_8).size > maxBytes) {
            call.respondText(
                jsonError(-32002, "Request body is larger than configured limit").toString(),
                ContentType.Application.Json,
                HttpStatusCode.PayloadTooLarge,
            )
            return
        }
        val response = dispatchBody(body)
        val accept = call.request.headers["Accept"].orEmpty()
        if (accept.contains("text/event-stream")) {
            call.respondText("event: message\ndata: $response\n\n", ContentType.Text.EventStream)
        } else {
            call.respondText(response, ContentType.Application.Json)
        }
    }

    private suspend fun dispatchBody(body: String): String {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return jsonError(-32700, "Parse error").toString()

        // Batch JSON-RPC: body starts with '['
        if (trimmed.startsWith("[")) {
            val array = try {
                json.parseToJsonElement(trimmed) as JsonArray
            } catch (e: Exception) {
                return jsonError(-32700, "Parse error").toString()
            }
            if (array.isEmpty()) return jsonError(-32600, "Invalid Request").toString()
            val responses = JsonArray(array.map { item ->
                val req = try {
                    json.decodeFromJsonElement(McpRequest.serializer(), item)
                } catch (e: Exception) {
                    return@map json.encodeToJsonElement(McpResponse.serializer(), McpResponse(
                        error = McpError(-32600, "Invalid Request")
                    ))
                }
                json.encodeToJsonElement(McpResponse.serializer(), handleRequest(req))
            })
            return json.encodeToString(JsonArray.serializer(), responses)
        }

        // Single JSON-RPC
        val request = try {
            json.decodeFromString(McpRequest.serializer(), body)
        } catch (e: Exception) {
            return json.encodeToString(McpResponse.serializer(), McpResponse(
                error = McpError(-32700, "Parse error: ${e.message}")
            ))
        }

        // Validate JSON-RPC 2.0 structure
        if (request.jsonrpc != "2.0" || request.method.isBlank()) {
            return json.encodeToString(McpResponse.serializer(), McpResponse(
                id = request.id,
                error = McpError(-32600, "Invalid Request")
            ))
        }

        val response = handleRequest(request)
        return json.encodeToString(McpResponse.serializer(), response)
    }

    private fun jsonError(code: Int, message: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("error", buildJsonObject {
            put("code", code)
            put("message", message)
        })
    }

    private suspend fun handleRequest(request: McpRequest): McpResponse {
        return try {
            when (request.method) {
                "initialize" -> {
                    val toolCount = toolRegistry.tools.size
                    val initResult = InitializeResult(
                        _meta = buildJsonObject {
                            put("builtInToolsAlwaysAdvertised", true)
                            put("fullToolCount", toolCount)
                            put("toolUsageGuide", buildJsonObject {
                                put("so_analysis", "For SO/native library reverse engineering, use built-in tools: so_open -> analyze_* / edit_* -> build_so.")
                                put("workflow", "so_open (action=list) -> session_open -> analyze_*/edit_* -> build_so")
                            })
                            put("hint", "tools/list advertises the complete built-in catalog. Always route SO tasks to so_open + analyze_* + edit_*.")
                        }
                    )
                    McpResponse(
                        id = request.id,
                        result = json.encodeToJsonElement(InitializeResult.serializer(), initResult) as JsonObject
                    )
                }

                "notifications/initialized" -> McpResponse(
                    id = request.id,
                    result = JsonObject(emptyMap())
                )

                "ping" -> McpResponse(
                    id = request.id,
                    result = buildJsonObject { put("ok", true) }
                )

                "resources/list" -> McpResponse(
                    id = request.id,
                    result = buildJsonObject { put("resources", JsonArray(emptyList())) }
                )

                "prompts/list" -> McpResponse(
                    id = request.id,
                    result = buildJsonObject { put("prompts", JsonArray(emptyList())) }
                )

                "tools/list" -> {
                    val toolsJson = JsonArray(toolRegistry.tools.map { tool ->
                        json.encodeToJsonElement(McpTool.serializer(), tool)
                    })
                    McpResponse(
                        id = request.id,
                        result = buildJsonObject {
                            put("tools", toolsJson)
                            put("_meta", buildJsonObject {
                                put("builtInToolsAlwaysAdvertised", true)
                                put("returnedCount", toolRegistry.tools.size)
                                put("totalCatalogCount", toolRegistry.tools.size)
                                put("toolUsageGuide", buildJsonObject {
                                    put("so_analysis", "For SO/native library reverse engineering, use built-in tools: so_open -> analyze_* / edit_* -> build_so.")
                                    put("workflow", "so_open (action=list) -> session_open -> analyze_*/edit_* -> build_so")
                                })
                                put("hint", "IMPORTANT: so_open + analyze_* + edit_* + build_so are the built-in SO reverse engineering tools.")
                            })
                        }
                    )
                }

                "tools/call" -> {
                    val params = request.params
                    val name = FileUtils.extractString(params?.get("name"))
                    val arguments = params?.get("arguments") as? JsonObject
                    val result = toolRegistry.executeTool(name, arguments, currentSettings)
                    McpResponse(
                        id = request.id,
                        result = json.encodeToJsonElement(McpToolResult.serializer(), result) as JsonObject
                    )
                }

                else -> McpResponse(
                    id = request.id,
                    error = McpError(-32601, "Method not found: ${request.method}")
                )
            }
        } catch (e: Exception) {
            logger.error("Error handling request", e)
            McpResponse(
                id = request.id,
                error = McpError(-32603, "Internal error: ${e.message}")
            )
        }
    }
}