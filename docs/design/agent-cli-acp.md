# 外部 CLI 的 ACP 接入

## 内置引擎（2.3.15 之后，未发布）

新宿主直接提供 Kiro CLI（`acp:kiro`）、Perch（`acp:perch`）和 Devin（`acp:devin`），并在登录页通过宿主托管的自动化登录流程完成鉴权（参考 Codex 设备码与 AGY/Claude 授权链接流程），不再要求用户手动打开终端敲命令。安装状态不代表登录状态。模型、思考档位、权限和历史恢复以实际会话返回的能力为准，不能套用 Codex 或 Antigravity 的渠道或默认模型。

- **Kiro CLI（`acp:kiro`）**：支持 AWS Builder ID / IAM Identity Center 设备码登录（`kiro-cli login --use-device-flow`，校验 `*.awsapps.com/start` 与 `device.sso.*.amazonaws.com`）；Linux 宿主同时提供 Kiro 浏览器登录入口（`kiro-cli login --license free`，通过私有临时 `BROWSER`/`xdg-open` shim 捕获 `app.kiro.dev/signin`，支持本机回环自动完成或粘贴 `localhost` 回调地址转发）。切换账号会先退出原账号，重新打开登录页会恢复进行中的登录任务。
- **Perch（`acp:perch`）**：支持 Google 与 GitHub 登录（`perch login <provider>`，以 `SSH_CONNECTION=1` 启动并提取 `app.perchai.app/api/perch-terminal/cli-auth/start`），支持本机回环自动完成或粘贴回调地址/授权码转发至本机回环端口。
- **Devin（`acp:devin`）**：在具备 `python3` 的 POSIX 宿主上，通过 PTY 辅助脚本驱动 `devin auth login --force-manual-token-flow`，响应终端能力查询、剥离 OSC-8 超链接后提取 `app.devin.ai/auth/cli/continue`，并将用户在浏览器获得的授权码以纯文本写回 PTY。
- **回退边界**：仅当连接旧宿主（返回 `login: false` / `unsupported`）或非 POSIX / 缺少 `python3` 的 Devin 宿主（返回 `requiresTerminal: true`）时，才保留手动终端登录回退。

原有自定义条目不会自动改名、移除或合并。旧对话仍从原条目进入；内置引擎有独立设置。连接旧宿主时可继续使用下方预设。两种入口启动同一套 CLI 时仍可能共享 CLI 自己的账号和历史。

### Perch 模型选择（未发布）

Perch CLI 2.4.154 的 `perch acp` 中，`session/new` 只返回 `sessionId` 和 `modes`，ACP 服务端也不提供 `session/set_model` 或 `session/set_config_option`。Perch 在每次 `session/new`、`session/load` 时读取 CLI 用 `/model` 保存的 `cli-settings.json`。目录为 `PERCH_CLI_SETTINGS_DIR`，未设置时为 Agent 进程 HOME（Windows 为 USERPROFILE）下的 `.perch`。

- 宿主为内置 `acp:perch` 补出四个档位：`standard`（Standard）、`standard_max`（Standard 1M）、`pro`（Pro）、`pro_max`（Pro 1M）。当前值取本进程打开时读到的设置：有 `manualModelOptionId` 时显示这个手动固定的模型，并把它作为额外选项；否则显示 `roostChoice`，缺失时为 `standard`。
- 切换只接受这四个档位；选中当前值不做任何事。宿主保留其他字段，写入 `version: 1` 和 `roostChoice`，并删除 `manualModelOptionId`。文件以原子替换方式写入，权限为 0600，新建目录为 0700。文件已存在但无法读取、不是 JSON 对象或 `version` 不是 1 时拒绝切换，原文件不动。
- 已运行的进程不会重读设置。宿主另起一个 Perch 进程，`initialize` 后对同一 `sessionId`、`cwd` 和 MCP 列表执行 `session/load`。`session/load` 会回放的历史不转发给界面。成功后换用新进程，关闭旧进程，重新应用当前权限模式，再发出 `model.changed`。会话运行中、有待审批或正在切换时拒绝；新进程启动或加载失败时保留旧进程，并在文件未被他人改动时写回原内容。切换期间发送的消息等切换结束再投递。
- 限制：设置是 Perch CLI 的全局设置，会影响之后新开的 Perch 会话和终端里的 `perch`；已在运行的其他 Perch 会话保持各自已加载的模型，直到它们切换或重开。思考档位（`/effort`）未接入。手动固定的具体模型只能在 Perch CLI 里设置。
- 回归在 `runtime/tests/pocket-builtin-acp.test.mjs`（宿主和桥两份镜像）：fake Perch 不返回 models，从设置读取档位，`session/load` 会回放历史，用例覆盖档位列表、读回、保留其他字段、0600 权限、重载后不重复历史、模式恢复、后续发送、忙时拒绝、损坏或版本不符拒绝、加载失败回滚、`PERCH_CLI_SETTINGS_DIR` 与手动固定模型。待 CI 验证；真实 Perch 账号下的模型生效和 `session/load` 回放行为待真机验收。

## 自定义 Agent

在目标主机先安装 CLI 并完成登录。进入「自定义 Agent → 添加 Agent」，选择预设可预填名称和命令。确认添加后，宿主才会保存并探测。命令按可执行文件和参数传给子进程，使用标准输入输出通信。手机连接电脑时，CLI、登录信息和工作目录都在电脑上。

| 预设 | 启动命令 | 核查依据 |
| --- | --- | --- |
| TRAE CLI | `traecli acp serve` | [TRAE 的 ACP 接入说明](https://docs.trae.cn/cli_agent-client-protocol?lang=zh)。先运行 `traecli login status`，可用性取决于所装版本与[账号套餐](https://docs.trae.cn/cli_about-trae-cli?lang=zh) |
| WorkBuddy Code CLI | `codebuddy --acp` | [腾讯独立命令行](https://www.codebuddy.cn/docs/cli/acp)，包名 `@tencent-ai/codebuddy-code`。一个进程处理一个项目目录，可在无桌面主机上优先尝试 |
| WorkBuddy Code IDE 5+ | `buddy --acp` | [腾讯桌面协作入口](https://www.workbuddy.ai/docs/zh/ide/User-guide/Collaboration)。需要 5.0 或更新版本，可能自动启动 IDE 并连接最近使用的窗口，请先核对工作目录 |
| Qoder CLI | `qodercli --acp` | [Qoder CLI](https://qoder.com/cli)，ACP 目录中的 qoder 使用 `@qoder-ai/qodercli` |
| MiniMax Code | `mcode acp` | [MiniMax 的 ACP 说明](https://www.npmjs.com/package/@minimax-ai/code-acp)。预设直接使用主机已安装的 `mcode` |
| Kiro CLI | `kiro-cli acp` | [Kiro 官方说明](https://kiro.dev/docs/cli/acp/)。V3 启动时可能自动升级旧版配置 |
| Devin | `devin acp` | [Devin 官方说明](https://docs.devin.ai/cli/acp/zed)。使用本地 CLI，需登录 Devin 账号 |
| Perch | `perch acp` | [perchai-cli 文档](https://www.npmjs.com/package/perchai-cli)。先执行 `perch login`，2.4.153 的包清单要求 Node.js 22 或更高 |
| Kimi | `kimi acp` | ACP 目录中的 kimi |
| GitHub Copilot | `copilot --acp` | ACP 目录中的 github-copilot-cli |
| Cursor | `cursor-agent acp` | ACP 目录中的 cursor |
| Cline | `cline --acp` | ACP 目录中的 cline |
| Kilo Code | `kilo acp` | ACP 目录中的 kilo |
| Mistral Vibe | `vibe-acp` | ACP 目录中的 mistral-vibe |
| Goose | `goose acp` | 原有预设 |

[ACP 官方目录](https://cdn.agentclientprotocol.com/registry/v1/latest/registry.json)还列出 Junie、Auggie、Grok Build、Factory Droid 等。部分启动方式依赖指定的运行环境、额外的环境变量或特定发行包，先在目标主机确认版本和命令。

腾讯的两个预设都属于编程产品 WorkBuddy Code。办公产品 WorkBuddy 的 `@workbuddy/cli` 1.0.4 提供 `wb` 和 `workbuddy` 两个命令，本次未查到该包支持 ACP 的官方说明。同名第三方 npm 包也提供 `workbuddy` 命令，添加前应核实来源。

私有 CLI 沿用自身账号、权限和模型配置。这里没有新增专用渠道、模型别名、密钥转发或自动安装。会话是否提供模型、档位、恢复、审批和工具，取决于实际 ACP 握手及 CLI 版本。Linux ARM64 发行包不能保证在 Android 本机运行。当前已核对文档和预设填充、提交参数，尚未执行各厂商账号的端到端验收。

## Gemini 网页与 MCP

**让现有 Agent 调用 Gemini 网页**　可在配对电脑上试用第三方 [@bool01master/gemini-web-mcp 1.0.0](https://www.npmjs.com/package/@bool01master/gemini-web-mcp/v/1.0.0)。它通过标准输入输出提供 MCP 工具，需要在同一台电脑的 Chrome 中加载配套扩展并登录 Gemini 网页。应配置在支持 MCP 的 Agent 自己的工具设置里。Pocket「添加 Agent」要求进程实现 ACP，会话和审批都依赖该协议。

- 本次在临时目录验证了 MCP 初始化、工具枚举和 `gemini_bridge_status`，未连接浏览器。另有 `gemini_page_status`、`gemini_run_prompt` 和 `gemini_capture_images` 三个工具。尚未验证在线回答、图片或多会话隔离。
- 先用独立的浏览器配置和非敏感问题试用。扩展能访问网页内容，工具可以上传本地图片、保存结果。不要对外开放本机桥接端口。若有多个标签页，先核对目标标签页，避免向错误的对话发送内容。
- 不带作者前缀的同名包 [gemini-web-mcp](https://www.npmjs.com/package/gemini-web-mcp) 调用 Gemini API，需要单独配置 API 密钥。

**让 Gemini 网页使用外部工具**　按 [Google 自定义应用说明](https://support.google.com/gemini/answer/17209137?hl=en)，在网页版「Settings → Connected Apps → Custom apps」填写可访问的 MCP 服务地址。添加后可用 `@` 选择工具。核对时 Google 限定美国、年满 18 岁、个人账号、英文界面且开启历史记录。这个入口让 Gemini 调用服务，未提供供外部客户端直接访问网页聊天的官方 MCP 地址。

本次仅核查可行性，没有在 Pocket 中启用第三方服务或恢复独立 Gemini CLI。

## 联调检查

1. 在临时空目录新建会话，核实无凭据时报错可见，完成登录后可重试。
2. 核对会话返回的模型、权限模式和命令。拒绝一次文件写入并验证未写入，取消生成后确认可继续。
3. 测试断开后恢复历史、重新连接及关闭后的进程回收。只在 CLI 明确支持 MCP 服务后验证房间委派。

## 2026-12-23 上游对照

核对了 DSH Go 2.3.0（提交 6887ed0e）和 DSH TUI 的 CLI 发现改动（提交 aa9eb25a）。上游 DSH Go 仓库已被删除，以下只保留提交号作历史对照，不代表仍与上游同步；当前按独立项目维护。

| 上游变更 | Pocket 当前处理 |
| --- | --- |
| 长会话的运行状态与停止按钮（DSH Go 8529e7e5） | 已适配。主回合状态在裁剪后保留，子任务结束不会让主回合丢失停止目标 |
| 跨主机投递确认与顺序（DSH Go 77e63ba8） | 现有网络续做保留原任务。上游跨主机回执协商涉及两端协议，尚未合入 |
| 同一后端多个席位和逐席位配置（DSH Go c33f6cf1） | 尚未合入。独立席位需要单独保存模型、档位、工作区和任务归属 |
| WebDSH 与 DSH Desktop（DSH Go 1476978d） | 两者有各自的原生会话和路由，尚未作为 Pocket 新入口接入 |
| 动态 ACP 目录与终端接管（DSH TUI b7f8878c） | 本次沿用用户确认的命令预设。未引入远程目录自动安装、后台批量探测或新的模型渠道 |
