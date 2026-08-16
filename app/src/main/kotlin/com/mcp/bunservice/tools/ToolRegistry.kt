package com.mcp.bunservice.tools

import android.content.Context
import com.mcp.bunservice.BunApp
import com.mcp.bunservice.core.config.AppSettings
import com.mcp.bunservice.core.ToolStats
import com.mcp.bunservice.core.log.ToolCallLog
import com.mcp.bunservice.core.log.ToolCallLogger
import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ApkAnalyzeEngine
import com.mcp.bunservice.engine.AnalysisReportEngine
import com.mcp.bunservice.engine.AnalyzeCfgEngine
import com.mcp.bunservice.engine.AnalyzeCryptoEngine
import com.mcp.bunservice.engine.AnalyzeElfEngine
import com.mcp.bunservice.engine.AnalyzeEsilEngine
import com.mcp.bunservice.engine.AnalyzeFunctionsEngine
import com.mcp.bunservice.engine.AnalyzeXrefsEngine
import com.mcp.bunservice.engine.BatchWriteEngine
import com.mcp.bunservice.engine.BuildSoEngine
import com.mcp.bunservice.engine.CdEngine
import com.mcp.bunservice.engine.DeleteEngine
import com.mcp.bunservice.engine.DeviceInfoEngine
import com.mcp.bunservice.engine.DiffSoEngine
import com.mcp.bunservice.engine.EchoEngine
import com.mcp.bunservice.engine.EditAsmEngine
import com.mcp.bunservice.engine.EditFixSectionsEngine
import com.mcp.bunservice.engine.EditHexEngine
import com.mcp.bunservice.engine.EditSymbolEngine
import com.mcp.bunservice.engine.EmulateCallEngine
import com.mcp.bunservice.engine.EmulateDumpEngine
import com.mcp.bunservice.engine.FileInfoEngine
import com.mcp.bunservice.engine.HttpFetchEngine
import com.mcp.bunservice.engine.LiefApiEngine
import com.mcp.bunservice.engine.ListDirEngine
import com.mcp.bunservice.engine.RizinApiEngine
import com.mcp.bunservice.engine.ReadDisasmEngine
import com.mcp.bunservice.engine.ReadHexdumpEngine
import com.mcp.bunservice.engine.ReadLinesEngine
import com.mcp.bunservice.engine.ReadStatsEngine
import com.mcp.bunservice.engine.ReadmeEngine
import com.mcp.bunservice.engine.ReplaceLinesEngine
import com.mcp.bunservice.engine.ReplaceTextEngine
import com.mcp.bunservice.engine.RevertBackupEngine
import com.mcp.bunservice.engine.SearchBytesEngine
import com.mcp.bunservice.engine.SearchStringsEngine
import com.mcp.bunservice.engine.SessionAuditEngine
import com.mcp.bunservice.engine.SessionHistoryEngine
import com.mcp.bunservice.engine.SessionOpenEngine
import com.mcp.bunservice.engine.SoCloseEngine
import com.mcp.bunservice.engine.SoOpenEngine
import com.mcp.bunservice.engine.ToolEngine
import com.mcp.bunservice.engine.TreeEngine
import com.mcp.bunservice.engine.UnidbgApiEngine
import com.mcp.bunservice.engine.UnidbgSessionEngine
import com.mcp.bunservice.engine.XAnSoApiEngine
import com.mcp.bunservice.engine.SystemControlEngine
import com.mcp.bunservice.engine.AppConfigEngine
import com.mcp.bunservice.engine.MetaInfoEngine
import com.mcp.bunservice.engine.UnidbgMemoryEngine
import com.mcp.bunservice.engine.UnidbgDebugEngine
import com.mcp.bunservice.engine.UnidbgBatchEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.Semaphore

class ToolRegistry(context: Context) {

    private val appContext = context.applicationContext

    // ── Heavy tool concurrency gate ──
    @Volatile
    private var heavyPermits = 1
    private var heavyGate: Semaphore = Semaphore(1)

    fun reconfigureHeavyPermits(permits: Int) {
        val p = permits.coerceIn(1, 16)
        if (p == heavyPermits) return
        heavyPermits = p
        heavyGate = Semaphore(p)
    }

    // ── Per-tool sliding-window rate limiter ──
    private object RateLimiter {
        private val window = 60_000L
        private val lock = Any()
        private val byTool = HashMap<String, ArrayDeque<Long>>()

        fun tryAcquire(name: String, limit: Int): Boolean = synchronized(lock) {
            if (limit <= 0) return@synchronized true
            val now = System.currentTimeMillis()
            val timestamps = byTool.getOrPut(name) { ArrayDeque() }
            while (timestamps.firstOrNull()?.let { now - it > window } == true) timestamps.removeFirst()
            if (timestamps.size >= limit) return@synchronized false
            timestamps.addLast(now)
            true
        }

        fun reset(name: String? = null) = synchronized(lock) {
            if (name == null) byTool.clear() else byTool.remove(name)
        }
    }

    // ── 引擎注册表（可变，支持运行时注册/注销） ──
    private val engineMap = HashMap<String, ToolEngine>()

    // ── 响应式工具列表流 ──
    private val _toolsState = MutableStateFlow<List<McpTool>>(emptyList())
    val toolsState: StateFlow<List<McpTool>> = _toolsState.asStateFlow()

    init {
        // 初始化内置引擎
        val unidbgDispatch = com.mcp.bunservice.unidbg.UnidbgDispatch(appContext)
        val builtin = buildMap {
            put("echo", EchoEngine())
            put("device_info", DeviceInfoEngine(context))
            put("http_fetch", HttpFetchEngine())
            put("so_open", SoOpenEngine())
            put("so_close", SoCloseEngine())
            put("apk_analyze", ApkAnalyzeEngine())
            put("analyze_elf", AnalyzeElfEngine())
            put("read_stats", ReadStatsEngine())
            put("analysis_report", AnalysisReportEngine())
            put("analyze_functions", AnalyzeFunctionsEngine())
            put("analyze_cfg", AnalyzeCfgEngine())
            put("analyze_crypto", AnalyzeCryptoEngine())
            put("analyze_xrefs", AnalyzeXrefsEngine())
            put("analyze_esil", AnalyzeEsilEngine())
            put("search_bytes", SearchBytesEngine())
            put("search_strings", SearchStringsEngine())
            put("read_disasm", ReadDisasmEngine())
            put("read_hexdump", ReadHexdumpEngine())
            put("edit_hex", EditHexEngine())
            put("edit_asm", EditAsmEngine())
            put("edit_symbol", EditSymbolEngine())
            put("edit_fix_sections", EditFixSectionsEngine())
            put("session_open", SessionOpenEngine())
            put("session_history", SessionHistoryEngine())
            put("session_audit", SessionAuditEngine())
            put("build_so", BuildSoEngine())
            put("diff_so", DiffSoEngine())
            put("read_lines", ReadLinesEngine())
            put("replace_lines", ReplaceLinesEngine())
            put("replace_text", ReplaceTextEngine())
            put("revert_to_backup", RevertBackupEngine())
            put("file_info", FileInfoEngine())
            put("readme", ReadmeEngine())
            put("cd", CdEngine())
            put("ls", ListDirEngine())
            put("tree", TreeEngine())
            put("delete", DeleteEngine())
            put("batch_write", BatchWriteEngine())
            put("rizin_api", RizinApiEngine())
            put("lief_api", LiefApiEngine())
            put("unidbg_api", UnidbgApiEngine(unidbgDispatch))
            put("xanso_api", XAnSoApiEngine())
            put("system_control", SystemControlEngine(unidbgDispatch))
            put("app_config", AppConfigEngine(BunApp.instance.settingsManager))
            put("meta_info", MetaInfoEngine(this@ToolRegistry, unidbgDispatch))

            // ── Unidbg emulation backend ──
            put("emulate_call", EmulateCallEngine(unidbgDispatch))
            put("emulate_dump", EmulateDumpEngine(unidbgDispatch))
            put("unidbg_session", UnidbgSessionEngine(unidbgDispatch))
            put("unidbg_memory", UnidbgMemoryEngine(unidbgDispatch))
            put("unidbg_debug", UnidbgDebugEngine(unidbgDispatch))
            put("unidbg_batch", UnidbgBatchEngine(unidbgDispatch))

            // ── APK MCP 工具集 ──
            putAll(com.mcp.bunservice.apkmcp.ApkMcpModule.allEngines())

            // ── DEX 增强工具集 ──
            putAll(com.mcp.bunservice.dexmodule.DexModule.allEngines())
        }
        engineMap.putAll(builtin)
        refreshToolsState()
    }

    /** 刷新工具列表状态 */
    private fun refreshToolsState() {
        _toolsState.value = engineMap.values.map { it.tool }
    }

    /**
     * 注册一个新工具引擎（运行时动态注册）。
     * 如果名称已存在则覆盖并返回旧引擎，否则返回 null。
     */
    fun registerEngine(name: String, engine: ToolEngine): ToolEngine? {
        val old = engineMap.put(name, engine)
        refreshToolsState()
        return old
    }

    /**
     * 注销一个工具引擎。
     * 返回被移除的引擎，如果不存在返回 null。
     */
    fun unregisterEngine(name: String): ToolEngine? {
        val old = engineMap.remove(name)
        if (old != null) refreshToolsState()
        return old
    }

    val tools: List<McpTool> get() = engineMap.values.map { it.tool }

    /** Names of tools marked as heavy (concurrency-gated). */
    val heavyNames: Set<String> get() = engineMap.filterValues { it.heavy }.keys

    fun getTool(name: String): McpTool? = engineMap[name]?.tool

    fun isToolDisabled(settings: AppSettings, name: String): Boolean {
        val raw = settings.disabledTools
        if (raw.isBlank()) return false
        return raw.split(',').any { it.trim() == name }
    }

    /**
     * Execute a tool with full governance policy:
     * 1. disabledTools blacklist
     * 2. per-tool rate limit (sliding 60s window)
     * 3. heavy-tool concurrency gate (Semaphore)
     * 4. result truncation (toolResultMaxChars)
     */
    suspend fun executeTool(name: String, arguments: JsonObject?, settings: AppSettings? = null): McpToolResult {
        val engine = engineMap[name]
        if (engine == null) {
            val result = McpToolResult(
                content = listOf(McpContent(type = "text", text = "Unknown tool: $name")),
                isError = true
            )
            ToolCallLogger.log(appContext, ToolCallLog(
                timestamp = System.currentTimeMillis(),
                toolName = name,
                success = false,
                durationMs = 0,
                argsSummary = arguments?.toString()?.take(200) ?: "",
                resultSummary = "Unknown tool",
                fullArgs = arguments?.toString() ?: "",
            ))
            return result
        }

        // ── 1. Disabled tools policy ──
        if (settings != null && isToolDisabled(settings, name)) {
            return policyError("TOOL_DISABLED", "Tool $name is disabled by server policy (settings.disabledTools).")
        }

        // ── 2. Rate limit ──
        val rateLimit = settings?.toolCallRateLimitPerMin ?: 0
        if (rateLimit > 0 && !RateLimiter.tryAcquire(name, rateLimit)) {
            return policyError("RATE_LIMITED", "Tool $name hit the per-minute rate limit ($rateLimit/min). Retry shortly.")
        }

        // ── 3. Heavy concurrency gate ──
        val isHeavy = engine.heavy
        val acquiredGate = heavyGate
        if (isHeavy && !acquiredGate.tryAcquire()) {
            val result = McpToolResult(
                content = listOf(McpContent(type = "text",
                    text = "SERVER_BUSY: Another analysis task is running. Retry the same call shortly.")),
                isError = true
            )
            ToolCallLogger.log(appContext, ToolCallLog(
                timestamp = System.currentTimeMillis(),
                toolName = name,
                success = false,
                durationMs = 0,
                argsSummary = arguments?.toString()?.take(200) ?: "",
                resultSummary = "SERVER_BUSY",
                fullArgs = arguments?.toString() ?: "",
            ))
            return result
        }

        val startTime = System.currentTimeMillis()
        val result = try {
            if (engine is AppConfigEngine && settings != null) {
                engine.executeWithSettings(arguments, settings)
            } else {
                engine.execute(arguments)
            }
        } catch (e: Exception) {
            val duration = System.currentTimeMillis() - startTime
            ToolCallLogger.log(appContext, ToolCallLog(
                timestamp = System.currentTimeMillis(),
                toolName = name,
                success = false,
                durationMs = duration,
                argsSummary = arguments?.toString()?.take(200) ?: "",
                resultSummary = "Exception: ${e.message}".take(200),
                fullArgs = arguments?.toString() ?: "",
            ))
            return McpToolResult(
                content = listOf(McpContent(type = "text", text = "Error: ${e.message}")),
                isError = true
            )
        } finally {
            if (isHeavy) acquiredGate.release()
        }
        val duration = System.currentTimeMillis() - startTime

        ToolCallLogger.log(appContext, ToolCallLog(
            timestamp = System.currentTimeMillis(),
            toolName = name,
            success = true,
            durationMs = duration,
            argsSummary = arguments?.toString()?.take(200) ?: "",
            resultSummary = result.content.firstOrNull()?.text?.take(200) ?: "",
            fullArgs = arguments?.toString() ?: "",
        ))

        ToolStats.record(name, true, duration)

        // ── 4. Result truncation ──
        val maxChars = settings?.toolResultMaxChars ?: 0
        if (maxChars > 0 && !result.isError) {
            val truncated = result.content.map { c ->
                if (c.type == "text" && c.text != null && c.text.length > maxChars) {
                    c.copy(text = c.text.take(maxChars) + "\n\n[truncated: ${c.text.length} chars, showing first $maxChars]")
                } else c
            }
            return result.copy(content = truncated)
        }

        return result
    }

    private suspend fun policyError(type: String, message: String): McpToolResult {
        ToolCallLogger.log(appContext, ToolCallLog(
            timestamp = System.currentTimeMillis(),
            toolName = type,
            success = false,
            durationMs = 0,
            argsSummary = "",
            resultSummary = message,
            fullArgs = "",
        ))
        return McpToolResult(
            content = listOf(McpContent(type = "text", text = message)),
            isError = true
        )
    }
}
