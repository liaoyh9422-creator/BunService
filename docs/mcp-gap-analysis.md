# BunService vs SOMCP — MCP 能力缺口分析

> 项目路径
> - 新项目 (BunService): `/storage/emulated/0/AndroidIDEProjects/BunService`
> - 原始项目 (SOMCP): `/storage/emulated/0/SOMCP-main`
>
> 生成时间: 2025-01-27
> 分析范围: MCP 协议层、服务器安全治理、系统控制/元信息工具、配置系统、Unidbg 细化工具、核心基础设施、批量执行与分页

---

## 目录

- [缺口 1: MCP 协议层（严重）](#缺口-1-mcp-协议层严重)
- [缺口 2: 服务器安全与治理（严重）](#缺口-2-服务器安全与治理严重)
- [缺口 3: 系统控制与元信息工具（严重）](#缺口-3-系统控制与元信息工具严重)
- [缺口 4: 配置系统（中等）](#缺口-4-配置系统中等)
- [缺口 5: Unidbg 模拟细化工具（中等）](#缺口-5-unidbg-模拟细化工具中等)
- [缺口 6: 核心基础设施（中等）](#缺口-6-核心基础设施中等)
- [缺口 7: 批量执行与分页（中等）](#缺口-7-批量执行与分页中等)
- [附录: 完整文件清单](#附录-完整文件清单)

---

## 缺口 1: MCP 协议层（严重）

### 涉及文件对照

| 文件 | SOMCP（原始） | BunService（当前） |
|---|---|---|
| MCP HTTP 服务器 | `app/src/main/java/com/soreverse/mcp/mcp/McpHttpServer.kt` (770 行) | `app/src/main/kotlin/com/mcp/bunservice/core/server/McpServer.kt` (202 行) |
| MCP 数据模型 | (内联于 McpHttpServer) | `app/src/main/kotlin/com/mcp/bunservice/core/server/McpModels.kt` (73 行) |
| 服务器管理 | (内联于 McpForegroundService) | `app/src/main/kotlin/com/mcp/bunservice/core/server/ServerManager.kt` (53 行) |
| 前台服务 | `app/src/main/java/com/soreverse/mcp/service/McpForegroundService.kt` (21302 行) | `app/src/main/kotlin/com/mcp/bunservice/core/service/McpService.kt` (107 行) |

### 缺口明细

| 能力 | SOMCP 实现 | BunService 现状 | 差距描述 |
|---|---|---|---|
| protocolVersion | `"2025-06-18"` | `"2024-11-05"` | 协议版本落后 |
| `notifications/initialized` | 返回空 `JSONObject` | 不支持 | 缺少 MCP 握手通知 |
| `resources/list` | 返回空 resources 数组 | 不支持 | MCP 标准方法缺失 |
| `prompts/list` | 返回空 prompts 数组 | 不支持 | MCP 标准方法缺失 |
| Batch JSON-RPC | `dispatchBody()` 解析 `JSONArray` 批量请求 | 只处理单请求 | 不支持 `[...]` 批量调用 |
| POST 端点 | `/mcp` + `/rpc` + `/messages` (3 个) | 仅 `/mcp` | Claude Desktop 等客户端可能走 `/messages` |
| `/.well-known/mcp` | 返回 `serverDiscovery()` JSON | 不支持 | 缺少标准 discovery 端点 |
| `/` 根路径 discovery | 返回 `serverDiscovery()` JSON | 不支持 | 缺少根路径发现 |
| initialize `_meta` | `toolUsageGuide` / `provenance` / `fullToolCount` / `hint` | 无 `_meta` | AI 客户端缺少工具路由引导 |
| tools/list `_meta` | `hint` / `toolUsageGuide` / `builtInToolsAlwaysAdvertised` / `returnedCount` / `totalCatalogCount` | 无 `_meta` | AI 客户端无法获知工具路由策略 |
| SSE 响应格式 | `event: message\ndata: ...` 格式 | `event: endpoint\ndata: ...` 格式 | SSE 事件类型不同，部分客户端可能不兼容 |

### 需修改的 BunService 文件

1. `app/src/main/kotlin/com/mcp/bunservice/core/server/McpServer.kt` — 升级 protocolVersion、增加 notifications/initialized / resources/list / prompts/list、增加 batch JSON-RPC、增加 `/rpc` `/messages` `/` `/.well-known/mcp` 端点、增加 initialize/tools-list `_meta`
2. `app/src/main/kotlin/com/mcp/bunservice/core/server/McpModels.kt` — 可能需要扩展 InitializeResult 增加 `_meta` 字段

---

## 缺口 2: 服务器安全与治理（严重）

### 涉及文件对照

| 文件 | SOMCP（原始） | BunService（当前） |
|---|---|---|
| MCP HTTP 服务器 | `app/src/main/java/com/soreverse/mcp/mcp/McpHttpServer.kt` | `app/src/main/kotlin/com/mcp/bunservice/core/server/McpServer.kt` |
| 配置存储 | `app/src/main/java/com/soreverse/mcp/core/SettingsStore.kt` (841 行) | `app/src/main/kotlin/com/mcp/bunservice/core/config/SettingsManager.kt` (63 行) |
| 工具目录 | `app/src/main/java/com/soreverse/mcp/mcp/ToolCatalog.kt` (989 行, 含 heavyNames 集合) | `app/src/main/kotlin/com/mcp/bunservice/tools/ToolRegistry.kt` (163 行, 无 heavy 标记) |
| 工具统计 | `app/src/main/java/com/soreverse/mcp/core/ToolStats.kt` (173 行) | `app/src/main/kotlin/com/mcp/bunservice/core/log/ToolCallLogger.kt` (112 行) |
| 工具注册表 | `app/src/main/java/com/soreverse/mcp/mcp/ToolCatalogRegistry.kt` (34 行, heavyNames/leanNames) | (无独立注册表) |

### 缺口明细

| 能力 | SOMCP 实现 | BunService 现状 | 差距描述 |
|---|---|---|---|
| 重型工具并发控制 | `Semaphore` + `ToolCatalog.heavyNames` 集合，`SERVER_BUSY` + `retryAfterMillis` | 无 | 大文件分析可能 OOM |
| 每工具速率限制 | `RateLimiter` 60s 滑动窗口，`RATE_LIMITED` 错误码 | 无 | 无防护 |
| 工具禁用策略 | `settings.disabledTools` 逗号分隔黑名单，`TOOL_DISABLED` | 无 | 无法运行时禁用工具 |
| 请求体大小限制 | `settings.maxRequestKb` — Content-Length + body 双重检查 | 无 | 可能被超大请求 OOM |
| 结果截断 | `settings.toolResultMaxChars` — 超限返回 `RESULT_TRUNCATED` + preview | 无 | 大结果直接返回，LLM context 爆炸 |
| 恒定时间 token 比较 | `MessageDigest.isEqual()` 防时序侧信道 | 直接 `==` 比较 | 安全隐患 |
| Query 参数 token | 支持 `?token=xxx` | 不支持 | 部分 MCP 客户端用 query 参数 |
| `authEnabled` 开关 | 独立 `authEnabled` + `accessToken` 两段式 (fail-closed) | 仅 `bearerToken`（空=不鉴权） | 缺少 fail-closed 模式 |
| 重型工具标记 | `ToolMeta.heavy` 字段 + `ToolCatalogRegistry.heavyNames` | 无 heavy 标记 | 无法区分重型/轻量工具 |
| 请求超时 | `settings.requestTimeoutMs` (5000~300000ms) | 无 | 无请求超时控制 |

### 需修改的 BunService 文件

1. `app/src/main/kotlin/com/mcp/bunservice/core/server/McpServer.kt` — 增加 Semaphore 并发控制、RateLimiter、请求体限制、结果截断、恒定时间 token、query token、authEnabled 开关
2. `app/src/main/kotlin/com/mcp/bunservice/core/config/SettingsManager.kt` — 增加 maxConcurrentTools / toolCallRateLimitPerMin / disabledTools / maxRequestKb / toolResultMaxChars / authEnabled / requestTimeoutMs
3. `app/src/main/kotlin/com/mcp/bunservice/tools/ToolRegistry.kt` — 增加 heavy 工具标记
4. `app/src/main/kotlin/com/mcp/bunservice/engine/ToolEngine.kt` — 接口增加 `val heavy: Boolean` 默认值

---

## 缺口 3: 系统控制与元信息工具（严重）

### 涉及文件对照

| 文件 | SOMCP（原始） | BunService（当前） |
|---|---|---|
| 工具目录 (system_control) | `app/src/main/java/com/soreverse/mcp/mcp/ToolCatalog.kt` 第 823-849 行 | **不存在** |
| 工具目录 (app_config) | `app/src/main/java/com/soreverse/mcp/mcp/ToolCatalog.kt` 第 851-901 行 | **不存在** |
| 工具目录 (meta_info) | `app/src/main/java/com/soreverse/mcp/mcp/ToolCatalog.kt` 第 905-950 行 | **不存在** |
| 工具契约/HookedContext | `app/src/main/java/com/soreverse/mcp/mcp/ToolContracts.kt` (119 行) | **不存在** |
| 工具处理器接口 | `app/src/main/java/com/soreverse/mcp/mcp/ToolHandler.kt` (55 行) | `app/src/main/kotlin/com/mcp/bunservice/engine/ToolEngine.kt` (10 行) |
| 隧道管理器 | `app/src/main/java/com/soreverse/mcp/core/CloudflareTunnelManager.kt` (732 行) | **不存在** |
| APK 桥接 | `app/src/main/java/com/soreverse/mcp/core/ApkMcpBridge.kt` (308 行) | **不存在** |
| 批量执行器 | `app/src/main/java/com/soreverse/mcp/mcp/BatchExecution.kt` (164 行) | **不存在** |
| 服务器健康/状态 | `McpHttpServer.kt` 内 health()/sysStatus()/help()/listTools()/describeTools()/workflows()/suggestions()/errorCatalog() 方法 | **不存在** |

### 缺口明细

#### 3.1 `system_control` 工具（完全缺失）

| action | SOMCP 功能 | BunService |
|---|---|---|
| `status` | 系统总状态（SO+APK combo、隧道、native 后端） | 不存在 |
| `tunnel_start` | Cloudflare 隧道启动 (quick/named) | 不存在 |
| `tunnel_stop` | 隧道停止 | 不存在 |
| `tunnel_status` | 隧道状态快照 | 不存在 |
| `tunnel_stats` | 隧道统计 + 可重置 | 不存在 |
| `apk_status` | APK MCP 桥接状态 | 不存在 |
| `apk_probe` | APK MCP 探测 | 不存在 |
| `apk_ping` | APK MCP ping | 不存在 |

#### 3.2 `app_config` 工具（完全缺失）

| action | SOMCP 功能 | BunService |
|---|---|---|
| `get` | 获取全部配置快照（外观/服务/引擎/隧道/桥接/AI），支持 maskSecrets | 不存在 |
| `set` | 批量设置配置（嵌套对象或 flat key），支持 allowSecrets | 不存在 |
| `schema` | 返回配置 schema（枚举值/类型提示） | 不存在 |
| `reset_token` | 重置 accessToken | 不存在 |

#### 3.3 `meta_info` 工具（完全缺失）

| action | SOMCP 功能 | BunService |
|---|---|---|
| `help` | 工具路由指南 + 分类列表 + 工作流模板 + tips | 不存在 |
| `tools` | 按分类/搜索过滤工具列表 | 不存在 |
| `describe` | 获取指定工具的完整 schema | 不存在 |
| `stats` | 每工具调用统计 (calls/ok/failed/avgMs/maxMs) | 不存在 |
| `batch` | 串行管道 + `${key.path}` 模板替换 + transactional 快照/回滚 | 不存在 |
| `continue` | 分页续传 cursor | 不存在 |
| `health` | 健康检查（runtime/provenance/uptime/nativeBackends/toolCount） | 不存在 |
| `count` | 工具计数（按分类） | 不存在 |
| `workflows` | 工作流模板（triage/packed/safe_patch/emulation/full_report） | 不存在 |
| `suggest` | 基于当前工作区状态的下一步建议 | 不存在 |
| `errors` | 错误代码目录 | 不存在 |
| `report` | 生成综合分析报告 | 不存在 |
| `capabilities` | 原生后端能力注册表 | 不存在 |

### 需新建的 BunService 文件

1. `app/src/main/kotlin/com/mcp/bunservice/engine/SystemControlEngine.kt` — system_control 工具
2. `app/src/main/kotlin/com/mcp/bunservice/engine/AppConfigEngine.kt` — app_config 工具
3. `app/src/main/kotlin/com/mcp/bunservice/engine/MetaInfoEngine.kt` — meta_info 工具

### 需修改的 BunService 文件

4. `app/src/main/kotlin/com/mcp/bunservice/tools/ToolRegistry.kt` — 注册 3 个新工具
5. `app/src/main/kotlin/com/mcp/bunservice/core/server/McpServer.kt` — 在 callTool 中增加 HookedContext 分发

### 需参考的 SOMCP 文件（用于实现逻辑）

6. `app/src/main/java/com/soreverse/mcp/core/CloudflareTunnelManager.kt` — 隧道逻辑参考
7. `app/src/main/java/com/soreverse/mcp/core/ApkMcpBridge.kt` — APK 桥接逻辑参考
8. `app/src/main/java/com/soreverse/mcp/mcp/BatchExecution.kt` — 批量执行逻辑参考

---

## 缺口 4: 配置系统（中等）

### 涉及文件对照

| 文件 | SOMCP（原始） | BunService（当前） |
|---|---|---|
| 配置存储 | `app/src/main/java/com/soreverse/mcp/core/SettingsStore.kt` (841 行, ~80 个配置项) | `app/src/main/kotlin/com/mcp/bunservice/core/config/SettingsManager.kt` (63 行, 5 个配置项) |
| 配置 UI (外观) | `app/src/main/java/com/soreverse/mcp/BasicSettingsPages.kt` (21691 行) | `app/src/main/kotlin/com/mcp/bunservice/ui/screens/SettingsScreen.kt` (23177 行) |
| 配置 UI (AI) | `app/src/main/java/com/soreverse/mcp/AiSettingsPage.kt` (17939 行) | **不存在** |
| 配置 UI (隧道) | `app/src/main/java/com/soreverse/mcp/SettingsTunnelPage.kt` (22475 行) | **不存在** |
| 配置 UI (审计) | `app/src/main/java/com/soreverse/mcp/SettingsAuditPage.kt` (7982 行) | **不存在** |
| 配置 UI (APK 桥接) | `app/src/main/java/com/soreverse/mcp/SettingsApkBridgePage.kt` (5945 行) | **不存在** |
| 配置 UI (统计) | `app/src/main/java/com/soreverse/mcp/SettingsStatsPages.kt` (9770 行) | **不存在** |
| 配置 UI (服务) | `app/src/main/java/com/soreverse/mcp/SettingsServiceConfigPage.kt` (11982 行) | **不存在** |
| 配置 UI (更新) | `app/src/main/java/com/soreverse/mcp/SettingsUpdatesPage.kt` (11598 行) | **不存在** |
| 配置 UI (Blutter) | `app/src/main/java/com/soreverse/mcp/SettingsBlutterPage.kt` (2338 行) | **不存在** |
| 配置 UI (致谢) | `app/src/main/java/com/soreverse/mcp/SettingsCreditsPage.kt` (7231 行) | **不存在** |
| 配置中心 | `app/src/main/java/com/soreverse/mcp/SettingsHub.kt` (17893 行) | **不存在** |
| 配置 UI (外观) | `app/src/main/java/com/soreverse/mcp/SettingsAppearancePage.kt` (6117 行) | **不存在** |
| 主题 | `app/src/main/java/com/soreverse/mcp/ThemeTokens.kt` (9175 行) | `app/src/main/kotlin/com/mcp/bunservice/ui/theme/` (未详细查看) |

### 缺口明细 — 按配置分组

#### 4.1 引擎限制配置（完全缺失）

| 配置项 | SOMCP (SettingsStore) | BunService | 影响 |
|---|---|---|---|
| `defaultLimit` | 10~500, 默认 80 | 无 | 工具结果条目数硬编码 |
| `stringLimit` | 10~1000, 默认 120 | 无 | 字符串搜索结果硬编码 |
| `disasmLimit` | 20~5000, 默认 240 | 无 | 反汇编指令数硬编码 |
| `disasmMaxBytes` | 256~65536, 默认 4096 | 无 | 反汇编字节上限硬编码 |
| `maxPatchBytes` | 1~65536, 默认 4096 | 无 | 补丁大小上限硬编码 |
| `hexdumpMaxBytes` | 16~4096, 默认 512 | 无 | hexdump 大小硬编码 |
| `maxRequestKb` | 64~16384, 默认 1024 | 无 | 请求体无限制 |
| `toolResultMaxChars` | 0~1000000, 默认 0 | 无 | 结果不截断 |
| `maxCompareRanges` | 10~5000, 默认 500 | 无 | diff 范围硬编码 |
| `defaultDisasmBytes` | 16~16384, 默认 256 | 无 | 默认反汇编字节硬编码 |

#### 4.2 编辑策略配置（完全缺失）

| 配置项 | SOMCP | BunService |
|---|---|---|
| `editStrictValidation` | 默认 true | 无 |
| `editCheckDeep` | 默认 true | 无 |
| `autoSnapshotBeforeEdit` | 默认 false | 无 |
| `editAutoPersist` | 默认 false | 无 |
| `maxSnapshots` | 1~100, 默认 20 | 无 (硬编码 20) |
| `maxAudits` | 10~1000, 默认 100 | 无 (硬编码 10) |

#### 4.3 构建策略配置（完全缺失）

| 配置项 | SOMCP | BunService |
|---|---|---|
| `outputConflictStrategy` | "rename" / "overwrite" | 无 (默认 rename) |
| `writePatchReport` | 默认 true | 无 (默认 true) |
| `buildCopyToWorkDir` | 默认 false | 无 |
| `maxBuildOutputs` | 10~2000, 默认 200 | 无 |
| `defaultBuildVariants` | 1~64, 默认 8 | 无 |

#### 4.4 原生后端配置（完全缺失）

| 配置项 | SOMCP | BunService |
|---|---|---|
| `nativeBackend` | "rizin" | 无 |
| `emulationEnabled` | 默认 true | 无 |
| `disasmPseudoFallback` | 默认 true | 无 |

#### 4.5 隧道配置（完全缺失）

| 配置项 | SOMCP | BunService |
|---|---|---|
| `tunnelMode` | "off" / "quick" / "named" | 无 |
| `tunnelAutoStart` | 默认 false | 无 |
| `tunnelTargetPort` | 默认 8000 | 无 |
| `tunnelNamedToken` | Cloudflare token | 无 |
| `tunnelNamedPublicUrl` | 公网 URL | 无 |
| `tunnelProtocol` | "http2" / "quic" / "auto" | 无 |
| `tunnelEdgeIpVersion` | "4" / "6" / "auto" | 无 |
| `tunnelReconnect` | 默认 true | 无 |
| `tunnelKeepAlive` | 默认 true | 无 |
| `tunnelKeepaliveIntervalSec` | 5~300, 默认 15 | 无 |
| `tunnelReconnectBackoffSec` | 1~60, 默认 5 | 无 |
| `tunnelLogLevel` | "debug" / "info" / ... | 无 |

#### 4.6 APK 桥接配置（完全缺失）

| 配置项 | SOMCP | BunService |
|---|---|---|
| `apkMcpUrl` | APK MCP 服务 URL | 无 |
| `apkMcpToken` | APK MCP token | 无 |
| `apkMcpAutoProbe` | 默认 false | 无 |
| `apkMcpMergeTools` | 默认 true | 无 |
| `apkMcpProbeTimeoutMs` | 2000~30000, 默认 8000 | 无 |

#### 4.7 AI 深度分析配置（完全缺失）

| 配置项 | SOMCP | BunService |
|---|---|---|
| `aiProvider` | "openai" / "anthropic" | 无 |
| `aiEndpoint` | 默认 `https://api.openai.com/v1` | 无 |
| `aiApiKey` | API 密钥 | 无 |
| `aiModel` | 默认 "gpt-4.1-mini" | 无 |
| `aiTemperature` | 0~2, 默认 0.2 | 无 |
| `aiMaxIterations` | 4~80, 默认 28 | 无 |
| `aiHistorySoftLimit` | 8~120, 默认 24 | 无 |
| `aiCustomHeadersJson` | 自定义请求头 | 无 |
| `aiCustomBodyJson` | 自定义请求体 | 无 |
| `aiSystemPrompt` | AI 系统提示词 | 无 |

#### 4.8 工具曝光与治理配置（完全缺失）

| 配置项 | SOMCP | BunService |
|---|---|---|
| `leanTools` | 默认 true | 无 |
| `adaptiveLeanTools` | 默认 true | 无 |
| `includeCategoryInSchema` | 默认 true | 无 |
| `disabledTools` | 逗号分隔黑名单 | 无 |
| `collectToolStats` | 默认 true | 无 |
| `toolStatsPersist` | 默认 true | 无 |
| `maxConcurrentTools` | 1~16, 默认 1 | 无 |
| `toolCallRateLimitPerMin` | 0~60000, 默认 0 | 无 |

#### 4.9 工作目录 (SAF) 配置（完全缺失）

| 配置项 | SOMCP | BunService |
|---|---|---|
| `treeUri` | SAF tree URI | 无 |
| `useDefaultWorkDir` | 无 SAF 时允许启动 | 无 |
| `defaultWorkDirPath` | 默认路径提示 | 无 |

#### 4.10 配置操作 API（完全缺失）

| 能力 | SOMCP (SettingsStore) | BunService (SettingsManager) |
|---|---|---|
| `snapshot()` | 结构化 JSON 快照 (appearance/service/engine/tunnel/apkBridge/ai), 支持 maskSecrets | 无 |
| `applyPatch()` | 嵌套对象或 flat key 批量设置, 支持 allowSecrets / allowSecurityFields | 无 |
| `schema()` | 返回枚举值/类型提示 JSON | 无 |
| `resetAccessToken()` | SecureRandom 生成 36 字符 token | 无 |

### 需修改的 BunService 文件

1. `app/src/main/kotlin/com/mcp/bunservice/core/config/SettingsManager.kt` — 从 5 项扩展到完整配置项
2. `app/src/main/kotlin/com/mcp/bunservice/ui/AppViewModel.kt` — 增加新配置项的 ViewModel 暴露

---

## 缺口 5: Unidbg 模拟细化工具（中等）

### 涉及文件对照

| 文件 | SOMCP（原始） | BunService（当前） |
|---|---|---|
| Unidbg 批量运行器 | `app/src/main/java/com/soreverse/mcp/mcp/UnidbgBatchRunner.kt` (86 行) | **不存在** |
| Unidbg 模拟器 | `app/src/main/java/com/soreverse/mcp/engine/UnidbgEmulator.kt` (59999 行) | **不存在** |
| Unidbg 后端运行时 | `app/src/main/java/com/soreverse/mcp/engine/EngineRuntimeBackendUnidbg.kt` (33570 行) | **不存在** |
| Flutter Blutter | `app/src/main/java/com/soreverse/mcp/engine/BlutterCoordinator.kt` (8441 行) | **不存在** |
| Blutter 后端 | `app/src/main/java/com/soreverse/mcp/engine/BlutterEmbeddedBackend.kt` (10243 行) | **不存在** |
| Blutter 结果存储 | `app/src/main/java/com/soreverse/mcp/engine/BlutterResultStore.kt` (6408 行) | **不存在** |
| Blutter 注册表 | `app/src/main/java/com/soreverse/mcp/engine/BlutterRunnerRegistry.kt` (4622 行) | **不存在** |
| Blutter 服务 | `app/src/main/java/com/soreverse/mcp/blutter/BlutterRunnerService.kt` | **不存在** |
| Blutter 原生桥接 | `app/src/main/java/com/soreverse/mcp/blutter/NativeBlutterBridge.kt` | **不存在** |
| Blutter AIDL | `app/src/main/aidl/com/soreverse/mcp/blutter/IBlutterRunner.aidl` | **不存在** |
| Blutter AIDL 回调 | `app/src/main/aidl/com/soreverse/mcp/blutter/IBlutterRunnerCallback.aidl` | **不存在** |
| Blutter assets | `app/src/main/assets/blutter/` | **不存在** |
| Flutter 检查器 | `app/src/main/java/com/soreverse/mcp/engine/FlutterArtifactInspector.kt` (15617 行) | **不存在** |
| Flutter 模型 | `app/src/main/java/com/soreverse/mcp/engine/FlutterModels.kt` (1302 行) | **不存在** |
| EmulateCall 引擎 | `app/src/main/java/com/soreverse/mcp/engine/EngineRuntimeBackendUnidbg.kt` 内 emulate() | `app/src/main/kotlin/com/mcp/bunservice/engine/EmulateCallEngine.kt` (4930 行, 占位实现) |
| EmulateDump 引擎 | 同上 dumpMemory() | `app/src/main/kotlin/com/mcp/bunservice/engine/EmulateDumpEngine.kt` (4079 行, 占位实现) |
| Unidbg API 网关 | `ToolCatalog.kt` 第 520-541 行 | `app/src/main/kotlin/com/mcp/bunservice/engine/UnidbgApiEngine.kt` (138 行, 占位实现) |
| 工具目录注册 | `ToolCatalog.kt` 第 961 行 `unidbgSession, unidbgMemory, unidbgDebug, unidbgBatch` | **不存在的工具** |

### 缺口明细

#### 5.1 `unidbg_session` 工具（完全缺失）

| action | SOMCP 功能 | BunService |
|---|---|---|
| `open` | 创建 Unidbg 模拟器会话, callJniOnLoad | 不存在 |
| `list` | 列出活跃会话 | 不存在 |
| `close` | 关闭会话 | 不存在 |
| `call` | 按符号名调用函数 | 不存在 |
| `call_address` | 按地址调用函数 | 不存在 |
| `dump` | 内存转储 | 不存在 |
| `modules` | 已加载模块列表 | 不存在 |
| `exports` | 模块导出列表 | 不存在 |
| `registers` | 寄存器快照 | 不存在 |
| `memory_maps` | 内存映射列表 | 不存在 |

#### 5.2 `unidbg_memory` 工具（完全缺失）

| action | SOMCP 功能 | BunService |
|---|---|---|
| `map` | 映射内存区域 | 不存在 |
| `read` | 读取内存 | 不存在 |
| `write` | 写入内存 | 不存在 |
| `protect` | 修改内存保护属性 | 不存在 |
| `unmap` | 取消映射 | 不存在 |
| `maps` | 内存映射列表 | 不存在 |

#### 5.3 `unidbg_debug` 工具（完全缺失）

| action | SOMCP 功能 | BunService |
|---|---|---|
| `trace_code` | 代码追踪 | 不存在 |
| `trace_start` | 开始追踪 | 不存在 |
| `trace_events` | 查询追踪事件 (分页) | 不存在 |
| `trace_stop` | 停止追踪 | 不存在 |
| `trace_clear` | 清除追踪 | 不存在 |
| `hook_start` | 安装钩子 | 不存在 |
| `hook_list` | 列出钩子 | 不存在 |
| `hook_stop` | 移除钩子 | 不存在 |
| `breakpoint_add` | 添加断点 | 不存在 |
| `breakpoint_remove` | 移除断点 | 不存在 |
| `status` | 调试器状态 | 不存在 |
| `single_step` | 单步执行 | 不存在 |
| `stop` | 停止模拟 | 不存在 |
| `debugger_plan` | 调试计划模板 | 不存在 |
| `trace_plan` | 追踪计划模板 | 不存在 |
| `breakpoints_plan` | 断点计划模板 | 不存在 |

#### 5.4 `unidbg_batch` 工具（完全缺失）

| 能力 | SOMCP | BunService |
|---|---|---|
| 串行管道 | `UnidbgBatchRunner.run()` — 步骤串行执行 | 不存在 |
| 模板替换 | `${key.path}` 正则替换 | 不存在 |
| stopOnError | 步骤失败时中止 | 不存在 |
| maxSteps | 最大步骤数 (1~100) | 不存在 |

#### 5.5 `flutter_blutter` 工具（完全缺失）

| action | SOMCP 功能 | BunService |
|---|---|---|
| `inspect` | 识别 Flutter APK, 提取版本指纹 | 不存在 |
| `analyze` | 使用内置 Runner 执行 Blutter 分析 | 不存在 |
| `status` | 查询分析任务状态 | 不存在 |
| `result` | 获取分析结果 (分页: libraries/classes/functions/objects) | 不存在 |
| `cancel` | 取消分析任务 | 不存在 |
| `packages` | 获取 Dart packages | 不存在 |
| `prune` | 清理缓存结果 | 不存在 |

### 需新建的 BunService 文件

1. `app/src/main/kotlin/com/mcp/bunservice/engine/UnidbgSessionEngine.kt`
2. `app/src/main/kotlin/com/mcp/bunservice/engine/UnidbgMemoryEngine.kt`
3. `app/src/main/kotlin/com/mcp/bunservice/engine/UnidbgDebugEngine.kt`
4. `app/src/main/kotlin/com/mcp/bunservice/engine/UnidbgBatchEngine.kt`
5. `app/src/main/kotlin/com/mcp/bunservice/engine/FlutterBlutterEngine.kt`

### 需修改的 BunService 文件

6. `app/src/main/kotlin/com/mcp/bunservice/tools/ToolRegistry.kt` — 注册 5 个新工具
7. `app/src/main/kotlin/com/mcp/bunservice/engine/EmulateCallEngine.kt` — 需对接真实 Unidbg 后端
8. `app/src/main/kotlin/com/mcp/bunservice/engine/EmulateDumpEngine.kt` — 需对接真实 Unidbg 后端

---

## 缺口 6: 核心基础设施（中等）

### 涉及文件对照

| 模块 | SOMCP（原始） | BunService（当前） |
|---|---|---|
| 工具统计 | `app/src/main/java/com/soreverse/mcp/core/ToolStats.kt` (173 行) | `app/src/main/kotlin/com/mcp/bunservice/core/log/ToolCallLogger.kt` (112 行, 仅日志) |
| 隧道管理器 | `app/src/main/java/com/soreverse/mcp/core/CloudflareTunnelManager.kt` (732 行) | **不存在** |
| APK MCP 桥接 | `app/src/main/java/com/soreverse/mcp/core/ApkMcpBridge.kt` (308 行) | **不存在** |
| 崩溃报告器 | `app/src/main/java/com/soreverse/mcp/core/CrashReporter.kt` (166 行) | **不存在** |
| 崩溃报告 Activity | `app/src/main/java/com/soreverse/mcp/CrashReportActivity.kt` (5916 行) | **不存在** |
| AI 深度分析 | `app/src/main/java/com/soreverse/mcp/core/DeepAnalysisService.kt` (403 行) | **不存在** |
| AI 报告存储 | `app/src/main/java/com/soreverse/mcp/core/DeepReportStore.kt` (1609 行) | **不存在** |
| AI Agent 引擎 | `app/src/main/java/com/soreverse/mcp/core/RikkaAgentEngine.kt` (20007 行) | **不存在** |
| GitHub 更新 | `app/src/main/java/com/soreverse/mcp/core/GitHubUpdateManager.kt` (21034 行) | **不存在** |
| 更新下载状态 | `app/src/main/java/com/soreverse/mcp/UpdateDownloadStatus.kt` (5229 行) | **不存在** |
| 完整性保护 | `app/src/main/java/com/soreverse/mcp/core/IntegrityGuard.kt` (5392 行) | **不存在** |
| 原生引擎管理 | `app/src/main/java/com/soreverse/mcp/nativecore/NativeEngine.kt` (12848 行) | **不存在** |
| 引擎运行时核心 | `app/src/main/java/com/soreverse/mcp/engine/EngineRuntime.kt` (3841 行) | **不存在** |
| LIEF 引擎 | `app/src/main/java/com/soreverse/mcp/engine/LiefEngine.kt` (17228 行) | **不存在** |
| Rizin 后端 | `app/src/main/java/com/soreverse/mcp/engine/EngineRuntimeBackendRizin.kt` (44722 行) | **不存在** |
| LIEF 后端 | `app/src/main/java/com/soreverse/mcp/engine/EngineRuntimeBackendLief.kt` (26085 行) | **不存在** |
| 持久化存储 | `app/src/main/java/com/soreverse/mcp/engine/Storage.kt` (13754 行) | **不存在** |
| 分页存储 | `app/src/main/java/com/soreverse/mcp/engine/PageStore.kt` (1405 行) | **不存在** |
| 搜索缓存 | `app/src/main/java/com/soreverse/mcp/engine/ScanCacheStore.kt` (6297 行) | **不存在** |
| 补丁字节工具 | `app/src/main/java/com/soreverse/mcp/engine/PatchByteUtils.kt` (2316 行) | **不存在** |
| ELF 概览构建器 | `app/src/main/java/com/soreverse/mcp/engine/ElfOverviewBuilder.kt` (32194 行) | **不存在** |
| ELF 模型 | `app/src/main/java/com/soreverse/mcp/engine/ElfModels.kt` (2040 行) | **不存在** |
| ELF 节区解析 | `app/src/main/java/com/soreverse/mcp/engine/ElfSectionResolver.kt` (969 行) | **不存在** |
| 引擎 JSON | `app/src/main/java/com/soreverse/mcp/engine/EngineJson.kt` (4236 行) | **不存在** |
| 引擎模型 | `app/src/main/java/com/soreverse/mcp/engine/EngineModels.kt` (1926 行) | **不存在** |
| 定位器解析 | `app/src/main/java/com/soreverse/mcp/engine/LocatorParser.kt` (1105 行) | **不存在** |
| 原生 SO 引擎 | `app/src/main/java/com/soreverse/mcp/engine/NativeSoEngine.kt` (11628 行) | **不存在** |
| XAnSo 引擎 | `app/src/main/java/com/soreverse/mcp/engine/XAnSoEngine.kt` (1033 行) | **不存在** |
| APK 分析器 | `app/src/main/java/com/soreverse/mcp/engine/ApkAnalyzer.kt` (6351 行) | (内联于 WorkspaceManager.kt) |
| 开机接收器 | `app/src/main/java/com/soreverse/mcp/service/BootReceiver.kt` (1206 行) | **不存在** |
| 应用入口 | `app/src/main/java/com/soreverse/mcp/SoReverseApplication.kt` (1037 行) | `app/src/main/kotlin/com/mcp/bunservice/BunApp.kt` (25 行) |
| 日志 | `app/src/main/java/com/soreverse/mcp/core/AppLog.kt` (3156 行) | (使用 android.util.Log) |
| 网络检查器 | `app/src/main/java/com/soreverse/mcp/core/NetworkInspector.kt` (2873 行) | **不存在** |
| 公网可达性 | `app/src/main/java/com/soreverse/mcp/core/PublicReachability.kt` (1610 行) | **不存在** |
| 来源标记 | `app/src/main/java/com/soreverse/mcp/core/Provenance.kt` (2609 行) | **不存在** |
| 下载镜像策略 | `app/src/main/java/com/soreverse/mcp/core/DownloadMirrorPolicy.kt` (958 行) | **不存在** |
| Hex 编解码 | `app/src/main/java/com/soreverse/mcp/core/HexCodec.kt` (723 行) | (内联于 EditSessionManager) |
| JSON 工具 | `app/src/main/java/com/soreverse/mcp/core/JsonUtil.kt` (1816 行) | **不存在** |
| HTTP 头安全 | `app/src/main/java/com/soreverse/mcp/core/HttpHeaderSafety.kt` (711 行) | **不存在** |
| OkHttp 扩展 | `app/src/main/java/com/soreverse/mcp/core/OkHttpAwait.kt` (779 行) | **不存在** |
| 反汇编游标编解码 | `app/src/main/java/com/soreverse/mcp/engine/DisasmCursorCodec.kt` (1451 行) | **不存在** |
| 引擎提供者 | `app/src/main/java/com/soreverse/mcp/core/EngineProvider.kt` (672 行) | **不存在** |

### 缺口明细

| 模块 | SOMCP 功能 | BunService 现状 | 差距描述 |
|---|---|---|---|
| `ToolStats` | 每工具 calls/ok/failed/avgMs/maxMs/lastError，持久化到 JSON，自适应 lean 工具集 | `ToolCallLogger` 仅按天 JSONL 日志，无统计聚合 | 缺少统计聚合与自适应 |
| `CloudflareTunnelManager` | 732 行，quick/named 模式，cloudflared 进程管理，健康探测，自动重连，统计 | 完全缺失 | 无法公网暴露 |
| `ApkMcpBridge` | 308 行，远程 MCP 工具发现/合并/转发，健康监控 | 完全缺失 | 无 APK 桥接 |
| `CrashReporter` | 166 行，独立 `:crash` 进程，原子写报告，CrashReportActivity | 完全缺失 | 无崩溃捕获 |
| `DeepAnalysisService` | 403 行，AI 驱动的自动化逆向分析，流式事件 | 完全缺失 | 无 AI 分析 |
| `RikkaAgentEngine` | 20007 行，AI Agent 引擎 | 完全缺失 | 无 AI Agent |
| `GitHubUpdateManager` | 21034 行，应用内更新 | 完全缺失 | 无更新检查 |
| `IntegrityGuard` | 5392 行，完整性校验 | 完全缺失 | 无完整性保护 |
| `NativeEngine` | 12848 行，原生后端选择/加载 | 完全缺失 | 无原生后端管理 |
| `Storage` / `PageStore` / `ScanCacheStore` | 持久化存储 + 分页缓存 + 搜索缓存 | 完全缺失 | 无缓存层 |
| `BootReceiver` | 开机自启 | 完全缺失 | 无开机自启 |
| `Provenance` | 来源标记 (git commit / build time / version) | 完全缺失 | 无来源信息 |

### 需新建的 BunService 文件

1. `app/src/main/kotlin/com/mcp/bunservice/core/ToolStats.kt` — 工具统计（参考 SOMCP `ToolStats.kt`）
2. `app/src/main/kotlin/com/mcp/bunservice/core/Provenance.kt` — 来源标记（参考 SOMCP `Provenance.kt`）
3. `app/src/main/kotlin/com/mcp/bunservice/core/CrashReporter.kt` — 崩溃报告（参考 SOMCP `CrashReporter.kt`）
4. `app/src/main/kotlin/com/mcp/bunservice/core/BootReceiver.kt` — 开机自启（参考 SOMCP `BootReceiver.kt`）

### 需修改的 BunService 文件

5. `app/src/main/kotlin/com/mcp/bunservice/core/log/ToolCallLogger.kt` — 增加统计聚合能力或被 ToolStats 替代
6. `app/src/main/kotlin/com/mcp/bunservice/BunApp.kt` — 安装 CrashReporter / 初始化 ToolStats / Provenance
7. `app/src/main/AndroidManifest.xml` — 注册 BootReceiver

---

## 缺口 7: 批量执行与分页（中等）

### 涉及文件对照

| 文件 | SOMCP（原始） | BunService（当前） |
|---|---|---|
| 批量执行器 | `app/src/main/java/com/soreverse/mcp/mcp/BatchExecution.kt` (164 行) | **不存在** |
| 批量模板解析器 | `BatchExecution.kt` 内 `BatchTemplateResolver` (103 行) | **不存在** |
| Unidbg 批量运行器 | `app/src/main/java/com/soreverse/mcp/mcp/UnidbgBatchRunner.kt` (86 行) | **不存在** |
| 分页存储 | `app/src/main/java/com/soreverse/mcp/engine/PageStore.kt` (1405 行) | **不存在** |
| 引擎运行时读取 (分页) | `app/src/main/java/com/soreverse/mcp/engine/EngineRuntimeRead.kt` (54405 行, 含 cursor 分页) | **不存在** (BunService 引擎无分页) |
| 服务器 batch 分发 | `McpHttpServer.kt` 内 `batchTool()` / `ensureBatchSnapshot()` / `rollbackBatchSnapshots()` / `releaseBatchSnapshots()` | **不存在** |
| 工具目录 (batch schema) | `ToolContracts.kt` 内 `batchStepsSchema()` | **不存在** |
| 工具目录 (meta_info batch) | `ToolCatalog.kt` 第 943 行 `"batch" -> hooked.batchHook(args)` | **不存在** |
| 工具目录 (meta_info continue) | `ToolCatalog.kt` 第 944 行 `"continue" -> hooked.continueHook(args.str("cursor"))` | **不存在** |

### 缺口明细

| 能力 | SOMCP 实现 | BunService 现状 | 差距描述 |
|---|---|---|---|
| 串行管道执行 | `BatchExecutor.execute()` — 步骤串行执行，每步可引用前步结果 | 不存在 | 无法一条 MCP 调用串行执行多步 |
| 模板替换 | `BatchTemplateResolver.substitute()` — `${key.path}` 正则替换，支持 JSON 路径 | 不存在 | 无法在步骤间传递结果 |
| Transactional 快照 | `ensureBatchSnapshot()` — 编辑会话自动快照 | 不存在 | 批量编辑无事务保护 |
| Transactional 回滚 | `rollbackBatchSnapshots()` — 失败时自动回滚 | 不存在 | 批量编辑失败无法自动恢复 |
| 快照释放 | `releaseBatchSnapshots()` — 成功后释放快照 | 不存在 | — |
| stopOnError | 步骤失败时中止管道 | 不存在 | — |
| maxSteps | 最大步骤数 (1~50) | 不存在 | — |
| 分页续传 | `continuePage(cursor)` — 统一分页机制 | 不存在 | 大结果无法续传 |
| 分页存储 | `PageStore` — 按页缓存结果 | 不存在 | — |
| 搜索缓存 | `ScanCacheStore` — 搜索结果缓存 | 不存在 | — |

### 需新建的 BunService 文件

1. `app/src/main/kotlin/com/mcp/bunservice/core/BatchExecutor.kt` — 批量执行器 + 模板解析器（参考 SOMCP `BatchExecution.kt`）
2. `app/src/main/kotlin/com/mcp/bunservice/core/PageStore.kt` — 分页存储（参考 SOMCP `PageStore.kt`）

### 需修改的 BunService 文件

3. `app/src/main/kotlin/com/mcp/bunservice/engine/MetaInfoEngine.kt` — （缺口 3 新建的文件中）实现 batch/continue action
4. `app/src/main/kotlin/com/mcp/bunservice/core/server/McpServer.kt` — 在 dispatch 中增加 batch 分发

---

## 附录: 完整文件清单

### A. SOMCP 项目关键文件（原始项目）

```
SOMCP-main/
├── app/src/main/java/com/soreverse/mcp/
│   ├── mcp/
│   │   ├── McpHttpServer.kt              # MCP HTTP 服务器 (770 行)
│   │   ├── ToolCatalog.kt                # 工具目录 (989 行, 39 个工具)
│   │   ├── ToolCatalogRegistry.kt        # 工具注册表 (34 行)
│   │   ├── ToolCatalogPresentation.kt    # 工具展示 (3327 行)
│   │   ├── ToolContracts.kt             # 工具契约/HookedContext (119 行)
│   │   ├── ToolHandler.kt               # 工具处理器接口 (55 行)
│   │   ├── BatchExecution.kt            # 批量执行器 (164 行)
│   │   └── UnidbgBatchRunner.kt         # Unidbg 批量 (86 行)
│   ├── core/
│   │   ├── SettingsStore.kt             # 配置存储 (841 行, ~80 配置项)
│   │   ├── ToolStats.kt                 # 工具统计 (173 行)
│   │   ├── CloudflareTunnelManager.kt   # 隧道管理 (732 行)
│   │   ├── ApkMcpBridge.kt             # APK 桥接 (308 行)
│   │   ├── CrashReporter.kt            # 崩溃报告 (166 行)
│   │   ├── DeepAnalysisService.kt      # AI 深度分析 (403 行)
│   │   ├── DeepReportStore.kt          # AI 报告存储 (1609 行)
│   │   ├── RikkaAgentEngine.kt         # AI Agent 引擎 (20007 行)
│   │   ├── GitHubUpdateManager.kt      # GitHub 更新 (21034 行)
│   │   ├── IntegrityGuard.kt           # 完整性保护 (5392 行)
│   │   ├── Provenance.kt              # 来源标记 (2609 行)
│   │   ├── AppLog.kt                  # 日志 (3156 行)
│   │   ├── NetworkInspector.kt        # 网络检查 (2873 行)
│   │   ├── PublicReachability.kt      # 公网可达性 (1610 行)
│   │   ├── DownloadMirrorPolicy.kt    # 下载镜像 (958 行)
│   │   ├── HexCodec.kt               # Hex 编解码 (723 行)
│   │   ├── JsonUtil.kt               # JSON 工具 (1816 行)
│   │   ├── HttpHeaderSafety.kt       # HTTP 头安全 (711 行)
│   │   ├── OkHttpAwait.kt           # OkHttp 扩展 (779 行)
│   │   └── EngineProvider.kt        # 引擎提供者 (672 行)
│   ├── engine/
│   │   ├── EngineRuntime.kt          # 引擎运行时核心 (3841 行)
│   │   ├── EngineRuntimeBackendRizin.kt  # Rizin 后端 (44722 行)
│   │   ├── EngineRuntimeBackendLief.kt   # LIEF 后端 (26085 行)
│   │   ├── EngineRuntimeBackendUnidbg.kt # Unidbg 后端 (33570 行)
│   │   ├── EngineRuntimeRead.kt      # 读取操作 (54405 行)
│   │   ├── EngineRuntimeEditPatch.kt  # 编辑补丁 (22046 行)
│   │   ├── EngineRuntimeEditSession.kt # 编辑会话 (14231 行)
│   │   ├── EngineRuntimeBuild.kt     # 构建 (11490 行)
│   │   ├── EngineRuntimeReports.kt   # 报告 (15825 行)
│   │   ├── EngineRuntimeSources.kt   # 源码 (23438 行)
│   │   ├── UnidbgEmulator.kt        # Unidbg 模拟器 (59999 行)
│   │   ├── LiefEngine.kt            # LIEF 引擎 (17228 行)
│   │   ├── NativeSoEngine.kt        # 原生 SO 引擎 (11628 行)
│   │   ├── ElfParser.kt            # ELF 解析器 (9456 行)
│   │   ├── ElfOverviewBuilder.kt    # ELF 概览 (32194 行)
│   │   ├── Storage.kt              # 持久化存储 (13754 行)
│   │   ├── PageStore.kt            # 分页存储 (1405 行)
│   │   ├── ScanCacheStore.kt       # 搜索缓存 (6297 行)
│   │   ├── PatchByteUtils.kt       # 补丁字节工具 (2316 行)
│   │   ├── BlutterCoordinator.kt   # Blutter 协调器 (8441 行)
│   │   ├── BlutterEmbeddedBackend.kt # Blutter 后端 (10243 行)
│   │   ├── BlutterResultStore.kt   # Blutter 结果 (6408 行)
│   │   ├── BlutterRunnerRegistry.kt # Blutter 注册 (4622 行)
│   │   ├── FlutterArtifactInspector.kt # Flutter 检查 (15617 行)
│   │   ├── ApkAnalyzer.kt          # APK 分析器 (6351 行)
│   │   └── ... (其他引擎文件)
│   ├── nativecore/
│   │   └── NativeEngine.kt          # 原生引擎管理 (12848 行)
│   ├── service/
│   │   ├── McpForegroundService.kt  # 前台服务 (21302 行)
│   │   └── BootReceiver.kt         # 开机接收器 (1206 行)
│   ├── SoReverseApplication.kt      # 应用入口 (1037 行)
│   ├── MainActivity.kt             # 主界面 (30288 行)
│   └── ... (UI/Settings 文件)
├── app/src/main/aidl/com/soreverse/mcp/blutter/
│   ├── IBlutterRunner.aidl
│   └── IBlutterRunnerCallback.aidl
└── app/src/main/assets/blutter/
    └── ... (Blutter 运行时资源)
```

### B. BunService 项目关键文件（当前项目）

```
BunService/
├── app/src/main/kotlin/com/mcp/bunservice/
│   ├── BunApp.kt                        # 应用入口 (25 行)
│   ├── MainActivity.kt                  # 主界面 (7287 行)
│   ├── core/
│   │   ├── config/
│   │   │   └── SettingsManager.kt       # 配置管理 (63 行, 5 配置项)
│   │   ├── server/
│   │   │   ├── McpServer.kt            # MCP 服务器 (202 行)
│   │   │   ├── McpModels.kt            # MCP 数据模型 (73 行)
│   │   │   └── ServerManager.kt        # 服务器管理 (53 行)
│   │   ├── service/
│   │   │   └── McpService.kt           # 前台服务 (107 行)
│   │   └── log/
│   │       └── ToolCallLogger.kt       # 工具日志 (112 行)
│   ├── engine/
│   │   ├── ToolEngine.kt              # 工具引擎接口 (10 行)
│   │   ├── FileUtils.kt               # 文件工具 (395 行)
│   │   ├── ElfParser.kt               # ELF 解析器 (662 行)
│   │   ├── WorkspaceManager.kt        # 工作区管理 (185 行)
│   │   ├── edit/
│   │   │   └── EditSessionManager.kt   # 编辑会话管理 (552 行)
│   │   ├── [43 个工具引擎文件]          # 各工具引擎
│   │   └── ...
│   ├── tools/
│   │   └── ToolRegistry.kt            # 工具注册表 (163 行, 43 个工具)
│   └── ui/
│       ├── AppViewModel.kt            # ViewModel (102 行)
│       ├── screens/
│       │   ├── ServerScreen.kt
│       │   ├── SettingsScreen.kt
│       │   ├── ToolsScreen.kt
│       │   └── LogScreen.kt
│       ├── components/
│       │   ├── AppIcons.kt
│       │   └── SettingsComponents.kt
│       └── theme/
│           └── ...
└── app/src/main/
    └── AndroidManifest.xml
```

### C. 缺口与文件映射总表

| 缺口 | SOMCP 源文件 | BunService 需修改/新建文件 |
|---|---|---|
| 1. MCP 协议层 | `McpHttpServer.kt` | **修改** `McpServer.kt`, `McpModels.kt` |
| 2. 服务器安全 | `McpHttpServer.kt`, `SettingsStore.kt`, `ToolCatalog.kt`, `ToolStats.kt`, `ToolCatalogRegistry.kt` | **修改** `McpServer.kt`, `SettingsManager.kt`, `ToolRegistry.kt`, `ToolEngine.kt` |
| 3. 系统控制/元信息工具 | `ToolCatalog.kt`, `ToolContracts.kt`, `BatchExecution.kt`, `CloudflareTunnelManager.kt`, `ApkMcpBridge.kt` | **新建** `SystemControlEngine.kt`, `AppConfigEngine.kt`, `MetaInfoEngine.kt`; **修改** `ToolRegistry.kt`, `McpServer.kt` |
| 4. 配置系统 | `SettingsStore.kt`, `BasicSettingsPages.kt`, `AiSettingsPage.kt`, `SettingsTunnelPage.kt`, `SettingsAuditPage.kt`, `SettingsApkBridgePage.kt`, `SettingsStatsPages.kt`, `SettingsServiceConfigPage.kt`, `SettingsUpdatesPage.kt`, `SettingsBlutterPage.kt`, `SettingsHub.kt`, `SettingsAppearancePage.kt`, `SettingsCreditsPage.kt` | **修改** `SettingsManager.kt`, `AppViewModel.kt` |
| 5. Unidbg 细化工具 | `UnidbgBatchRunner.kt`, `UnidbgEmulator.kt`, `EngineRuntimeBackendUnidbg.kt`, `BlutterCoordinator.kt`, `BlutterEmbeddedBackend.kt`, `BlutterResultStore.kt`, `BlutterRunnerRegistry.kt`, `FlutterArtifactInspector.kt`, `FlutterModels.kt`, `BlutterRunnerService.kt`, `NativeBlutterBridge.kt`, AIDL, assets | **新建** `UnidbgSessionEngine.kt`, `UnidbgMemoryEngine.kt`, `UnidbgDebugEngine.kt`, `UnidbgBatchEngine.kt`, `FlutterBlutterEngine.kt`; **修改** `ToolRegistry.kt`, `EmulateCallEngine.kt`, `EmulateDumpEngine.kt` |
| 6. 核心基础设施 | `ToolStats.kt`, `CloudflareTunnelManager.kt`, `ApkMcpBridge.kt`, `CrashReporter.kt`, `DeepAnalysisService.kt`, `DeepReportStore.kt`, `RikkaAgentEngine.kt`, `GitHubUpdateManager.kt`, `IntegrityGuard.kt`, `NativeEngine.kt`, `EngineRuntime.kt`, `LiefEngine.kt`, `EngineRuntimeBackendRizin.kt`, `EngineRuntimeBackendLief.kt`, `Storage.kt`, `PageStore.kt`, `ScanCacheStore.kt`, `BootReceiver.kt`, `Provenance.kt`, + 其他 15 个工具/模块文件 | **新建** `ToolStats.kt`, `Provenance.kt`, `CrashReporter.kt`, `BootReceiver.kt`; **修改** `ToolCallLogger.kt`, `BunApp.kt`, `AndroidManifest.xml` |
| 7. 批量执行与分页 | `BatchExecution.kt`, `UnidbgBatchRunner.kt`, `PageStore.kt`, `EngineRuntimeRead.kt`, `McpHttpServer.kt` (batch 方法), `ToolContracts.kt` (batchStepsSchema), `ToolCatalog.kt` (batch/continue) | **新建** `BatchExecutor.kt`, `PageStore.kt`; **修改** `MetaInfoEngine.kt`, `McpServer.kt` |

---

## 实施优先级建议

| 优先级 | 缺口 | 预计工作量 | 依赖关系 |
|---|---|---|---|
| P0 | 缺口 1: MCP 协议层 | 中 | 无 |
| P0 | 缺口 2: 服务器安全与治理 | 中 | 依赖缺口 4 (配置项) |
| P1 | 缺口 3: 系统控制/元信息工具 | 大 | 依赖缺口 2 (安全)、缺口 4 (配置)、缺口 7 (批量) |
| P1 | 缺口 4: 配置系统 | 中 | 无 |
| P2 | 缺口 7: 批量执行与分页 | 中 | 依赖缺口 3 (meta_info) |
| P2 | 缺口 6: 核心基础设施 | 大 | 部分依赖缺口 4 (配置) |
| P3 | 缺口 5: Unidbg 细化工具 | 大 | 依赖原生后端 (缺口 6) |
