package com.mcp.bunservice.ui.screens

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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mcp.bunservice.BunApp
import com.mcp.bunservice.core.log.LogPeriod
import com.mcp.bunservice.core.log.ToolCallLog
import com.mcp.bunservice.core.log.ToolCallLogger
import com.mcp.bunservice.ui.components.AppIcons
import com.mcp.bunservice.ui.theme.LocalSpacingConfig
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 重放结果状态
data class ReplayState(
    val loading: Boolean = false,
    val success: Boolean = false,
    val durationMs: Long = 0,
    val resultText: String = "",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen() {
    val spacing = LocalSpacingConfig.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var selectedPeriod by remember { mutableStateOf(LogPeriod.TODAY) }
    var logs by remember { mutableStateOf<List<ToolCallLog>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var expandedLog by remember { mutableStateOf<Int?>(null) }
    val replayStates = remember { mutableStateMapOf<Int, ReplayState>() }

    // Tunnel logs from ViewModel
    val viewModel: com.mcp.bunservice.ui.AppViewModel = viewModel(factory = com.mcp.bunservice.ui.AppViewModel.Factory)
    val serverStatus by viewModel.serverStatus.collectAsState()
    var tunnelLogExpanded by remember { mutableStateOf(false) }

    fun loadLogs() {
        loading = true
        scope.launch {
            logs = ToolCallLogger.readLogs(BunApp.instance, selectedPeriod)
            replayStates.clear()
            loading = false
        }
    }

    LaunchedEffect(selectedPeriod) { loadLogs() }

    fun replay(log: ToolCallLog, index: Int) {
        replayStates[index] = ReplayState(loading = true)
        scope.launch {
            try {
                val argsJson = if (log.fullArgs.isNotEmpty()) {
                    Json.decodeFromString(JsonObject.serializer(), log.fullArgs)
                } else null
                val startTime = System.currentTimeMillis()
                val result = BunApp.instance.toolRegistry.executeTool(log.toolName, argsJson)
                val duration = System.currentTimeMillis() - startTime
                replayStates[index] = ReplayState(
                    loading = false,
                    success = !result.isError,
                    durationMs = duration,
                    resultText = result.content.firstOrNull()?.text ?: "(空)",
                )
            } catch (e: Exception) {
                replayStates[index] = ReplayState(
                    loading = false,
                    success = false,
                    durationMs = 0,
                    resultText = "重放失败: ${e.message}",
                )
            }
        }
    }

    // 统计
    val totalCount = logs.size
    val successCount = logs.count { it.success }
    val errorCount = logs.count { !it.success }
    val avgDuration = if (logs.isNotEmpty()) logs.sumOf { it.durationMs } / logs.size else 0L

    val toolFrequency = logs.groupBy { it.toolName }
        .map { (name, calls) -> name to calls.size }
        .sortedByDescending { it.second }

    val maxFreq = toolFrequency.maxOfOrNull { it.second } ?: 0

    val dateFmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp),
    ) {
        Text(
            text = "日志",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 16.dp, bottom = 16.dp),
        )

        // 时间段选择器
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LogPeriod.entries.forEach { period ->
                FilterChip(
                    selected = selectedPeriod == period,
                    onClick = { selectedPeriod = period },
                    label = { Text(period.label) },
                    shape = RoundedCornerShape(spacing.cornerRadius.dp),
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // 统计概览卡片
        Text(
            text = "概览",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(spacing.cornerRadius.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    StatItem("总调用", "$totalCount", MaterialTheme.colorScheme.primary)
                    StatItem("成功", "$successCount", MaterialTheme.colorScheme.primary)
                    StatItem("失败", "$errorCount", if (errorCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    StatItem("均耗时", "${avgDuration}ms", MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // 工具调用频率
        if (toolFrequency.isNotEmpty()) {
            Text(
                text = "调用频率",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(spacing.cornerRadius.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    toolFrequency.forEach { (name, count) ->
                        val ratio = if (maxFreq > 0) count.toFloat() / maxFreq else 0f
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = name,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.width(100.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(16.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(ratio)
                                        .height(16.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(MaterialTheme.colorScheme.primary),
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "$count",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(36.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
        }

        // 日志列表标题 + 清除按钮
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "调用记录",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (logs.isNotEmpty()) {
                TextButton(onClick = { showClearDialog = true }) {
                    Icon(
                        AppIcons.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("清除", color = MaterialTheme.colorScheme.error)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (loading) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp))
            }
        } else if (logs.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(spacing.cornerRadius.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Text(
                    text = "暂无日志记录",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(32.dp),
                )
            }
        } else {
            logs.forEachIndexed { index, log ->
                LogEntryCard(
                    log = log,
                    timeText = dateFmt.format(Date(log.timestamp)),
                    isExpanded = expandedLog == index,
                    replayState = replayStates[index],
                    onToggle = {
                        expandedLog = if (expandedLog == index) null else index
                    },
                    onReplay = { replay(log, index) },
                )
                Spacer(Modifier.height(8.dp))
            }
        }

        Spacer(Modifier.height(20.dp))

        // ── 隧道日志 (独立区域，不与工具调用日志混合) ──
        Row(
            modifier = Modifier.fillMaxWidth().clickable { tunnelLogExpanded = !tunnelLogExpanded }.padding(start = 4.dp, bottom = 8.dp, top = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("隧道日志", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Icon(
                AppIcons.KeyboardArrowDown,
                contentDescription = if (tunnelLogExpanded) "收起" else "展开",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = if (tunnelLogExpanded) 180f else 0f },
            )
        }
        AnimatedVisibility(visible = tunnelLogExpanded, enter = expandVertically(), exit = shrinkVertically()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(spacing.cornerRadius.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    if (serverStatus.tunnelLogs.isEmpty()) {
                        Text(
                            text = "暂无隧道日志（启动隧道后此处显示连接日志）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        serverStatus.tunnelLogs.forEach { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }

    // 清除确认对话框
    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("清除所有日志") },
            text = { Text("确定要删除所有日志记录吗？此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        ToolCallLogger.clearAllLogs(BunApp.instance)
                        logs = emptyList()
                        replayStates.clear()
                    }
                    showClearDialog = false
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun StatItem(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = color,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LogEntryCard(
    log: ToolCallLog,
    timeText: String,
    isExpanded: Boolean,
    replayState: ReplayState?,
    onToggle: () -> Unit,
    onReplay: () -> Unit,
) {
    val spacing = LocalSpacingConfig.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(spacing.cornerRadius.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column {
            // 头部行
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggle() }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (log.success) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error
                        ),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = log.toolName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = timeText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "${log.durationMs}ms",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                )
            }

            // 展开详情
            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(),
                exit = shrinkVertically(),
            ) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                ) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        thickness = 0.5.dp,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )

                    // 原始参数
                    Text(
                        text = "参数",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = log.fullArgs.ifEmpty { log.argsSummary.ifEmpty { "(空)" } },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Spacer(Modifier.height(12.dp))

                    // 原始结果
                    Text(
                        text = "原始结果",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = log.resultSummary.ifEmpty { "(空)" },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = if (log.success) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.error,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Spacer(Modifier.height(16.dp))

                    // 重放按钮
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        OutlinedButton(
                            onClick = onReplay,
                            enabled = replayState?.loading != true,
                        ) {
                            if (replayState?.loading == true) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    AppIcons.Replay,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("重放")
                        }
                    }

                    // 重放结果
                    if (replayState != null && !replayState.loading) {
                        Spacer(Modifier.height(12.dp))
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(spacing.cornerRadius.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (replayState.success)
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)
                                else MaterialTheme.colorScheme.error.copy(alpha = 0.06f),
                            ),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "重放结果",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (replayState.success) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.error,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = "${replayState.durationMs}ms",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = replayState.resultText.ifEmpty { "(空)" },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (replayState.success) MaterialTheme.colorScheme.onSurface
                                            else MaterialTheme.colorScheme.error,
                                    maxLines = 10,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}