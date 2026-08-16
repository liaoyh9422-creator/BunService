package com.mcp.bunservice.core

import kotlinx.serialization.json.*
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * BatchExecutor — 串行管道执行器（对齐 SOMCP BatchExecution）。
 *
 *  - 步骤串行执行，每步可引用前步结果（${key.path} 模板替换）
 *  - transactional：编辑会话自动快照/回滚
 *  - stopOnError：步骤失败时中止管道
 *  - maxSteps：最大步骤数 (1~50)
 */
internal object BatchTemplateResolver {
    private val keyPattern = Pattern.compile("\\$\\{([a-zA-Z0-9_]+)((?:\\.[^\\s\"\\}]+)*?)\\}")

    fun substitute(node: JsonObject, keyed: Map<String, JsonObject>): JsonObject {
        val out = mutableMapOf<String, JsonElement>()
        for ((key, value) in node) out[key] = substituteValue(value, keyed)
        return JsonObject(out)
    }

    fun resolvePath(root: JsonElement?, path: String): JsonElement? {
        var current: JsonElement? = root
        for (raw in path.split('.').filter { it.isNotEmpty() }) {
            if (current == null) return null
            current = when (current) {
                is JsonObject -> {
                    val bracket = raw.indexOf('[')
                    if (bracket < 0) {
                        val key = raw.replace("]", "")
                        current[key]
                    } else {
                        val field = raw.substring(0, bracket)
                        val access = raw.substring(bracket)
                        val stepped: JsonElement? = if (field.isBlank() || field == "]") current else current[field]
                        stepArrayAccess(stepped, access)
                    }
                }
                is JsonArray -> stepArrayAccess(current, raw)
                else -> null
            }
        }
        return current
    }

    private fun substituteValue(value: JsonElement?, keyed: Map<String, JsonObject>): JsonElement = when (value) {
        is JsonPrimitive -> substituteString(value, keyed)
        is JsonObject -> substitute(value, keyed)
        is JsonArray -> JsonArray(value.map { substituteValue(it, keyed) })
        null -> JsonNull
    }

    private fun substituteString(value: JsonPrimitive, keyed: Map<String, JsonObject>): JsonElement {
        val content = value.content
        if (!content.contains("\${")) return value
        val output = StringBuffer(content.length + 16)
        val matcher = keyPattern.matcher(content)
        var complex = false
        while (matcher.find()) {
            val key = matcher.group(1).orEmpty()
            val path = matcher.group(2).orEmpty()
            val resolved = keyed[key]?.let { resolvePath(it, path) }
            if (resolved == null) {
                matcher.appendReplacement(output, Matcher.quoteReplacement(matcher.group()))
                continue
            }
            if (resolved is JsonObject || resolved is JsonArray) complex = true
            matcher.appendReplacement(output, Matcher.quoteReplacement(resolved.toString()))
        }
        matcher.appendTail(output)
        val result = output.toString()
        return if (complex) {
            try { Json.parseToJsonElement(result) } catch (_: Exception) { JsonPrimitive(result) }
        } else {
            JsonPrimitive(result)
        }
    }

    private fun stepArrayAccess(node: JsonElement?, raw: String): JsonElement? {
        var current: JsonElement? = node
        var offset = 0
        while (offset < raw.length && current != null) {
            if (raw[offset] != '[') { offset++; continue }
            val end = raw.indexOf(']', offset)
            if (end < 0) return null
            val indexText = raw.substring(offset + 1, end).trim()
            val index = indexText.toIntOrNull()
            current = when (current) {
                is JsonArray -> if (index != null && index in 0 until current.size) current[index] else null
                is JsonObject -> current[indexText]
                else -> null
            }
            offset = end + 1
        }
        return current
    }
}

internal class BatchExecutor(
    private val executeTool: suspend (String, JsonObject) -> JsonObject,
    private val ensureSnapshot: (JsonObject, MutableMap<String, String>) -> JsonObject?,
    private val rollbackSnapshots: (Map<String, String>) -> JsonArray,
    private val releaseSnapshots: (Map<String, String>) -> Unit = {},
) {
    suspend fun execute(args: JsonObject): JsonObject {
        val steps = args["steps"] as? JsonArray ?: JsonArray(emptyList())
        val stopOnError = (args["stopOnError"] as? JsonPrimitive)?.content?.toBoolean() ?: true
        val transactional = (args["transactional"] as? JsonPrimitive)?.content?.toBoolean() ?: false
        val cap = ((args["maxSteps"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 20).coerceIn(1, 50)
        if (steps.isEmpty()) return err("BAD_REQUEST", "steps[] is required and must not be empty")
        if (steps.size > cap) return err("TOO_MANY_STEPS", "Too many steps (got ${steps.size}, max $cap).")

        val results = mutableListOf<JsonObject>()
        val keyed = HashMap<String, JsonObject>()
        val snapshots = LinkedHashMap<String, String>()

        for (index in 0 until steps.size) {
            val step = steps[index] as? JsonObject ?: continue
            val toolName = (step["tool"] as? JsonPrimitive)?.content ?: ""
            if (toolName.isBlank()) {
                results.add(buildJsonObject {
                    put("step", index)
                    put("ok", false)
                    put("error", buildJsonObject { put("code", "BAD_REQUEST"); put("message", "step.tool is required") })
                })
                if (stopOnError) return ok(buildJsonObject {
                    put("steps", JsonArray(results))
                    put("executedCount", index)
                    put("aborted", true)
                })
                continue
            }
            val rawArgs = step["arguments"] as? JsonObject ?: JsonObject(emptyMap())
            val resolvedArgs = BatchTemplateResolver.substitute(rawArgs, keyed)

            val snapshotFailure = if (transactional) ensureSnapshot(resolvedArgs, snapshots) else null
            if (snapshotFailure != null) {
                results.add(buildJsonObject {
                    put("step", index)
                    put("tool", toolName)
                    put("arguments", resolvedArgs)
                    put("ok", false)
                    put("result", snapshotFailure)
                })
                return ok(buildJsonObject {
                    put("steps", JsonArray(results))
                    put("executedCount", index)
                    put("aborted", true)
                    put("transactional", true)
                    put("rollback", rollbackSnapshots(snapshots))
                    put("hint", "The transaction was aborted because its rollback snapshot could not be created.")
                })
            }

            val resultKey = (step["resultKey"] as? JsonPrimitive)?.content?.trim() ?: ""
            val payload = try {
                executeTool(toolName, resolvedArgs)
            } catch (error: Exception) {
                buildJsonObject {
                    put("ok", false)
                    put("error", buildJsonObject {
                        put("code", "STEP_EXCEPTION")
                        put("message", error.message ?: error.javaClass.simpleName)
                    })
                }
            }
            val succeeded = (payload["ok"] as? JsonPrimitive)?.content?.toBoolean() ?: true
            results.add(buildJsonObject {
                put("step", index)
                put("tool", toolName)
                put("resultKey", resultKey)
                put("arguments", resolvedArgs)
                put("ok", succeeded)
                put("result", payload)
            })
            if (resultKey.matches(Regex("^[a-zA-Z0-9_]+$"))) keyed[resultKey] = payload
            if (!succeeded && stopOnError) {
                return ok(buildJsonObject {
                    put("steps", JsonArray(results))
                    put("executedCount", index + 1)
                    put("aborted", true)
                    put("transactional", transactional)
                    put("rollback", if (transactional) rollbackSnapshots(snapshots) else JsonArray(emptyList()))
                    put("hint", "stopOnError=true aborted the pipeline at the first failing step. Pass stopOnError=false to execute every step regardless.")
                })
            }
        }
        if (transactional) releaseSnapshots(snapshots)
        return ok(buildJsonObject {
            put("steps", JsonArray(results))
            put("executedCount", results.size)
            put("transactional", transactional)
            put("aborted", false)
        })
    }

    private fun ok(result: JsonObject) = buildJsonObject { put("ok", true); put("result", result) }
    private fun err(code: String, message: String) = buildJsonObject {
        put("ok", false)
        put("error", buildJsonObject { put("code", code); put("message", message) })
    }
}