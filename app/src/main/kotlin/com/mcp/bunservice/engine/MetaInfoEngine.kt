package com.mcp.bunservice.engine

import com.mcp.bunservice.core.BatchExecutor
import com.mcp.bunservice.core.ToolStats
import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.edit.EditSessionManager
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * meta_info — 元信息工具。
 *
 * 对齐 SOMCP ToolCatalog.metaInfo：
 *  action: help | tools | describe | stats | batch | continue | health | count | workflows | suggest | errors | report | capabilities
 */
class MetaInfoEngine(
    private val toolRegistry: com.mcp.bunservice.tools.ToolRegistry,
    private val dispatch: com.mcp.bunservice.unidbg.UnidbgDispatch? = null,
) : ToolEngine {

    override val tool = McpTool(
        name = "meta_info",
        description = "元信息（help/tools/describe/stats/batch/continue/health/count/workflows/suggest/errors/report/capabilities）",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("description", "help (默认) | tools | describe | stats | batch | continue | health | count | workflows | suggest | errors | report | capabilities")
                    put("enum", JsonArray(listOf(
                        JsonPrimitive("help"), JsonPrimitive("tools"), JsonPrimitive("describe"),
                        JsonPrimitive("stats"), JsonPrimitive("batch"), JsonPrimitive("continue"),
                        JsonPrimitive("health"), JsonPrimitive("count"), JsonPrimitive("workflows"),
                        JsonPrimitive("suggest"), JsonPrimitive("errors"), JsonPrimitive("report"),
                        JsonPrimitive("capabilities"),
                    )))
                })
                put("category", buildJsonObject { put("type", "string"); put("description", "Category filter (tools)") })
                put("query", buildJsonObject { put("type", "string"); put("description", "Search query (tools)") })
                put("tools", buildJsonObject { put("type", "array"); put("description", "Array of tool names (describe)") })
                put("steps", buildJsonObject { put("type", "array"); put("description", "Batch pipeline steps (batch)") })
                put("cursor", buildJsonObject { put("type", "string"); put("description", "Pagination cursor (continue)") })
                put("transactional", buildJsonObject { put("type", "boolean"); put("description", "Snapshot edit sessions before batch steps and rollback on failure") })
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "Workspace ID (suggest/report)") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "Edit session ID (suggest/report)") })
                put("reset", buildJsonObject { put("type", "boolean"); put("description", "Reset stats (stats)") })
            })
            put("required", JsonArray(listOf(JsonPrimitive("action"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val action = FileUtils.extractString(arguments?.get("action"), "help")

        return when (action) {
            "help" -> help()
            "tools" -> listTools(
                FileUtils.extractString(arguments?.get("category")),
                FileUtils.extractString(arguments?.get("query")),
            )
            "describe" -> describeTools(extractToolNames(arguments))
            "stats" -> {
                if (FileUtils.extractBool(arguments?.get("reset"), false)) ToolStats.reset()
                stats()
            }
            "batch" -> batch(arguments!!)
            "continue" -> continuePage(FileUtils.extractString(arguments?.get("cursor")))
            "health" -> health()
            "count" -> count()
            "workflows" -> workflows()
            "suggest" -> suggest(arguments)
            "errors" -> errors()
            "report" -> report(arguments)
            "capabilities" -> capabilities()
            else -> errorResult("未知 action: $action")
        }
    }

    // ── help ──

    private fun help(): McpToolResult {
        val tools = toolRegistry.tools
        val result = buildJsonObject {
            put("usage", "Use so_open (action=list to discover), then read/analyze tools with the returned workspaceId.")
            put("toolRouting", buildJsonObject {
                put("rule", "Route SO/native library tasks to built-in tools.")
                put("workflow", "so_open (action=list) -> analyze_*/edit_* -> build_so")
            })
            put("auth", "If token auth is enabled, send Authorization: Bearer <token> or append ?token=<token> to the MCP URL.")
            put("exposure", buildJsonObject {
                put("builtInToolsAlwaysAdvertised", true)
                put("advertisedCount", tools.size)
                put("totalCatalogCount", tools.size)
            })
            put("categories", buildJsonObject {
                put("workspace", buildJsonObject {
                    put("description", "SO file open/close and APK analysis")
                    put("tools", buildJsonArray {
                        tools.filter { it.name in listOf("so_open", "so_close", "apk_analyze") }.forEach { add(JsonPrimitive(it.name)) }
                    })
                })
                put("analyze", buildJsonObject {
                    put("description", "ELF structure, functions, CFG, xrefs, crypto, ESIL")
                    put("tools", buildJsonArray {
                        tools.filter { it.name.startsWith("analyze_") || it.name in listOf("read_stats", "analysis_report") }.forEach { add(JsonPrimitive(it.name)) }
                    })
                })
                put("search", buildJsonObject {
                    put("description", "Hex pattern and string search")
                    put("tools", buildJsonArray {
                        tools.filter { it.name.startsWith("search_") }.forEach { add(JsonPrimitive(it.name)) }
                    })
                })
                put("read", buildJsonObject {
                    put("description", "Disassembly and hex dump")
                    put("tools", buildJsonArray {
                        tools.filter { it.name.startsWith("read_") }.forEach { add(JsonPrimitive(it.name)) }
                    })
                })
                put("edit", buildJsonObject {
                    put("description", "Hex/asm/symbol patching and section rebuild")
                    put("tools", buildJsonArray {
                        tools.filter { it.name.startsWith("edit_") }.forEach { add(JsonPrimitive(it.name)) }
                    })
                })
                put("session", buildJsonObject {
                    put("description", "Edit session management (open/history/audit)")
                    put("tools", buildJsonArray {
                        tools.filter { it.name.startsWith("session_") }.forEach { add(JsonPrimitive(it.name)) }
                    })
                })
                put("build", buildJsonObject {
                    put("description", "Build patched SO")
                    put("tools", buildJsonArray { add(JsonPrimitive("build_so")) })
                })
                put("emulate", buildJsonObject {
                    put("description", "Unidbg function emulation and memory dump")
                    put("tools", buildJsonArray {
                        tools.filter { it.name.startsWith("emulate_") || it.name.startsWith("unidbg_") }.forEach { add(JsonPrimitive(it.name)) }
                    })
                })
                put("diff", buildJsonObject {
                    put("description", "SO version diffing")
                    put("tools", buildJsonArray { add(JsonPrimitive("diff_so")) })
                })
                put("lowlevel", buildJsonObject {
                    put("description", "Low-level API gateways (rizin/lief/unidbg/xanso)")
                    put("tools", buildJsonArray {
                        tools.filter { it.name.endsWith("_api") }.forEach { add(JsonPrimitive(it.name)) }
                    })
                })
                put("system", buildJsonObject {
                    put("description", "System control and configuration")
                    put("tools", buildJsonArray {
                        listOf("system_control", "app_config", "meta_info").forEach { add(JsonPrimitive(it)) }
                    })
                })
                put("filesystem", buildJsonObject {
                    put("description", "File operations (cd/ls/tree/delete/read_lines/replace_*/batch_write)")
                    put("tools", buildJsonArray {
                        tools.filter { it.name in listOf("cd", "ls", "tree", "delete", "read_lines", "replace_lines", "replace_text", "batch_write", "file_info", "revert_to_backup", "readme", "echo", "device_info", "http_fetch") }.forEach { add(JsonPrimitive(it.name)) }
                    })
                })
            })
            put("workflows", buildJsonArray {
                add(buildJsonObject { put("name", "standard patch"); put("steps", buildJsonArray { add(JsonPrimitive("so_open (action=list first)")); add(JsonPrimitive("session_open")); add(JsonPrimitive("edit_asm (dryRun=true first)")); add(JsonPrimitive("session_history (action=check)")); add(JsonPrimitive("build_so")) }) })
                add(buildJsonObject { put("name", "safe patch with rollback"); put("steps", buildJsonArray { add(JsonPrimitive("so_open")); add(JsonPrimitive("session_history (action=snapshot)")); add(JsonPrimitive("edit_asm")); add(JsonPrimitive("session_history (action=check)")); add(JsonPrimitive("session_history (action=undo) on failure")); add(JsonPrimitive("build_so")) }) })
                add(buildJsonObject { put("name", "triage"); put("steps", buildJsonArray { add(JsonPrimitive("so_open")); add(JsonPrimitive("analyze_elf (view=stats)")); add(JsonPrimitive("analyze_functions")) }) })
                add(buildJsonObject { put("name", "deep analysis"); put("steps", buildJsonArray { add(JsonPrimitive("so_open")); add(JsonPrimitive("analyze_functions")); add(JsonPrimitive("analyze_cfg")); add(JsonPrimitive("analyze_xrefs")); add(JsonPrimitive("analyze_crypto")) }) })
                add(buildJsonObject { put("name", "audit recovery"); put("steps", buildJsonArray { add(JsonPrimitive("session_audit (action=persist)")); add(JsonPrimitive("session_audit (action=list)")); add(JsonPrimitive("session_audit (action=load)")) }) })
                add(buildJsonObject { put("name", "emulation verify"); put("steps", buildJsonArray { add(JsonPrimitive("so_open")); add(JsonPrimitive("session_open")); add(JsonPrimitive("edit_asm")); add(JsonPrimitive("emulate_call (symbolName=JNI_OnLoad)")); add(JsonPrimitive("emulate_dump (addr=0x...)")) }) })
                add(buildJsonObject { put("name", "section rebuild (xAnSo)"); put("steps", buildJsonArray { add(JsonPrimitive("so_open")); add(JsonPrimitive("edit_fix_sections")); add(JsonPrimitive("analyze_elf")) }) })
            })
            put("tips", buildJsonArray {
                add(JsonPrimitive("dryRun=true on edit_asm/edit_hex previews oldHex/newHex without writing."))
                add(JsonPrimitive("session_history (action=check) detects claimed-but-unapplied patches - always run it before build_so."))
                add(JsonPrimitive("analyze_esil does instruction-level emulation tracing - lighter than emulate_call for quick semantic checks."))
                add(JsonPrimitive("edit_fix_sections rebuilds stripped section headers (xAnSo) - essential for NDK SOs that IDA/Ghidra cannot parse."))
            })
        }
        return okResult(result.toString())
    }

    // ── tools ──

    private fun listTools(category: String, query: String): McpToolResult {
        val q = query.trim().lowercase()
        val hasQuery = q.isNotEmpty()
        val matched = mutableListOf<JsonObject>()
        toolRegistry.tools.forEach { tool ->
            // Simple category inference from name
            val inferredCategory = inferCategory(tool.name)
            if (category.isNotBlank() && inferredCategory != category) return@forEach
            if (hasQuery) {
                val hay = (tool.name + "\n" + tool.description + "\n" + inferredCategory).lowercase()
                if (!hay.contains(q)) return@forEach
            }
            matched.add(buildJsonObject {
                put("name", tool.name)
                put("description", tool.description)
                put("category", inferredCategory)
            })
        }
        val result = buildJsonObject {
            put("tools", buildJsonArray { matched.forEach { add(it) } })
            put("totalCount", toolRegistry.tools.size)
            put("matchedCount", matched.size)
            put("filtered", category.isNotBlank() || hasQuery)
            if (hasQuery) {
                put("query", query)
                put("hint", "Use meta_info (action=describe) to fetch full schema for any matched tool.")
            }
        }
        return okResult(result.toString())
    }

    private fun inferCategory(name: String): String = when {
        name in listOf("so_open", "so_close", "apk_analyze") -> "workspace"
        name.startsWith("analyze_") || name in listOf("read_stats", "analysis_report") -> "analyze"
        name.startsWith("search_") -> "search"
        name.startsWith("read_") -> "read"
        name.startsWith("edit_") -> "edit"
        name.startsWith("session_") -> "session"
        name == "build_so" -> "build"
        name.startsWith("emulate_") || name.startsWith("unidbg_") -> "emulate"
        name == "diff_so" -> "diff"
        name.endsWith("_api") -> "lowlevel"
        name in listOf("system_control", "app_config", "meta_info") -> "system"
        else -> "filesystem"
    }

    // ── describe ──

    private fun describeTools(names: List<String>): McpToolResult {
        val found = mutableListOf<JsonObject>()
        val missing = mutableListOf<String>()
        for (name in names) {
            val tool = toolRegistry.getTool(name)
            if (tool != null) {
                found.add(buildJsonObject {
                    put("name", tool.name)
                    put("description", tool.description)
                    put("inputSchema", tool.inputSchema)
                    put("category", inferCategory(tool.name))
                })
            } else {
                missing.add(name)
            }
        }
        val result = buildJsonObject {
            put("tools", buildJsonArray { found.forEach { add(it) } })
            put("foundCount", found.size)
            if (missing.isNotEmpty()) {
                put("missing", buildJsonArray { missing.forEach { add(JsonPrimitive(it)) } })
                put("missingCount", missing.size)
            }
        }
        return okResult(result.toString())
    }

    // ── stats ──

    private fun stats(): McpToolResult {
        return okResult(ToolStats.snapshot().toString())
    }

    // ── batch ──

    private suspend fun batch(args: JsonObject): McpToolResult {
        val executor = BatchExecutor(
            executeTool = { name, arguments ->
                val result = toolRegistry.executeTool(name, arguments)
                // Convert McpToolResult to JsonObject for BatchExecutor
                buildJsonObject {
                    put("ok", !result.isError)
                    put("content", buildJsonArray {
                        result.content.forEach { c -> add(buildJsonObject { put("type", c.type); put("text", c.text ?: "") }) }
                    })
                }
            },
            ensureSnapshot = { resolvedArgs, snapshots ->
                val workspaceId = FileUtils.extractString(resolvedArgs["workspaceId"])
                val editSessionId = FileUtils.extractString(resolvedArgs["editSessionId"])
                if (workspaceId.isBlank() || editSessionId.isBlank()) return@BatchExecutor null
                val key = "$workspaceId::$editSessionId"
                if (snapshots.containsKey(key)) return@BatchExecutor null
                try {
                    val snap = EditSessionManager.snapshot(editSessionId, "batch-transaction-${System.currentTimeMillis()}")
                    snapshots[key] = snap.id
                    null
                } catch (e: Exception) {
                    buildJsonObject { put("ok", false); put("error", buildJsonObject { put("code", "SNAPSHOT_FAILED"); put("message", e.message ?: "") }) }
                }
            },
            rollbackSnapshots = { snapshots ->
                buildJsonArray {
                    for ((key, snapshotId) in snapshots.entries.toList().asReversed()) {
                        val parts = key.split("::", limit = 2)
                        val wsId = parts.getOrNull(0).orEmpty()
                        val esId = parts.getOrNull(1).orEmpty()
                        try {
                            EditSessionManager.rollbackById(esId, snapshotId)
                            add(buildJsonObject { put("workspaceId", wsId); put("editSessionId", esId); put("rolledBack", true) })
                        } catch (e: Exception) {
                            add(buildJsonObject { put("workspaceId", wsId); put("editSessionId", esId); put("rolledBack", false); put("error", e.message ?: "") })
                        }
                    }
                }
            },
            releaseSnapshots = { snapshots ->
                for ((key, snapshotId) in snapshots) {
                    val parts = key.split("::", limit = 2)
                    if (parts.size == 2) {
                        runCatching { EditSessionManager.dropSnapshot(parts[1], snapshotId) }
                    }
                }
            },
        )
        val result = executor.execute(args)
        return okResult(result.toString())
    }

    // ── continue ──

    private fun continuePage(cursor: String): McpToolResult {
        val result = buildJsonObject {
            put("ok", false)
            put("error", buildJsonObject {
                put("code", "NO_MORE_PAGES")
                put("message", "Pagination is not yet supported. All results are returned in full.")
            })
        }
        return McpToolResult(listOf(McpContent("text", result.toString())), isError = true)
    }

    // ── health ──

    private fun health(): McpToolResult {
        val emuAvail = dispatch?.available() ?: false
        val result = buildJsonObject {
            put("status", "ok")
            put("server", "BunService")
            put("toolCount", toolRegistry.tools.size)
            put("totalCatalogCount", toolRegistry.tools.size)
            put("builtInToolsAlwaysAdvertised", true)
            put("uptimeMillis", System.currentTimeMillis() - startedAt)
            put("nativeBackends", buildJsonObject {
                put("rizin", buildJsonObject { put("available", false); put("loadStatus", "not bundled") })
                put("lief", buildJsonObject { put("available", false); put("loadStatus", "not bundled") })
                put("emulation", buildJsonObject { put("available", emuAvail); put("enabled", emuAvail) })
            })
            put("hint", "Call meta_info (action=stats) for per-tool call counts and latency.")
        }
        return okResult(result.toString())
    }

    // ── count ──

    private fun count(): McpToolResult {
        val perCategory = buildJsonObject {
            val byCat = toolRegistry.tools.groupBy { inferCategory(it.name) }
            byCat.forEach { (cat, tools) ->
                put(cat, buildJsonObject { put("total", tools.size); put("advertised", tools.size) })
            }
        }
        val result = buildJsonObject {
            put("totalCatalogCount", toolRegistry.tools.size)
            put("advertisedCount", toolRegistry.tools.size)
            put("builtInToolsAlwaysAdvertised", true)
            put("perCategory", perCategory)
            put("hint", "Use meta_info (action=tools/describe) to fetch schemas for tools.")
        }
        return okResult(result.toString())
    }

    // ── workflows ──

    private fun workflows(): McpToolResult {
        val result = buildJsonObject {
            put("templates", buildJsonArray {
                add(workflow("triage", "Open and summarize a SO", "so_open", "analyze_elf stats", "analyze_elf sections/dynsyms", "search_strings", "analyze_crypto", "meta_info suggest"))
                add(workflow("packed_or_stripped", "When functions are missing", "so_open", "analyze_elf sections", "read_disasm addr=<.text.virtualAddr>", "search_strings prefix=<keyword>", "edit_fix_sections if sections are missing"))
                add(workflow("safe_patch", "Atomic patch workflow", "so_open", "session_open", "session_history snapshot", "edit_hex/edit_asm dryRun=true", "edit_* dryRun=false", "session_history check", "session_audit persist", "build_so writeReport=true"))
                add(workflow("emulation_verify", "Validate JNI/export behavior", "so_open", "analyze_elf dynsyms", "emulate_call symbolName=JNI_OnLoad", "emulate_dump addr=0x..."))
                add(workflow("full_report", "Persist complete analysis", "so_open", "meta_info report", "read reportPath from result"))
            })
        }
        return okResult(result.toString())
    }

    private fun workflow(name: String, description: String, vararg steps: String): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        put("steps", buildJsonArray { steps.forEach { add(JsonPrimitive(it)) } })
    }

    // ── suggest ──

    private fun suggest(args: JsonObject?): McpToolResult {
        val workspaceId = FileUtils.extractString(args?.get("workspaceId"))
        val base = buildJsonArray {
            add(JsonPrimitive("Use meta_info(action=describe, tools=[...]) before calling unfamiliar tools"))
            add(JsonPrimitive("Use dryRun=true before edit_hex/edit_asm, then session_history(action=check)"))
            add(JsonPrimitive("Use meta_info(action=report) before final handoff"))
        }
        val result = if (workspaceId.isBlank()) {
            buildJsonObject {
                put("ok", true)
                put("nextActions", base)
                put("workflow", "triage")
            }
        } else {
            val next = buildJsonArray {
                base.forEach { add(it) }
                add(JsonPrimitive("For JNI behavior validation, inspect dynsyms then call emulate_call(symbolName=JNI_OnLoad or Java_*)"))
                add(JsonPrimitive("Use session_history(action=check) before build_so to detect unapplied patches"))
            }
            buildJsonObject {
                put("ok", true)
                put("workspaceId", workspaceId)
                put("nextActions", next)
            }
        }
        return okResult(result.toString())
    }

    // ── errors ──

    private fun errors(): McpToolResult {
        val result = buildJsonObject {
            put("ok", true)
            put("codes", buildJsonArray {
                listOf(
                    "INVALID_ARGUMENT", "UNKNOWN_ACTION", "UNKNOWN_TOOL", "BAD_REQUEST", "TOO_MANY_STEPS", "INVALID_CURSOR",
                    "SO_NOT_FOUND", "WORKSPACE_NOT_FOUND", "EDIT_SESSION_NOT_FOUND", "SECTION_NOT_FOUND", "FUNCTION_NOT_FOUND",
                    "INVALID_LOCATOR", "OFFSET_OUT_OF_RANGE", "INVALID_HEX", "PATCH_TOO_LARGE", "ASM_SYNTAX_ERROR", "SIZE_MISMATCH",
                    "UNSUPPORTED_OPERATION", "ELF_PARSE_FAILED", "ELF_CORRUPTED", "DUMP_ERROR",
                    "EMULATION_DISABLED", "EMULATION_ERROR", "EMULATOR_UNAVAILABLE", "NATIVE_UNAVAILABLE",
                    "RIZIN_UNAVAILABLE", "RIZIN_CFG_FAILED", "RIZIN_SEARCH_FAILED", "RIZIN_COMMAND_FAILED",
                    "LIEF_UNAVAILABLE", "PATCH_FAILED", "SYMBOL_NOT_FOUND",
                    "SERVER_BUSY", "RATE_LIMITED", "TOOL_DISABLED", "RESULT_TRUNCATED",
                    "NOT_AVAILABLE", "SNAPSHOT_FAILED", "STEP_EXCEPTION", "NO_MORE_PAGES",
                ).forEach { add(JsonPrimitive(it)) }
            })
            put("contract", buildJsonObject {
                put("success", "Tool results include isError=false on success")
                put("failure", "Tool results include isError=true and error message in content text")
                put("recovery", "Call meta_info(action=suggest, workspaceId=...) after an error for next actions")
            })
        }
        return okResult(result.toString())
    }

    // ── report ──

    private fun report(args: JsonObject?): McpToolResult {
        val workspaceId = FileUtils.extractString(args?.get("workspaceId"))
        if (workspaceId.isBlank()) return errorResult("缺少 workspaceId 参数")
        val ws = WorkspaceManager.get(workspaceId) ?: return errorResult("工作区不存在: $workspaceId")
        val result = try {
            val elf = ElfParser(ws.file)
            buildJsonObject {
                put("ok", true)
                put("file", ws.file.name)
                put("arch", ElfParser.machineName(elf.machine) + " (" + (if (elf.is64bit) "64-bit" else "32-bit") + ")")
                put("sections", elf.sections.size)
                put("symbols", elf.dynamicSymbols.size)
                put("functions", elf.listFunctions().size)
                put("imports", elf.dynamicSymbols.count { it.isImported })
                put("exports", elf.dynamicSymbols.count { it.isExported })
                put("neededLibs", buildJsonArray { elf.neededLibs.forEach { add(JsonPrimitive(it)) } })
                val crypto = elf.scanCrypto()
                if (crypto.isNotEmpty()) {
                    put("crypto", buildJsonArray {
                        crypto.take(10).forEach { c -> add(buildJsonObject { put("name", c.name); put("offset", "0x%08x".format(c.offset)); put("section", c.sectionName) }) }
                    })
                }
            }
        } catch (e: Exception) {
            buildJsonObject { put("ok", false); put("error", e.message ?: "") }
        }
        return okResult(result.toString())
    }

    // ── capabilities ──

    private fun capabilities(): McpToolResult {
        val emuAvail = dispatch?.available() ?: false
        val result = buildJsonObject {
            put("ok", true)
            put("backends", buildJsonObject {
                put("elfParser", buildJsonObject { put("available", true); put("type", "pure Kotlin") })
                put("rizin", buildJsonObject { put("available", false); put("loadStatus", "not bundled") })
                put("lief", buildJsonObject { put("available", false); put("loadStatus", "not bundled") })
                put("unidbg", buildJsonObject { put("available", emuAvail); put("loadStatus", if (emuAvail) "loaded" else "not loaded") })
                put("xanso", buildJsonObject { put("available", false); put("loadStatus", "not bundled") })
            })
            put("tools", buildJsonObject {
                put("total", toolRegistry.tools.size)
                put("heavy", toolRegistry.heavyNames.size)
            })
        }
        return okResult(result.toString())
    }

    // ── helpers ──

    private fun extractToolNames(arguments: JsonObject?): List<String> {
        val arr = arguments?.get("tools") as? JsonArray ?: return emptyList()
        return arr.mapNotNull { (it as? JsonPrimitive)?.content }
    }

    private val startedAt = System.currentTimeMillis()

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}