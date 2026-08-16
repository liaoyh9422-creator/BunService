package com.mcp.bunservice.core

import android.util.Log
import com.mcp.bunservice.core.await
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * PublicReachability — 公网可达性探测。
 *
 * 对齐 SOMCP PublicReachability.kt，适配 Bore 隧道场景。
 *
 * 向指定 URL 发送一个 MCP initialize JSON-RPC POST 请求，
 * 检查是否收到 HTTP 响应，用于验证 Bore 隧道公网端点是否真的可达。
 */
object PublicReachability {
    private const val TAG = "PublicReachability"

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    /**
     * 同步探测（在 IO 线程调用）。
     *
     * @param url 公网 MCP 端点 URL (如 http://bore.pub:12345/mcp)
     * @return 探测结果文本
     */
    fun probeSync(url: String): String {
        val body = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"bore-probe","version":"1.0"}}}"""
            .toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url(url)
            .post(body)
            .header("Accept", "application/json, text/event-stream")
            .build()
        return runCatching {
            client.newCall(req).execute().use { response ->
                val status = if (response.isSuccessful) "可达" else "HTTP ${response.code}: ${response.message}"
                Log.i(TAG, "Probe $url -> $status")
                status
            }
        }.getOrElse {
            Log.w(TAG, "Probe $url failed: ${it.message}")
            "探测失败: ${it.message}"
        }
    }

    /**
     * 异步探测（协程 suspend）。
     *
     * @param url 公网 MCP 端点 URL
     * @return 探测结果 JSON 字符串
     */
    suspend fun probe(url: String): String {
        val body = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"bore-probe","version":"1.0"}}}"""
            .toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url(url)
            .post(body)
            .header("Accept", "application/json, text/event-stream")
            .build()
        return runCatching {
            val response = client.newCall(req).await()
            response.use {
                val result = if (it.isSuccessful) {
                    """{"reachable":true,"httpCode":${it.code},"message":"公网端点可达"}"""
                } else {
                    """{"reachable":false,"httpCode":${it.code},"message":"HTTP ${it.code}: ${it.message}"}"""
                }
                Log.i(TAG, "Probe $url -> $result")
                result
            }
        }.getOrElse { e ->
            val result = """{"reachable":false,"message":"探测失败: ${e.message?.replace("\"", "\\\"")}"}"""
            Log.w(TAG, "Probe $url failed: ${e.message}")
            result
        }
    }

    /**
     * 异步探测（回调，用于非协程上下文）。
     *
     * @param url 公网 MCP 端点 URL
     * @param callback 结果回调（在 IO 线程）
     */
    fun probeAsync(url: String, callback: (String) -> Unit) {
        Thread {
            val result = probeSync(url)
            callback(result)
        }.start()
    }
}