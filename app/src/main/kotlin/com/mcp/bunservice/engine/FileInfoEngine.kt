package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * file_info — 获取工作区文件的详细信息。
 *
 * 基于 workspaceId 查询已打开文件的元信息：
 * 文件大小、MD5、修改时间、ELF magic 解析（类、位数、字节序）、行数。
 */
class FileInfoEngine : ToolEngine {

    override val tool = McpTool(
        name = "file_info",
        description = "获取工作区文件的详细信息：大小、MD5 短指纹、修改时间、ELF 头解析（类型/位数/字节序/机器架构）、文本行数。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject {
                    put("type", "string")
                    put("description", "工作区 ID（由 so_open 返回）")
                })
            })
            put("required", kotlinx.serialization.json.JsonArray(
                listOf(kotlinx.serialization.json.JsonPrimitive("workspaceId"))
            ))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) {
            return errorResult("缺少 workspaceId 参数")
        }

        val ws = WorkspaceManager.get(wsId)
            ?: return errorResult("工作区不存在: $wsId")

        val file = ws.file
        if (!file.exists()) {
            return errorResult("文件已被删除: ${file.absolutePath}")
        }

        // ELF 头解析
        val elfInfo = parseElfHeader(file)

        // 文本行数（仅对文本文件有意义，但对 SO 也能给出字节数）
        val lineCount = try {
            if (file.length() < 5_000_000) file.readLines().size else -1
        } catch (e: Exception) { -1 }

        val content = buildString {
            appendLine("文件信息: ${file.name}")
            appendLine("──────────────────────────────")
            appendLine("工作区 ID: ${ws.id}")
            appendLine("文件路径: ${file.absolutePath}")
            appendLine("文件大小: ${FileUtils.formatSize(file.length())} (${file.length()} bytes)")
            appendLine("MD5(短): ${ws.md5Short}")
            appendLine("修改时间: ${FileUtils.formatTime(file.lastModified())}")
            if (elfInfo != null) {
                appendLine("── ELF 头 ──")
                appendLine("  类型: ${elfInfo.elfType}")
                appendLine("  位数: ${elfInfo.bits}")
                appendLine("  字节序: ${elfInfo.endianness}")
                appendLine("  机器: ${elfInfo.machine}")
                appendLine("  入口点: 0x${elfInfo.entry}")
            }
            if (lineCount >= 0) {
                appendLine("文本行数: $lineCount")
            }
        }.trimEnd()

        return okResult(FileUtils.formatMixedOutput(content, buildJsonObject {
            put("workspaceId", ws.id)
            put("fileName", file.name)
            put("filePath", file.absolutePath)
            put("fileSize", file.length())
            put("md5Short", ws.md5Short)
            put("lastModified", file.lastModified())
            if (elfInfo != null) {
                put("isELF", true)
                put("elfType", elfInfo.elfType)
                put("bits", elfInfo.bits)
                put("endianness", elfInfo.endianness)
                put("machine", elfInfo.machine)
                put("entry", elfInfo.entry)
            } else {
                put("isELF", false)
            }
            if (lineCount >= 0) put("lineCount", lineCount)
        }))
    }

    private data class ElfInfo(
        val elfType: String,
        val bits: String,
        val endianness: String,
        val machine: String,
        val entry: String,
    )

    private fun parseElfHeader(file: File): ElfInfo? {
        return try {
            val bytes = file.inputStream().use { it.readNBytes(64) }
            if (bytes.size < 16) return null
            if (bytes[0] != 0x7f.toByte() || bytes[1] != 'E'.code.toByte() ||
                bytes[2] != 'L'.code.toByte() || bytes[3] != 'F'.code.toByte()) return null

            val is64bit = bytes[4] == 2.toByte()
            val isLittleEndian = bytes[5] == 1.toByte()

            val bits = if (is64bit) "64-bit" else "32-bit"
            val endianness = if (isLittleEndian) "Little Endian" else "Big Endian"

            val typeCode = if (isLittleEndian) {
                (bytes[16].toInt() and 0xFF) or ((bytes[17].toInt() and 0xFF) shl 8)
            } else {
                ((bytes[16].toInt() and 0xFF) shl 8) or (bytes[17].toInt() and 0xFF)
            }
            val elfType = when (typeCode) {
                1 -> "ET_REL (可重定位)"
                2 -> "ET_EXEC (可执行)"
                3 -> "ET_DYN (共享库)"
                4 -> "ET_CORE (核心转储)"
                else -> "未知 (0x${"%04x".format(typeCode)})"
            }

            val machineCode = if (isLittleEndian) {
                (bytes[18].toInt() and 0xFF) or ((bytes[19].toInt() and 0xFF) shl 8)
            } else {
                ((bytes[18].toInt() and 0xFF) shl 8) or (bytes[19].toInt() and 0xFF)
            }
            val machine = when (machineCode) {
                0x28 -> "ARM (32-bit)"
                0xB7 -> "AArch64 (ARM64)"
                0x03 -> "x86"
                0x3E -> "x86_64"
                0x08 -> "MIPS"
                else -> "未知 (0x${"%04x".format(machineCode)})"
            }

            val entry = if (is64bit && isLittleEndian) {
                var v = 0L
                for (i in 7 downTo 0) {
                    v = (v shl 8) or (bytes[24 + i].toLong() and 0xFF)
                }
                "%016x".format(v)
            } else if (!is64bit && isLittleEndian) {
                var v = 0L
                for (i in 3 downTo 0) {
                    v = (v shl 8) or (bytes[24 + i].toLong() and 0xFF)
                }
                "%08x".format(v)
            } else {
                "n/a"
            }

            ElfInfo(elfType, bits, endianness, machine, entry)
        } catch (e: Exception) {
            null
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}