# 在 Pocket 添加带免费模型的 ACP 命令行工具

| 自定义 Agent 入口 | 保存的启动命令 | 使用免费模型的条件 |
| --- | --- | --- |
| Autohand Code | `autohand --acp` | 注册 Autohand 免费账号并选择 Fantail，受时段和月度额度限制 |
| JetBrains Junie | `junie --acp=true` | 使用符合条件的 JetBrains 账号登录并选择 Junie Lite，有容量限制 |
| GitHub Copilot | `copilot --acp --stdio` | 符合条件的 Copilot Free 个人账号，使用 Auto |
| Freebuff | 暂无可用的官方 ACP 启动命令 | 可在主机终端独立使用，当前版本不能作为 Pocket ACP 预设 |

## 安装位置和安全提示

优先在已配对的电脑或 SSH 主机上安装。用运行 Agent 的同一系统账号在终端检查命令和登录状态，确认宿主进程的 PATH 能找到可执行文件。Windows 上若只有 npm 的 `.cmd` 包装器且启动失败，可使用官方原生发行件，把实际的 `.exe` 完整路径填到命令开头，有空格的路径需加双引号。保留表中的 ACP 参数。

Pocket 的「自定义 Agent」可直接点相应名称旁的「添加」，也可以进入「添加 Agent」后点预设。先在运行 Agent 的主机配置好模型，再核对 Pocket 预览的命令和参数。安装、登录命令与令牌都不要放进 Agent 命令栏。添加仅保存启动方式。登录、切号和免费模型选择在该 CLI 内完成。更换账号后先结束旧进程，再开新会话。已有条目可点开查看设置说明。

只在可信工作区使用。确认模型、账号和费用后再发消息，谨慎审核文件修改、终端命令与工具权限。不要为完成接入而启用自动批准。两款新预设都支持外部电脑，在 Android 上用 Pocket 连接电脑即可。下列官方发行件提供桌面系统和 Linux 架构版本，未验证 Android 本机或 Termux。不能据 Linux ARM64 支持推断可直接在 Android 运行。

## Autohand Code

1. 从[官方安装页](https://autohand.ai/download/)选择本机平台。使用 [Node.js 22 及以上的 npm 安装方式](https://docs.autohand.ai/guides/getting-started)时，命令为 `npm install -g autohand-cli`。先执行 `autohand --version`。
2. 运行 `autohand --setup`，登录并选择 Fantail。已有配置可用 `autohand --login`。[免费方案说明](https://docs.autohand.ai/getting-started/first-session)列出每 5 小时 15 credits、每月最多 100 credits。额度按服务方规则消耗，请以[当期套餐](https://docs.autohand.ai/getting-started/plans-and-pricing)及账户界面为准。选用其他模型或自带密钥可能另行计费。
3. 在 Pocket 选择「Autohand Code」，确认命令 `autohand --acp`。[官方 ACP 指南](https://github.com/autohandai/code-cli/blob/v0.9.16/docs/guides/ACP.md)和[服务端实现](https://github.com/autohandai/code-cli/blob/v0.9.16/src/modes/acp/adapter.ts)提供标准输入输出模式。现有 `autohand --mode acp` 条目也可继续使用，无需重复添加。

## JetBrains Junie

1. 按 [JetBrains 安装与登录指南](https://junie.jetbrains.com/docs/junie-cli.html)选择操作系统，核对官方来源和安装脚本内容。在可信目录运行 `junie`，选择 JetBrains 账号登录。
2. 输入 `/model` 确认所用模型为 Junie Lite。[免费模型说明](https://junie.jetbrains.com/docs/junie-lite.html)未公布固定配额，达到容量上限后请求可能暂停。Junie API Key、旧 AI Enterprise 配置、Central CLI 与 AI Seats 不具备同样的免费资格。使用其他模型或自带密钥前要核对计费方式。
3. 在 Pocket 选择「JetBrains Junie」。新条目使用 [ACP 注册表](https://cdn.agentclientprotocol.com/registry/v1/latest/registry.json)中的 `junie --acp=true`，[官方文档](https://junie.jetbrains.com/docs/junie-cli-acp.html)中的 `junie --acp true` 也经过握手验证。上游[公开仓库](https://github.com/JetBrains/junie-acp-release)发布按系统和架构区分的二进制包。

## Freebuff 目前没有可用的官方 ACP 入口

已核对 [Freebuff 的 CLI 参数源码](https://github.com/CodebuffAI/freebuff/blob/45e047d7be67672d4fe4cb0e009f0a545f1da6c6/cli/src/cli-args.ts)、[功能请求 #319](https://github.com/CodebuffAI/freebuff/issues/319) 和三个 ACP 提议 [#1611](https://github.com/CodebuffAI/freebuff/pull/1611)、[#1672](https://github.com/CodebuffAI/freebuff/pull/1672)、[#1789](https://github.com/CodebuffAI/freebuff/pull/1789)。三个提议均已关闭，均未合并。

对 [npm 官方包 0.2.39](https://www.npmjs.com/package/freebuff/v/0.2.39) 校验 SHA-512，再按其中启动器的发行地址和 `binaryChecksums` 校验 Windows x64 原生归档。发行件 `--version` 返回 0.2.39，`--help` 没有 ACP 参数，`freebuff --acp` 返回 `unknown option '--acp'`，退出码 1。未添加该预设。不要把 TUI、MCP、第三方代理或设备凭据当作官方 ACP 接口。以后若上游正式发布，可先用空目录和无凭据环境测试 ACP 初始化。

## 新预设的验证范围

- 在 Windows x64 上校验 [Autohand v0.9.16](https://github.com/autohandai/code-cli/releases/tag/v0.9.16) 的 `autohand-windows-x64.exe` 和 [Junie 4327.12](https://github.com/JetBrains/junie-acp-release/releases/tag/4327.12) 的 Windows amd64 ZIP，SHA-256 与各自官方发布元数据一致。Autohand 该文件无 Authenticode 签名。Junie 可执行文件的 JetBrains s.r.o. 签名有效。
- 用临时空工作区、隔离的用户目录、无账号的环境启动上面两种程序及其兼容写法。每次仅发送一条与 Pocket [宿主 ACP 后端](../../runtime/agent-host/lib/vendor/agent-backends/agent-backends.mjs)相同能力的 JSON-RPC `initialize`，协议版本为 1，文件读写和终端能力均为 false。四次分别收到版本 1 的响应，关闭标准输入后退出码均为 0。
- Autohand 返回 `autohand-cli`、`0.9.16` 和 `autohand-setup`。Junie 返回 `@jetbrains/junie`、`26.12.2 (4327.12)` 和 `jetbrains-account`。没有授权、创建会话或发送提示词。真实模型答复、额度消耗、工具审批和恢复仍需相应账号验收。
- [自定义页](../../native/feature-agent/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/agent/AgentCustomPage.kt)通过现有 `custom-agent-add` 向[宿主](../../runtime/agent-host/lib/agents/hub.js)登记预设。命令、别名、参数预览与切换主机后的确认行为由现有 `AgentCustomTest` 和 `AgentCustomPageTest` 做回归。

## 在 Pocket 试用 GitHub Copilot CLI

### 免费方案和适用主机

[GitHub 的套餐说明](https://docs.github.com/en/copilot/get-started/plans)将 Copilot CLI 列为所有套餐可用。没有通过组织或企业获得 Copilot 权限的个人开发者可以选择 Copilot Free。免费方案有 AI 额度上限，模型仅支持 Auto。请在 GitHub 账号中确认剩余额度与组织策略。

在真正运行 Agent 的主机上操作。手机连到电脑时，在电脑上使用与 Agent 宿主相同的系统账号，确认宿主的 PATH 能找到 `copilot`。本次验证平台为 Windows x64，未验证 Android 本机兼容性。

### 安装和添加

1. 按 [GitHub 安装指南](https://docs.github.com/en/copilot/how-tos/copilot-cli/set-up-copilot-cli/install-copilot-cli)选择一种安装方式。已有 Node.js 22 或更高版本可用 `npm install -g @github/copilot`，Windows 也可用 `winget install GitHub.Copilot`。
2. 在主机终端运行 `copilot login`，仅批准自己发起的 GitHub 授权请求。登录后运行 `copilot`，在交互界面输入 `/user` 核对身份。不要把令牌、设备码或登录命令填入 Pocket 的 Agent 命令栏。
3. 在 Pocket 进入「自定义 Agent」，点「GitHub Copilot」旁的添加入口，或从「添加 Agent」的常用选项选择它。核对命令 `copilot --acp --stdio`，确认主机已安装并登录后再添加。添加操作保存名称、命令和参数，不会安装 CLI、登录账号或替你批准工具请求。
4. 选择新添加的自定义 Agent，在可信工作区新建会话。按实际提示审核请求的操作和路径，拒绝无关或不明确的权限。保存成功只代表主机接受配置，登录、额度和会话能力仍取决于 CLI。

[官方 ACP 文档](https://docs.github.com/en/copilot/reference/copilot-cli-reference/acp-server)说明省略传输选项时默认使用标准输入输出。旧预设 `copilot --acp` 保留原有 ID 和参数，无需重复添加。点击新旧条目都能查看登录和切号提示。其他自定义命令仍按用户提供的可执行文件和参数保存。

### 切换账号

先结束正在使用旧账号的任务，在同一主机的 `copilot` 交互界面用 `/user list` 查看已登录账号，输入 `/user switch` 切换，再用 `/user` 核对并回到 Pocket 新建会话。旧进程可能仍使用原账号。若切换无效，检查宿主和终端环境是否一致。按 [GitHub 登录与账号切换说明](https://docs.github.com/en/copilot/how-tos/copilot-cli/set-up-copilot-cli/authenticate-copilot-cli)，`COPILOT_GITHUB_TOKEN`、`GH_TOKEN` 或 `GITHUB_TOKEN` 通常优先于交互登录。无需在 Pocket 中提交这些变量的值。

### 验证范围

- 既有预设见提交 `1812240f37` 和[原 ACP 清单](agent-cli-acp.md)。[自定义页](../../native/feature-agent/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/agent/AgentCustomPage.kt)沿用 `custom-agent-add`，[宿主](../../runtime/agent-host/lib/agents/hub.js)通过 `createAcpBackend` 注册条目。没有添加内置后端。
- 在 Windows x64 上核对 [GitHub 官方 npm 平台包 1.0.129](https://registry.npmjs.org/@github%2Fcopilot-win32-x64/1.0.129) 的 SHA-512 和可执行文件的 GitHub, Inc. Authenticode 签名。在空工作目录用隔离的用户目录、CLI 配置、缓存和白名单环境运行 `copilot --acp --stdio`。按 GitHub 的离线说明设置 `COPILOT_OFFLINE=true`，避免 GitHub 认证。离线模式要求 provider 配置，使用本机无服务的占位地址 `http://127.0.0.1:1/v1`，无令牌。
- 只发送一次与宿主一致的 JSON-RPC `initialize`，协议版本为 1，文件读写与终端能力均为 false。返回 `protocolVersion=1`、`agentInfo.name=Copilot`、`agentInfo.version=1.0.129`、`authMethods=[copilot-login]`，关闭标准输入后退出码为 0。没有授权、打开会话或发消息。真实账号、免费额度消费、模型回复、工具审批与会话恢复仍待登录后验收。
- `AgentCustomTest` 核对唯一预设和精确参数。`AgentCustomPageTest` 使用模拟宿主覆盖取消、确认、切换主机和旧条目。测试接入既有单元与 Android UI 测试任务，待 CI 验证。
