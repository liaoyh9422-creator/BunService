package com.mcp.bunservice.unidbg

import android.content.Context
import com.mcp.bunservice.engine.ElfParser
import com.mcp.bunservice.engine.WorkspaceManager
import com.mcp.bunservice.engine.edit.EditSessionManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * EmulatorSession — 活跃 Unidbg 会话的进程内注册表。
 */
data class EmulatorSession(
    val id: String,
    val workspaceId: String,
    val editSessionId: String,
    val architecture: String,
    val data: ByteArray,
    val live: UnidbgEmulator.LiveSession?,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * UnidbgDispatch — 统一 Unidbg 调度器（对齐 SOMCP EngineRuntimeBackendUnidbg）。
 *
 * 管理:
 *  - UnidbgEmulator 实例
 *  - EmulatorSession 注册表
 *  - 33 个 op 的分发
 *  - 静态 JSON 模板 (framework_matrix / debugger_plan / stub/hook/env_template)
 */
class UnidbgDispatch(private val context: Context) {

    private val unidbg = UnidbgEmulator(context)
    private val emulatorSessions = ConcurrentHashMap<String, EmulatorSession>()

    fun available(): Boolean = unidbg.available()

    fun emulationStatus(): JSONObject {
        val avail = unidbg.available()
        return JSONObject()
            .put("available", avail)
            .put("backend", "unidbg+unicorn2")
            .put("scope", "Full Unidbg Android native emulation: SO load, DalvikVM/JNIEnv, JNI_OnLoad, exported symbol calls, Java_* JNI calls, memory dump")
    }

    fun dispatch(
        workspaceId: String,
        editSessionId: String = "",
        op: String,
        method: String = "",
        args: JSONArray = JSONArray(),
    ): JSONObject {
        return try {
            dispatchInternal(workspaceId, editSessionId, op, method, args)
        } catch (e: Exception) {
            err("DISPATCH_ERROR", e.message ?: e.javaClass.simpleName)
        }
    }

    private fun dispatchInternal(
        workspaceId: String,
        editSessionId: String,
        op: String,
        method: String,
        args: JSONArray,
    ): JSONObject {
        // Check session validity
        if (op.startsWith("session_") && op !in setOf("session_open", "session_list", "session_close")) {
            val live = emulatorSessions[args.optString(0)]?.live
            if (live != null && live.closed.get()) {
                return err("SESSION_CLOSED", "Emulator session has been closed", "emulatorSessionId", args.optString(0))
            }
        }

        return when (op) {
            "status", "roots" -> ok(emulationStatus().put("roots", JSONArray(listOf(
                "emulator", "memory", "vm", "module", "symbols", "jni", "framework", "hooks", "environment", "debugger"))))

            "methods" -> ok(JSONObject()
                .put("methods", JSONArray(listOf(
                    "session_open", "session_list", "session_close", "session_call", "session_call_address",
                    "session_dump", "session_memory_maps", "session_registers", "session_modules", "session_exports",
                    "session_trace_code", "session_trace_start", "session_trace_events", "session_trace_stop", "session_trace_clear",
                    "session_hook_start", "session_hook_list", "session_hook_stop",
                    "session_breakpoint_add", "session_breakpoint_remove", "session_debugger_status",
                    "session_single_step", "session_emu_stop",
                    "session_memory_write", "session_memory_map", "session_memory_protect", "session_memory_unmap",
                    "native_schemas", "native_tool", "call", "dump", "modules", "exports", "imports",
                    "reflect_roots", "reflect_methods", "reflect_invoke",
                    "framework_matrix", "stub_template", "hook_template", "env_template",
                    "debugger_plan", "trace_plan", "breakpoints_plan",
                )))
                .put("roots", JSONArray(listOf("emulator", "memory", "vm", "module", "symbols", "jni", "framework", "hooks", "environment", "debugger"))))

            "modules" -> ok(JSONObject().put("modules", JSONArray(listOf(
                JSONObject().put("name", getFileName(workspaceId)).put("architecture", getArch(workspaceId, editSessionId)).put("source", "static-workspace")
            ))).put("runtime", "Call session_open + session_call to load through Unidbg"))

            "exports" -> ok(listExports(workspaceId, editSessionId))
            "imports" -> ok(listImports(workspaceId, editSessionId))

            "debugger_plan", "trace_plan", "breakpoints_plan" -> ok(debuggerPlan(op))
            "framework_matrix" -> ok(frameworkMatrix())
            "stub_template" -> ok(stubTemplate(args.optString(0), args.optString(1)))
            "hook_template" -> ok(hookTemplate(args.optString(0), args.optString(1)))
            "env_template" -> ok(environmentTemplate())

            // ── Session lifecycle ──
            "session_open" -> sessionOpen(workspaceId, editSessionId, args)
            "session_list" -> ok(JSONObject().put("sessions", JSONArray(emulatorSessions.values.map {
                JSONObject().put("id", it.id).put("workspaceId", it.workspaceId).put("editSessionId", it.editSessionId)
                    .put("architecture", it.architecture).put("createdAt", it.createdAt)
            })))
            "session_close" -> {
                val session = emulatorSessions.remove(args.optString(0))
                if (session?.live != null) unidbg.closeSession(session.live)
                ok(JSONObject().put("closed", session != null).put("emulatorSessionId", args.optString(0)))
            }

            // ── Session operations ──
            "session_call" -> sessionCall(args)
            "session_call_address" -> sessionCallAddress(args)
            "session_dump" -> sessionDump(args)
            "session_memory_maps" -> sessionOp(args) { unidbg.sessionMemoryMaps(it) }
            "session_registers" -> sessionOp(args) { unidbg.sessionRegisters(it) }
            "session_modules" -> sessionOp(args) { unidbg.sessionModules(it) }
            "session_exports" -> sessionOp(args) { unidbg.sessionExports(it) }

            // ── Trace ──
            "session_trace_code" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Emulator session not found", "emulatorSessionId", args.optString(0))
                val begin = parseHexLong(args.optString(1)) ?: return err("INVALID_ARGUMENT", "args[1] must be a hex begin address")
                val end = parseHexLong(args.optString(2)) ?: return err("INVALID_ARGUMENT", "args[2] must be a hex end address")
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "trace requires a live emulator session")
                wrap(unidbg.sessionTraceCode(live, begin, end).put("emulatorSessionId", session.id))
            }
            "session_trace_start" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "trace requires a live session")
                val begin = parseHexLong(args.optString(2)) ?: 1L
                val end = parseHexLong(args.optString(3)) ?: 0L
                wrap(unidbg.sessionTraceStart(live, args.optString(1, "code"), begin, end).put("emulatorSessionId", session.id))
            }
            "session_trace_events" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "trace events require a live session")
                wrap(unidbg.sessionTraceEvents(live, args.optInt(1, 0), args.optInt(2, 100)).put("emulatorSessionId", session.id))
            }
            "session_trace_stop" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "trace stop requires a live session")
                wrap(unidbg.sessionTraceStop(live, args.optString(1)).put("emulatorSessionId", session.id))
            }
            "session_trace_clear" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "trace clear requires a live session")
                wrap(unidbg.sessionTraceClear(live).put("emulatorSessionId", session.id))
            }

            // ── Hooks ──
            "session_hook_start" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "hooks require a live session")
                wrap(unidbg.sessionHookStart(live, args.optString(1, "syscall"), parseHexLong(args.optString(2)) ?: 1L, parseHexLong(args.optString(3)) ?: 0L).put("emulatorSessionId", session.id))
            }
            "session_hook_list" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "hook list requires a live session")
                wrap(unidbg.sessionHookList(live).put("emulatorSessionId", session.id))
            }
            "session_hook_stop" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "hook stop requires a live session")
                wrap(unidbg.sessionHookStop(live, args.optString(1)).put("emulatorSessionId", session.id))
            }

            // ── Breakpoints ──
            "session_breakpoint_add" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "breakpoints require a live session")
                val addr = parseHexLong(args.optString(1)) ?: return err("INVALID_ARGUMENT", "args[1] must be a hex address")
                wrap(unidbg.sessionBreakpointAdd(live, addr).put("emulatorSessionId", session.id))
            }
            "session_breakpoint_remove" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "breakpoint remove requires a live session")
                val addr = parseHexLong(args.optString(1)) ?: return err("INVALID_ARGUMENT", "args[1] must be a hex address")
                wrap(unidbg.sessionBreakpointRemove(live, addr).put("emulatorSessionId", session.id))
            }
            "session_debugger_status" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "debugger status requires a live session")
                wrap(unidbg.sessionDebuggerStatus(live).put("emulatorSessionId", session.id))
            }
            "session_single_step" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "single step requires a live session")
                wrap(unidbg.sessionSingleStep(live, args.optInt(1, 1)).put("emulatorSessionId", session.id))
            }
            "session_emu_stop" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "emu stop requires a live session")
                wrap(unidbg.sessionEmuStop(live).put("emulatorSessionId", session.id))
            }

            // ── Memory ──
            "session_memory_write" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "memory write requires a live session")
                val addr = parseHexLong(args.optString(1)) ?: return err("INVALID_ARGUMENT", "args[1] must be a hex address")
                wrap(unidbg.sessionMemoryWrite(live, addr, args.optString(2)).put("emulatorSessionId", session.id))
            }
            "session_memory_map" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "memory map requires a live session")
                val addr = parseHexLong(args.optString(1)) ?: return err("INVALID_ARGUMENT", "args[1] must be a hex address")
                val size = (args.opt(2) as? Number)?.toLong() ?: parseHexLong(args.optString(2)) ?: 0L
                wrap(unidbg.sessionMemoryMap(live, addr, size, args.optInt(3, 3)).put("emulatorSessionId", session.id))
            }
            "session_memory_protect" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "memory protect requires a live session")
                val addr = parseHexLong(args.optString(1)) ?: return err("INVALID_ARGUMENT", "args[1] must be a hex address")
                val size = (args.opt(2) as? Number)?.toLong() ?: parseHexLong(args.optString(2)) ?: 0L
                wrap(unidbg.sessionMemoryProtect(live, addr, size, args.optInt(3, 3)).put("emulatorSessionId", session.id))
            }
            "session_memory_unmap" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "memory unmap requires a live session")
                val addr = parseHexLong(args.optString(1)) ?: return err("INVALID_ARGUMENT", "args[1] must be a hex address")
                val size = (args.opt(2) as? Number)?.toLong() ?: parseHexLong(args.optString(2)) ?: 0L
                wrap(unidbg.sessionMemoryUnmap(live, addr, size).put("emulatorSessionId", session.id))
            }

            // ── Reflection ──
            "reflect_roots" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "reflection requires a live session")
                wrap(unidbg.sessionReflectRoots(live).put("emulatorSessionId", session.id))
            }
            "reflect_methods" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "reflection requires a live session")
                wrap(unidbg.sessionReflectMethods(live, args.optString(1)).put("emulatorSessionId", session.id))
            }
            "reflect_invoke" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "reflection requires a live session")
                wrap(unidbg.sessionReflectInvoke(live, args.optString(1), method, args.optJSONArray(2) ?: JSONArray()).put("emulatorSessionId", session.id))
            }

            // ── Native MCP tools ──
            "native_schemas" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "native schemas require a live session")
                wrap(unidbg.sessionNativeToolSchemas(live).put("emulatorSessionId", session.id))
            }
            "native_tool" -> {
                val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
                val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "native tool requires a live session")
                val toolName = method.ifBlank { args.optString(1) }
                if (toolName.isBlank()) return err("INVALID_ARGUMENT", "native_tool requires a tool name", "method", method)
                val toolArgs = args.optJSONObject(2) ?: JSONObject()
                wrap(unidbg.sessionNativeToolCall(live, toolName, toolArgs).put("emulatorSessionId", session.id))
            }

            // ── One-shot (no persistent session) ──
            "call" -> {
                val symbol = method.ifBlank { args.optString(0) }
                val callArgs = args.optJSONArray(1) ?: JSONArray()
                val trace = args.optBoolean(2, false)
                val data = getData(workspaceId, editSessionId)
                val arch = getArch(workspaceId, editSessionId)
                val result = unidbg.emulate(data, arch, symbol, callArgs, trace)
                result.put("persistent", false).put("workspaceId", workspaceId).put("symbolName", symbol).put("architecture", arch)
                wrap(result)
            }
            "dump" -> {
                val addr = parseHexLong(args.optString(0)) ?: 0L
                val size = args.optInt(1, 256)
                val data = getData(workspaceId, editSessionId)
                val arch = getArch(workspaceId, editSessionId)
                val result = unidbg.dumpMemory(data, arch, addr, size.coerceIn(1, 65536))
                result.put("persistent", false).put("workspaceId", workspaceId).put("architecture", arch)
                wrap(result)
            }

            else -> err("UNKNOWN_ACTION", "Unknown Unidbg dispatcher op", "op", op)
        }
    }

    // ── Session helpers ──

    private fun sessionOpen(workspaceId: String, editSessionId: String, args: JSONArray): JSONObject {
        val data = getData(workspaceId, editSessionId)
        val arch = getArch(workspaceId, editSessionId)
        val callJniOnLoad = args.optBoolean(1, true)
        val id = "emu-${UUID.randomUUID()}"
        val open = unidbg.openSession(data, arch, callJniOnLoad)
        if (!open.optBoolean("ok", false)) {
            return wrap(open.put("workspaceId", workspaceId).put("architecture", arch))
        }
        val live = open.remove("live") as? UnidbgEmulator.LiveSession
            ?: return err("SESSION_OPEN_ERROR", "Unidbg live session handle was not created")
        emulatorSessions[id] = EmulatorSession(id, workspaceId, editSessionId, arch, data, live)
        return ok(open.put("emulatorSessionId", id).put("workspaceId", workspaceId)
            .put("editSessionId", editSessionId).put("architecture", arch).put("persistent", true))
    }

    private fun sessionCall(args: JSONArray): JSONObject {
        val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
        val symbol = args.optString(1)
        val callArgs = args.optJSONArray(2) ?: JSONArray()
        val trace = args.optBoolean(3, false)
        val result = session.live?.let { unidbg.sessionCall(it, symbol, callArgs, trace) }
            ?: unidbg.emulate(session.data, session.architecture, symbol, callArgs, trace)
        return wrap(result.put("emulatorSessionId", session.id).put("workspaceId", session.workspaceId)
            .put("symbolName", symbol).put("architecture", session.architecture))
    }

    private fun sessionCallAddress(args: JSONArray): JSONObject {
        val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
        val addr = parseHexLong(args.optString(1)) ?: return err("INVALID_ARGUMENT", "args[1] must be a hex address")
        val callArgs = args.optJSONArray(2) ?: JSONArray()
        val result = session.live?.let { unidbg.sessionCallAddress(it, addr, callArgs) }
            ?: JSONObject().put("ok", false).put("error", JSONObject().put("code", "LIVE_SESSION_REQUIRED").put("message", "address calls require a live emulator session"))
        return wrap(result.put("emulatorSessionId", session.id).put("workspaceId", session.workspaceId).put("architecture", session.architecture))
    }

    private fun sessionDump(args: JSONArray): JSONObject {
        val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
        val addr = parseHexLong(args.optString(1)) ?: return err("INVALID_ARGUMENT", "args[1] must be a hex address")
        val size = args.optInt(2, 256)
        val result = session.live?.let { unidbg.sessionDump(it, addr, size.coerceIn(1, 65536)) }
            ?: unidbg.dumpMemory(session.data, session.architecture, addr, size.coerceIn(1, 65536))
        return wrap(result.put("emulatorSessionId", session.id).put("workspaceId", session.workspaceId).put("architecture", session.architecture))
    }

    private fun sessionOp(args: JSONArray, block: (UnidbgEmulator.LiveSession) -> JSONObject): JSONObject {
        val session = getSession(args) ?: return err("EMULATOR_SESSION_NOT_FOUND", "Session not found", "emulatorSessionId", args.optString(0))
        val live = session.live ?: return err("LIVE_SESSION_REQUIRED", "This operation requires a live emulator session")
        val result = block(live)
        return wrap(result.put("emulatorSessionId", session.id).put("workspaceId", session.workspaceId).put("architecture", session.architecture))
    }

    private fun getSession(args: JSONArray): EmulatorSession? = emulatorSessions[args.optString(0)]

    // ── Data helpers ──

    private fun getData(workspaceId: String, editSessionId: String): ByteArray {
        if (editSessionId.isNotEmpty()) {
            EditSessionManager.get(editSessionId)?.let { return it.file.readBytes() }
        }
        val ws = WorkspaceManager.get(workspaceId) ?: error("Workspace not found: $workspaceId")
        return ws.file.readBytes()
    }

    private fun getArch(workspaceId: String, editSessionId: String): String {
        val ws = WorkspaceManager.get(workspaceId) ?: error("Workspace not found: $workspaceId")
        val elf = ElfParser(ws.file)
        return when (elf.machine) {
            0xB7 -> "arm64"
            0x28 -> "arm32"
            0x3E -> "x86_64"
            0x03 -> "x86"
            else -> "arm64"
        }
    }

    private fun getFileName(workspaceId: String): String {
        return WorkspaceManager.get(workspaceId)?.file?.name ?: "target.so"
    }

    private fun listExports(workspaceId: String, editSessionId: String): JSONObject {
        val ws = WorkspaceManager.get(workspaceId) ?: return JSONObject().put("exports", JSONArray())
        val elf = ElfParser(ws.file)
        val arr = JSONArray()
        elf.dynamicSymbols.filter { it.isExported }.take(500).forEach { s ->
            arr.put(JSONObject().put("name", s.name).put("address", "0x${s.value.toString(16)}").put("size", s.size))
        }
        return JSONObject().put("exports", arr)
    }

    private fun listImports(workspaceId: String, editSessionId: String): JSONObject {
        val ws = WorkspaceManager.get(workspaceId) ?: return JSONObject().put("imports", JSONArray())
        val elf = ElfParser(ws.file)
        val arr = JSONArray()
        elf.dynamicSymbols.filter { it.isImported }.take(500).forEach { s ->
            arr.put(JSONObject().put("name", s.name).put("address", "0x${s.value.toString(16)}"))
        }
        return JSONObject().put("imports", arr)
    }

    // ── Static templates ──

    private fun frameworkMatrix(): JSONObject = JSONObject()
        .put("matrix", JSONArray(listOf(
            JSONObject().put("area", "DalvikVM/JNI").put("status", "implemented").put("items", JSONArray(listOf("createDalvikVM", "JNIEnv", "JNI_OnLoad", "Java_* JNI exported call"))),
            JSONObject().put("area", "Native exports").put("status", "implemented").put("items", JSONArray(listOf("exported symbol call", "argument passing", "return value", "memory dump"))),
            JSONObject().put("area", "Android framework classes").put("status", "targeted-stub-required").put("items", JSONArray(listOf("Context", "Application", "ActivityThread", "PackageManager", "Resources", "ClassLoader"))),
            JSONObject().put("area", "Device/environment APIs").put("status", "targeted-hook-required").put("items", JSONArray(listOf("Build", "Settings.Secure", "TelephonyManager", "system properties", "filesystem", "network"))),
            JSONObject().put("area", "Anti-analysis behavior").put("status", "targeted-hook-required").put("items", JSONArray(listOf("ptrace", "procfs", "thread checks", "timing checks", "emulator checks")))
        )))
        .put("workflow", JSONArray(listOf("Run emulate_call with trace=false", "If it fails, retry trace=true on a small symbol", "Extract missing class/method/syscall from error.stage or trace", "Generate stub_template or hook_template", "Implement targeted hook in UnidbgEmulator", "Retry emulate_call")))

    private fun debuggerPlan(op: String): JSONObject = JSONObject()
        .put("op", op)
        .put("available", true)
        .put("implementationPlan", JSONArray(listOf(
            "Promote EmulatorSession from bytes-only state to live emulator/vm/module/backend holder",
            "Add serialized single-thread access per emulator session",
            "Expose modules/exports/memory maps/registers as typed read-only operations first",
            "Add explicit breakpoint/trace operations with size/time guards",
            "Keep arbitrary Java reflection blocked unless a sandboxed object-path dispatcher is implemented"
        )))
        .put("safeAlternativesNow", JSONArray(listOf("session_call", "session_dump", "modules", "exports", "imports", "framework_matrix", "hook_template", "stub_template", "env_template")))

    private fun stubTemplate(className: String, methodName: String): JSONObject = JSONObject()
        .put("type", "java-class-stub")
        .put("className", className.ifBlank { "android/content/Context" })
        .put("methodName", methodName.ifBlank { "getPackageName" })
        .put("purpose", "Use this template when Unidbg fails on missing Android framework class/method resolution.")
        .put("exampleReturnValues", JSONObject()
            .put("getPackageName", "com.example.target")
            .put("getFilesDir", "/data/data/com.example.target/files")
            .put("getCacheDir", "/data/data/com.example.target/cache"))

    private fun hookTemplate(hookName: String, symbolOrApi: String): JSONObject = JSONObject()
        .put("type", "native-or-framework-hook")
        .put("hookName", hookName.ifBlank { "anti_emulator_bypass" })
        .put("target", symbolOrApi.ifBlank { "__system_property_get / open / access / ptrace" })
        .put("purpose", "Use this template when a SO performs environment, filesystem, syscall, or anti-analysis checks.")
        .put("exampleValues", JSONObject()
            .put("ro.product.model", "Pixel 7")
            .put("ro.build.version.sdk", "33")
            .put("/proc/self/status", "TracerPid:\t0"))

    private fun environmentTemplate(): JSONObject = JSONObject()
        .put("packageName", "com.example.target")
        .put("apiLevel", 33)
        .put("abi", JSONArray(listOf("arm64-v8a", "armeabi-v7a")))
        .put("files", JSONObject()
            .put("dataDir", "/data/data/com.example.target")
            .put("filesDir", "/data/data/com.example.target/files")
            .put("cacheDir", "/data/data/com.example.target/cache"))
        .put("systemProperties", JSONObject()
            .put("ro.product.manufacturer", "Google")
            .put("ro.product.model", "Pixel 7")
            .put("ro.build.version.sdk", "33"))

    // ── Utility ──

    private fun parseHexLong(value: String): Long? {
        val cleaned = value.removePrefix("0x").removePrefix("0X").trim()
        return cleaned.toLongOrNull(16)
    }

    private fun ok(result: JSONObject): JSONObject = JSONObject().put("ok", true).put("result", result)

    private fun err(code: String, message: String, vararg extras: Any): JSONObject {
        val e = JSONObject().put("code", code).put("message", message)
        var i = 0
        while (i + 1 < extras.size) {
            e.put(extras[i].toString(), extras[i + 1])
            i += 2
        }
        return JSONObject().put("ok", false).put("error", e)
    }

    private fun wrap(result: JSONObject): JSONObject {
        if (result.optBoolean("ok", false)) return ok(result)
        if (result.has("content") && !result.optBoolean("isError", false) && !result.has("error")) {
            result.put("ok", true)
            return ok(result)
        }
        val error = result.optJSONObject("error") ?: JSONObject().put("code", "EMULATION_ERROR").put("message", "Unidbg returned an unsuccessful result")
        return err(error.optString("code", "EMULATION_ERROR"), error.optString("message", "Unidbg returned an unsuccessful result"), "unidbg", result)
    }
}