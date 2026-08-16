package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.unidbg.UnidbgDispatch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONArray

/**
 * emulate_call — 函数模拟执行（导出函数/JNI_OnLoad/Java_*）。
 *
 * 委托给 UnidbgDispatch 的 "call" op，使用真实 Unidbg ARM 模拟器 + DalvikVM JNI。
 */
class EmulateCallEngine(
    private val dispatch: UnidbgDispatch? = null,
) : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "emulate_call",
        description = "函数模拟执行（导出函数/JNI_OnLoad/Java_*，返回阶段化诊断）。适合 JNI_OnLoad、导出函数、Java_* JNI 方法和补丁验证。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（使用补丁后字节）") })
                put("symbolName", buildJsonObject { put("type", "string"); put("description", "导出符号名，如 JNI_OnLoad 或 Java_com_example_Class_method。先用 analyze_elf dynsyms 查找。") })
                put("args", buildJsonObject { put("type", "array"); put("description", "Java_* 方法的隐式 JNI 参数后的整数/字符串参数数组") })
                put("trace", buildJsonObject { put("type", "boolean"); put("description", "启用详细模拟追踪；仅用于小函数") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("symbolName"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")
        val symbolName = FileUtils.extractString(arguments?.get("symbolName"))
        if (symbolName.isEmpty()) return errorResult("缺少 symbolName 参数")
        val editSessionId = FileUtils.extractString(arguments?.get("editSessionId"))
        val trace = FileUtils.extractBool(arguments?.get("trace"), false)

        // If Unidbg is available, use real emulation
        if (dispatch != null && dispatch.available()) {
            val argsArray = (arguments?.get("args") as? kotlinx.serialization.json.JsonArray)
            val dispatchArgs = JSONArray()
                .put(symbolName)
                .put(argsArray ?: JSONArray())
                .put(trace)
            val result = dispatch.dispatch(wsId, editSessionId, "call", symbolName, dispatchArgs)
            return okResult(result.toString())
        }

        // Fallback to ESIL instruction-level simulation when Unidbg is not available
        return esilFallback(wsId, symbolName, trace)
    }

    private suspend fun esilFallback(wsId: String, symbolName: String, trace: Boolean): McpToolResult {
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")

        return try {
            val elf = ElfParser(ws.file)
            val sym = elf.dynamicSymbols.find { it.name == symbolName }
                ?: return errorResult("符号不存在: $symbolName。先用 analyze_elf(view=list, subView=dynsyms) 查找。")

            if (!sym.isFunc) return errorResult("符号 '$symbolName' 不是函数类型")
            if (!sym.isExported) return errorResult("符号 '$symbolName' 不是导出函数")

            val esilEngine = AnalyzeEsilEngine()
            val esilArgs = buildJsonObject {
                put("workspaceId", wsId)
                put("locator", symbolName)
                put("stepCount", if (trace) 200 else 50)
            }
            val esilResult = esilEngine.execute(esilArgs)
            val esilText = esilResult.content.firstOrNull()?.text ?: "(无模拟输出)"

            okResult(buildString {
                appendLine("函数模拟执行: $symbolName (ESIL fallback — Unidbg not available)")
                appendLine("──────────────────────────────")
                appendLine("符号: $symbolName")
                appendLine("地址: 0x${"%x".format(sym.value)}")
                appendLine("大小: ${sym.size} bytes")
                appendLine("架构: ${ElfParser.machineName(elf.machine)}")
                appendLine()
                appendLine("── ESIL 模拟结果 ──")
                appendLine(esilText)
                appendLine()
                appendLine("注意: 完整 JNI 模拟需要 Unidbg 后端。当前为指令级 ESIL 模拟。")
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("模拟执行失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}