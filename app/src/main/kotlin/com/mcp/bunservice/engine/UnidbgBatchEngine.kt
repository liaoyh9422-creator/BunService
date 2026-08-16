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
import org.json.JSONObject
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * unidbg_batch — Unidbg 批处理工具（一条 JSON 顺序执行多个 Unidbg op）。
 * 对齐 SOMCP ToolCatalog.unidbgBatch + UnidbgBatchRunner。
 *
 * 支持 ${key.path} 模板替换，理想用于 curl/PowerShell 批量脚本。
 */
class UnidbgBatchEngine(
    private val dispatch: UnidbgDispatch,
) : ToolEngine {

    override val heavy = true

    override val tool = McpTool(
        name = "unidbg_batch",
        description = "Unidbg 批处理工具（一条 JSON 顺序执行多个 Unidbg op，支持 \${key.path} 模板替换）",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "Default Workspace ID for steps") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "Default edit session ID for steps") })
                put("steps", buildJsonObject { put("type", "array"); put("description", "Array of steps: {op, method?, args?, resultKey?}. Placeholders like \${open.emulatorSessionId} are supported.") })
                put("stopOnError", buildJsonObject { put("type", "boolean"); put("description", "Abort on first failed step, default true") })
                put("maxSteps", buildJsonObject { put("type", "integer"); put("description", "Maximum steps, default 30, max 100") })
            })
            put("required", JsonArray(listOf(JsonPrimitive("steps"))))
        }
    )

    private val keyPattern = Pattern.compile("\\$\\{([a-zA-Z0-9_]+)([^}]*)\\}")

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        if (!dispatch.available()) return errorResult("EMULATOR_UNAVAILABLE: Unidbg native libraries not loaded.")

        val defaultWorkspaceId = FileUtils.extractString(arguments?.get("workspaceId"))
        val defaultEditSessionId = FileUtils.extractString(arguments?.get("editSessionId"))
        val stopOnError = FileUtils.extractBool(arguments?.get("stopOnError"), true)
        val maxSteps = FileUtils.extractInt(arguments?.get("maxSteps"), 30).coerceIn(1, 100)

        val stepsArray = arguments?.get("steps") as? JsonArray
            ?: return errorResult("steps[] is required")

        if (stepsArray.isEmpty()) return errorResult("steps[] must not be empty")
        if (stepsArray.size > maxSteps) return errorResult("Too many steps (got ${stepsArray.size}, max $maxSteps)")

        val keyed = HashMap<String, JSONObject>()
        val out = JSONArray()

        for (i in 0 until stepsArray.size) {
            val step = stepsArray[i] as? JsonObject ?: continue
            val op = FileUtils.extractString(step["op"], "status")
            val method = substituteString(FileUtils.extractString(step["method"]), keyed)
            val stepWorkspaceId = substituteString(FileUtils.extractString(step["workspaceId"]).ifEmpty { defaultWorkspaceId }, keyed)
            val stepEditSessionId = substituteString(FileUtils.extractString(step["editSessionId"]).ifEmpty { defaultEditSessionId }, keyed)
            val rawArgs = step["args"] as? JsonArray
            val dispatchArgs = substituteArgs(rawArgs, keyed)

            val result = try {
                dispatch.dispatch(stepWorkspaceId, stepEditSessionId, op, method, dispatchArgs)
            } catch (ex: Exception) {
                JSONObject().put("ok", false).put("error", JSONObject().put("code", "STEP_EXCEPTION").put("message", ex.message ?: ex.javaClass.simpleName))
            }

            val okStep = result.optBoolean("ok", true)
            val resultKey = FileUtils.extractString(step["resultKey"]).trim()

            out.put(JSONObject()
                .put("step", i)
                .put("op", op)
                .put("method", method)
                .put("args", dispatchArgs)
                .put("resultKey", resultKey)
                .put("ok", okStep)
                .put("result", result))

            if (resultKey.matches(Regex("^[a-zA-Z0-9_]+$"))) keyed[resultKey] = result
            if (!okStep && stopOnError) {
                return okResult(JSONObject()
                    .put("steps", out)
                    .put("executedCount", i + 1)
                    .put("aborted", true)
                    .toString())
            }
        }

        return okResult(JSONObject()
            .put("steps", out)
            .put("executedCount", out.length())
            .put("aborted", false)
            .toString())
    }

    private fun substituteString(raw: String, keyed: Map<String, JSONObject>): String {
        if (raw.isEmpty() || !raw.contains("\${")) return raw
        val matcher = keyPattern.matcher(raw)
        val sb = StringBuffer(raw.length + 16)
        while (matcher.find()) {
            val key = matcher.group(1) ?: ""
            val path = matcher.group(2)?.trimStart('.') ?: ""
            val root = keyed[key]
            val resolved = root?.let { resolvePath(it, path) }
            if (resolved != null) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(resolved.toString()))
            } else {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group()))
            }
        }
        matcher.appendTail(sb)
        return sb.toString()
    }

    private fun substituteArgs(rawArgs: JsonArray?, keyed: Map<String, JSONObject>): JSONArray {
        val out = JSONArray()
        if (rawArgs == null) return out
        for (item in rawArgs) {
            when (item) {
                is JsonPrimitive -> {
                    val s = item.content
                    out.put(substituteString(s, keyed))
                }
                else -> out.put(item.toString())
            }
        }
        return out
    }

    private fun resolvePath(root: JSONObject, path: String): Any? {
        if (path.isBlank()) return root
        var current: Any? = root
        for (part in path.split('.').filter { it.isNotEmpty() }) {
            current = when (current) {
                is JSONObject -> current.opt(part)
                is JSONArray -> part.toIntOrNull()?.let { if (it in 0 until current.length()) current.opt(it) else null }
                else -> null
            }
        }
        return current
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}