package com.mcp.bunservice.engine.edit

import com.mcp.bunservice.engine.WorkspaceManager
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 编辑会话管理器 — 创建 SO 副本用于补丁，支持 snapshot/rollback/undo/redo/check。
 *
 * 对齐 SOMCP EngineRuntimeEditSession 精细度：
 *  - PatchRecord 追踪每次补丁（kind/locator/offset/oldHex/newHex/note）
 *  - Snapshot 带 UUID、protected 标记
 *  - rollbackById / dropSnapshotById
 *  - editCheck 深度校验（ELF 完整性 + diffRanges + stale/empty patch 检测）
 *  - buildMany 多变体构建 + checksums
 *  - persistAudit 全量 patch 审计持久化
 */
object EditSessionManager {

    private val counter = AtomicInteger(0)
    private val sessions = ConcurrentHashMap<String, EditSession>()

    const val MAX_SNAPSHOTS = 20
    const val MAX_AUDITS = 10

    data class PatchRecord(
        val timestamp: Long,
        val kind: String,         // "hex" | "asm" | "symbol" | "fix_sections" | "hex-va"
        val locator: String,
        val fileOffset: Int,
        val oldHex: String,
        val newHex: String,
        val note: String = "",
    )

    data class Snapshot(
        val id: String,
        val label: String,
        val revision: Int,
        val bytes: ByteArray,
        val timestamp: Long,
        val patchCount: Int,
        val protected_: Boolean = false,
    )

    data class EditSession(
        val id: String,
        val workspaceId: String,
        val file: File,
        val createdAt: Long,
        val snapshots: MutableList<Snapshot> = mutableListOf(),
        val patches: MutableList<PatchRecord> = mutableListOf(),
        val undone: MutableList<PatchRecord> = mutableListOf(),
        var revision: Int = 0,
    )

    // ── SHA-256 ──

    fun sha256(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    fun sha256(file: File): String {
        return sha256(file.readBytes())
    }

    // ── Checksums ──

    data class Checksums(val sha256: String, val md5: String, val crc32: Long)

    fun checksums(bytes: ByteArray): Checksums {
        val sha = sha256(bytes)
        val md5 = MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }
        val crc = java.util.zip.CRC32().apply { update(bytes) }.value
        return Checksums(sha, md5, crc)
    }

    // ── Hex helpers ──

    fun hexBytes(bytes: ByteArray): String = bytes.joinToString(" ") { "%02x".format(it) }

    fun parseHex(hex: String): ByteArray {
        val cleaned = hex.replace(" ", "").replace("\t", "").replace("\n", "").replace(",", "")
        return cleaned.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    // ── Session lifecycle ──

    fun open(workspaceId: String): EditSession {
        val ws = WorkspaceManager.get(workspaceId) ?: error("工作区不存在: $workspaceId")
        val sessionDir = File(ws.file.parentFile, "bunservice_sessions")
        if (!sessionDir.exists()) sessionDir.mkdirs()
        val seq = counter.incrementAndGet()
        val copyFile = File(sessionDir, "${ws.file.name}.edit-$seq")
        ws.file.copyTo(copyFile, overwrite = true)

        val session = EditSession(
            id = "es-$seq",
            workspaceId = workspaceId,
            file = copyFile,
            createdAt = System.currentTimeMillis(),
        )
        sessions[session.id] = session
        return session
    }

    fun get(sessionId: String): EditSession? = sessions[sessionId]

    fun close(sessionId: String): Boolean {
        return sessions.remove(sessionId) != null
    }

    fun listSessions(): List<EditSession> = sessions.values.sortedBy { it.createdAt }

    // ── Snapshot ──

    fun snapshot(sessionId: String, label: String): Snapshot {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        if (session.snapshots.size >= MAX_SNAPSHOTS) {
            val removable = session.snapshots.indexOfFirst { !it.protected_ }
            if (removable >= 0) session.snapshots.removeAt(removable)
        }
        val snap = Snapshot(
            id = "snap-${UUID.randomUUID()}",
            label = label,
            revision = session.revision,
            bytes = session.file.readBytes(),
            timestamp = System.currentTimeMillis(),
            patchCount = session.patches.size,
            protected_ = label.startsWith("batch-transaction-"),
        )
        session.snapshots.add(snap)
        return snap
    }

    fun rollback(sessionId: String, snapshotIndex: Int): String {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        if (session.snapshots.isEmpty()) error("无快照可回滚")
        val idx = if (snapshotIndex < 0) session.snapshots.size - 1 else snapshotIndex
        val snap = session.snapshots.getOrNull(idx) ?: error("快照索引超出范围: $idx (0..${session.snapshots.size - 1})")
        val beforeSha = sha256(session.file)
        session.file.writeBytes(snap.bytes)
        session.revision = snap.revision
        // 保留快照点之前的 patches
        val keptPatches = session.patches.take(snap.patchCount).toMutableList()
        session.patches.clear()
        session.patches.addAll(keptPatches)
        session.undone.clear()
        val afterSha = sha256(session.file)
        return buildString {
            appendLine("✓ 已回滚到快照 [$idx] '${snap.label}'")
            appendLine("  revision: ${snap.revision}")
            appendLine("  sha256 前: $beforeSha")
            appendLine("  sha256 后: $afterSha")
            appendLine("  保留 patches: ${session.patches.size}")
        }.trimEnd()
    }

    fun rollbackById(sessionId: String, snapshotId: String): String {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        val index = session.snapshots.indexOfFirst { it.id == snapshotId }
        if (index < 0) error("快照 ID 不存在: $snapshotId")
        val result = rollback(sessionId, index)
        session.snapshots.removeAll { it.id == snapshotId }
        return result
    }

    fun dropSnapshot(sessionId: String, snapshotId: String): String {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        val removed = session.snapshots.removeAll { it.id == snapshotId }
        return if (removed) "✓ 已删除快照: $snapshotId" else "快照不存在: $snapshotId"
    }

    // ── Undo / Redo ──

    fun undo(sessionId: String, count: Int): String {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        if (session.patches.isEmpty()) error("无可撤销的补丁")
        val n = count.coerceIn(1, session.patches.size)
        val undone = mutableListOf<PatchRecord>()
        repeat(n) {
            val p = session.patches.removeAt(session.patches.lastIndex)
            val oldBytes = parseHex(p.oldHex)
            val data = session.file.readBytes()
            if (p.fileOffset in 0..(data.size - oldBytes.size)) {
                RandomAccessFile(session.file, "rw").use { raf ->
                    raf.seek(p.fileOffset.toLong())
                    raf.write(oldBytes)
                }
            }
            session.undone.add(p)
            undone.add(p)
        }
        session.revision = (session.revision - n).coerceAtLeast(0)
        return buildString {
            appendLine("✓ 已撤销 $n 步")
            undone.forEachIndexed { i, p ->
                appendLine("  [$i] ${p.kind} @ 0x${"%08x".format(p.fileOffset)} (${p.oldHex.length / 3}B → ${p.newHex.length / 3}B)")
            }
            appendLine("  剩余 patches: ${session.patches.size}")
            appendLine("  sha256: ${sha256(session.file)}")
        }.trimEnd()
    }

    fun redo(sessionId: String, count: Int): String {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        if (session.undone.isEmpty()) error("无可重做的补丁")
        val n = count.coerceIn(1, session.undone.size)
        val redone = mutableListOf<PatchRecord>()
        repeat(n) {
            val p = session.undone.removeAt(session.undone.lastIndex)
            val newBytes = parseHex(p.newHex)
            if (newBytes.isNotEmpty()) {
                RandomAccessFile(session.file, "rw").use { raf ->
                    raf.seek(p.fileOffset.toLong())
                    raf.write(newBytes)
                }
            }
            session.patches.add(p)
            redone.add(p)
        }
        session.revision += n
        return buildString {
            appendLine("✓ 已重做 $n 步")
            redone.forEachIndexed { i, p ->
                appendLine("  [$i] ${p.kind} @ 0x${"%08x".format(p.fileOffset)}")
            }
            appendLine("  活跃 patches: ${session.patches.size}")
            appendLine("  sha256: ${sha256(session.file)}")
        }.trimEnd()
    }

    // ── Reset ──

    fun reset(sessionId: String): String {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        val ws = WorkspaceManager.get(session.workspaceId) ?: error("工作区已关闭")
        val beforePatches = session.patches.size
        val beforeUndone = session.undone.size
        val beforeSnapshots = session.snapshots.size
        ws.file.copyTo(session.file, overwrite = true)
        session.patches.clear()
        session.undone.clear()
        session.snapshots.clear()
        session.revision = 0
        return buildString {
            appendLine("✓ 已重置到原始文件")
            appendLine("  清除 patches: $beforePatches")
            appendLine("  清除 undone: $beforeUndone")
            appendLine("  清除 snapshots: $beforeSnapshots")
            appendLine("  sha256: ${sha256(session.file)}")
        }.trimEnd()
    }

    // ── Check (deep integrity) ──

    data class DiffRange(val fileOffset: Int, val length: Int)

    data class CheckResult(
        val status: String,           // "ok" | "warning" | "failed"
        val claimedPatches: Int,
        val effectivePatches: Int,
        val emptyPatches: Int,
        val stalePatches: Int,
        val diffRanges: List<DiffRange>,
        val targetSha256: String,
        val failures: List<String>,
        val warnings: List<String>,
    )

    fun check(sessionId: String, deep: Boolean = true): CheckResult {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        val ws = WorkspaceManager.get(session.workspaceId) ?: error("工作区已关闭")
        val sessionBytes = session.file.readBytes()
        val originalBytes = ws.file.readBytes()

        val failures = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        // ELF magic check
        if (sessionBytes.size < 4 || sessionBytes[0] != 0x7f.toByte() || sessionBytes[1] != 'E'.code.toByte() || sessionBytes[2] != 'L'.code.toByte() || sessionBytes[3] != 'F'.code.toByte()) {
            failures.add("ELF_CORRUPTED: ELF magic header is invalid")
        }

        val claimed = session.patches.size
        var emptyPatches = 0
        var stalePatches = 0

        if (deep) {
            session.patches.forEachIndexed { idx, p ->
                if (p.newHex.isBlank()) {
                    emptyPatches++
                    failures.add("EMPTY_PATCH: Patch #$idx (${p.kind}) at 0x${"%08x".format(p.fileOffset)} has empty newHex")
                } else {
                    val newBytes = parseHex(p.newHex)
                    val off = p.fileOffset
                    val len = newBytes.size
                    if (off in 0..(sessionBytes.size - len)) {
                        val current = sessionBytes.copyOfRange(off, off + len)
                        if (!current.contentEquals(newBytes)) {
                            stalePatches++
                            warnings.add("STALE_PATCH: Patch #$idx at 0x${"%08x".format(off)} was overwritten by a later edit")
                        }
                    }
                }
            }
        }

        // Compute effective diff ranges
        val diffRanges = mutableListOf<DiffRange>()
        var i = 0
        val minLen = minOf(originalBytes.size, sessionBytes.size)
        while (i < minLen && diffRanges.size < 500) {
            if (originalBytes[i] == sessionBytes[i]) { i++; continue }
            val start = i
            while (i < minLen && originalBytes[i] != sessionBytes[i]) i++
            diffRanges.add(DiffRange(start, i - start))
        }

        val effective = diffRanges.size

        if (deep && claimed > 0 && effective == 0) {
            warnings.add("NO_EFFECTIVE_CHANGES: Session claims $claimed patch(es) but zero effective byte ranges differ from the original SO")
        }
        if (deep && emptyPatches > 0) {
            warnings.add("EMPTY_PATCHES_SUMMARY: $emptyPatches of $claimed patch(es) have empty newHex (no-op writes)")
        }

        val status = if (failures.isNotEmpty()) "failed" else if (warnings.isNotEmpty()) "warning" else "ok"

        return CheckResult(
            status = status,
            claimedPatches = claimed,
            effectivePatches = effective,
            emptyPatches = emptyPatches,
            stalePatches = stalePatches,
            diffRanges = diffRanges,
            targetSha256 = sha256(sessionBytes),
            failures = failures,
            warnings = warnings,
        )
    }

    // ── Patch bytes ──

    fun patchBytes(sessionId: String, fileOffset: Long, bytes: ByteArray, kind: String = "hex", locator: String = "", note: String = ""): String {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        val data = session.file.readBytes()
        val off = fileOffset.toInt()
        if (off < 0 || off + bytes.size > data.size) error("偏移超出文件范围: $fileOffset + ${bytes.size} > ${data.size}")
        val old = data.copyOfRange(off, off + bytes.size)
        val record = PatchRecord(
            timestamp = System.currentTimeMillis(),
            kind = kind,
            locator = locator,
            fileOffset = off,
            oldHex = hexBytes(old),
            newHex = hexBytes(bytes),
            note = note,
        )
        RandomAccessFile(session.file, "rw").use { raf ->
            raf.seek(fileOffset)
            raf.write(bytes)
        }
        session.patches.add(record)
        session.undone.clear()
        session.revision++
        return "已写入 ${bytes.size} 字节 @ offset 0x${"%08x".format(fileOffset)} (revision=${session.revision})"
    }

    fun readBytes(sessionId: String, fileOffset: Long, size: Int): ByteArray {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        return RandomAccessFile(session.file, "r").use { raf ->
            raf.seek(fileOffset)
            ByteArray(size).also { raf.readFully(it) }
        }
    }

    fun readAllBytes(sessionId: String): ByteArray {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        return session.file.readBytes()
    }

    // ── Build ──

    fun resolveOutputFile(rawName: String, strategy: String, baseDir: File): File {
        val cleanName = rawName.replace('\\', '/').substringAfterLast('/').trim().ifBlank { "patched.so" }
        val base = File(baseDir, cleanName)
        if (strategy == "overwrite" || !base.exists()) return base
        if (strategy == "skip" && base.exists()) return base
        // rename
        val stem = base.nameWithoutExtension.ifBlank { "patched" }
        val ext = base.extension.takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
        var index = 1
        while (index < 10000) {
            val candidate = File(baseDir, "$stem-$index$ext")
            if (!candidate.exists()) return candidate
            index++
        }
        return File(baseDir, "$stem-${System.currentTimeMillis()}$ext")
    }

    fun build(sessionId: String, outputName: String, conflictStrategy: String = "rename"): File {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        val ws = WorkspaceManager.get(session.workspaceId) ?: error("工作区已关闭")
        val name = outputName.ifBlank { "${ws.file.nameWithoutExtension}.patched.so" }
        val outFile = resolveOutputFile(name, conflictStrategy, ws.file.parentFile!!)
        session.file.copyTo(outFile, overwrite = conflictStrategy == "overwrite")
        return outFile
    }

    data class BuildVariant(
        val outputName: String,
        val conflictStrategy: String = "rename",
        val writeReport: Boolean = true,
    )

    data class BuildResult(
        val outputPath: String,
        val size: Long,
        val checksums: Checksums,
        val reportPath: String?,
        val conflictStrategy: String,
    )

    fun buildMany(sessionId: String, variants: List<BuildVariant>): List<BuildResult> {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        val ws = WorkspaceManager.get(session.workspaceId) ?: error("工作区已关闭")
        val sessionBytes = session.file.readBytes()
        val results = mutableListOf<BuildResult>()

        for (variant in variants) {
            val name = variant.outputName.ifBlank { "${ws.file.nameWithoutExtension}.patched.so" }
            val outFile = resolveOutputFile(name, variant.conflictStrategy, ws.file.parentFile!!)
            outFile.writeBytes(sessionBytes)

            val reportFile = if (variant.writeReport) {
                val reportPath = File(outFile.parentFile, "${outFile.name}.report.json")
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
                    val cs = checksums(sessionBytes)
                    appendLine("    \"sha256\": \"${cs.sha256}\",")
                    appendLine("    \"md5\": \"${cs.md5}\",")
                    appendLine("    \"crc32\": ${cs.crc32}")
                    appendLine("  },")
                    appendLine("  \"patches\": [")
                    session.patches.forEachIndexed { i, p ->
                        append("    {\"index\":$i,\"kind\":\"${p.kind}\",\"offset\":${p.fileOffset},\"oldHex\":\"${p.oldHex}\",\"newHex\":\"${p.newHex}\"")
                        if (p.note.isNotBlank()) append(",\"note\":\"${p.note}\"")
                        appendLine("}")
                    }
                    appendLine("  ],")
                    appendLine("  \"builtAt\": ${System.currentTimeMillis()}")
                    appendLine("}")
                }
                reportPath.writeText(report)
                reportPath.absolutePath
            } else null

            results.add(BuildResult(
                outputPath = outFile.absolutePath,
                size = outFile.length(),
                checksums = checksums(sessionBytes),
                reportPath = reportFile,
                conflictStrategy = variant.conflictStrategy,
            ))
        }
        return results
    }

    // ── Audit ──

    fun auditDir(sessionId: String): File? {
        val session = sessions[sessionId] ?: return null
        val dir = File(session.file.parentFile, "audits")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun persistAudit(sessionId: String): File {
        val session = sessions[sessionId] ?: error("编辑会话不存在: $sessionId")
        val dir = auditDir(sessionId) ?: error("无法创建审计目录")

        // Prune old audits
        val existing = dir.listFiles { f -> f.isFile && f.name.startsWith("${session.id}-") }?.toList() ?: emptyList()
        if (existing.size >= MAX_AUDITS) {
            existing.sortedBy { it.lastModified() }.take(existing.size - MAX_AUDITS + 1).forEach { it.delete() }
        }

        val ts = System.currentTimeMillis()
        val auditFile = File(dir, "${session.id}-$ts.json")
        val sessionBytes = session.file.readBytes()
        val cs = checksums(sessionBytes)
        val audit = buildString {
            appendLine("{")
            appendLine("  \"sessionId\": \"${session.id}\",")
            appendLine("  \"workspaceId\": \"${session.workspaceId}\",")
            appendLine("  \"persistedAt\": $ts,")
            appendLine("  \"revision\": ${session.revision},")
            appendLine("  \"activePatchCount\": ${session.patches.size},")
            appendLine("  \"undonePatchCount\": ${session.undone.size},")
            appendLine("  \"snapshotCount\": ${session.snapshots.size},")
            appendLine("  \"currentTargetVersion\": \"${cs.sha256}\",")
            appendLine("  \"checksums\": {")
            appendLine("    \"sha256\": \"${cs.sha256}\",")
            appendLine("    \"md5\": \"${cs.md5}\",")
            appendLine("    \"crc32\": ${cs.crc32}")
            appendLine("  },")
            appendLine("  \"snapshots\": [")
            session.snapshots.forEachIndexed { i, s ->
                append("    {\"id\":\"${s.id}\",\"label\":\"${s.label}\",\"revision\":${s.revision},\"patchCount\":${s.patchCount},\"timestamp\":${s.timestamp}}")
                if (i < session.snapshots.size - 1) append(",")
                appendLine()
            }
            appendLine("  ],")
            appendLine("  \"patches\": [")
            session.patches.forEachIndexed { i, p ->
                append("    {\"index\":$i,\"timestamp\":${p.timestamp},\"kind\":\"${p.kind}\",\"locator\":\"${p.locator}\",\"fileOffset\":${p.fileOffset},\"oldHex\":\"${p.oldHex}\",\"newHex\":\"${p.newHex}\"")
                if (p.note.isNotBlank()) append(",\"note\":\"${p.note}\"")
                append("}")
                if (i < session.patches.size - 1) append(",")
                appendLine()
            }
            appendLine("  ]")
            appendLine("}")
        }
        auditFile.writeText(audit)
        return auditFile
    }

    fun listAudits(sessionId: String, prefix: String, limit: Int): List<File> {
        val dir = auditDir(sessionId) ?: return emptyList()
        return dir.listFiles { f -> f.name.endsWith(".json") }
            ?.filter { prefix.isEmpty() || it.name.contains(prefix) }
            ?.sortedByDescending { it.lastModified() }
            ?.take(limit)
            ?: emptyList()
    }
}