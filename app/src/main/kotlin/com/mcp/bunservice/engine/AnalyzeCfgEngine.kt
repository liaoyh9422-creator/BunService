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
 * analyze_cfg — 函数控制流图。
 *
 * 通过解析 .text 节区中的 ARM/AArch64 分支指令（B/BL/BLX/CBZ/CBNZ/TBZ/TBNZ）
 * 推断基本块边界和跳转边，构建简化版 CFG。
 */
class AnalyzeCfgEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "analyze_cfg",
        description = "函数控制流图（CFG）：基本块 + 跳转边。输入函数名或十六进制地址。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（可选）") })
                put("locator", buildJsonObject { put("type", "string"); put("description", "函数名或十六进制地址（如 0x1234）。接受 analyze_functions 返回的完整 locator 或短函数名。") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("locator"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")
        val ws = WorkspaceManager.get(wsId) ?: return errorResult("工作区不存在: $wsId")
        val locator = FileUtils.extractString(arguments?.get("locator"))
        if (locator.isEmpty()) return errorResult("缺少 locator 参数")

        return try {
            val elf = ElfParser(ws.file)
            val textSec = elf.sectionByName(".text") ?: return errorResult("无 .text 节区")

            // 解析 locator → 函数地址和大小
            val (funcAddr, funcSize) = resolveFunction(elf, locator)
                ?: return errorResult("未找到函数: $locator")

            val funcOff = (funcAddr - textSec.addr).toInt()
            if (funcOff < 0 || funcOff >= textSec.size) return errorResult("函数地址不在 .text 范围内")
            val textBytes = elf.readSectionBytes(textSec)
            val size = if (funcSize > 0) funcSize.toInt().coerceAtMost(textBytes.size - funcOff) else minOf(512, textBytes.size - funcOff)

            // 扫描分支指令
            val branches = scanBranches(textBytes, funcOff, size, funcAddr, elf.machine, elf.is64bit)

            // 构建基本块
            val blockStarts = mutableSetOf(funcAddr)
            branches.forEach { b ->
                blockStarts.add(b.targetAddr)
                if (b.isConditional) blockStarts.add(b.fallThroughAddr)
            }
            val sortedBlocks = blockStarts.sorted()

            okResult(buildString {
                appendLine("控制流图: $locator")
                appendLine("地址: 0x${"%x".format(funcAddr)}  大小: $size bytes")
                appendLine("──────────────────────────────")
                appendLine("基本块: ${sortedBlocks.size}")
                sortedBlocks.forEachIndexed { i, addr ->
                    val endAddr = sortedBlocks.getOrNull(i + 1)?.let { it - 1 } ?: (funcAddr + size - 1)
                    appendLine("  BB$i: 0x${"%x".format(addr)} - 0x${"%x".format(endAddr)}")
                }
                appendLine()
                if (branches.isNotEmpty()) {
                    appendLine("跳转边 (${branches.size}):")
                    branches.forEach { b ->
                        val arrow = if (b.isConditional) "-->" else "==>"
                        appendLine("  0x${"%x".format(b.fromAddr)} $arrow 0x${"%x".format(b.targetAddr)} [${b.instruction}]")
                    }
                } else {
                    appendLine("(未发现分支指令，可能为线性函数)")
                }
            }.trimEnd())
        } catch (e: Exception) {
            errorResult("CFG 分析失败: ${e.message}")
        }
    }

    private data class Branch(val fromAddr: Long, val targetAddr: Long, val fallThroughAddr: Long, val isConditional: Boolean, val instruction: String)

    private fun resolveFunction(elf: ElfParser, locator: String): Pair<Long, Long>? {
        // 尝试作为地址
        val hexAddr = locator.removePrefix("0x").removePrefix("0X").toLongOrNull(16)
        if (hexAddr != null) return hexAddr to 0L

        // 按名称查找
        val sym = elf.dynamicSymbols.find { it.name == locator && it.isFunc }
        if (sym != null) return sym.value to sym.size

        // 前缀匹配
        val match = elf.dynamicSymbols.find { it.name.contains(locator) && it.isFunc }
        if (match != null) return match.value to match.size

        return null
    }

    private fun scanBranches(bytes: ByteArray, funcOff: Int, size: Int, funcAddr: Long, machine: Int, is64bit: Boolean): List<Branch> {
        val branches = mutableListOf<Branch>()

        if (machine == 0xB7) { // AArch64
            // AArch64 指令固定 4 字节
            var i = funcOff
            while (i + 4 <= funcOff + size && i + 4 <= bytes.size) {
                val insn = ByteBuffer.wrap(bytes, i, 4).order(ByteOrder.LITTLE_ENDIAN).int
                val addr = funcAddr + (i - funcOff)

                // B ( unconditional ): 0001 01xx xxxx xxxx xxxx xxxx xxxx xxxx
                if ((insn ushr 26) == 0x05) {
                    val imm26 = insn and 0x3FFFFFF
                    val offset = signExtend(imm26, 26) * 4
                    val target = addr + offset
                    branches.add(Branch(addr, target, addr + 4, false, "B"))
                }
                // BL: 1001 01xx
                else if ((insn ushr 26) == 0x25) {
                    val imm26 = insn and 0x3FFFFFF
                    val offset = signExtend(imm26, 26) * 4
                    val target = addr + offset
                    branches.add(Branch(addr, target, addr + 4, true, "BL"))
                }
                // CBZ/CBNZ: 011 010x0 / 011 011x0
                else if ((insn ushr 25) in listOf(0x34, 0x35, 0xB4, 0xB5)) {
                    val imm19 = (insn shr 5) and 0x7FFFF
                    val offset = signExtend(imm19, 19) * 4
                    val target = addr + offset
                    val name = if ((insn and (1 shl 24)) != 0) "CBNZ" else "CBZ"
                    branches.add(Branch(addr, target, addr + 4, true, name))
                }
                // TBZ/TBNZ: 011 011x
                else if ((insn shr 24) in listOf(0x36, 0x37, 0xB6, 0xB7)) {
                    val imm14 = (insn shr 5) and 0x3FFF
                    val offset = signExtend(imm14, 14) * 4
                    val target = addr + offset
                    val name = if ((insn and (1 shl 24)) != 0) "TBNZ" else "TBZ"
                    branches.add(Branch(addr, target, addr + 4, true, name))
                }
                i += 4
            }
        } else if (machine == 0x28) { // ARM32
            // Thumb 模式（简化：按 2 字节扫描 BL）
            var i = funcOff
            while (i + 4 <= funcOff + size && i + 4 <= bytes.size) {
                val insn = ByteBuffer.wrap(bytes, i, 4).order(ByteOrder.LITTLE_ENDIAN).int
                val addr = funcAddr + (i - funcOff)

                // BL (ARM): 1110 1011 xxxx xxxx xxxx xxxx xxxx xxxx
                if ((insn ushr 24) == 0xEB) {
                    val imm24 = insn and 0xFFFFFF
                    val offset = signExtend(imm24, 24) * 4
                    val target = addr + offset
                    branches.add(Branch(addr, target, addr + 4, true, "BL"))
                }
                // B (ARM): 1110 1010
                else if ((insn ushr 24) == 0xEA) {
                    val imm24 = insn and 0xFFFFFF
                    val offset = signExtend(imm24, 24) * 4
                    val target = addr + offset
                    branches.add(Branch(addr, target, addr + 4, false, "B"))
                }
                i += 4
            }
        }

        return branches
    }

    private fun signExtend(value: Int, bits: Int): Long {
        val mask = 1L shl (bits - 1)
        return ((value.toLong() and ((1L shl bits) - 1)) xor mask) - mask
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}