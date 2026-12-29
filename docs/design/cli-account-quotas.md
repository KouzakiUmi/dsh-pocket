# Agent 账号额度快照

## 能查到什么

在已打开的会话中，用户主动打开用量详情或点击刷新，宿主才读取该会话所属 CLI 的额度。读取不创建会话，不提交模型请求，也不触发登录。额度由服务端按账号、套餐或模型组统计。当前会话的 token、上下文大小、API 花费和订阅额度分别展示。

显示来源和最后成功读取时间。刷新期间只保留同一主机、会话、进程实例、渠道和账号的上次结果。换账号、重连或切换上游后清除旧结果。更新时间是 Pocket 收到快照的时间，CLI 可能使用服务端缓存。登录失效、权限不足、接口缺失或没有可用数值时，按实际结果说明原因。

| 来源 | 读取方式 | 限制 |
| --- | --- | --- |
| Codex CLI | 使用当前 app-server 的 `account/rateLimits/read` | 限受支持的 ChatGPT 账号。API Key 和自定义渠道不读取订阅额度 |
| Claude Agent SDK（实验性） | 对当前 Query 调用 SDK 的结构化用量方法 | 只读 Anthropic 官方订阅路由，SDK 或 CLI 版本不支持时不查询其他账号 |
| Antigravity CLI | 当前 AGY 可执行文件的 `agy usage --json` | 仅支持当前连接允许复用的个人账号。Gemini API Key、企业认证和未确认的登录方式不回退到个人凭据 |

## Claude 的实验接口

[Claude Code 的命令说明](https://code.claude.com/docs/en/commands)介绍了 `/usage`。Pocket 使用[官方 SDK](https://code.claude.com/docs/en/agent-sdk/typescript) 的 Query。具体的实验接口以 npm 上的 [0.3.346](https://registry.npmjs.org/@anthropic-ai%2fclaude-agent-sdk/0.3.346) 和 [0.3.358](https://registry.npmjs.org/@anthropic-ai%2fclaude-agent-sdk/0.3.358) 包内 `sdk.d.ts` 为准，两份包的 SHA-512 已与发布元数据核对。

- Pocket 当前锁定 0.3.346。运行时检测 `usage_EXPERIMENTAL_MAY_CHANGE_DO_NOT_RELY_ON_THIS_API_YET`，传入 `{ skipBehaviors: true }` 跳过本机对话扫描。接口可能随时改名或删除，界面应标注实验性。
- 只接受 `rate_limits_available` 为真且提供 `rate_limits` 的结果。五小时、七天及按模型划分的每周窗口中，`utilization` 表示已用百分比，`resets_at` 是 ISO 时间。缺失的窗口、未提供的重置时间和明确为零的读数分开处理。
- 不传回历史、账户标识、额外消费账单或服务端返回的任意文本。模型名称只用固定标签，未知分组采用序号。已有会话开始重连或旧 Query 被替换时丢弃迟到结果。

## Antigravity CLI

[Google 发布记录](https://antigravity.google/docs/changelog/)说明 1.5.22 引入了独立的 `usage` 命令。[Google 额度文档](https://antigravity.google/docs/cli/commands/usage/)说明可用 `agy usage --json` 获取各模型组的剩余百分比或数量以及重置时间。部分团队和企业方案不会返回数值，使用 API Key 时应到 [Google AI Studio](https://aistudio.google.com/usage) 查看。

- 从当前 ACP 连接获取认证环境，沿用会话的可执行文件和工作目录。认证成功并切换到新连接后，读取新连接绑定的环境。注销、授权中或连接被替换时不使用旧结果。终端独立换号后应重新打开会话，因为命令行工具可能重新读取磁盘上的登录状态。
- 先核对 `agy --version`，再用 `agy usage --help` 确认独立子命令和 `--json` 选项。没有该子命令时，不尝试 `-p`、聊天斜杠指令或抓取终端画面。
- JSON 字段参考[已公开的命令观测记录](https://github.com/rimio-ai/rimz/blob/main/docs/externals/agent-adapter/antigravity-reference.md)和已校验的发行件。只解析成功、零模型回合的 `command.data.groups[].buckets[]`。五小时和周窗口使用 `remaining_fraction` 换算已用比例。仅提供 `remaining_amount` 时保留非负整数，表示该窗口剩余次数，不换算比例或金额。缺字段、歧义、禁用和未知窗口均忽略。

## 其他 CLI

- [Devin 的命令参考](https://docs.devin.ai/cli/reference/commands)将 `/usage` 定义为当前会话预估的 credits 或 ACU 消耗，`/session-stats` 也是会话统计。未确认可用同一 CLI 登录读取账号额度的接口。
- [Gemini CLI 的命令说明](https://geminicli.com/docs/reference/commands/)列出 `/stats` 的模型统计与额度信息。Pocket 当前未内置独立 Gemini 后端。用户登记的自定义 ACP 不借用 AGY 的认证环境。
- [Kiro CLI](https://kiro.dev/cli/) 的 `/usage` 描述的是上下文窗口。Pocket 的 `kiro-cli whoami` 用于确认登录状态。两者均不足以推断剩余额度。

## 验证范围

本次从 [Google 官方 Windows x64 发行清单](https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/windows_amd64.json) 获取 [AGY 1.6.5](https://storage.googleapis.com/antigravity-public/antigravity-cli/1.6.5-6320729260687360/windows-x64/cli_windows_x64.exe)，核对 SHA-512，在临时目录和空白登录环境中运行 `agy --version`、`agy usage --help` 和 `agy usage --json`。该版本的帮助信息写到标准错误。无凭据时查询返回退出码 1，提示先登录，读取模块识别为 `signed-out`。CLI 自行创建本地日志和内置资源，未启动交互登录。
`node --test runtime/tests/pocket-cli-quota.test.mjs` 在两份宿主代码上用离线数据验证单位、限额字段、认证隔离、旧版本、错误和切换账号期间的迟到结果。未登录真实账户，未发送模型请求。真实订阅与组织策略下的可见窗口仍需相应账号验收。
