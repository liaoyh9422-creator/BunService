package com.mcp.bunservice.apkmcp

import com.mcp.bunservice.engine.ToolEngine

/**
 * ApkMcpModule — 提供所有 APK MCP 工具的工厂函数。
 *
 * 集成方式：在 ToolRegistry.kt 的 engines 构建块中添加：
 *   putAll(ApkMcpModule.allEngines())
 *
 * 不修改任何现有代码。
 */
object ApkMcpModule {

    /**
     * 返回所有 APK MCP 工具的 Map<toolName, ToolEngine>。
     */
    fun allEngines(): Map<String, ToolEngine> = buildMap {
        // ── 工作区管理 ──
        put("mt_apk_open", ApkOpenEngine())
        put("mt_apk_close", ApkCloseEngine())
        put("mt_apk_list_available_apks", ApkListAvailableEngine())

        // ── 内容列出 ──
        put("mt_apk_list", ApkListEngine())

        // ── 内容读取 ──
        put("mt_apk_read_text", ApkReadTextEngine())
        put("mt_apk_read_zip_bytes", ApkReadZipBytesEngine())
        put("mt_apk_read_resource", ApkReadResourceEngine())

        // ── 类结构 ──
        put("mt_apk_outline_class", ApkOutlineClassEngine())

        // ── 搜索 ──
        put("mt_apk_search", ApkSearchEngine())

        // ── 交叉引用 ──
        put("mt_apk_xref_dex", ApkXrefDexEngine())
    }

    fun toolNames(): List<String> = allEngines().keys.sorted()
}