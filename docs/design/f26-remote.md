# 2.3.26 远程连接与外部 Agent 交互核查

Android 基线为 `147aa2cb0` 的 `app/lib/ui/remote/`、`app/lib/ui/terminal/` 和对应测试。原生核查从 `afba3f7bc` 开始。「已有」表示在源码中跟到了实际调用，「修复」表示本轮已改代码，二者都不代表通过设备验证。未查项继续保留。手机只做轻量检查，重型验证交给 CI。

## 自定义 Agent

| 原版页面与操作 | 状态 | 原生路径与证据 |
| --- | --- | --- |
| `agents_page.dart` 列表添加自定义 Agent，`native_agent_settings_page.dart` 的自定义后端设置 | 修复，待验证 | 主机已有 `runtime/agent-host/lib/agents/commands.js` 的三个操作，原生客户端无调用。设置列表和会话目录接入 `AgentCustomPage`，自定义后端的会话设置也能进入。离开后刷新后端列表，不主动切换会话。 |
| `agent_custom_page.dart` 的 Android 列表、错误重试、模板、参数预览 | 修复，待验证 | `AgentCustom.kt` 通过当前 `AgentChannel` 调用 `custom-agents` 和 `custom-agent-add`。15 项模板只填入输入框，用户确认后才把程序和参数数组交给所选主机。不会在手机上执行输入的命令。 |
| 原生菜单复制命令、确认删除与换主机失效 | 修复，待验证 | 只展示名称，打开菜单后才提供复制和删除。删除仅发送选中的 `acp:custom-` 编号到 `custom-agent-remove`，不卸载 CLI。读写绑定同一通道与列表实例，旧表单不会转移到新主机。 |

回归用例为 `feature-agent` 的 `AgentCustomTest` 和 `AgentCustomPageTest`。前者检查主机参数和过期请求，后者通过 Compose 操作重试、预填、编辑、保存、取消和确认删除，并切换模拟主机验证旧页面失效。

## 终端

| 原版页面与操作 | 状态 | 原生路径与证据 |
| --- | --- | --- |
| `terminal_page.dart` 的目录、接管提示、沙箱级别、胶囊标签与加号 | 修复，待验证 | `TerminalScreen` 与 `TerminalTabMenu` 取选中进程或环境的工作目录，按实际 `origin/control/sandboxMode` 显示 Agent 状态。点加号使用当前主机已校验的首选 Shell。 |
| 点更多或长按未选中的标签，重命名、选 Shell、结束进程 | 修复，待验证 | 旧版 `terminal_state.dart` 和 `terminal_api.dart` 的重命名在原生端没有调用。现按主机与会话分别调用 `hostTerminal/rename` 和 `terminal/rename`，只在确认成功后更新目标标签，保留原生结束确认。Shell 选择复用原有安装列表、失败重试、缓存和保存。 |
| 键盘、粘贴、切回应用 | 已有输入与粘贴审阅，补回操作菜单和前台恢复，待验证 | 仅当前可写标签显示键盘与粘贴，沿用 `TerminalWorkspace` 对多行粘贴的审核及连接代次隔离。回前台只重连断开的可见标签，其他标签继续保留，不补发输入。其他客户端新建或关闭标签的实时同步尚未验证。 |

回归用例补在 `TerminalControllerTest` 与 `TerminalScreenTest`，包括长按后台标签重命名、选中状态、加号和 Shell 分流、重命名拒绝及断线后无输入重放。

## 外部 Agent 消息

| 原版页面与操作 | 状态 | 原生路径与证据 |
| --- | --- | --- |
| `agent_chat_list.dart` 和 `agent_chat_screen.dart` 的「叫别的 Agent 看看」 | 修复，待验证 | 只在当前可操作会话最后一条已结束的回复显示操作。复用主聊天候选和确认弹窗，保留 DSH 和当前可用的其他后端。确认时重查会话、连接代次和候选名单，只把用户确认的指令发入原会话，草稿和附件不参与。 |
| 供主聊天使用的可选 Agent | 修复，待验证 | 设置和会话目录仅在拿到有效主机快照后调用当前主机的缓存入口。探测失败不清空旧快照，不在回复菜单中启动探测。 |

回归用例为 `AgentScreenTest`、`AgentControllerTest` 与 `AgentSettingsLogicTest`。

## Agent 目录、设置与登录

| 原版页面与操作 | 状态 | 原生路径与证据 |
| --- | --- | --- |
| `agents_page.dart`、`native_agent_settings_page.dart` 进入单个 Agent | 修复，待验证 | 原生后端行只切换启用或显示文字。现从目录卡片和设置列表进入 `AgentBackendSettings`，保留启用开关、检测、状态、版本、Codex 扩展上下文和自定义后端入口。 |
| 选择已验证 Agent 和正在运行的会话 | 修复，待验证 | `AgentVisit` 绑定当前主机和目标页面。点击正在运行的会话时再读一次列表，核对主机、键、会话编号和实例。新聊天只从用户明确选中的可用后端打开，不自动发送输入，退出后不重放。原 Flutter 还会保存默认 Agent 并返回首页，原生现有独立目录的持久默认项未恢复。 |
| 登录、渠道和密钥 | 已有操作，补回详情入口，待验证 | 复用 `AgentSignInPage`、`AgentKeyPage` 和 `ChannelSettings`。从 `ModelRoutes` 读取主机的渠道目标，按目标决定显示渠道还是密钥。手动登录复用 `AgentTerminalVisit` 的固定命令与终端，离开后重查。浏览器授权、登录码和真实密钥变更未实测。 |
| 安装、升级、修复和卸载 | 修复，待验证 | `AgentSettingsController.maintain` 使用主机 `commands.js` 的 `install` 和 `uninstall`，分别采用主机宣告的安装版本、已安装过期名单、Pi 管理状态、可卸载标志。超时不自动安装。卸载要二次确认，写入失败只读回一次。手动安装仅显示和复制 `agent_setup.dart` 的固定样例。安装进度文本未恢复。 |
| 历史会话 | 已有，待验证 | `AgentScreen` → `AgentController.openHistory` 与 `resume` 读取已有会话、按所选工作目录继续。宿主真实历史、首次登录后返回行为仍需验证。 |

新增交互回归在 `AgentSettingsTest`，控制器回归在 `AgentInitialSessionTest`、`AgentSettingsLogicTest`。未实连主机，未安装或卸载任何 Agent。

## 远程主机

| 原版页面与操作 | 状态 | 原生路径与证据 |
| --- | --- | --- |
| `remote_screen.dart` 从「更多」打开对话备份，顶部返回 | 修复，待验证 | 模拟器复现返回后回到登录区。原生切换子页会销毁整个目录，现为目录单独保存列表位置。在对话备份、设备和控制台期间保留原目录数据，隐藏登录弹窗和返回处理。`RemoteHostsTest` 从滚动列表进入真实 `WorkspaceBackupPage`，点左上角返回，不再滚动即可看到备份行。 |
| `network_details_sheet.dart` 连接路径、耗时、延迟、IP 版本和协议 | 修复，待验证 | DSH Remote 已连接卡片可点入详情，切回手机单独保留。按 `packages/dsh_remote/lib/src/transport/peer_connection.dart` 只取当前 ICE 候选对，剔除歧义、失效、异常读数，仅保留路径类别、IP 版本、协议、时间与回退类型。刷新只读取当前 WebRTC 连接的本机统计，不发探测包。纯中继和未返回 RTT 的连接按原版显示未测量。 |
| `_ComputersSection` 已配对电脑列表、编辑与连接 | 修复，待验证 | `RemoteComputerRows` 显示已保存的名称、首个地址、当前状态和单独编辑入口，清单不带配对令牌。选择电脑仍从主机切换确认进入，仅编辑时不能连接或开始配对。复用 `ComputerPanel` 的重命名、地址修改和删除确认。 |
| `remote_pairing_page.dart` 扫码、从图片读取、粘贴链接 | 已有，待验证 | `ComputerPanel` 和 `ComputerOffer` 校验后先展示授权提示，用户取消或缺少相机时不发起连接。新增 `ComputerSettingsTest` 和 `RemoteHostsTest` 检查编辑、连接与配对分流。 |

网络详情回归位于 `RelayCarrierTest` 和 `RelaySettingsTest`。仍需在真实局域网、直连、TURN 和中继链路中核对数据及断线恢复。

## 其他页面

| 路径 | 状态 |
| --- | --- |
| Agent 新会话默认参数、仓库级指令、MCP 与技能列表 | 未查完，需核对会话内外的实际支持范围 |
| 远程主机、配对、SSH、DSH Remote 登录与中继 | 未查完，需继续核对选择、保存、登录、切换和错误恢复 |

## 蜂群实操与剩余差异

| 原版路径 | 当前接线和验证 |
| --- | --- |
| 从主机名切换主机 | 主机名打开选择面板，托管本机的图标进入引擎，远程主机图标查看网络信息。先看当前主机、蜂群和可用 Agent，再进入远程管理。手动打开了面板、展开 Agent 并点入远程页，按返回回到侧栏。主机检测把重复的 acp:dsh 排除。 |
| 订阅与建房 | d4c6bbbcd 恢复 watch 参数。HiveBridgeTest 从本地 JS AgentHub 取得模拟回复、后续消息和任务。Windows 上的模拟器也已收发模拟消息。 |
| 蜂群首页与房间 | c290c9b75、9ea14addc、35118c68c、101ddcc35 接回房间与地图、附件、任务、成员入口。房间被撤回后不能发送。设备回归 f26-hive-12 覆盖 19 项。 |
| 工作目录与互通 | 7d6014077、6f2c40d58 让建房使用已选工作区或主机默认目录，房间和会话标题栏遵循 hive_across。偏好读取完成前不允许跨设备。 |
| 成员私聊 | 7749f1dca、c201116d2 给每次登录保存独立的内存记录。只处理用户在本次访问提交且已确认的消息，以及同一轮完成的回复，不持久化，不写回房间。直接访问的 DSH 成员走主会话，其他成员走 Agent 会话。回到房间后不再补收未完成的回复。 |
| 仍有差异 | 多台直连主机同时聚合、离开私聊后短时补收、地图消息动画和长按收件人转盘手势未对齐。真实局域网、配对电脑、断线恢复和付费模型未验。 |
