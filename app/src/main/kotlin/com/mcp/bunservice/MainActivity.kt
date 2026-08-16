package com.mcp.bunservice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mcp.bunservice.ui.AppViewModel
import com.mcp.bunservice.ui.components.AppIcons
import com.mcp.bunservice.ui.screens.LogScreen
import com.mcp.bunservice.ui.screens.ServerScreen
import com.mcp.bunservice.ui.screens.SettingsScreen
import com.mcp.bunservice.ui.screens.ToolsScreen
import com.mcp.bunservice.ui.theme.AccentColor
import com.mcp.bunservice.ui.theme.BunServiceTheme
import com.mcp.bunservice.ui.theme.SpacingConfig

enum class Tab(val icon: ImageVector, val label: String) {
    SERVER(AppIcons.PlayArrow, "服务"),
    TOOLS(AppIcons.Build, "工具"),
    LOGS(AppIcons.Assessment, "日志"),
    SETTINGS(AppIcons.Settings, "设置"),
}

class MainActivity : ComponentActivity() {

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val storagePermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    private val manageStorageLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { }

    private val batteryOptimizationLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        requestAllPermissions()

        setContent {
            val viewModel: AppViewModel = viewModel(factory = AppViewModel.Factory)
            val settings by viewModel.settings.collectAsState()

            val accentColor = AccentColor.entries.getOrElse(settings.accentColorIndex) { AccentColor.BLUE }
            val spacing = SpacingConfig()

            BunServiceTheme(
                darkTheme = settings.darkMode,
                accentColor = accentColor,
                spacing = spacing,
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    MainScreen(viewModel)
                }
            }
        }
    }

    private fun requestAllPermissions() {
        // 通知权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        // 存储读写权限 (Android 9 及以下 / legacy)
        val storagePerms = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            storagePerms.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED
            ) {
                storagePerms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
        if (storagePerms.isNotEmpty()) {
            storagePermissions.launch(storagePerms.toTypedArray())
        }

        // 所有文件访问权限 (Android 11+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                try {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:$packageName")
                        addCategory(Intent.CATEGORY_DEFAULT)
                    }
                    manageStorageLauncher.launch(intent)
                } catch (e: Exception) {
                    // 某些设备不支持直接跳转，退回通用设置页
                    manageStorageLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            }
        }

        // 电池优化忽略
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                batteryOptimizationLauncher.launch(intent)
            } catch (e: Exception) {
                // 部分设备不支持直接请求，跳电池优化设置列表
                batteryOptimizationLauncher.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }
}

@Composable
fun MainScreen(viewModel: AppViewModel) {
    var selectedTab by remember { mutableStateOf(Tab.SERVER) }

    Scaffold(
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                        ),
                    )
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background),
        ) {
            when (selectedTab) {
                Tab.SERVER -> ServerScreen(viewModel)
                Tab.TOOLS -> ToolsScreen(viewModel)
                Tab.LOGS -> LogScreen()
                Tab.SETTINGS -> SettingsScreen(viewModel)
            }
        }
    }
}