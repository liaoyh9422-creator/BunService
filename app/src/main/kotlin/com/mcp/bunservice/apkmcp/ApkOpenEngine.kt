package com.mcp.bunservice.apkmcp

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

class ApkOpenEngine : ToolEngine {
    override val tool = McpTool(
        name = "mt_apk_open",
        description = "打开一个 APK 文件并创建工作区，返回 APK 的基本信息（包名、版本、权限、组件等）。" +
                "使用 mt://current-apk 分析当前运行的 APK（需先通过 mt_apk_list_available_apks 获取），" +
                "或传入 APK 文件路径。设置 temporary=true 用于一次性分析。",
        inputSchema = JsonObject(mapOf(
            "type" to JsonPrimitive("object"),
            "properties" to JsonObject(mapOf(
                "path" to JsonObject(mapOf(
                    "type" to JsonPrimitive("string"),
                    "description" to JsonPrimitive("APK 文件路径，或 mt://current-apk"),
                )),
                "temporary" to JsonObject(mapOf(
                    "type" to JsonPrimitive("boolean"),
                    "description" to JsonPrimitive("是否临时工作区（默认 false）"),
                )),
            )),
            "required" to JsonArray(listOf(JsonPrimitive("path"))),
        )),
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return errorResult("Missing arguments")
        val path = a.get("path")?.jsonPrimitive?.content ?:
            return errorResult("Missing required parameter: path")
        val temporary = a.get("temporary")?.jsonPrimitive?.content?.let {
            try { it.toBoolean() } catch (_: Exception) { false }
        } ?: false

        val apkPath = if (path == "mt://current-apk") {
            val pkgDir = File("/data/app/com.mcp.bunservice")
            if (pkgDir.exists()) {
                val baseApk = pkgDir.listFiles()?.firstOrNull { it.name.endsWith(".apk") }
                baseApk?.absolutePath ?: return errorResult("Cannot resolve mt://current-apk")
            } else {
                return errorResult("Cannot resolve mt://current-apk")
            }
        } else {
            path
        }

        val file = File(apkPath)
        if (!file.exists()) return errorResult("File not found: $apkPath")
        if (!file.name.endsWith(".apk", ignoreCase = true))
            return errorResult("Not an APK file: $apkPath")

        return try {
            val ws = ApkWorkspaceRegistry.create(file.absolutePath, temporary)
            val zip = ws.zipFile ?: return errorResult("Failed to open APK")

            // 使用结构化 AXML 解析 Manifest
            val manifestData = zip.getEntry("AndroidManifest.xml")?.let { zip.getInputStream(it).readBytes() }
            val manifest = if (manifestData != null) {
                try { AxmlParser(manifestData).parseManifest() } catch (e: Exception) {
                    return errorResult("AXML parse error: ${e.message}")
                }
            } else null

            val pkgName = manifest?.attr("manifest", "package") ?: "unknown"
            
            val versionName = manifest?.attr("manifest", "versionName") ?: ""
            val versionCode = manifest?.attr("manifest", "versionCode") ?: ""
            val minSdk = manifest?.attr("uses-sdk", "minSdkVersion") ?: ""
            val targetSdk = manifest?.attr("uses-sdk", "targetSdkVersion") ?: ""

            // 权限：从 uses-permission 标签中提取 name 属性
            val permissions = manifest?.tagsByName("uses-permission")?.mapNotNull {
                it.attributes.find { a -> a.name == "name" || a.name.endsWith(":name") }?.value
            }?.distinct() ?: emptyList()

            // Activity/Service/Receiver
            val activities = manifest?.tagsByName("activity")?.mapNotNull {
                it.attributes.find { a -> a.name == "name" || a.name.endsWith(":name") }?.value
            } ?: emptyList()
            val services = manifest?.tagsByName("service")?.mapNotNull {
                it.attributes.find { a -> a.name == "name" || a.name.endsWith(":name") }?.value
            } ?: emptyList()
            val receivers = manifest?.tagsByName("receiver")?.mapNotNull {
                it.attributes.find { a -> a.name == "name" || a.name.endsWith(":name") }?.value
            } ?: emptyList()

            val dexEntries = zip.entries().asSequence().filter { it.name.endsWith(".dex") }.toList()
            val soEntries = zip.entries().asSequence().filter { it.name.endsWith(".so") }.toList()

            val sb = StringBuilder()
            sb.appendLine("APK: ${file.name}")
            sb.appendLine("大小: ${file.length()} bytes")
            sb.appendLine("包名: $pkgName")
            if (versionName.isNotEmpty()) sb.appendLine("版本: $versionName ($versionCode)")
            if (minSdk.isNotEmpty()) sb.appendLine("minSdk: $minSdk, targetSdk: $targetSdk")
            sb.appendLine("工作区: ${ws.info.workspaceId} (temporary=$temporary)")
            sb.appendLine("DEX 文件: ${dexEntries.size} 个")
            dexEntries.forEach { sb.appendLine("  - ${it.name} (${it.compressedSize}/${it.size} bytes)") }
            sb.appendLine("SO 文件: ${soEntries.size} 个")
            val abis = soEntries.map { it.name.substringBeforeLast('/').removePrefix("lib/") }.distinct()
            abis.forEach { sb.appendLine("  - ABI: $it") }
            if (permissions.isNotEmpty()) {
                sb.appendLine("权限: ${permissions.size} 项")
                permissions.take(20).forEach { sb.appendLine("  - $it") }
                if (permissions.size > 20) sb.appendLine("  ... 共 ${permissions.size} 项")
            }
            if (activities.isNotEmpty()) {
                sb.appendLine("Activity: ${activities.size} 个")
                activities.take(10).forEach { sb.appendLine("  - $it") }
                if (activities.size > 10) sb.appendLine("  ... 共 ${activities.size} 个")
            }
            if (services.isNotEmpty()) {
                sb.appendLine("Service: ${services.size} 个")
                services.take(5).forEach { sb.appendLine("  - $it") }
                if (services.size > 5) sb.appendLine("  ... 共 ${services.size} 个")
            }
            if (receivers.isNotEmpty()) {
                sb.appendLine("Receiver: ${receivers.size} 个")
                receivers.take(5).forEach { sb.appendLine("  - $it") }
                if (receivers.size > 5) sb.appendLine("  ... 共 ${receivers.size} 个")
            }

            McpToolResult(
                content = listOf(McpContent(type = "text", text = sb.toString().trimEnd())),
                isError = false,
            )
        } catch (e: Exception) {
            errorResult("Error: ${e.message}")
        }
    }

    private fun errorResult(msg: String) = McpToolResult(
        content = listOf(McpContent(type = "text", text = msg)), isError = true
    )
}

class ApkCloseEngine : ToolEngine {
    override val tool = McpTool(
        name = "mt_apk_close",
        description = "关闭 APK 工作区并释放资源。",
        inputSchema = JsonObject(mapOf(
            "type" to JsonPrimitive("object"),
            "properties" to JsonObject(mapOf(
                "workspaceId" to JsonObject(mapOf(
                    "type" to JsonPrimitive("string"),
                    "description" to JsonPrimitive("工作区 ID"),
                )),
            )),
            "required" to JsonArray(listOf(JsonPrimitive("workspaceId"))),
        )),
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = arguments?.get("workspaceId")?.jsonPrimitive?.content
            ?: return McpToolResult(listOf(McpContent("text", "Missing workspaceId")), true)
        return if (ApkWorkspaceRegistry.close(wsId)) {
            McpToolResult(listOf(McpContent("text", "Closed workspace: $wsId")))
        } else {
            McpToolResult(listOf(McpContent("text", "Workspace not found: $wsId")), true)
        }
    }
}

class ApkListAvailableEngine : ToolEngine {
    override val tool = McpTool(
        name = "mt_apk_list_available_apks",
        description = "列出可打开的 APK 文件。使用 prefix 过滤路径。",
        inputSchema = JsonObject(mapOf(
            "type" to JsonPrimitive("object"),
            "properties" to JsonObject(mapOf(
                "prefix" to JsonObject(mapOf("type" to JsonPrimitive("string"))),
                "limit" to JsonObject(mapOf("type" to JsonPrimitive("integer"))),
            )),
        )),
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val prefix = arguments?.get("prefix")?.jsonPrimitive?.content ?: ""
        val limit = arguments?.get("limit")?.jsonPrimitive?.content?.toIntOrNull() ?: 50
        val sb = StringBuilder()
        sb.appendLine("可用的 APK 文件 (prefix=$prefix, limit=$limit):")
        val dirs = listOf(
            "/storage/emulated/0/Download",
            "/storage/emulated/0/MT2/apks",
            "/data/app",
        )
        var count = 0
        for (dir in dirs) {
            val d = File(dir)
            if (!d.exists()) continue
            d.listFiles()?.forEach { f ->
                if (count >= limit) return@forEach
                if (f.name.endsWith(".apk", ignoreCase = true) && f.name.contains(prefix)) {
                    sb.appendLine("  ${f.absolutePath} (${f.length()} bytes)")
                    count++
                }
            }
        }
        if (count == 0) sb.appendLine("  未找到匹配的 APK 文件")
        sb.appendLine("共 $count 个")
        return McpToolResult(listOf(McpContent("text", sb.toString().trimEnd())))
    }
}