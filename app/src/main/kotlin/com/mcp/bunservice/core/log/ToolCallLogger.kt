package com.mcp.bunservice.core.log

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Serializable
data class ToolCallLog(
    val timestamp: Long,
    val toolName: String,
    val success: Boolean,
    val durationMs: Long,
    val argsSummary: String,
    val resultSummary: String,
    val fullArgs: String = "",
)

enum class LogPeriod(val label: String) {
    TODAY("今天"),
    WEEK("本周"),
    MONTH("本月"),
    ALL("全部"),
}

object ToolCallLogger {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val logDirName = "tool_logs"

    private fun getLogDir(context: Context): File {
        val dir = File(context.filesDir, logDirName)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun getLogFile(context: Context, dateStr: String): File {
        return File(getLogDir(context), "$dateStr.jsonl")
    }

    private fun todayStr(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        return sdf.format(Date())
    }

    suspend fun log(context: Context, entry: ToolCallLog) {
        withContext(Dispatchers.IO) {
            try {
                val file = getLogFile(context, todayStr())
                file.appendText(json.encodeToString(ToolCallLog.serializer(), entry) + "\n")
            } catch (e: Exception) {
                android.util.Log.e("ToolCallLogger", "Failed to write log", e)
            }
        }
    }

    suspend fun readLogs(context: Context, period: LogPeriod): List<ToolCallLog> {
        return withContext(Dispatchers.IO) {
            val dir = getLogDir(context)
            val files = dir.listFiles { f -> f.name.endsWith(".jsonl") }?.sortedByDescending { it.name } ?: emptyList()

            val cutoffMillis = when (period) {
                LogPeriod.TODAY -> {
                    val cal = Calendar.getInstance()
                    cal.set(Calendar.HOUR_OF_DAY, 0)
                    cal.set(Calendar.MINUTE, 0)
                    cal.set(Calendar.SECOND, 0)
                    cal.set(Calendar.MILLISECOND, 0)
                    cal.timeInMillis
                }
                LogPeriod.WEEK -> {
                    val cal = Calendar.getInstance()
                    cal.add(Calendar.DAY_OF_YEAR, -7)
                    cal.timeInMillis
                }
                LogPeriod.MONTH -> {
                    val cal = Calendar.getInstance()
                    cal.add(Calendar.DAY_OF_YEAR, -30)
                    cal.timeInMillis
                }
                LogPeriod.ALL -> 0L
            }

            val result = mutableListOf<ToolCallLog>()
            for (file in files) {
                val lines = file.readLines()
                for (line in lines) {
                    if (line.isBlank()) continue
                    try {
                        val entry = json.decodeFromString(ToolCallLog.serializer(), line)
                        if (entry.timestamp >= cutoffMillis) {
                            result.add(entry)
                        }
                    } catch (_: Exception) { }
                }
            }
            result.sortedByDescending { it.timestamp }
        }
    }

    suspend fun clearAllLogs(context: Context) {
        withContext(Dispatchers.IO) {
            getLogDir(context).listFiles()?.forEach { it.delete() }
        }
    }
}