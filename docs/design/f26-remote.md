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

## 其他页面

| 路径 | 状态 |
| --- | --- |
| Agent 设置、登录、凭据、运行中和历史会话 | 未查完，需继续核对各入口及动作执行条件 |
| 远程主机、配对、SSH、DSH Remote 登录与中继 | 未查完，需继续核对选择、保存、登录、切换和错误恢复 |
