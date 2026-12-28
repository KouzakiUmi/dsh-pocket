# RC1 的工作区、任务、插件与远端兼容

## 来源与落点

核对 `upstream/feat/dsh-0.4.0-rc.1` 相对 `9a2c6fe1f1` 的三笔提交。运行时的 `ee031b352f` 交由运行时组核对。下表中的槽位和授权逻辑主要对照 `cf6b62f67c`，协议、界面行为、文案与回归对照 `4052c3ac0f`。Android 使用 Kotlin 原生页面，直接复用上游词表、槽位快照和协议形状。Flutter 的状态管理和页面不能直接承载原生会话与登录授权。

分支盘点、远端基线和非等价补丁见 [RC1 总表](dsh-040-rc1.md)。在 `main` 的 `96ab7ec6dc` 已逐项核实下列实现提交为祖先。发布、设备和集成测试状态以总表及 CI 为准。

| 用户操作 | 主线实现与兼容行为 | 回归位置 |
| --- | --- | --- |
| 中继访问新宿主 | `87b437ef3d`、`faa7b65586` 按上游远端清单增补 31 个入口。9 个幂等单次读取、5 个流、17 个禁止重放的调用分别处理。未知同级端点仍拒绝，响应过大也不重放写入。 | `RelayCarrierTest` |
| 打开当前会话文件、搜索、下载、读取归档 | `7ce34aeeef`、`10815ed69b` 将 `WorkspaceFileState` 接到 `WorkspaceFileClient` 与 `WorkspaceFileTarget`。与搜索共用 `sessionReleaseAtLeast`。确认支持 RC1 后按 `session/projections` 的真实主机和目录构建 `location`，不会把远端执行目录当成本机路径。分段读取固定同一目标。未知版本只在同端点明确报告参数形状变化时改用新参数。搜索只在确认缺少可选端点时使用旧入口。 | `WorkspaceFileClientTest`、`WorkspaceBrowserTest` |
| 在管理页或抽屉维护工作区目录 | `a4bd0367bf` 复用 `bb740a2d95` 的工作区操作菜单。将 `workspace/follow` 中的环境基线、替换、变更、移除同步给当前授权下的工作区。新目录使用绝对路径输入。保存时校验工作区与原始目录列表，用 `workspace/updateEnvironment` 一次提交，等待流确认规范化路径。校验失败后可用 `workspace/checkResources` 辅助定位。旧宿主、未知资源类型或过期编辑器不能覆盖目录。 | `WorkspaceFeedTest`、`WorkspaceActionsTest`、`WorkspaceManagerTest` |
| 从会话概览使用 Forge 工作树 | `77fce082db`、`7bb64d3735` 在 `ChatSidePanel` 的可控制会话中核对启用的 `@deepseek-ai/dsh-client-ui-worktree`，安全模式及只读会话不挂载。点开后才订阅 `worktreeUi/follow`，返回前台重新核对。支持按完整引用搜索分支、请求下一轮新建、停止准备、取消、重试、恢复或回到原项目。工作树已创建时保留的原始请求不能再取消。 | `PluginExtensionsTest`、`JobsLogicTest` |
| 创建定时任务或查看后台任务 | `0e98cb8aec` 在原生确认后提交 `schedule/create`。可选现有会话、新建一次或每次新建。仅原会话目标在明确缺少创建接口时允许向原授权队列投递，并显示已发送。不会对超时、拒绝或非法响应重放。区分暂停与已结束，执行中禁用冲突操作，遵守再次运行间隔。`05118eb89c` 从后台列表滤掉附着任务，显示描述，保留用于详情及停止确认的命令。 | `ScheduleSettingsLogicTest`、`JobsLogicTest` |
| 导入 MCP 配置 | `05118eb89c` 沿用 `a806919ad4` 的标识与摘要校验，同时解析 Codex、Claude Code、Kimi Code、ZCode、Antigravity，区分没有服务和已全部导入。六语词表来自上游 mcp、schedule_targets、workspace_environment、worktree。 | `McpSettingsLogicTest`、`core-platform:checkL10n` |
| 在模型菜单打开插件 | `bb097e49ed` 移植上游槽位快照和内置 Harness 许可版本，保留 Pocket 自有槽位。`04ffee5b7b` 从 `ChatExtensions` 到 `ModelPickerBody` 仅挂载当前会话、当前授权且处于 active 的入口，打开时重新核验，导航不会写入模型。岛资源由运行时组维护。 | `ChatModelSheetTest`、`PluginExtensionsTest`、`slot_catalog_test.dart`、`third_party_licenses_test.dart` |
| 修改或删除 Pi 端点 | `8fc962a2f2` 对照 `agent_api_keys_page.dart`、`model_channels_state.dart` 和 `agent_settings_state.dart`。原生 `AgentModeDefaults` 原先只处理权限模式，但 `HivePreferences.peerDefaults` 读取同记录中的模型和推理强度。`AgentKeyStore` 和 `ModelRoutes` 在宿主确认后才处理对应主机的 `acp:pi` 记录。保留其他渠道仍提供的同名模型、未受影响的权限模式和未知字段，失效的模型及不再适用的强度才会清除。 | `AgentControllerTest`、`ModelRoutesTest` |

## 验证与剩余范围

- 原生单测由工作流的 `testDebugUnitTest` 收集，设备用例沿用 `tooling/check_native_results.py` 已接入的 `WorkspaceManagerTest`、`WorkspaceBrowserTest` 和 `ChatModelSheetTest`。两项 Flutter 回归已在 `.github/workflows/pocket.yml`。执行过词表 JSON 合并与 `git diff --check`。集成组报告早期 Windows 文件客户端 10 项及中继复测通过，这不代表后续提交的整套验证通过。手机只做轻量检查，重型验证交给 CI。
- 设置目录缓存及图标沿用 `1bb2c0a1d3`、`b0703dd80b`、`ac087f7d03`。复查 `PluginHostTiles` 的目录按当前宿主、注册范围及修订读取，打开实际页面时强制重新校验，图标经 `PluginAvatar`。旧 SVG、认证资源的显示限制见 [图标审计](icon-audit.md)。推理翻译已有 `ReasoningTranslation` 原样传递宿主提供的 `llm` 或旧标识与会话 ID。
- 上游远端白名单包含尚无独立原生交互的端点。尚未移植从执行主机连接并创建占位工作区的完整选择器、工作区内手工重排与批量归档、归档后的工作树清理结果跟踪、常驻底栏工作树状态、定时任务新会话指定工作区和清理全部已结束、插件包单独读取 Markdown 详情。保留现有执行主机选择器、常规插件详情与旧宿主入口，不把白名单或文案当作这些功能的交付。
- Pi 清理只覆盖可确认的编辑和删除，不在登录或启动时全局扫描。缺少主机身份、目录不完整、凭据已切换或偏好记录不可读时不覆盖。没有操作用户真实账号、工作树或设备。仍需使用隔离宿主验证新旧版本的远程文件、Forge 生命周期、任务时区、MCP 导入与 Hive 下一次新建会话，其他结果待 CI 验证。
