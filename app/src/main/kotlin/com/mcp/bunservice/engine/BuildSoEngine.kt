package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.edit.EditSessionManager
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * build_so — 构建补丁后的 SO（action=build 输出文件 / action=list 列出已构建）。
 *
 * 对齐 SOMCP ToolCatalog.buildSo + EngineRuntimeBuild 精细度：
 *  - buildMany 多变体构建
 *  - checksums（sha256/md5/crc32）
 *  - conflictStrategy: skip | overwrite | rename
 *  - patch-report JSON 副文件（含完整 patch 列表）
 *  - writeReport / writeToWorkDir 支持
 */
class BuildSoEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "build_so",
        description = "构建补丁后的 SO 到文件，或列出已构建输出。支持单次和多变体构建。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject { put("type", "string"); put("description", "build（默认）| list") })
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID（build）") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID（build）") })
                put("outputName", buildJsonObject { put("type", "string"); put("description", "输出文件名（build）") })
                 put("outputs", buildJsonObject { put("type", "array"); put("description", "多变体输出数组 [{outputName, conflictStrategy, writeReport}]") })
                put("conflictStrategy", buildJsonObject { put("type", "string"); put("description", "skip | overwrite | rename（默认）") })
                put("writeReport", buildJsonObject { put("type", "boolean"); put("description", "写入 patch-report JSON 副文件") })
                put("prefix", buildJsonObject { put("type", "string"); put("description", "文件前缀过滤（list）") })
                put("limit", buildJsonObject { put("type", "integer"); put("description", "最大条目数（list）") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("editSessionId"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val action = FileUtils.extractString(arguments?.get("action"), "build")

        return when (action) {
            "list" -> {
                val prefix = FileUtils.extractString(arguments?.get("prefix"))
                val limit = FileUtils.extractInt(arguments?.get("limit"), 200)
                val sessionDir = File(FileUtils.expandPath("~"), "bunservice_sessions")
                if (!sessionDir.exists()) return okResult("(无已构建输出)")

                val files = sessionDir.listFiles { f -> f.name.contains(".patched") || f.name.contains(".edit-") }
                    ?.filter { prefix.isEmpty() || it.name.contains(prefix) }
                    ?.sortedByDescending { it.lastModified() }
                    ?.take(limit)
                    ?: emptyList()

                if (files.isEmpty()) {
                    okResult("(无已构建输出)")
                } else {
                    okResult(buildString {
                        appendLine("已构建输出 (${files.size}):")
                        files.forEach { f -> appendLine("  ${f.name}  (${FileUtils.formatSize(f.length())})  ${FileUtils.formatTime(f.lastModified())}") }
                    }.trimEnd())
                }
            }

            else -> {
                val esId = FileUtils.extractString(arguments?.get("editSessionId"))
                if (esId.isEmpty()) return errorResult("缺少 editSessionId 参数")
                val session = EditSessionManager.get(esId) ?: return errorResult("编辑会话不存在: $esId")
                val conflictStrategy = FileUtils.extractString(arguments?.get("conflictStrategy"), "rename")
                val writeReport = FileUtils.extractBool(arguments?.get("writeReport"), true)

                // Check for multi-variant outputs
                val outputsArray = arguments?.get("outputs")
                if (outputsArray != null && outputsArray is kotlinx.serialization.json.JsonArray && outputsArray.size > 0) {
                    // Multi-variant build
                    return try {
                        val variants = mutableListOf<EditSessionManager.BuildVariant>()
                        for (i in 0 until outputsArray.size) {
                            val item = outputsArray[i] as? JsonObject ?: continue
                            variants.add(EditSessionManager.BuildVariant(
                                outputName = FileUtils.extractString(item["outputName"]),
                                conflictStrategy = FileUtils.extractString(item["conflictStrategy"], conflictStrategy),
                                writeReport = FileUtils.extractBool(item["writeReport"], writeReport),
                            ))
                        }
                        if (variants.isEmpty()) return errorResult("outputs 数组为空或无有效条目")

                        val results = EditSessionManager.buildMany(esId, variants)
                        val sessionBytes = session.file.readBytes()
                        val cs = EditSessionManager.checksums(sessionBytes)

                        okResult(buildString {
                            appendLine("✓ 多变体构建完成 (${results.size})")
                            appendLine("──────────────────────────────")
                            results.forEachIndexed { i, r ->
                                appendLine("[$i] ${r.outputPath}")
                                appendLine("  大小: ${FileUtils.formatSize(r.size)}")
                                appendLine("  sha256: ${r.checksums.sha256}")
                                appendLine("  md5: ${r.checksums.md5}")
                                appendLine("  crc32: ${r.checksums.crc32}")
                                appendLine("  策略: ${r.conflictStrategy}")
                                r.reportPath?.let { appendLine("  报告: $it") }
                            }
                            appendLine()
                            appendLine("── 公共校验 ──")
                            appendLine("  sha256: ${cs.sha256}")
                            appendLine("  revision: ${session.revision}")
                            appendLine("  patches: ${session.patches.size}")
                        }.trimEnd())
                    } catch (e: Exception) {
                        errorResult("多变体构建失败: ${e.message}")
                    }
                }

                // Single build
                return try {
                    val outputName = FileUtils.extractString(arguments?.get("outputName"))
                    val outFile = EditSessionManager.build(esId, outputName, conflictStrategy)

                    val sessionBytes = session.file.readBytes()
                    val cs = EditSessionManager.checksums(sessionBytes)

                    val sb = StringBuilder()
                    sb.appendLine("✓ SO 构建完成")
                    sb.appendLine("  输出: ${outFile.absolutePath}")
                    sb.appendLine("  大小: ${FileUtils.formatSize(outFile.length())}")
                    sb.appendLine("  策略: $conflictStrategy")
                    sb.appendLine("  sha256: ${cs.sha256}")
                    sb.appendLine("  md5: ${cs.md5}")
                    sb.appendLine("  crc32: ${cs.crc32}")
                    sb.appendLine("  revision: ${session.revision}")
                    sb.appendLine("  patches: ${session.patches.size}")

                    if (writeReport) {
                        val reportFile = File(outFile.parentFile, "${outFile.name}.report.json")
                        val report = buildString {
                            appendLine("{")
                            appendLine("  \"output\": \"${outFile.name}\",")
                            appendLine("  \"size\": ${outFile.length()},")
                            appendLine("  \"sessionId\": \"${session.id}\",")
                            appendLine("  \"workspaceId\": \"${session.workspaceId}\",")
                            appendLine("  \"revision\": ${session.revision},")
                            appendLine("  \"snapshots\": ${session.snapshots.size},")
                            appendLine("  \"activePatches\": ${session.patches.size},")
                            appendLine("  \"undonePatches\": ${session.undone.size},")
                            appendLine("  \"checksums\": {")
                            appendLine("    \"sha256\": \"${cs.sha256}\",")
                            appendLine("    \"md5\": \"${cs.md5}\",")
                            appendLine("    \"crc32\": ${cs.crc32}")
                            appendLine("  },")
                            appendLine("  \"patches\": [")
                            session.patches.forEachIndexed { i, p ->
                                append("    {\"index\":$i,\"kind\":\"${p.kind}\",\"locator\":\"${p.locator}\",\"offset\":${p.fileOffset},\"oldHex\":\"${p.oldHex}\",\"newHex\":\"${p.newHex}\"")
                                if (p.note.isNotBlank()) append(",\"note\":\"${p.note}\"")
                                append("}")
                                if (i < session.patches.size - 1) append(",")
                                appendLine()
                            }
                            appendLine("  ],")
                            appendLine("  \"builtAt\": ${System.currentTimeMillis()}")
                            appendLine("}")
                        }
                        reportFile.writeText(report)
                        sb.appendLine("  报告: ${reportFile.name}")
                    }

                    okResult(sb.toString().trimEnd())
                } catch (e: Exception) {
                    errorResult("构建失败: ${e.message}")
                }
            }
        }
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}