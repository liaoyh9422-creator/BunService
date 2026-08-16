package com.mcp.bunservice.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mcp.bunservice.ui.AppViewModel
import com.mcp.bunservice.ui.components.AppIcons
import com.mcp.bunservice.ui.theme.LocalSpacingConfig
import com.mcp.bunservice.core.tunnel.TunnelState
import com.mcp.bunservice.core.server.NetworkUtil

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerScreen(viewModel: AppViewModel) {
    val settings by viewModel.settings.collectAsState()
    val serverStatus by viewModel.serverStatus.collectAsState()
    val spacing = LocalSpacingConfig.current
    val scrollState = rememberScrollState()
    val context = LocalContext.current

    var configExpanded by remember { mutableStateOf(false) }
    var tunnelExpanded by remember { mutableStateOf(false) }
    var helpExpanded by remember { mutableStateOf(false) }

    var portConflict by remember { mutableStateOf(false) }
    LaunchedEffect(settings.port, serverStatus.running) {
        portConflict = if (serverStatus.running) false
                        else !NetworkUtil.isPortAvailable(settings.port)
    }

    fun secured(url: String): String {
        return if (settings.authEnabled && settings.bearerToken.isNotEmpty()) "$url?token=${settings.bearerToken}" else url
    }

    // Tick every second to refresh uptime
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(serverStatus.running) {
        while (serverStatus.running) {
            tick++
            kotlinx.coroutines.delay(1000)
        }
    }

    val uptimeStr = remember(tick, serverStatus.startedAt, serverStatus.running) {
        if (serverStatus.running && serverStatus.startedAt > 0) {
            val sec = (System.currentTimeMillis() - serverStatus.startedAt) / 1000
            when {
                sec < 60 -> "${sec}s"
                sec < 3600 -> "${sec / 60}m ${sec % 60}s"
                else -> "${sec / 3600}h ${(sec % 3600) / 60}m"
            }
        } else ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp),
    ) {
        Text("服务", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp, bottom = 16.dp))

        // Error
        AnimatedVisibility(visible = serverStatus.error != null, enter = expandVertically(), exit = shrinkVertically()) {
            Card(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp), shape = RoundedCornerShape(spacing.cornerRadius.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f))) {
                Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(AppIcons.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(serverStatus.error ?: "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
                }
            }
        }

        // Status card
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(spacing.cornerRadius.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(50)).background(if (serverStatus.running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant))
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(if (serverStatus.running) "运行中" else "已停止", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (serverStatus.running) {
                        Text(secured(serverStatus.url), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (serverStatus.lanUrl.isNotEmpty()) {
                            Text(secured(serverStatus.lanUrl), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Row(modifier = Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (settings.authEnabled) {
                                AssistChip(onClick = {}, label = { Text("认证", style = MaterialTheme.typography.labelSmall) }, leadingIcon = { Icon(AppIcons.CheckCircle, contentDescription = null, modifier = Modifier.size(14.dp)) })
                            }
                            if (uptimeStr.isNotEmpty()) Text("运行 $uptimeStr", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${serverStatus.toolCount} 工具", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (serverStatus.running) {
                    Column {
                        IconButton(onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("MCP URL", secured(serverStatus.url)))
                            Toast.makeText(context, "已复制本机地址", Toast.LENGTH_SHORT).show()
                        }, modifier = Modifier.size(36.dp)) { Icon(AppIcons.ContentCopy, contentDescription = "复制本机地址", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) }
                        if (serverStatus.lanUrl.isNotEmpty()) {
                            IconButton(onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("MCP LAN URL", secured(serverStatus.lanUrl)))
                                Toast.makeText(context, "已复制局域网地址", Toast.LENGTH_SHORT).show()
                            }, modifier = Modifier.size(36.dp)) { Icon(AppIcons.Wifi, contentDescription = "复制局域网地址", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // Start/Stop button
        Button(onClick = { viewModel.toggleServer() }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(spacing.cornerRadius.dp), colors = ButtonDefaults.buttonColors(containerColor = if (serverStatus.running) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)) {
            Icon(if (serverStatus.running) AppIcons.Stop else AppIcons.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (serverStatus.running) "停止服务" else "启动服务", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }

        if (portConflict && !serverStatus.running) {
            Spacer(Modifier.height(8.dp))
            Text("⚠ 端口 ${settings.port} 可能被占用", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(24.dp))

        // Config & Test (collapsible)
        CollapsibleHeader("配置 & 测试", configExpanded) { configExpanded = !configExpanded }
        AnimatedVisibility(visible = configExpanded, enter = expandVertically(), exit = shrinkVertically()) {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(spacing.cornerRadius.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column {
                    ConfigRow("端口", "${settings.port}")
                    ConfigDivider()
                    ConfigRow("认证", if (settings.authEnabled) "已启用" else "未启用")
                    ConfigDivider()
                    ConfigRow("认证令牌", if (settings.bearerToken.isEmpty()) "未设置" else "••••••••")
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("curl 示例", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (serverStatus.running) {
                                val localBase = serverStatus.url.removeSuffix("/mcp")
                                val lanBase = serverStatus.lanUrl.removeSuffix("/mcp")
                                val lanPart = if (serverStatus.lanUrl.isNotEmpty()) "\n\n# 局域网访问（其他设备）\ncurl $lanBase/health" else ""
                                "# 本机访问\ncurl $localBase/health\n\n# 列出工具\ncurl -X POST $localBase/mcp \\\n  -H 'Content-Type: application/json' \\\n  -d '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}'$lanPart"
                            } else "启动服务后显示 curl 示例命令",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, fontFamily = FontFamily.Monospace, lineHeight = 20.sp,
                        )
                        if (serverStatus.running) {
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = {
                                val localBase = serverStatus.url.removeSuffix("/mcp")
                                val lanBase = serverStatus.lanUrl.removeSuffix("/mcp")
                                val lanPart = if (serverStatus.lanUrl.isNotEmpty()) "\n\n# 局域网访问（其他设备）\ncurl $lanBase/health" else ""
                                val cmd = "# 本机访问\ncurl $localBase/health\n\n# 列出工具\ncurl -X POST $localBase/mcp \\\n  -H 'Content-Type: application/json' \\\n  -d '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}'$lanPart"
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("curl", cmd))
                                Toast.makeText(context, "已复制 curl 命令", Toast.LENGTH_SHORT).show()
                            }) {
                                Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("复制命令")
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        // Bore Tunnel (collapsible)
        CollapsibleHeader("内网穿透 (Bore 隧道)", tunnelExpanded) { tunnelExpanded = !tunnelExpanded }
        AnimatedVisibility(visible = tunnelExpanded, enter = expandVertically(), exit = shrinkVertically()) {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(spacing.cornerRadius.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    // Switch
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("启用隧道", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Switch(checked = settings.tunnelEnabled, onCheckedChange = { viewModel.updateTunnelEnabled(it) })
                    }

                    if (settings.tunnelEnabled) {
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(Modifier.height(8.dp))

                        // Status only — config details moved to Settings tab
                        if (serverStatus.running || serverStatus.tunnelState !is TunnelState.Idle) {
                            when (val ts = serverStatus.tunnelState) {
                                is TunnelState.Idle -> Text("隧道未启动", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                                is TunnelState.Connecting -> Text("连接中... (第 ${ts.attempt} 次)", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodyMedium)
                                is TunnelState.Connected -> {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("隧道运行中", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                        Spacer(Modifier.weight(1f))
                                        IconButton(onClick = {
                                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            clipboard.setPrimaryClip(ClipData.newPlainText("Tunnel URL", secured(ts.mcpUrl)))
                                            Toast.makeText(context, "已复制公网地址", Toast.LENGTH_SHORT).show()
                                        }, modifier = Modifier.size(36.dp)) { Icon(AppIcons.ContentCopy, contentDescription = "复制", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) }
                                    }
                                    Text(ts.mcpUrl, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.height(4.dp))
                                    val stats = serverStatus.tunnelStats
                                    val upSec = stats.uptimeMs / 1000
                                    val upStr = if (upSec < 60) "${upSec}s" else "${upSec / 60}m ${upSec % 60}s"
                                    Text("已转发 ${formatBytes(stats.bytesForwarded)} · ${stats.activeConnections} 活跃 · ${stats.totalConnections} 总连接 · 运行 $upStr", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                                    // Probe
                                    Spacer(Modifier.height(8.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        OutlinedButton(onClick = { viewModel.probeTunnel() }, enabled = !serverStatus.probeInProgress) {
                                            if (serverStatus.probeInProgress) { CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp) }
                                            else { Icon(AppIcons.Search, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                            Spacer(Modifier.width(6.dp))
                                            Text("探测可达性")
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        serverStatus.probeResult?.let { result ->
                                            Text(result, style = MaterialTheme.typography.labelSmall, color = if (result.contains("可达")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                                is TunnelState.Reconnecting -> Text("重连中 (第 ${ts.attempt} 次, ${ts.nextRetryInMs / 1000}s 后重试)", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodyMedium)
                                is TunnelState.Error -> {
                                    Text("错误: ${ts.message}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                                    Spacer(Modifier.height(4.dp))
                                    OutlinedButton(onClick = { viewModel.retryTunnel() }) { Text("重试") }
                                }
                                is TunnelState.Disconnected -> {
                                    Text("隧道已断开", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                                    Spacer(Modifier.height(4.dp))
                                    OutlinedButton(onClick = { viewModel.retryTunnel() }) { Text("重试") }
                                }
                            }
                        } else {
                            Text("隧道已启用，启动服务后自动连接", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }

                        Spacer(Modifier.height(8.dp))
                        Text(
                            "隧道配置请在「设置」中修改",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        // Help (collapsible)
        CollapsibleHeader("使用说明", helpExpanded) { helpExpanded = !helpExpanded }
        AnimatedVisibility(visible = helpExpanded, enter = expandVertically(), exit = shrinkVertically()) {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(spacing.cornerRadius.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "1. 点击「启动服务」开启 MCP 服务器\n" +
                        "2. 本机访问：http://127.0.0.1:端口/mcp\n" +
                        "3. 局域网访问：http://设备IP:端口/mcp\n" +
                        "4. 支持 JSON-RPC 2.0 协议\n" +
                        "5. 支持工具调用（tools/list, tools/call）\n" +
                        "6. 支持 SSE 推送（/sse）\n" +
                        "7. 如需认证，在请求头添加 Bearer Token\n" +
                        "8. 复制的 URL 自动包含 token 参数（认证启用时）\n" +
                        "9. 启用隧道后可通过公网地址远程访问\n" +
                        "10. 点击「探测可达性」验证隧道公网端点是否可达",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, lineHeight = 24.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun CollapsibleHeader(title: String, expanded: Boolean, onToggle: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().clickable { onToggle() }.padding(start = 4.dp, bottom = 8.dp, top = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Icon(AppIcons.KeyboardArrowDown, contentDescription = if (expanded) "收起" else "展开", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = if (expanded) 180f else 0f })
    }
}

@Composable
private fun ConfigRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ConfigDivider() {
    HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    if (bytes < 1024 * 1024) return "${bytes / 1024} KB"
    return String.format("%.1f MB", bytes / (1024.0 * 1024.0))
}