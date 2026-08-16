package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * read_disasm — 反汇编（按函数/地址返回汇编）。
 * 支持 AArch64 和 ARM32 指令解码。
 */
class ReadDisasmEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "read_disasm",
        description = "反汇编：按函数/地址返回汇编指令。支持 AArch64 和 ARM32（含 Thumb 模式）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（可选）") })
                put("locator", buildJsonObject { put("type", "string"); put("description", "函数 locator。接受 analyze_functions 返回的完整 locator 或短函数名。") })
                put("limit", buildJsonObject { put("type", "integer"); put("description", "最大指令数") })
                put("cursor", buildJsonObject { put("type", "string"); put("description", "分页游标") })
                put("instructionOffset", buildJsonObject { put("type", "integer"); put("description", "跳过 N 条指令") })
                put("byteOffset", buildJsonObject { put("type", "integer"); put("description", "函数内字节偏移") })
                put("maxBytes", buildJsonObject { put("type", "integer"); put("description", "最大读取字节数") })
                put("addr", buildJsonObject { put("type", "string"); put("description", "十六进制虚拟地址备用；ARM32 Thumb 可能使用奇数地址或 thumb=true") })
                put("thumb", buildJsonObject { put("type", "boolean"); put("description", "强制 ARM32 Thumb 模式") })
                put("mode", buildJsonObject { put("type", "string"); put("description", "auto | arm | thumb") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        val locator = FileUtils.extractString(arguments?.get("locator")).ifBlank {
            FileUtils.extractString(arguments?.get("addr"))
        }
        if (locator.isEmpty()) return errorResult("缺少 locator 或 addr 参数")
        val limit = FileUtils.extractInt(arguments?.get("limit"), 50)
        val maxBytes = FileUtils.extractInt(arguments?.get("maxBytes"), 4096)
        val byteOffset = FileUtils.extractInt(arguments?.get("byteOffset"), 0)
        val thumb = FileUtils.extractBool(arguments?.get("thumb"), false)
        val mode = FileUtils.extractString(arguments?.get("mode"), "auto")

        return try {
            val elf = ElfParser(ws.file)
            val textSec = elf.sectionByName(".text") ?: return errorResult("无 .text 节区")

            val (funcAddr, funcSize) = resolveFunction(elf, locator)
                ?: return errorResult("未找到函数: $locator")

            val funcOff = (funcAddr - textSec.addr).toInt() + byteOffset
            if (funcOff < 0 || funcOff >= textSec.size) return errorResult("地址不在 .text 范围内")
            val textBytes = elf.readSectionBytes(textSec)
            val readSize = if (funcSize > 0) funcSize.toInt().coerceAtMost(maxBytes) else minOf(maxBytes, textBytes.size - funcOff)

            val isAArch64 = elf.machine == 0xB7
            val useThumb = mode == "thumb" || (mode == "auto" && thumb)

            val instructions = if (isAArch64) {
                disasmAArch64(textBytes, funcOff, readSize, funcAddr, limit)
            } else {
                disasmARM32(textBytes, funcOff, readSize, funcAddr, limit, useThumb)
            }

            if (instructions.isEmpty()) return okResult("(无法解码指令)")

            okResult(buildString {
                appendLine("反汇编: $locator (0x${"%x".format(funcAddr)})")
                appendLine("架构: ${if (isAArch64) "AArch64" else if (useThumb) "ARM32 Thumb" else "ARM32"}")
                appendLine("──────────────────────────────")
                instructions.forEach { (addr, hex, text) ->
                    appendLine("  0x${"%08x".format(addr)}: ${hex}  ${text}")
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("反汇编失败: ${e.message}")
        }
    }

    private data class Insn(val addr: Long, val hex: String, val text: String)

    private fun disasmAArch64(bytes: ByteArray, offset: Int, size: Int, baseAddr: Long, limit: Int): List<Insn> {
        val result = mutableListOf<Insn>()
        var i = offset
        var count = 0
        while (i + 4 <= offset + size && i + 4 <= bytes.size && count < limit) {
            val insn = ByteBuffer.wrap(bytes, i, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val addr = baseAddr + (i - offset)
            val hex = "%08x".format(insn)
            val text = decodeAArch64(insn, addr)
            result.add(Insn(addr, hex, text))
            i += 4
            count++
        }
        return result
    }

    private fun disasmARM32(bytes: ByteArray, offset: Int, size: Int, baseAddr: Long, limit: Int, thumb: Boolean): List<Insn> {
        val result = mutableListOf<Insn>()
        var i = offset
        var count = 0
        val insnSize = if (thumb) 2 else 4
        while (i + insnSize <= offset + size && i + insnSize <= bytes.size && count < limit) {
            val addr = baseAddr + (i - offset)
            if (thumb) {
                val insn = ByteBuffer.wrap(bytes, i, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                val hex = "%04x".format(insn)
                val text = decodeThumb(insn, addr)
                result.add(Insn(addr, hex, text))
            } else {
                val insn = ByteBuffer.wrap(bytes, i, 4).order(ByteOrder.LITTLE_ENDIAN).int
                val hex = "%08x".format(insn)
                val text = decodeARM32(insn, addr)
                result.add(Insn(addr, hex, text))
            }
            i += insnSize
            count++
        }
        return result
    }

    private fun decodeAArch64(insn: Int, addr: Long): String {
        // B
        if ((insn ushr 26) == 0x05) {
            val imm26 = insn and 0x3FFFFFF
            val offset = signExtend(imm26, 26) * 4
            return "B 0x${"%x".format(addr + offset)}"
        }
        // BL
        if ((insn ushr 26) == 0x25) {
            val imm26 = insn and 0x3FFFFFF
            val offset = signExtend(imm26, 26) * 4
            return "BL 0x${"%x".format(addr + offset)}"
        }
        // RET
        if ((insn and 0xFFFFFC1F.toInt()) == 0xD65F0000.toInt()) {
            val rn = (insn shr 5) and 0x1F
            return "RET x$rn"
        }
        // MOV (immediate)
        if ((insn ushr 23) == 0x69 || (insn ushr 23) == 0x6B) {
            val rd = insn and 0x1F
            val imm16 = (insn shr 5) and 0xFFFF
            return "MOV x$rd, #0x${"%x".format(imm16)}"
        }
        // ADD (immediate)
        if ((insn ushr 24) == 0x91) {
            val rd = insn and 0x1F
            val rn = (insn shr 5) and 0x1F
            val imm12 = (insn shr 10) and 0xFFF
            return "ADD x$rd, x$rn, #$imm12"
        }
        // SUB (immediate)
        if ((insn ushr 24) == 0xD1) {
            val rd = insn and 0x1F
            val rn = (insn shr 5) and 0x1F
            val imm12 = (insn shr 10) and 0xFFF
            return "SUB x$rd, x$rn, #$imm12"
        }
        // LDR (immediate)
        if ((insn ushr 22) == 0x3E5) {
            val rt = insn and 0x1F
            val rn = (insn shr 5) and 0x1F
            val imm12 = (insn shr 10) and 0xFFF
            return "LDR x$rt, [x$rn, #$imm12]"
        }
        // STR (immediate)
        if ((insn ushr 22) == 0x3E4) {
            val rt = insn and 0x1F
            val rn = (insn shr 5) and 0x1F
            val imm12 = (insn shr 10) and 0xFFF
            return "STR x$rt, [x$rn, #$imm12]"
        }
        // STP / LDP (simplified)
        if ((insn ushr 22) in listOf(0x2A4, 0x2A5, 0x2A0, 0x2A1)) {
            val rt = insn and 0x1F
            val rn = (insn shr 5) and 0x1F
            val rt2 = (insn shr 10) and 0x1F
            val isLoad = (insn and (1 shl 22)) != 0
            return "${if (isLoad) "LDP" else "STP"} x$rt, x$rt2, [x$rn]"
        }
        // NOP
        if (insn == 0xD503201F.toInt()) return "NOP"
        // BR
        if ((insn and 0xFFFFFC1F.toInt()) == 0xD61F0000.toInt()) {
            val rn = (insn shr 5) and 0x1F
            return "BR x$rn"
        }
        // BLR
        if ((insn and 0xFFFFFC1F.toInt()) == 0xD63F0000.toInt()) {
            val rn = (insn shr 5) and 0x1F
            return "BLR x$rn"
        }
        // CBZ/CBNZ
        if ((insn ushr 25) in listOf(0x34, 0x35, 0xB4, 0xB5)) {
            val rt = insn and 0x1F
            val imm19 = (insn shr 5) and 0x7FFFF
            val offset = signExtend(imm19, 19) * 4
            val name = if ((insn and (1 shl 24)) != 0) "CBNZ" else "CBZ"
            return "$name x$rt, 0x${"%x".format(addr + offset)}"
        }
        // TBZ/TBNZ
        if ((insn shr 24) in listOf(0x36, 0x37, 0xB6, 0xB7)) {
            val rt = insn and 0x1F
            val imm14 = (insn shr 5) and 0x3FFF
            val offset = signExtend(imm14, 14) * 4
            val name = if ((insn and (1 shl 24)) != 0) "TBNZ" else "TBZ"
            return "$name x$rt, 0x${"%x".format(addr + offset)}"
        }
        // CMP (immediate)
        if ((insn ushr 24) == 0xF1) {
            val rn = (insn shr 5) and 0x1F
            val imm12 = (insn shr 10) and 0xFFF
            return "CMP x$rn, #$imm12"
        }
        return ".word 0x${"%08x".format(insn)}"
    }

    private fun decodeARM32(insn: Int, addr: Long): String {
        // BL
        if ((insn ushr 24) == 0xEB) {
            val imm24 = insn and 0xFFFFFF
            val offset = signExtend(imm24, 24) * 4
            return "BL 0x${"%x".format(addr + offset)}"
        }
        // B
        if ((insn ushr 24) == 0xEA) {
            val imm24 = insn and 0xFFFFFF
            val offset = signExtend(imm24, 24) * 4
            return "B 0x${"%x".format(addr + offset)}"
        }
        // BX
        if ((insn and 0xFFFFFF0F.toInt()) == 0xE12FFF10.toInt()) {
            val rm = (insn shr 0) and 0xF
            return "BX r$rm"
        }
        // MOV
        if ((insn and 0xFFF0000F.toInt()) == 0xE1A00000.toInt()) {
            val rd = (insn shr 12) and 0xF
            val rm = insn and 0xF
            return "MOV r$rd, r$rm"
        }
        // PUSH
        if ((insn and 0xFFFF0000.toInt()) == 0xE92D0000.toInt()) {
            return "PUSH {...}"
        }
        // POP
        if ((insn and 0xFFFF0000.toInt()) == 0xE8BD0000.toInt()) {
            return "POP {...}"
        }
        return ".word 0x${"%08x".format(insn)}"
    }

    private fun decodeThumb(insn: Int, addr: Long): String {
        // BL (Thumb-2, simplified)
        if ((insn and 0xF800) == 0xF000) {
            return "BL.W ..."
        }
        // B (conditional)
        if ((insn and 0xF800) == 0xD000) {
            val offset = signExtend(insn and 0xFF, 8) * 2
            return "B 0x${"%x".format(addr + offset)}"
        }
        // B (unconditional)
        if ((insn and 0xF800) == 0xE000) {
            val offset = signExtend(insn and 0x7FF, 11) * 2
            return "B 0x${"%x".format(addr + offset)}"
        }
        // BX
        if ((insn and 0xFF87) == 0x4700) {
            val rm = (insn shr 3) and 0xF
            return "BX r$rm"
        }
        // MOV
        if ((insn and 0xFF00) == 0x4600) {
            val rd = (insn and 0x7) + ((insn shr 4) and 0x8)
            val rm = (insn shr 3) and 0xF
            return "MOV r$rd, r$rm"
        }
        return ".hword 0x${"%04x".format(insn)}"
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

    private fun signExtend(value: Int, bits: Int): Long {
        val mask = 1L shl (bits - 1)
        return ((value.toLong() and ((1L shl bits) - 1)) xor mask) - mask
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}