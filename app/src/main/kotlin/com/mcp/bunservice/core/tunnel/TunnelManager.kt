package com.mcp.bunservice.core.tunnel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 隧道管理器 — 对标 ServerManager 的设计模式。
 *
 * 职责:
 * 1. 管理 BoreClient 的启动/停止
 * 2. 暴露隧道状态为 StateFlow 供 UI 观察
 * 3. 将 BoreClient 事件转化为状态变更
 */
class TunnelManager(
    private val scope: CoroutineScope,
) {
    private var boreClient: BoreClient? = null
    private var eventCollectorJob: kotlinx.coroutines.Job? = null

    private val _state = MutableStateFlow<TunnelState>(TunnelState.Idle)
    val state: StateFlow<TunnelState> = _state.asStateFlow()

    private val _stats = MutableStateFlow(TunnelStats())
    val stats: StateFlow<TunnelStats> = _stats.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    val isRunning: Boolean get() = boreClient?.isRunning == true

    fun start(config: TunnelConfig) {
        if (boreClient?.isRunning == true) return

        // 取消旧的事件收集
        eventCollectorJob?.cancel()

        boreClient = BoreClient(config).also { client ->
            // 事件收集协程
            eventCollectorJob = scope.launch {
                client.events.collectLatest { event ->
                    when (event) {
                        is BoreClient.Event.Connected -> {
                            _state.value = TunnelState.Connected(
                                publicUrl = event.publicUrl,
                                mcpUrl = event.mcpUrl,
                                assignedPort = event.port,
                            )
                        }
                        is BoreClient.Event.Log -> {
                            _logs.value = (_logs.value + "[${event.level}] ${event.message}").takeLast(200)
                        }
                        is BoreClient.Event.Error -> {
                            _state.value = TunnelState.Error(event.message)
                            _logs.value = (_logs.value + "[ERROR] ${event.message}").takeLast(200)
                        }
                        is BoreClient.Event.Disconnected -> {
                            if (_state.value !is TunnelState.Idle) {
                                _state.value = TunnelState.Disconnected
                            }
                        }
                        is BoreClient.Event.Reconnecting -> {
                            _state.value = TunnelState.Reconnecting(
                                event.attempt, "连接断开", event.delayMs
                            )
                            _logs.value = (_logs.value + "[WARN] 第 ${event.attempt} 次重连, ${event.delayMs / 1000}s 后重试").takeLast(200)
                        }
                        is BoreClient.Event.StatsUpdated -> {
                            _stats.value = event.stats
                        }
                    }
                }
            }
        }

        _state.value = TunnelState.Connecting()
        boreClient?.start(scope)
    }

    fun stop() {
        boreClient?.stop()
        boreClient = null
        eventCollectorJob?.cancel()
        eventCollectorJob = null
        _state.value = TunnelState.Idle
    }
}
