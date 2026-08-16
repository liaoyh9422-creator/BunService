package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.edit.EditSessionManager
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * edit_asm — 汇编级补丁。edits[] 每项替换一条或多条指令。dryRun 预览。
 */
class EditAsmEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "edit_asm",
        description = "汇编级补丁（edits[] 替换指令；dryRun 预览）。每项 edit 指定指令偏移和汇编文本。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID") })
                put("locator", buildJsonObject { put("type", "string"); put("description", "函数/地址 locator。接受 so_function:file!name@0xVA、函数名或 0xVA。") })
                put("dryRun", buildJsonObject { put("type", "boolean"); put("description", "如果为 true，返回预览而不实际修改") })
                put("edits", buildJsonObject { put("type", "array"); put("description", "汇编编辑数组，每项含 instructionOffset 和 asm") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("editSessionId"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")
        val esId = FileUtils.extractString(arguments?.get("editSessionId"))
        if (esId.isEmpty()) return errorResult("缺少 editSessionId 参数")
        EditSessionManager.get(esId) ?: return errorResult("编辑会话不存在: $esId")
        val locator = FileUtils.extractString(arguments?.get("locator"))
        if (locator.isEmpty()) return errorResult("缺少 locator 参数")
        val dryRun = FileUtils.extractBool(arguments?.get("dryRun"), false)

        return try {
            val ws = WorkspaceManager.get(wsId)!!
            val elf = ElfParser(ws.file)
            val textSec = elf.sectionByName(".text") ?: return errorResult("无 .text 节区")

            val (funcAddr, _) = resolveFunction(elf, locator) ?: return errorResult("未找到函数: $locator")
            val funcOff = (funcAddr - textSec.addr).toInt()

            val editsArray = arguments?.get("edits") as? kotlinx.serialization.json.JsonArray
                ?: return errorResult("缺少 edits[] 数组")

            val patches = mutableListOf<Triple<Int, String, ByteArray>>()
            for (editElem in editsArray) {
                val edit = editElem as? JsonObject ?: continue
                val insnOffset = FileUtils.extractInt(edit.get("instructionOffset"), 0)
                val asm = FileUtils.extractString(edit.get("asm"))
                val bytes = assembleAArch64(asm) ?: assembleARM32(asm) ?: return errorResult("无法汇编指令: $asm")
                patches.add(Triple(insnOffset, asm, bytes))
            }

            if (dryRun) {
                return okResult(buildString {
                    appendLine("dryRun 预览: 汇编补丁 (${patches.size} edits)")
                    patches.forEachIndexed { i, (off, asm, bytes) ->
                        val fileOff = funcOff + off
                        val current = elf.readBytes(textSec.offset + fileOff, bytes.size.toLong())
                        appendLine("  [$i] offset=$off  VA=0x${"%x".format(funcAddr + off)}")
                        appendLine("      asm: $asm")
                        appendLine("      bytes: ${bytes.joinToString(" ") { "%02x".format(it) }}")
                        appendLine("      当前:  ${current.joinToString(" ") { "%02x".format(it) }}")
                    }
                }.trimEnd())
            }

            val sb = StringBuilder()
            sb.appendLine("✓ 汇编补丁已应用 (${patches.size} edits)")
            patches.forEachIndexed { i, (off, asm, bytes) ->
                val fileOff = textSec.offset + funcOff + off
                val msg = EditSessionManager.patchBytes(esId, fileOff, bytes, "asm", locator, asm)
                sb.appendLine("  [$i] $asm  @ 0x${"%x".format(funcAddr + off)}")
                sb.appendLine("      $msg")
            }
            okResult(sb.toString().trimEnd())
        } catch (e: Exception) {
            errorResult("汇编补丁失败: ${e.message}")
        }
    }

    private fun assembleAArch64(asm: String): ByteArray? {
        val upper = asm.trim().uppercase()
        // NOP
        if (upper == "NOP") return byteArrayOf(0x1f.toByte(), 0x20.toByte(), 0x03.toByte(), 0xd5.toByte())
        // RET
        if (upper == "RET" || upper.startsWith("RET X30")) return byteArrayOf(0xc0.toByte(), 0x03.toByte(), 0x5f.toByte(), 0xd6.toByte())
        // MOV X0, #0
        if (upper == "MOV X0, #0" || upper == "MOV W0, #0") return byteArrayOf(0x00.toByte(), 0x00.toByte(), 0x80.toByte(), 0xd2.toByte())
        // MOV X0, #1
        if (upper == "MOV X0, #1" || upper == "MOV W0, #1") return byteArrayOf(0x20.toByte(), 0x00.toByte(), 0x80.toByte(), 0xd2.toByte())
        // B (needs target, simplified: return null for complex)
        return null
    }

    private fun assembleARM32(asm: String): ByteArray? {
        val upper = asm.trim().uppercase()
        // NOP
        if (upper == "NOP") return byteArrayOf(0x00.toByte(), 0xf0.toByte(), 0x20.toByte(), 0xe3.toByte())
        // MOV R0, #0
        if (upper == "MOV R0, #0") return byteArrayOf(0x00.toByte(), 0x00.toByte(), 0xa0.toByte(), 0xe3.toByte())
        // BX LR
        if (upper == "BX LR") return byteArrayOf(0x1e.toByte(), 0xff.toByte(), 0x2f.toByte(), 0xe1.toByte())
        return null
    }

    private fun resolveFunction(elf: ElfParser, locator: String): Pair<Long, Long>? {
        val hexAddr = locator.removePrefix("0x").removePrefix("0X").toLongOrNull(16)
        if (hexAddr != null) return hexAddr to 0L
        val sym = elf.dynamicSymbols.find { it.name == locator && it.isFunc }
        if (sym != null) return sym.value to sym.size
        val match = elf.dynamicSymbols.find { it.name.contains(locator) && it.isFunc }
        if (match != null) return match.value to match.size
        return null
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}