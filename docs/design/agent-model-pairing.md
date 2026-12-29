# Agent 双模型配置与验证

## 适用范围

本次核对以 `66ea16e30d` 引入的 AGY 读写和 `9ae0aeee27` 的原生 Agent 为起点。Pocket 在这台主机的 Agent 设置中保存**新会话偏好**。已有会话及恢复的会话沿用自己的模型。AGY 的角色设置另存于该主机的 CLI 用户配置，会影响其他使用相同配置的客户端。

## Antigravity CLI

[Google 的模型说明](https://antigravity.google/docs/models/)说明，Orchestrator 将规划、执行及各自的推理强度组合到一个模型选项中。独立的 `/effort` 不适用于该模式。部分团队和企业方案要使用 CLI 1.5.28 及以上版本才能自定义角色，旧版可能使用预设组合。管理员也可以限制模型。仅凭版本不能判定当前账号有权限。

[CLI 参考](https://antigravity.google/docs/cli/reference/)列出了 `agy models` 和 `/model`。[官方设置 schema](https://antigravity.google/schemas/v1/settings.json)允许 `orchestrator.planner` 和 `orchestrator.executor` 使用显示名或模型 ID。CLI 遇到空值或不可用模型时会选用该角色的默认值。

- 两个 Host 的 `agy-settings.js` 仅返回模型角色和 `useG1Credits`。保留含空格、括号的模型名，拒绝覆盖不兼容类型、无效 JSON 或符号链接。变更一个角色时不重写另一个角色的值或开关。
- 既有 Host `agy-models` 解析当前路由的目录。设置页按角色筛选模型族，且仅展开目录中的强度。目录缺少某个角色时不会把全部模型都列为候选。模型目录尚未提供角色资格字段，过滤依据来自官方模型列表，最终资格由 CLI 和账号决定。
- 写入后再次读取文件投影并比较目标字段。回读只能确认配置保存结果。若要核对实际运行的两个角色，可在相同主机的 `agy` 中打开 `/model` 查看。旧 Host 缺少设置操作时显示更新提示和 CLI 入口。

## Devin CLI

[Fusion 官方说明](https://docs.devin.ai/cli/fusion)要求 CLI 3000.10.20 及以上版本和适用付费方案。免费、试用、旧式及按积分计费方案不支持。独立终端的 `/fusion` 或 `/model fusion` 可选主模型、推理强度及辅助模型。

[Devin 的 ACP 用法](https://docs.devin.ai/cli/acp/zed)和[命令参考](https://docs.devin.ai/cli/reference/commands)区分了会话模型选择与独立 CLI 的交互界面。官方列出的 ACP 斜杠命令未保证支持 `/fusion`。可用 `devin models list --format json` 自行查看账号目录，但目录不能证明当前 ACP 会话会接受同一个模型 ID。

公开的 [npm 启动器](https://github.com/CognitionAI/devin-cli/blob/main/npm/bin/devin.js)调用平台二进制。[已公开的设置结构](https://docs.devin.ai/cli/models)支持 `agent.model`，没有提供可核验的 Fusion 角色写入协议。Pocket 不自行写入 Devin 的用户配置，不拼接模型 ID，不把交互命令发送为聊天输入。

## 新会话确认

1. Pocket 复用同一主机、同一后端从实际 ACP 会话获取的模型选项。名称或 ID 中的独立单词 Orchestrator 或 Fusion 只用于分类，发送时始终使用原始 ID。没有可识别的选项时提示如何在 CLI 配置。旧版 Devin 和已知未登录状态不提供新的 Fusion 选择。
2. [ACP 会话配置规范](https://agentclientprotocol.com/protocol/v1/session-config-options)允许 Agent 返回模型选项并更新选择。仓内 `terminal-acp.js` 启动 `devin acp`，内置 ACP 后端处理 `session/set_config_option` 和兼容的 `session/set_model`。Pocket 用新会话的实时列表重新确认偏好，遇到选项撤回、拒绝和回读不一致时提示，停止应用相关推理强度。
3. 设置页只复制 `/model` 或 `/fusion`。没有模型目录时不为探测功能创建付费会话。配置保存和会话模型确认都无法证明实际计费或服务端角色分工。

## 回归与限制

- `runtime/tests/agent-host-settings.test.mjs` 覆盖双端 CLI 配置标签、无关字段保护及无法安全解码的设置。仅操作临时文件。
- `AgentOperationsTest`、`AgentChatDefaultsStoreTest`、`AgentSettingsLogicTest`、`AgentControllerTest` 覆盖协议错误、目录筛选、旧 Host、旧 CLI、未登录、写入回读及模型撤回或拒绝。Compose 的 `AgentSettingsTest` 走真实详情页与模拟 Host。
- 本次没有读取或修改真实账号、CLI 设置，也未用付费账号执行 ACP 对话。真实账号是否发布可识别的 Fusion 选项和实际双模型运行效果仍需相应版本与权限才能验证。
