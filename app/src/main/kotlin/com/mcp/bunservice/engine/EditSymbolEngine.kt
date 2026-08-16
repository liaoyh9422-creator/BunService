package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.edit.EditSessionManager
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * edit_symbol — 符号管理（rename 重命名 / add 添加导出函数 / remove 移除符号）。
 */
class EditSymbolEngine : ToolEngine {
    override val heavy = true

    override val tool = McpTool(
        name = "edit_symbol",
        description = "符号管理（rename 重命名 / add 添加导出函数 / remove 移除符号）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("workspaceId", buildJsonObject { put("type", "string"); put("description", "工作区 ID") })
                put("editSessionId", buildJsonObject { put("type", "string"); put("description", "编辑会话 ID") })
                put("locator", buildJsonObject { put("type", "string"); put("description", "重命名的符号 locator。接受 analyze_elf symbols 返回的完整 locator 或短符号名。") })
                put("edits", buildJsonObject { put("type", "array"); put("description", "符号编辑数组，每项含 oldName 和 newName") })
                put("dryRun", buildJsonObject { put("type", "boolean"); put("description", "如果为 true，返回预览（仅重命名）") })
                put("addr", buildJsonObject { put("type", "string"); put("description", "新导出函数的十六进制 VA（add 操作，快捷方式）") })
                put("name", buildJsonObject { put("type", "string"); put("description", "符号名（add: 新函数名, remove: 要移除的符号, 快捷方式）") })
                put("op", buildJsonObject { put("type", "string"); put("description", "rename | add | remove（快捷方式，绕过 edits[]）") })
            })
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("workspaceId"), JsonPrimitive("editSessionId"))))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val wsId = FileUtils.extractString(arguments?.get("workspaceId"))
        if (wsId.isEmpty()) return errorResult("缺少 workspaceId 参数")
        val esId = FileUtils.extractString(arguments?.get("editSessionId"))
        if (esId.isEmpty()) return errorResult("缺少 editSessionId 参数")
        EditSessionManager.get(esId) ?: return errorResult("编辑会话不存在: $esId")
        val op = FileUtils.extractString(arguments?.get("op"))
        val dryRun = FileUtils.extractBool(arguments?.get("dryRun"), false)

        return try {
            val ws = WorkspaceManager.get(wsId)!!
            val elf = ElfParser(ws.file)

            when (op) {
                "add" -> {
                    val addrStr = FileUtils.extractString(arguments?.get("addr"))
                    val va = addrStr.removePrefix("0x").removePrefix("0X").toLongOrNull(16)
                        ?: return errorResult("addr 必须是十六进制地址: $addrStr")
                    val name = FileUtils.extractString(arguments?.get("name"))
                    if (name.isEmpty()) return errorResult("缺少 name 参数")

                    if (dryRun) {
                        return okResult("dryRun 预览: 添加导出函数\n  VA: 0x${"%x".format(va)}  名称: $name")
                    }

                    // 在 .dynsym 表中添加符号需要重写 ELF 结构
                    // 简化实现：返回提示（实际添加需要在 .dynsym + .dynstr 中追加条目）
                    okResult(buildString {
                        appendLine("⚠ 添加导出函数需要 ELF 结构重写")
                        appendLine("  VA: 0x${"%x".format(va)}  名称: $name")
                        appendLine("  提示: 使用 edit_hex 在现有符号表条目中修改，或使用 build_so 构建带新符号的 ELF")
                    }.trimEnd())
                }

                "remove" -> {
                    val name = FileUtils.extractString(arguments?.get("name"))
                    if (name.isEmpty()) return errorResult("缺少 name 参数")
                    val sym = elf.dynamicSymbols.find { it.name == name }
                        ?: return errorResult("符号不存在: $name")

                    if (dryRun) {
                        return okResult("dryRun 预览: 移除符号\n  名称: $name  VA: 0x${"%x".format(sym.value)}")
                    }

                    // 简化实现：将符号名在 .dynstr 中清零
                    val dynstrSec = elf.sectionByName(".dynstr") ?: return errorResult("无 .dynstr 节区")
                    val symInDynstr = findSymNameOffset(elf, name)
                    if (symInDynstr != null) {
                        val zeroBytes = ByteArray(name.length)
                        EditSessionManager.patchBytes(esId, dynstrSec.offset + symInDynstr, zeroBytes, "symbol", "remove:$name", "remove symbol")
                        okResult("✓ 符号 '$name' 已移除（名称在 .dynstr 中已清零）")
                    } else {
                        errorResult("无法定位符号名在 .dynstr 中的偏移")
                    }
                }

                else -> {
                    // rename via edits[]
                    val locator = FileUtils.extractString(arguments?.get("locator"))
                    val editsArray = arguments?.get("edits") as? kotlinx.serialization.json.JsonArray
                        ?: return errorResult("缺少 edits[] 数组或 op 参数")

                    val sb = StringBuilder()
                    sb.appendLine("${if (dryRun) "dryRun 预览" else "✓"}: 符号重命名 (${editsArray.size} edits)")

                    for (editElem in editsArray) {
                        val edit = editElem as? JsonObject ?: continue
                        val oldName = FileUtils.extractString(edit.get("oldName"))
                        val newName = FileUtils.extractString(edit.get("newName"))

                        if (newName.length > oldName.length) {
                            sb.appendLine("  ⚠ '$oldName' → '$newName': 新名称更长，无法原地替换（跳过）")
                            continue
                        }

                        val nameOff = findSymNameOffset(elf, oldName)
                        if (nameOff == null) {
                            sb.appendLine("  ⚠ '$oldName': 在 .dynstr 中未找到（跳过）")
                            continue
                        }

                        val dynstrSec = elf.sectionByName(".dynstr")!!
                        val newBytes = ByteArray(oldName.length)
                        newName.toByteArray().copyInto(newBytes)
                        // Fill remaining with null
                        for (i in newName.length until oldName.length) newBytes[i] = 0

                        if (!dryRun) {
                            EditSessionManager.patchBytes(esId, dynstrSec.offset + nameOff, newBytes, "symbol", "rename:$oldName→$newName", "rename symbol")
                        }
                        sb.appendLine("  '$oldName' → '$newName'  @ .dynstr+0x${"%x".format(nameOff)}")
                    }
                    okResult(sb.toString().trimEnd())
                }
            }
        } catch (e: Exception) {
            errorResult("符号管理失败: ${e.message}")
        }
    }

    private fun findSymNameOffset(elf: ElfParser, name: String): Long? {
        val dynstrSec = elf.sectionByName(".dynstr") ?: return null
        val dynstrBytes = elf.readSectionBytes(dynstrSec)
        val nameBytes = name.toByteArray()
        for (i in 0..dynstrBytes.size - nameBytes.size) {
            var match = true
            for (j in nameBytes.indices) {
                if (dynstrBytes[i + j] != nameBytes[j]) { match = false; break }
            }
            if (match && (i == 0 || dynstrBytes[i - 1] == 0.toByte())) {
                return i.toLong()
            }
        }
        return null
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}