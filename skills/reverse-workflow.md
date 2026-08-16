# 逆向工程工作流

## 链路 A: SO 二进制分析 → 补丁 → 验证

```mermaid
flowchart TD
    A[so_open/list] --> B[so_open/path]
    B --> C[file_info / read_stats / analysis_report]
    C --> D[analyze_elf / analyze_functions]
    D --> E[analyze_cfg / analyze_xrefs / analyze_crypto]
    D --> F[search_strings / search_bytes]
    D --> G[read_disasm / read_hexdump]
    G --> H[session_open]
    H --> I[edit_hex / edit_asm / edit_symbol]
    I --> J[build_so]
    J --> K[emulate_call / emulate_dump]
    J --> L[diff_so]
```

## 链路 B: APK 逆向分析

```mermaid
flowchart TD
    A[mt_apk_list_available_apks] --> B[mt_apk_open]
    B --> C[mt_apk_list zip_entries / dex_classes / resource_table]
    C --> D[mt_apk_read_text / mt_apk_read_zip_bytes]
    C --> E[mt_apk_outline_class]
    D --> F[mt_apk_search]
    E --> F
    F --> G[mt_apk_xref_dex]
```

## 链路 C: 加密算法逆向

```mermaid
flowchart TD
    A[so_open] --> B[analyze_crypto]
    A --> C[search_strings]
    A --> D[search_bytes]
    B --> E[analyze_xrefs]
    C --> E
    D --> E
    E --> F[analyze_esil]
```

## 参数传递规范

| 阶段 | 输入 | 输出 | 传递方式 |
|------|------|------|---------|
| 打开文件 | file path | workspaceId | 变量引用 |
| 分析 | workspaceId | 分析结果 | 同一 wsId |
| 编辑会话 | workspaceId | editSessionId | 变量引用 |
| 编辑 | editSessionId | 编辑结果 | 同一 esId |
| 构建 | editSessionId | 输出文件 | 变量引用 |
| 模拟 | workspaceId + editSessionId | 执行结果 | 可选 esId |

## 常用参数速查

### 通用参数
- `workspaceId`: `ws-N` 格式
- `editSessionId`: `es-N` 格式
- `locator`: 函数名或 `0x` 十六进制地址
- `limit`: 结果数量上限
- `cursor`: 分页游标

### 搜索参数
- `search_bytes(pattern)`: `5F2403D5` 紧凑 hex / `5F24..D5` 通配符 / `5F2403D5:FFFF00FF` mask
- `search_strings(prefix)`: 子串过滤 / `regex=true` 正则模式

### 编辑参数
- `edit_hex(edits)`: `[{byteOffset: 0, newHex: "20 00 80 52"}]`
- `edit_asm(edits)`: `[{instructionOffset: 0, asm: "nop"}]`

### 反汇编参数
- `read_disasm(mode)`: `auto` / `arm` / `thumb`
- `read_disasm(instructionOffset)`: 跳过 N 条指令
- `read_disasm(byteOffset)`: 函数内字节偏移

## 场景示例

### 场景: 破解 SO 中某函数
```
1. so_open(path="/data/app/lib/arm64/libnative.so")  → ws-1
2. analyze_functions(wsId="ws-1")                      → 找到目标函数
3. read_disasm(wsId="ws-1", locator="Java_com_example_Method") → 反汇编
4. session_open(wsId="ws-1")                           → es-1
5. edit_asm(wsId="ws-1", editSessionId="es-1",
     locator="Java_com_example_Method",
     edits=[{instructionOffset: 0, asm: "mov x0, #1"}])
6. build_so(wsId="ws-1", editSessionId="es-1",
     outputName="libnative_patched.so")
7. emulate_call(wsId="ws-1", editSessionId="es-1",
     symbolName="Java_com_example_Method")
```

### 场景: APK 中查找广告 SDK 调用
```
1. mt_apk_open(path="/data/app/com.example.apk")      → ws-1
2. mt_apk_list(wsId="ws-1", view="dex_classes")       → 找到目标类
3. mt_apk_outline_class(wsId="ws-1",
     locator="dex_class:Lcom/example/MainActivity;")  → 查看方法
4. mt_apk_read_text(wsId="ws-1",
     locator="dex_class:Lcom/example/MainActivity;")  → 读取 smali
5. mt_apk_xref_dex(wsId="ws-1",
     locator="dex_method:Lcom/example/MainActivity;->onCreate()V")
```