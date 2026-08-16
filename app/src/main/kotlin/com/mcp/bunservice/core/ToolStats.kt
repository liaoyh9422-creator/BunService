package com.mcp.bunservice.core

import android.content.Context
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * ToolStats — 每工具调用统计聚合（对齐 SOMCP ToolStats）。
 *
 * 内存中维护 per-tool calls/ok/failed/avgMs/maxMs/lastError，
 * 可选持久化到 externalFilesDir/toolstats.json。
 * 持久化节流：最多每 15 秒一次。
 */
object ToolStats {

    private data class Stat(
        var calls: Long = 0,
        var ok: Long = 0,
        var failed: Long = 0,
        var totalMicros: Long = 0,
        var maxMicros: Long = 0,
        var lastError: String = "",
        var lastAt: Long = 0,
    )

    private val stats = ConcurrentHashMap<String, Stat>()
    @Volatile private var enabled = true
    @Volatile private var startedAt = System.currentTimeMillis()
    @Volatile private var persistEnabled = true
    private var ctx: Context? = null
    @Volatile private var lastFlushAt = 0L
    private const val FLUSH_MIN_GAP_MS = 15_000L

    fun setEnabled(v: Boolean) { enabled = v }
    fun setPersistEnabled(v: Boolean) { persistEnabled = v }

    fun attachContext(context: Context) {
        ctx = context.applicationContext
        if (persistEnabled) loadFromDisk()
    }

    fun reset() {
        stats.clear()
        startedAt = System.currentTimeMillis()
        runCatching { statsFile()?.delete() }
    }

    fun record(name: String, ok: Boolean, micros: Long, error: String = "") {
        if (!enabled) return
        val s = stats.computeIfAbsent(name) { Stat() }
        synchronized(s) {
            s.calls++
            if (ok) s.ok++ else s.failed++
            s.totalMicros += micros
            if (micros > s.maxMicros) s.maxMicros = micros
            if (!ok) s.lastError = error
            s.lastAt = System.currentTimeMillis()
        }
        maybePersist()
    }

    private fun maybePersist() {
        if (!persistEnabled) return
        val now = System.currentTimeMillis()
        if (now - lastFlushAt < FLUSH_MIN_GAP_MS) return
        lastFlushAt = now
        Thread(::persistToDisk, "toolstats-flush").start()
    }

    private fun statsFile(): File? {
        val c = ctx ?: return null
        val dir = File(c.getExternalFilesDir(null) ?: c.filesDir, "stats")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "toolstats.json")
    }

    private fun loadFromDisk() {
        val f = statsFile() ?: return
        if (!f.exists()) return
        runCatching {
            val raw = f.readText()
            val obj = kotlinx.serialization.json.Json.parseToJsonElement(raw) as JsonObject
            val arr = obj["tools"] as? JsonArray ?: return@runCatching
            for (item in arr) {
                val t = item as? JsonObject ?: continue
                val name = (t["tool"] as? JsonPrimitive)?.content ?: continue
                if (name.isBlank()) continue
                val s = Stat()
                s.calls = (t["calls"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                s.ok = (t["ok"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                s.failed = (t["failed"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                val avgMs = (t["avgMs"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
                s.totalMicros = (avgMs * 1000.0).toLong() * s.calls
                s.maxMicros = ((t["maxMs"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0 * 1000.0).toLong()
                s.lastError = (t["lastError"] as? JsonPrimitive)?.content ?: ""
                s.lastAt = (t["lastAt"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                stats[name] = s
            }
            startedAt = (obj["startedAt"] as? JsonPrimitive)?.content?.toLongOrNull() ?: System.currentTimeMillis()
        }
    }

    private fun persistToDisk() {
        val f = statsFile() ?: return
        runCatching { f.writeText(snapshot().toString()) }
    }

    fun snapshot(): JsonObject {
        val now = System.currentTimeMillis()
        val arr = buildJsonArray {
            stats.entries.sortedByDescending { it.value.lastAt }.forEach { (name, s) ->
                val avgMicros = if (s.calls > 0) s.totalMicros / s.calls else 0
                add(buildJsonObject {
                    put("tool", name)
                    put("calls", s.calls)
                    put("ok", s.ok)
                    put("failed", s.failed)
                    put("avgMs", avgMicros / 1000.0)
                    put("maxMs", s.maxMicros / 1000.0)
                    put("lastError", s.lastError)
                    put("lastAt", s.lastAt)
                })
            }
        }
        var totalCalls = 0L
        var totalOk = 0L
        var totalFailed = 0L
        stats.values.forEach { totalCalls += it.calls; totalOk += it.ok; totalFailed += it.failed }
        return buildJsonObject {
            put("collecting", enabled)
            put("persistEnabled", persistEnabled)
            put("uptimeMillis", now - startedAt)
            put("totalCalls", totalCalls)
            put("totalOk", totalOk)
            put("totalFailed", totalFailed)
            put("distinctTools", stats.size)
            put("tools", arr)
        }
    }
}