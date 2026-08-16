# 工具目录

## 工作区工具 (8)
| 工具名 | 用途 | 前置条件 | 输出 |
|--------|------|---------|------|
| `so_open` | 打开 SO/ELF/APK/DEX 文件 | — | workspaceId |
| `so_close` | 关闭工作区 | workspaceId | — |
| `apk_analyze` | 独立解析 APK | — | 分析结果 |
| `file_info` | 文件元信息 | workspaceId | 大小/指纹/ELF头 |
| `mt_apk_open` | 打开 APK | — | APK workspaceId |
| `mt_apk_close` | 关闭 APK 工作区 | APK wsId | — |
| `mt_apk_list_available_apks` | 列出可用 APK | — | APK 列表 |
| `mt_apk_list` | 列出 ZIP/DEX/资源 | APK wsId | 条目列表 |

## ELF 分析工具 (12)
| 工具名 | 用途 | |
|--------|------|
| `analyze_elf` | 节区/符号/重定位/程序头/动态段 |
| `read_stats` | 快速统计 |
| `analysis_report` | 综合分析报告 |
| `analyze_functions` | 列出所有函数 |
| `analyze_cfg` | 控制流图 |
| `analyze_crypto` | 密码学特征扫描 |
| `analyze_xrefs` | 交叉引用 |
| `analyze_esil` | 指令级模拟追踪 |
| `rizin_api` | Rizin 统一网关 |
| `lief_api` | LIEF 统一网关 |
| `xanso_api` | xAnSo 节区重建 |
| `mt_apk_xref_dex` | DEX 交叉引用 |

## 搜索工具 (3)
| 工具名 | 用途 | 关键参数 |
|--------|------|---------|
| `search_bytes` | 十六进制模式搜索 | pattern, fromVa, toVa |
| `search_strings` | 字符串搜索 | prefix, regex, encoding, minConfidence |
| `mt_apk_search` | APK 全局搜索 | target, query |

## 读取工具 (7)
| 工具名 | 用途 |
|--------|------|
| `read_disasm` | 反汇编 AArch64/ARM32/Thumb |
| `read_hexdump` | 十六进制转储 |
| `read_lines` | 读取文件行 |
| `mt_apk_read_text` | 读取 smali/AXML |
| `mt_apk_read_zip_bytes` | 读取 ZIP 原始字节 |
| `mt_apk_read_resource` | 读取资源值 |
| `mt_apk_outline_class` | 查看类结构 |

## 编辑工具 (8)
| 工具名 | 用途 | 前置条件 |
|--------|------|---------|
| `edit_hex` | 字节级补丁 | editSessionId |
| `edit_asm` | 汇编级补丁 | editSessionId |
| `edit_symbol` | 符号管理 | editSessionId |
| `edit_fix_sections` | 节区头重建 | editSessionId |
| `replace_lines` | 替换文件行 | — |
| `replace_text` | 查找替换文本 | — |
| `revert_to_backup` | 恢复备份 | — |
| `batch_write` | 批量写入文件 | — |

## 会话工具 (3)
| 工具名 | 用途 |
|--------|------|
| `session_open` | 创建编辑会话 → editSessionId |
| `session_history` | 快照/回滚/撤销/重做 |
| `session_audit` | 审计日志 |

## 构建工具 (1)
| 工具名 | 用途 |
|--------|------|
| `build_so` | 构建补丁后 SO |

## 模拟工具 (7)
| 工具名 | 用途 |
|--------|------|
| `emulate_call` | 函数模拟执行 |
| `emulate_dump` | 内存转储 |
| `unidbg_session` | 会话管理 |
| `unidbg_memory` | 内存操作 |
| `unidbg_debug` | 调试追踪 |
| `unidbg_batch` | 批量操作 |
| `unidbg_api` | 统一网关 |

## 差异对比工具 (1)
| 工具名 | 用途 |
|--------|------|
| `diff_so` | 结构化差异对比 |

## 网络 & 设备工具 (6)
| 工具名 | 用途 |
|--------|------|
| `echo` | 连通性测试 |
| `device_info` | 设备信息 |
| `http_fetch` | HTTP GET |
| `system_control` | 系统控制/隧道 |
| `app_config` | 服务配置 |
| `meta_info` | 元信息 |

## 文件操作工具 (1)
| 工具名 | 用途 |
|--------|------|
| `delete` | 删除文件/目录 |

## 系统导航工具 (4)
| 工具名 | 用途 |
|--------|------|
| `cd` | 设置工作目录 |
| `ls` | 列出目录 |
| `tree` | 目录树 |
| `readme` | 工具文档 |