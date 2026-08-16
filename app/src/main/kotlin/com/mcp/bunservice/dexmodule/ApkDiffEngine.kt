package com.mcp.bunservice.dexmodule

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import com.reandroid.apk.ApkModule
import kotlinx.serialization.json.*
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * apk_diff — 两个 APK 对比。
 * 比较新旧两版差异：新增/删除/变化的文件条目、权限、版本号。
 */
class ApkDiffEngine : ToolEngine {
    override val heavy = true

    private data class Entry(val name: String, val size: Long, val crc: Long)

    override val tool = McpTool(
        name = "apk_diff",
        description = "【APK 差异对比】比较两个 APK 的差异：新增/删除/变化的文件条目、权限增减、版本变化。" +
                "适合看版本更新改了什么、找新增的 so/dex/后门、对比原版与破解版差异。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("pathA", buildJsonObject {
                    put("type", "string")
                    put("description", "第一个 APK 文件路径（旧版）")
                })
                put("pathB", buildJsonObject {
                    put("type", "string")
                    put("description", "第二个 APK 文件路径（新版）")
                })
                put("includeComponents", buildJsonObject {
                    put("type", "boolean")
                    put("description", "是否对比四大组件差异（默认 false，较慢）")
                })
            })
        }
    )

    private fun readEntries(f: File): Map<String, Entry> {
        val map = LinkedHashMap<String, Entry>()
        ZipFile(f).use { zip ->
            val e = zip.entries()
            while (e.hasMoreElements()) {
                val z = e.nextElement()
                if (!z.isDirectory) map[z.name] = Entry(z.name, z.size, z.crc)
            }
        }
        return map
    }

    private fun readPerms(f: File): Set<String> = runCatching {
        val apk = ApkModule.loadApkFile(f)
        val set = LinkedHashSet<String>()
        runCatching { apk.androidManifest.usesPermissions.forEach { set.add(it) } }
        set
    }.getOrDefault(emptySet())

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return errorResult("Missing arguments")
        val pathA = a.get("pathA")?.jsonPrimitive?.content ?: return errorResult("Missing required parameter: pathA")
        val pathB = a.get("pathB")?.jsonPrimitive?.content ?: return errorResult("Missing required parameter: pathB")
        val fileA = File(pathA)
        val fileB = File(pathB)
        if (!fileA.isFile) return errorResult("File not found: $pathA")
        if (!fileB.isFile) return errorResult("File not found: $pathB")

        return try {
            val entriesA = readEntries(fileA)
            val entriesB = readEntries(fileB)

            val added = entriesB.keys - entriesA.keys
            val removed = entriesA.keys - entriesB.keys
            val common = entriesA.keys.intersect(entriesB.keys)
            val changed = common.filter { entriesA[it]!!.crc != entriesB[it]!!.crc }

            val sb = StringBuilder()
            sb.appendLine("=== APK 差异对比 ===")
            sb.appendLine("A（旧）: ${fileA.name} (${fileA.length()} bytes)")
            sb.appendLine("B（新）: ${fileB.name} (${fileB.length()} bytes)")
            sb.appendLine()
            sb.appendLine("=== 文件统计 ===")
            sb.appendLine("新增: ${added.size} 个")
            sb.appendLine("删除: ${removed.size} 个")
            sb.appendLine("变化: ${changed.size} 个")
            sb.appendLine("不变: ${common.size - changed.size} 个")
            sb.appendLine()

            if (added.isNotEmpty()) {
                sb.appendLine("=== 新增文件 ===")
                added.sorted().forEach { sb.appendLine("  + $it") }
                sb.appendLine()
            }
            if (removed.isNotEmpty()) {
                sb.appendLine("=== 删除文件 ===")
                removed.sorted().forEach { sb.appendLine("  - $it") }
                sb.appendLine()
            }
            if (changed.isNotEmpty()) {
                sb.appendLine("=== 变化文件 ===")
                changed.sorted().forEach { sb.appendLine("  ~ $it (${entriesA[it]!!.size}→${entriesB[it]!!.size} bytes)") }
                sb.appendLine()
            }

            // 权限对比
            val permsA = readPerms(fileA)
            val permsB = readPerms(fileB)
            val addedPerms = permsB - permsA
            val removedPerms = permsA - permsB
            if (addedPerms.isNotEmpty() || removedPerms.isNotEmpty()) {
                sb.appendLine("=== 权限变化 ===")
                addedPerms.forEach { sb.appendLine("  + $it") }
                removedPerms.forEach { sb.appendLine("  - $it") }
                sb.appendLine()
            }

            // 版本对比
            runCatching {
                val apkA = ApkModule.loadApkFile(fileA)
                val apkB = ApkModule.loadApkFile(fileB)
                sb.appendLine("=== 版本信息 ===")
                sb.appendLine("A: ${apkA.androidManifest.versionName} (${apkA.androidManifest.versionCode})")
                sb.appendLine("B: ${apkB.androidManifest.versionName} (${apkB.androidManifest.versionCode})")
            }

            McpToolResult(content = listOf(McpContent(type = "text", text = sb.toString())))
        } catch (e: Exception) {
            errorResult("apk_diff error: ${e.message}")
        }
    }

    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}