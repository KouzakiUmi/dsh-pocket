# Agent 账号、渠道、清单与主题核查

本轮以本地 `main` 的 `4db7115412` 和终端补丁 `63c50ad0c8` 为核查点，覆盖独立与嵌入式 Agent 会话、后端详情、账号和 API 配置、渠道、插件清单、Agent 扩展及相邻的常用交互。历史对照为 Flutter 2.3.25 含补丁的 `147aa2cb0`。本文不据本地提交推断远端、安装包或发布状态。

## 从当前会话进入设置

| 核查项 | 本地入口及行为 | 主要回归 |
| --- | --- | --- |
| 会话左滑 → 模型 → Agent 设置 | `AgentScreen.kt` 的 `ControlsDialog` 进入 `AgentInventoryPage`。旧实现借用斜杠菜单，嵌入会话缺少菜单时点了无响应。`92975ed4d8` 在 `AgentRoute.kt` 提供独立的 `AgentInventoryActions`，校验当前会话、主机通道、检测轮次和后端行身份。`42130c6ff4` 用行对象和渠道状态隔离点击节点，内容相同的新探测也注销旧操作。| `AgentScreenTest.liveInventoryUsesTheHostDirectoryAndOwnSettingsCallbacksWithoutASlashPalette` |
| 后端设置及返回 | `NativeConversations.kt` 从嵌入式入口打开 `SelectedBackend(row, details = true)`。`EmbeddedAgentStore` 由 Home 导航项持有，同一引擎、主机、后端及访问轮次复用原控制器。切换或离开时清理对应存储。`AgentRouteEntry.enter` 对同一控制器只消费一次目标，返回时 `LifecycleResumeEffect` 仅刷新列表。| `ChatHostModelTest` 检查身份变化，`AgentInitialSessionTest` 检查重复进入及登录后的单次打开 |
| 渠道选择与管理 | `63892819f2` 让两种会话共用 `hostChannelPicker` 和 `AgentChannelSheet`。没有模型列表、没有 OAuth 提示但宿主提供目标的 Agent 仍能进入。管理操作复用当前会话的渠道回调，选择、确认、重启仍各自独立。| `AgentActivityScreenTest.aDirectoryTargetWithoutOauthOrModelsCanManageChannelsWithoutOpeningAnotherChat` 检查重复点击管理只导航一次，且只有一个 `open`。`ChannelSettingsTest` 检查取消、确认、重启 |

## 账号和 API 配置

- Flutter 对照在 `app/lib/ui/remote/agent_settings_page.dart` 的已验证后端分支、`agent_api_keys_page.dart` 和 `agent_providers_page.dart`。旧原生会话依赖 OAuth 或已激活的渠道提示，可能漏掉尚未分配的目标。现在从 `ModelRoutes.loadWhenReady` 读取宿主的 `targets`，按后端 ID 决定能否管理共享渠道。单渠道与多渠道分别核对实际归属，过期的 active ID 不能证明已分配。
- `AgentChannelEntry.kt` 区分载入、失败、不支持、已读取。载入或读取失败时保留渠道入口和对应提示，用户可打开管理页重试。明确不支持或成功读取后没有该目标，才给支持独立配置的后端显示 Key 管理。DSH、ACP DSH 与 ACP Gemini 不参与这套目录。Pi 在账号页仍单独管理多个服务。
- `843eab2674` 把账号管理资格和是否提示登录放入 `AgentBackendInfo`。已登录、有 Key、已分配渠道或已配置本地 CLI 的后端保留账号管理。`AgentBackendSettings.kt` 也检查目录是否已分配，未提供账号操作的自定义 ACP 不显示空登录行。AGY 优先采信自己的 OAuth 探测。`AgentSignInPage.kt` 使用中性账号标题，只有确认后才切换账号。可用的会话内登录命令仍按实际能力提供。
- `AgentProviderPicker.kt` 仅允许断开 Pi 列表内来源为 `stored` 且已连接的服务，用户确认后由 `AgentLoginClient.disconnect` 再校验当前列表与服务身份。主机环境提供的服务只读。普通账号页提供宿主支持的换号流程，未发现各后端通用的退出协议。
- `63c50ad0c8` 将嵌入式登录页接到与独立会话相同的 `AgentTerminalVisit.loginAction`。缺少终端端点权限时仅保留复制。点击后才发起能力探测，受拒时显示错误，不能借用其他主机。成功后仅预填已有的固定命令，用户仍需按回车。旧版宿主明确不提供独立终端时沿用原有会话终端流程，没有已选 DSH 会话时可能创建 DSH 会话供终端使用。此路径不重新打开 Agent 会话。
- `12e04d1845`、`6e2df27aaf` 让 `AgentKeyPage.kt` 和 `AgentKeys.kt` 保留选中状态、官方账号、添加、编辑、使用和删除操作。Claude、Codex、AGY、Pi 各按后端显示可用字段。Pi 显示协议和多个模型，保留写回所需的上下文标记，不提供单选切换。自定义条目与官方预设 URL 重合时保留自己的名称。列表仅显示 Key 尾号，详情仅提取地址中的主机和端口，换主机或后端时清除编辑状态。
- 只读重试复用 `core-protocol/HostRead.kt`。连接故障、指定网关状态及暂时未就绪最多重试两次。拒绝、取消、失去当前访问资格时停止。写入、删除、切换、登录、断开和重启不重放。`ModelRoutesTest.directoryLoadDistinguishesErrorsAndNeverReplaysCancelledReads` 按错误类型分别检查请求次数。

## 清单和相邻页面

| 区域 | 已检查与修改 | 待验证边界 |
| --- | --- | --- |
| 引擎 → 插件清单 | 对照 Flutter `plugins/plugin_inventory_page.dart`。`f12afe2611` 的 `PluginInventory.kt` 先提供可用名单，来源和配置补充读取失败各自提示。只有旧接口缺失且有列举权限才改用兼容的插件名单接口。`PluginInventoryPage.kt` 将错误、来源、系统组件和预设分组，错误默认展开，搜索临时展开命中项。图标取条目元数据或所属插件，经 `PluginAvatar` 展示。| `EngineSettingsTest` 包含预设、语音返回、同一组件同时有配置和语音、长清单刷新保留位置。还需真实大目录、宿主断连后重连和混合版本插件验证。|
| 设置 → 能力及插件管理 | `1bb2c0a1d3`、`6991f492a4`、`b0703dd80b` 保留同一访问权限内的目录和列表位置，重新打开详情时再次核验。参考 [图标审计](icon-audit.md)。| `PluginSettings.kt` 中单个复杂配置表单仍按 `fields.forEachIndexed` 展开，需用超长配置实测。|
| Agent 设置 → 扩展 | `abc4d53dd1` 让 `AgentActivityController.inventory` 在当前连接内重试只读查询。技能与子代理分组、计数、图标和详情齐备，超过 8 项默认收起，可检索名称和描述。每个分区保留滚动位置，刷新出错保留只读旧内容并禁用过期写入。| MCP 服务器和指令文件仍逐行生成，Key 管理、渠道快捷选择以及 Pi 已连接服务也未做大目录分页。长名单需要评估首屏、返回定位及放大字体。|
| 输入工具条、用量与上下文 | `9ade4cf3a7` 共用 `ChatComposerActions` 和 `ChatComposerAction`，对照 `plugins/native/composer_capsules.dart`。`c91c616632` 在工具条、附件、侧栏和详情共用 `hasContextInfo`、`hasUsageInfo`。仅有容量时隐藏百分比，实报零与缺失分开处理，保留可查询或压缩的 CLI，以及有费用、限额、单次用量的入口。| 此处检查 Agent 显示条件。速度数据来源与消息时序另见 [渲染审计](code-syntax-audit.md)。未以真实 CLI 同时测量速度与用量。|

## 主题复查

沿 `LocalThemeLibrary.selected`、`NativeMainActivity.kt`、`DshTheme.kt` 和 `Shapes.kt` 核对了主题包、颜色、表面、边线与 Material 形状映射。下列是最初查到的高频固定形状及其落点。

1. `44ce5cc386` 在 `AgentScreen.kt`、`ChatRequestCard.kt`、`ChatComposer.kt` 和 `AgentGoalStrip.kt` 接入审批代码预览、操作项、引用、附件、目标预算与状态表面。发送按钮保留主题包单独选择的形状。
2. `0fcf03e834`、`2ee343d913`、`ffbe0497c8` 接入插件搜索和反馈、会话标签、时间线附件、工具图片、模型卡片、面板、搜索和欢迎页。二次扫描时 `ChatPeerCards.kt` 的固定气泡和 `ModelPickerBody.kt` 的固定圆角仅出现在未选择主题包的分支。
3. `c0038c0b89` 调整自定义 Agent、工作室控件和草稿预览外框。`ThemeStudioSheet.kt` 的外框位于草稿主题外层，直接用 `materialShapes(preview)`。头像、颜色样本和有明确含义的圆形标记仍保留。API 表单和插件清单抽查了输入框、列表行和确认弹窗。

复查限于上述控件和少数主题切换回归。优先实测深色切角与浅色圆角下的长 API 地址、渠道高级字段、禁用行、键盘遮挡及弹窗对比度，再检查自定义字体和图片叠加。尚未逐个主题包或逐个组件进行截图对比。

## 验证记录和后续

- `.github/workflows/pocket.yml` 原生单测和设备任务通过 `tooling/check_native_results.py` 校验结果。相关类还包括 `AgentOperationsTest`、`AgentLoginTest`、`AgentControllerTest`、`AgentCommandsTest`、`PluginInventoryTest`、`AgentSettingsTest`、`AgentCustomPageTest`、`ChatComposerTest`、`ChatRequestCardTest`、`ThemeStudioSheetTest`。测试接线与测试结果分开记录。
- 集成负责人在 Windows 的 Android 11 与 Android 17 环境复现了等值后端替换时旧点击仍触发登录的问题。`42130c6ff4` 保留原断言后，两端复测旧点击、渠道管理单次打开及 API 编辑状态隔离三项通过。`ChannelSettingsTest.scopedPickerShowsManagementWithoutSwitchingAndConfirmsOnlyTheNamedBackend` 也在两端通过。加入 `843eab2674` 后，Android 17 复测登录、渠道与 Key 的六项用例通过。此记录只覆盖所述子集。
- 终端补丁在 `AgentScreenTest.terminalLoginNeedsATapAndLosesAccessWithTheHost` 和 `TerminalControllerTest.agentLoginOnlyPrefillsThePermittedTerminalOnceWithoutSubmitting` 补了点击、权限撤回和单次预填检查。未触碰真实终端或登录凭据。
- 复查发现 `HivePreferences.peerDefaults` 会把 Pi 默认模型与推理强度带到新会话。主线 `8fc962a2f2` 已对接端点编辑、删除确认和同主机偏好校正，详见 [RC1 工作区与设置核查](dsh-040-workspace.md)。新增回归使用模拟响应和内存偏好。仍需在隔离测试宿主验证新会话、现有会话保持、账号切换和权限撤回，未用真实凭据执行写入或注销。
- 手机只做轻量检查，重型验证交给 CI。各分批提交执行了 `git diff --cached --check`。未报告通过的回归待 CI 验证。
