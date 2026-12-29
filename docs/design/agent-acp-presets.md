# 在 Pocket 试用 GitHub Copilot CLI

## 免费方案和适用主机

[GitHub 的套餐说明](https://docs.github.com/en/copilot/get-started/plans)将 Copilot CLI 列为所有套餐可用。没有通过组织或企业获得 Copilot 权限的个人开发者可以选择 Copilot Free。免费方案有 AI 额度上限，模型仅支持 Auto。请在 GitHub 账号中确认剩余额度与组织策略。

在真正运行 Agent 的主机上操作。手机连到电脑时，在电脑上使用与 Agent 宿主相同的系统账号，确认宿主的 PATH 能找到 `copilot`。本次验证平台为 Windows x64，未验证 Android 本机兼容性。

## 安装和添加

1. 按 [GitHub 安装指南](https://docs.github.com/en/copilot/how-tos/copilot-cli/set-up-copilot-cli/install-copilot-cli)选择一种安装方式。已有 Node.js 22 或更高版本可用 `npm install -g @github/copilot`，Windows 也可用 `winget install GitHub.Copilot`。
2. 在主机终端运行 `copilot login`，仅批准自己发起的 GitHub 授权请求。登录后运行 `copilot`，在交互界面输入 `/user` 核对身份。不要把令牌、设备码或登录命令填入 Pocket 的 Agent 命令栏。
3. 在 Pocket 进入「自定义 Agent」，点「GitHub Copilot」旁的添加入口，或从「添加 Agent」的常用选项选择它。核对命令 `copilot --acp --stdio`，确认主机已安装并登录后再添加。添加操作保存名称、命令和参数，不会安装 CLI、登录账号或替你批准工具请求。
4. 选择新添加的自定义 Agent，在可信工作区新建会话。按实际提示审核请求的操作和路径，拒绝无关或不明确的权限。保存成功只代表主机接受配置，登录、额度和会话能力仍取决于 CLI。

[官方 ACP 文档](https://docs.github.com/en/copilot/reference/copilot-cli-reference/acp-server)说明省略传输选项时默认使用标准输入输出。旧预设 `copilot --acp` 保留原有 ID 和参数，无需重复添加。点击新旧条目都能查看登录和切号提示。其他自定义命令仍按用户提供的可执行文件和参数保存。

## 切换账号

先结束正在使用旧账号的任务，在同一主机的 `copilot` 交互界面用 `/user list` 查看已登录账号，输入 `/user switch` 切换，再用 `/user` 核对并回到 Pocket 新建会话。旧进程可能仍使用原账号。若切换无效，检查宿主和终端环境是否一致。按 [GitHub 登录与账号切换说明](https://docs.github.com/en/copilot/how-tos/copilot-cli/set-up-copilot-cli/authenticate-copilot-cli)，`COPILOT_GITHUB_TOKEN`、`GH_TOKEN` 或 `GITHUB_TOKEN` 通常优先于交互登录。无需在 Pocket 中提交这些变量的值。

## 验证范围

- 既有预设见提交 `1812240f37` 和[原 ACP 清单](agent-cli-acp.md)。[自定义页](../../native/feature-agent/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/agent/AgentCustomPage.kt)沿用 `custom-agent-add`，[宿主](../../runtime/agent-host/lib/agents/hub.js)通过 `createAcpBackend` 注册条目。没有添加内置后端。
- 在 Windows x64 上核对 [GitHub 官方 npm 平台包 1.0.129](https://registry.npmjs.org/@github%2Fcopilot-win32-x64/1.0.129) 的 SHA-512 和可执行文件的 GitHub, Inc. Authenticode 签名。在空工作目录用隔离的用户目录、CLI 配置、缓存和白名单环境运行 `copilot --acp --stdio`。按 GitHub 的离线说明设置 `COPILOT_OFFLINE=true`，避免 GitHub 认证。离线模式要求 provider 配置，使用本机无服务的占位地址 `http://127.0.0.1:1/v1`，无令牌。
- 只发送一次与宿主一致的 JSON-RPC `initialize`，协议版本为 1，文件读写与终端能力均为 false。返回 `protocolVersion=1`、`agentInfo.name=Copilot`、`agentInfo.version=1.0.129`、`authMethods=[copilot-login]`，关闭标准输入后退出码为 0。没有授权、打开会话或发消息。真实账号、免费额度消费、模型回复、工具审批与会话恢复仍待登录后验收。
- `AgentCustomTest` 核对唯一预设和精确参数。`AgentCustomPageTest` 使用模拟宿主覆盖取消、确认、切换主机和旧条目。测试接入既有单元与 Android UI 测试任务，待 CI 验证。
