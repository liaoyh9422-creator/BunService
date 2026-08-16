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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mcp.bunservice.ui.AppViewModel
import com.mcp.bunservice.ui.ToolCategory
import com.mcp.bunservice.ui.ToolInfo
import com.mcp.bunservice.ui.ToolParam
import com.mcp.bunservice.ui.components.AppIcons
import com.mcp.bunservice.ui.theme.LocalSpacingConfig

// ===== 图标映射 =====

fun toolIcon(toolName: String): ImageVector = when (toolName) {
    "so_open", "so_close", "apk_analyze", "file_info",
    "mt_apk_open", "mt_apk_close", "mt_apk_list_available_apks", "mt_apk_list" -> AppIcons.Folder
    "analyze_elf", "read_stats", "analysis_report", "analyze_functions", "analyze_cfg", "analyze_crypto", "analyze_xrefs", "analyze_esil",
    "rizin_api", "lief_api", "xanso_api", "mt_apk_xref_dex" -> AppIcons.Assessment
    "search_bytes", "search_strings", "mt_apk_search" -> AppIcons.Search
    "read_disasm", "read_hexdump", "mt_apk_read_text", "mt_apk_read_zip_bytes", "mt_apk_read_resource", "mt_apk_outline_class" -> AppIcons.Build
    "edit_hex", "edit_asm", "edit_symbol", "edit_fix_sections", "replace_lines", "replace_text", "revert_to_backup", "batch_write" -> AppIcons.Build
    "session_open", "session_history", "session_audit" -> AppIcons.Folder
    "build_so" -> AppIcons.Build
    "emulate_call", "emulate_dump", "unidbg_session", "unidbg_memory", "unidbg_debug", "unidbg_batch", "unidbg_api" -> AppIcons.Smartphone
    "diff_so" -> AppIcons.Assessment
    "echo", "http_fetch", "device_info", "system_control", "app_config", "meta_info" -> AppIcons.Wifi
    "read_lines" -> AppIcons.Build
    "delete", "cd", "ls", "tree", "readme" -> AppIcons.Folder
    "jadx_decompile", "baksmali_decode", "dex_dump" -> AppIcons.Terminal
    "smali_assemble", "apk_sign", "apk_rebuild" -> AppIcons.Build
    "apk_decode", "apk_extract" -> AppIcons.Folder
    "dex_search", "string_scan" -> AppIcons.Search
    "apk_sign_info", "apk_diff" -> AppIcons.Assessment
    else -> AppIcons.Build
}

// ===== UI =====

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(viewModel: AppViewModel) {
    val tools by viewModel.tools.collectAsState()
    val spacing = LocalSpacingConfig.current
    val scrollState = rememberScrollState()
    var searchQuery by remember { mutableStateOf("") }
    var expandedTool by remember { mutableStateOf<String?>(null) }

    val filteredTools = tools.filter { tool ->
        searchQuery.isEmpty() ||
        tool.name.contains(searchQuery, ignoreCase = true) ||
        tool.description.contains(searchQuery, ignoreCase = true)
    }

    val groupedTools = filteredTools.groupBy { it.category }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp),
    ) {
        Text(
            text = "工具",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
        )
        Text(
            text = "共 ${tools.size} 个工具可用",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 12.dp),
        )

        // 搜索框
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("搜索工具...") },
            leadingIcon = { Icon(AppIcons.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
            shape = RoundedCornerShape(spacing.cornerRadius.dp),
            singleLine = true,
        )

        Spacer(Modifier.height(16.dp))

        if (filteredTools.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "未找到匹配的工具",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            groupedTools.forEach { (category, tools) ->
                Text(
                    text = category.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, bottom = 8.dp, top = 8.dp),
                )
                tools.forEach { tool ->
                    ToolCard(
                        tool = tool,
                        isExpanded = expandedTool == tool.name,
                        onToggle = {
                            expandedTool = if (expandedTool == tool.name) null else tool.name
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(spacing.cornerRadius.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)
            ),
        ) {
            Text(
                text = "工具在服务启动时注册，通过 /mcp 接口以 MCP 协议暴露。客户端可调用 tools/list 获取列表，tools/call 执行工具。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
                lineHeight = 22.sp,
            )
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ToolCard(
    tool: ToolInfo,
    isExpanded: Boolean,
    onToggle: () -> Unit,
) {
    val spacing = LocalSpacingConfig.current
    val icon = toolIcon(tool.name)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(spacing.cornerRadius.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column {
            // 卡片头部（可点击展开/收起）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggle() }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(spacing.cornerRadius.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tool.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(
                        text = tool.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (isExpanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = AppIcons.KeyboardArrowDown,
                    contentDescription = if (isExpanded) "收起" else "展开",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                )
            }

            // 展开的参数详情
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
                    Text(
                        text = "参数",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    tool.params.forEach { param ->
                        ParamRow(param)
                    }
                    if (tool.params.isEmpty()) {
                        Text(
                            text = "无参数",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ParamRow(param: ToolParam) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Text(
            text = param.name,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(120.dp),
        )
        if (param.type != "-") {
            Text(
                text = param.type,
                style = MaterialTheme.typography.bodySmall,
                color = if (param.required) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(60.dp),
            )
        } else {
            Spacer(Modifier.width(60.dp))
        }
        Text(
            text = param.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
