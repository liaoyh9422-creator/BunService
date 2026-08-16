# BunService 逆向工程技能集

## 技能 1: SO/ELF 二进制逆向分析

### 依赖链
```
so_open (入口) → 分析工具 → 反汇编 → 补丁 → 构建 → 验证
```

### 执行步骤

#### 阶段 1: 打开目标
```
so_open(list)           → 列出可用二进制文件
so_open(path)           → 打开目标文件，获得 workspaceId
```

#### 阶段 2: 信息收集
| 工具 | 用途 | 前置条件 |
|------|------|---------|
| `file_info` | 文件大小/MD5/ELF头 | workspaceId |
| `read_stats` | 快速统计（类型/位数/入口点） | workspaceId |
| `analysis_report` | 综合分析报告（含加密扫描） | workspaceId |

#### 阶段 3: 深度分析
| 工具 | 用途 | 关键参数 |
|------|------|---------|
| `analyze_elf` | 节区/符号/重定位 | view=full\|stats\|list, subView=sections\|symbols\|... |
| `analyze_functions` | 列出所有函数 | limit, cursor |
| `analyze_cfg` | 控制流图 | locator=函数名或地址 |
| `analyze_xrefs` | 交叉引用 | locator, direction=to\|from\|both |
| `analyze_crypto` | 密码学特征扫描 | — |
| `search_strings` | 字符串搜索 | prefix, regex, encoding, minConfidence |
| `search_bytes` | 十六进制模式搜索 | pattern, fromVa, toVa |

#### 阶段 4: 反汇编
```
read_disasm(workspaceId, locator, mode=auto|arm|thumb)
read_hexdump(workspaceId, locator, byteOffset, maxBytes)
```

#### 阶段 5: 编辑补丁
```
session_open(workspaceId)     → editSessionId
edit_hex(esId, ...)           → 字节级补丁
edit_asm(esId, ...)           → 汇编级补丁
edit_symbol(esId, ...)        → 符号管理
edit_fix_sections(esId)       → 节区头重建
```

#### 阶段 6: 构建
```
build_so(esId, outputName)    → 输出补丁后 SO
```

#### 阶段 7: 验证
```
emulate_call(wsId, esId, symbolName)  → 函数模拟执行
emulate_dump(wsId, addr, size)        → 内存转储
```

#### 阶段 8: 差异对比
```
diff_so(wsIdA, wsIdB)         → 补丁前后差异
```

### 常见错误处理
- `workspaceId 不存在`: 先调用 so_open
- `editSessionId 不存在`: 先调用 session_open
- `Unknown tool`: 工具未注册，检查 McpService 是否启动

---

## 技能 2: APK 逆向分析

### 依赖链
```
mt_apk_open → 浏览 → 读取 → 分析 → 搜索 → 交叉引用
```

### 执行步骤

#### 阶段 1: 打开 APK
```
mt_apk_list_available_apks    → 列出可用 APK
mt_apk_open(path)             → 打开 APK，获得 workspaceId
```

#### 阶段 2: 浏览内容
```
mt_apk_list(wsId, zip_entries)       → ZIP 文件列表
mt_apk_list(wsId, dex_classes)       → DEX 类列表
mt_apk_list(wsId, resource_table)    → 资源表条目
```

#### 阶段 3: 读取内容
```
mt_apk_read_text(wsId, locator)      → smali/AXML/文本
mt_apk_read_zip_bytes(wsId, ...)     → 原始字节
mt_apk_read_resource(wsId, ...)      → 资源值
```

#### 阶段 4: 类分析
```
mt_apk_outline_class(wsId, locator)  → 类字段/方法/原型
```

#### 阶段 5: 搜索
```
mt_apk_search(wsId, target, query)  → 全局搜索
  target: overview|files|dex_strings|dex_names|resource_table_names|smali
```

#### 阶段 6: 交叉引用
```
mt_apk_xref_dex(wsId, locator)      → 谁调用了这个方法
```

---

## 技能 3: 统一网关操作

### Rizin API
```
rizin_api(action, workspaceId, ...)
  action: capabilities|analyze|functions|cfg|xrefs|search_bytes|crypto|esil|diff|asm|disasm|decompile
```

### LIEF API
```
lief_api(action, workspaceId, ...)
  action: capabilities|parse|list|patch_address|add_export|remove_symbol|build|fix_sections|report
```

### Unidbg API
```
unidbg_api(action, workspaceId, symbolName, ...)
  action: capabilities|status|call|dump
```

### xAnSo API
```
xanso_api(action, workspaceId, ...)
  action: capabilities|status|help|build-section|fix_sections
```

---

## 技能 4: 系统与服务管理

### 服务控制
```
app_config(action=get|set|schema|reset_token)
system_control(action=status|tunnel_status|tunnel_stats|probe)
```

### 设备信息
```
device_info     → 电池/存储/系统版本
```

### 网络工具
```
echo(message)       → 连通性测试
http_fetch(url)     → HTTP GET 请求
```

---

## 技能 5: 文件操作

### 读写文件
```
read_lines(path, start_line, end_line, ...)
replace_lines(path, start_line, end_line, new_content)
replace_text(path, old_text, new_text, use_regex, ...)
revert_to_backup(path)
batch_write(files=[{path, content}])
delete(path, recursive, ...)
```

### 导航
```
cd(path)    → 设置工作目录
ls(path)    → 列出目录
ls(path, pattern=*.kt, sort_by=size_desc)
tree(path)  → 目录树
readme      → 工具文档
```

---

## 工具调用规范

1. 所有参数名使用 snake_case
2. 文件路径支持 ~ 展开
3. 十六进制地址使用 0x 前缀
4. 可通过 meta_info(tools) 列出所有已注册工具
5. 可通过 meta_info(describe, tools=[...]) 查看工具详细参数