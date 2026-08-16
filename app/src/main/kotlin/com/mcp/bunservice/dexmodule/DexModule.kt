package com.mcp.bunservice.dexmodule

import com.mcp.bunservice.engine.ToolEngine

/**
 * DexModule — 提供所有 DEX/APK 增强工具的工厂函数。
 *
 * 集成方式：在 ToolRegistry.kt 的 engines 构建块中添加：
 *   putAll(com.mcp.bunservice.dexmodule.DexModule.allEngines())
 *
 * 不修改任何现有代码。
 */
object DexModule {

    fun allEngines(): Map<String, ToolEngine> = buildMap {
        // ── 反编译 ──
        put("jadx_decompile", JadxDecompileEngine())
        put("baksmali_decode", BaksmaliDecodeEngine())
        put("dex_dump", DexDumpEngine())

        // ── 构建/签名 ──
        put("smali_assemble", SmaliAssembleEngine())
        put("apk_sign", ApkSignEngine())
        put("apk_rebuild", ApkRebuildEngine())

        // ── 读取/检测 ──
        put("apk_decode", ApkDecodeEngine())
        put("apk_sign_info", ApkSignInfoEngine())
        put("apk_diff", ApkDiffEngine())
        put("apk_extract", ApkExtractEngine())

        // ── 搜索 ──
        put("dex_search", DexSearchEngine())
        put("string_scan", StringScanEngine())
    }

    fun toolNames(): List<String> = allEngines().keys.sorted()
}