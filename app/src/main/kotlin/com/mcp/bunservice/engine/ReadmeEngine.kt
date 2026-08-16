package com.mcp.bunservice.engine

import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ReadmeEngine : ToolEngine {

    override val tool = McpTool(
        name = "readme",
        description = "所有工具的详细参数说明。你不应该调用这个工具，这个工具唯一的用途就是提供说明，没有实际作用。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {})
        }
    )

    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val text = """
            |BunService MCP 工具参数说明
            |
            |公共参数（多处复用，不再逐个工具重复）：
            |- path: 文件路径，支持 ~ 展开。设置工作目录后支持相对路径。
            |- truncate_limit: 输出截断长度上限，默认 10240。
            |- auto_fix / auto_fix_newline: 自动修复换行 + 相邻行重复跳过（默认 true）。
            |
            |工具列表：
            |
            |1. echo(message)
            |   回声测试工具，原样返回输入消息。
            |
            |2. device_info()
            |   获取设备信息，包括电池、存储、系统版本、ABI。
            |
            |3. http_fetch(url)
            |   通过 HTTP GET 抓取指定 URL 的内容。
            |
            |4. cd(path)
            |   设置工作目录。设置后所有工具的相对路径基于此目录解析。
            |   - 传空字符串重置为默认（~ 展开为 /sdcard）。
            |
            |5. ls(path, pattern, show_hidden, long_format, dirs_only, files_only, sort_by, truncate_limit)
            |   列出目录内容，支持精细控制。
            |   - pattern: glob 过滤，如 *.kt、*.txt。
            |   - show_hidden: 显示隐藏文件（默认 false）。
            |   - long_format: 详细信息含大小/权限/修改时间（默认 true）。
            |   - dirs_only / files_only: 仅目录或仅文件。
            |   - sort_by: name（默认）/size/date，加 _desc 降序如 size_desc。
            |
            |6. tree(path, max_depth, max_items, show_size, show_hidden, dirs_only, exclude, truncate_limit)
            |   生成目录树，含统计摘要。
            |   - max_depth: 最大递归深度（默认 8）。
            |   - max_items: 最大条目数（默认 500，超出截断）。
            |   - exclude: 排除目录名，逗号分隔，如 .git,build,.gradle。
            |   - dirs_only: 仅显示目录。
            |
            |7. read_lines(path, start_line, end_line, max_lines, max_chars, tail_lines, truncate_limit)
            |   读取文件的指定行范围（0-based，与 Python 列表索引一致）。
            |   - start_line: 起始行号（包含），默认 0。
            |   - end_line: 结束行号（包含），-1 或不传表示到文件末尾。
            |   - max_lines: 限制返回的最大行数。
            |   - max_chars: 限制返回的最大字符数（保留尾部）。
            |   - tail_lines: 若指定，读取文件末尾最后 N 行，忽略 start_line/end_line。
            |
            |8. replace_lines(path, start_line, end_line, new_content, auto_fix, truncate_limit)
            |   替换文件中指定行范围（0-based，包含两端）。
            |   - 自动创建文件及父目录。
            |   - 自动 .bak 备份，失败自动恢复。
            |   - 输出 unified diff 便于检查。
            |   - auto_fix: 自动修复换行 + 相邻行重复跳过。
            |
            |9. replace_text(path, old_text, new_text, use_regex, count, auto_fix_newline, truncate_limit)
            |   在文件中查找并替换文本（支持纯文本或正则表达式）。
            |   - use_regex: 是否启用正则表达式模式（默认 false）。
            |   - count: 替换次数，-1 表示全部替换。
            |   - auto_fix_newline: 自动修补行首/行尾换行以避免粘连。
            |   - 自动 .bak 备份，未匹配不修改，输出 unified diff。
            |
            |10. batch_write(files, backup, create_dirs, show_diff, truncate_limit)
            |   批量写入多个文件。
            |   - files: 数组，每项含 path 和 content。
            |   - backup: 已存在文件自动 .bak 备份（默认 true）。
            |   - create_dirs: 自动创建父目录（默认 true）。
            |   - show_diff: 对已存在文件输出 unified diff（默认 true）。
            |
            |11. delete(path, recursive, pattern, dry_run, backup)
            |   删除文件或目录。
            |   - recursive: 递归删除目录（默认 true）。
            |   - pattern: glob 过滤，仅删匹配项。
            |   - dry_run: 预览模式，只列出不实际删除。
            |   - backup: 删除前备份到 .trash/ 目录（默认 true）。
            |
            |12. revert_to_backup(path, truncate_limit)
            |   从 .bak 备份文件恢复原文件。备份文件会保留，可多次恢复。
            |
            |13. file_info(path)
            |   获取文件基本信息：大小、行数、是否有替换备份。
            |
            |小技巧：
            |- 先用 cd 设置工作目录，后续操作可用相对路径。
            |- ls 和 tree 支持 glob 过滤和排序，适合快速浏览项目结构。
            |- replace_lines 和 batch_write 会自动创建文件及父目录。
            |- replace_text 的正则模式支持 ${'$'}1、${'$'}2 等反向引用。
            |- delete 的 dry_run 可预览将要删除的项，避免误删。
            |- 所有修改操作都会自动创建 .bak 备份，可用 revert_to_backup 恢复。
        """.trimMargin()

        return McpToolResult(listOf(McpContent("text", text)))
    }
}