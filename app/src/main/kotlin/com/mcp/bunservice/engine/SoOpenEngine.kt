package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * so_open — 打开文件（.so / .apk / .dex / .bin / .elf）并创建工作区。
 *
 * action=open   打开指定路径的文件，返回 workspaceId
 * action=list   列出设备上可用的二进制文件
 */
class SoOpenEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "so_open",
        description = "【SO 分析入口】打开 SO/ELF/APK/DEX 文件并创建工作区。所有 .so/ELF 文件操作必须从 so_open 开始。" +
            "action=open（默认）打开指定路径；action=list 列出可用文件；action=open_url 下载远程 SO 后打开。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("description", "open（默认）| list | open_url")
                })
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "文件绝对路径或相对路径（action=open）。支持 ~ 展开。")
                })
                put("filePath", buildJsonObject {
                    put("type", "string")
                    put("description", "path 的别名")
                })
                put("url", buildJsonObject {
                    put("type", "string")
                    put("description", "http(s) URL，指向 .so/ELF 文件（action=open_url）")
                })
                put("outputName", buildJsonObject {
                    put("type", "string")
                    put("description", "下载后保存的文件名（action=open_url）")
                })
                put("prefix", buildJsonObject {
                    put("type", "string")
                    put("description", "路径/文件名前缀过滤（action=list）")
                })
                put("limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "最大返回数量（action=list），默认 50")
                })
                put("cursor", buildJsonObject {
                    put("type", "string")
                    put("description", "分页游标（action=list）")
                })
                put("temporary", buildJsonObject {
                    put("type", "boolean")
                    put("description", "临时工作区，不持久化（action=open/open_url）")
                })
            })
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val action = FileUtils.extractString(arguments?.get("action"), "open")

        return when (action) {
            "list" -> {
                val prefix = FileUtils.extractString(arguments?.get("prefix")).ifEmpty { null }
                val limit = FileUtils.extractInt(arguments?.get("limit"), 50)

                val files = WorkspaceManager.listFiles(prefix, limit)
                if (files.isEmpty()) {
                    return okResult(FileUtils.formatMixedOutput("(未找到二进制文件)", buildJsonObject {
                        put("前缀", prefix ?: "无")
                        put("上限", limit)
                    }))
                }

                val lines = files.mapIndexed { idx, f ->
                    val type = when {
                        f.name.endsWith(".apk", true) -> "[APK]"
                        f.name.endsWith(".dex", true) -> "[DEX]"
                        f.name.endsWith(".so", true) -> "[SO] "
                        f.name.endsWith(".bin", true) -> "[BIN]"
                        f.name.endsWith(".elf", true) -> "[ELF]"
                        else -> "[???]"
                    }
                    "${"%3d".format(idx + 1)}. $type ${f.absolutePath}  (${FileUtils.formatSize(f.length())})"
                }
                val content = "找到 ${files.size} 个文件:\n" + lines.joinToString("\n")

                okResult(FileUtils.formatMixedOutput(content, buildJsonObject {
                    put("数量", files.size)
                    put("前缀", prefix ?: "无")
                    put("上限", limit)
                }))
            }

            "open_url" -> {
                val url = FileUtils.extractString(arguments?.get("url"))
                if (url.isEmpty()) return errorResult("action=open_url 需要 url 参数")
                val outputName = FileUtils.extractString(arguments?.get("outputName"))
                try {
                    val savedPath = WorkspaceManager.downloadAndOpen(url, outputName)
                    val ws = WorkspaceManager.open(savedPath)
                    val fileType = detectFileType(ws.file)
                    okResult(FileUtils.formatMixedOutput(buildString {
                        appendLine("✓ 已下载并创建工作区")
                        appendLine("  ID: ${ws.id}")
                        appendLine("  文件: ${ws.file.name}")
                        appendLine("  路径: ${ws.file.absolutePath}")
                        appendLine("  大小: ${FileUtils.formatSize(ws.size)}")
                        appendLine("  类型: $fileType")
                        appendLine("  MD5(短): ${ws.md5Short}")
                    }.trimEnd(), buildJsonObject {
                        put("workspaceId", ws.id)
                        put("fileName", ws.file.name)
                        put("filePath", ws.file.absolutePath)
                        put("fileSize", ws.size)
                        put("fileType", fileType)
                        put("md5Short", ws.md5Short)
                    }))
                } catch (e: Exception) {
                    errorResult("下载或打开失败: ${e.message}")
                }
            }

            else -> {
                val path = FileUtils.extractString(arguments?.get("path"))
                    .ifBlank { FileUtils.extractString(arguments?.get("filePath")) }
                if (path.isEmpty()) {
                    return errorResult("缺少 path 参数")
                }

                try {
                    val ws = WorkspaceManager.open(path)
                    val fileType = detectFileType(ws.file)

                    okResult(FileUtils.formatMixedOutput(buildString {
                        appendLine("✓ 工作区已创建")
                        appendLine("  ID: ${ws.id}")
                        appendLine("  文件: ${ws.file.name}")
                        appendLine("  路径: ${ws.file.absolutePath}")
                        appendLine("  大小: ${FileUtils.formatSize(ws.size)}")
                        appendLine("  类型: $fileType")
                        appendLine("  MD5(短): ${ws.md5Short}")
                        appendLine("  打开时间: ${FileUtils.formatTime(ws.openedAt)}")
                    }.trimEnd(), buildJsonObject {
                        put("workspaceId", ws.id)
                        put("fileName", ws.file.name)
                        put("filePath", ws.file.absolutePath)
                        put("fileSize", ws.size)
                        put("fileType", fileType)
                        put("md5Short", ws.md5Short)
                        put("openedAt", ws.openedAt)
                    }))
                } catch (e: Exception) {
                    errorResult("打开文件失败: ${e.message}")
                }
            }
        }
    }

    private fun detectFileType(file: File): String {
        val name = file.name.lowercase()
        return when {
            name.endsWith(".apk") -> "APK"
            name.endsWith(".dex") -> "DEX"
            name.endsWith(".so") -> "ELF (SO)"
            name.endsWith(".bin") -> "RAW"
            name.endsWith(".elf") -> "ELF"
            else -> try {
                val magic = file.inputStream().use { it.readNBytes(4) }
                when {
                    magic.size >= 4 && magic[0] == 0x7f.toByte() && magic[1] == 'E'.code.toByte() &&
                        magic[2] == 'L'.code.toByte() && magic[3] == 'F'.code.toByte() -> "ELF"
                    magic.size >= 4 && magic[0] == 0x50.toByte() && magic[1] == 0x4b.toByte() &&
                        magic[2] == 0x03.toByte() && magic[3] == 0x04.toByte() -> "ZIP/APK"
                    magic.size >= 4 && magic[0] == 0x64.toByte() && magic[1] == 0x65.toByte() &&
                        magic[2] == 0x78.toByte() && magic[3] == 0x0a.toByte() -> "DEX"
                    else -> "UNKNOWN"
                }
            } catch (e: Exception) { "UNKNOWN" }
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}