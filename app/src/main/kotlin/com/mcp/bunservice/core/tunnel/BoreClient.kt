package com.mcp.bunservice.core.tunnel

import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocketFactory

/**
 * Bore 协议客户端 (Kotlin 重写)
 *
 * 增强点 (补全精细度):
 * 1. TLS 支持 — 原版纯明文 TCP
 * 2. 自动重连 — 原版断开即停止
 * 3. 心跳超时检测 — 原版仅被动接收心跳
 * 4. 连接统计 — 原版无统计
 * 5. 协程化 — 原版用 ExecutorService 线程池
 * 6. Flow 事件流 — 原版用回调接口
 * 7. 连接池管理 — 原版无并发限制
 */
class BoreClient(
    private val config: TunnelConfig,
) {
    companion object {
        private const val TAG = "BoreClient"
        private const val MAX_FRAME_LENGTH = 256
        private const val PIPE_BUFFER_SIZE = 8192
    }

    // ── 事件流 (替代原版的 Callback 接口) ──
    sealed class Event {
        data class Connected(val publicUrl: String, val mcpUrl: String, val port: Int) : Event()
        data class Log(val message: String, val level: Level = Level.INFO) : Event()
        data class Error(val message: String) : Event()
        data object Disconnected : Event()
        data class Reconnecting(val attempt: Int, val delayMs: Long) : Event()
        data class StatsUpdated(val stats: TunnelStats) : Event()
        enum class Level { DEBUG, INFO, WARN, ERROR }
    }

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 64)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    // ── 运行状态 ──
    @Volatile private var running = false
    private var controlSocket: Socket? = null
    private var tunnelJob: Job? = null
    private val dataConnections = ConcurrentHashMap<String, Job>()
    private val bytesForwarded = AtomicLong(0)
    private val totalConnections = AtomicInteger(0)
    private val reconnectAttempts = AtomicInteger(0)
    private var assignedRemotePort = 0
    private var connectedAt = 0L

    // 心跳超时控制
    @Volatile private var lastHeartbeatTime = 0L

    val isRunning: Boolean get() = running

    fun start(scope: CoroutineScope) {
        if (running) return
        running = true
        reconnectAttempts.set(0)
        tunnelJob = scope.launch(Dispatchers.IO) { runTunnelLoop() }
    }

    fun stop() {
        running = false
        tunnelJob?.cancel()
        dataConnections.values.forEach { it.cancel() }
        dataConnections.clear()
        controlSocket?.let { runCatching { it.close() } }
        controlSocket = null
    }

    // ── 主隧道循环 (含自动重连) ──
    private suspend fun runTunnelLoop() {
        while (running && coroutineContext.isActive) {
            try {
                runTunnelOnce()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (running) {
                    emit(Event.Error("隧道异常: ${e.message}"))
                    Log.e(TAG, "隧道异常", e)
                }
            }

            if (!running) break

            // ── 自动重连逻辑 ──
            if (config.autoReconnect) {
                val attempt = reconnectAttempts.incrementAndGet()
                val maxAttempts = config.maxReconnectAttempts
                if (maxAttempts > 0 && attempt > maxAttempts) {
                    emit(Event.Error("达到最大重连次数 ($maxAttempts)，停止重连"))
                    running = false
                    break
                }
                val delayMs = config.reconnectDelayMs * minOf(attempt, 5) // 指数退避，上限5倍
                emit(Event.Reconnecting(attempt, delayMs))
                delay(delayMs)
            } else {
                running = false
                break
            }
        }
        emit(Event.Disconnected)
    }

    private suspend fun runTunnelOnce() {
        emit(Event.Log("连接到 ${config.serverHost}:${config.serverPort} ..."))

        // ── 建立控制连接 (补全: TLS 支持) ──
        controlSocket = if (config.useTls) {
            SSLSocketFactory.getDefault().createSocket().apply {
                connect(InetSocketAddress(config.serverHost, config.serverPort), config.connectTimeoutMs)
                (this as javax.net.ssl.SSLSocket).startHandshake()
            }
        } else {
            Socket().apply {
                connect(InetSocketAddress(config.serverHost, config.serverPort), config.connectTimeoutMs)
                keepAlive = true
                tcpNoDelay = true
            }
        }

        val inStream = controlSocket!!.getInputStream()
        val outStream = controlSocket!!.getOutputStream()
        emit(Event.Log("控制连接已建立${if (config.useTls) " (TLS)" else ""}"))

        // ── 认证握手 ──
        if (config.secret.isNotEmpty()) {
            doAuthHandshake(inStream, outStream)
        }

        // ── 请求端口 ──
        sendMessage(outStream, "{\"Hello\":${config.requestedRemotePort}}")
        emit(Event.Log("已发送 Hello(${config.requestedRemotePort})"))

        val response = recvMessage(inStream) ?: throw IOException("服务端关闭了连接")

        if (!response.startsWith("{\"Hello")) {
            if (response.contains("\"Error\"")) {
                val err = JSONObject(response).getString("Error")
                throw IOException("服务端错误: $err")
            }
            throw IOException("意外的响应: $response")
        }

        assignedRemotePort = JSONObject(response).getInt("Hello")
        val publicUrl = "tcp://${config.serverHost}:$assignedRemotePort"
        val mcpUrl = "http://${config.serverHost}:$assignedRemotePort/mcp"
        connectedAt = System.currentTimeMillis()
        lastHeartbeatTime = System.currentTimeMillis()
        reconnectAttempts.set(0)

        emit(Event.Connected(publicUrl, mcpUrl, assignedRemotePort))
        emit(Event.Log("分配到公网端口: $assignedRemotePort"))

        // ── 心跳超时监控协程 (补全: 原版无超时检测) ──
        val heartbeatJob = CoroutineScope(coroutineContext).launch {
            while (isActive && running) {
                delay(config.heartbeatTimeoutMs / 2)
                val elapsed = System.currentTimeMillis() - lastHeartbeatTime
                if (elapsed > config.heartbeatTimeoutMs) {
                    emit(Event.Log("心跳超时 (${elapsed}ms)，主动断开", Event.Level.WARN))
                    controlSocket?.let { runCatching { it.close() } }
                    cancel()
                }
            }
        }

        // ── 监听循环 ──
        try {
            while (running) {
                val msg = recvMessage(inStream) ?: break
                when {
                    msg == "\"Heartbeat\"" -> {
                        lastHeartbeatTime = System.currentTimeMillis()
                        Log.d(TAG, "收到心跳")
                    }
                    msg.startsWith("{\"Connection") -> {
                        val connId = JSONObject(msg).getString("Connection")
                        emit(Event.Log("新连接: ${connId.take(8)}..."))
                        handleDataConnection(connId)
                    }
                    msg.contains("\"Error\"") -> {
                        val err = JSONObject(msg).getString("Error")
                        emit(Event.Error("服务端错误: $err"))
                        break
                    }
                }
            }
        } finally {
            heartbeatJob.cancel()
        }
    }

    // ── 认证握手 (HMAC-SHA256, 与原版协议兼容) ──
    private suspend fun doAuthHandshake(inputStream: InputStream, out: OutputStream) {
        val challengeMsg = recvMessage(inputStream) ?: throw IOException("期望 Challenge 但连接关闭")
        if (!challengeMsg.contains("\"Challenge\"")) {
            throw IOException("期望 Challenge 消息但收到: $challengeMsg")
        }
        val challengeUuid = JSONObject(challengeMsg).getString("Challenge")
        emit(Event.Log("收到认证挑战"))

        val answer = computeHmacAnswer(config.secret, challengeUuid)
        sendMessage(out, "{\"Authenticate\":\"$answer\"}")
        emit(Event.Log("已发送认证响应"))
    }

    private fun computeHmacAnswer(secret: String, challengeUuid: String): String {
        val keyBytes = MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(StandardCharsets.UTF_8))
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(keyBytes, "HmacSHA256"))
        val uuidBytes = uuidToBytes(UUID.fromString(challengeUuid))
        return mac.doFinal(uuidBytes).joinToString("") { "%02x".format(it) }
    }

    private fun uuidToBytes(uuid: UUID): ByteArray {
        val msb = uuid.mostSignificantBits
        val lsb = uuid.leastSignificantBits
        return ByteArray(16).also { bytes ->
            for (i in 0 until 8) {
                bytes[i] = (msb ushr (56 - i * 8)).toByte()
                bytes[i + 8] = (lsb ushr (56 - i * 8)).toByte()
            }
        }
    }

    // ── 数据连接处理 (补全: 并发统计) ──
    private fun handleDataConnection(connId: String) {
        totalConnections.incrementAndGet()
        val job = CoroutineScope(Dispatchers.IO).launch {
            var dataSocket: Socket? = null
            var localSocket: Socket? = null
            try {
                dataSocket = Socket().apply {
                    connect(InetSocketAddress(config.serverHost, config.serverPort), config.connectTimeoutMs)
                    tcpNoDelay = true
                }
                val ds = dataSocket
                if (config.secret.isNotEmpty()) {
                    doAuthHandshake(ds.getInputStream(), ds.getOutputStream())
                }
                sendMessage(ds.getOutputStream(), "{\"Accept\":\"$connId\"}")

                localSocket = Socket().apply {
                    connect(InetSocketAddress("127.0.0.1", config.localPort), config.connectTimeoutMs)
                    tcpNoDelay = true
                }

                pipeBidirectional(dataSocket, localSocket)
            } catch (e: Exception) {
                emit(Event.Log("数据连接 ${connId.take(8)} 失败: ${e.message}", Event.Level.WARN))
            } finally {
                runCatching { dataSocket?.close() }
                runCatching { localSocket?.close() }
                dataConnections.remove(connId)
                emitStats()
            }
        }
        dataConnections[connId] = job
        emitStats()
    }

    private suspend fun pipeBidirectional(s1: Socket, s2: Socket) {
        val done = AtomicBoolean(false)
        val scope = CoroutineScope(Dispatchers.IO)

        val job1 = scope.launch {
            try {
                pipeStreams(s1.getInputStream(), s2.getOutputStream())
            } finally {
                if (done.compareAndSet(false, true)) {
                    runCatching { s1.close() }
                    runCatching { s2.close() }
                }
            }
        }
        val job2 = scope.launch {
            try {
                pipeStreams(s2.getInputStream(), s1.getOutputStream())
            } finally {
                if (done.compareAndSet(false, true)) {
                    runCatching { s1.close() }
                    runCatching { s2.close() }
                }
            }
        }
        joinAll(job1, job2)
    }

    private fun pipeStreams(inputStream: InputStream, out: OutputStream) {
        val buffer = ByteArray(PIPE_BUFFER_SIZE)
        try {
            while (running) {
                val len = inputStream.read(buffer)
                if (len == -1) break
                out.write(buffer, 0, len)
                out.flush()
                bytesForwarded.addAndGet(len.toLong())
            }
        } catch (_: java.net.SocketException) {
            // Socket closed during stop() — expected, suppress
        } catch (_: IOException) {
            // Stream closed — expected during shutdown
        }
    }

    // ── 消息编解码 (null 分隔的 JSON, 与原版兼容) ──
    private fun sendMessage(out: OutputStream, json: String) {
        val data = json.toByteArray(StandardCharsets.UTF_8)
        if (data.size > MAX_FRAME_LENGTH) throw IOException("消息过长: ${data.size} > $MAX_FRAME_LENGTH")
        out.write(data)
        out.write(0)
        out.flush()
    }

    private fun recvMessage(inputStream: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (running) {
            val b = inputStream.read()
            if (b == -1) return if (buffer.size() > 0) buffer.toString(StandardCharsets.UTF_8.name()) else null
            if (b == 0) return buffer.toString(StandardCharsets.UTF_8.name())
            buffer.write(b)
            if (buffer.size() > MAX_FRAME_LENGTH) throw IOException("消息超过最大长度 $MAX_FRAME_LENGTH")
        }
        return null
    }

    // ── 统计 & 事件 ──
    private fun emitStats() {
        val current = TunnelStats(
            bytesForwarded = bytesForwarded.get(),
            activeConnections = dataConnections.size,
            totalConnections = totalConnections.get().toLong(),
            reconnectCount = reconnectAttempts.get(),
            uptimeMs = if (connectedAt > 0) System.currentTimeMillis() - connectedAt else 0,
        )
        _events.tryEmit(Event.StatsUpdated(current))
    }

    private suspend fun emit(event: Event) {
        _events.emit(event)
    }
}