package com.mcp.bunservice.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mcp.bunservice.BunApp
import com.mcp.bunservice.core.config.AppSettings
import com.mcp.bunservice.core.config.SettingsManager
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.NetworkUtil
import com.mcp.bunservice.core.service.McpService
import com.mcp.bunservice.core.tunnel.TunnelState
import com.mcp.bunservice.core.tunnel.TunnelStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

import kotlinx.serialization.json.jsonPrimitive

data class ServerStatus(
    val running: Boolean = false,
    val url: String = "",
    val lanUrl: String = "",
    val error: String? = null,
    val tunnelState: TunnelState = TunnelState.Idle,
    val tunnelUrl: String = "",
    val tunnelStats: TunnelStats = TunnelStats(),
    val tunnelLogs: List<String> = emptyList(),
    val probeResult: String? = null,
    val probeInProgress: Boolean = false,
    val startedAt: Long = 0L,
    val toolCount: Int = 0,
)

/** 工具信息（UI 层数据类，从 McpTool 转换而来） */
data class ToolInfo(
    val name: String,
    val description: String,
    val params: List<ToolParam>,
    val category: ToolCategory,
)

data class ToolParam(
    val name: String,
    val type: String,
    val required: Boolean,
    val description: String,
)

/** 工具分类枚举 */
enum class ToolCategory(val label: String) {
    WORKSPACE("工作区"),
    ANALYZE("ELF 分析"),
    SEARCH("搜索"),
    READ("读取"),
    EDIT("编辑"),
    SESSION("会话"),
    BUILD("构建"),
    EMULATE("模拟"),
    DIFF("差异对比"),
    NETWORK("网络 & 设备"),
    FILE("文件操作"),
    SYSTEM("系统 & 导航"),
    DECOMPILE("反编译"),
    INSPECT("检测"),
    OTHER("其他"),
}

/** 已知工具名称 → 分类映射（用于自动归类，未知工具归入 OTHER） */
val toolCategoryMap: Map<String, ToolCategory> = mapOf(
    // 工作区
    "so_open" to ToolCategory.WORKSPACE,
    "so_close" to ToolCategory.WORKSPACE,
    "apk_analyze" to ToolCategory.WORKSPACE,
    "file_info" to ToolCategory.WORKSPACE,
    "mt_apk_open" to ToolCategory.WORKSPACE,
    "mt_apk_close" to ToolCategory.WORKSPACE,
    "mt_apk_list_available_apks" to ToolCategory.WORKSPACE,
    "mt_apk_list" to ToolCategory.WORKSPACE,
    // ELF 分析
    "analyze_elf" to ToolCategory.ANALYZE,
    "read_stats" to ToolCategory.ANALYZE,
    "analysis_report" to ToolCategory.ANALYZE,
    "analyze_functions" to ToolCategory.ANALYZE,
    "analyze_cfg" to ToolCategory.ANALYZE,
    "analyze_crypto" to ToolCategory.ANALYZE,
    "analyze_xrefs" to ToolCategory.ANALYZE,
    "analyze_esil" to ToolCategory.ANALYZE,
    "rizin_api" to ToolCategory.ANALYZE,
    "lief_api" to ToolCategory.ANALYZE,
    "xanso_api" to ToolCategory.ANALYZE,
    "mt_apk_xref_dex" to ToolCategory.ANALYZE,
    // 搜索
    "search_bytes" to ToolCategory.SEARCH,
    "search_strings" to ToolCategory.SEARCH,
    "mt_apk_search" to ToolCategory.SEARCH,
    // 读取
    "read_disasm" to ToolCategory.READ,
    "read_hexdump" to ToolCategory.READ,
    "read_lines" to ToolCategory.READ,
    "mt_apk_read_text" to ToolCategory.READ,
    "mt_apk_read_zip_bytes" to ToolCategory.READ,
    "mt_apk_read_resource" to ToolCategory.READ,
    "mt_apk_outline_class" to ToolCategory.READ,
    // 编辑
    "edit_hex" to ToolCategory.EDIT,
    "edit_asm" to ToolCategory.EDIT,
    "edit_symbol" to ToolCategory.EDIT,
    "edit_fix_sections" to ToolCategory.EDIT,
    "replace_lines" to ToolCategory.EDIT,
    "replace_text" to ToolCategory.EDIT,
    "revert_to_backup" to ToolCategory.EDIT,
    "batch_write" to ToolCategory.EDIT,
    // 会话
    "session_open" to ToolCategory.SESSION,
    "session_history" to ToolCategory.SESSION,
    "session_audit" to ToolCategory.SESSION,
    // 构建
    "build_so" to ToolCategory.BUILD,
    // 模拟
    "emulate_call" to ToolCategory.EMULATE,
    "emulate_dump" to ToolCategory.EMULATE,
    "unidbg_session" to ToolCategory.EMULATE,
    "unidbg_memory" to ToolCategory.EMULATE,
    "unidbg_debug" to ToolCategory.EMULATE,
    "unidbg_batch" to ToolCategory.EMULATE,
    "unidbg_api" to ToolCategory.EMULATE,
    // 差异对比
    "diff_so" to ToolCategory.DIFF,
    // 网络 & 设备
    "echo" to ToolCategory.NETWORK,
    "device_info" to ToolCategory.NETWORK,
    "http_fetch" to ToolCategory.NETWORK,
    "system_control" to ToolCategory.NETWORK,
    "app_config" to ToolCategory.NETWORK,
    "meta_info" to ToolCategory.NETWORK,
    // 文件操作
    "delete" to ToolCategory.FILE,
    // 系统 & 导航
    "cd" to ToolCategory.SYSTEM,
    "ls" to ToolCategory.SYSTEM,
    "tree" to ToolCategory.SYSTEM,
    "readme" to ToolCategory.SYSTEM,
    // 反编译
    "jadx_decompile" to ToolCategory.DECOMPILE,
    "baksmali_decode" to ToolCategory.DECOMPILE,
    "dex_dump" to ToolCategory.DECOMPILE,
    // 构建/签名
    "smali_assemble" to ToolCategory.BUILD,
    "apk_sign" to ToolCategory.BUILD,
    "apk_rebuild" to ToolCategory.BUILD,
    // 读取
    "apk_decode" to ToolCategory.READ,
    // 搜索
    "dex_search" to ToolCategory.SEARCH,
    "string_scan" to ToolCategory.SEARCH,
    // 检测
    "apk_sign_info" to ToolCategory.INSPECT,
    // 差异
    "apk_diff" to ToolCategory.DIFF,
    // 工作区
    "apk_extract" to ToolCategory.WORKSPACE,
)

/** 从 McpTool 的 inputSchema JSON Schema 解析参数列表 */
fun McpTool.parseParams(): List<ToolParam> {
    val properties = inputSchema["properties"]
        ?.let { it as? JsonObject }
        ?: JsonObject(emptyMap())
    val required = inputSchema["required"]?.jsonArray
        ?.map { it.jsonPrimitive.content } ?: emptyList()

    return properties.entries.mapNotNull { (name, prop) ->
        val obj = prop as? JsonObject ?: return@mapNotNull null
        ToolParam(
            name = name,
            type = obj["type"]?.jsonPrimitive?.content ?: "string",
            required = name in required,
            description = obj["description"]?.jsonPrimitive?.content ?: "",
        )
    }
}

/** 将 McpTool 转换为 UI 层 ToolInfo */
fun McpTool.toToolInfo(): ToolInfo = ToolInfo(
    name = this.name,
    description = this.description,
    params = this.parseParams(),
    category = toolCategoryMap[this.name] ?: ToolCategory.OTHER,
)

class AppViewModel(
    private val settingsManager: SettingsManager,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsManager.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val _serverStatus = MutableStateFlow(ServerStatus())
    val serverStatus: StateFlow<ServerStatus> = _serverStatus.asStateFlow()

    /** 工具列表（响应式，自动从 ToolRegistry 同步） */
    private val _tools = MutableStateFlow<List<ToolInfo>>(emptyList())
    val tools: StateFlow<List<ToolInfo>> = _tools.asStateFlow()

    init {
        // ── 监听工具列表变化 ──
        viewModelScope.launch {
            BunApp.instance.toolRegistry.toolsState.collect { mcpTools ->
                _tools.value = mcpTools.map { it.toToolInfo() }
            }
        }

        // ── 监听隧道状态、统计、日志，同步到 UI ──
        viewModelScope.launch {
            while (true) {
                val tm = McpService.tunnelManager
                if (tm != null) {
                    // 收集 state
                    launch {
                        tm.state.collect { state ->
                            _serverStatus.value = _serverStatus.value.copy(tunnelState = state)
                        }
                    }
                    // 收集 stats
                    launch {
                        tm.stats.collect { stats ->
                            _serverStatus.value = _serverStatus.value.copy(tunnelStats = stats)
                        }
                    }
                    // 收集 logs
                    launch {
                        tm.logs.collect { logs ->
                            _serverStatus.value = _serverStatus.value.copy(tunnelLogs = logs)
                        }
                    }
                    break
                }
                kotlinx.coroutines.delay(200)
            }
        }

        // ── 监听 tunnelEnabled 变化，动态启停隧道 ──
        viewModelScope.launch {
            settings.map { it.tunnelEnabled }.distinctUntilChanged().collect { enabled ->
                val current = _serverStatus.value
                if (!current.running) return@collect

                val tm = McpService.tunnelManager
                if (enabled && (tm == null || !tm.isRunning)) {
                    // 开启隧道
                    val s = settings.value
                    McpService.start(BunApp.instance, s)
                } else if (!enabled && tm != null && tm.isRunning) {
                    // 关闭隧道
                    tm.stop()
                    _serverStatus.value = _serverStatus.value.copy(tunnelState = TunnelState.Idle)
                }
            }
        }
    }

    fun toggleServer() {
        val current = _serverStatus.value
        if (current.running) {
            stopServer()
        } else {
            startServer()
        }
    }

    fun startServer() {
        val s = settings.value
        val context = BunApp.instance
        try {
            McpService.start(context, s)
            val ip = NetworkUtil.getLocalIpAddress()
            _serverStatus.value = _serverStatus.value.copy(
                running = true,
                url = "http://127.0.0.1:${s.port}/mcp",
                lanUrl = if (ip != "0.0.0.0") "http://$ip:${s.port}/mcp" else "",
                error = null,
                startedAt = System.currentTimeMillis(),
                toolCount = context.toolRegistry.tools.size,
            )
            viewModelScope.launch {
                settingsManager.updateServerRunning(true)
            }
        } catch (e: Exception) {
            _serverStatus.value = _serverStatus.value.copy(
                running = false,
                error = "端口 ${s.port} 启动失败：${e.message}",
            )
        }
    }

    fun stopServer() {
        val context = BunApp.instance
        McpService.stop(context)
        _serverStatus.value = ServerStatus(running = false)
        viewModelScope.launch {
            settingsManager.updateServerRunning(false)
        }
    }

    fun updateDarkMode(value: Boolean) {
        viewModelScope.launch { settingsManager.updateDarkMode(value) }
    }

    fun updateAccentColor(value: Int) {
        viewModelScope.launch { settingsManager.updateAccentColor(value) }
    }

    fun updatePort(value: Int) {
        viewModelScope.launch { settingsManager.updatePort(value) }
    }

    fun updateBearerToken(value: String) {
        viewModelScope.launch { settingsManager.updateBearerToken(value) }
    }

    // ── Tunnel settings ──

    fun updateTunnelEnabled(value: Boolean) {
        viewModelScope.launch { settingsManager.updateTunnelEnabled(value) }
    }

    fun updateTunnelServerHost(value: String) {
        viewModelScope.launch { settingsManager.updateTunnelServerHost(value) }
    }

    fun updateTunnelServerPort(value: Int) {
        viewModelScope.launch { settingsManager.updateTunnelServerPort(value) }
    }

    fun updateTunnelRequestedRemotePort(value: Int) {
        viewModelScope.launch { settingsManager.updateTunnelRequestedRemotePort(value) }
    }

    fun updateTunnelSecret(value: String) {
        viewModelScope.launch { settingsManager.updateTunnelSecret(value) }
    }

    fun updateTunnelUseTls(value: Boolean) {
        viewModelScope.launch { settingsManager.updateTunnelUseTls(value) }
    }

    fun updateTunnelAutoReconnect(value: Boolean) {
        viewModelScope.launch { settingsManager.updateTunnelAutoReconnect(value) }
    }

    fun updateTunnelMaxReconnectAttempts(value: Int) {
        viewModelScope.launch { settingsManager.updateTunnelMaxReconnectAttempts(value) }
    }

    // ── Tunnel probe ──

    fun probeTunnel() {
        val tm = McpService.tunnelManager
        val state = tm?.state?.value
        val url = (state as? TunnelState.Connected)?.mcpUrl
        if (url.isNullOrEmpty()) {
            _serverStatus.value = _serverStatus.value.copy(probeResult = "隧道未连接，无法探测")
            return
        }
        _serverStatus.value = _serverStatus.value.copy(probeInProgress = true, probeResult = null)
        com.mcp.bunservice.core.PublicReachability.probeAsync(url) { result ->
            _serverStatus.value = _serverStatus.value.copy(probeInProgress = false, probeResult = result)
        }
    }

    // ── Tunnel retry ──

    fun retryTunnel() {
        val tm = McpService.tunnelManager
        if (tm != null && !tm.isRunning) {
            val s = settings.value
            McpService.start(BunApp.instance, s)
        }
    }

    companion object {
        val Factory = ViewModelFactory()
    }

    class ViewModelFactory : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val settingsManager = BunApp.instance.settingsManager
            return AppViewModel(settingsManager) as T
        }
    }
}
