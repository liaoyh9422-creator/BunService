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
 * emulate_dump — 内存转储（加载 SO 后读取指定地址的内存）。
 *
 * 委托给 UnidbgDispatch 的 "dump" op，使用真实 Unidbg 运行时内存读取。
 */
class EmulateDumpEngine(
    private val dispatch: UnidbgDispatch? = null,
) : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "emulate_dump",
        description = "内存转储：加载 SO 后读取指定地址的内存。将模块基址加到 ELF RVA/VA 上。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（可选）") })
                put("addr", buildJsonObject { put("type", "string"); put("description", "十六进制绝对虚拟地址（模块基址 + ELF RVA/VA）") })
                put("size", buildJsonObject { put("type", "integer"); put("description", "转储字节数 (1-65536)") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("addr"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        val addrStr = FileUtils.extractString(arguments?.get("addr"))
        if (addrStr.isEmpty()) return errorResult("缺少 addr 参数")
        val size = FileUtils.extractInt(arguments?.get("size"), 256).coerceIn(1, 65536)
        val editSessionId = FileUtils.extractString(arguments?.get("editSessionId"))

        // If Unidbg is available, use real runtime memory dump
        if (dispatch != null && dispatch.available()) {
            val dispatchArgs = JSONArray()
                .put(addrStr)
                .put(size)
            val result = dispatch.dispatch(wsId, editSessionId, "dump", "", dispatchArgs)
            return okResult(result.toString())
        }

        // Fallback to file offset reading when Unidbg is not available
        return fileOffsetFallback(wsId, addrStr, size)
    }

    private fun fileOffsetFallback(wsId: String, addrStr: String, size: Int): McpToolResult {
        val addr = addrStr.removePrefix("0x").removePrefix("0X").toLongOrNull(16)
            ?: return errorResult("addr 必须是十六进制地址: $addrStr")

        return try {
            val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
            val elf = ElfParser(ws.file)

            val fileOffset = elf.vaToOffset(addr)
                ?: return errorResult("地址 0x${"%x".format(addr)} 不在任何 LOAD 段内。请使用模块基址 + ELF VA。")

            val bytes = elf.readBytes(fileOffset, size.toLong())

            okResult(buildString {
                appendLine("内存转储: 0x${"%x".format(addr)} (file-offset fallback — Unidbg not available)")
                appendLine("──────────────────────────────")
                appendLine("VA: 0x${"%x".format(addr)}  文件偏移: 0x${"%x".format(fileOffset)}  大小: ${bytes.size} bytes")
                appendLine()
                var i = 0
                while (i < bytes.size) {
                    val va = addr + i
                    val hex = StringBuilder()
                    val ascii = StringBuilder()
                    for (j in 0 until 16) {
                        if (i + j < bytes.size) {
                            val b = bytes[i + j]
                            hex.append("%02x ".format(b))
                            ascii.append(if (b in 32..126) b.toInt().toChar() else '.')
                        } else { hex.append("   ") }
                        if (j == 7) hex.append(" ")
                    }
                    appendLine("  0x${"%08x".format(va)}  ${hex}  ${ascii}")
                    i += 16
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("内存转储失败: ${e.message}")
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}