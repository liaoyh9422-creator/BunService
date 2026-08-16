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
 * analyze_esil — 指令级模拟追踪。
 *
 * 简化版 ESIL：解码 ARM/AArch64 指令，模拟寄存器状态和内存访问。
 * 输出每步的寄存器快照和内存读写记录。
 */
class AnalyzeEsilEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "analyze_esil",
        description = "ESIL 指令级模拟追踪：寄存器快照 + 内存读写。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（可选）") })
                put("locator", buildJsonObject { put("type", "string"); put("description", "函数 locator 或十六进制 VA。接受 analyze_functions 返回的完整 locator、短函数名或 0x... 地址。") })
                put("addr", buildJsonObject { put("type", "string"); put("description", "十六进制虚拟地址备用（无函数符号时使用，如 0x1234）") })
                put("stepCount", buildJsonObject { put("type", "integer"); put("description", "模拟步数，默认 1，最大 1000") })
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
        val stepCount = FileUtils.extractInt(arguments?.get("stepCount"), 1).coerceIn(1, 1000)

        return try {
            val elf = ElfParser(ws.file)
            val textSec = elf.sectionByName(".text") ?: return errorResult("无 .text 节区")

            val (funcAddr, _) = resolveFunction(elf, locator)
                ?: return errorResult("未找到函数: $locator")

            val funcOff = (funcAddr - textSec.addr).toInt()
            if (funcOff < 0 || funcOff >= textSec.size) return errorResult("函数地址不在 .text 范围内")
            val textBytes = elf.readSectionBytes(textSec)

            // 模拟寄存器
            val regs = mutableMapOf<String, Long>()
            val memoryAccess = mutableListOf<Pair<String, Long>>()
            val trace = mutableListOf<String>()

            val isAArch64 = elf.machine == 0xB7
            val insnSize = 4

            var pc = funcOff
            var steps = 0

            while (steps < stepCount && pc + insnSize <= textBytes.size) {
                val insn = ByteBuffer.wrap(textBytes, pc, insnSize).order(ByteOrder.LITTLE_ENDIAN).int
                val addr = funcAddr + (pc - funcOff)
                val decoded = decodeInstruction(insn, addr, isAArch64, regs, memoryAccess)

                trace.add("  [${"%3d".format(steps)}] 0x${"%08x".format(addr)}: ${decoded.mnemonic}  ${decoded.operand}")
                if (decoded.regUpdate != null) {
                    regs[decoded.regUpdate.first] = decoded.regUpdate.second
                }
                trace.add("         ${formatRegs(regs)}")

                if (decoded.isBranch && decoded.branchTarget != null) {
                    val targetOff = (decoded.branchTarget - funcAddr).toInt()
                    if (targetOff >= 0 && targetOff < textBytes.size) {
                        pc = targetOff
                    } else {
                        trace.add("         (分支目标超出范围，停止)")
                        break
                    }
                } else {
                    pc += insnSize
                }
                steps++
            }

            okResult(buildString {
                appendLine("ESIL 模拟追踪: $locator")
                appendLine("地址: 0x${"%x".format(funcAddr)}  步数: $steps  架构: ${if (isAArch64) "AArch64" else "ARM32"}")
                appendLine("──────────────────────────────")
                trace.forEach { appendLine(it) }
                if (memoryAccess.isNotEmpty()) {
                    appendLine()
                    appendLine("内存访问 (${memoryAccess.size}):")
                    memoryAccess.take(20).forEach { (type, addr) ->
                        appendLine("  $type 0x${"%x".format(addr)}")
                    }
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("ESIL 模拟失败: ${e.message}")
        }
    }

    private data class DecodedInsn(
        val mnemonic: String,
        val operand: String,
        val isBranch: Boolean = false,
        val branchTarget: Long? = null,
        val regUpdate: Pair<String, Long>? = null,
    )

    private fun decodeInstruction(insn: Int, addr: Long, isAArch64: Boolean, regs: Map<String, Long>, memAccess: MutableList<Pair<String, Long>>): DecodedInsn {
        if (isAArch64) {
            // AArch64 指令解码（简化版）

            // MOV (immediate): 1101 0010 1xxx
            if ((insn ushr 23) == 0x69 || (insn ushr 23) == 0x6B) {
                val rd = insn and 0x1F
                val imm16 = (insn shr 5) and 0xFFFF
                val regName = "x$rd"
                return DecodedInsn("MOV", "$regName, #0x${"%x".format(imm16)}", regUpdate = regName to imm16.toLong())
            }

            // ADD (immediate): 1001 0001 xxxx
            if ((insn ushr 24) == 0x91) {
                val rd = insn and 0x1F
                val rn = (insn shr 5) and 0x1F
                val imm12 = (insn shr 10) and 0xFFF
                val result = (regs["x$rn"] ?: 0L) + imm12
                return DecodedInsn("ADD", "x$rd, x$rn, #$imm12", regUpdate = "x$rd" to result)
            }

            // SUB (immediate): 1101 0001 xxxx
            if ((insn ushr 24) == 0xD1) {
                val rd = insn and 0x1F
                val rn = (insn shr 5) and 0x1F
                val imm12 = (insn shr 10) and 0xFFF
                val result = (regs["x$rn"] ?: 0L) - imm12
                return DecodedInsn("SUB", "x$rd, x$rn, #$imm12", regUpdate = "x$rd" to result)
            }

            // BL: 1001 01xx
            if ((insn ushr 26) == 0x25) {
                val imm26 = insn and 0x3FFFFFF
                val offset = signExtend(imm26, 26) * 4
                val target = addr + offset
                return DecodedInsn("BL", "0x${"%x".format(target)}", isBranch = true, branchTarget = target, regUpdate = "x30" to (addr + 4))
            }

            // B: 0001 01xx
            if ((insn ushr 26) == 0x05) {
                val imm26 = insn and 0x3FFFFFF
                val offset = signExtend(imm26, 26) * 4
                val target = addr + offset
                return DecodedInsn("B", "0x${"%x".format(target)}", isBranch = true, branchTarget = target)
            }

            // RET: 1101 0110 0011 1111 0000 00xx xxxx 0000
            if ((insn and 0xFFFFFC1F.toInt()) == 0xD65F0000.toInt()) {
                val rn = (insn shr 5) and 0x1F
                val target = regs["x$rn"] ?: 0L
                return DecodedInsn("RET", "x$rn", isBranch = true, branchTarget = target)
            }

            // LDR (immediate, unsigned offset): 1111 1001 01xx
            if ((insn ushr 22) == 0x3E5) {
                val rt = insn and 0x1F
                val rn = (insn shr 5) and 0x1F
                val imm12 = (insn shr 10) and 0xFFF
                val base = regs["x$rn"] ?: 0L
                val target = base + imm12 * 8
                memAccess.add("READ" to target)
                return DecodedInsn("LDR", "x$rt, [x$rn, #$imm12]")
            }

            // STR (immediate, unsigned offset): 1111 1001 00xx
            if ((insn ushr 22) == 0x3E4) {
                val rt = insn and 0x1F
                val rn = (insn shr 5) and 0x1F
                val imm12 = (insn shr 10) and 0xFFF
                val base = regs["x$rn"] ?: 0L
                val target = base + imm12 * 8
                memAccess.add("WRITE" to target)
                return DecodedInsn("STR", "x$rt, [x$rn, #$imm12]")
            }

            return DecodedInsn(".word", "0x${"%08x".format(insn)}")
        } else {
            // ARM32 简化解码

            // BL: 1110 1011
            if ((insn ushr 24) == 0xEB) {
                val imm24 = insn and 0xFFFFFF
                val offset = signExtend(imm24, 24) * 4
                val target = addr + offset
                return DecodedInsn("BL", "0x${"%x".format(target)}", isBranch = true, branchTarget = target, regUpdate = "lr" to (addr + 4))
            }

            // B: 1110 1010
            if ((insn ushr 24) == 0xEA) {
                val imm24 = insn and 0xFFFFFF
                val offset = signExtend(imm24, 24) * 4
                val target = addr + offset
                return DecodedInsn("B", "0x${"%x".format(target)}", isBranch = true, branchTarget = target)
            }

            return DecodedInsn(".word", "0x${"%08x".format(insn)}")
        }
    }

    private fun formatRegs(regs: Map<String, Long>): String {
        if (regs.isEmpty()) return "(寄存器未修改)"
        return regs.entries.take(8).joinToString("  ") { "${it.key}=0x${"%x".format(it.value)}" }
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