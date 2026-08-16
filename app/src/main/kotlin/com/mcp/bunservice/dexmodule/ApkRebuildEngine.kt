package com.mcp.bunservice.dexmodule

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.BunApp
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import com.reandroid.apkeditor.compile.BuildOptions
import com.reandroid.apkeditor.decompile.DecompileOptions
import com.reandroid.apkeditor.merge.MergerOptions
import com.reandroid.apkeditor.refactor.RefactorOptions
import kotlinx.serialization.json.*
import java.io.File

/**
 * apk_rebuild — APK 完整回编/合并/去混淆（APKEditor 引擎）。
 *
 * action=decode: APK→可读目录（资源json + smali dex）
 * action=build: 目录→回编成完整 APK
 * action=merge: 拆分包（xapk/apks/apkm）→单 APK
 * action=refactor: 去混淆重构资源名
 */
class ApkRebuildEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "apk_rebuild",
        description = "【APK 完整回编/合并/去混淆】APKEditor 引擎（纯 Java）。" +
                "action=decode 把 APK 拆成可读可改的目录（资源+smali）；" +
                "action=build 把改好的目录回编成完整 APK；" +
                "action=merge 把拆分包（xapk/apks/apkm）合并成单 APK；" +
                "action=refactor 还原被混淆的资源名。回编后请用 apk_sign 签名再安装。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("description", "操作类型: decode（APK→目录）| build（目录→APK）| merge（拆分包→单APK）| refactor（去混淆）")
                    put("enum", JsonArray(listOf(
                        JsonPrimitive("decode"), JsonPrimitive("build"),
                        JsonPrimitive("merge"), JsonPrimitive("refactor")
                    )))
                })
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "输入路径：APK 文件（decode/merge/refactor）或 decode 出的目录（build）")
                })
                put("filePath", buildJsonObject {
                    put("type", "string")
                    put("description", "path 的别名")
                })
                put("output", buildJsonObject {
                    put("type", "string")
                    put("description", "输出路径（可选，默认自动生成到 filesDir/apkeditor-out/）")
                })
                put("type", buildJsonObject {
                    put("type", "string")
                    put("description", "decode/build 的资源格式: json（默认，可回编）| xml（仅未混淆 APK）| raw")
                    put("enum", JsonArray(listOf(
                        JsonPrimitive("json"), JsonPrimitive("xml"), JsonPrimitive("raw")
                    )))
                })
                put("dex", buildJsonObject {
                    put("type", "boolean")
                    put("description", "decode 时是否同时反编译 dex→smali（默认 false，只解资源）")
                })
                put("force", buildJsonObject {
                    put("type", "boolean")
                    put("description", "输出已存在时是否覆盖（默认 true）")
                })
                put("cleanMeta", buildJsonObject {
                    put("type", "boolean")
                    put("description", "merge/refactor 时清理 META-INF 旧签名（默认 true）")
                })
                put("fixTypeNames", buildJsonObject {
                    put("type", "boolean")
                    put("description", "refactor 时修正资源类型名（默认 false）")
                })
            })
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return errorResult("Missing arguments")
        val action = a.get("action")?.jsonPrimitive?.content?.ifBlank { "decode" } ?: "decode"
        val inputPath = a.get("path")?.jsonPrimitive?.content?.ifBlank { a.get("filePath")?.jsonPrimitive?.content.orEmpty() }.orEmpty()
        if (inputPath.isBlank()) return errorResult("Missing required parameter: path")
        val input = File(inputPath)
        if (!input.exists()) return errorResult("Path not found: $inputPath")

        val output = a.get("output")?.jsonPrimitive?.content?.let { File(it) }
            ?: File(BunApp.instance.filesDir, "apkeditor-out/${input.name.hashCode().toString(16)}")

        return try {
            when (action) {
                "decode" -> {
                    val resType = a.get("type")?.jsonPrimitive?.content?.ifBlank { "json" } ?: "json"
                    val decodeDex = a.get("dex")?.jsonPrimitive?.content?.toBoolean() ?: false
                    val force = a.get("force")?.jsonPrimitive?.content?.toBoolean() ?: true

                    val opt = DecompileOptions().apply {
                        inputFile = input
                        outputFile = output
                        this.force = force
                        type = resType
                        dex = decodeDex
                    }
                    opt.newCommandExecutor().runCommand()

                    val text = "decode 完成！\n输入: ${input.absolutePath}\n输出: ${output.absolutePath}\n资源格式: $resType\n含 smali: $decodeDex"
                    McpToolResult(content = listOf(McpContent(type = "text", text = text)))
                }
                "build" -> {
                    val resType = a.get("type")?.jsonPrimitive?.content?.ifBlank { "json" } ?: "json"
                    val force = a.get("force")?.jsonPrimitive?.content?.toBoolean() ?: true

                    val opt = BuildOptions().apply {
                        inputFile = input
                        outputFile = output
                        this.force = force
                        type = resType
                    }
                    opt.newCommandExecutor().runCommand()

                    val text = "build 完成！\n输入: ${input.absolutePath}\n输出: ${output.absolutePath}\n大小: ${output.length()} bytes"
                    McpToolResult(content = listOf(McpContent(type = "text", text = text)))
                }
                "merge" -> {
                    val cleanMeta = a.get("cleanMeta")?.jsonPrimitive?.content?.toBoolean() ?: true
                    val force = a.get("force")?.jsonPrimitive?.content?.toBoolean() ?: true

                    val opt = MergerOptions().apply {
                        inputFile = input
                        outputFile = output
                        this.force = force
                        this.cleanMeta = cleanMeta
                    }
                    opt.newCommandExecutor().runCommand()

                    val text = "merge 完成！\n输入: ${input.absolutePath}\n输出: ${output.absolutePath}"
                    McpToolResult(content = listOf(McpContent(type = "text", text = text)))
                }
                "refactor" -> {
                    val cleanMeta = a.get("cleanMeta")?.jsonPrimitive?.content?.toBoolean() ?: true
                    val fixTypeNames = a.get("fixTypeNames")?.jsonPrimitive?.content?.toBoolean() ?: false
                    val force = a.get("force")?.jsonPrimitive?.content?.toBoolean() ?: true

                    val opt = RefactorOptions().apply {
                        inputFile = input
                        outputFile = output
                        this.force = force
                        this.cleanMeta = cleanMeta
                        this.fixTypeNames = fixTypeNames
                    }
                    opt.newCommandExecutor().runCommand()

                    val text = "refactor 完成！\n输入: ${input.absolutePath}\n输出: ${output.absolutePath}"
                    McpToolResult(content = listOf(McpContent(type = "text", text = text)))
                }
                else -> errorResult("Unknown action: $action")
            }
        } catch (e: Exception) {
            errorResult("apk_rebuild error: ${e.message}")
        }
    }

    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}