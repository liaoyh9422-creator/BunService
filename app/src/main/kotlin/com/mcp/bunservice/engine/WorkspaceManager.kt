package com.mcp.bunservice.engine

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * WorkspaceManager — 进程内工作区注册表。
 *
 *  - so_open   → 打开文件（或列出可用 SO），分配 workspaceId
 *  - so_close  → 关闭工作区
 *  - apk_analyze → 独立解析 APK（ZIP 条目、Manifest、DEX、ABI/SO、签名）
 *  - file_info  → 已打开工作区的文件元信息（大小、MD5、ELF magic）
 */
object WorkspaceManager {

    private val counter = AtomicInteger(0)
    private val workspaces = ConcurrentHashMap<String, Workspace>()

    data class Workspace(
        val id: String,
        val file: File,
        val size: Long,
        val md5Short: String,
        val openedAt: Long,
        var closed: Boolean = false,
    )

    fun open(path: String): Workspace {
        val file = File(FileUtils.expandPath(path)).canonicalFile
        require(file.exists()) { "文件不存在: $path" }
        require(file.isFile) { "不是文件: $path" }

        val md5 = md5Short(file)
        val ws = Workspace(
            id = "ws-${counter.incrementAndGet()}",
            file = file,
            size = file.length(),
            md5Short = md5,
            openedAt = System.currentTimeMillis(),
        )
        workspaces[ws.id] = ws
        return ws
    }

    fun close(id: String): Boolean {
        val ws = workspaces.remove(id) ?: return false
        ws.closed = true
        return true
    }

    fun get(id: String): Workspace? = workspaces[id]

    fun list(): List<Workspace> = workspaces.values.filter { !it.closed }.sortedBy { it.openedAt }

    fun listFiles(prefix: String?, limit: Int): List<File> {
        val candidates = mutableListOf<File>()
        val searchRoots = listOf(
            File("/sdcard"),
            File(FileUtils.expandPath(".")),
        )
        for (root in searchRoots) {
            if (!root.exists() || !root.isDirectory) continue
            root.walkTopDown()
                .maxDepth(5)
                .filter { it.isFile }
                .filter {
                    val name = it.name.lowercase()
                    name.endsWith(".so") || name.endsWith(".dex") || name.endsWith(".apk") ||
                    name.endsWith(".bin") || name.endsWith(".elf")
                }
                .filter {
                    if (prefix.isNullOrBlank()) true
                    else it.path.contains(prefix, ignoreCase = true)
                }
                .forEach { candidates.add(it) }
        }
        return candidates.distinctBy { it.absolutePath }
            .sortedBy { it.absolutePath }
            .take(limit)
    }

    private fun md5Short(file: File): String {
        return try {
            val md = MessageDigest.getInstance("MD5")
            val bytes = file.inputStream().use { it.readBytes() }
            md.digest(bytes).joinToString("") { "%02x".format(it) }.take(16)
        } catch (e: Exception) { "unknown" }
    }

    /**
     * 下载远程 SO/ELF 文件到缓存目录后返回路径。
     */
    fun downloadAndOpen(url: String, outputName: String): String {
        val name = outputName.ifBlank {
            url.substringAfterLast("/").substringBefore("?").ifBlank { "downloaded.so" }
        }
        val destDir = File(System.getProperty("java.io.tmpdir") ?: "/data/local/tmp", "bunservice_downloads")
        if (!destDir.exists()) destDir.mkdirs()
        val destFile = File(destDir, name)

        java.net.URL(url).openStream().use { input ->
            destFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }

        return destFile.absolutePath
    }

    // ===== APK 分析 =====

    data class ApkAnalysis(
        val fileName: String,
        val fileSize: Long,
        val entryCount: Int,
        val abiList: List<String>,
        val soFiles: List<String>,
        val dexCount: Int,
        val manifestPresent: Boolean,
        val signatureV1: Boolean,
        val truncated: Boolean,
    )

    /**
     * 独立 APK 解析：使用 java.util.zip 读取 ZIP 条目，
     * 识别 ABI、SO、DEX、Manifest、签名文件。
     */
    fun analyzeApk(path: String, entryLimit: Int): ApkAnalysis {
        val file = File(FileUtils.expandPath(path)).canonicalFile
        require(file.exists()) { "APK 文件不存在: $path" }
        require(file.isFile) { "不是文件: $path" }

        val abiSet = mutableSetOf<String>()
        val soFiles = mutableListOf<String>()
        var dexCount = 0
        var manifestPresent = false
        var signatureV1 = false
        var entryCount = 0
        var truncated = false

        java.util.zip.ZipFile(file).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                if (entryCount >= entryLimit) {
                    truncated = true
                    break
                }
                val entry = entries.nextElement()
                entryCount++

                val name = entry.name
                when {
                    name.startsWith("lib/") && name.endsWith(".so") -> {
                        // lib/arm64-v8a/libfoo.so
                        val parts = name.split("/")
                        if (parts.size >= 2) {
                            abiSet.add(parts[1])
                        }
                        soFiles.add(name)
                    }
                    name.endsWith(".dex") -> dexCount++
                    name == "AndroidManifest.xml" -> manifestPresent = true
                    name.startsWith("META-INF/") && (name.endsWith(".SF") || name.endsWith(".RSA") || name.endsWith(".DSA")) -> signatureV1 = true
                }
            }
        }

        return ApkAnalysis(
            fileName = file.name,
            fileSize = file.length(),
            entryCount = entryCount,
            abiList = abiSet.sorted(),
            soFiles = soFiles,
            dexCount = dexCount,
            manifestPresent = manifestPresent,
            signatureV1 = signatureV1,
            truncated = truncated,
        )
    }
}