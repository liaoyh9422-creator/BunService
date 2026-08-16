package com.mcp.bunservice.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mcp.bunservice.ui.AppViewModel
import com.mcp.bunservice.ui.components.AppIcons
import com.mcp.bunservice.ui.components.ColorDot
import com.mcp.bunservice.ui.theme.AccentColor
import com.mcp.bunservice.ui.theme.LocalSpacingConfig

// ===== 权限状态检查工具函数 =====

private fun hasStoragePermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}

private fun hasBatteryOptimization(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

private fun hasNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (granted) AppIcons.CheckCircle else AppIcons.Warning,
                contentDescription = null,
                tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(22.dp),
            )
            Column {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (granted) "已授权" else "未授权，点击授予",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (granted) MaterialTheme.colorScheme.onSurfaceVariant
                           else MaterialTheme.colorScheme.error,
                )
            }
        }
        if (!granted) {
            TextButton(onClick = onClick) {
                Text("授权")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: AppViewModel) {
    val settings by viewModel.settings.collectAsState()
    val spacing = LocalSpacingConfig.current
    val scrollState = rememberScrollState()
    val context = LocalContext.current

    // 端口编辑状态
    var portText by remember(settings.port) { mutableStateOf(settings.port.toString()) }
    var portError by remember { mutableStateOf(false) }
    var showPortDialog by remember { mutableStateOf(false) }

    // Token 编辑状态
    var tokenText by remember(settings.bearerToken) { mutableStateOf(settings.bearerToken) }
    var showTokenDialog by remember { mutableStateOf(false) }
    var tokenVisible by remember { mutableStateOf(false) }

    // Tunnel config dialog states
    var showTunnelHostDialog by remember { mutableStateOf(false) }
    var tunnelHostText by remember { mutableStateOf("") }
    var showTunnelPortDialog by remember { mutableStateOf(false) }
    var tunnelPortText by remember { mutableStateOf("") }
    var showTunnelRemotePortDialog by remember { mutableStateOf(false) }
    var tunnelRemotePortText by remember { mutableStateOf("") }
    var showTunnelSecretDialog by remember { mutableStateOf(false) }
    var tunnelSecretText by remember { mutableStateOf("") }
    var tunnelSecretVisible by remember { mutableStateOf(false) }
    var showTunnelMaxReconnectDialog by remember { mutableStateOf(false) }
    var tunnelMaxReconnectText by remember { mutableStateOf("") }

    // 权限状态（返回页面时刷新）
    var refreshTrigger by remember { mutableIntStateOf(0) }
    val storageGranted = remember(refreshTrigger) { hasStoragePermission(context) }
    val batteryGranted = remember(refreshTrigger) { hasBatteryOptimization(context) }
    val notifGranted = remember(refreshTrigger) { hasNotificationPermission(context) }

    // 监听页面 resumed 刷新权限状态
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                refreshTrigger++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(scrollState)
            .padding(bottom = 24.dp),
    ) {
        Text(
            text = "设置",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
        )

        // ===== 外观 =====
        Text(
            text = "外观",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, bottom = 8.dp, top = 16.dp),
        )
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            shape = RoundedCornerShape(spacing.cornerRadius.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("深色模式", style = MaterialTheme.typography.bodyLarge)
                Switch(
                    checked = settings.darkMode,
                    onCheckedChange = { viewModel.updateDarkMode(it) },
                )
            }
        }

        // ===== 主题色 =====
        Text(
            text = "主题色",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, bottom = 8.dp, top = 20.dp),
        )
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            shape = RoundedCornerShape(spacing.cornerRadius.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AccentColor.entries.forEachIndexed { index, color ->
                    ColorDot(
                        color = if (settings.darkMode) color.dark else color.light,
                        selected = settings.accentColorIndex == index,
                        onClick = { viewModel.updateAccentColor(index) },
                    )
                }
            }
        }

        // ===== 服务端 =====
        Text(
            text = "服务端",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, bottom = 8.dp, top = 20.dp),
        )
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            shape = RoundedCornerShape(spacing.cornerRadius.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column {
                // 端口（可编辑）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .clip(RoundedCornerShape(spacing.cornerRadius.dp)),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("端口", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "点击修改",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = {
                        portText = settings.port.toString()
                        portError = false
                        showPortDialog = true
                    }) {
                        Text(
                            "${settings.port}",
                            style = MaterialTheme.typography.bodyLarge,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
                HorizontalDivider(
                    modifier = Modifier.padding(start = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                // 认证令牌（可编辑）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("认证令牌", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (settings.bearerToken.isEmpty()) "未设置（无认证）" else "已配置",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = {
                        tokenText = settings.bearerToken
                        tokenVisible = false
                        showTokenDialog = true
                    }) {
                        Text("编辑")
                    }
                }
            }
        }

        // ===== 内网穿透 (Bore 隧道) =====
        Text(
            text = "内网穿透 (Bore 隧道)",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, bottom = 8.dp, top = 20.dp),
        )
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            shape = RoundedCornerShape(spacing.cornerRadius.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column {
                // 中继服务器地址
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("中继服务器地址", style = MaterialTheme.typography.bodyLarge)
                        Text("如 bore.pub", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { showTunnelHostDialog = true; tunnelHostText = settings.tunnelServerHost }) {
                        Text(settings.tunnelServerHost, fontFamily = FontFamily.Monospace)
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                // 中继服务器端口
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("中继服务器端口", style = MaterialTheme.typography.bodyLarge)
                        Text("默认 7835", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { showTunnelPortDialog = true; tunnelPortText = settings.tunnelServerPort.toString() }) {
                        Text("${settings.tunnelServerPort}", fontFamily = FontFamily.Monospace)
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                // 请求公网端口
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("请求公网端口", style = MaterialTheme.typography.bodyLarge)
                        Text("0 = 随机分配", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { showTunnelRemotePortDialog = true; tunnelRemotePortText = settings.tunnelRequestedRemotePort.toString() }) {
                        Text(if (settings.tunnelRequestedRemotePort == 0) "随机" else "${settings.tunnelRequestedRemotePort}", fontFamily = FontFamily.Monospace)
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                // 认证密钥
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("认证密钥", style = MaterialTheme.typography.bodyLarge)
                        Text(if (settings.tunnelSecret.isEmpty()) "未设置" else "已配置", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { showTunnelSecretDialog = true; tunnelSecretText = settings.tunnelSecret; tunnelSecretVisible = false }) {
                        Text("编辑")
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                // TLS 加密
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("TLS 加密", style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = settings.tunnelUseTls, onCheckedChange = { viewModel.updateTunnelUseTls(it) })
                }
                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                // 自动重连
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("自动重连", style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = settings.tunnelAutoReconnect, onCheckedChange = { viewModel.updateTunnelAutoReconnect(it) })
                }
                if (settings.tunnelAutoReconnect) {
                    HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("最大重连次数", style = MaterialTheme.typography.bodyLarge)
                        TextButton(onClick = { showTunnelMaxReconnectDialog = true; tunnelMaxReconnectText = settings.tunnelMaxReconnectAttempts.toString() }) {
                            Text("${settings.tunnelMaxReconnectAttempts}", fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                // 重连延迟
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("重连延迟", style = MaterialTheme.typography.bodyLarge)
                    Text("${settings.tunnelReconnectDelayMs}ms", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace)
                }
                HorizontalDivider(modifier = Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                // 心跳超时
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("心跳超时", style = MaterialTheme.typography.bodyLarge)
                    Text("${settings.tunnelHeartbeatTimeoutMs / 1000}s", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace)
                }
            }
        }

        // ===== 权限管理 =====
        Text(
            text = "权限管理",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, bottom = 8.dp, top = 20.dp),
        )
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            shape = RoundedCornerShape(spacing.cornerRadius.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column {
                PermissionRow(
                    title = "存储 / 所有文件访问",
                    granted = storageGranted,
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            try {
                                context.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                    addCategory(Intent.CATEGORY_DEFAULT)
                                })
                            } catch (e: Exception) {
                                context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                            }
                        } else {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            })
                        }
                    },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                PermissionRow(
                    title = "电池优化忽略",
                    granted = batteryGranted,
                    onClick = {
                        try {
                            context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            })
                        } catch (e: Exception) {
                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                PermissionRow(
                    title = "通知权限",
                    granted = notifGranted,
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            })
                        }
                    },
                )
            }
        }

        // ===== 关于 =====
        Text(
            text = "关于",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, bottom = 8.dp, top = 20.dp),
        )
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            shape = RoundedCornerShape(spacing.cornerRadius.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("版本", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "1.0.0",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(start = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("协议", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "MCP JSON-RPC 2.0",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(start = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("工具数量", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "39 个",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(start = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("运行时", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Ktor CIO",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(start = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("日志持久化", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "JSONL 按天存储",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    // ===== 端口编辑对话框 =====
    if (showPortDialog) {
        AlertDialog(
            onDismissRequest = { showPortDialog = false },
            title = { Text("修改端口") },
            text = {
                Column {
                    Text(
                        "输入端口号 (1024-65535)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = portText,
                        onValueChange = {
                            portText = it.filter { c -> c.isDigit() }
                            portError = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        isError = portError,
                        supportingText = if (portError) {
                            { Text("请输入有效端口 (1024-65535)") }
                        } else null,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                        ),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val port = portText.toIntOrNull()
                    if (port != null && port in 1024..65535) {
                        viewModel.updatePort(port)
                        showPortDialog = false
                    } else {
                        portError = true
                    }
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showPortDialog = false }) { Text("取消") }
            },
        )
    }

    // ===== Token 编辑对话框 =====
    if (showTokenDialog) {
        AlertDialog(
            onDismissRequest = { showTokenDialog = false },
            title = { Text("认证令牌") },
            text = {
                Column {
                    Text(
                        "设置 Bearer Token 用于 API 认证。留空则不启用认证。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = tokenText,
                        onValueChange = { tokenText = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text("输入令牌或留空") },
                        trailingIcon = {
                            IconButton(onClick = { tokenVisible = !tokenVisible }, modifier = Modifier.size(32.dp)) {
                                Text(
                                    if (tokenVisible) "隐藏" else "显示",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        },
                        visualTransformation = if (tokenVisible) VisualTransformation.None
                        else PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.updateBearerToken(tokenText.trim())
                    showTokenDialog = false
                }) { Text("保存") }
            },
            dismissButton = {
                Row {
                    if (settings.bearerToken.isNotEmpty()) {
                        TextButton(onClick = {
                            viewModel.updateBearerToken("")
                            showTokenDialog = false
                        }) { Text("清除", color = MaterialTheme.colorScheme.error) }
                    }
                    TextButton(onClick = { showTokenDialog = false }) { Text("取消") }
                }
            },
        )
    }

    // ===== Tunnel config dialogs =====

    if (showTunnelHostDialog) {
        AlertDialog(
            onDismissRequest = { showTunnelHostDialog = false },
            title = { Text("中继服务器地址") },
            text = { OutlinedTextField(value = tunnelHostText, onValueChange = { tunnelHostText = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("bore.pub") }) },
            confirmButton = { TextButton(onClick = { viewModel.updateTunnelServerHost(tunnelHostText.trim()); showTunnelHostDialog = false }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { showTunnelHostDialog = false }) { Text("取消") } },
        )
    }
    if (showTunnelPortDialog) {
        AlertDialog(
            onDismissRequest = { showTunnelPortDialog = false },
            title = { Text("中继服务器端口") },
            text = { OutlinedTextField(value = tunnelPortText, onValueChange = { tunnelPortText = it.filter { c -> c.isDigit() } }, modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = { TextButton(onClick = { tunnelPortText.toIntOrNull()?.let { viewModel.updateTunnelServerPort(it) }; showTunnelPortDialog = false }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { showTunnelPortDialog = false }) { Text("取消") } },
        )
    }
    if (showTunnelRemotePortDialog) {
        AlertDialog(
            onDismissRequest = { showTunnelRemotePortDialog = false },
            title = { Text("请求公网端口") },
            text = { Text("0 = 随机分配", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.height(8.dp)); OutlinedTextField(value = tunnelRemotePortText, onValueChange = { tunnelRemotePortText = it.filter { c -> c.isDigit() } }, modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = { TextButton(onClick = { viewModel.updateTunnelRequestedRemotePort(tunnelRemotePortText.toIntOrNull() ?: 0); showTunnelRemotePortDialog = false }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { showTunnelRemotePortDialog = false }) { Text("取消") } },
        )
    }
    if (showTunnelSecretDialog) {
        AlertDialog(
            onDismissRequest = { showTunnelSecretDialog = false },
            title = { Text("认证密钥") },
            text = { OutlinedTextField(value = tunnelSecretText, onValueChange = { tunnelSecretText = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("输入密钥或留空") }, trailingIcon = { IconButton(onClick = { tunnelSecretVisible = !tunnelSecretVisible }, modifier = Modifier.size(32.dp)) { Text(if (tunnelSecretVisible) "隐藏" else "显示", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) } }, visualTransformation = if (tunnelSecretVisible) VisualTransformation.None else PasswordVisualTransformation()) },
            confirmButton = { TextButton(onClick = { viewModel.updateTunnelSecret(tunnelSecretText.trim()); showTunnelSecretDialog = false }) { Text("保存") } },
            dismissButton = { Row { if (settings.tunnelSecret.isNotEmpty()) { TextButton(onClick = { viewModel.updateTunnelSecret(""); showTunnelSecretDialog = false }) { Text("清除", color = MaterialTheme.colorScheme.error) } }; TextButton(onClick = { showTunnelSecretDialog = false }) { Text("取消") } } },
        )
    }
    if (showTunnelMaxReconnectDialog) {
        AlertDialog(
            onDismissRequest = { showTunnelMaxReconnectDialog = false },
            title = { Text("最大重连次数") },
            text = { OutlinedTextField(value = tunnelMaxReconnectText, onValueChange = { tunnelMaxReconnectText = it.filter { c -> c.isDigit() } }, modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = { TextButton(onClick = { tunnelMaxReconnectText.toIntOrNull()?.let { viewModel.updateTunnelMaxReconnectAttempts(it) }; showTunnelMaxReconnectDialog = false }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { showTunnelMaxReconnectDialog = false }) { Text("取消") } },
        )
    }
}