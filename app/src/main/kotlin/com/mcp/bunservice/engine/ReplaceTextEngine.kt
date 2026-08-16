package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ReplaceTextEngine : ToolEngine {

    override val tool = McpTool(
        name = "replace_text",
        description = "在文件中查找并替换文本（支持纯文本或正则表达式）。自动 .bak 备份，输出 unified diff，未匹配不修改。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "文件路径，支持 ~ 展开")
                })
                put("old_text", buildJsonObject {
                    put("type", "string")
                    put("description", "要查找的文本（若 use_regex=true 则为正则模式）")
                })
                put("new_text", buildJsonObject {
                    put("type", "string")
                    put("description", "替换后的文本（支持 $1、$2 等反向引用）")
                })
                put("use_regex", buildJsonObject {
                    put("type", "boolean")
                    put("description", "是否启用正则表达式模式（默认 false）")
                })
                put("count", buildJsonObject {
                    put("type", "integer")
                    put("description", "替换次数，-1 表示全部替换")
                })
                put("auto_fix_newline", buildJsonObject {
                    put("type", "boolean")
                    put("description", "自动修补行首/行尾换行以避免粘连（默认 true）")
                })
                put("truncate_limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "输出截断长度上限，默认 10240")
                })
            })
            put("required", kotlinx.serialization.json.JsonArray(
                listOf(
                    kotlinx.serialization.json.JsonPrimitive("path"),
                    kotlinx.serialization.json.JsonPrimitive("old_text"),
                    kotlinx.serialization.json.JsonPrimitive("new_text"),
                )
            ))
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val path = FileUtils.extractString(arguments?.get("path"))
        if (path.isEmpty()) return errorResult("path 不能为空")

        var oldText = FileUtils.extractString(arguments?.get("old_text"))
        var newText = FileUtils.extractString(arguments?.get("new_text"))
        val useRegex = FileUtils.extractBool(arguments?.get("use_regex"), false)
        val count = FileUtils.extractInt(arguments?.get("count"), -1)
        val autoFixNewline = FileUtils.extractBool(arguments?.get("auto_fix_newline"), true)
        val truncateLimit = FileUtils.extractInt(arguments?.get("truncate_limit"), FileUtils.TRUNCATE_LIMIT)

        val expandedPath = FileUtils.expandPath(path)
        val backupPath = expandedPath + ".bak"
        val newlineWarnings = mutableListOf<String>()

        return try {
            // 换行自动修复
            if (autoFixNewline) {
                if (oldText.endsWith('\n') && !newText.endsWith('\n')) {
                    newText += '\n'
                    newlineWarnings.add("已自动在末尾补换行（原匹配以换行结尾）")
                }
                if (oldText.startsWith('\n') && !newText.startsWith('\n')) {
                    newText = '\n' + newText
                    newlineWarnings.add("已自动在开头补换行（原匹配以换行开头）")
                }
            } else {
                if (oldText.endsWith('\n') && !newText.endsWith('\n'))
                    newlineWarnings.add("风险：原匹配以换行结尾，但替换内容末尾无换行，可能造成粘连")
                if (oldText.startsWith('\n') && !newText.startsWith('\n'))
                    newlineWarnings.add("风险：原匹配以换行开头，但替换内容开头无换行，可能造成粘连")
            }

            val originalContent = FileUtils.readFileContent(expandedPath)
            var replacedCount = 0
            val newContent: String

            if (useRegex) {
                val pattern = try {
                    Regex(oldText, setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))
                } catch (e: Exception) {
                    return errorResult("正则表达式错误: ${e.message}")
                }
                replacedCount = if (count >= 0) {
                    pattern.findAll(originalContent).take(count).count()
                } else {
                    pattern.findAll(originalContent).count()
                }
                newContent = if (count >= 0) {
                    var n = 0
                    pattern.replace(originalContent) { mr ->
                        if (n++ < count) newText else mr.value
                    }
                } else {
                    pattern.replace(originalContent, newText)
                }
            } else {
                replacedCount = if (count >= 0) {
                    var idx = 0
                    var c = 0
                    while (true) {
                        val found = originalContent.indexOf(oldText, idx)
                        if (found == -1 || c >= count) break
                        c++
                        idx = found + oldText.length
                    }
                    c
                } else {
                    originalContent.split(oldText).size - 1
                }
                newContent = if (count >= 0) {
                    originalContent.replace(oldText, newText)
                } else {
                    originalContent.replace(oldText, newText)
                }
            }

            if (newContent == originalContent) {
                return okResult(FileUtils.formatMixedOutput("未找到匹配，未做任何更改", buildJsonObject {
                    put("路径", path)
                }))
            }

            FileUtils.copyFile(expandedPath, backupPath)
            FileUtils.writeFileContent(expandedPath, newContent)

            val diffText = FileUtils.unifiedDiff(originalContent, newContent)

            var contentMain = "替换完成，共替换 $replacedCount 处"
            if (newlineWarnings.isNotEmpty()) contentMain += " [注意] " + newlineWarnings.joinToString("; ")
            val contentFull = "$contentMain\n${if (diffText.isNotEmpty()) diffText else "（无差异）"}"

            val (truncated, _, _) = FileUtils.truncateText(contentFull, truncateLimit)

            okResult(FileUtils.formatMixedOutput(truncated, buildJsonObject {
                put("路径", path)
                put("备份路径", backupPath)
                put("使用正则", useRegex)
                put("替换次数", replacedCount)
                put("旧内容长度", originalContent.length)
                put("新内容长度", newContent.length)
                if (newlineWarnings.isEmpty()) put("换行修补警告", JsonNull)
                else put("换行修补警告", newlineWarnings.joinToString("; "))
            }))
        } catch (e: java.io.FileNotFoundException) {
            errorResult("文件未找到 $path")
        } catch (e: Exception) {
            FileUtils.copyFile(backupPath, expandedPath)
            errorResult("替换失败，已恢复备份: ${e.message}")
        }
    }

    private fun intArg(args: JsonObject?, key: String, default: Int): Int {
        val el = args?.get(key) ?: return default
        return el.toString().trim('"').toIntOrNull() ?: default
    }

    private fun boolArg(args: JsonObject?, key: String, default: Boolean): Boolean {
        val el = args?.get(key) ?: return default
        val s = el.toString().trim('"').lowercase()
        return s == "true" || s == "1" || s == "yes"
    }

    private fun okResult(text: String) = McpToolResult(listOf(McpContent("text", text)))
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}