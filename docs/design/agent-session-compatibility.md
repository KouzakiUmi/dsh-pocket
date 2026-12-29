# Agent 历史会话与跨账号兼容性

核对基线为 Pocket `f089ff8629`，下文同时记录此轮三个 Host 修复。依据为仓库实际绑定、上游公开协议和 Windows 上的模拟 CLI 回归。官方文档描述的能力可能比用户安装的版本新。未连接真实账号，未删除或归档任何用户会话。

## 从列表到继续对话

1. [AgentController](../../native/feature-agent/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/agent/AgentController.kt) 的 `readHistory` 读设备快照，再通过 [AgentOperations.sessions](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/core/protocol/AgentOperations.kt) 向目标 Host 请求指定目录或全部目录，超时 45 秒。这个请求不带 `cached`。只有 [WebSocket 通道](../../runtime/agent-host/lib/agents/routes.js) 显式请求 `cached: true` 时，才有缓存命中后推送新列表的约定。
2. [AgentHub.sessions](../../runtime/agent-host/lib/agents/hub.js) 按后端和目录保存上次成功结果。列表只含摘要。预览使用 `catalog.preview`，缺失、不可读、无此能力和真实空会话需分别处理。ACP 通用目录没有预览方法。不要用一次有副作用的恢复来模拟预览。
3. 点击已保存行传原始 `backendId + sessionId + cwd`。已有活实例按 `backendId/sessionId` 复用，已结束实例重新走 `open(target.kind=resume)`。Host 等 `history()` 成功才公开实例。权限、登录、工作目录、原有模型或扩展不可用，都可能让恢复失败。主机和客户端都应保留原 ID、原目录、可见历史与重试入口。恢复成功也不证明下一次推理会被当前账号接受。
4. [命令入口](../../runtime/agent-host/lib/agents/commands.js) 拒绝缺 ID 的恢复。检查 [实际后端](../../runtime/agent-host/lib/vendor/agent-backends/agent-backends.mjs) 的 `openAcpSession`、`loadClaudeTranscript` 和 Codex `threadResume` 分支，未见失败后改走新建。单独注意 [嵌入入口](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeConversations.kt) 传 `initialBackend` 且无 `initialLive` 时，[AgentRoute](../../native/feature-agent/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/agent/AgentRoute.kt) 首次进入可触发 `createChat`。因此切入引擎后再打开历史，可能已先建一个空会话。应把浏览历史和主动新建作为两个明确动作。
5. `close` 和 `close-all` 结束 Host 实例，离开页面仅解除订阅。当前通用 Agent 命令没有持久历史删除、归档、改名入口。不能通过删快照、卸载 CLI 或手改文件来替代这些操作。

## 各后端能力

安装目标见 [agent-install.js](../../runtime/agent-host/lib/agents/agent-install.js)，额外预设见 [terminal-acp.js](../../runtime/agent-host/lib/agents/terminal-acp.js)。使用目标主机的 CLI 数据目录和凭据。电脑上的目录不会因为手机登录同一服务而自动同步。

| 后端 | 当前历史与恢复 | 跨上游、存储和管理边界 |
| --- | --- | --- |
| [Codex](https://developers.openai.com/codex/app-server/) | 安装目标 0.179.0。调用 `thread/list`，`archived:false`、`modelProviders:[]`，跨 provider，最多扫描 500 条。恢复用 `thread/resume`，缺目录时先尝试 `thread/read`。 | 同一 `CODEX_HOME`（默认 `~/.codex`）可以列出不同上游的线程。预览搜索 `sessions` 和 `archived_sessions` 的 JSONL，按唯一 ID 匹配。目录适配器的 `delete` 实际调用 `thread/archive`，可能连带子线程，活跃 worker 可能拒绝。未来按钮应写“归档”，恢复归档要单独实现。 |
| [Claude Code Agent SDK](https://code.claude.com/docs/en/agent-sdk/sessions) | `listSessions(includeProgrammatic:true)` 可按目录过滤。按目录和 ID 找 `getSessionInfo`，失败再跨项目按 ID 查，回放主会话和子代理，SDK 继续原 ID。 | 默认项目转录在 `~/.claude/projects/<encoded-cwd>`。更换鉴权不会迁移文件。检查本机 SDK 能力后才可考虑 `renameSession`、`deleteSession`。后者应按删除明确提示，不能沿用 Codex 的归档文案。 |
| [Antigravity](https://antigravity.google/docs/cli/commands/resume/) | `agy acp`。官方 CLI 的 `/resume` 支持查找、改名、删除、导入。Pocket 目录只使用 ACP。原 ID 恢复后还会恢复该会话的 AGY 设置。 | 磁盘登录、Gemini API key 和模型渠道是不同来源。使用 API key 时，打开和回放会按需认证。目录进程不会主动登录。不要把显示在其他客户端页签的会话视为一定可通过当前 CLI 恢复。 |
| [OpenCode](https://opencode.ai/docs/cli/acp/) | 1.19.6，`opencode acp`。官方区分 load 回放和 resume 续接。 | [数据目录](https://opencode.ai/docs/troubleshooting) 通常使用 `~/.local/share/opencode/opencode.db`，可改路径。Pocket 写入的 `OPENCODE_CONFIG` 是渠道配置。官方 ACP 删除可取消活跃请求，Pocket 未暴露该操作。 |
| [Qwen Code](https://qwenlm.github.io/qwen-code-docs/en/users/features/headless/) | 0.31.1，`qwen --acp`。录制开关影响会话可用性。CLI 支持按 ID 恢复。 | 使用 CLI 管理的项目转录。切换渠道要同时重算 `--auth-type`、`--model` 与环境变量。不要把 [qwen serve 的 HTTP 路由](https://qwenlm.github.io/qwen-code-docs/en/developers/qwen-serve-protocol/) 当成本机 stdio ACP 能力。 |
| [Pi](https://github.com/earendil-works/pi/blob/main/packages/coding-agent/docs/sessions.md) | Pi 1.10.0 加 `pi-acp` 0.0.36。默认按项目存 JSONL，CLI 可从历史选择器续接、改名和删除。 | Pocket 访问的是适配器。切换 provider 需重新确认模型和推理档位。CLI 交互命令不代表适配器开放相同操作。 |
| [Kiro](https://kiro.dev/docs/cli/chat/session-management/) | 3.14.0，`kiro-cli acp`。CLI 数据库按目录保存，可按 UUID 恢复和删除。 | [ACP 入口](https://kiro.dev/docs/cli/acp/) 单独协商，旧版与新版保存的会话可能有差异。账号切换后重新探测。 |
| [Perch](https://www.perchai.app/docs/using-perch/cli) | 2.4.155，`perch acp`。Pocket 的档位切换会用原 ID 执行 `session/load`，抑制重复历史。 | `cli-settings.json` 保存 CLI 档位，不能据此定位或删除转录。未核实可依赖的统一删除入口。 |
| [Devin](https://docs.devin.ai/cli/reference/commands) | 3000.18.2，`devin acp`。CLI 区分本地目录和云会话，`--resume` 可选择 ID。 | 不将 cloud URL、云 API 会话 ID 自动转成 ACP ID。存储和删除交给原 CLI 或网站。 |

### 自定义 ACP

[自定义列表](../../native/feature-agent/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/agent/AgentCustom.kt) 仅预填可执行文件和参数。即使两个条目指向相同程序，也要区分注册 ID。不同条目可能共享同一 CLI 账号、配置和历史。移除注册仅影响后续启动。

- [Kimi](https://www.kimi.com/code/docs/en/kimi-code-cli/reference/kimi-acp.html) 文档明确给出 list 和 load 能力。[GitHub Copilot](https://docs.github.com/en/copilot/reference/copilot-cli-reference/acp-server) 另有[本地会话数据说明](https://docs.github.com/en/copilot/how-tos/copilot-cli/use-copilot-cli/chronicle)，本地状态与云端记录分开管理。
- [CodeBuddy](https://www.codebuddy.ai/docs/cli/common-workflows)、[Qoder](https://docs.qoder.com/cli/commands)、[Cursor](https://cursor.com/changelog/cli-jan-16-2026)、[Mistral Vibe](https://docs.mistral.ai/vibe/code/cli/work-with-cli) 有各自的续接方式。WorkBuddy 的 `buddy` 与 `codebuddy` 两个命令要分别探测。
- [TRAE](https://www.trae.ai/changelog)、[MiniMax Code](https://github.com/MiniMax-AI/minimax-code)、[Cline](https://docs.cline.bot/core-workflows/task-management)、[Kilo Code](https://kilo.ai/docs/code-with-ai/platforms/cli-reference)、[Goose](https://block.github.io/goose/) 不按品牌硬编码历史能力。未验证各版本使用统一存储或可逆删除语义。
- Host 筛掉了内置 `gemini`。用户自行登记的 [Gemini CLI](https://geminicli.com/docs/cli/session-management/) 与 AGY 分开。Gemini 网页 MCP 不能当作 ACP 会话提供方。

## 运行时能力与列表状态

以 [ACP 初始化](https://agentclientprotocol.com/protocol/v1/initialization)、[会话建立](https://agentclientprotocol.com/protocol/v1/session-setup) 及 [删除约定](https://agentclientprotocol.com/protocol/v1/session-delete) 为准。探测到可执行文件只说明可以尝试。Pocket 当前按以下条件执行。

- 列表需要 `sessionCapabilities.list`，按游标翻页，以 ID 去重。缺能力返回 `unsupported`。异常游标、超时、登录失败和暂不可用都不能写成成功的空列表。
- 只有 `loadSession` 时直接 `session/load`。两种恢复能力都有时先用短连接 load 回放，再由活连接 `session/resume`。仅支持 resume 时不保证有历史回放。都没有时拒绝恢复。
- 未来删除需要独立协商 `sessionCapabilities.delete`，并在 Host 端校验原主机、当前账号、ID、活跃状态和用户确认。不能由支持 list 或 load 推导。归档与硬删除分开设计。
- [客户端摘要缓存](../../native/feature-chat/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/chat/AgentSessionSnapshotStore.kt) 的原始磁盘键按 host 和 backend 分桶，目录在桶内区分。账号或授权范围改变时应使旧桶和在途写入失效。显示“上次读取”与“正在更新”，区分凭据失效、目录不可访问、版本不支持和网络失败。切换后继续发送前显示本条会话实际使用的渠道和模型。

## 复现和修复证据

[双端回归](../../runtime/tests/agent-host-catalog-cache.test.mjs) 接入 [Pocket CI](../../.github/workflows/pocket.yml)。用临时目录、内存凭据和模拟子进程验证以下路径，未使用线上账号。

| 提交 | 触发条件与验证 |
| --- | --- |
| `7be565aae0` | Qwen 切换后首次读曾出现“新环境 + 旧模型参数”。OAuth 登录改变磁盘账号时环境还可能相同。现在更换目录适配器，复用新探测，保持明确保留的旧实例。AGY 单独切换 API key 仍走动态环境，缺令牌时拒绝启动。 |
| `e152dc5f1f` | 让 CLI 在 `session/prompt` 期间拒绝同连接的 list，旧实现返回 `failed`，无响应则有 10 秒查询超时。忙时优先同凭据同目录快照，缺失时按范围合并、按后端串行独立读取，临时连接只请求 initialize/list，结束即关。回合结束后首次请求等待新列表。第三方进程自身的启动副作用仍由 CLI 决定。 |
| `99e78a5f24` | 暂停第一次 resume，同时提交要求重启的切换和下一次 resume。原实现报告关闭 0 个实例并复用旧连接。现在切换与 open 串行，关闭先前实例，再按原 ID 续接。切换可能等待尚未完成的 open。 |

上述证据说明了目录异常和旧实例复用。没有 Android 进程崩溃日志，不能以此断定整机闪退的原因。手机只做轻量检查，重型验证交给 CI。
