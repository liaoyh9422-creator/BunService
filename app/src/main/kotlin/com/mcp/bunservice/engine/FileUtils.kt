package com.mcp.bunservice.engine

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FileUtils {

    const val TRUNCATE_LIMIT = 10240
    const val TRUNCATE_PREFIX = "..."

    /** 当前工作目录，由 cd 工具设置；为 null 时相对路径原样返回 */
    @Volatile
    var workDir: String? = null

    // ===== JSON 值提取 =====

    /**
     * 从 JsonElement 正确提取字符串值。
     * 使用 JsonPrimitive.content 获取已反转义的原始值，
     * 避免 toString().trim('"') 导致 \n、\d 等转义序列被当作字面量。
     */
    fun extractString(element: JsonElement?): String {
        if (element == null) return ""
        return when (element) {
            is JsonPrimitive -> element.content
            else -> element.toString().trim('"')
        }
    }

    /** 提取字符串，null 或空返回 default */
    fun extractString(element: JsonElement?, default: String): String {
        val s = extractString(element)
        return s.ifEmpty { default }
    }

    fun extractInt(element: JsonElement?, default: Int): Int {
        if (element == null) return default
        val s = if (element is JsonPrimitive) element.content else element.toString().trim('"')
        return s.toIntOrNull() ?: default
    }

    fun extractBool(element: JsonElement?, default: Boolean): Boolean {
        if (element == null) return default
        val s = if (element is JsonPrimitive) element.content else element.toString().trim('"')
        return s.lowercase() == "true" || s == "1" || s == "yes"
    }

    data class TruncateResult(val text: String, val wasCut: Boolean, val originalLength: Int)

    fun truncateText(text: String, limit: Int = TRUNCATE_LIMIT): TruncateResult {
        val originalLen = text.length
        if (limit <= 0 || originalLen <= limit) return TruncateResult(text, false, originalLen)
        val keep = maxOf(limit - TRUNCATE_PREFIX.length, 0)
        val truncated = TRUNCATE_PREFIX + text.takeLast(keep)
        return TruncateResult(truncated, true, originalLen)
    }

    fun formatMixedOutput(content: String, metadata: JsonObject): String {
        val metaText = metadata.toString()
        return if (content.endsWith('\n')) {
            "$content--- METADATA ---\n$metaText"
        } else {
            "$content\n--- METADATA ---\n$metaText"
        }
    }

    fun formatMixedOutput(content: String, metadataBuilder: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): String {
        return formatMixedOutput(content, buildJsonObject(metadataBuilder))
    }

    fun expandPath(path: String): String {
        if (path.startsWith("~")) {
            val home = System.getProperty("user.home") ?: "/sdcard"
            return home + path.substring(1)
        }
        val f = File(path)
        if (!f.isAbsolute) {
            val wd = workDir
            if (wd != null) return File(wd, path).path
        }
        return path
    }

    // ===== 文件大小格式化 =====

    fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "${bytes}B"
        if (bytes < 1048576) return "%.1fKB".format(bytes / 1024.0)
        if (bytes < 1073741824) return "%.1fMB".format(bytes / 1048576.0)
        return "%.2fGB".format(bytes / 1073741824.0)
    }

    // ===== 时间格式化 =====

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

    fun formatTime(millis: Long): String = dateFormat.format(Date(millis))

    // ===== Glob 匹配 =====

    fun globMatch(name: String, pattern: String): Boolean {
        val regex = globToRegex(pattern)
        return regex.matches(name)
    }

    private fun globToRegex(glob: String): Regex {
        val sb = StringBuilder("^")
        for (c in glob) {
            when (c) {
                '*' -> sb.append(".*")
                '?' -> sb.append(".")
                '.', '(', ')', '+', '|', '^', '$', '@', '%', '{', '}', '\\' -> sb.append("\\").append(c)
                else -> sb.append(c)
            }
        }
        sb.append("$")
        return Regex(sb.toString())
    }

    // ===== 文件读写（保留原方法） =====

    fun readFileLines(path: String): List<String> = File(expandPath(path)).readLines()

    fun readFileContent(path: String): String = File(expandPath(path)).readText()

    fun writeFileLines(path: String, lines: List<String>) {
        File(expandPath(path)).writeText(lines.joinToString(""))
    }

    fun writeFileContent(path: String, content: String) {
        File(expandPath(path)).writeText(content)
    }

    fun countLines(path: String): Int = File(expandPath(path)).useLines { it.count() }

    fun ensureFileExists(path: String): Boolean {
        val file = File(expandPath(path))
        if (file.exists()) return true
        file.parentFile?.mkdirs()
        return try { file.createNewFile() } catch (e: Exception) { false }
    }

    fun copyFile(src: String, dst: String): Boolean {
        return try {
            File(expandPath(src)).copyTo(File(expandPath(dst)), overwrite = true)
            true
        } catch (e: Exception) { false }
    }

    // ===== 目录列表 =====

    data class DirEntry(
        val name: String,
        val isDirectory: Boolean,
        val size: Long,
        val lastModified: Long,
        val permissions: String,
    )

    fun listDirectory(
        path: String,
        showHidden: Boolean = false,
        pattern: String? = null,
        dirsOnly: Boolean = false,
        filesOnly: Boolean = false,
    ): List<DirEntry> {
        val dir = File(expandPath(path))
        if (!dir.exists()) throw java.io.FileNotFoundException("目录不存在: $path")
        if (!dir.isDirectory) throw IllegalArgumentException("不是目录: $path")

        return dir.listFiles()
            ?.filter { f ->
                if (!showHidden && f.name.startsWith(".")) return@filter false
                if (pattern != null && !globMatch(f.name, pattern)) return@filter false
                if (dirsOnly && !f.isDirectory) return@filter false
                if (filesOnly && f.isDirectory) return@filter false
                true
            }
            ?.map { f ->
                DirEntry(
                    name = f.name,
                    isDirectory = f.isDirectory,
                    size = if (f.isFile) f.length() else 0L,
                    lastModified = f.lastModified(),
                    permissions = getPermissions(f),
                )
            }
            ?: emptyList()
    }

    // ===== 权限字符串 =====

    private fun getPermissions(f: File): String {
        val sb = StringBuilder()
        sb.append(if (f.isDirectory) 'd' else '-')
        sb.append(if (f.canRead()) 'r' else '-')
        sb.append(if (f.canWrite()) 'w' else '-')
        sb.append(if (f.canExecute()) 'x' else '-')
        return sb.toString()
    }

    // ===== 目录树 =====

    data class TreeItem(
        val name: String,
        val isDirectory: Boolean,
        val size: Long,
        val depth: Int,
        val prefix: String,
    )

    fun buildTree(
        path: String,
        maxDepth: Int = 8,
        maxItems: Int = 500,
        showSize: Boolean = true,
        showHidden: Boolean = false,
        excludeDirs: List<String> = emptyList(),
    ): Pair<List<TreeItem>, Boolean> {
        val root = File(expandPath(path))
        if (!root.exists()) throw java.io.FileNotFoundException("路径不存在: $path")
        if (!root.isDirectory) throw IllegalArgumentException("不是目录: $path")

        val items = mutableListOf<TreeItem>()
        var truncated = false
        var count = 0

        fun walk(dir: File, prefix: String, depth: Int) {
            if (truncated || depth > maxDepth) return
            val children = dir.listFiles()?.toList()?.sortedWith(
                compareByDescending<File> { it.isDirectory }.thenBy { it.name }
            ) ?: return

            val filtered = children.filter { f ->
                if (!showHidden && f.name.startsWith(".")) return@filter false
                if (f.isDirectory && excludeDirs.any { globMatch(f.name, it) }) return@filter false
                true
            }

            for ((idx, child) in filtered.withIndex()) {
                if (count >= maxItems) {
                    truncated = true
                    return
                }
                val isLast = idx == filtered.size - 1
                val connector = if (isLast) "└── " else "├── "

                items.add(TreeItem(
                    name = child.name + if (child.isDirectory) "/" else "",
                    isDirectory = child.isDirectory,
                    size = if (child.isFile) child.length() else 0L,
                    depth = depth,
                    prefix = prefix + connector,
                ))
                count++

                if (child.isDirectory && depth < maxDepth) {
                    walk(child, prefix + if (isLast) "    " else "│   ", depth + 1)
                }
            }
        }

        items.add(TreeItem(
            name = root.name + "/",
            isDirectory = true,
            size = 0L,
            depth = 0,
            prefix = "",
        ))
        walk(root, "", 1)

        return items to truncated
    }

    // ===== 删除 =====

    data class DeleteItem(val path: String, val isDirectory: Boolean, val size: Long)

    fun collectDeleteItems(path: String, recursive: Boolean, pattern: String? = null): List<DeleteItem> {
        val f = File(expandPath(path))
        if (!f.exists()) throw java.io.FileNotFoundException("不存在: $path")

        val items = mutableListOf<DeleteItem>()

        if (f.isFile) {
            if (pattern == null || globMatch(f.name, pattern)) {
                items.add(DeleteItem(f.absolutePath, false, f.length()))
            }
            return items
        }

        if (f.isDirectory && recursive) {
            f.walkTopDown().forEach { child ->
                if (child == f) return@forEach
                if (pattern != null && !globMatch(child.name, pattern)) return@forEach
                items.add(DeleteItem(
                    child.absolutePath,
                    child.isDirectory,
                    if (child.isFile) child.length() else 0L,
                ))
            }
        }

        // 目录本身始终加入
        items.add(DeleteItem(f.absolutePath, f.isDirectory, 0L))
        return items
    }

    fun executeDelete(items: List<DeleteItem>): Pair<Int, Long> {
        var deleted = 0
        var freedBytes = 0L
        for (item in items.sortedByDescending { it.path.length }) { // 先删深层
            val f = File(item.path)
            if (f.deleteRecursivelySafe()) {
                deleted++
                freedBytes += item.size
            }
        }
        return deleted to freedBytes
    }

    private fun File.deleteRecursivelySafe(): Boolean {
        return try {
            if (isDirectory) this.deleteRecursively() else this.delete()
        } catch (e: Exception) { false }
    }

    // ===== 批量写入 =====

    data class BatchWriteItem(
        val path: String,
        val content: String,
        val existed: Boolean,
        val bytes: Int,
        val success: Boolean,
        val error: String? = null,
    )

    fun batchWrite(
        files: List<Pair<String, String>>,
        backup: Boolean = true,
        createDirs: Boolean = true,
    ): List<BatchWriteItem> {
        val results = mutableListOf<BatchWriteItem>()
        for ((rawPath, content) in files) {
            val expandedPath = expandPath(rawPath)
            val file = File(expandedPath)
            val existed = file.exists()
            val bytes = content.toByteArray(Charsets.UTF_8).size

            try {
                if (backup && existed) {
                    file.copyTo(File(expandedPath + ".bak"), overwrite = true)
                }
                if (createDirs) {
                    file.parentFile?.mkdirs()
                }
                file.writeText(content)
                results.add(BatchWriteItem(rawPath, content, existed, bytes, true))
            } catch (e: Exception) {
                results.add(BatchWriteItem(rawPath, content, existed, bytes, false, e.message))
            }
        }
        return results
    }

    // ===== Diff（保留原方法） =====

    fun unifiedDiff(oldText: String, newText: String, fromFile: String = "", toFile: String = ""): String {
        val oldLines = oldText.split("\n")
        val newLines = newText.split("\n")
        val sb = StringBuilder()
        val maxLen = maxOf(oldLines.size, newLines.size)
        var hasDiff = false
        for (i in 0 until maxLen) {
            val old = oldLines.getOrNull(i) ?: ""
            val new = newLines.getOrNull(i) ?: ""
            if (old != new) {
                hasDiff = true
                if (i < oldLines.size) sb.appendLine("- $old")
                if (i < newLines.size) sb.appendLine("+ $new")
            } else if (i < oldLines.size) {
                sb.appendLine("  $old")
            }
        }
        return if (hasDiff) sb.toString().trimEnd() else ""
    }
}