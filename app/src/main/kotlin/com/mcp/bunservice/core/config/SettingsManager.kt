package com.mcp.bunservice.core.config

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "bun_settings")

data class AppSettings(
    val darkMode: Boolean = false,
    val accentColorIndex: Int = 0,
    val port: Int = 8080,
    val bearerToken: String = "",
    val serverRunning: Boolean = false,
    // ── Server security & governance ──
    val authEnabled: Boolean = false,
    val maxConcurrentTools: Int = 1,
    val toolCallRateLimitPerMin: Int = 0,
    val disabledTools: String = "",
    val maxRequestKb: Int = 1024,
    val toolResultMaxChars: Int = 0,
    val requestTimeoutMs: Int = 30000,
    // ── Engine limits ──
    val defaultLimit: Int = 80,
    val stringLimit: Int = 120,
    val disasmLimit: Int = 240,
    val disasmMaxBytes: Int = 4096,
    val maxPatchBytes: Int = 4096,
    val hexdumpMaxBytes: Int = 512,
    val maxCompareRanges: Int = 500,
    val defaultDisasmBytes: Int = 256,
    val indexCacheEnabled: Boolean = true,
    val parseMetadataInList: Boolean = true,
    // ── Edit policy ──
    val editStrictValidation: Boolean = true,
    val editCheckDeep: Boolean = true,
    val autoSnapshotBeforeEdit: Boolean = false,
    val editAutoPersist: Boolean = false,
    val maxSnapshots: Int = 20,
    val maxAudits: Int = 100,
    // ── Build policy ──
    val outputConflictStrategy: String = "rename",
    val writePatchReport: Boolean = true,
    val buildCopyToWorkDir: Boolean = false,
    val maxBuildOutputs: Int = 200,
    val defaultBuildVariants: Int = 8,
    // ── Native backend ──
    val nativeBackend: String = "none",
    val emulationEnabled: Boolean = false,
    val disasmPseudoFallback: Boolean = true,
    // ── Tool exposure & governance ──
    val leanTools: Boolean = false,
    val collectToolStats: Boolean = true,
    val toolStatsPersist: Boolean = true,
    // ── Tunnel / Bore ──
    val tunnelEnabled: Boolean = false,
    val tunnelServerHost: String = "bore.pub",
    val tunnelServerPort: Int = 7835,
    val tunnelRequestedRemotePort: Int = 0,
    val tunnelSecret: String = "",
    val tunnelUseTls: Boolean = false,
    val tunnelAutoReconnect: Boolean = true,
    val tunnelMaxReconnectAttempts: Int = 10,
    val tunnelReconnectDelayMs: Long = 3000,
    val tunnelHeartbeatTimeoutMs: Long = 30_000,
)

class SettingsManager(private val context: Context) {

    private object Keys {
        val DARK_MODE = booleanPreferencesKey("dark_mode")
        val ACCENT_COLOR = intPreferencesKey("accent_color")
        val PORT = intPreferencesKey("port")
        val BEARER_TOKEN = stringPreferencesKey("bearer_token")
        val SERVER_RUNNING = booleanPreferencesKey("server_running")
        // ── Server security & governance ──
        val AUTH_ENABLED = booleanPreferencesKey("auth_enabled")
        val MAX_CONCURRENT_TOOLS = intPreferencesKey("max_concurrent_tools")
        val TOOL_CALL_RATE_LIMIT_PER_MIN = intPreferencesKey("tool_call_rate_limit_per_min")
        val DISABLED_TOOLS = stringPreferencesKey("disabled_tools")
        val MAX_REQUEST_KB = intPreferencesKey("max_request_kb")
        val TOOL_RESULT_MAX_CHARS = intPreferencesKey("tool_result_max_chars")
        val REQUEST_TIMEOUT_MS = intPreferencesKey("request_timeout_ms")
        // ── Engine limits ──
        val DEFAULT_LIMIT = intPreferencesKey("default_limit")
        val STRING_LIMIT = intPreferencesKey("string_limit")
        val DISASM_LIMIT = intPreferencesKey("disasm_limit")
        val DISASM_MAX_BYTES = intPreferencesKey("disasm_max_bytes")
        val MAX_PATCH_BYTES = intPreferencesKey("max_patch_bytes")
        val HEXDUMP_MAX_BYTES = intPreferencesKey("hexdump_max_bytes")
        val MAX_COMPARE_RANGES = intPreferencesKey("max_compare_ranges")
        val DEFAULT_DISASM_BYTES = intPreferencesKey("default_disasm_bytes")
        val INDEX_CACHE_ENABLED = booleanPreferencesKey("index_cache_enabled")
        val PARSE_METADATA_IN_LIST = booleanPreferencesKey("parse_metadata_in_list")
        // ── Edit policy ──
        val EDIT_STRICT_VALIDATION = booleanPreferencesKey("edit_strict_validation")
        val EDIT_CHECK_DEEP = booleanPreferencesKey("edit_check_deep")
        val AUTO_SNAPSHOT_BEFORE_EDIT = booleanPreferencesKey("auto_snapshot_before_edit")
        val EDIT_AUTO_PERSIST = booleanPreferencesKey("edit_auto_persist")
        val MAX_SNAPSHOTS = intPreferencesKey("max_snapshots")
        val MAX_AUDITS = intPreferencesKey("max_audits")
        // ── Build policy ──
        val OUTPUT_CONFLICT_STRATEGY = stringPreferencesKey("output_conflict_strategy")
        val WRITE_PATCH_REPORT = booleanPreferencesKey("write_patch_report")
        val BUILD_COPY_TO_WORK_DIR = booleanPreferencesKey("build_copy_to_work_dir")
        val MAX_BUILD_OUTPUTS = intPreferencesKey("max_build_outputs")
        val DEFAULT_BUILD_VARIANTS = intPreferencesKey("default_build_variants")
        // ── Native backend ──
        val NATIVE_BACKEND = stringPreferencesKey("native_backend")
        val EMULATION_ENABLED = booleanPreferencesKey("emulation_enabled")
        val DISASM_PSEUDO_FALLBACK = booleanPreferencesKey("disasm_pseudo_fallback")
        // ── Tool exposure & governance ──
        val LEAN_TOOLS = booleanPreferencesKey("lean_tools")
        val COLLECT_TOOL_STATS = booleanPreferencesKey("collect_tool_stats")
        val TOOL_STATS_PERSIST = booleanPreferencesKey("tool_stats_persist")
        // ── Tunnel / Bore ──
        val TUNNEL_ENABLED = booleanPreferencesKey("tunnel_enabled")
        val TUNNEL_SERVER_HOST = stringPreferencesKey("tunnel_server_host")
        val TUNNEL_SERVER_PORT = intPreferencesKey("tunnel_server_port")
        val TUNNEL_REMOTE_PORT = intPreferencesKey("tunnel_remote_port")
        val TUNNEL_SECRET = stringPreferencesKey("tunnel_secret")
        val TUNNEL_USE_TLS = booleanPreferencesKey("tunnel_use_tls")
        val TUNNEL_AUTO_RECONNECT = booleanPreferencesKey("tunnel_auto_reconnect")
        val TUNNEL_MAX_RECONNECT = intPreferencesKey("tunnel_max_reconnect")
        val TUNNEL_RECONNECT_DELAY = longPreferencesKey("tunnel_reconnect_delay")
        val TUNNEL_HEARTBEAT_TIMEOUT = longPreferencesKey("tunnel_heartbeat_timeout")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            darkMode = prefs[Keys.DARK_MODE] ?: false,
            accentColorIndex = prefs[Keys.ACCENT_COLOR] ?: 0,
            port = prefs[Keys.PORT] ?: 8080,
            bearerToken = prefs[Keys.BEARER_TOKEN] ?: "",
            serverRunning = prefs[Keys.SERVER_RUNNING] ?: false,
            authEnabled = prefs[Keys.AUTH_ENABLED] ?: false,
            maxConcurrentTools = prefs[Keys.MAX_CONCURRENT_TOOLS] ?: 1,
            toolCallRateLimitPerMin = prefs[Keys.TOOL_CALL_RATE_LIMIT_PER_MIN] ?: 0,
            disabledTools = prefs[Keys.DISABLED_TOOLS] ?: "",
            maxRequestKb = prefs[Keys.MAX_REQUEST_KB] ?: 1024,
            toolResultMaxChars = prefs[Keys.TOOL_RESULT_MAX_CHARS] ?: 0,
            requestTimeoutMs = prefs[Keys.REQUEST_TIMEOUT_MS] ?: 30000,
            // Engine limits
            defaultLimit = prefs[Keys.DEFAULT_LIMIT] ?: 80,
            stringLimit = prefs[Keys.STRING_LIMIT] ?: 120,
            disasmLimit = prefs[Keys.DISASM_LIMIT] ?: 240,
            disasmMaxBytes = prefs[Keys.DISASM_MAX_BYTES] ?: 4096,
            maxPatchBytes = prefs[Keys.MAX_PATCH_BYTES] ?: 4096,
            hexdumpMaxBytes = prefs[Keys.HEXDUMP_MAX_BYTES] ?: 512,
            maxCompareRanges = prefs[Keys.MAX_COMPARE_RANGES] ?: 500,
            defaultDisasmBytes = prefs[Keys.DEFAULT_DISASM_BYTES] ?: 256,
            indexCacheEnabled = prefs[Keys.INDEX_CACHE_ENABLED] ?: true,
            parseMetadataInList = prefs[Keys.PARSE_METADATA_IN_LIST] ?: true,
            // Edit policy
            editStrictValidation = prefs[Keys.EDIT_STRICT_VALIDATION] ?: true,
            editCheckDeep = prefs[Keys.EDIT_CHECK_DEEP] ?: true,
            autoSnapshotBeforeEdit = prefs[Keys.AUTO_SNAPSHOT_BEFORE_EDIT] ?: false,
            editAutoPersist = prefs[Keys.EDIT_AUTO_PERSIST] ?: false,
            maxSnapshots = prefs[Keys.MAX_SNAPSHOTS] ?: 20,
            maxAudits = prefs[Keys.MAX_AUDITS] ?: 100,
            // Build policy
            outputConflictStrategy = prefs[Keys.OUTPUT_CONFLICT_STRATEGY] ?: "rename",
            writePatchReport = prefs[Keys.WRITE_PATCH_REPORT] ?: true,
            buildCopyToWorkDir = prefs[Keys.BUILD_COPY_TO_WORK_DIR] ?: false,
            maxBuildOutputs = prefs[Keys.MAX_BUILD_OUTPUTS] ?: 200,
            defaultBuildVariants = prefs[Keys.DEFAULT_BUILD_VARIANTS] ?: 8,
            // Native backend
            nativeBackend = prefs[Keys.NATIVE_BACKEND] ?: "none",
            emulationEnabled = prefs[Keys.EMULATION_ENABLED] ?: false,
            disasmPseudoFallback = prefs[Keys.DISASM_PSEUDO_FALLBACK] ?: true,
            // Tool exposure & governance
            leanTools = prefs[Keys.LEAN_TOOLS] ?: false,
            collectToolStats = prefs[Keys.COLLECT_TOOL_STATS] ?: true,
            toolStatsPersist = prefs[Keys.TOOL_STATS_PERSIST] ?: true,
            // Tunnel / Bore
            tunnelEnabled = prefs[Keys.TUNNEL_ENABLED] ?: false,
            tunnelServerHost = prefs[Keys.TUNNEL_SERVER_HOST] ?: "bore.pub",
            tunnelServerPort = prefs[Keys.TUNNEL_SERVER_PORT] ?: 7835,
            tunnelRequestedRemotePort = prefs[Keys.TUNNEL_REMOTE_PORT] ?: 0,
            tunnelSecret = prefs[Keys.TUNNEL_SECRET] ?: "",
            tunnelUseTls = prefs[Keys.TUNNEL_USE_TLS] ?: false,
            tunnelAutoReconnect = prefs[Keys.TUNNEL_AUTO_RECONNECT] ?: true,
            tunnelMaxReconnectAttempts = prefs[Keys.TUNNEL_MAX_RECONNECT] ?: 10,
            tunnelReconnectDelayMs = prefs[Keys.TUNNEL_RECONNECT_DELAY] ?: 3000L,
            tunnelHeartbeatTimeoutMs = prefs[Keys.TUNNEL_HEARTBEAT_TIMEOUT] ?: 30_000L,
        )
    }

    suspend fun updateDarkMode(value: Boolean) {
        context.dataStore.edit { it[Keys.DARK_MODE] = value }
    }

    suspend fun updateAccentColor(value: Int) {
        context.dataStore.edit { it[Keys.ACCENT_COLOR] = value }
    }

    suspend fun updatePort(value: Int) {
        context.dataStore.edit { it[Keys.PORT] = value }
    }

    suspend fun updateBearerToken(value: String) {
        context.dataStore.edit { it[Keys.BEARER_TOKEN] = value }
    }

    suspend fun updateServerRunning(value: Boolean) {
        context.dataStore.edit { it[Keys.SERVER_RUNNING] = value }
    }

    suspend fun updateAuthEnabled(value: Boolean) {
        context.dataStore.edit { it[Keys.AUTH_ENABLED] = value }
    }

    suspend fun updateMaxConcurrentTools(value: Int) {
        context.dataStore.edit { it[Keys.MAX_CONCURRENT_TOOLS] = value.coerceIn(1, 16) }
    }

    suspend fun updateToolCallRateLimitPerMin(value: Int) {
        context.dataStore.edit { it[Keys.TOOL_CALL_RATE_LIMIT_PER_MIN] = value.coerceIn(0, 60000) }
    }

    suspend fun updateDisabledTools(value: String) {
        context.dataStore.edit { it[Keys.DISABLED_TOOLS] = value }
    }

    suspend fun updateMaxRequestKb(value: Int) {
        context.dataStore.edit { it[Keys.MAX_REQUEST_KB] = value.coerceIn(64, 16384) }
    }

    suspend fun updateToolResultMaxChars(value: Int) {
        context.dataStore.edit { it[Keys.TOOL_RESULT_MAX_CHARS] = value.coerceIn(0, 1_000_000) }
    }

    suspend fun updateRequestTimeoutMs(value: Int) {
        context.dataStore.edit { it[Keys.REQUEST_TIMEOUT_MS] = value.coerceIn(5000, 300000) }
    }

    // ── Engine limits ──

    suspend fun updateDefaultLimit(value: Int) { context.dataStore.edit { it[Keys.DEFAULT_LIMIT] = value.coerceIn(10, 500) } }
    suspend fun updateStringLimit(value: Int) { context.dataStore.edit { it[Keys.STRING_LIMIT] = value.coerceIn(10, 1000) } }
    suspend fun updateDisasmLimit(value: Int) { context.dataStore.edit { it[Keys.DISASM_LIMIT] = value.coerceIn(20, 5000) } }
    suspend fun updateDisasmMaxBytes(value: Int) { context.dataStore.edit { it[Keys.DISASM_MAX_BYTES] = value.coerceIn(256, 65536) } }
    suspend fun updateMaxPatchBytes(value: Int) { context.dataStore.edit { it[Keys.MAX_PATCH_BYTES] = value.coerceIn(1, 65536) } }
    suspend fun updateHexdumpMaxBytes(value: Int) { context.dataStore.edit { it[Keys.HEXDUMP_MAX_BYTES] = value.coerceIn(16, 4096) } }
    suspend fun updateMaxCompareRanges(value: Int) { context.dataStore.edit { it[Keys.MAX_COMPARE_RANGES] = value.coerceIn(10, 5000) } }
    suspend fun updateDefaultDisasmBytes(value: Int) { context.dataStore.edit { it[Keys.DEFAULT_DISASM_BYTES] = value.coerceIn(16, 16384) } }
    suspend fun updateIndexCacheEnabled(value: Boolean) { context.dataStore.edit { it[Keys.INDEX_CACHE_ENABLED] = value } }
    suspend fun updateParseMetadataInList(value: Boolean) { context.dataStore.edit { it[Keys.PARSE_METADATA_IN_LIST] = value } }

    // ── Edit policy ──

    suspend fun updateEditStrictValidation(value: Boolean) { context.dataStore.edit { it[Keys.EDIT_STRICT_VALIDATION] = value } }
    suspend fun updateEditCheckDeep(value: Boolean) { context.dataStore.edit { it[Keys.EDIT_CHECK_DEEP] = value } }
    suspend fun updateAutoSnapshotBeforeEdit(value: Boolean) { context.dataStore.edit { it[Keys.AUTO_SNAPSHOT_BEFORE_EDIT] = value } }
    suspend fun updateEditAutoPersist(value: Boolean) { context.dataStore.edit { it[Keys.EDIT_AUTO_PERSIST] = value } }
    suspend fun updateMaxSnapshots(value: Int) { context.dataStore.edit { it[Keys.MAX_SNAPSHOTS] = value.coerceIn(1, 100) } }
    suspend fun updateMaxAudits(value: Int) { context.dataStore.edit { it[Keys.MAX_AUDITS] = value.coerceIn(10, 1000) } }

    // ── Build policy ──

    suspend fun updateOutputConflictStrategy(value: String) { context.dataStore.edit { it[Keys.OUTPUT_CONFLICT_STRATEGY] = if (value == "overwrite") "overwrite" else "rename" } }
    suspend fun updateWritePatchReport(value: Boolean) { context.dataStore.edit { it[Keys.WRITE_PATCH_REPORT] = value } }
    suspend fun updateBuildCopyToWorkDir(value: Boolean) { context.dataStore.edit { it[Keys.BUILD_COPY_TO_WORK_DIR] = value } }
    suspend fun updateMaxBuildOutputs(value: Int) { context.dataStore.edit { it[Keys.MAX_BUILD_OUTPUTS] = value.coerceIn(10, 2000) } }
    suspend fun updateDefaultBuildVariants(value: Int) { context.dataStore.edit { it[Keys.DEFAULT_BUILD_VARIANTS] = value.coerceIn(1, 64) } }

    // ── Native backend ──

    suspend fun updateNativeBackend(value: String) { context.dataStore.edit { it[Keys.NATIVE_BACKEND] = if (value in setOf("none", "rizin")) value else "none" } }
    suspend fun updateEmulationEnabled(value: Boolean) { context.dataStore.edit { it[Keys.EMULATION_ENABLED] = value } }
    suspend fun updateDisasmPseudoFallback(value: Boolean) { context.dataStore.edit { it[Keys.DISASM_PSEUDO_FALLBACK] = value } }

    // ── Tool exposure & governance ──

    suspend fun updateLeanTools(value: Boolean) { context.dataStore.edit { it[Keys.LEAN_TOOLS] = value } }
    suspend fun updateCollectToolStats(value: Boolean) { context.dataStore.edit { it[Keys.COLLECT_TOOL_STATS] = value } }
    suspend fun updateToolStatsPersist(value: Boolean) { context.dataStore.edit { it[Keys.TOOL_STATS_PERSIST] = value } }

    // ── Tunnel / Bore ──

    suspend fun updateTunnelEnabled(value: Boolean) { context.dataStore.edit { it[Keys.TUNNEL_ENABLED] = value } }
    suspend fun updateTunnelServerHost(value: String) { context.dataStore.edit { it[Keys.TUNNEL_SERVER_HOST] = value } }
    suspend fun updateTunnelServerPort(value: Int) { context.dataStore.edit { it[Keys.TUNNEL_SERVER_PORT] = value.coerceIn(1, 65535) } }
    suspend fun updateTunnelRequestedRemotePort(value: Int) { context.dataStore.edit { it[Keys.TUNNEL_REMOTE_PORT] = value.coerceIn(0, 65535) } }
    suspend fun updateTunnelSecret(value: String) { context.dataStore.edit { it[Keys.TUNNEL_SECRET] = value } }
    suspend fun updateTunnelUseTls(value: Boolean) { context.dataStore.edit { it[Keys.TUNNEL_USE_TLS] = value } }
    suspend fun updateTunnelAutoReconnect(value: Boolean) { context.dataStore.edit { it[Keys.TUNNEL_AUTO_RECONNECT] = value } }
    suspend fun updateTunnelMaxReconnectAttempts(value: Int) { context.dataStore.edit { it[Keys.TUNNEL_MAX_RECONNECT] = value.coerceIn(0, 1000) } }
    suspend fun updateTunnelReconnectDelayMs(value: Long) { context.dataStore.edit { it[Keys.TUNNEL_RECONNECT_DELAY] = value.coerceIn(500, 60_000) } }
    suspend fun updateTunnelHeartbeatTimeoutMs(value: Long) { context.dataStore.edit { it[Keys.TUNNEL_HEARTBEAT_TIMEOUT] = value.coerceIn(5_000, 300_000) } }

    // ── Batch update (for app_config set) ──

    suspend fun applyPatch(patch: JsonObject, allowSecrets: Boolean = true): JsonObject {
        val changed = mutableListOf<String>()
        suspend fun applyBool(key: String, source: JsonObject?, prefKey: Preferences.Key<Boolean>) {
            val v = source?.get(key)
            if (v is kotlinx.serialization.json.JsonPrimitive && v.content.toBooleanStrictOrNull() != null) {
                context.dataStore.edit { it[prefKey] = v.content.toBoolean() }
                changed.add(key)
            }
        }
        suspend fun applyInt(key: String, source: JsonObject?, prefKey: Preferences.Key<Int>, min: Int = Int.MIN_VALUE, max: Int = Int.MAX_VALUE) {
            val v = source?.get(key)
            if (v is kotlinx.serialization.json.JsonPrimitive) {
                val n = v.content.toIntOrNull()
                if (n != null) {
                    context.dataStore.edit { it[prefKey] = n.coerceIn(min, max) }
                    changed.add(key)
                }
            }
        }
        suspend fun applyStr(key: String, source: JsonObject?, prefKey: Preferences.Key<String>) {
            val v = source?.get(key)
            if (v is kotlinx.serialization.json.JsonPrimitive) {
                context.dataStore.edit { it[prefKey] = v.content }
                changed.add(key)
            }
        }

        val service = (patch["service"] as? JsonObject) ?: patch
        applyInt("port", service, Keys.PORT, 1024, 65535)
        applyBool("authEnabled", service, Keys.AUTH_ENABLED)
        if (allowSecrets) applyStr("bearerToken", service, Keys.BEARER_TOKEN)

        val engine = (patch["engine"] as? JsonObject) ?: patch
        applyInt("defaultLimit", engine, Keys.DEFAULT_LIMIT, 10, 500)
        applyInt("stringLimit", engine, Keys.STRING_LIMIT, 10, 1000)
        applyInt("disasmLimit", engine, Keys.DISASM_LIMIT, 20, 5000)
        applyInt("disasmMaxBytes", engine, Keys.DISASM_MAX_BYTES, 256, 65536)
        applyInt("maxPatchBytes", engine, Keys.MAX_PATCH_BYTES, 1, 65536)
        applyInt("hexdumpMaxBytes", engine, Keys.HEXDUMP_MAX_BYTES, 16, 4096)
        applyInt("maxCompareRanges", engine, Keys.MAX_COMPARE_RANGES, 10, 5000)
        applyInt("defaultDisasmBytes", engine, Keys.DEFAULT_DISASM_BYTES, 16, 16384)
        applyBool("indexCacheEnabled", engine, Keys.INDEX_CACHE_ENABLED)
        applyBool("parseMetadataInList", engine, Keys.PARSE_METADATA_IN_LIST)
        applyBool("editStrictValidation", engine, Keys.EDIT_STRICT_VALIDATION)
        applyBool("editCheckDeep", engine, Keys.EDIT_CHECK_DEEP)
        applyBool("autoSnapshotBeforeEdit", engine, Keys.AUTO_SNAPSHOT_BEFORE_EDIT)
        applyBool("editAutoPersist", engine, Keys.EDIT_AUTO_PERSIST)
        applyInt("maxSnapshots", engine, Keys.MAX_SNAPSHOTS, 1, 100)
        applyInt("maxAudits", engine, Keys.MAX_AUDITS, 10, 1000)
        applyStr("outputConflictStrategy", engine, Keys.OUTPUT_CONFLICT_STRATEGY)
        applyBool("writePatchReport", engine, Keys.WRITE_PATCH_REPORT)
        applyBool("buildCopyToWorkDir", engine, Keys.BUILD_COPY_TO_WORK_DIR)
        applyInt("maxBuildOutputs", engine, Keys.MAX_BUILD_OUTPUTS, 10, 2000)
        applyInt("defaultBuildVariants", engine, Keys.DEFAULT_BUILD_VARIANTS, 1, 64)
        applyStr("nativeBackend", engine, Keys.NATIVE_BACKEND)
        applyBool("emulationEnabled", engine, Keys.EMULATION_ENABLED)
        applyBool("disasmPseudoFallback", engine, Keys.DISASM_PSEUDO_FALLBACK)
        applyInt("maxConcurrentTools", engine, Keys.MAX_CONCURRENT_TOOLS, 1, 16)
        applyInt("requestTimeoutMs", engine, Keys.REQUEST_TIMEOUT_MS, 5000, 300000)
        applyInt("toolResultMaxChars", engine, Keys.TOOL_RESULT_MAX_CHARS, 0, 1_000_000)
        applyInt("toolCallRateLimitPerMin", engine, Keys.TOOL_CALL_RATE_LIMIT_PER_MIN, 0, 60000)
        applyStr("disabledTools", engine, Keys.DISABLED_TOOLS)
        applyBool("leanTools", engine, Keys.LEAN_TOOLS)
        applyBool("collectToolStats", engine, Keys.COLLECT_TOOL_STATS)
        applyBool("toolStatsPersist", engine, Keys.TOOL_STATS_PERSIST)

        // Flat keys (top-level in patch)
        applyInt("port", patch, Keys.PORT, 1024, 65535)
        applyBool("authEnabled", patch, Keys.AUTH_ENABLED)
        if (allowSecrets) applyStr("bearerToken", patch, Keys.BEARER_TOKEN)
        applyInt("defaultLimit", patch, Keys.DEFAULT_LIMIT, 10, 500)
        applyInt("stringLimit", patch, Keys.STRING_LIMIT, 10, 1000)
        applyInt("disasmLimit", patch, Keys.DISASM_LIMIT, 20, 5000)
        applyInt("disasmMaxBytes", patch, Keys.DISASM_MAX_BYTES, 256, 65536)
        applyInt("maxPatchBytes", patch, Keys.MAX_PATCH_BYTES, 1, 65536)
        applyInt("hexdumpMaxBytes", patch, Keys.HEXDUMP_MAX_BYTES, 16, 4096)
        applyInt("maxConcurrentTools", patch, Keys.MAX_CONCURRENT_TOOLS, 1, 16)
        applyInt("requestTimeoutMs", patch, Keys.REQUEST_TIMEOUT_MS, 5000, 300000)
        applyInt("toolResultMaxChars", patch, Keys.TOOL_RESULT_MAX_CHARS, 0, 1_000_000)
        applyInt("toolCallRateLimitPerMin", patch, Keys.TOOL_CALL_RATE_LIMIT_PER_MIN, 0, 60000)
        applyStr("disabledTools", patch, Keys.DISABLED_TOOLS)
        applyStr("outputConflictStrategy", patch, Keys.OUTPUT_CONFLICT_STRATEGY)
        applyBool("writePatchReport", patch, Keys.WRITE_PATCH_REPORT)
        applyBool("leanTools", patch, Keys.LEAN_TOOLS)
        applyBool("collectToolStats", patch, Keys.COLLECT_TOOL_STATS)
        applyBool("toolStatsPersist", patch, Keys.TOOL_STATS_PERSIST)
        applyBool("emulationEnabled", patch, Keys.EMULATION_ENABLED)
        applyBool("editStrictValidation", patch, Keys.EDIT_STRICT_VALIDATION)
        applyBool("editCheckDeep", patch, Keys.EDIT_CHECK_DEEP)
        applyBool("autoSnapshotBeforeEdit", patch, Keys.AUTO_SNAPSHOT_BEFORE_EDIT)
        applyBool("editAutoPersist", patch, Keys.EDIT_AUTO_PERSIST)
        applyInt("maxSnapshots", patch, Keys.MAX_SNAPSHOTS, 1, 100)
        applyInt("maxAudits", patch, Keys.MAX_AUDITS, 10, 1000)

        return buildJsonObject {
            put("ok", true)
            put("changedCount", changed.distinct().size)
            put("changed", kotlinx.serialization.json.JsonArray(changed.distinct().map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }
    }

    fun snapshot(settings: AppSettings, maskSecrets: Boolean = true): JsonObject {
        fun mask(value: String): String {
            if (!maskSecrets || value.isBlank()) return value
            if (value.length <= 8) return "****"
            return value.take(4) + "…" + value.takeLast(4)
        }
        return buildJsonObject {
            put("service", buildJsonObject {
                put("port", settings.port)
                put("bearerToken", mask(settings.bearerToken))
                put("authEnabled", settings.authEnabled)
            })
            put("engine", buildJsonObject {
                put("defaultLimit", settings.defaultLimit)
                put("stringLimit", settings.stringLimit)
                put("disasmLimit", settings.disasmLimit)
                put("disasmMaxBytes", settings.disasmMaxBytes)
                put("maxPatchBytes", settings.maxPatchBytes)
                put("hexdumpMaxBytes", settings.hexdumpMaxBytes)
                put("maxCompareRanges", settings.maxCompareRanges)
                put("defaultDisasmBytes", settings.defaultDisasmBytes)
                put("indexCacheEnabled", settings.indexCacheEnabled)
                put("parseMetadataInList", settings.parseMetadataInList)
                put("editStrictValidation", settings.editStrictValidation)
                put("editCheckDeep", settings.editCheckDeep)
                put("autoSnapshotBeforeEdit", settings.autoSnapshotBeforeEdit)
                put("editAutoPersist", settings.editAutoPersist)
                put("maxSnapshots", settings.maxSnapshots)
                put("maxAudits", settings.maxAudits)
                put("outputConflictStrategy", settings.outputConflictStrategy)
                put("writePatchReport", settings.writePatchReport)
                put("buildCopyToWorkDir", settings.buildCopyToWorkDir)
                put("maxBuildOutputs", settings.maxBuildOutputs)
                put("defaultBuildVariants", settings.defaultBuildVariants)
                put("nativeBackend", settings.nativeBackend)
                put("emulationEnabled", settings.emulationEnabled)
                put("disasmPseudoFallback", settings.disasmPseudoFallback)
                put("maxConcurrentTools", settings.maxConcurrentTools)
                put("requestTimeoutMs", settings.requestTimeoutMs)
                put("toolResultMaxChars", settings.toolResultMaxChars)
                put("toolCallRateLimitPerMin", settings.toolCallRateLimitPerMin)
                put("disabledTools", settings.disabledTools)
                put("leanTools", settings.leanTools)
                put("collectToolStats", settings.collectToolStats)
                put("toolStatsPersist", settings.toolStatsPersist)
            })
            put("appearance", buildJsonObject {
                put("darkMode", settings.darkMode)
                put("accentColorIndex", settings.accentColorIndex)
            })
        }
    }

    fun schema(): JsonObject = buildJsonObject {
        put("service", buildJsonObject {
            put("port", "integer (1024-65535, default 8080)")
            put("bearerToken", "string (masked on get)")
            put("authEnabled", "boolean (default false, fail-closed)")
        })
        put("engine", buildJsonObject {
            put("defaultLimit", "integer (10-500, default 80)")
            put("stringLimit", "integer (10-1000, default 120)")
            put("disasmLimit", "integer (20-5000, default 240)")
            put("disasmMaxBytes", "integer (256-65536, default 4096)")
            put("maxPatchBytes", "integer (1-65536, default 4096)")
            put("hexdumpMaxBytes", "integer (16-4096, default 512)")
            put("maxCompareRanges", "integer (10-5000, default 500)")
            put("defaultDisasmBytes", "integer (16-16384, default 256)")
            put("indexCacheEnabled", "boolean (default true)")
            put("parseMetadataInList", "boolean (default true)")
            put("editStrictValidation", "boolean (default true)")
            put("editCheckDeep", "boolean (default true)")
            put("autoSnapshotBeforeEdit", "boolean (default false)")
            put("editAutoPersist", "boolean (default false)")
            put("maxSnapshots", "integer (1-100, default 20)")
            put("maxAudits", "integer (10-1000, default 100)")
            put("outputConflictStrategy", "string: rename | overwrite (default rename)")
            put("writePatchReport", "boolean (default true)")
            put("buildCopyToWorkDir", "boolean (default false)")
            put("maxBuildOutputs", "integer (10-2000, default 200)")
            put("defaultBuildVariants", "integer (1-64, default 8)")
            put("nativeBackend", "string: none | rizin (default none)")
            put("emulationEnabled", "boolean (default false)")
            put("disasmPseudoFallback", "boolean (default true)")
            put("maxConcurrentTools", "integer (1-16, default 1)")
            put("requestTimeoutMs", "integer (5000-300000, default 30000)")
            put("toolResultMaxChars", "integer (0-1000000, default 0 = no truncation)")
            put("toolCallRateLimitPerMin", "integer (0-60000, default 0 = disabled)")
            put("disabledTools", "string (comma-separated tool names)")
            put("leanTools", "boolean (default false)")
            put("collectToolStats", "boolean (default true)")
            put("toolStatsPersist", "boolean (default true)")
        })
        put("notes", "Use app_config action=get|set|schema|reset_token. Nested groups or flat keys both work. Secret fields are masked on get.")
    }
}