package com.mcp.bunservice.engine

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.os.Environment
import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DeviceInfoEngine(private val context: Context) : ToolEngine {

    override val tool = McpTool(
        name = "device_info",
        description = "Get current device information including battery, storage, and system version.",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {})
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val batteryLevel = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val isCharging = bm.isCharging

        val stat = StatFs(Environment.getDataDirectory().path)
        val availableBytes = stat.availableBytes
        val totalBytes = stat.totalBytes

        val info = buildString {
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Battery: $batteryLevel% ${if (isCharging) "(charging)" else ""}")
            appendLine("Storage: ${availableBytes / 1_073_741_824}GB / ${totalBytes / 1_073_741_824}GB")
            appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
        }

        return McpToolResult(
            content = listOf(McpContent(type = "text", text = info.trim()))
        )
    }
}