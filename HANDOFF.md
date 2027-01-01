# DSH Pocket · 当前交接

## 2027-01-02 · 2.3.51+1 发布准备与本轮 4 项修复合入本地 main（待推送与 CI 验证）

在 `82768ae3ce` 之上完成并合并 4 个 Worker 任务，本地 `main` HEAD 为 `5fb4ff8e57`（origin/main 仍为 `52092e9627`，即 `v2.3.50+101012150` 发布提交）；本轮未推送、未发布、未安装，全部 Kotlin/Android/Flutter/Dart 编译与测试均**待 CI 验证**。

- **AGY orchestrator opaque ID 统一识别**（`task_6155c599075c`，3 user / 20 assistant，合并 `048ec2cf4d` / 分支 `e8b45ee4d9`，5 文件 +204/-9）：`AgentController` 新增 `knownPair(id, caps)` 与 `catalogPair(id, setting)`，统一复用 `isAgyOrchestrator(id, label)` 从当前/已保存模型列表与 AGY catalog 识别 orchestrator，覆盖 ACP 返回通用 label 但 catalog 中带 orchestrator label 的 opaque ID；配对模型不再单独恢复旧 effort；`AgentChatDefaultsStore` 的 `agyOrchestratorChoices` 改用 `isAgyOrchestrator`，`picks()` 补读 `models`。回归：`AgentControllerTest`、`AgentChatDefaultsStoreTest`、`AgentSettingsLogicTest`。
- **picker 新会话语义与 NativeConversations 首读重试**（`task_2129590faec7`，2 user / 30 assistant，合并 `5441f8e9e5` / 分支 `9d367d3333`，7 文件 +167/-34）：`AgentRouteEntry.enter` 改以显式 `newChat` 授权（仅空编辑器 Change 传入的 `stillEmpty` 回调仍为空时触发），普通 picker 选择只切换当前引擎不新建；`SelectedBackend.newChat`、`EnginePickerRequest` 与 `ChatEngineChoice` 防止重复点选撤销或误建；`NativeConversations` 抽屉可见性按 `pageCurrent()` 门控，新增 `initialDrawerLive` 使首读 `live()` 共享同一 `HostRead` 预算（`list()` 保持共享异步探测，不叠加第二份预算）。回归：`AgentInitialSessionTest`、`ChatHomeShellModelTest`、`ChatHostModelTest`。
- **剩余设置页与 shell 页面首读重试**（`task_e296da0a342a`，2 user / 48 assistant，合并 `bfb9fcc673` / 分支 `f85e424524`，22 文件 +452/-97）：`AgentSettingsLogic` 增加 `pageCurrent`/`leavePage` 与 `leaveAgyDetail`，对 `list`、`settings`、`agySettings`、`agyModels` 使用 `readWhenReady` 并校验页面仍当前；`Cordis`、`PluginMarket`、`MarketDetails`、`ChannelSettings`、`DevicesPage`、`EngineSettings`、`ProviderSettings`、`SessionLibrary`、`WorkspaceBrowser`、`ShareScreen`、`BotPage` 等首读统一接入重试/离开页面后丢弃结果。新增 `PageReadRetryTest.kt`、`ShellPageReadRetryTest.kt` 并扩展 `CordisTest`、`EngineSettingsLogicTest`、`SessionLibraryLogicTest`。
- **2.3.51+1 发布准备**（`task_b57ef2f21c25`，4 user / 18 assistant，合并 `5fb4ff8e57` / 分支 `cb2f340356`，3 文件 +46/-34）：`app/pubspec.yaml` 与 `app/lib/state/app_info.dart` 升至 `2.3.51+1`；`RELEASE_NOTES.md` 重写为约 50 行，第一行严格为 `# DSH Pocket 2.3.51+1 `（保留 CI 校验所需的末尾空格），覆盖 P2-28 A/B、插件页 P1、Pi RPC 运行时与模型、6 项修复 C/A/D/B、本轮首读重试与 picker/AGY 修复、已知限制与升级注意，全文不含「开发中」「未发布」。合并时合并工具曾把相同 3 个文件副本写入主仓库未提交区，核对与分支提交内容一致后还原主仓库副本并重试合并成功。
- **轻量检查与边界**：`python -I app/tool/l10n_merge.py --check` 通过（122 parts, 9279 keys）；`git diff --check` 仅报 `RELEASE_NOTES.md:1` 的 CI 必需尾随空格；主仓库 `git status --short` 仅保留未跟踪 `.codex-attachments/`。手机未运行任何 Gradle/Android/Flutter/Dart 构建、单测、设备测试、全量静态分析或 APK 构建。
- **后续**：推送 `origin/main` 触发 CI（verify/settings-ui/native-package/android-tests/build/sign/release/sidecar），核对发布资产 `dsh-pocket-2.3.51-arm64.apk`、`metadata-v2.3.51+101012150`、`delta-v2.3.51+101012150` 与 tag `v2.3.51+1`；长期未完项继续跟踪 Pi 新会话 400、ACP 图片回放、旧会话恢复与真机复核。

## 2027-01-02 · 6 项问题（思维翻译 / AGY orchestrator / 会话切换 / 切换 Agent / 当前目录新建 / 启动等待与首读重试）修复合入本地 main（待 CI 验证）

在 `9fb0fa36c4` 之上完成并合并 4 个 Worker 任务（C/A/D/B），全部改动已进入本地 `main`（HEAD `82768ae3ce`），未推送、未发布、未安装，版本号未改；本轮 B/D 的 worktree 与分支已由 Pirten 自动清理，历史残留 worktree/分支未动。

- **C · 问题 5 思维过程翻译未启用仍显示「无法翻译/重试」**（`task_61750c7060c0`，3 user / 23 assistant，合并 `ebf9effaa3` / `42d211da0a`，4 文件 +313/-36）：根因是翻译入口未启用（Host 无端点或 404/网关 `unavailable`/`unsupported`/`METHOD_NOT_ALLOWED`）被当成普通失败并给出重试；`ReasoningTranslation.kt` 新增 `TranslationEndpointAbsent` 与 `DshException.isAbsent(endpoint, kind)`（仅 404、carrier refused 白名单、`gateway/invocation-unavailable` 需 details endpoint 匹配、`gateway/lookup-not-found` details 为空或匹配、relay `METHOD_NOT_ALLOWED` 需 `kind=="remote-relay"`+endpoint+`details["remote"]==true`，不接受 `method-not-found`），`request()` 先检查 `allowsEndpoint`，`limits()` 改用 `readWhenReady(current)` 有界重试并对 absent/传输/协议/502..504 安静降级、403/auth 继续抛出；`ReasoningBody.kt` 将 `limits/probeFailed` 改为 `remember(host, expanded)`，区分 `probeFailed` 与 `translationFailed`，点击入口 `attempt++`，翻译中 absent 安静隐藏。回归：`ReasoningTranslationTest`（+135）、`ReasoningTranslationUiTest`（+113）。
- **A · 问题 1 AGY orchestrator 配对与角色设置无效**（`task_4419cf99cb9c`，2 user / 27 assistant，合并 `439be1534a` / `fe761615bb`，6 文件 +180/-42）：根因是 orchestrator 识别只覆盖部分 ID、catalog 缺 orchestrator 时仍允许配对、AGY 未登录/未验证路由仍展示普通模型与角色选项。`AgentChatDefaultsStore.kt` 新增 `AGY_ORCHESTRATOR = Regex("(?:^|[^a-z0-9])orchestrator(?:$|[^a-z0-9])", IGNORE_CASE)` 与 `isAgyOrchestrator(id, label)`，`agyOrchestratorChoices` 同时按 ID/label 过滤并保留/置顶 `currentValue`；`AgentModelPairing.kt` 的 `isPair` 改用 `isAgyOrchestrator`（Devin 仍 fusion），新增 `offersOrchestrator()`，`modelPreferences(..., signInMissing, allowOrdinaryCatalogModels)` 从 catalog 提取配对且 `canPair = !signInMissing && !beforeFusion() && (!agy || pairs.isNotEmpty())`，defaults 为空且官方路由用 directory、否则合并去重；`AgentPairingSettings` 传 `signInMissing`，角色选项 `selectable` 受 `!agyCatalogFailed && !agyCatalogLoading && offersOrchestrator() && options.isNotEmpty()` 约束；`AgentBackendSettings.kt` 计算 `pairingSignInMissing`（已分配会话不再隐藏）、catalog 仅在 verifiedRoute 且未失败/未加载时传入、`allowOrdinaryCatalogModels = route == Official`、`agyPicker?.takeUnless { pairingSignInMissing }` 传 `currentValue`，`OptionPickerSheet` 改 `selectable`。回归：`AgentSettingsLogicTest`、`AgentSettingsTest`、`AgentChatDefaultsStoreTest`（含 defaults 空/非空含/不含 orchestrator、`allowOrdinaryCatalogModels=false`、`signInMissing` 隐藏、activeChannel 解除、opaque pair 按 label 识别、保存 orchestrator 清 effort、角色选项去重）。
- **D · 问题 4/6 启动等待 20s 与页面首读失败重试**（`task_37de426a7ab6`，2 user / 41 assistant，合并 `b3d7950469` / `61ec712d32`，18 文件 +306/-59）：根因是上一 root 会话探测只做一次/不按 5 秒重探，且各页面首读只在单次 RPC 失败后直接报错。`RootRestartHandoff.checkPreviousRootSession` 初始 probe 后 `repeat(4)` 每 5 秒重探（总预算 20s、最多 5 次），`RuntimeController` 日志同步；`HostRead.kt` 抽出共享 `InterruptedReadBudget`（`waits`/`nextPause(limit)`，`pauses=[250,750,1500,2500]`）与 `HostReadDelay` 测试时钟，新增 `retryLimit(optionalRoute)`（transport 无 cause→2；502..504→4；`gateway/invocation-unavailable` 且 optionalRoute+endpoint→0，其余 6 个 transient code→4；`ConnectException`/`NoRouteToHostException`→4；`SSLException`/`InterruptedIOException`→0；其他带 `IOException` cause 的 transport→2；其余 0）及 `readWhenReady(current, optionalRoute=false, read)`；`SessionDirectory.settingsRpc(endpoint, args, timeout, readyWhile, verify)` 仅对 `settings/describe`、`credentials/describe`、`models/catalog`、`llm/listProviders`、`llm/listConfigurableProviders`、`appAuth/list` 白名单在 `readyWhile != null` 时包 `readWhenReady`（`appAuth/signOut/begin/poll/answer/cancel` 不重试）；`ProviderApi.kt` 增加 `PageRead` 协程上下文、`load(current)` 将 `DshClosedException` 映射为 `ProviderIssue.Offline`；`EngineSettingsApi.kt` 的 `call(..., startup)` 与 `load()` 区分 startup/credentials/models；`DevicesLogic.signedDevices(current)` 与 `PluginInventory.readInventory` 以 `optionalRoute=true` 读取，404/匹配的 invocation-unavailable/relay METHOD_NOT_ALLOWED 安静返回 null；`DevicesPage`、`ProviderSettingsLogic` 传入生命周期判断。回归：`RootRestartHandoffTest`、`ProviderApiTest`、`SessionDirectoryTest`、`DevicesLogicTest`、`EngineSettingsLogicTest`、`PluginInventoryTest`、`PluginSettingsLogicTest`、`PluginSettingsStartupTest`。
- **B · 问题 2/3 会话切换跳动与切换 Agent/当前目录新建会话**（`task_a28579c68220`，2 user / 48 assistant，合并 `45258d417f` / `82768ae3ce`，15 文件 +468/-123）：根因包括 drawer 缓存按旧 source 闭包读取、列表刷新期间点击按对象身份解析失败并静默丢弃、`owns()` 用 `newChatCwd()` 比较导致切目录后失效、`selectSession` 多 live 候选误报 `SessionChanged`、AGY 保存确认要求 cwd 严格一致、切换会话失败时 `rejectAll` 波及全部 backend、切换 Agent 时 `owner` 按单一 grant 清空全部编辑器且 `AgentRouteEntry` 重入只按 controller 身份判断、新建会话在未选目录时不可用且使用 defaultCwd。修复：`ChatAgentDrawer` 用 `rememberUpdatedState`/`remember(owner, backendId, workspace)` 与 `valid(now)` 校验、按 key/instanceId 解析最新行、`page` 仅在 history 变化时替换、`saveSnapshot` 异常吞掉但重抛取消；`AgentDrawerBinding.owns()` 改按 `catalogRevision` + `!changingSessions`；`AgentSessionSnapshotStore` 修复 supplemental 回退、`reject(id, shown)` 身份校验与 `remove` 仅对存在 entry 生效；`AgentController.selectSession` 过滤 disposed、按 key/backend/session/store.accepts/scope/cwd 或 AGY URI 匹配并 `distinctBy` 后 `singleOrNull`；`confirmSaved` 允许 AGY cwd 差异但要求 catalogScope 精确匹配与 `resolvedAgyDirectory`，新增 `confirmedWhileOpening`；`changeSessions(backend, block)` 异常仅 `reject(backend, affected)`；`EmbeddedAgentStore` 按 backend 维护 `owners`，仅 grant 变化清空，visit 变化仅在 `requiresNewEditor` 时清对应编辑器，`NativeConversations` 改用 `key(agentOwner)`；`AgentRoute` 增加 `AgentEntryTarget.embedded`、`AgentEntryTarget` 变化重入与 `startIfEmpty`，embedded 不再清空 modeDefaults/sessionSnapshots；`agentDrawer` 不再要求已选目录，新增 `model.agentWorkspacePath`（仅选中 workspace，不混 defaultCwd），`startNew(backendId, directory)` 重载与 `agent-backends/catalog-stale` 身份校验；`applyNewChatDefaults` 允许 AGY paired orchestrator 跳过列表校验但仍需 `pushedConfig` 确认。回归：`AgentControllerTest`（+5 用例）、`AgentInitialSessionTest`（+2）、`ChatHomeShellTest` androidTest（+1）、`AgentSessionSnapshotStoreTest`（+1）、`ChatHomeShellModelTest`（+2）、`ChatHostModelTest`（+2）。
- **验证边界**：手机宿主仅做只读审查、`git diff --check`、`git status --short`、`git worktree list`、`git branch -vv` 与 L10n 轻量检查（`python -I app/tool/l10n_merge.py --check`）；未运行任何 Gradle/Android/Flutter/Dart 构建、单测、设备测试、全量静态分析或 APK 构建，全部 Kotlin/Android 编译与测试**待 CI 验证**。
- **剩余 follow-up**：① D 的页面首读清单仍有 scope 外页面未纳入（`AgentChannelEntry.kt:56,359,363,368`、`AgentChannelSheet.kt:72,88`、`AgentModelPairing.kt:137`、`ChannelSettings.kt:120`、`Cordis.kt:43`、`DevicesPage.kt:191`、`EngineSettings.kt:454`、`MarketDetails.kt:256`、`PluginMarket.kt:210,213`、`ProviderSettings.kt:288`、`SessionLibrary.kt:364`、`WorkspaceBrowser.kt:709`、`WorkspaceFileTransfers.kt:482`、`ShareScreen.kt:320,398`、`BotPage.kt:235,329`、`NativeConversations.kt:2239,2639`、`SetupAccess.kt:210-300`）；② A 与 B 对 AGY orchestrator 的识别口径不同：A 的 `isAgyOrchestrator` 同时匹配 ID 与 label（支持 opaque ID + label 含 orchestrator，分隔符 `[^a-z0-9]`），B 的 `applyNewChatDefaults` 仅拿到 model id 并使用 `(?:^|[-_.])orchestrator(?:$|[-_.])`，opaque-by-label 且不在 `caps.models` 的 orchestrator 仍可能 `ConfigUnconfirmed`，后续需在 Host/模型信息侧传递 label 或统一正则；③ B 中 picker 选择同 backend 且已有连接会话时 `startIfEmpty=false` 不新建，交互预期待真机确认。

## 2027-01-02 · Android 显式选择 Pi ACP/RPC 并按 Host 回读显示协议与模型合入本地 main（待 CI 验证）

- **任务与落点**：`task_4ff20ea44b7e`（2 user / 30 assistant，合并 `9fb0fa36c4`，23 文件 +339/-14）完成 Pi RPC 运行时移植后的 Android 侧选择与回读；`AgentOperations.settings` 新增严格 `piTransport` 写入（仅接受 `acp`/`rpc`），`AgentBackendInfo` 与 `AgentHostSettings` 增加 `piTransport`/`piTransportReported`（未上报的旧 Host 视为只读 ACP，不确认写入）；`AgentSettingsLogic.setPiTransport` 先校验 ownership/安装/未禁用/limits 已上报，写后必须回读匹配才清除 saving，失败/不匹配/缺失确认不重发；`AgentBackendSettings` 在 `acp:pi` 已验证时展示协议行与选择弹窗（保存中禁用、`PiTransport` 标签），`AgentSettings` 的 `ChoiceDialog` 泛化为支持字符串并增加 tag 参数；`AgentChatChrome.modelName` 保留 Pi 模型 provider 前缀回读（去除 `route/` 前缀与 `(route)` 后缀），`AgentControls` 抽出 `controlOptionLabel` 以完整 key 回读模型/effort；补齐 6 语言 l10n 键。回归：`AgentOperationsTest`、`AgentControlsTest`、`AgentSettingsLogicTest`、`AgentSettingsTest`。
- **收尾说明**：该任务已合并，`task_4ff20ea44b7e` 已幂等收尾，未重复 merge。手机未运行 Kotlin/Android 编译或测试，全部**待 CI 验证**；未推送、发布或安装。

## 2027-01-02 · Pi RPC 运行时移植与 5 项前置加固合入本地 main（待 CI 验证）

在 `65ddc3c276` 之上完成并合并 Pi RPC 运行时（`task_25b016bba8ce`，2 user / 38 assistant，合并 `48e836a8b6`，23 文件 +3095/-35），未推送、未发布、未安装，版本号未改：

- **移植范围**：从本地 WIP `ux246/pirpc48` 的 `ef9eb6bb86` 精确移植 Pi 原生 RPC 运行时到 `runtime/agent-host/lib/agents/` 与 `runtime/bridge/dsh-go-bridge/lib/agents/`（两份 9 文件逐字节一致），保留主线已移除 `codexExtendedContext` 的现状；新增 `pi-process.js`、`pi-history.js`、`pi-transcript.js`、`pi-dialogs.js`、`pi-rpc.js` 并接入 `hub.js`/`commands.js`/`login.js`/`session-settings.js`；CI 清单加入 `runtime/tests/pocket-pi-rpc.test.mjs`，构建与发布清单加入 5 个 `pi-*.js`。
- **契约**：默认保持 ACP，`piTransport` 仅接受 `acp`/`rpc`（默认 `acp`），`agent.list` 对 `acp:pi` 返回 `piTransport`，`capabilities.models.current` 回读模型 key；live 会话保持打开时的 transport；不静默切换协议或自动换协议重发。保留图片图文/纯图历史回放、命令行/工具输出/退出码、问题 select/confirm/editor、400 参数白名单、停止/撤回、会话文件空/替换/歧义与 ACP session-map 身份校验、`PI_TEST_MISMATCH`，以及封闭错误词表和不泄露 `PRIVATE_MARKER`/原始请求体/凭据/base64。
- **5 项前置加固**：① 取消跟踪挂起 `prompt` 结算，迟到 `started/queued` 立即致命终止并返回 `outcome:'unknown'`/`cancel-result-unknown`，输入钩子取消继续拒绝后续问题；② 所有 `get_state`/读写前后校验 `sessionId`/`sessionFile`，变化即 `session-changed`、停止事件与历史归属、清空对话框/活动状态并安全 dispose；③ 运行中、空闲、启动阶段异常退出均明确错误/disposed、释放资源、拒绝后续提交且不影响其他会话；④ 超过 `MAX_FRAME`（32MB）安全失败为 `pi-rpc-too-large` 并释放进程，错误文本不含帧内容；⑤ 缺少 `get_available_thinking_levels`/`get_commands` 或 `prompt` 缺少/未知 `disposition` 时报 `pi-rpc-version` 并释放会话。
- **验证边界**：手机宿主仅运行 `node --test runtime/tests/pocket-pi-rpc.test.mjs`（36 项通过，standalone/bridge 各 18 项）、`node --test runtime/tests/agent-host-settings.test.mjs`（36 项通过）、改动 JS 的 `node --check`、`git diff --check` 与 `git status --short`；未运行全量测试、Gradle/Android/Flutter 构建或设备测试，相关验证**待 CI 验证**。合并后仅保留未跟踪 `.codex-attachments/`，历史 worktree/分支未清理；`ux246/pirpc48` 实验分支未改动。
- **下一步**：Android 显式 ACP/RPC 选择与 `capabilities.models.current` 回读 UI（`native/**` + l10n + 测试）；保留 Pi 新会话 400、真机复核、旧会话恢复与 ACP 图片回放实测等未完项。

## 2027-01-02 · P2-28 工作树常驻状态/清理跟踪与执行主机占位工作区选择器合入本地 main（待 CI 验证）

在 `55c189bf15` 之上完成并合并 P2-28 A/B 与插件页 P1，未推送、未发布、未安装，版本号未改：

- **P2-28 A（`task_02ff1452cfe1`，2 user / 38 assistant，合并 `1e28e54248`，17 文件 +560/-97）**：`WorktreeClient.worktreeCleanup` 接入 `worktreeUi/worktreeCleanup`，仅 `failed` 视为失败；新增 `WorktreeSession` 共享单一 follow 订阅，`SessionProgressDock` 增加常驻工作树卡片，侧栏 `SessionWorktreeRow` 与 `WorktreeSheet` 复用同一状态；归档入口（抽屉/批量、详情、会话库）在归档成功后独立跟踪清理结果，失败仅提示 `worktreeCleanupFailed`，不改变归档成功/撤销/重试语义，也不隐式删除工作树。回归：`WorktreeLogicTest`、`SessionProgressDockLogicTest`、`SessionLibraryLogicTest`、`SessionProgressDockTest`、`WorkspaceActionsTest`。
- **P2-28 B（`task_84695f4d65fc`，10 user / 68 assistant，合并 `ebe3467e72` / 分支提交 `7cc1da1f80`，7 文件 +243/-2）**：`ExecHostWorkspace.kt` 新增 `execHostOption/watchHosts|connect|listDirectories|createWorkspace` 协议客户端；`WorkspaceFolderLocations` 在非本地且四个端点均允许时渲染 `WorkspaceExecHosts`，支持主机连接阶段/日志、取消、失败重试与返回、目录浏览/隐藏项/截断提示、创建占位工作区并回填选择；成功后关闭选择器，失败保留并显示错误。回归：`ExecHostWorkspaceTest`（6 项）、`WorkspaceExecHostsLogicTest`（2 项）、`WorkspaceExecHostsTest`（5 项 Compose）。
- **插件页 P1（`task_f50cc1e357f1`，6 user / 54 assistant，合并 `55c189bf15`，8 文件 +205/-46）**：主插件页仅按插件包维度展示，原始组件清单保留在插件清单/诊断入口；已安装包数与组件/加载项计数语义分离；`include:rowId` 与配置摘要归属修正并补单测。
- **范围说明**：上游 `4052c3ac0f` 没有独立全局工作树管理页，P2-28 的“全局管理”落实为每会话常驻底栏/侧栏共享订阅与清理跟踪；未新增独立全局工作树管理页，未做工作区手工重排/批量归档/“清理全部已结束”。保留既有未完项（Pi 400、ACP 图片回放、真机复核等）。
- **验证边界**：手机宿主仅做读代码、`git diff --check`、`git status`/worktree 核对，未运行任何 Gradle/Android/Flutter 构建、单测或设备测试，全部 Kotlin/Android 编译与测试均**待 CI 验证**。合并后主仓库仅保留未跟踪 `.codex-attachments/`；历史 worktree 与分支未清理。B 的 Compose 测试含异步流等待，若 CI 出现时序失败需优先复核 `WorkspaceExecHostsTest`。

## 2027-01-01 · 修复 Run 53107649267 的两处测试失败（本地 main，待推送与 CI 验证）

[Run 53107649267](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/53107649267)（`516ee47e8`）中 `build`、`settings-ui (smoke)`、`settings-ui (platform)`、`settings-ui (chat)`、`:core-platform:checkL10n` 与 `:feature-shell:connectedDebugAndroidTest` 通过，`settings-ui (settings)` 244/245 通过；因 `verify` 与 `settings-ui (settings)` 各有 1 处失败，`sign`/`release`/`sidecar` 跳过，最新发布仍为 `v2.3.49+101010838`。

已在本地 `main` 完成修复（未推送、未改版本号 `2.3.50+1`）：
- `PluginChange.kt`：将 `PluginChange.apply` 的 `onStage` 移到 `integrity` 之前，修复 `PluginSettingsLogicTest.kt:196-200` 尾随 lambda 编译失败（`PluginChangeDialog` 与 `MarketEngagementTest` 均使用具名参数）。
- `PluginSettingsTest.kt`：第 215 行模拟 bundle 补充 `"installed": true`，匹配插件 P1 的 `installedPluginCount()` 口径（保留 `enabled = false` 与全部断言）。
- `MarketEngagementTest.kt`：第 262 行 scoped 包 URL 断言修正为 `https://registry.npmjs.org/@scope%2Fdemo`，对齐 OkHttp `addPathSegment` 编码行为。

手机只做轻量检查，未运行任何 Gradle/Flutter/Dart 构建或测试；全部验证与 `2.3.50+1` 发布均**待推送后 CI 验证**。

## 2027-01-01 · 2.3.50+1 推送交接（待 CI 验证）

按用户指示（「继续，然后推送」），在 `6647bcf15`（Batch 1）与 `f429d4b9d`（Batch 2）之上合入 Batch 3（P2-27、P2-29）并完成 `2.3.50+1` 版本与发布说明更新，推送 `origin/main` 触发 CI 与发布：

- **P2-29 插件安装阶段与按需 README**：`PluginChange.kt` 新增 `PluginChangeStage` 与 `pluginChangeStageMessage` 展示五阶段进度；`MarketCatalog.kt` 新增 `isSafeMarketUrl`、`sanitizeMarketMarkdown`、`marketReadmeUrl`、`extractMarketReadme`、`loadMarketReadme`（复用匿名 `marketHttp`，不带凭据且不跟随重定向）；`MarketDetails.kt` 改用 `ChatMarkdown` 渲染简介与按需 README，并增加安全主页入口与失败重试。回归：`MarketEngagementTest`、`MarketEngagementComposeTest`。
- **P2-27 独立 Agent 默认后端**：`AgentModeDefaults.kt` 新增按主机 `agent_default_backend.<hostKey>` 读写；`AgentRoute.kt` 新增 `connectedDefaultBackend` 并仅在非蜂群且 `AgentConnection.Connected` 时保存；`AgentScreen.kt` 透传 `defaultBackendId`；`AgentListPage.kt` 通过 `prioritizeDefaultBackend` 置顶并标注 `commonDefault`（不自动建会话）。回归：`AgentInitialSessionTest`、`AgentListPageTest`。
- **版本与发布说明**：`app/pubspec.yaml`、`app/lib/state/app_info.dart` 升至 `2.3.50+1`，`RELEASE_NOTES.md` 覆盖自 `v2.3.49+101010838` 以来的全部批次变更（含已知限制与升级注意）。
- **保留未完项**：P2-28（工作树全局管理/清理跟踪/执行主机占位工作区选择器）、Pi 400、ACP 图片回放及真机复核继续在体验跟踪中跟进。

手机只做轻量检查，未运行任何 Gradle/Flutter/Dart 构建或测试。推送后全部编译、单测、设备测试、签名与 Release 均**CI 运行中 / 待 CI 验证**。

## 2027-01-01 · P1-13 / P1-14 / P2-30 与插件 P1（本地 main，待 CI 验证）

在 `6647bcf15` 之上继续合入本地 `main`（未推送、未发布、未改版本号）：

- **P1-13 设置保存失败可重试**：`NativeMainActivity.kt` 新增 top-level `ShellSaveRetry`、`ShellModel.retrySave()`；`DeviceSettings.kt` 抽出 `ShellSaveErrorBanner` 并接入 `DeviceSettingsPage`、`SettingsHome.kt`（两处）、`AppearanceChoices.kt`、`OnboardingPages.kt`、`NativeMainActivity.kt`；`AgentBackendSettings.kt` 默认值错误行支持 `agent-defaults-retry` 点击重试。回归：`ChatHostModelTest`、`AppearanceSettingsTest`。
- **P1-14 首启/许可/分享异常提示**：`NativeOnboarding.kt` 失败页补充 `SetupHeader` 原因与说明，`OnboardingPages.kt` 的 `ChannelsNotice` 改用 `commonFailedTryAgain`；`DeviceSettings.kt` 抽出 `LicensesContent` 并提供 `licenses-retry`（保留 `CancellationException`）；`ShellInbox.kt` 抽出 top-level `resolveIncomingShare`，读取抛异常时不再静默丢弃而是保留 `skipped = 1`。回归：`AppearanceSettingsTest`、`ShellInboxTest`。
- **P2-30 工作树分支搜索与忙碌防误关**：`WorktreeLogic.kt` 新增 `WorktreeBranchPage` / `worktreeBranchPage`；`SessionWorktree.kt` 补充 `commonNoResults` 空态、60 项截断提示，并在 `WorktreeSheet` 用 `rememberUpdatedState` + `rememberModalBottomSheetState` 阻止忙碌时收起。回归：`PluginExtensionsTest`。
- **插件 P1 口径、去重与 `include:rowId`**：`PluginSettingsLogic.kt` 新增 `List<PluginBundle>.installedPluginCount()`、`ownedEntryIds` 与 `configSummaryFor(row)`（保持上传组件拦截与未归属独立条目可见）；`PluginHostTiles.kt` 改用 `installedPluginCount()`；`PluginSettings.kt` 详情页行配置改用 `configSummaryFor(row)`。回归：`PluginSettingsLogicTest`。

手机只做轻量检查（`git diff --check`、括号/引号/注释平衡、L10n 键与导入检查、CI 测试类接线检查），未运行任何 Gradle/Flutter/Dart 构建或测试。全部 Kotlin/Android 编译、单测与设备测试均**待 CI 验证**。未推送、发布或安装。

## 2027-01-01 · 同步 origin/main（58b4a4ade）并完成 P1/P2 交互批次（本地 main，待 CI 验证）

已执行 `git fetch --all --tags && git merge --ff-only origin/main`，本地 `main` 快进至 `58b4a4ade`（包含全绿发布的 `v2.3.49+101010838`）。核对全部 71 个远端分支与本地引用一致，仅单一工作树，保留 `docs/design/` 中 5 份原有未跟踪设计文档未动。随后在本地 `main` 推进 `docs/design/ux-review-2026-12-30.md` 下一批 14 项 P1/P2 修复（未推送、未发布、未改版本号）：

- **P1-19 备份页返回按钮**：`DshSettingsScaffold.kt` 新增 `backEnabled: Boolean = true`（位于 trailing lambda 前）并透传到返回 `IconButton`；`WorkspaceBackupPage.kt` 传 `backEnabled = !page.busy`，保留 `BackHandler` 提示与提交中禁用取消。回归：`WorkspaceBackupPageTest`。
- **P1-09 Relay 加载与错误提示**：`RelayPresenter.kt` 增加 `retryableError`、`dismissError()`、`reportError()`（仅 `restoreHost` 为可重试）；`RelaySettings.kt` 将非 `Operation.Connect` 的通用操作改为 `stateLoading`，非重试错误按钮改为 `commonClose`（`relay-error-action`）不清空输入。回归：`RelaySettingsTest`。
- **P1-07 / P1-08 / P1-21 / P2-25 远程主机与切换器**：`RemoteHosts.kt` 抽取 `HostChooserRows` 与 `HostChooserRelayItem`，加载时保留既有主机并显示 `switcher-loading`；移除 `RemoteDirectoryPage` 刷新按钮的登录态限制（`remote-refresh`）；`HostChooser` 用 `rememberUpdatedState` + `rememberModalBottomSheetState` 拦截连接中收起；`LiveAgentPicker` 移除 `key` 中的 `model.connecting` 并修复 `detecting` 滞留；`RemoteHostPicker` 用 `SideEffect` 更新 `lastOverlay`。回归：`RemoteHostsTest`。
- **P1-10 / P1-20 Agent 闪烁与远程路由参数**：`NativeConversations.kt` 三处 `disabled` 改以 `model.disabledAgents` 为初值避免切页/切引擎空白闪条；`RemoteHostsPage` 改为 `data class(focus, fromSettings, reopenRelay)` 并透传到 `RemoteHostPicker`（返回时支持 `onCloseRemoteMenu()`），同步更新 `WebHomeRoute.kt` 及全部调用点。回归：`ChatHostModelTest`。
- **P1-18 / P1-22 / P2-26 详情页返回栈、Pager 与无障碍**：`WorkspaceFileState.kt` 与 `WorkspaceBrowser.kt` 新增 `canGoUp` / `hasInnerBack`；`ConversationDetails.kt` 的 `pager` 与 `visited` 仅按 `visit` 持有，`tabs` 变化时对齐页码，Sheet/Panel 返回尊重文件目录栈，Panel 关闭按钮无障碍改为 `commonClose`；`DetailHeader.kt` 增加页码越界保护。回归：`WorkspaceReaderTest`、`ChatHostModelTest`。
- **P1-11 / P2-24 插件市场状态保留**：`PluginMarket.kt` 新增 `PluginMarketUiState` 由 `PluginSettings.kt` 持有，按 `MarketSource` 缓存目录、切 tab 保留搜索与筛选、刷新期间保留旧列表并显示 `market-refreshing`、详情不随刷新/切源关闭、`accepted == null` 显示标签页与加载态。回归：`PluginSettingsLogicTest`。
- **P1-12 Bot 刷新报错隔离**：`BotPage.kt` 拆分 `refreshError` 与致命 `problem`，抽出 `botSessionWritable`/`botThreadCanWrite` 避免临时轮询失败锁死输入框；创建与详情保存分别使用 `commonFailedTryAgain` 与 `commonSaveFailed`；`BotThread` 的 `::perform` 改为显式 lambda `{ perform(action = it) }`。回归：`BotInteractionsTest`。

手机只做轻量检查（`git diff --check`、括号/字符串/注释平衡、导入与 L10n 键核对、`RemoteHostsPage` 全仓调用检查、`tooling/check_native_results.py` 接线核对），未运行任何 Gradle/Flutter/Dart 构建或测试。全部 Kotlin/Android 编译、单测、模拟器设备测试、签名与发布均**待 CI 验证**。本轮未推送、发布或安装。

## 2027-01-01 · 2.3.49 全绿发布（Run 53063132297）

`origin/main` 已更新至 `1957f0fdbad1376b8c67c7aa6ce6b40088778022`。[Run 53063132297](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/53063132297) 全部成功并发布 `v2.3.49+101010838`。

- [Run 53049929050](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/53049929050)（`afbb49d00f`）的 platform 唯一失败 `ChildPromptScreenTest.lostReceipt...` 是 `SlotWriter` AIOOBE。根因是 `ChildPrompt` 使用 `flowOn(Dispatchers.Default)`，默认 Compose 测试调度器下后台发射会与 Compose 状态并发写、破坏 SlotTable。Worker `task_0fccceae5ce8`（`d978a3280e`，经 `fe342acc73` 合并）将 `ChildPromptScreenTest` 改为 `createComposeRule(effectContext = StandardTestDispatcher())`，并为 `feature-agent` 增加 androidTest 依赖 `kotlinx-coroutines-test`（1.10.2）。
- [Run 53055750870](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/53055750870)（`fe342acc73`）platform 已无 SlotWriter 崩溃，但 152 项中 3 项失败：`childHistoryAtTheButtonHeightBoundaryKeepsItsViewportAndReadingAnchor`、`slowChildModelSelectionLeavesTheEditorAndGrantInPlaceEvenAfterRefusal`、`quickPanelOpensViaTitleTapAndLeftSwipeForContinuableSubagent`，原因是 `StandardTestDispatcher` 下测试未等待异步状态。Worker `task_51631d4e659a`（`40a5e9dbe4`，经 `1957f0fdba` 合并）仅修改测试文件（+33 行，未删除既有断言、未改生产代码），为模型选择、历史分页与快捷面板补充 `waitUntil` 及 `SideEffect` 捕获 `ChatPanelSlide`。
- [Run 53063132297](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/53063132297)（`1957f0fdba`）全部成功：`verify` 20m11s、`build` 21m23s、`settings-ui (chat)` 18m32s（295 项）、`settings-ui (smoke)` 24m45s（85/85）、`settings-ui (settings)` 29m47s（244 项）、`settings-ui (platform)` 30m30s（152/152，0 skipped、0 failed，日志无 SlotWriter/崩溃）、`sign` 28s、`release` 41s、`sidecar (metadata)` 24s、`sidecar (delta)` 1m15s。`android-tests` 与 `native-package` 按 main 分支条件跳过。
- 已发布 `v2.3.49+101010838`（Latest，2027-01-01T01:07:17Z）：`dsh-pocket-2.3.49-arm64.apk`，402,618,582 字节，SHA-256 `06f7b592a5d0587daaaf99c6affe7241d2f31e5731d4f0bd8694a7f7c5e06a7d`；`metadata-v2.3.49+101010838`（`pocket-release.json`）与 `delta-v2.3.49+101010838`（3 个 delta 文件）均已发布。本轮未改生产代码与版本号，`RELEASE_NOTES.md` 不变。

## 2027-01-01 · 本地 main a7ec6b577c 修复 verify 并加固 smoke 测试，待 CI 验证

本地 `main` 代码提交 `a7ec6b577c` 相对 `origin/main`（`9dd9c6782d`）领先 4 个代码提交（另含本次文档提交），尚未推送、发布或安装。包含 `3ef87f9bc0` 的 verify 技能产物同步修复，以及 `0d3cd943ed` 的 smoke 测试加固。

- [Run 53035735796](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/53035735796)（head `9dd9c6782d`）中，`verify` 在 `sdk/plugin-kit/test/skill.test.js:11` 发现 `app/assets/skills/dsh-go-plugin` 过期：`675cf4f077` 修改 `sdk/plugin-kit` 的 messages 与 view schema 后未同步 Flutter 技能产物；`3ef87f9bc0` 已同步 `kit-lib-messages.json`（+45 行）和 `kit-schema-view.schema.json`，本地 `node sdk/plugin-kit/scripts/sync-skill.mjs --check` 退出码为 0。`settings-ui (settings)` 是 Android Emulator SDK 下载损坏（`emulator-linux_x64-169`，`unknown archive`）的基础设施偶发，约 15 秒失败且未执行测试。
- 同一 Run 的 `settings-ui (smoke)` 83 项中仅 `rejectedTitleStaysEditableAndAnAcknowledgedRenameRetriesOnlyTheList` 在 `NativeChatDeviceTest.kt:1257` 因 `assertTrue(workspaceCalls.isEmpty())` 失败；上一次 [Run 53026054698](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/53026054698)（`e77d24ed3c`）smoke 失败的是 `catalogueSearchBackKeepsTheListButChoosingTheCurrentChatRevealsItsDraft`（`NativeChatDeviceTest.kt:1993` 超时）。`chat`、`platform`、`build` 成功，`android-tests`、`native-package`、`sign`、`release`、`sidecar` 因验证失败跳过。
- `0d3cd943ed` 合入 Worker `task_0d63ab2015ee` 的 smoke 加固（仅 `NativeChatDeviceTest.kt`，+167/-28，未改生产代码）：`WorkspaceCalls` 提供 workspace 请求记录、pending/consumed/replies/heldRename 诊断与清理断言；重命名 404 确定性挂起并校验双 confirm 禁用及重试语义；搜索往返等待稳定状态并保留列表滚动位置；新增 `WorkspaceCallsTest` 两个清理与迟到请求回归用例，smoke 预期由 83 项增至 85 项。已知非阻塞文案瑕疵：`NativeChatDeviceTest.kt:2022` 断言消息写“Catalogue returned to the top after search”，实际断言保持滚动位置。
- 手机只做轻量检查，未运行 Kotlin/Android 编译或设备测试，全部**待 CI 验证**。下一轮推送本地 `main` 触发全新 Run，重点复核 verify、settings、smoke（含新增两用例）及随后 `sign`/`release`/`sidecar` 与最新 Release 资产。

## 2027-01-01 · 本地 main f080975f30 合并低余额、目录鉴权与 2.3.49 修复，待 CI 验证

本地 `main` 已合并 Worker 任务 `task_9340161e9d9d` 的 6 个 Kotlin 文件改动（+153/-17），以及上游同源同步的 11 个文件；代码提交 `f080975f30` 相对 `origin/main`（`e77d24ed3c`）领先 4 个提交（另含本次文档提交），尚未推送、发布或安装。

[Run 52963881564](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52963881564)（`5a3c43a8c`）的 5 项失败已由 `cb1d226567` 处理，当前本地 main 已包含：

- `ChatRequestStateTest`、`ChatTimelineModelTest`：工具与审批 JSON 改用 `kotlinx.serialization` 两空格缩进，修复 Android 与 JVM `org.json` 单字段排版差异，并拆分排版与别名测试。
- `ChatTimelineTest`：区分自动折叠与手动展开思考，参数和结果两处均校验脱敏后的 JSON 行。
- `AgentScreenTest`：复用 `MemberCarrier` 的 watch 快照，等待 `AgentActivityTags.Tasks` 后再触发系统返回。

Worker 修复：关闭低余额提醒时跳过自动余额请求，手动查看仍生效；后台会话目录刷新遇到 401/403 仅撤销被拒绝目录的权限并保留当前编辑，不跳回登录或误触发新建。已补 JVM 与 Android 回归测试。

手机只做轻量检查，重型验证交给 CI。Kotlin/Android 编译、单测、设备测试、签名与发布均**待 CI 验证**。后续重点核对 verify、chat、platform 及此前跳过的步骤。

## 2027-01-01 · 2.3.49+1 本地 main cb1d22656，待 CI 验证

远端 `main` 的 `5a3c43a8c` 在 [Run 52963881564](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52963881564) 通过构建、设置和冒烟测试。Kotlin 单测失败 2 项，Android 11 聊天和平台测试分别失败 2 项和 1 项。后续 Dart、Flutter 验证和签名发布跳过。最新发布仍为 `v2.3.48+12310014`。

核对了全部 71 个远端分支与本地引用，只有一个工作树。`b1bf022cf` 的工具渲染、思考展开状态与 `b8d42c3fc` 的返回策略已在主线。其他分支没有独有的 feature-chat 或 feature-agent 修复。`cb1d22656` 统一工具和审批 JSON 排版，分别检查默认预览与手动展开，并核对参数、结果两处脱敏。Agent 返回测试复用 `MemberCarrier` 的 watch 快照，确认连接后才触发系统返回。

手机只做轻量检查，重型验证交给 CI。差异、版本和测试分组已核对。下一轮重点看 verify、chat、platform 及此前跳过的步骤。改动尚未推送、发布或安装。

## 2026-12-31 · 2.3.49+1 恢复 Codex 上游窗口

本轮获授权推送 `main`，包含下方 `6810ca428` 的编译和体验修复。核查全分支后确认旧窗口补丁 `c9b392ca7` 与后续启动参数 `f91e2e701` 均在主线。已移除双端窗口覆盖、设置入口和客户端写入。保留项目说明与工具输出预算，按 app-server 报告显示用量与容量。旧开关值在读取时忽略，下次保存设置时清理。更新本机及远端宿主后，新启动的 Codex 进程生效。

手机只做轻量检查，重型验证交给 CI。双端启动、恢复、复制、用量事件、旧设置兼容性以及 Android 和 Dart 回归均待 CI 验证。

## 2026-12-31 · 2.3.49+1 上轮本地修复，待 CI 验证

远端 `origin/main` 为 `b8d42c3fc`。[Run 52925508201](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52925508201) 的 verify、build 和四组设备任务均在编译阶段失败，签名和发布跳过。已发布版本仍为 `v2.3.48+12310014`。

本地 `main` 的 `6810ca428` 修正图片输入尾随回调、蜂群 Markdown 标签类型、时间线测试导入及会话页重复导入。同步处理功能目录返回、同一登录内切引擎的归档撤销、文件标签返回处理、定时任务与手机控制编辑保护、SSH 改回原值误提示、主题工坊重做和 JPEG 选图、终端直输和选区调整。已更新发布说明。分支核对时已刷新 origin，原主题工作 `origin/ux246/mat49` 的 `79d6c0b8f` 已在主线祖先中。本轮没有创建工作树或临时分支。

手机只做轻量检查，重型验证交给 CI。已核对差异、入口、六语言资源、CI 测试类清单及发布说明版本。未经授权未推送、发布或安装。Kotlin 和 Android 编译、单测、设备测试、签名与发布均**待 CI 验证**。后续重点检查切引擎后四秒内撤销与到期写入、窄屏放大字体下的工坊、输入法组合文字和终端拖选。更多未覆盖项见体验跟踪。

## 2026-12-31 · 2.3.49 跟进（修复缺失导入 + 对话返回键 + Batch 3/4 续修）

前次 `b1bf022cf`（CI Run `52917710826`）在 `:core-design:compileDebugKotlin` / `compileReleaseKotlin` 因 `DshSettingsScaffold.kt` 缺失 `defaultMinSize` 导入失败，同时静态核查补出 `ChatComposerLabels.kt`（`chatMoreActions`）与 `ChatTimelineTest.kt`（`activityStepArguments`、`activityStepResult`）两处缺失导入，本次一并修复。另按用户反馈修复嵌入式 Agent 对话根部按系统返回键误打开左侧菜单（及宽屏常驻侧栏多余返回箭头），并继续落地 Batch 3/4 高收益 UX 优化（`ConversationDetails` 已访问 Tab 保活、`SessionLibrary` 弹窗防后台刷新消失与加载失败优先展示、`ScheduleSettings`/`SkillSettings`/`PersonalizationSettings` `BackHandler` 与摘要刷新、`SkillSettings` 搜索占位符、`AccountSettings` 错误文案、`WorkspaceBackupPage` 忙碌返回 toast 与 `DshConfirmDialog`、`ChatMarkdownLabels.fromL10n` 默认本地化告警标题、`ChildPromptScreen`/`HiveRoomTimeline` 外链与复制反馈）。

手机只做轻量检查（自动化导入/L10n/括号核对、`git diff --check`、Python 工具单测）；全部 Kotlin/Android/Flutter 编译、单测、模拟器设备测试、签名与正式 Release 产物均**待 CI 验证**。

## 2026-12-31 · 2.3.49 补修并重发（编译阻断 + UX 统一修复）

前次 `5434c270b` 的 CI 运行 `52902849121` 因 `NativeConversations.kt:1907` 缺失 `.core.` 包名编译失败，签名与发布任务已跳过，故 `2.3.49` 尚未发布。本次在同一版本号 `2.3.49+1` 上一并修复该编译错误并落地全端 UX 审计的核心高优项（Batch 0/1/2 及 Batch 3/4 的关键 P0：统一非命令工具卡片渲染与脱敏/复制/Pretty JSON、升级全屏阅读器、8 处工具别名归一化、审批参数预览与高危确认默认不勾选、模型入口单源规则、听写实时状态条、手势冲突与展开图标、附件分类报错、Hive `sending`/`canSend` 拆分与可关闭报错条、托管模式深色模式路由与预览态清理、`ReplayPage` `'!'` 渲染修复、`PluginInventory` 多语言与英文插件分类修复、`DshHoldToConfirmDialog`/`DshSettingsRow` 组件修复），并补齐/更新对应回归测试。

手机只做轻量检查（导入/括号/diff 校验、发布说明核对、Python 工具单测）；全部 Kotlin/Android/Flutter 编译、单测、模拟器设备测试、签名与正式 Release 产物均**待 CI 验证**。其余审计项（设置多页 `BackHandler`/草稿防丢、「全部功能」回流陷阱、`ConversationDetails` 切页卸载、`SessionLibrary` 弹窗重置、终端按键栏/直输模式、工作区备份与 SSH/手机控制表单保护）继续留待后续批次跟进。

## 2026-12-31 · 2.3.49 发布交接（主题、壁纸与页面切换）

`ux246-mat49` 已完成审查并修复 5 项问题（共享视频壁纸生命周期不再被栈内已覆盖聊天页阻塞、视频失败重试标记随设置同步清除避免覆盖新配置、`LocalDshBackdropOverlay` 回调稳定化、`WallpaperBackdropStateTest` 补齐并接入 `tooling/check_native_results.py`、`NativeChatDeviceTest` 改为读取 Activity 语言配置），已合入本地 `main`（`e9a8ee794`），临时工作树与本地分支已清理。版本升至 `2.3.49+1`，已更新 `RELEASE_NOTES.md` 并推送 `origin/main` 触发构建发布。

手机只做轻量检查（`git diff --check`、发布说明与版本号核对、Python 工具单测）；全部 Kotlin/Android/Flutter 编译、单测、模拟器设备测试、签名与正式 Release 产物均**待 CI 验证**（以对应推送提交的 GitHub Actions 工作流为准）。尚无真机结论。

## 2026-12-31 · 主题和壁纸继续（ux246/mat49）

在独立工作树 `.agents/worktrees/ux246-mat49`（分支 `ux246-mat49`，基线 `79d6c0b8f`）继续。手机只做轻量检查，未运行编译、单测或设备测试，重型验证交给 CI。未推送、未合入 main。

- 主题编辑器：修正 `StudioEditorBody` 默认参数内 `remember` 与滑块 `onValueChangeFinished` 引用写法，降低未编译改动的风险。
- 设备测试：`NativeChatDeviceTest` 的返回按钮改为按应用语言解析 `commonBack`，不再硬编码英文 `Back`（Android 11 中文语言下失败的两项）。
- 视频壁纸：共享记录层改为跟随当前页面的恢复状态（`LifecycleResumeEffect`）和能力页覆盖状态播放；能力页退出动画结束前不提前恢复；离开页面时恢复失败降级的视频，下次进入可重试。新增 `WallpaperBackdropStateTest`。
- 仍待：Windows 正常构建编译与模拟器复验（深色气泡配色、选图后预览切换、撤销、材质调节项、动态壁纸前后台）；推送后由 CI 验证。真机无结论。

## 2026-12-31 · 主题和壁纸工作中断点

用户关机前要求先暂停并推送独立分支 `ux246/mat49`，基线 `07df0e4c0b`。尚未合入 main 或发布。手机只做轻量检查，重型验证交给 CI。继续时先核对分支、工作树及远端，保留未交付的改动。测试情况和下一步见[体验跟踪](docs/design/agent-experience-tracker.md)顶部。先补测主题编辑末批修改和动态壁纸前后台，再做整体验收。

## 2026-12-31 · 2.3.48 发布交接

手机只做轻量检查，重型验证交给 CI。用户要求暂时收口，剩余问题和本版一并推送发布。功能截止提交为 1d1f48cf12。核对 [发布说明](RELEASE_NOTES.md)、[剩余问题及验证证据](docs/design/agent-experience-tracker.md) 和 [30 项审查](docs/design/ux-review-2026-12-30.md)。签名、正式版与增量包分别查对应推送的 [发布工作流](https://github.com/KouzakiUmi/dsh-pocket/actions/workflows/pocket.yml)，不能用上一版成功记录代替。

- 目录和工作区本次进入发布，Pi 仍走 ACP。下一步优先核对真实手机 Pi 新建首条 400 的具体条件及切换后的账号、模型与历史归属。不要删用户会话、重置账号或在失败后自动切协议重发。
- Pi 可选 RPC 实验停在本地 `ux246/pirpc48` 的 `ef9eb6bb86`，未并入主线，未推送。保留独立工作树。停止发生在输入预检时可能先收到成功回执而消息仍继续，扩展换会话后也必须核验身份。先解决这些问题，再评估原生入口。插件显示与关闭提醒后的余额查询留待下一轮。
- 本机 DSH 禁用自动上报。保留本地诊断、手工导出与已授权发送给所选模型的诊断。覆盖范围和待核对的 SDK 见体验跟踪。上游参照为 8d197d8a9f。恢复工作先刷新引用、列出所有分支和工作树，再根据实际入口、等价补丁与测试分工。

## 2026-12-30 晚间 · Pi 实测反馈

用户明确以手机本机引擎与本地 CLI 为主，远程 Agent 可选。本次先发一个固定版本让用户自行测试，已继续追查用户反馈的新对话 400 和 Bash 输出，见体验清单。手机只做轻量检查，重型验证交给 CI。

- 正式体验包为 [2.3.47](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.47%2B12302215)，远端 main 与该标签对应 1712cf1005。[发布和增量包](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52767228506) 十个执行项全部通过。发布说明在 [RELEASE_NOTES.md](RELEASE_NOTES.md)。上一次 2.3.46 在 Android 实体机保留数据升级，只走首次选择远程主机和返回操作。临时测试应用与端口已撤下，未操作真实账号，未删除历史，也未改动本机引擎。
- 本地 main 经 8984a532b1 和 8bb2ba861b 保留了 a19961e841、22e4ece481、577f9ae944、ab9c9bc607、bcfe7ac055、45196e8ba9。**本段的目录和工作区改动未进入本次发布。** 涉及从引擎选择器浏览历史、忙时列表、工作区读取、会话编辑、功能目录返回原草稿。保留 [完整审查跟踪](docs/design/ux-review-2026-12-30.md) 与 [Agent 体验清单](docs/design/agent-experience-tracker.md)，先跟进手机实际反馈。
- 7f4dcba3d4 已把正式版的握手修复同步到本地主线。主线为原生 Android。已刷新 origin、upstream，后一个 main 仍为 8d197d8a9f。另有工作分支 upstream/fix/open-issues-20261227 到 07c1c2a789，73457fa067 的标准 SSH 隔离在本地由 1cb3d2419c、2207aea7fb 等覆盖。其余候选见体验清单。恢复时先查所有引用和工作树再分工，不要重置本地 main。

## 历史记录

## 2.3.32 · Android 原生客户端与 DSH Core 0.4.0-rc.1

本次发布合并 2.3.31 之后的 [Agent 与设置改进](docs/design/agent-and-settings-ux.md) 和 [RC1 接入](docs/design/dsh-040-rc1.md)。详细升级注意见[发布说明](RELEASE_NOTES.md)。首次编辑后定时任务的 v3 存储无法降级，切换 SQLite 后新增历史不回写旧文件。覆盖安装前先备份。手机只做轻量检查，重型验证交给 CI。

下列 2.3.31 记录保留当时的本地验证范围，最终发布状态以本版 GitHub Actions、签名和 Release 为准。

# 2.3.31 · Android 原生版本

## 2026-12-29 · 发布后的 Agent 与设置核查

- 已发布的 [2.3.31](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.31%2B12290041) 对应远端 `63c1c064cc`。后续 Agent、文件、图标、主题与设置修改只在本地 main。代码合入点 `9519afd36e`，审计合入点 `1ea32c69d5`。没有将本批推到远端或安装到用户手机。
- [执行方案和分批验收](docs/design/agent-and-settings-ux.md) 记录提交、设备和未覆盖场景。详细入口见 [聊天渲染和控制](docs/design/code-syntax-audit.md)、[账号渠道和清单](docs/design/agent-credentials-and-inventory-audit.md)、[图标与页面](docs/design/icon-audit.md)。主题工作室调色板可调整六类语法颜色。Flutter 对照版本使用主题包保存预设。
- Windows 六模块单测通过 1,733 项，跳过一项符号链接用例。最后代码版本在隔离 Android 11 与 Android 17 模拟器分别通过 7 项账号及终端回归、3 项跨页回归，覆盖旧按钮、渠道、预填、文件导航、两侧滑动和 Agent 返回保留草稿。三组临时工作树与分支已核对清理，原有工作树未动。Android 17 已恢复密度并关闭，临时 Android 11 已删除。
- 远端 CI 和真实账号、Kiro 冷启动、图片源、小米快捷方式手势仍待核查。手机只做轻量检查，重型验证交给 CI。下次发布前更新根目录发布说明。

## 2026-12-29 · 基础交互对账

- 本次发布包含下方 2.3.30 发布后已集成的启动、历史恢复和工作区修复。已复查全部分支、工作树和两端远端引用，保留其他工作树的原有修改。手机只做轻量检查，重型验证交给 CI。
- 对照 `reference/flutter-2.2.1`（`c9b392ca70`）和 Flutter 2.3.25（`147aa2cb04`）的 `session_search_page.dart`、`home_shell.dart`、`workspace_switcher.dart`。主线 `4ed7f8fd9d` 修正取消搜索、选择结果返回 DSH、长按工作区后返回原选择器和确认打开后的收起逻辑。模型目录与渠道设置的早期工作已在 `b96dc314f1`、`6cd8db767b` 接入。
- 用户确认小米 15 的停顿来自图片快捷方式，直接点应用图标正常。旧版 Flutter 与 2.3.30 的图片入口都会先创建私有转发任务。主线 `f740e0e066` 让新图标和可更新的旧图片图标直接打开当前别名，保留私有会话操作。旧图标已由用户移除，未安装新包或重建图标。若新版在小米上仍稳定复现，按反馈移除图片快捷方式，保留内置图标选择。
- Windows 本轮通过 shell JVM 71 项、应用 JVM 74 项、发布工具 6 项。Android 17 模拟器 1200 × 2670、520 dpi 通过抽屉 35 项，另通过 4 项应用流程，覆盖取消搜索、正文命中后保留草稿、长按工作区取消、设置返回与工作区首发。测试使用模拟主机，不代表真实账号和小米桌面复核。签名、发布和更新清单以对应 GitHub Actions 结果为准。
- 发布后继续核对 Agent 页面渲染、侧滑面板、顶部动作与宽屏入口。下文为各阶段历史记录。

## 2.3.30 发布后反馈 · 本地 main 已集成，未发布

2026-12-28 核对了全部本地和远端分支及工作树。远端 `origin/main` 与已发布标签 `v2.3.30+12282056` 均指向 `db94bed7b4`。上游 `upstream/main` 的 `8d197d8a9f` 已在 `2c7e7e3adc` 移植。以下改动仅在本地 main，由本轮集成负责人继续跟进。手机只做轻量检查，重型验证交给 CI。

| 优先级 | 入口、复现与验收 | 跟进位置 |
| --- | --- | --- |
| P0 | Antigravity 截图中的 `agent watch exceeded its buffered byte limit` 已用超过 4 MiB 的历史复现。桥和独立主机支持分帧，Android 收齐同一实例的历史后才处理实时增量。打开已确认时，重试只重新订阅。保留慢订阅的 4 MiB 限制。 | 宿主 `051503e8bd`、`08115fc56b`。Android `codex/2330-agent` 的 `229bddcfa2`、`5f84274f30` 合入 `0a53e904b3`。跨端回归和错误提示 `98da28e930`。 |
| P1 | 正常启动等待本机引擎就绪并直接登录。登录被拒可重试，手动模式、首次设置和故障恢复保留控制入口。 | `codex/2330-startup` 的 `ec6fe5c73e` 合入 `2d4ca39fda`。 |
| P1 | 工作区选择器改为全屏，固定标题和搜索框，只有列表上下滚动。关闭保留原筛选。移除「新对话」左侧的重复 Agent 入口，保留全部功能、菜单和 Web 切换。 | 主线 `7f263613ba`，抽屉、新建会话、Agent 和 Hive 共用选择器。短列表全屏与系统返回回归 `d26685d372`。 |
| P1 待真机 | 小米上滑回桌面动画仍需复核。本机引擎已受前台服务保护时避免重复启动服务，Activity 暂停时不再跨进程查询任务 ID。保留系统手势。 | `codex/2330-home` 的 `1573ec34f5`、`f9b43b08db` 合入 `355d348428`。待在原小米机型复查默认主题、静态和动态背景，以及 Unified Router 页面缩小淡出是否连续。 |
| 回归 | CI 增加宿主订阅生命周期、安装提示、堆内存异常和桌面图标回归。 | `051503e8bd`、`2ff594f591`，见 `.github/workflows/pocket.yml`。 |
| 后续 | 补齐对话左滑菜单的动画和主题适配，改进 21:57 截图中顶部「信息／插件」两个药丸的样式。 | 按优先级暂缓，尚未调整。 |
| 后续 | 宽屏常驻左栏时完整 Agent 会话面板的可达性、标题入口及并排显示。 | 延续 2.3.30 交接，待核实 |

- Windows 本地通过 Node 宿主测试 132 项、运行环境输入检查 5 项、原生 JVM 测试 149 项、应用层 JVM 测试 66 项。跨端用例通过真实桥接编码器和内存会话传送 4.4 MB 的单条多语言工具结果，验证 Kotlin 完整重组和后续实时消息。未连接实际 Antigravity 账号。
- 独立 Android 11 模拟器通过 `ChatHomeShellTest` 35 项、`SetupPagesTest` 32 项。覆盖短列表全屏和系统返回、长列表上下拖动、搜索、选择、关闭、新对话和启动登录重试。该模拟器只装了测试模块，已清理，未改动用户手机。以上为定向验证，完整流水线待 CI 验证。
- 三个临时分支与工作树已核对、合入并移除。保留其他工作树及原有改动。未推送、发布或安装正式包。`RELEASE_NOTES.md` 仍对应已发布的 2.3.30，下次发布前按实际版本和变更更新。
- 新的[历史传输约定](docs/design/multi-backend-agents.md)需要客户端与对应的桥或独立主机共同支持。内置桥随运行环境重新打包，外接旧主机可能仍拒绝大历史。待更新主机后，用原 Antigravity 长会话核验恢复、重试和实时消息，再核实配对电脑及 Relay。

### Android 17 模拟器复核

- Windows 本地保留 `Pocket_API_37`，镜像 `system-images;android-37.0;google_apis;x86_64`。按用户截图设置 1200 × 2670，测试密度为 480 dpi，使用系统手势导航和 Pixel Launcher。旧版命令行工具生成的 `target=android-0` 导致图形服务反复重启。把该实例的目标修正为 `android-37.0`，确认实际 API、首页焦点及图形服务进程稳定后再测。仅凭 `sys.boot_completed` 会误判。
- `53143d8fcd` 将设备端 Compose 测试统一接入 Espresso 3.7.0，解决旧版测试库在 Android 17 初始化时无法找到 `InputManager.getInstance()` 的问题。Android 11 和 Android 17 均重跑通过 `ChatHomeShellTest` 35 项及 `SetupPagesTest` 32 项。应用运行依赖未调整。
- 另在 Android 17 安装隔离的 x64 调试包。实测首次冷启动、来源提示页关闭后重开、进入本机或远程选择页。软件渲染下上滑录屏有停顿，使用宿主显卡后，Pocket 设置引导页和系统设置页都能观察到缩小、淡出、回到桌面。没有在这里启动真实本机引擎或打开 Unified Router。小米 HyperOS 的原场景仍待真机验证。
- Android 17 的 `NativeChatDeviceTest` 首轮受系统通知授权弹窗干扰。确认仅在隔离模拟器为测试包 `io.github.kouzakiumi.dsh_pocket.smoke` 授予 `POST_NOTIFICATIONS` 后，7 项跨页用例均通过，包括切换引擎保留草稿、主机选择、工作区返回与重试、新建会话和首次发送。使用模拟宿主，无真实账号。
- Android 17 的 `AgentScreenTest` 首轮 37/38，计划审阅确认修改后有一次未收到回调。原用例单独复跑 3 次通过，尚未稳定复现。`c187da289c` 保留实际点击，增加输入原文、按钮可见和启用状态、提交原文断言，整组复跑 38/38。后续继续留意此偶发现象。
- 最终设备回归为 Android 17 共 112 项，Android 11 共 67 项。Android 17 实例已关机并保留宿主显卡设置和 `.nativecheck.rootdev` 调试包，已卸载 5 个测试包。调试包用于验证启动和界面，未配真实账号或 x64 引擎资源。CI 的 Android 11 设备矩阵保留，API 37 的结果来自本地模拟器。

## 2026-12-28 20:51（UTC+8）发布 2.3.30

- 已整合 `ci/pocket-2329-parity` 至本地 `main` 并清理该已完成本地分支，版本升至 `2.3.30+1`，更新 `RELEASE_NOTES.md`。
- 修复 CI `52288563043`（`89f793e77`）中唯一失败的 `AgentTimelineTest.planReviewStaysOnRecordAfterSettlementAndResetsWithSession`（先断言未结项 `p-blank` 仍在 `questions`，再结算 `p-blank` 后断言清空）。`89f793e77` 其余作业（`android-tests`、`settings-ui` 的 `settings` / `platform` / `chat` / `smoke`）均已通过，`c79f3c858`（`52283116967`）此前已全绿通过。
- 推送 `origin/main` 触发正式签名与 GitHub Release（包括 `metadata` 与 `delta` 侧件），待 CI 完成后核对标签、摘要、发布正文与更新清单。未安装或改动手机数据。
- **待真机继续核验**：Android 12+ 实时模糊观感、小米设备默认主题与静/动态背景下的上滑回桌面动画及帧率、宽屏并排细节面板。手机只做轻量检查，重型验证交给 CI。

## 2026-12-28 17:17（UTC+8）收工交接 · 原生迁移整合与推送

当前进度以本节为准。用户要求下班收口，把本次代码、回归和交接整合到一个分支推送。手机只做轻量检查，重型验证交给 CI。

### 从哪里接手

- 仓库 `D:\Software Projects\dsh-pocket`，GitHub `KouzakiUmi/dsh-pocket`。本地 `main` 已整合到 `c269f95192`，其后为本次文档提交。远端交付目标为 [ci/pocket-2329-parity](https://github.com/KouzakiUmi/dsh-pocket/tree/ci/pocket-2329-parity)，代码和文档同一条线。用 `git rev-parse HEAD` 与 `git ls-remote origin refs/heads/ci/pocket-2329-parity` 核对最终哈希。新环境先从该分支接续，避免从旧正式版覆盖本次工作。
- 正式发布记录见下方 15:27 一节。`origin/main` 和 `v2.3.29+12281449` 指向 `5110779645`。本轮未更新版本或发布说明，未再次发布或安装。向远端 main 推送将触发签名和发版。下一次发布需要授权并先更新根目录 `RELEASE_NOTES.md`。不要改动其他项目、用户手机数据或其他工作树。
- 对齐目标为 `147aa2cb0` 的 Flutter 2.3.25，保留 `reference/flutter`、`reference/flutter-2.2.1`。读 [组件审计](docs/design/native-component-audit-2026-12-28.md) 和 [行为与补丁对账](docs/design/native-flutter-logic-parity-2026-12-28.md)。已按 39 个目录、914 个 Flutter 文件核对归属，深入检查设置、28 个 Android 固定入口、主题与壁纸。尚未逐屏验证全部 UI、业务和动画。

### 交付对账

| 反馈 | 已在本地 main 的实现与回归 |
| --- | --- |
| Agent 左滑菜单及方向 | `ec45951676` 合入 `93cd90f9a` 的左侧 Agent 历史。`c269f95192` 整合 `ecdda6a6ad`、`800231ab60` 并补齐右面板正文及真实宿主接线。向左拖动右侧会话面板，向右收回，关闭后向右拖出左侧抽屉。独立与嵌入入口读取快捷开关，按当前主机、引擎、访问和目录隔离。左侧历史与新建、右侧信息、目标和待办、子代理、改动、用量、快捷入口均有代码落点。见 `NativeChatDeviceTest`、`AgentTimelineTest`、`AgentScreenTest`、`ChatHomeShellTest`。 |
| Agent UI、提示、工具和折叠 | `055c44de2`、`970e73cf9`、`024a3a137`、`d96017c1f`、`8a57cf511`、`42b267d98` 调整宿主提示与 dsh-tui 遗留提示、停滞行停止、欢迎块、真实回合、工具分组、跨后端识别、文件行号与代码。原始审批参数、用户消息和工具原文保留。`d51c598384` 接好 `85a0acbf71` 的按主机与后端保存权限模式，新会话继承，高权限二次确认，恢复与附加会话不套用。 |
| 运行环境、日志和设置 | `0a4f66497` 去除重复操作、隔离长日志滚动余量与惯性，短日志允许页面滚动。`30ab0605b4` 整合 `f4f073b7d7` 的帮助、插件分组和可安全读取的摘要。见 `SetupPagesTest`、`EngineReportTest`、`AboutPageTest`、`PluginSettingsTest`。 |
| 小米桌面上滑后缩小停住 | 用户截图为 Unified Router 设置页，其他应用按系统设置缩小淡出。`fb6618a70` 将两个入口的插件页放回 Activity 同一窗口并避免退后台写刷新率。`5e3b7d8f22` 合入 `dd18fecf8d`、`ab98c119bc`，静态壁纸、视频海报和静态 WebP 主题不再随暂停恢复重复加载。没有自制回桌面动画。默认主题下卡顿的根因、缩小淡出及帧率仍待小米真机确认。 |

### 下次第一步与未完项

1. 先读 `AGENTS.md`，用 `git branch -a -vv`、`git worktree list`、远端 heads、各树状态与 `git log --all` 核对实际进度，尤其是新分支、被拣选和回退的补丁。开工时刷新已核对 origin 69 与 upstream 2788 个分支。下次也在 100 轮或上下文用满之前刷新交接。
2. 优先查看[整合分支的 Actions](https://github.com/KouzakiUmi/dsh-pocket/actions?query=branch%3Aci%2Fpocket-2329-parity)，按交付提交哈希辨认运行。`gh run list --repo KouzakiUmi/dsh-pocket --branch ci/pocket-2329-parity --limit 3`。本次仅完成源码、接线与 `git diff --check`，新提交待 CI 验证。旧 [52251616175](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52251616175) 只测到 `024a3a137`，verify、android-tests、platform、settings 通过，chat 五处与 smoke 一处失败。`6f8f49ea58` 整合 `8bbd39ee0` 调整重开抽屉的选中检查、账号行子树成功字幕与前层窗口返回。`e3fd98cf2b` 整合 `eb80f80be` 避开按压涟漪，保留吸顶像素精确断言。均需新 CI 确认。回归类见 `tooling/check_native_results.py`。
3. 优先核对嵌入聊天左滑时不出现 DSH 面板，短拖、甩动、反向手势、滚动代码块、侧栏和系统关闭动画；检查主机切换及 A→B→A 的旧回调。Flutter 对照 `home_shell.dart`、`quick_panel.dart`、`agent_conversation_panel.dart`。进度历史计划、变更所属回合、用量详情跳转、宽屏与 Hive 的差异仍有待核验。再对照 Claude Code、Codex、ACP 的真实事件样本，检查折叠、diff、未知工具和用户要求的文案。
4. 核对日志长短、翻页、滚动定位及惯性，插件首次载入回弹、主题与 API 31+ 毛玻璃。小米需区分默认主题与静态/动态背景，从设置和全部功能两处进入插件页，比较系统缩小淡出及回前台状态。未在手机做构建、安装或操作。

### 工作树收尾

- 四棵本次临时树的末提交 `85a0acbf71`、`5110779645`、`ab98c119bc`、`800231ab60` 已逐一通过主线祖先与独有文件核对。临时树与对应本地 `codex/2.3.29-*` 分支已清理，其他七棵树和原有改动保留。复核过 `git status`、`git branch -vv`、`git worktree list`。没有遗留待合并的本轮工作分支。
- `.patch` 经 `git apply --reverse --check` 核实等价于 `f018859a4` 已有内容，随 3 份 TASK.txt 备份在 `%TEMP%\pocket-handoff-20261228-1713`，不作为源码推送。

## 2026-12-28 16:27（UTC+8）手势、运行环境、工具卡片与 CI 复查

手机只做轻量检查，重型验证交给 CI。正式版仍为 `511077964`。以下功能均在本地 main，未再次发布或安装。

- `0a4f66497` 合入 `e0c9dd1d8`，精简运行环境、保留维护能力，长日志拦截滚动余量与惯性，短日志允许拖动整页。`d96017c1f` 合入 `80205e6f7`，文件路径、行号、代码高亮与复制。`8a57cf511` 合入 `00766c391`，子会话已存与实时回合分组边界。`fb6618a70` 合入 `f4287148b`，设置与功能入口的插件页改在 Activity 内显示，后台移除刷新率窗口写入，保留系统回桌面缩小淡出。尚未在小米设备确认实际卡顿根因或修复效果。
- `42b267d98` 合入 `7fd6530cc`、`fbcad697d`，停滞行停止动作校验与紧凑欢迎界面。`32ef5b708` 合入 `092f8d246` 的组件审计，详见 docs/design/native-component-audit-2026-12-28.md。`ec4595167` 合入 `93cd90f9a` 的 Agent 左侧抽屉，保留两组测试导入。宿主接入、向左滑出的右侧 Agent 会话面板由我继续实现。
- `024a3a137` 的 CI 52251616175 中 verify、android-tests、platform、settings 成功，chat 和 smoke 失败。webhome 在 release 树查登录提示、工作区抽屉与新建目录测试，compact 在 engine-motion 树查时间线颜色和默认 Agent 缺口，settings 在 workspace 树查设置入口和摘要。新合入内容待 CI 验证。远端核对 origin 69、upstream 2788 个分支与本地跟踪一致，保留全部历史参考树和他人改动。

## 2026-12-28 15:53（UTC+8）用户实测问题与第二轮集成



- 上一节的正式发布结果不变。用户反馈 Android Agent 界面割裂、遗留 dsh-tui 提示、跨后端工具识别、代码显示、折叠和左滑菜单不对，运行环境选项重复、日志滚动带动整页，以及小米桌面上滑缩小后停住突切（Unified Router 插件页截图，期望遵循系统缩小淡出）。本轮只修改 Pocket，未触碰路由插件项目、手机或数据。手机只做轻量检查，重型验证交给 CI。
- CI 52247180451 暴露 WorkspaceManager 和 AgentBackendSettings 内联 key 的 return@key 导致 D8 和 JVM 非法方法名，分别于 `a30d9e24e`、`892e13989` 修复。`46c3ece3e` 合入 `5c0696e47` 的工具与整轮吸顶，`0b1820edf` 合入 `e52a3ba9b` 空态，`7c8e104f3` 合入 `5d2bc9a2a` smoke。`892e13989` 接通登录选择的单次标准 open 和空态按钮，`055c44de2` 合入 `ad245f29b` 提示本地化，`970e73cf9` 合入 `5187c9367` 真实回合与折叠，`024a3a137` 合入 `7e3fd5155` 的 Claude、Codex、ACP 工具识别。已推隔离验证分支，[CI 52251616175](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52251616175) 待验证。
- 我负责 Agent 右侧跟手会话面板，原生 NativeConversations 的 openChatPanel 目前错误地沿用 DSH 会话，参考 `147aa2cb0` home_shell.dart、quick_panel.dart、agent_conversation_panel.dart。compact 在 engine-motion 负责运行环境与独立日志滚动，settings 在 workspace 查 Launcher 和生命周期，webhome 在 release 做代码结果和子轨迹。剩余核对含停滞提示行内停止、主题、其他组件清单和真机边界。四树合入、CI 问题跟踪与清理仍由我负责。

## 2026-12-28 15:27（UTC+8）正式发布完成，继续核对原生迁移



- [2.3.29+12281449 正式版](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.29%2B12281449) 于 15:21 发布。标签和 origin/main 均为 `511077964`，正文与该提交 RELEASE_NOTES.md 一致，[发布 CI 52242137352](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52242137352) 成功，包括签名及两个更新作业。唯一 arm64 APK 为 400861308 字节，SHA-256 `f6c00db00ba7ecd4eb37c90cd4e2eb6641a2597c6d5bb95bd5db0d2fc2572a2d`。已复核两份清单的摘要，差分清单包含上一正式版 2.3.28+12280436，目标摘要与本版一致。没有安装或清数据。
- 以下改动只在本地 main 和 [独立 CI 52247180451](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52247180451) 的 `ci/pocket-2329-parity`，尚未发布。工作区与插件见上一节，`0297b1f6f` 保留 Web 偏好和工作区首发草稿并按登录记录引擎，`c6ca62dbb` 合入 `55208dfd5`、`77e9aefa7` 的登录选择，`150cddcb7` 合入 `af9ee28a6` 的设备回归，`e52ef6440` 合入 `867f6d2aa` 的主机和新建聊天实时引擎选择器。待 CI 验证，不重复推送 main。
- 我负责集成、Agent 明确选择后的一次标准打开、追踪 CI 和完整组件核对。compact 在 engine-motion 补空聊天选择与登录入口，settings 在 workspace 补真实宿主跳转回归，webhome 在 release 补 Flutter `91583c198`、`5daaa8654`、`d93098207` 的工具与整轮过程吸顶。先比对 2.3.25 `147aa2cb0` 页面、逻辑和补丁，再核对 UI、主题和动效。全分支已重新刷新，origin 69、upstream 2787 个分支与服务端一致。四棵任务树待全部合入 main 并核实后清理，其余现场保留。手机只做轻量检查，重型验证交给 CI。下一次在上下文用满或 100 轮前刷新交接。

## 2026-12-28 15:04（UTC+8）本地主线更新

- 发布与后续迁移分开。远端 main 在 `511077964`，[运行 52242137352](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52242137352) 平台 UI 已通过，其他作业运行中。发布状态、正文、APK 和两个侧件仍需核实。发布若受阻，在 parity-audit 树从该提交修复并更新说明，单独推送该树至 origin/main，再合回本地主线。不要把本地下列新增内容混入 2.3.29。
- 本地 main 的 `33b81d6b4` 合入 workspace 树 `bb740a2d9` 和宿主接线，工作区分区全页可由主聊天、设置与 Web 首页进入，主机变更销毁旧操作，选中后等第一条消息才创建。`76698f152` 合入 release 树 `47c5ae91e`、`eae8daa05`、`fa57b6c48` 的插件加载与详情滚动修复。设备回归待 CI 验证，首次 1px 回弹仍需实测。
- compact 已在 engine-motion 树提交 `55208dfd5`，继续扩展实时选择，集成负责人待接入 AgentSettings、登录页和主机切换器，按当前登录保存选择。settings 复查工作区，webhome 复查 Flutter 补丁。各项确认后合入本地主线，用 ci/pocket-* 隔离验证，复查四棵临时树并清理已合入成果。手机只做轻量检查，重型验证交给 CI。不安装或清数据。后续每次交接以最上方最新记录为准。

## 2026-12-28 14:51（UTC+8）发布与迁移并行

- 已将 `511077964` 推至 `origin/main`，[2.3.29 发布 CI 52242137352](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52242137352) 正在运行。先核实运行结果、实际 Release、签名、APK、metadata 和 delta，不要用推送成功代替发布。若需修复本次发布，基于发布提交单独修补，不要让尚未验收的迁移混入。手机只做轻量检查，重型验证交给 CI。不要安装或清数据。
- 下表四个分支已快进至 `511077964`。后续工作未纳入本次发布。集成负责人负责工作区路由、目录生命周期、Agent 引擎按主机保存与选择、smoke 及全部合并。settings 在 workspace 树负责工作区全页、分区和动作，compact 在 engine-motion 树负责设置「使用」进入登录和确认选择，webhome 在 release 树负责插件首次加载和详情返回。parity-audit 树暂留用于隔离发布修复。各分支提交和未提交现场以 `git worktree list`、`git status`、`git log --all` 为准。
- 已复查 `c553cd7e8` 和 `147aa2cb0`。入口的登录资格须按实时选择与缓存抽屉区分。工作区离开聊天时原有 `foreground(false)` 会停止目录，保留当前登录的唯一订阅、复查用户操作与旧确认，是全页迁移的关键。

## 2026-12-28 14:45（UTC+8）接续检查点

目标是先修复 2.3.29 发布阻塞并验证公开产物，再持续按 Flutter 2.3.25（`147aa2cb0`）复查页面、动作、分区和历史补丁。用户已授权推送与发布，没有授权手机安装、清数据或改其他项目。手机只做轻量检查，重型验证交给 CI。用户要求不重复已完成的本机测试。接续时先检查当前 Git 和 GitHub 状态，每轮在 100 轮或上下文用满前刷新本节。

- 已刷新并按 SHA 对比全部远端分支，origin 68、upstream 2787，均与服务端一致。已检查 13 个本地分支、12 个工作树及全分支功能、符号、文件与测试历史。保留原有七个其他工作树，尤其是 pocket-hive-disable 的修改和 pocket-release-220 的两份日志。所有 GitHub 查询均指定 `--repo KouzakiUmi/dsh-pocket`。
- 发布前远端 main 为 `cc99d6da7`，[运行 52231864600](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52231864600) 的 chat、smoke、settings 失败，未签名发布。正式版仍是 [2.3.28+12280436](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.28%2B12280436)。本节所在提交为下一次 2.3.29 发布候选，推送后按提交 SHA 查对应运行及产物。上次日志在 `$env:TEMP/pocket-52231864600.log`。
- 本地 main 的 `53c2940a3` 分离插件列表滚动，`f018859a4` 将聊天自动定位移出布局阶段，处理回答提问和重连两项异常。临时 .patch 已通过反向检查，不加入提交。下表均已合入本地 main。原分支前缀为 `codex/2.3.29-`。

| 来源 | 提交及主线落点 | 对账 |
| --- | --- | --- |
| parity-audit | `afe41d3d7`、`6b4125263` → `15ef00711` | 欢迎动效、Agent 建议偏好、Activity 和页面两种设置返回，保留草稿断言 |
| engine-motion | `fe0b27cac`、`d8a07b3b6`、`01dd9a2e0` → `4570e8abf` | 状态环、抽屉切换与关闭动效。按实际布局密度检查 36dp 高度和短屏可见性 |
| release | `a8ffecf35` → `934c93617` | WebHome 键盘覆盖手势区，保留小于 1px 误差并补导航区与状态栏组合 |
| workspace | `6e4bb13ff` → `9c9349f5b` | 等待引擎字段加载，滚动至 MCP 保存和计划删除，检查确认前、取消后没有写入。旧引擎超时的底层异常未被旧测试保留 |

已核对 `tooling/check_native_results.py` 收集既有回归类，`.github/workflows/pocket.yml` 接入验证并读取非空发布说明。`git diff --check` 通过，未重复本机测试或构建，新增修改待 CI 验证。之前离线记录只覆盖旧提交。接下来核实签名、正式 APK、metadata 与 delta。确认主线包含成果后清理本轮工作树和分支。

由集成负责人继续核验工作区全页与返回、Agent 实时选择时的登录、插件首次滚动和 Flutter 历史补丁。抽屉按 `c553cd7e8` 忽略过期登录标志，保留快速切换。Flutter 的 `durableCallsHostProvider` 仅允许 iOS 和鸿蒙本机引擎读取 UnknownResults，Android 不显示此横幅。Android 12+ 实时玻璃与小米 15 高刷手势待真机验收。见[对照矩阵](docs/design/native-flutter-logic-parity-2026-12-28.md)和[升级说明](RELEASE_NOTES.md)。

以下为历史记录。

# 2026-12-27 · 稳定版恢复，原生移植在本地继续

正式渠道为 [2.3.25+12270605](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.25%2B12270605)。`origin/main` 位于 `147aa2cb0`。2.3.24+12270453 的 APK、metadata、delta 均已转为草稿，保留标签，不向客户端推荐。已装 2.3.24 的用户先复制未发草稿，待任务结束后覆盖安装 2.3.25，不要清除数据。

- [正式版作业](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52014968103) 已完成。首次 Compose 键盘 Shift+Enter 断言失败，原提交重跑通过，未跳过该用例。八个启用作业通过，android-tests 按工作流条件跳过。公开 APK 可下载，已核对正式版本、签名作业和更新配套文件。未连接手机执行安装。
- `8245d3046` 的应用界面与 `147aa2cb0` 的 `app/lib/ui` 相同。后者保留截至 `f22e7524d` 的前台服务存活期间重启、网络回调与 DNS 写入修复。以该稳定版为 UI 和操作基线，结合 `reference/flutter` 及 `reference/flutter-2.2.1` 追溯原始接线。
- 本次快进至远端原生提交 `a4d1b779d`。另取到 `upstream/main` 的 `9a2c6fe1f`，当前可见历史无共同祖先，单独比对。核查了本地和两组远端分支、工作树、历史入口与回归。旧 Android 挂载逻辑随历史迁移退场，沿用原生模块，不接回 Flutter 引擎和旧回退。既有 hive-disable 工作树的历史政策由 `450d38901` 等主线提交承接，保留原现场。
- 发版后从 `f5ff6210f` 恢复本地原生开发，版本为 2.3.26，未推送、发布或安装。主聊天、侧栏及功能入口见 `b2bf284ec`、`cd047481c`、`8987d6569`，运行条与标题栏见 `6842fc19e`、`44214e468`、`d04abf546`。任务编辑、子代理续聊和 Bot 操作分别合入 `bba1efc18`、`d1f815eae`、`68f349a45`，CI 接线见 `8ca1127e7`。逐条核实 26 个协作提交均为本地主线祖先。本轮临时工作树及分支均在确认无独有成果后清理，原有七个其他工作树保留。
- [移植对账与未验收分支](docs/design/android-flutter-parity.md) 由 Android 主线集成负责人继续跟进。特别检查首次启动、设置分支、主机配置、插件写操作、子会话断线与历史、Bot 文件和流式显示、跨登录及升级草稿、连续通话和后台通话。实际行为未逐项验收，原生版不可作为正式更新推送。
- 手机只做轻量检查，重型验证交给 CI。Windows 上按测试 XML 核对 core-protocol 409、feature-chat 85、feature-settings 154、feature-shell 150、feature-agent 59、feature-hive 27，共 884 个 JVM 测试通过。已编译这些界面模块和 smoke 的设备测试并检查资源合并。正式 Android 宿主 Arm64Debug 设备测试编译成功，下载、网页选文件、网络访问、重启策略及重启网络状态五组 28 个 JVM 测试通过，共计 912 项。工具检查 7 项通过。实际安装、完整 CI、Android 模拟器交互未执行。设备用例待 CI 验证，覆盖升级与同数据逐项比对待真机验收。

---

以下为历史交接，当前发布和开发状态以上文为准。

# 正式 Android 宿主在前台服务存活期间重启引擎

本轮从 `7807df51` 接续。网络回调重构和回归已合入本地 `main`，代码及测试落点为 `2c7e5088`。远端 `origin/main` 和正式版 2.3.23 仍为 `8245d304`。未推送、发布或安装。版本号和发布说明保持不变。

## 已改文件与运行路径

| 本地主线提交 | 改动 |
| --- | --- |
| `a7f5e3c1` | [RuntimeController](app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/RuntimeController.kt) 和 [DshService](app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/DshService.kt) 通过 [RuntimeNetwork](app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/RuntimeNetwork.kt) 协调运行编号、系统注册和 DNS 写入。复用 [NetworkAccess](native/core-platform/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/core/platform/background/NetworkAccess.kt)。[RuntimePlugin](app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/RuntimePlugin.kt) 首次发送和控制器后续推送共用状态事件格式。 |
| `a1c32309` 经 `bfdcc860` 合入 | [Flutter 回归](app/test/runtime/runtime_bridge_parsing_test.dart) 用同一条 RuntimeBridge 订阅回放[七个状态事件](app/test/fixtures/runtime_network_restart.json)，检查重启时清空旧记录、新限网解除后保留新时间。 |
| `2c7e5088` | [RuntimeNetworkRestartTest](app/android/app/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/RuntimeNetworkRestartTest.kt) 新增四项回归。[Gradle](app/android/app/build.gradle.kts) 把共享样本加入测试资源。[Android 集成作业](.github/workflows/pocket.yml)和[构建脚本](tooling/build-pocket.sh)均选中该类和已有 AutoRestartPolicyTest。Flutter 用例已在 session_tests。 |

引擎退出时立即撤销旧回调。自动重启直接调用 `startProcess()`，即使服务没有收到新的 `ACTION_START`，也会在主线程按当前运行重新注册。旧 DNS 事件到达时和排队写入前都会检查归属。同一运行中服务换代时，旧服务销毁不会清掉新服务的限网记录。正式主聊天资格、读写路径和审批没有变化。独立壳仍不能仅凭回环地址认定本机引擎归属。

## 验证边界

手机只做轻量检查，重型验证交给 CI。已核对调用链、两端事件字段、七帧 JSON 的值和类型、测试资源路径、CI 清单、版本号和发布说明。`git diff --check` 及构建脚本和 Android 集成步骤的 `bash -n` 语法检查通过。独立复核已覆盖生产改动和四项回归。

JVM 用例用可控队列和模拟的系统注册驱动生产组件，在临时目录核对 `etc/resolv.conf` 的实际内容。七帧样本覆盖先注册再就绪的时序。引擎先就绪时，注册会再推送一次当前状态，另有用例检查。Flutter 端用模拟平台通道解码同一份样本。尚未在 Android 上实际启动服务、终止引擎或触发系统限网。

开工前刷新并核对全部 66 个远端分支、全部本地分支及四个工作树。按功能、符号、文件与测试核查历史，复用主线 `99eae34b`、`6dde63b5`、`1f973a67` 的实现。参考分支 `aaca44ea` 未包含独有的网络重启回归。协作分支 `refactor/network-restart-events` 已合入并删除，两个临时工作树已核对并移除。保留原有未跟踪文件、参考树及两个 ukffv 工作树。渠道补丁 `daf9871f` 的移植见[既有记录](docs/design/android-native-handoff-2026-12-26.md)。

## 下一步

1. **待 CI 验证**。获专用验证分支推送授权后，检查 Android 集成作业的 RuntimeNetworkRestartTest、AutoRestartPolicyTest、NetworkAccessTest，原生 NetworkAccessRunTest，Flutter 的 runtime_bridge_parsing_test 和 background-net 非 golden 组。此前独立壳后台服务、通知与重试的 CI 也仍待核对。
2. **待真机验收**。另获安装授权后检查引擎运行超过一分钟后被系统回收、服务存活并自动启动新运行，核对切网、锁屏限网又解除、恢复同一会话、手动停止和个人 Root 重启。
3. **下次会话建议只做一项**。按[后台核对表](docs/design/android-native-approval-audit.md)核查独立壳通知权限被撤销或渠道被禁用后的提醒撤回与恢复。先查全分支和实际入口，再补缺失的行为与回归。

上轮限网归属说明可用 `git show 7807df51:HANDOFF.md` 查看。独立壳后台重试见 `bc53eb1b`，通知返回和同名会话隔离见 `git show 10a142b0:HANDOFF.md`。
