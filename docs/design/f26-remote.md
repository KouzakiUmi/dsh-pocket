# 2.3.26 远程连接与外部 Agent 交互核查

Android 基线为 `147aa2cb0` 的 `app/lib/ui/remote/`、`app/lib/ui/terminal/` 和对应测试。原生核查从 `afba3f7bc` 开始。「已有」表示在源码中跟到了实际调用，「修复」表示本轮已改代码，二者都不代表通过设备验证。未查项继续保留。手机只做轻量检查，重型验证交给 CI。

## 自定义 Agent

| 原版页面与操作 | 状态 | 原生路径与证据 |
| --- | --- | --- |
| `agents_page.dart` 列表添加自定义 Agent，`native_agent_settings_page.dart` 的自定义后端设置 | 修复，待验证 | 主机已有 `runtime/agent-host/lib/agents/commands.js` 的三个操作，原生客户端无调用。设置列表和会话目录接入 `AgentCustomPage`，自定义后端的会话设置也能进入。离开后刷新后端列表，不主动切换会话。 |
| `agent_custom_page.dart` 的 Android 列表、错误重试、模板、参数预览 | 修复，待验证 | `AgentCustom.kt` 通过当前 `AgentChannel` 调用 `custom-agents` 和 `custom-agent-add`。15 项模板只填入输入框，用户确认后才把程序和参数数组交给所选主机。不会在手机上执行输入的命令。 |
| 原生菜单复制命令、确认删除与换主机失效 | 修复，待验证 | 只展示名称，打开菜单后才提供复制和删除。删除仅发送选中的 `acp:custom-` 编号到 `custom-agent-remove`，不卸载 CLI。读写绑定同一通道与列表实例，旧表单不会转移到新主机。 |

回归用例为 `feature-agent` 的 `AgentCustomTest` 和 `AgentCustomPageTest`。前者检查主机参数和过期请求，后者通过 Compose 操作重试、预填、编辑、保存、取消和确认删除，并切换模拟主机验证旧页面失效。

## 其他页面

| 路径 | 状态 |
| --- | --- |
| Agent 设置、登录、凭据、运行中和历史会话 | 未查完，需继续核对各入口及动作执行条件 |
| 远程主机、配对、SSH、DSH Remote 登录与中继 | 未查完，需继续核对选择、保存、登录、切换和错误恢复 |
| 终端标签和 Shell 选择、键盘、粘贴 | 未查完，需继续核对长按和切换后的目标 |
