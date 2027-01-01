# Agent 与 Go 插件体验跟踪

## 2027-01-02 · 2.3.51+1 发布准备与本轮 4 项修复合入本地 main（待推送与 CI 验证）

- **AGY orchestrator opaque ID 统一识别（`task_6155c599075c`，3 user / 20 assistant，合并 `048ec2cf4d` / 分支 `e8b45ee4d9`，5 文件 +204/-9）**：`AgentController` 新增 `knownPair`/`catalogPair`，统一复用 `isAgyOrchestrator(id, label)` 从当前/已保存模型列表与 AGY catalog 识别 orchestrator，覆盖 ACP 通用 label + catalog 中带 orchestrator label 的 opaque ID；配对模型不再单独恢复旧 effort；`AgentChatDefaultsStore.agyOrchestratorChoices` 改用同一识别函数，`picks()` 补读 `models`。回归：`AgentControllerTest`、`AgentChatDefaultsStoreTest`、`AgentSettingsLogicTest`。
- **picker 新会话语义与 NativeConversations 首读重试（`task_2129590faec7`，2 user / 30 assistant，合并 `5441f8e9e5` / 分支 `9d367d3333`，7 文件 +167/-34）**：`AgentRouteEntry.enter` 改以显式 `newChat` 授权，普通 picker 选择只切换当前引擎不新建；`SelectedBackend.newChat`、`EnginePickerRequest` 与 `ChatEngineChoice` 防止重复点选撤销/误建；`NativeConversations` 抽屉可见性按 `pageCurrent()` 门控，新增 `initialDrawerLive` 让首读 `live()` 共享同一 `HostRead` 预算（`list()` 保持共享异步探测）。回归：`AgentInitialSessionTest`、`ChatHomeShellModelTest`、`ChatHostModelTest`。
- **剩余设置页与 shell 页面首读重试（`task_e296da0a342a`，2 user / 48 assistant，合并 `bfb9fcc673` / 分支 `f85e424524`，22 文件 +452/-97）**：`AgentSettingsLogic` 增加 `pageCurrent`/`leavePage`/`leaveAgyDetail`，对 `list`、`settings`、`agySettings`、`agyModels` 使用 `readWhenReady` 并校验页面仍当前；`Cordis`、`PluginMarket`、`MarketDetails`、`ChannelSettings`、`DevicesPage`、`EngineSettings`、`ProviderSettings`、`SessionLibrary`、`WorkspaceBrowser`、`ShareScreen`、`BotPage` 等首读统一接入重试/离开页面后丢弃结果。新增 `PageReadRetryTest.kt`、`ShellPageReadRetryTest.kt`，扩展 `CordisTest`、`EngineSettingsLogicTest`、`SessionLibraryLogicTest`。
- **2.3.51+1 发布准备（`task_b57ef2f21c25`，4 user / 18 assistant，合并 `5fb4ff8e57` / 分支 `cb2f340356`，3 文件 +46/-34）**：版本升至 `2.3.51+1`（`app/pubspec.yaml`、`app/lib/state/app_info.dart`）；`RELEASE_NOTES.md` 重写，第一行严格为 `# DSH Pocket 2.3.51+1 `（CI 校验所需尾随空格），覆盖 P2-28 A/B、插件页 P1、Pi RPC 运行时与模型、6 项修复 C/A/D/B、本轮首读重试与 picker/AGY 修复、已知限制与升级注意，全文不含「开发中」「未发布」。
- **验证与后续**：`python -I app/tool/l10n_merge.py --check` 通过（122 parts, 9279 keys）；手机未运行 Kotlin/Android/Flutter/Dart 构建或测试，全部**待 CI 验证**；未推送、发布或安装。推送后重点核对 CI 全绿与 `v2.3.51+1` 发布资产；长期未完项继续跟踪 Pi 新会话 400、ACP 图片回放、旧会话恢复与真机复核。

## 2027-01-02 · 6 项问题修复合入本地 main（思维翻译 / AGY orchestrator / 会话切换 / 切换 Agent / 当前目录新建 / 启动等待与首读重试，待 CI 验证）

- **C（`task_61750c7060c0`，3 user / 23 assistant，合并 `ebf9effaa3` / `42d211da0a`，4 文件 +313/-36）**：翻译入口未启用（无端点/404/网关 `unavailable`/`unsupported`/relay `METHOD_NOT_ALLOWED`）此前被当作普通失败并显示「无法翻译/重试」。`ReasoningTranslation.kt` 新增 `TranslationEndpointAbsent` 与 `DshException.isAbsent`（严格 endpoint 匹配，不接受 `method-not-found`），`request()` 先校验 `allowsEndpoint`，`limits()` 用 `readWhenReady(current)` 有界重试并对 absent/传输/协议/502..504 安静降级、403/auth 继续抛出；`ReasoningBody.kt` 区分 `probeFailed` 与 `translationFailed`，点击入口 `attempt++`，翻译中 absent 安静隐藏。回归：`ReasoningTranslationTest`（+135）、`ReasoningTranslationUiTest`（+113）。
- **A（`task_4419cf99cb9c`，2 user / 27 assistant，合并 `439be1534a` / `fe761615bb`，6 文件 +180/-42）**：AGY orchestrator 识别过窄、catalog 缺 orchestrator 仍允许配对、未登录/未验证路由仍展示普通模型与角色选项。`AgentChatDefaultsStore` 新增 `isAgyOrchestrator(id, label)`（`[^a-z0-9]` 分隔，ID/label 双匹配）与保留 `currentValue` 的 `agyOrchestratorChoices`；`AgentModelPairing` 用 `isAgyOrchestrator` 判定 `isPair`（Devin 仍 fusion）、新增 `offersOrchestrator()`、`modelPreferences(..., signInMissing, allowOrdinaryCatalogModels)` 提取配对并按 `canPair` 门控；`AgentBackendSettings` 计算 `pairingSignInMissing`、仅 verifiedRoute 传 catalog、`allowOrdinaryCatalogModels = route == Official`，`OptionPickerSheet` 支持 `selectable`。回归：`AgentSettingsLogicTest`、`AgentSettingsTest`、`AgentChatDefaultsStoreTest`。
- **D（`task_37de426a7ab6`，2 user / 41 assistant，合并 `b3d7950469` / `61ec712d32`，18 文件 +306/-59）**：`RootRestartHandoff.checkPreviousRootSession` 改为初始 probe 后每 5 秒重探（`repeat(4)`，总预算 20s/最多 5 次）；`HostRead.kt` 抽出共享 `InterruptedReadBudget`、`HostReadDelay`、`retryLimit(optionalRoute)` 与 `readWhenReady(current, optionalRoute, read)`；`SessionDirectory.settingsRpc` 仅对 6 个读端点白名单重试（写入类 `appAuth/signOut/begin/poll/answer/cancel` 不重试）；`ProviderApi`、`EngineSettingsApi`、`DevicesLogic`、`PluginInventory`、`DevicesPage`、`ProviderSettingsLogic` 统一首读重试/关闭映射与可选路由安静降级。回归：`RootRestartHandoffTest`、`ProviderApiTest`、`SessionDirectoryTest`、`DevicesLogicTest`、`EngineSettingsLogicTest`、`PluginInventoryTest`、`PluginSettingsLogicTest`、`PluginSettingsStartupTest`。
- **B（`task_a28579c68220`，2 user / 48 assistant，合并 `45258d417f` / `82768ae3ce`，15 文件 +468/-123）**：修复会话抽屉切换跳动/静默丢弃、切换 Agent 时编辑器被清空/路由不重入、当前目录新建会话不可用或错用 defaultCwd。`ChatAgentDrawer` 改用最新 source 与 `valid(now)` 校验并按 key/instanceId 解析点击行，`page` 仅在 history 变化时替换；`AgentDrawerBinding.owns()` 改按 `catalogRevision` + `!changingSessions`；`AgentSessionSnapshotStore` 修复 supplemental 回退、`reject(id, shown)` 身份校验与 `remove` 幂等；`AgentController.selectSession` 过滤 disposed 并 `distinctBy` 后 `singleOrNull`，`confirmSaved` 允许 AGY cwd 差异但校验 catalogScope 与 `resolvedAgyDirectory` 并新增 `confirmedWhileOpening`，`changeSessions(backend, block)` 仅失效受影响 backend；`EmbeddedAgentStore` 按 backend 维护 `owners`，visit 变化仅在 `requiresNewEditor` 时清对应编辑器，`NativeConversations` 改用 `key(agentOwner)`；`AgentRoute` 支持 embedded、目标变化重入与 `startIfEmpty`，embedded 不再清空默认值/快照；`agentDrawer` 不再要求已选目录，新增 `model.agentWorkspacePath`（仅选中 workspace），`startNew(backendId, directory)` 与 `agent-backends/catalog-stale` 校验；`applyNewChatDefaults` 允许 AGY paired orchestrator 跳过列表校验但仍需 `pushedConfig` 确认。回归：`AgentControllerTest`（+5）、`AgentInitialSessionTest`（+2）、`ChatHomeShellTest`（+1 androidTest）、`AgentSessionSnapshotStoreTest`（+1）、`ChatHomeShellModelTest`（+2）、`ChatHostModelTest`（+2）。
- **验证与后续**：手机仅做只读审查、`git diff --check`、`git status`/`git worktree`/`git branch` 与 L10n 轻量检查，未运行 Kotlin/Android/Flutter 构建或测试，全部**待 CI 验证**；未推送、发布或安装。剩余 follow-up：D 清单中 scope 外页面首读（`AgentChannelEntry`、`AgentChannelSheet`、`ChannelSettings`、`Cordis`、`EngineSettings`、`MarketDetails`、`PluginMarket`、`ProviderSettings`、`SessionLibrary`、`WorkspaceBrowser`、`WorkspaceFileTransfers`、`ShareScreen`、`BotPage`、`NativeConversations`、`SetupAccess` 等）待后续批次；A/B 对 AGY orchestrator 的 ID/label 识别口径差异（opaque-by-label 可能 `ConfigUnconfirmed`）待统一；B 中 picker 同 backend 已有连接会话时不新建的交互预期待真机确认。

## 2027-01-02 · Android Pi ACP/RPC 显式选择与 Host 回读合入本地 main（待 CI 验证）

- **`task_4ff20ea44b7e`（2 user / 30 assistant，合并 `9fb0fa36c4`，23 文件 +339/-14）**：`AgentOperations.settings` 严格写入 `piTransport`（仅 `acp`/`rpc`），`AgentBackendInfo`/`AgentHostSettings` 增加 `piTransport` 与 `piTransportReported`（旧 Host 未上报视为只读 ACP）；`AgentSettingsLogic.setPiTransport` 写后必须回读匹配才确认，失败/不匹配/缺确认不重发；`AgentBackendSettings` 在 `acp:pi` 已验证时展示协议行与选择弹窗；`AgentChatChrome`/`AgentControls` 以完整模型 key 回读 provider 前缀；补齐 6 语言 l10n。回归：`AgentOperationsTest`、`AgentControlsTest`、`AgentSettingsLogicTest`、`AgentSettingsTest`。手机未运行 Kotlin/Android 编译或测试，**待 CI 验证**；任务已合并并幂等收尾。

## 2027-01-02 · Pi RPC 运行时移植与 5 项前置加固合入本地 main（待 CI 验证）

- **任务与落点**：`task_25b016bba8ce`（2 user / 38 assistant，合并 `48e836a8b6`，23 文件 +3095/-35）从 `ux246/pirpc48` 的 `ef9eb6bb86` 精确移植 Pi 原生 RPC 运行时到 `agent-host` 与 `bridge/dsh-go-bridge` 两份 agents 目录（9 文件逐字节一致），保留主线移除 `codexExtendedContext` 的现状。默认 ACP，`piTransport` 仅接受 `acp`/`rpc` 且默认 `acp`，`agent.list` 对 `acp:pi` 返回 `piTransport`，`capabilities.models.current` 回读模型 key；live 会话保持 transport，不静默切换或重发。保留图片回放、工具/退出码、问题 select/confirm/editor、400 参数白名单、停止/撤回、会话文件与 ACP session-map 身份校验、`PI_TEST_MISMATCH` 及隐私边界。
- **5 项加固**：① 取消跟踪挂起 `prompt` 结算，迟到 `started/queued` 致命终止并返回 `cancel-result-unknown`/`outcome:'unknown'`；② 所有 `get_state`/读写前后校验 `sessionId`/`sessionFile`，变化即 `session-changed`、隔离事件与历史并 dispose；③ 运行中/空闲/启动阶段异常退出明确错误、释放资源、拒绝后续提交且不影响其他会话；④ 超过 32MB `MAX_FRAME` 返回 `pi-rpc-too-large` 且不泄露帧内容；⑤ 缺少 `get_available_thinking_levels`/`get_commands` 或 `prompt` 缺少/未知 `disposition` 返回 `pi-rpc-version` 并释放会话，不自动改走 ACP。
- **验证**：`node --test runtime/tests/pocket-pi-rpc.test.mjs` 36 项通过（standalone/bridge 各 18 项，覆盖迟到 started/queued、扩展换会话、身份变更、启动缺契约、异常退出、超大帧与 400）；`node --test runtime/tests/agent-host-settings.test.mjs` 36 项通过；改动 JS `node --check` 与 `git diff --check` 通过。手机未运行全量测试或 Kotlin/Android/Flutter 构建/设备测试，全部**待 CI 验证**；未推送、发布或安装。
- **后续**：下一轮做 Android 显式 ACP/RPC 选择与模型回读 UI（`native/**` + l10n + 测试）；Pi 新会话 400、真机复核、旧会话恢复与 ACP 图片回放实测继续跟踪。

## 2027-01-02 · P2-28 A/B 与插件页 P1 合入本地 main（待 CI 验证）

- **P2-28 A（`task_02ff1452cfe1`，2 user / 38 assistant，合并 `1e28e54248`，17 文件 +560/-97）**：`WorktreeLogic` 增加 `worktreeCleanup` 与 `restoring/creating`、`active/editable` 判定；新增 `WorktreeSession` 统一 follow 订阅，底栏 `SessionProgressDock` 增加常驻工作树卡片，侧栏/`WorktreeSheet` 共享状态；归档成功后独立跟踪清理结果（`scheduled` 带 revision 复查，仅 `failed` 提示 `worktreeCleanupFailed`），不改变归档语义、不隐式删除工作树。回归：`WorktreeLogicTest`、`SessionProgressDockLogicTest`、`SessionLibraryLogicTest`、`SessionProgressDockTest`、`WorkspaceActionsTest`。
- **P2-28 B（`task_84695f4d65fc`，10 user / 68 assistant，合并 `ebe3467e72` / 分支提交 `7cc1da1f80`，7 文件 +243/-2）**：新增 `ExecHostWorkspace` 协议客户端（watch/connect/listDirectories/createWorkspace）；`WorkspaceExecHosts` 在 `WorkspaceFolderLocations` 非本地且端点全部允许时提供执行主机选择，覆盖连接阶段/日志、取消、失败重试/返回、远程目录浏览/隐藏项/截断提示与创建占位工作区，成功后关闭选择器。回归：`ExecHostWorkspaceTest`（6 项）、`WorkspaceExecHostsLogicTest`（2 项）、`WorkspaceExecHostsTest`（5 项 Compose）。
- **插件页 P1（`task_f50cc1e357f1`，6 user / 54 assistant，合并 `55c189bf15`，8 文件 +205/-46）**：主插件页仅按包展示，原始组件清单保留在插件清单/诊断入口，已安装包数与组件/加载项计数分离，修正 `include:rowId` 与配置摘要归属；回归：`PluginInventoryTest`、`PluginSettingsLogicTest`、`PluginSettingsTest`、`EngineSettingsTest`。
- **边界与后续**：上游 `4052c3ac0f` 无独立全局工作树管理页，本轮未新增该页，也未做工作区手工重排/批量归档/“清理全部已结束”；保留 Pi 400、ACP 图片回放、真机复核等未完项。手机只做轻量检查，未运行任何 Gradle/Android/Flutter 构建、单测或设备测试，全部**待 CI 验证**；未推送、发布或安装。B 的 Compose 测试含异步等待，CI 若失败优先复核 `WorkspaceExecHostsTest`。

## 2027-01-01 · 修复 Run 53107649267 的两处测试失败（本地 main，待推送与 CI 验证）

- [Run 53107649267](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/53107649267)（head `516ee47e8`）：`build`、`settings-ui (smoke)`、`settings-ui (platform)`、`settings-ui (chat)`、`:feature-shell:connectedDebugAndroidTest`、`:core-platform:checkL10n` 以及 `:feature-settings:connectedDebugAndroidTest` 的 244/245 项通过；`verify` 与 `settings-ui (settings)` 失败，`sign`/`release`/`sidecar` 跳过，当前最新发布仍为 `v2.3.49+101010838`。
- 根因与修复：
  1. `PluginChange.kt` 将 `onStage` 移到 `integrity` 之前，保持 `integrity` 位于末尾以兼容 `PluginSettingsLogicTest.kt:196-200` 的尾随 lambda 调用（修复 `:feature-settings:compileDebugUnitTestKotlin` 失败）。
  2. `PluginSettingsTest.kt:215` 为模拟 bundle 补上 `"installed": true`，匹配插件 P1 新增的 `installedPluginCount()` 语义（修复 `capabilityRowsSurviveRecyclingButOpeningAPageRechecksTheLogin` 期待 `Installed 1` 失败；`enabled` 仍为 `false`，路径与 6 项断言不变）。
  3. 同步修正 `MarketEngagementTest.kt:262` scoped npm 包 README URL 断言为 `https://registry.npmjs.org/@scope%2Fdemo`（匹配 OkHttp `HttpUrl.Builder.addPathSegment` 保留 `@` 并编码 `/` 为 `%2F`）。
- 手机只做轻量检查，未运行任何 Gradle/Flutter/Dart 构建或测试。已提交本地 `main`，待用户确认后推送 `origin/main` 重跑 `2.3.50+1` CI。

## 2027-01-01 · 2.3.50+1 推送交接（P2-27 / P2-29 与批次 1–3，待 CI 验证）

- 在 `6647bcf15`（Batch 1：14 项 P1/P2）与 `f429d4b9d`（Batch 2：P1-13/14、P2-30 与插件 P1）之上，完成 Batch 3：
  - P2-27：`AgentModeDefaults` 按主机保存 `agent_default_backend.<hostKey>`，`AgentRoute` 仅在非蜂群且 `AgentConnection.Connected` 时持久化，`AgentListPage` 置顶并标注 `commonDefault`。回归：`AgentInitialSessionTest`、`AgentListPageTest`。
  - P2-29：`PluginChange` 新增 `PluginChangeStage` 阶段回调与 `pluginChangeStageMessage`；`MarketCatalog` / `MarketDetails` 支持 `ChatMarkdown` 简介渲染、主页安全外链与按需匿名 npm README 读取（拒绝 `git+`/非 HTTPS、屏蔽 `![`、处理空哨兵与代理对截断、失败可重试）。回归：`MarketEngagementTest`、`MarketEngagementComposeTest`。
- 已更新 `app/pubspec.yaml`、`app/lib/state/app_info.dart` 至 `2.3.50+1` 并重写 `RELEASE_NOTES.md`，按用户授权推送 `origin/main` 触发 CI 与发布。
- 未解决项继续保留跟踪：P2-28（工作树全局管理/清理跟踪/执行主机占位工作区选择器）、Pi 新会话 400、ACP 图片回放、真实账号与设备复核。手机只做轻量检查，全部构建、测试、签名与发布**待 CI 验证**。

## 2027-01-01 · 本地 main 续修 P1-13 / P1-14 / P2-30 与插件 P1（待 CI 验证）

- P1-13：`ShellSaveRetry` / `ShellModel.retrySave()` / `ShellSaveErrorBanner` 接入 6 处设置保存错误提示，`AgentBackendSettings` 默认值读取失败支持点击重试。回归：`ChatHostModelTest`、`AppearanceSettingsTest`。
- P1-14：`BeforeLocalLogin` 失败补充说明、`ChannelsNotice` 改用 `commonFailedTryAgain`、`LicensesContent` 增加 `licenses-retry`、`ShellInbox.resolveIncomingShare` 将分享读取异常转为可见的 `skipped = 1` 提示。回归：`AppearanceSettingsTest`、`ShellInboxTest`。
- P2-30：`worktreeBranchPage` 与 `SessionWorktree` 补齐分支搜索空态、超过 60 项的截断提示和忙碌弹窗防误关。回归：`PluginExtensionsTest`。
- 插件 P1：`List<PluginBundle>.installedPluginCount()` 排除隐藏/未安装按需与可选包；`PluginSettingsState` 按 `bundle.rows`（含 `include:` 前缀）去除重复内部组件，保留独立未归属条目；`configSummaryFor(row)` 支持 `include:rowId` 匹配并继续屏蔽上传组件。回归：`PluginSettingsLogicTest`。
- 手机只做轻量检查，未运行任何 Gradle/Flutter/Dart 构建或测试，全部**待 CI 验证**。未推送、发布或安装。

## 2027-01-01 · 2.3.49 全绿发布，Run 53063132297

- [Run 53049929050](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/53049929050) platform 唯一失败 `ChildPromptScreenTest.lostReceipt...` 为 `SlotWriter` AIOOBE。根因是 `ChildPrompt` 的 `flowOn(Dispatchers.Default)` 在默认 Compose 测试调度器下与 Compose 状态并发写、破坏 SlotTable；`d978a3280e`（经 `fe342acc73` 合并）将测试改用 `createComposeRule(effectContext = StandardTestDispatcher())` 并补充 androidTest 依赖 `kotlinx-coroutines-test` 1.10.2。
- [Run 53055750870](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/53055750870) platform 无 SlotWriter 崩溃，但 152 项中 3 项失败：`childHistoryAtTheButtonHeightBoundaryKeepsItsViewportAndReadingAnchor`、`slowChildModelSelectionLeavesTheEditorAndGrantInPlaceEvenAfterRefusal`、`quickPanelOpensViaTitleTapAndLeftSwipeForContinuableSubagent`。`40a5e9dbe4`（经 `1957f0fdba` 合并）仅改测试文件 +33 行，不删既有断言，为异步状态补充 `waitUntil` 与 `SideEffect` 捕获 `ChatPanelSlide`。
- [Run 53063132297](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/53063132297)（head `1957f0fdba`）全部成功：verify、build、settings-ui chat（295 项）、smoke（85/85）、settings（244 项）、platform（152/152，0 failed，无 SlotWriter/崩溃）、sign、release、sidecar metadata/delta；`android-tests` 与 `native-package` 按 main 条件跳过。已发布 `v2.3.49+101010838`（`dsh-pocket-2.3.49-arm64.apk`，402,618,582 字节，SHA-256 `06f7b592a5d0587daaaf99c6affe7241d2f31e5731d4f0bd8694a7f7c5e06a7d`）及对应 metadata、delta release。
- 本轮为纯测试稳定性修复，未改生产代码与版本号。既有体验清单中的真机与未覆盖项继续按下方条目跟进。

## 2027-01-01 · 本地 main a7ec6b577c，Run 53035735796 待 CI 验证

- `verify` 因 `675cf4f077` 修改 `sdk/plugin-kit` messages 与 view schema 后未同步 `app/assets/skills/dsh-go-plugin` 产物而失败；`3ef87f9bc0` 已同步 `kit-lib-messages.json` 与 `kit-schema-view.schema.json`，本地 `sync-skill.mjs --check` 退出码为 0。
- `settings-ui (settings)` 在下载 `emulator-linux_x64-169` 时遇到损坏压缩包，属于基础设施偶发；`smoke` 的 83 项中仅重命名用例在 `NativeChatDeviceTest.kt:1257` 失败，`chat`、`platform` 与 `build` 成功，其余后续任务因验证失败跳过。
- `0d3cd943ed` 合入 Worker `task_0d63ab2015ee` 的 smoke 加固：`WorkspaceCalls` 提供 workspace 请求记录、pending/consumed/replies/heldRename 诊断与清理断言；重命名 404 确定性挂起并校验双 confirm 禁用及重试语义；搜索往返等待稳定状态并保留列表滚动位置。
- 新增 `WorkspaceCallsTest` 两个清理与迟到请求回归用例，smoke 预期由 83 项增至 85 项；本轮未改生产代码，手机未运行 Kotlin/Android 编译或设备测试，全部待 CI 验证。下一轮重点复核 verify、settings、smoke 及随后 `sign`/`release`/`sidecar` 资产。

## 2027-01-01 · 本地 main f080975f30，待 CI 验证

- [Run 52963881564](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52963881564) 的 5 项失败已由 `cb1d226567` 修复：工具与审批 JSON 统一使用 `kotlinx.serialization` 两空格缩进，拆分并修正 `ChatRequestStateTest`/`ChatTimelineModelTest`；`ChatTimelineTest` 分别验证自动折叠、手动展开与参数/结果两处脱敏；`AgentScreenTest` 改用 `MemberCarrier` 的 watch 快照并等待 Tasks 节点。
- Worker 任务 `task_9340161e9d9d` 已合并：关闭低余额提醒后跳过自动余额请求，保留手动查看；后台会话目录刷新 401/403 时只撤销被拒绝目录并保留编辑，不跳登录或误触发新建。含 JVM 与 Android 回归测试。
- 上游同源 11 文件同步（见下方评估段）已合入本地 main。代码提交 `f080975f30` 相对 `origin/main` 领先 4 个提交（另含本次文档提交），未推送、发布或安装。手机只做轻量检查，重型验证交给 CI。

## 2026-12-31 · 本地 main 6810ca428，待 CI 验证

- [Run 52925508201](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52925508201) 对应 `b8d42c3fc`，六个任务编译失败。已修改 `rememberChatImageInput` 回调顺序、`ChatMarkdownLabels` 与 `activitySummaryCommands` 导入，补齐 `ChatWorkspaceReceiptTest` 报告检查。远端与发布版尚未包含本轮修改。
- 会话导航由 `NativeChatDeviceTest` 覆盖搜索取消、选中原会话以及文件标签切出后返回。`ChatHomeShellTest` 分别检查跨引擎撤销与到期只写一次。归档计时仍受登录及抽屉组件生命周期约束。
- `ScheduleSettingsLogicTest` 和 `ScheduleSettingsTest` 覆盖表单放弃、迟到的初始任务、保存中返回和失败保留。`SshSettingsTest` 检查改回原值和凭据输入。`PhoneSettingsTest` 覆盖手机技能本地编辑及应用规则取消。手动配对、端口与脚本参数重命名共用安全弹窗，待设备复核。
- `ThemeStudioDraftTest` 与 `ThemeStudioSheetTest` 覆盖重做历史、连续拖动、选图方向与失败清理、JSON 取消和六语言标签。工坊将 JPEG 转为 WebP，保留主题包既有格式。`AnsiScreenTest` 与 `TerminalInteractionTest` 覆盖终端直输切换、选区边界与输出刷新时拖选复制。
- **后续跟踪** 由主线维护者继续核对其他设置编辑页、工坊高级字段和校验错误的多语言、详情页 Sheet 模式下的文件目录返回与动态标签变更，以及终端窄屏和不同输入法的表现。手机只做轻量检查，重型验证交给 CI。

## 2026-12-31 · Run 52917710826 跟进：缺失导入 + 返回键 + Batch 3/4 续修（待 CI 验证）

- `b1bf022cf` 的 CI `52917710826` 在 `:core-design` 因缺失 `defaultMinSize` 导入失败；全量静态导入扫描同时发现并修复 `ChatComposerLabels.kt`（`chatMoreActions`）与 `ChatTimelineTest.kt`（`activityStepArguments`、`activityStepResult`）。
- 修复嵌入式 Agent 对话根部按系统返回键误打开左侧菜单（`AgentRoute.kt` 恢复尊重 `interceptEmptyBack`，`AgentScreen.kt` 新增 `hideTopBarBack` 隐藏宽屏多余箭头；同步更新 `NativeChatDeviceTest.kt` 改为点击顶栏抽屉按钮并在 `AgentScreenTest.kt` 新增回归用例）。
- 落地 Batch 3/4 优化：`ConversationDetails` 已访问 Tab 保活、`SessionLibrary` 弹窗防后台刷新重置且错误优先展示、`ScheduleSettings`/`SkillSettings`/`PersonalizationSettings` 补齐 `BackHandler`（含 `SkillSettings` 占位符、`PersonalizationSettings` 返回刷新摘要）、`AccountSettings` 报错文案修正、`WorkspaceBackupPage` 忙碌返回 toast 与 `DshConfirmDialog`、`ChatMarkdownLabels.fromL10n` 默认告警标题本地化、`ChildPromptScreen`/`HiveRoomTimeline` 安全外链与长按复制 toast。
- 手机端仅完成轻量静态核对与 Python 工具单测；全部原生编译、单测、设备测试与签名发布均**待 CI 验证**。
- **剩余待办**：`AllFeaturesPage` 返回流阻断、4s 归档切引擎冲突、设置页编辑防丢、主题工坊 JPEG/Redo/工具栏标签/多语言、终端按键栏/直输模式/选字手柄、SSH/手机控制表单保护。

## 2026-12-31 · UX 审计修复合并进 2.3.49（待 CI 验证）

- `5434c270b` 的 CI `52902849121` 因 `NativeConversations.kt` 中 `androidx.compose.animation.MutableTransitionState` 漏写 `.core.` 编译失败（未发布）。本次随 `2.3.49+1` 一并修复并合入以下高优 UX 改动：
  - **Batch 1（工具调用渲染与时间线）**：抽出 `formatToolArguments`、`prettyJsonPayload`、`ToolSectionCard`，所有非命令工具参数/结果/原文统一接入壁纸底衬卡片、复制、脱敏与 Pretty JSON；`LongMessageReader` 补齐行字数摘要、首尾跳转、复制全文、统一选区与 `SecureOn`；8 处工具别名归一化及 `apply_patch`/MCP 服务名摘要；审批卡全参数预览与单选可取消；`ProcessCard` 展开态不再随流结束合拢；并行工具 shimmer 与失败/拒绝态着色、非终端报错去重脱敏。
  - **Batch 2（主聊天与 Hive 高频交互）**：修复横屏/分屏模型入口消失与新对话页重复按钮、模型胶囊/渠道省略/推理条 `0.72f` 缩放下限/Agent 模型加载态；新增语音听写最多 3 行实时状态条（草稿非空也可见）；DSH「本次对话全部允许」默认不勾选「不再提示」并危险色化；补齐输入框/横向滚动条 `.preferHorizontalChild()`、`+` 长按展开图标、发送长按无障碍提示；附件分类报错与欢迎页建议语合并、新对话选中态高亮；Hive `sending`/`canSend` 拆分、错误条关闭键、审批卡壁纸材质与 48dp 热区。
  - **Batch 3/4 关键 P0**：托管模式 `ShellPage.Theme` 指向新版外观页且旧页返回/保存清 `preview`；`ReplayPage` 移除 `'!'` 禁用 Markdown 的限制（仅屏蔽 `![`）；`PluginInventory` 按当前 locale 解析且英文插件不再误归系统组件；`DshHoldToConfirmDialog` 支持正文滚动与 48dp/2 行按钮，`DshSettingsRow` 改用 `defaultMinSize` 不再压扁大磁贴/头像。
  - **回归测试**：更新 `ChatRequestCardTest`、`PluginInventoryTest`，并在 `ChatTimelineModelTest`、`ChatRequestStateTest`、`ChatTimelineTest`、`ChatComposerTest` 补齐用例。全部原生编译、单测、设备测试与签名发布均**待 CI 验证**。
- **后续批次待办**：`AllFeaturesPage` 返回流阻断、4s 归档切引擎冲突、`ConversationDetails` 切页卸载、`SessionLibrary` 弹窗随刷新消失、设置子页 `BackHandler` 与编辑防丢、主题工坊 JPEG/Redo/工具栏标签/多语言、终端按键栏/直输模式/选字手柄、工作区备份返回拦截、SSH/手机控制表单保护及 Agent/子代理/Hive 时间线能力对齐。

## 2026-12-31 · 主题、壁纸和页面切换（已合入 2.3.49，待 CI 验证）

- 以极夜终端配壁纸为样例，调整会话标题栏、按钮、药丸、时间线、行内代码和输入框的材质、透明度及阴影，覆盖 Agent 和蜂群共用入口。主题编辑器改用真实聊天组件预览，支持临时切换当前壁纸、深浅色和新会话，提供全屏预览。窗口坐标绘制背景以避免壁纸随菜单滑入。
- Windows 隔离模拟器 Android 11、17 的中间构建已检查纯色背景采样、预览保存、设置页进退和返回滑至 42% 后取消。主入口抽测 Android 17 为 7/7，Android 11 为 5/7，NativeChatDeviceTest 的 hostPillShowsHiveAgentChoiceAndManagementBeforeRemoteDirectory 和 drawerSettingsReturnsToTheConversationWithBothBackControls 均找不到英文 Back 节点，已改为按当前应用语言取 `commonBack`（Activity 配置）。尚无本轮真机结论。
- 2026-12-31 审查修复并合入 `main`（`e9a8ee794`），随 `2.3.49` 推送发布：移除全局 `coverCount` 改由未覆盖页面各自挂载 `LifecycleResumeEffect` 避免栈内聊天页阻塞蜂群/Agent 视频壁纸播放；`WallpaperBackdropState.sync` 与精确相等校验避免失败重试覆盖新设置；`FixedPageBackdrops` 稳定 `LocalDshBackdropOverlay` 引用减少整树重组；补齐 `WallpaperBackdropStateTest` 并接入 `tooling/check_native_results.py`；清理 `ux246-mat49` 工作树与本地分支。手机只做轻量检查，全部编译、单测、模拟器设备测试、签名及发布均**待 CI 验证**，真机无结论。

2026-12-29。用户希望边使用边改进，主代理负责集成、复查和后续跟进。手机只做轻量检查，重型验证交给 CI。单测、模拟主机、隔离模拟器和用户真实账号的结果分开记录。未获授权不发布，不清空设备数据，不删除用户的 CLI 历史。

## 2.3.48 发布范围和待办 · 2026-12-31

手机本机引擎、DSH 和本地 CLI 优先。负责人为主线集成者。手机只做轻量检查，重型验证交给 CI。以下按 2.3.48 截止点记录，后续验证结果以对应发布工作流为准。

### 已接入主线

- 会话目录、草稿、工作区与重命名见 [界面审查记录](ux-review-2026-12-30.md)。2b9e1427a6、ce226f4cf7、78263e1e39、8984a532b1 和 8bb2ba861b 已纳入本次发布。浏览历史和用户明确选择新建分开处理。
- Pi 在手机本机和独立宿主使用同一套 ACP 终端转换。4d74809a22、8504885b4a 恢复实时和重开后的 Bash 命令、输出。88003fe0eb 简化单条展开并防止按下期间发送与停止互换。8d34dcab1c 修正 Pi 全项目列表、选择题的实际答复和队列中断归属，其中 47a3f002e5 移植上游 5f6509746f。f6f4b41f33 补扩展提问与可选命令参数。a19c630c61 减少 DSH 已暂存、排队和早到回执的重复正文。
- 4c9de04895 只在相同服务和模型下保留既有 Pi 模型参数。用同一模拟端点复现原先 1024 的输出上限在重启后变成 16384，修改后四次均保持 1024。更换服务时不能带上旧密钥、请求头或私有路由。
- 1c093266d0、1d1f48cf12 屏蔽内置 DSH 的自动上报设置、导入和插件入口，并用启动环境和普通、安全模式覆盖层停用会话日志、插件清单、产品统计等六个相关组件。只对已开启上传的兼容远端提供手动关闭。保留手动下载、本地用量、故障排查以及明确同意后送给当前模型的诊断。旧版有设置入口，签发的 2.3.47 中已经存在禁用上报的补丁，未据此认定旧包实际上传。

### 尚未解决，按下一次实测顺序

| 优先级 | 问题与证据 | 下一步验收 |
| --- | --- | --- |
| P0 | Pi 旧会话能发，新会话反复 400。超出输出上限和拒绝 xhigh 在两组隔离模型上都能复现类似错误。手机实际拒绝字段仍未知，已经丢失的配置无法凭空还原。 | 同一账号下对照旧会话、新会话与切换后首发的提供商、完整模型 ID、思考强度、输出上限及输入类型。只记录无敏感内容的参数名。默认模型未确认时先允许改选，保留草稿，避免自动重发。复测重试、停止和删除隔离历史。 |
| P0 | 接口、账号、渠道或项目切换后，部分旧历史可能可见却打不开。后台会话目录回读的 401 和 403 已修复（`f080975f30` 合并 `task_9340161e9d9d`，待 CI 验证）：仅撤销被拒绝目录权限并保留编辑，不跳登录或误触发新建。 | 按 CLI 复验首次启动、旧会话恢复、工作中打开列表、撤权及重连。保留编辑，移除已失效权限的内容，禁止跳回 DSH、错号发送或无意新建。 |
| P1 | ACP 图片回放缺失。隔离测试先发图文再发纯图，模型收到两张图，重开后 ACP 只给出第一条文字。Pi 原生 RPC 可读回两张图片和原文。 | 运行时已从 `ux246/pirpc48` 的 `ef9eb6bb86` 移植并合入本地 `main`（`48e836a8b6`，待 CI 验证）：默认 ACP，`piTransport` opt-in `rpc`，补齐取消/换会话/异常退出/超大帧/旧 CLI 5 项加固，Pi RPC 与设置 Node 回归各 36 项通过。下一步做 Android 显式 ACP/RPC 选择与 `capabilities.models.current` 回读 UI，并实测图片回放；不得静默换协议重发。 |
| P1 | 插件页把引擎加载的内部组件和插件包混列，能力页数量可能包含未安装项。RC2 样例为 241 个加载项、29 个包，不能直接当成已安装数量。 | 本地 `main` 已修（待 CI 验证）：`PluginHostTiles.kt` 改用 `List<PluginBundle>.installedPluginCount()` 统计可见已安装/可修复包；`PluginSettingsLogic.kt` 按 `bundle.rows`（含 `include:`）去重内部组件并补充 `configSummaryFor(row)` 匹配配置摘要，保持上传组件屏蔽。回归见 `PluginSettingsLogicTest`。冷启动、能力页进入耗时与真实 RC2 样例仍待实机/CI 复测。 |
| P1 | 低余额提醒关闭后的自动余额请求已修复（`f080975f30` 合并 `task_9340161e9d9d`，待 CI 验证），手动查看不受影响。内置 DSH 上报限制与其他网络功能范围不同。 | 待 CI 验证关闭提醒时跳过自动余额请求且保留手动查看。另核查 OCR、扫码所用 ML Kit 的 SDK 使用统计及第三方 CLI 行为，区分本地处理、向模型发送和额外上报。 |
| P1 | 体验与迁移尚有余项。 | 复验消息上方重复提示在 Agent、断连、蜂群和连发时的表现，核对左滑与子代理排版、模型提供商、壁纸、头像、菜单图标、返回层级、首次插件打开及会话暂存和撤回。见 [30 项审查](ux-review-2026-12-30.md) 和下方既有多账号、额度、AGY、Devin、Freebuff、会话管理与原生迁移清单。 |

### 证据与边界

Windows 隔离模型、Pi 1.10.0 和 pi-acp 0.0.36 已对照命令、错误、选择题和模型参数。Windows 上运行的 Android 11 模拟器通过提问与命令 3 项、消息回执和主聊天 10 项、引擎与提供商设置 28 项。启用旧上传偏好的临时配置经 RC2 两种启动覆盖层，正常请求、标题和模拟 400 只观察到本机模型地址，手动日志下载组件仍启用。实际 DeepSeek 适配器的模拟请求未带会话日志、插件清单和追踪头。设备端真实账户、全体第三方扩展与云端模型不在本次隔离测试范围内。未更改真实账号与会话。

### 上游同步评估（upstream/main · 8f17d2cd32）

当前上游同步点已从 `8d197d8a9f` 更新为 `8f17d2cd32`（新增 `f23b35dda1`、`ec90b5c829`、`8f17d2cd32`）。手机只做轻量检查，重型验证交给 CI；本轮仅精确移植同源 10 文件，未推送、发布或安装。

- **已移植（`f23b35dda1` 同源 10 文件）**：
  - `runtime/session-deletion/core.mjs`、`runtime/tests/session-deletion-core.test.mjs`：Android Direct 硬链接被拒（`EACCES`/`EPERM`）时，确认目标缺失后改用同目录 `rename` 发布 marker；拒绝删除的 blocker 携带 `subagent`、`schedule`、`goal`。
  - `runtime/direct/dns.mjs`、`runtime/direct/proot-dns.mjs`、`runtime/tests/direct/dns.test.mjs`：PRoot 绑定挂载漏目录事件时，查缓存前按 `IFACE_CACHE_TTL_MS` TTL 按需检查 `resolv.conf` 变更并刷新解析器与缓存。
  - `runtime/media/dsh-media/src/budget.js`：预留费用审批说明补充本次请求的生成详情（数量、视频时长/分辨率/尺寸/宽高比/质量）。
  - `sdk/plugin-kit/bin/preview.mjs`、`sdk/plugin-kit/lib/messages.json`、`sdk/plugin-kit/schema/view.schema.json`、`sdk/plugin-kit/test/preview.test.js`：preview 区分启动失败与部分渲染（未生成任何 PNG 时提示等待并发 Flutter 测试并用新 `--out` 目录重试，Windows 非 ASCII 路径追加 `shaderc` 提示）；`messages.json` 补齐 `plot`/`quiz`/`replyForm` 及提交状态中英文文案与参数；`view.schema.json` 更新描述区分插件组件目录与聊天实时 `dsh-ui` 卡片目录。
- **未移植项与原因**：
  - 7 个同源 `runtime/patches` 补丁（`dsh-session-query.diff`、`dsh-session-query-sqlite.diff`、`dsh-session-projection-cache.diff`、`dsh-session-turn-outline.diff`、`dsh-subprocess-local.diff`、`dsh-system-prompt.diff`、`ohos/dsh-attachment-local.diff`）：本地 `pins.json` 覆盖 `0.3.0-rc.1..0.4.0-rc.2`，改补丁后必须用真实 DSH rc.1/rc.2 前缀重新执行 `patch-dsh --record` 重录 pins，暂缓。
  - `runtime/agent-host`、`runtime/bridge`、`app/lib`、`app/android`、`packages/dsh_*` 等目录分叉大，不整树覆盖，后续按模块/符号评估。
  - `runtime/session-deletion/generate.py`、`runtime/tests/session-deletion-route.test.mjs`、`runtime/media/dsh-media/src/media-engine.js`、`stream-staging.js` 及对应测试（`completed-video-errors`/`media-v2`/`stream-staging` 与 fixture）、`sdk/plugin-kit` 其余 `lib`/`bridge`/`check`/`effects`/`testing`/`schema`/`types`/`skill` 文件及 `testing.test.js`：本地已分叉，未覆盖。
  - `runtime/tests/direct-runtime-pty.test.mjs` 及 `runtime/tests/direct/{launch-stop-probe/RuntimeController.kt.in,cleanup-probe/AndroidOs.kt}`：虽同源但属于与本地无关的 Linux scope containment/启动探针，未移植。
  - `ec90b5c829` 与 `8f17d2cd32`：上游 CI/工具链优化，本地不适用。
- **本轮验证记录**：
  - 已通过（本机轻量检查）：8 个改动 `.mjs`/`.js` 文件 `node --check`、2 个 `.json` 解析、`git diff --check`；`node --test sdk/plugin-kit/test/preview.test.js` 8/8 通过；`node --test runtime/tests/direct/dns.test.mjs` 19/20 通过（含新增 PRoot TTL 复检用例）；`node --test runtime/tests/session-deletion-core.test.mjs` 4/32 通过（含新增既有 marker 保护与 `subagent`/`schedule` blocker 断言）。
  - 待 CI 验证：`dns.test.mjs` 1 项 `proot-dns.mjs` `--import` 绝对盘符路径在 Windows 触发 `ERR_UNSUPPORTED_ESM_URL_SCHEME`，`session-deletion-core.test.mjs` 28 项在 Windows 触发目录 `fsync`（27 项）与 `symlink`（1 项）`EPERM`，以及未在本机执行的 Gradle/Flutter/全量回归，均交 Linux CI 验证。

## 验收清单

| 优先级 | 用户动作和期望 | 负责人、来源和待验范围 |
| --- | --- | --- |
| P0 | 修复失败的 2.3.35，拆分后续交付。复核必须保留的会话、安装升级和签名检查，减少非 Android 界面重复运行。 | 主代理。52509902186 涉及编译、AGY、刷新、回车、长按。发布串行，上一版签名和正式发布均完成后再推下一版。 |
| P1 | 核对每家 ACP 的模式、模型、配置与登录。AGY Orchestrator 和 Devin Fusion 都需要能区分真实生效、账号资格不足和未提供设置。 | swipe 复核协议、主机和配置页。检查切换后的模型回读。 |
| P1 | 统一主题漏接的控件与交互，关注中文长文、大字号、代码字体、列表行高和设置开关。 | theme。已查到回复前景被内部 Markdown 覆盖、标题放大未同步行高、等宽字体及开关绕过主题。 |
| P0 | 更换渠道、API Key、OAuth 账号或上游，点原来的会话。保住草稿，能恢复时回到所选历史，不能恢复时明确说明并允许重试，不能闪退、重复创建或自动发送。 | 主代理，Host 由 audit 复核。旧版同连接 close 和迟到目录已有失败反例，真实闪退堆栈待采集。每个 CLI 的同账号换线与跨账号恢复分开验证。 |
| P0 | 反复打开左侧列表，切 Claude、Codex、ACP，搜索并选旧会话。停在选定引擎，保留背景草稿。浏览无 create，主动新建只发一次 create。ACP 探测、保活、正在运行的对话和持久历史分开核对。 | 主代理。检查 `AgentRouteEntry`、`ChatEngineChoice`、`ChatHomeShell` 及真实 RPC 次数。保留 66ea16e30d 的前后端解耦、异步刷新与快照。 |
| P1 | 有多屏消息、代码块和键盘时左滑展开，反向拖动、点遮罩和返回都能正常收起。标题也能进常用操作。 | swipe，5eb9c8b7ca。看已有对话的斜向起手、子滚动和取消。 |
| P1 | 与上游 DSH Go 实际操作对照，检查浅深色、壁纸、主题包、抽屉、快捷面板和输入区。 | theme，c20a77b518。关注遮挡、层级、可读性和控件尺寸。 |
| P1 | 从主聊天侧栏查看 UR 统一额度，切渠道、重读快照、返回和切换会话。兼容通用 Go 插件的声明、作用域、动态绑定、交互和权限。 | 主代理与 audit，对照 upstream/main 的 64a9e4fd2b 和实际 UR 清单。只展示插件声明支持的入口。 |
| P1 | 查看 CLI 真实额度、更新时间和重置窗口，换账号或线路时不串读。管理多账号，区分 API、官方账号、当前会话路由和新建默认值。 | swipe 负责额度，主代理核对账号与恢复。缺少官方读数时不从上下文占用推断。 |
| P2 | 查证 Freebuff 和其他免费 CLI 的 ACP、登录、平台与额度条件，可用项接现有注册入口。 | theme 与主代理。区分正式发布、提案、已预设和已安装。 |
| P2 | 查各 CLI 的会话管理和删除能力，区分 ACP 能力、官方 CLI、文件及数据库，一律使用隔离样例。 | 主代理。停止进程、归档、从列表移除与永久删除须明确区分。 |
| 持续 | 主动找没有被点名的摩擦，覆盖后台返回、网络异常、缓存过期、首次启动、搜索和无障碍入口。 | 主代理维护。发现可复现问题即补验收条件及实际入口。 |
| P0 | 正在生成时打开历史，暂时繁忙时保留已有数据，结束后自动刷新，不能要求用户手点重试。 | 真实手机的隔离测试主机可复现旧版错误。Host 通过 e152dc5f1f 在繁忙时复用同凭据快照，缺数据时合并临时目录请求，不发 session/new。Android 侧另校验。 |
| P0 | 斜滑和短滑回弹，用户报告约二十次才能成功一次。 | 主代理在生成中复现三条约三成屏宽的短滑失败，检查松手距离、末帧和反向速度。 |
| P1 | 访问权限改成单图标，给后台任务、子代理及用量留空间。高权限必须清晰可辨，可恢复默认。 | 主代理，普通盾牌和警示盾牌，轻触进权限页，长按高权限重置。 |
| P1 | Codex 的项目指令在 32 KiB 被截断，手机不能直接维护配置，提供启动注入和恢复默认。 | swipe，检查 project_doc_max_bytes、tool_output_token_limit、设置读回和实际启动参数。 |
| P1 | 统一额度不跟随当前模型，窄面板中配额挤掉渠道名。 | audit 与 theme 查插件、主机读取与 Android 布局，主代理核对主聊天入口、模型变化与真实插件。 |

## 基线

同步前本地 main 为 0a45c9518f，快进至 origin/main 的 89f3207d93；原 upstream/main 基线为 8d197d8a9f（运行环境修补已移植于 2c7e7e3adc），当前上游同步点已更新为 `8f17d2cd32`（详见上方「上游同步评估」）。已查全部分支、工作树和相关符号、测试历史。原有 pocket-hive-disable 工作树的 Hive 改动及 pocket-release-220 未跟踪日志原样保留。设备复核按实际版本记。

## 分批验收记录

- 2.3.35 首批提交 f089ff8629 已推至 main，运行 52534579264。签名和发布作业及两个附加作业成功，正式版 v2.3.35+12292153。Windows 完成原生五模块单测及 Shell release 编译，Android 11 模拟器回归 10 项。Android 17 模拟器覆盖 Agent 消息区斜滑、代码横滚与抽屉。
- 279c7d4e5a 分离选择和创建，保留 Agent 搜索、历史和草稿。实机 Android 17 在隔离主机上，修复前仅切 Claude 与 Codex 即出现两次 create，修复后恢复 Codex 再切三次零 create，搜索 logo 只 resume 对应结果。旧会话拒绝后，第二次点当前行会重试同一 ID，明确点一次新对话只发送一次 create。Windows 编译和相关模块单测通过，Android 11 整合回归通过。
- 7be565aae0、e152dc5f1f、99e78a5f24 分别处理 ACP 切换后旧启动参数、忙碌会话列表、尚未打开就切换的竞态。f17e47b0f7 记录各 CLI 的存储和删除边界。不读写用户真实会话文件。
- 9885566bcb 合入 df66f5f272、9ca79aa894、e817a6075e 的字体、主题、开关。Android 模拟器验证回复文字随主题更新。未覆盖真实账号与厂商 ROM 的全部组合。

- 回复进行中主机报告目录忙，修复前隔离真机显示错误。修复后保留当前内容，收到 turn.end 自动刷新一次。Windows 的目录与渠道专项 Node 73 项通过。
- Android 17 实机单次输入从 (866,391) 滑到 (540,518)，134 ms。旧路径在第一帧横移约 61、纵移约 24 时已由列表消费。新路径先识别明显横向的跨阈值滑动，原轨迹已打开会话面板。Android 11 模拟器验收按住后松手、竖滚、取消、反向和不误开抽屉。权限单图标已在同一真机检查。


### 2.3.36

- 主线 692142e670，正式版 v2.3.36+12292234。工作流 52542124277 第一次在 Android 11 的蜂群返回会话列表场景超时，单作业复跑通过，签名、发布、元数据与增量包完成。后续 0d31479a1f、e341129ae0 处理输入焦点和等待会话列表恢复。Windows 已验证相应 Android 11 场景。
- 连接的 Android 17 测试机用正式签名 APK 从 2.3.34 覆盖升级到 2.3.36，保留已有首次启动选择界面。该设备没有实际登录的 CLI 账号。以下隔离场景不等同于实账单、真实渠道切换或用户数据迁移。

### 2.3.37 交付核对

- fb6801ad83 统一两侧拖动和弹簧参数。手机同一位置镜像短滑、松手约 80 ms 时，缩图中已展开约 155/240 与 154/240，静止时均完全打开。右侧内容可用宽度保留。权限盾牌仍可点按和长按。
- 6ccfdb4f86、d8a2b37ddf 在同一主机显示 [Codex 启动设置](codex-launch-options.md)、订阅额度与项目说明截断提示。手机点选 128 KiB 读回 131072，模拟额度展示两种时间窗口。隔离 Windows Codex 对 68,960 字节说明文件在默认值及 64 KiB 时告警，128 KiB 时不告警。真实计费账号未验证。
- 8ebed489e6、187e2c6842、1aae9816bf 处理账号切换核对、主机名称与 [AGY、Devin 模型搭配](agent-model-pairing.md)。366bdb1385 提供 [三个可选 ACP 命令和 Freebuff 调查](agent-acp-presets.md)，没有追加自动安装和付费承诺。
- b11932b8b7、04c4b1df1e、eb7479b0d8 补上历史空列表的目录范围提示、已退出实例按原会话恢复、崩溃位置脱敏。未用用户真实账号复现整机退出，不认定已根治。跨上游历史的预览、恢复、归档和删除边界见 [CLI 研究](agent-session-compatibility.md)。
- d1a3143d59、c04b62b974 对齐 Go 面板可见范围。1349d22a69、5bf3df6ca2、19684e9213、c968fc8218 和 471d512aae 修复随包 UR 0.10.20 跟随当前模型和操作反馈，保留用户修改的插件。真机使用真实插件处理离线样例的响应检查浅色、深色、双窗口余额、长名称、跟随和返回。7ab0d1ad78、cdd922587c 复核窄屏引擎选择、标签和文字边界。
- f3d881fb42、088ab67cce 处理从能力打开插件时的加载闪字和首次启动失败。手机在正式页面实现与隔离网页宿主上经历匿名 401、认证 503、再次校验和成功加载，未点重试即可切换示例设置。另验认证 403 不重复请求、不加载页面正文。4b2db21360 按登录、主机权限和保护校验给出不同提示。
- [Core RC2 记录](dsh-040-rc2.md)。daef98066b → 7f017be202，e3ef424211 与 f8982c5529 → 92f89d4345，a57f20dca4 → 3f71617359，打包与升级校验 d471bb138c。上游新提交 41ff456887 的旧版中断保护移植于 9e44bd929e。e515704862 接入安装恢复测试。此前独立的用户工作树继续保留。
- 仍需跟进的体验包括切换真实账号后旧会话无法恢复、各 CLI 归档或删除确认与撤销、未公开 ACP 的功能、不同主题下沉浸式窗口和大字号、停机手动备份。上游 41ff456887 的备份是明文主目录导出，涉及凭据、原生文件选择器和停机锁，独立评估，不自动导出。

### 2.3.38 会话回归与 2.3.37 合并交付

- 用户追加了两项阻塞，早上能左滑，晚上很难拉开，DSH 会话里的模型选择器加载不出目录。明确同一 DSH 会话、同一设备、同一条拖动轨迹对照。前一轮只测了 Agent 路径的手势，无法替代主聊天验收。
- 远端推送 ebd4cdcdf0 的 [2.3.37 CI](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52554080454) 在 EngineSettingsTest.kt:262 超时。设置页第二个 LazyColumn 项可能没有进入组合，59aadba13d 改为先确认首页恢复，再滚动至插件清单验证可操作性。保留原功能断言。两台电脑模拟器 Android 11、17 各 12 项通过。未单独发布 2.3.37。
- ab1d3d8c68 → 56d5a1214d。右栏初次可见时，之前会移除左抽屉的父层指针监听，触发子手势取消。现在稳定挂载，按下时再决定是否接收。恢复短滑速度门槛并保留小动作保护。手机上的 2.3.33 对照包来自 0a45c9518f，独立应用 ID，同一份长中文消息、表格、代码样例。782,810 到 194,841 用时 410 ms，早上版能打开，修复前会发出工作区和插件请求却立即合拢，修复后保持打开。反向合上及 166 px / 375 ms 短滑成功。跨帧拖动和 Agent 长会话回归接入 smoke 和 feature-agent。
- 1f0947f917 → b167b38aa8、23dc9b5b58 → 2c6e077794、4deeacbd4d。DSH 主聊天和侧栏共享默认模型与选择值。成功目录先展示，独立查询选中项。一个供应商缓慢时优先交付已取得的目录，失败和空目录可手动重读。旧宿主的目录汇总仍由其自身控制。定位手段包含延迟 session/projections、拦住单一 provider、空目录、登录切换和已选模型回执。未拿到用户失败现场的接口日志，不认定是某个特定供应商故障。
- 28f4ac0c53 → 467d9fe3bd。Codex 隔离 CLI 初始 model/list 两次受阻后返回空选项，已有连接重读可恢复 13 项，Agent 选择器可对该状态重试。控制器迁移、同连接重试、限额与跨渠道副本在 API 30、37 的 Agent 六项专项均通过。
- 3a04301581 → 9e1c03c041、12b32692ba、3984e6fe28 → da8d2f2790 和 68b9e48508、f08976e3b2 增加确认后的 [Codex 独立副本](agent-session-compatibility.md)。未做账号迁移、静默复制或跨账号历史删除。
- a68025b44c → 389a76fd1a，4cb4aa58f9 → 5656cab7c7，6fcbbaee2a 在两套宿主接入 [Claude 与 AGY 用量查询](cli-account-quotas.md)。Windows Node 专项 111 项通过，2 项 Kiro 平台限定跳过。未使用真实付费账号。
- 2.3.38 发布前实测。手机测试包在同一 DSH 旧会话里模拟 session/projections 延迟 12 秒。修改前目录转圈到回执回来，修改后首次截屏已经可以选择。侧栏选 Alternate，键盘选 Primary，依次只有两条 session/selectModel，并无 session/create 或 prompt。将目录置空后，点刷新即可恢复。电脑模拟器 Android 11 和 17 的 ChatModelSheetTest 各 9 项通过，含跨帧左滑、侧栏回读、目录刷新、首发验证和 Agent 命令入口的 smoke 各 5 项通过。CI 保持各分组和功能断言，Android 11 的分组总时限放宽到 40 分钟，上一次设置组实际耗时已接近 30 分钟。最终发布及真实账号验收另计。

### 2.3.39 会话下一轮模型

- 58fea8dc60 的 [2.3.38 CI](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52562183454) 十项全部通过，包括签名和两个附加作业。正式版 v2.3.38+12300022。工作树 pocket-model-stream 的 947ef40239 → ab59dbb5d1，e0bc611df4 接入原生会话、输入区、侧栏与详情。用同一个 session/follow 和 session/control 处理下一轮模型、显式清空和乱序通知，不为重进再开订阅。pocket-model-confirm 的 4a56454b73 → 2ed36d360f，c3241a9d71 区分明确返回的选择与旧主机省略的选择。
- 在 Windows 使用带 Pocket 补丁的 DSH Core 0.4.0-rc.2、两个本地离线模拟供应商和 Android 17 测试机。先发 A1，再选 B1，打开新对话再回到旧会话。修复前手机仍显示 A1，实际请求已经到 B1。修复后从 B1 反向选 A2，重进后发送前显示 A2，下一条请求也到了 A2。
- 隔离主机延迟 session/projections 12 秒。约 5 秒显示主机已接受、待确认，恢复后点刷新即显示 Alternate，主机只收到一次 session/selectModel。另测首发拒绝 Alternate，用户改选同名 Twins 中的 t1，主机明确接受，手机回读超时，关面板主动发送。修复前主机收到额外一次选择 Alternate，消息确实发到 Alternate。
- d30d6e7f92 → 4e51d5d4bc，在输入区和侧栏收到主机明确选择后，只移除对应首发模型，不改权限或预设。确认回包不能覆盖更新的会话事件。7d8414bad4 在输入栏、侧栏、确认提示区分同渠道重名型号。

- 修复后用相同的 Android 17 手机、模拟主机及输入操作复测。首发拒绝 alt，t1 返回回执后中断回读，关闭面板后草稿保留，用户点击发送，实际收到一次 prompt 对应 t1，没有回写 alt，也没有重复 create。Windows 运行 protocol、chat 和 shell 单测及 APK 构建成功。Android 11、17 电脑模拟器各 11 项选择器和 6 项会话流程通过。本地化、升级脚本 6 项及 git diff --check 通过。手机只做轻量检查，重型验证交给 CI。没有模拟用户真实账号或重放私人数据。

### 12 月 30 日上游新增候选分支核查

- 负责人为主代理。upstream/main 仍为 8d197d8a9f。upstream/fix/open-issues-20261227 从 41ff456887 推进到 35ddf827dd。候选提交横跨 Flutter、桌面、OHOS、插件 SDK 与桥接。Android 原生的目标分区、凭据提交和界面生命周期需独立接入，不能以合并 Flutter 页面替代。
- swipe 核出同一 SSH 书签改目标时，旧主机草稿、工作区与首发设置可能按同 id 恢复，凭据原地写入在进程中断时缺少成组提交。回归要包含原目标与新目标有同名会话，改名和首次信任保留原视图。另核远程地址和备用凭据槽。此项与本机复现的模型问题独立。
- theme 核出 Go 静态面板转实时后需重订阅、web/listProviders 需要独立保存搜索与抓取服务、composer.strip 新增 2–3 段以及有序音频队列。新音频需要 JS 和原生播放器同时支持取消和撤权，不能只套一端。UR 0.10.20 实包使用 quota 面板及网页设置，未用分段或连播。仅核对上述候选功能，尚未把整个候选分支列入发布。

- 2.3.39 主线 e9c92eb962，[工作流 52569240612](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52569240612) 十项全部通过，包括签名、发布和两组附加作业。正式版 v2.3.39+12300100。

### 2.3.40 旧主机、SSH 目标与插件

- 来源 upstream/fix/open-issues-20261227 的 35ddf827dd。随后 ee930a3c0d 未进一步改变该插件桥接或 SSH 目标逻辑。未把整个候选分支、其他平台、后台进程策略或新的直连模式并入。upstream/main 在本次核对时仍为 8d197d8a9f。
- pocket-ssh-target 中 1cb3d2419c → 65e7e50266。登录和书签仍用原 id，聊天视图、Agent 选择、首发设置、草稿、工作区和插件偏好按实际 SSH 目标隔离，排除首次信任和改名。2207aea7fb → aca8f4dfdf。Pocket 旧版使用固定密钥位置。直接切换到候选分支的备用槽会留下旧版读取错误目标凭据的风险，改向时改为核对旧槽清空、提交并读回地址、再填新值。回滚同样核对目标，无法核对时需要重输。Windows 用测试数据模拟 5 个保存中断位置，SSH 与 Shell 单元测试通过。Android 11、17 模拟器各 5 项 SSH 交互通过。
- pocket-dsh-readback 的 c695fe0783 → a900638328。无 session/follow 模型字段、无控制事件时，修复前重新打开选择器读出 t1，关闭却仍显示默认 Primary。现在复用已有读取，仅更新展示，不干预首发模型。读值、明确回执、旧版请求兜底和实时快照分别处理。
- Windows 测试主机通过实际 SSH 转发连接测试手机，使用独立包与合成数据。原服务的 main 会话留有 LabDraftA，升级后再打开仍在。将同一书签的 DSH 端口改到第二个服务，main 同名记录没有旧稿。填 LabDraftB 并切回，手动重新打开原会话，LabDraftA 保留。当前会话选中项仍遵守原有的最后一次选择规则。
- pocket-go-live 中 c93aa19e64 → 5971a08ffa。复用可见 DSH 侧栏、详情与弹层的现有连接和生命周期，静态视图展示后才探测主机是否提供实时注册通知。手机保持在 UR 面板不动，使用真实插件生成的离线视图和模拟主机。注册实时处理器时原版连接数为零，重开才刷新。修复后收到 changed，再读取视图 d1，只订阅一次，patch d2 后五小时、周摘要和明细均从 93.7%/82.6% 改为 77%/73%，退出面板收到 unsub 并关闭。未为 Agent 隐藏页签或非会话设置增加常驻连接。
- 5e3afe502c。主机第一次切换返回 503，旧界面显示接口名。更新后提示稍后重试，手动重试才重新写入，键盘恢复，模型变成 Alternate，原稿未发送。未验证真实收费账号。
- Windows 核验 protocol、chat、settings、shell、ssh 单元测试并构建测试 APK。共 1,658 项，1,656 项通过，2 项按用例条件跳过，分别依赖 /proc 与 /bin/sh，以及符号链接可用性。Linux 交给 CI 验证。电脑模拟器 Android 11、17 分别通过 5 项 SSH、11 项选择器、41 项插件与 6 项整条会话路径。手机只做轻量检查，重型验证交给 CI。
- 后续继续核对独立网页搜索/抓取供应商、Go 分段状态和音频队列、候选分支的后台连接策略，以及未通过真实账号验证的跨渠道恢复。主机候选分支后续提交按新差异独立核查。

- 2.3.40 主线 8a9d1e8fa0，[工作流 52575643568](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52575643568) 首轮 Android 11 Hive 建房测试失败，重跑该作业通过，正式版 v2.3.40+12300134 已发布。

### 2.3.41 壁纸、拖动排版与 Antigravity 管理记录

- DSH 侧栏展开时，原来用 front 同时决定子代理入口的存在和可点击性。a8a17644b6 分开处理，保留原会话的消息宽度、宿主动作和交互回复，覆盖期间禁止操作。7be8b1869b → 1abbeec816 对照正文断行、下方节点位置和无关子代理。测试机上同一条摘要在拖动中从两行变一行的问题可复现，修复后拖动中和关闭后均为两行，表格和代码位置一致。
- 6b04fe491d → 1436f52f90、b68c8795eb。深色主题不透明卡片原来被当成 100% 白底，文字保护会盖住整张壁纸。改用基础材质的提亮范围，根据实际裁剪、方向和图像明暗绘制遮罩，保护开启时保留图片细节，按需调整正文、次要文字与时间。亮度滑块复用基础采样。测试机对照同一张海滩图的开关、主题、预览和两个聊天入口。强反差自定义主题的局部卡片仍需跟进。
- 反复刷新仍出现卸载失败提示。早期版本和自更新后可能缺少当前文件的管理记录，不能从已登录推断安装来源。核对 [官方 Linux ARM64 清单](https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/linux_arm64.json) 与 1.6.5 归档 SHA-512 后，独立计算程序大小 354112488 字节及 SHA-256 1358e4e48e59cb27444b34ae3e3dd8748486100ec76d643b187adccd0d0147ab。核验只支持该程序、Pocket 标准 ARM64 guest 路径和明确确认。仅创建或替换合规记录，不下载、不改程序和账号，不自动卸载。刷新不会请求接管。
- fix/agy-install-proof 的 525bd27bf7 → 694edeb660、625a81bf0a → bb065eb3c0。复用原有卸载校验。原文件、先前记录、会话与登录、等待超时和连接取消在写入前复核。fix/agy-verify-ui 的 864b05be6a → c713520c26、2e5f2cfec4 → 6dddbe8b06，六语言 5b7befaa23。成功必须有确认与匹配的管理权限。核验结果只读回权限，不触发新一轮 CLI 版本、登录或模型探测。
- Windows 端 protocol、settings、shell、chat 单测 1,626 项，1,625 通过，1 项按条件跳过。Node 定向 60 项通过。扩大到安装套件后 25 项在 Windows 创建符号链接时返回 EPERM，10 项跳过，交由 Linux CI。Android 11、17 电脑模拟器各通过 25 项设置、2 项侧栏和相关聊天、宿主动作及 Hive 建房回归。a0d7adf9f7 修正上次 CI 中软键盘动画期间点错建房选项的测试，核对每一步选择，不删除用例。
- 测试手机独立包，模拟账号与主机路径，实际调用 Windows 上的桥接模块，使用官方程序文件，版本与登录探测为桩。取消零次提交，确认一次核验加一次 only:[] 查询，显示管理成功；未执行官方 CLI、卸载或改动个人账号。真实设备内安装来源、非标准路径、其他版本及个人账号均未验证。手机只做轻量检查，重型验证交给 CI。

### 后续验收

- 用户确认 Agent 与 DSH 两条路径都经常丢失发送回执。主代理负责 Agent，audit 负责 DSH。保留输入、附件和会话，按请求标识回查，区分未发送、已入队和已开始执行，能暂存和撤回，不静默重发。
- theme 负责设置头像、菜单图标和条目在导航、返回、退出账号与切换连接时的稳定性。swipe 负责从能力页进入插件设置的等待时间和重复访问。已核对 e57809a09c、b52b77ced5、088ab67cce、4b2db21360、f3d881fb42 均在主线。upstream/main 仍为 8d197d8a9f，候选分支新增 e2d50eea70，另行核对新增插件安装、计划管理与更新来源。

- 2.3.41 主线 64a21b34d0，[工作流 52585659958](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52585659958) 十项全部通过。正式版 v2.3.41+12300229 已核对 APK 哈希和证书，覆盖安装测试手机并进入引导页。未重置正式包数据。

### 2.3.42 消息送达与设置体验

- 2026-12-30 复核 upstream/main 仍为 8d197d8a9f。候选分支 0549437ec9 含系统分享、Web 登录和附件交互，未整包合入。继续评估其 Android 原生场景。既有旧工作树保留。手机只做轻量检查，重型验证交给 CI。
- 设置与账号 ae4c59d141 → 6839bb6712。隔离预览模拟账号延迟 400 ms，放慢页面切换观察露在下层的页面，进入个性化、账号详情再返回，订阅 1 次、读资料 1 次、查余额 1 次。切账号再读资料，头像与昵称都改成新账号。未读取个人登录数据。
- 能力分组的插件设置 06773d7f24 → 55b74ae0b9、321c5e42d0 → 4433cd4e94、05c248b978 → c2e10f4eff、2f2c614e2a → 2752c8b512。隔离手机对照前两个改动，从点击到示例 Web 控件可操作。清单每次加 350 ms 延迟时，原来两次分别 2148/2110 ms，修改后 1450/1291 ms。无额外延迟时 754/637 → 673/559 ms。每次由两轮清单复核减至一轮，一轮包括匿名拒绝和签名读取。保留插件包与页面注册校验。此夹具未开启原生配置扫描，不能用于量化后两个改动和 UR 真实服务耗时。
- DSH 暂存与撤回 a104a07a5f → b690ec2506、f3cd5cad54 → d9a2f081de、e22fd1ac82 → 3efd14621d、786cd74c14 → e1d715bad4、81266244eb → d73a6a98ff。手机测试发现核对后第一帧正确回显，旧编辑器仍会将原文写回。现按挂载时的草稿版本拒绝过期写回，同样文案的旧消息不能确认下一条。复核两次手动提交各一个请求，核对无额外提交。中继工作区上传后撤回按原请求、渲染全文与附件身份匹配，不猜测或剪裁路径。首发前的暂存按同一登录的独立键存储。
- Agent 发送 340ff73a82、a16a835488、ec99f2ac4e、3fe6258f74 → 1d8a0b4962、9225fae0d0 → ad1dfc6be2、722ec127a9。运行中的测试会话用模拟 Antigravity 接收 queue，手动撤回后取回原稿，一次提交、一次撤回。lost 的第一次核对为空，手动核对取到同一 ID 的确认，全程一次提交。未连接真实收费模型。Codex 和 Claude 的私有队列保留原稿至明确接手，仅由支持撤回的 ACP 主机提供排队撤回。旧主机不校验新加的实例参数，两端更新后才有完整保护。
- 暂存仅在本次登录内存中，各有 30 条及附件 32 MiB 总限制。删除暂存记录不等于撤回。已提交给 CLI 的消息没有承诺可撤销。独立宿主与桥接宿主的两份接口保持一致。Windows 定向 Node 104 项通过，2 项因平台跳过。更大范围另有两个依赖 POSIX 假命令的用例在 Windows 和基线均失败，交 Linux CI。
- 最终集成 2f2c614e2a → 2752c8b512。带 Web 标记的入口复核后可直达，手动从失败页打开 Web 再返回不会自动重试嵌入。Windows 五个 Kotlin 模块 1,837 通过、1 项条件跳过。电脑模拟器 Android 11 和 17 各通过 Agent 页面 62 项、插件及 Web 返回 21 项、首发托盘与工作区附件 2 项、发送和核对主路径 8 项。手机独立包已观察未分配新对话暂存，清空输入后出现一条暂存，无创建或提交。待 CI 验证发布。

- 主线 e84fb1adb1 的 [CI 52593452566](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52593452566) 未发布。Android 11 平台组引用发送测试发现未共享原始草稿，端到端测试在首发模型被拒绝后未能等到模型按钮。构建、验证、聊天及设置组通过。两项失败均保留回归，并入 2.3.43。

### 2.3.43 · 辅助模型、滚动与返回

- 用户报告主题编辑上滑后持续上下跳动，要求检查所有页面。主代理负责实机复现和集成，theme 检查编辑入口，swipe 检查共用设置布局，audit 检查其他原生页面。重点看手势结束后高度、锚点和索引是否往复。
- 本机引擎系统返回会退到桌面，用户怀疑与未自动登录引擎有关。分启动自动登录成功、未登录、设置和聊天内主动进入，比较系统手势、返回键与工具栏箭头。核查同类根页面和恢复路径。两项待验证，未列为 2.3.42 已修复。

- 用户截图 16041 显示辅助模型无法修改。主代理核查 RC2 的 settings/describe、models/catalog 与 settings/mutate。上游实际使用策略和提供商模型对象的联合字段，原版 257534fcbf 只测了操作序列，未识别这个字段。630080ab40、fecba0586c 专门处理此类字段，保持命名空间、锁定、登录、版本和读回应答限制。bb2c2d0378 → a06bd920f6 验证搜索、选择、思考深度、继承、跟随和恢复自动。97a196fd00 → 7e3f713064 覆盖写前共享版本变化和写后配置缺失。bd8344488f → 7526186405 补独立子代理默认模型，保留白名单。
- 手机隔离包接 Windows 上的实际 DSH 0.4.0-rc.2，独立目录、模拟提供商。旧包入口变灰已复现，也遇到一次初读错误重试后恢复，未确定该次初读错误根因。新包将默认由自动改为 B1，会话标题从继承改为跟随对话 A1，退出重进后仍显示这两项。主机读回两条记录各增加一个版本。此处未修改用户的实际设置和账户。
- 滚动与手势详见[原生页面检查](native-scroll-navigation-2026-12-30.md)。5cb21b008c → fcb8fbda23、0f0e37a0e4 → ff2d3a4f0f、0f72e47d04 → 4b2685426d、20da87c6fa → e68b07834a、bfb25952f7 → 0d237de1d5。33413d84dc → 8479cd720f，Android 11 的回执测试对齐真实窗口配置，并用拖动抢回滚动控制。19fce40c00 统一独立 Agent 页的草稿及发件记录。e80d364039 给被拒绝的新对话模型提供直接重选入口，区分登录、重连和重选。
- 95de999e22、7bcac10aca → 4f95d511c1。本机进程替换导致未登录状态与嵌入式引擎根页没有系统返回处理是两个问题。隔离手机旧版复现两者，新版回到聊天或设置。远程主机返回连接选择页。确认普通进程替换后两代各登录一次。未对个人运行中的引擎发出重启指令。
- 本次新增临时工作树均已对账并移除，原有独立工作和参考基线保留。手机只做轻量检查，重型验证交给 CI。

- Windows 五模块测试 1,847 项通过，1 项条件跳过。Android 11 和 17 电脑模拟器各通过 Agent 相关三类 103 项、首发拒绝/目录读取/同名模型与工作区 5 项。另已核对设置返回与自动登录、语音、主题工坊及壁纸、辅助模型和子代理默认选择。CI 仍需覆盖完整签名构建和其他设备用例，未把测试宿主的结果外推到所有真实 CLI 账户。

- 正式候选 f99bc70815 的设置与引擎参数 24 项、聊天选模 5 项，电脑模拟器 Android 11 和 17 各通过。实机用隔离包重启后，辅助模型保留前次设置，B1 改为 A2 仅更新默认项，不影响标题任务的 A1。

- 2.3.43 主线 f99bc70815 的 [CI 52599962365](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52599962365/job/162762997295) 在 Android 11 平台分组 124 项中有一项失败，Agent 收到迟到的回执后，点击“回到最新”未显示最后一行。未签名发布，改动和说明随 2.3.44 一起交付。

### 2.3.44 · 停留后首次读取与聊天底部遮挡

- 在 2.3.43 的手机隔离包进入“设置 → 引擎参数 → 子代理”，停留后第一次看不到目录，点重试后可用。实测关闭允许 AI 自选模型仍可把默认模型改为 A2。电脑 Android 11 的独立诊断包接同一 DSH 0.4.0-rc.2，在响应头读取处记录到 EOF，重试得到完整目录。未把诊断打印带进产品。
- 旧版 d6e16c449b 已允许在模型目录中断后再读一次，但同一个 HTTP 连接池可能还有其他已过期的空闲连接。146997f45d → ba695ead32 用并发建立的两条连接核实失效和替换。ebf8988666 → 3e6b0e7982 检查设置读取及变更确认。c8839b0574 将恢复范围限制在模型目录、设置描述与会话列表，断流后在原登录下补读一次。已知 HTTP 拒绝保留原状态，写入、发送与创建不自动重放。
- 加入空闲连接清理后在 Redmi K20 Pro 和电脑 Android 11 重新进入引擎参数，停留后打开子代理，首次显示已保存的 A2。手机再进辅助模型时一次读到 A2 和标题 A1。最终增加重读前登录归属及能力复核，Windows 六个 Kotlin 模块测试 1,869 通过、1 项条件跳过。未连接个人付费账户。手机只做轻量检查，重型验证交给 CI。
- 电脑 Android 11 和 17 上各通过设置和引擎参数 24 项、聊天选模 5 项。复查所有分支发现 31b5f5d440 的共用聊天布局仍在使用，底栏测量漏算了当前窗口未由上级消耗的导航栏和输入法高度。调整测量顺序，保留原有滚动和输入行为。Android 11 三键导航小屏与 Android 17 手势导航在旧布局下均复现两项遮挡，键盘关闭后的按钮下缘分别压入操作区 94 和 36 像素，键盘打开时最后一条消息下缘分别低于操作区上缘 880 和 984 像素。CI 没记录落点，无法反推当时实际触碰位置。
- e68e6c677b 在共用 ChatChromeFrame 上测量完整底栏，测试在实际单击前检查按钮和输入栏是否重叠，单击后确认最后一条消息完全在底栏上面。Android 11 与 17 各通过 6 项 Agent 回执、8 项阅读位置和 5 项主聊天选模。
- 另做停留截图时发现，Android 11 的组件测试窗口可能额外上移，窗口内坐标断言仍然通过。0c1b622154 将测试的 adjustResize 调到清单，与应用原本的启动设置对齐。正式窗口没有新增位移补偿。电脑上用 NativeMainActivity 的独立 smoke 应用接入模拟主机，三键导航 Android 11 和手势导航 Android 17 均核对了 DSH、Agent 新会话和 40 条历史。弹出软键盘后输入栏在键盘上方，标题可见，Agent 历史最后一条仍能读到。用于截图的临时停顿和诊断日志已去除。
- 0c1b622154 全部 Agent 界面 124 项在 Windows 模拟器 Android 11 与 Android 17 各通过一次，包含 2.3.43 的失败用例。发布脚本 6 项检查通过。正式版状态以 GitHub Actions 和 Release 为准。手机只做轻量检查，重型验证交给 CI。

### 2.3.45 · 12 月 30 日接续用户改动

- 从 509f05392e 快进到用户提交 989b873971。已刷新 origin 和 upstream、核实全部引用与工作树，保留现有 Hive、日志及附件。正式上游 main 仍在 8d197d8a9f，候选分支从 7a4a5b3941 到 8b52598b8b，按实际能力适配。原发布运行 52669000524 失败，2.3.45 尚待重发。主代理负责集成、安卓验证和分批发布。手机只做轻量检查，重型验证交给 CI。
- 主机 63eb5cf463 与 e9b1043040 修复 AGY 失败退出及目录、实例与关闭竞争。d8203a66af、9961ad51d5 接回编译、返回导航、草稿保护和模型重读。额度 a75bea2996 经 f3b7cde593 合入，识别主机实例与授权变更。d038cf2d03 对接候选上游离线管理，cf8a49434c 保留未就绪额度条文字，待 Android 旧桥校验。
- 电脑隔离模拟器复现用户新版本中普通 Agent 返回退出、侧栏标题被挤成碎片、筛选 Alpha 时会误关 Beta、返回渠道管理后旧线路持续显示。Android 17 额外复现 DSH 胶囊滚出屏幕及键盘可能挤走计划确认。改动按确认名单和实例执行并校验回执，改名和移除同步更新各目录。真实 CLI 不做删除实验。
- 接续核对由主代理跟进。渠道读数跨页失效与迟到结果、插件首次空目录及重复写入、Agent 与 DSH 发送重试归属、子代理层级和终端工作目录仍需逐项验证。候选上游新增的网关实际回退模型与 Pi 同端点重存元数据也需对照。手机只做轻量检查，重型验证交给 CI。

- 12 月 30 日，用户再次强调从实际使用出发。进入页面不等待后台读取。相同授权下先展示已有内容，保持当前位置、草稿和按钮，避免先闪加载文字、整页清空、整页禁用。仅缺数据的动作按需核实。跨账号不展示旧账号数据。界面回归要包含慢返回、快速跳页和真实点击。
- 0b340d69d2 及 f9622a274b 将侧栏动作限定在确认范围，关闭以实例回执为准，离线改名同步更新已休眠对话。电脑 Android 11 的隔离主机不推送结束通知，页面仍从运行中切为已休眠，改名也同步到标题。模拟器 11、17 各通过 5 条主页操作及 9 条抽屉操作。d3801eff9e、918e9dbfee 合入首次插件补读、旧额度条和防止重复写入，两端各通过 8 条插件界面用例。
- 4a7229dfc6、d0199f25c6 和 2b3b840efd 分离授权和界面连接，切换后按实际线路使用默认模型。第一次渠道返回测试见到两次读取，d0199f25c6 后两端各复测两次，均只补读一次。待实际渠道和账号验证。主代理继续跟踪子代理父级与终端归属、额外阻塞界面、回执不明时浅层重试误发风险和发布流程。

- 12 月 30 日续。06fe6d8287、79cf91d088、ef3c962def 限定重试对象。cacdff5225 补撤回反馈。Android 11 隔离账号模拟明确拒收、手动重试、排队、撤回失败、复查仍在队列、再撤回、放回输入框。主机记录两次 submit 对应两次主动发送，放回未提交。模拟断网回执、跨编辑和主动撤回继续保留在 CI。
- 5445eef926、e8d7a49924 后复查真实点击。延迟四秒读额度时，测试曾漏掉贴顶及下方按键移动。以弹层内实际内容与上下文位置作为验收点。Android 11 窄屏通过标题改名，软键盘弹出时原先连续三次丢失对话框。实际滑出侧栏改名路径可正常提交。
- 9b4f9c2ac3、fb8922bc23、decc84c7ea 已合并本地主线，来自 fix/245-children。普通返回、祖先跳转、子会话终端与模型切换分开验证。子代理任务组继续负责草稿终端在页面切换时的目录归属、Team 名册早于目录返回导致的空退和刷新重排。主代理跟进账号管理返回、Pi 停用渠道、会话目录与运行实例身份，以及插件首次加载、UR 重连、无阻塞的模型和辅助模型选择。手机只做轻量检查，重型验证交给 CI。

- 1bd6a47e89、247a253548 已从 fix/245-children 补入本地主线，修复聊天页暂停后终端丢失目录。旧主机只有在登录与空白归属均能核实时才复用自己的空白会话。编译、真实入口与旧主机待验证。
- d43bedefab 将改名编辑器移到会话层。Android 11 模拟器实际设为 960 × 2100、480 dpi，软键盘开启，从标题与左滑入口连续输入并按完成，主机各收一次改名，原聊天草稿保留。原来的测试仍然失败，固定高度会随键盘重算像素密度，改为固定 320 dp 宽并分两次输入。用量延迟四秒时前后截图与控件坐标均显示关闭键和上下文刷新保持原位。另发现全屏详情浅色背景下系统栏白字，主代理跟进共用窗口样式。

### 12 月 30 日 · 2.3.45 同步与账号往返

- 已从 509f05392e 快进到用户提交 989b873971，保留既有管理和前后台解耦。已核对 origin、upstream、全部本地分支和工作树。upstream/main 8d197d8a9f 的长任务处理已有等价实现 2c7e7e3adc。保留其他人的改动和参考树。原 52669000524 在编译或验证阶段失败。9961ad51d5、ceeec68eab、f05b21147d、fc49ae81bc 恢复构建、主机用例与产物检查，fdf33c4d99 修正终端测试清理时卡住的问题。
- 47e61cd7f3、f8a1a80506 复用已确认渠道信息。Windows 上的 Android 11 隔离实例 41 项账号、渠道检查通过。1bd6a47e89、247a253548 的终端路径在 11、17 上各过 4 项导航回归，外接老主机待真实复验。
- fix/245-roster 的 68e00d2d90、72f35d6b08、1930dd0801、34011a76af、100e400677 及 fix/245-probes 的 340936129d、e0c9fbf551、93e60ae92d、b36f0ea1ba 已快进合入本地 main，临时树核对后清理。管理入口与历史标题分开归属，未落盘会话仅连接原进程，处理断线、目录变化和乱序探测。
- 61069c54f5、bade66a7d4、32d0c547d7 覆盖新建前的归属、正文、引用、待发项、附件、旧回执、缓存失效及错误提示。Android 11 上两组隔离身份共用主机、目录和编号，A 暂存并输入 → B 冲突 → 连接 B 并输入 → A → B，分别可找回己方草稿。四次实时连接无 create、submit。再次安装测试包后同主机进程的文字草稿仍在，暂存仅本次登录。旧进程占用时仍停留历史页，说明到 Agent 设置的正在运行列表查看。账号标识是主机进程生成的，不能证明归属的旧稿不自动迁移。
- 人工模拟历史延迟 3.8 秒，原两行在同一位置，第三行补到下方。首次打开抽屉时故意返回 busy，三行都在，没有提示重试。旧账号先回 catalog-stale 时曾显示读不到历史，32d0c547d7 后同一秒重新读取正确范围，界面显示新账号。Android 11 草稿相关 8 项、抽屉 6 项通过。桌面 JVM 七个模块累计 2001 通过、1 条 Windows 目录链接限制跳过。双宿主目录缓存 42 项通过。完整打包、签名、Linux 及设备矩阵待 CI 验证。
- 对照官方 v2.3.3 的 arm64 包和同源临时 x64 调试包。前者在 PC 模拟器转译时退出，后者关闭不兼容的渲染器后经本地隔离 SSH 成功。手动打开同一段中文会话、左滑、查看当前模型和选择器。主代理继续跟进表格填充与顶栏透字、模型目录切换、辅助模型保存、插件首开和 UR 重连、窗口图标、Agent 设置与多 CLI 能力。未用用户账号、未操作真实历史。测试手机目前未出现在设备列表，手机只做轻量检查，重型验证交给 CI。
- 2.3.45 发布检查 52701290705 拦下 cf8a49434c 的 SDK 和内置开发包副本缺口。已从运行时同步清单，补回 check.test.js 依赖的上游 8d197d8a9f 示例作为纯测试输入，同时验证了 3 个旧格式清单和当前模板在真实 DSH Core RC2 的版本范围判断。PC 运行插件与桥接 220 项通过，类型检查另跑通过，Windows 创建符号链接受限，待 Linux CI 验证。Android 11、17 模拟器各自额外通过 Agent 18 项、会话 6 项、发送 7 项。
- 同轮 platform 的 AgentKeyPageTest 在保存后直接寻找尚未进入布局的首行，Android 11 模拟器横屏 1420×899、字号 130% 复现 2 项失败。现通过列表滚到目标，保留账户归属与脱敏断言。账号页保存收起键盘，列表刷新不插队，仍允许退出。PC 的 Android 11 横屏与竖屏、Android 17 竖屏各通过 3 项。

## 2026-12-30 16:34 暂停点（关机前）

- 用户要求所有交互优先保留可用内容。后台读取不能把已显示的页面挤走。多代理只读并行、修改串行，手机只做轻量检查，重型验证交给 CI。保护用户现存改动和登录，不清理其他工作树和 .codex-attachments。
- 开工已同步用户改动 989b873971，最新已发布 2.3.45 为 e24a72ae0e，GitHub Actions 52705346077 含签名、发布和更新信息均成功。公开 v2.3.45+12301546 的 arm64 包 SHA256 为 4a14106bafebe151334986992db4c1645007da0fd312536cb3c04b4f6b5d2cbf，已下载验签。
- 下一批仅本地 main，未推送、未改版本和发布说明。fix/245-panels 的 741f59a565 经 fce160d7e3 集成，43deae4a34 缩窄嵌入设置的复查。fix/245-models 至 2b91e743fc 快进合入，含 DSH 模型、辅助模型、父模型授权与附加设置重试。两个临时工作树、临时分支和已合入的集成分支已清理。
- 63d0588c29 修正无关账号重试。Windows 电脑两台隔离模拟器 Android 11/17 的模型选择器各 14 项、附加设置各 13 项通过。辅助模型预检中返回、派发后返回和换授权均已测。插件详情模拟慢 6 秒和账号观察超时 20 秒后，UR 面板未移位。截图在 .build/s246-c46duringC、c46settledC、c46settled23.png。Windows 定向构建 resume245-conn46a 成功。新增撤权用例之前错误地在列表内寻找固定工具栏，acaf016f4d 改为直接点击，尚未重跑该用例。
- 838d95ab62 限制无会话嵌入设置和隐藏探测页的工作区初始化。PC 的 DSH 0.4.0-rc.2 按 Android 清单去掉桌面模块，UR 0.10.14 真网页配离线服务。此前点两次设置留下 1 条空会话。改后全新临时工作区实测 0 个会话、0 个会话索引且能切到账号与额度，见 .build/s246-mg46C.png、mg46D.png。首次可点仍耗 13.7 秒，未解决提速。新 PluginIslandTest 和完整回归待 CI 验证。debug 预览用 .build/ux246-plugin-preview/init.gradle，绝不能打进正式版。模拟器和临时主机已安排停止，未操作真实账号。手机未被 ADB 识别。PC 夹具 .build/web246mobile.py、ur246.mjs、ux246-host.py、ssh245.py 仅测试用，重启先检查中断状态，勿自动补跑。
- 继续先刷新 origin、upstream，检查全分支和工作树。优先修 AgentOperations.preview 和 AgentController 两个调用点未绑定旧 catalogScope 的问题，同时修改双份 commands.js 和 hub.js。用先换账号、再发同 ID 旧预览验证新账号底层读取零次。待做审批中保留已排队消息撤回、忙时错误先到运行状态后到的列表刷新、缺失 Agent 选中项、AGY 详情仅复检本项。
- 还要修设置未登录走远程主机的前台登记，以及 RemoteHosts 重建时 SSH 行和自动连接开关消失。桌面两份体验复查 HTML 可继续补截图。主题检查键盘不该触发壁纸重解码、编辑页滚动、窄屏标题、顶栏透字、表格、系统栏、预览轻量模式。Kiro V3 仅现有连接明确声明 _kiro/account/getUsage 时可接，换号清额度，不能全量覆盖含额外补丁的 vendor。其他 CLI 研究及需求沿用本清单。小批发布前先核对版本和 RELEASE_NOTES.md，禁止仅为触发 CI 推送。

## 2026-12-30 第一条消息和停止

- 用户反馈 Pi 新建后发送必败、重试无效、删除后一直显示正在停止。需把删除暂存、撤回队列、停止轮次和真正删除历史分开验收。未删除用户任何历史。手机只做轻量检查，重型验证交给 CI。
- Windows 临时工作区使用 Pi 1.10、pi-acp 0.0.36、两种宿主和本机回环模型。旧版在启动说明后凭空进入一轮，首发和重试都报取消未收敛，模型请求数为零。30b9cdd3ee 仅将同一新会话首次精确匹配的启动消息归为说明，其余相同正文仍可正常显示。b1b4622b9d 在侧栏呈现。两种宿主分别复测首条、第二条和取消。d90ea74848 保护零保活时的首个订阅，订阅者离开照常释放。2ffea48952 解决空闲约 7 秒后写请求误用已失效连接。eb458e03a8、53928c2604、2a8f3852a4 和 538a74bc70 处理停止中的输入、过期连接、迟到的可选模型和首发顺序。明确失败才允许按原意重试，状态不明不能悄悄重放。
- 真实 Pi 配隔离模型服务，Windows 模拟器另验空闲、正常回复、拒绝请求和停止。其他 ACP 预置 agy、opencode、qwen、kiro、perch、devin 以及 pi、自定义、独立 DSH 以协议夹具核查冷启动、首发与第二次发送。Codex、Claude 用 27a4c2d81f 的模拟 SDK/服务端补齐两次发送，3 项通过。未使用个人账号逐个实发。关注后续各 CLI 的账号与渠道兼容、取消、失败后编辑、权限审批中的暂存和撤回。
- Agent 冷启动回归放在 pocket.yml 原会话任务和宿主任务。29 项专项通过。较广的 Windows 宿主组合中 190/192 通过，两个 AGY 符号链接夹具受 Windows EPERM 限制，待 Linux CI。a257ab4716、74fda22f91 的 Agent 模型与子代理场景已在两端模拟器各验 5 项。集成 a400d63097 后 Android 11 和 17 各通过 8 项，包括 401 后恢复原文、完整保留已有引用和文字、暂存满时拒绝覆盖、消息已被替换后旧菜单不能误改。实体机上的正式包和隔离测试包分开，不将模拟器结果记作用户主机实测。

## 2026-12-30 发布后再验首发、取消和历史

- 2.3.46 发布提交 a6ec04842f。第二轮 52747650334 在双栈环境命中另一回环地址，ce8d54f256 固定受控的断流端口与地址，保留原断言。实体机点开 UR 后停留再点全部渠道，旧连接空闲时提示未保存且请求没到主机。a6ec04842f 改用独立写连接，真机经隔离 SSH 复测 3 次，分别停留约 10、34、28 秒，每次只发一次。52750931568 的构建、验证、四组界面、签名、发布、差分和元数据都成功。标签 v2.3.46+12302045 与发布说明已对上。
- c3f7904779、9bea7798e7、5eabb35064 经 8e60977659 合入。Windows 真实 Pi 加本地模型，延迟约 12 秒回报取消结果，在 Android 测试客户端验证等待期间输入、状态刷新和草稿保留。模拟 401 只对确切认证失败展示账号或渠道建议。明确失效实例中仍有的本地队列副本可还原或丢弃。不能把状态未知当作没发出，删除本地稿不代表删除 CLI 历史。
- a11b75afd3、eed27ae89a、b583119fe9 经 d466a1e564 合入。换号时隔离历史预览与 Codex 复制确认，先确认 Antigravity 历史位置再启动，子代理轮次、设置和费用隔离。两种宿主的目录及子代理相关测试合计 107 项通过。还需覆盖 Pi 同端点改名后模型元数据、默认模型与已选账号一致性，及在忙碌时打开不同入口的会话列表。
- Windows 上用隔离配置和本机模型验证 Kilo 7.11.3 的 `kilo acp`。两种宿主的自定义 Agent 均首条、第二条、列历史和恢复成功。两次发言另有一笔标题请求。模拟慢回复，停止后可继续发送。能力通过 configOptions 报告，不能要求旧 models 字段。计划把现有模板补成引导，说明登录与免费模型的数据处理，不能替用户决定发送内容。Android 本地 CLI 和在线账号尚未验证。Freebuff 0.2.39 的命令入口没声明 ACP，不以 TUI 代替。
- 手机只做轻量检查，重型验证交给 CI。未操作用户真实账号、云端模型或历史删除。

## 12 月 30 日晚 · 手机本地优先

用户要先拿到 2.3.47 自行使用，等有反馈再安排下一批。手机本机引擎、本机 DSH 和本机 CLI 是主要场景。远程 Agent 属可选功能，已有连接和安全检查需要保留。发布过程研究如何让独立的远程专项检查尽早出结果，避免本地日常交付长时间等待。保留本机首发和原有恢复用例，按功能影响评估分组。

- 从启动到第一轮回复。冷启动后直接打开本机 Pi，新建一次，第一条消息发出一次、等到回复、再发一条。登录失效时保留原文，用户明确重试后才重发。停止中可以写下一条，不自动提交。慢回执单独刷新，返回时核对仍是原会话。先验本地，不要求配对电脑或登录中继。
- 换渠道和账号。沿用同一主机时按实际账号、渠道与会话身份校验。Pi 改显示名或保存相同端点后仍能看到原有模型及其设置，参考上游 6cbd53a547。Antigravity 的 Orchestrator 切换核对已生效的模型、思考级别和当前授权，重复选同一组合不能额外切会话。Devin Fusion 使用已登录 CLI 实际公布的选项。运行中不能把前端兜底的空思考级别当成 CLI 支持的选项下发。
- 区分账号额度、单轮用量和快照时间。Kiro 的专有额度能力须用真实可用的返回结构验收。Kilo 在 Windows 的两种宿主已用隔离模型验证，后续核对手机端发行包、登录和可用模型。Freebuff 现有检查没有证实 ACP 入口。Perch、Devin、Qwen、OpenCode 的个人账号及手机首发仍待实测，不冒充登录。参照上文单独记录每家协议结果。
- 继续用本机插件路径核对 UR 侧栏额度、当前模型和从「能力」进入插件设置的首屏。换号、换主机时清理不再有权看到的内容，其余刷新不抢占正在看的控件。用户已经操作时不模拟点击或自动重开。
- 尚未发布的目录与工作区改动及剩余审查见 [进度表](ux-review-2026-12-30.md)。手机只做轻量检查，重型验证交给 CI。

### 2026-12-30 · 2.3.47 发出后，用户补充本机 Pi 问题

- 旧会话可用。新会话首发报 400「The input you provided is invalid」，重试多次仍然报错。不要假设清除用户数据能解决。对照首次建立与恢复时实际生效的提供商、模型、思考强度、工具和输入，检查报错后修改配置、停止、删除测试会话和再次发送。
- 展开 Bash 无命令或结果。追查实时、历史、停止、失败、长输出、复制、权限、多个调用交错。用户要求全面检查 Pi，研究 ACP 以外的可行方案，优先手机本地，不引入自动切协议或重发。
- 在 Windows 用发布包内的宿主、Pi 1.10.0、pi-acp 0.0.36 和隔离回环模型复现丢输出。模型有意拒绝 xhigh 后可复现同样 400，并能在原生 RPC 中看到参数名。这只是一种重现条件。手机实际被拒字段、账户、上游配置未证实。
