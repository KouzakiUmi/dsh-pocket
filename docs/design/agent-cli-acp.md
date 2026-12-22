# 外部 CLI 的 ACP 接入

在目标主机先安装 CLI 并完成登录。进入「自定义 Agent → 添加 Agent」，选择预设可预填名称和命令。确认添加后，宿主才会保存并探测。命令按可执行文件和参数传给子进程，使用标准输入输出通信。手机连接电脑时，CLI、登录信息和工作目录都在电脑上。

| 预设 | 启动命令 | 核查依据 |
| --- | --- | --- |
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

[ACP 官方目录](https://cdn.agentclientprotocol.com/registry/v1/latest/registry.json)还列出 Junie、Auggie、Qoder、Factory Droid 等。部分启动方式依赖指定的运行环境、额外的环境变量或特定发行包，先在目标主机确认版本和命令。

私有 CLI 沿用自身账号、权限和模型配置。这里没有新增专用渠道、模型别名、密钥转发或自动安装。会话是否提供模型、档位、恢复、审批和蜂群工具，取决于实际 ACP 握手及 CLI 版本。Linux ARM64 发行包不能保证在 Android 本机运行。当前已核对文档和预设填充、提交参数，尚未执行各厂商账号的端到端验收。

## 联调检查

1. 在临时空目录新建会话，核实无凭据时报错可见，完成登录后可重试。
2. 核对会话返回的模型、权限模式和命令。拒绝一次文件写入并验证未写入，取消生成后确认可继续。
3. 测试断开后恢复历史、重新连接及关闭后的进程回收。只在 CLI 明确支持 MCP 服务后验证房间委派。
