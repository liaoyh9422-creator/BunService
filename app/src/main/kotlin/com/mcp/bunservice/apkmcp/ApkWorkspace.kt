package com.mcp.bunservice.apkmcp

import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * 管理打开的 APK 工作区，与现有 BunService 完全隔离。
 */
data class ApkWorkspaceInfo(
    val workspaceId: String,
    val apkPath: String,
    val apkFileName: String,
    val fileSize: Long,
    val temporary: Boolean,
    val openedAt: Long = System.currentTimeMillis(),
)

/**
 * 工作区内部状态（持有 ZipFile 句柄）
 */
class ApkWorkspace(
    val info: ApkWorkspaceInfo,
    @Volatile var zipFile: ZipFile? = null,
    @Volatile var closed: Boolean = false,
)

/**
 * 线程安全的工作区注册表。
 */
object ApkWorkspaceRegistry {
    private val workspaces = ConcurrentHashMap<String, ApkWorkspace>()

    fun create(path: String, temporary: Boolean): ApkWorkspace {
        val file = File(path)
        require(file.exists()) { "APK not found: $path" }
        val id = "apk-ws-${UUID.randomUUID().toString().take(8)}"
        val info = ApkWorkspaceInfo(
            workspaceId = id,
            apkPath = file.absolutePath,
            apkFileName = file.name,
            fileSize = file.length(),
            temporary = temporary,
        )
        val ws = ApkWorkspace(info)
        ws.zipFile = ZipFile(file)
        workspaces[id] = ws
        return ws
    }

    fun get(id: String): ApkWorkspace? = workspaces[id]

    fun close(id: String): Boolean {
        val ws = workspaces.remove(id) ?: return false
        synchronized(ws) {
            if (!ws.closed) {
                ws.closed = true
                ws.zipFile?.close()
                ws.zipFile = null
            }
        }
        return true
    }

    fun list(): List<ApkWorkspaceInfo> = workspaces.values.map { it.info }

    /** 释放所有临时工作区 */
    fun cleanupTemporary() {
        workspaces.entries.removeIf { (_, ws) ->
            if (ws.info.temporary) {
                synchronized(ws) {
                    if (!ws.closed) {
                        ws.closed = true
                        ws.zipFile?.close()
                        ws.zipFile = null
                    }
                }
                true
            } else false
        }
    }

    /** 获取工作区的 ZipFile，如果已关闭则返回 null */
    fun useZip(id: String): ZipFile? {
        val ws = workspaces[id] ?: return null
        if (ws.closed) return null
        return ws.zipFile
    }
}