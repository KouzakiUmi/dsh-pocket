# 2.3.27 发布后 H19 集成与验证记录 · 2026-12-28

接续 [2.3.27 发布后交接](h18-handoff.md)，从本地 `main`（`7706b5216`）出发，在独立集成工作树完成三项遗留问题的代码集成、补全、真机/模拟器复核与收尾。仅合入本地 `main`，**未推送、未发布、未覆盖安装正式包**。

## 范围与代码来源

以下 6 个 h18/h19 分支均已完整合入本次集成提交链（相对 `7706b5216` 共 30 个提交，含最终 `a34876592`；无遗留未合入改动）：

- `fix/h18-model`（`a4353724e`）：模型选择器布局与交互移植。
- `fix/h18-agent-channels`（`23194edda`）：Agent 列表渠道入口、摘要与后端详情。
- `wip/h18-integration`（`2194f3067`）：模型设置协议契约、团队开关及路由接线。
- `fix/h19-extras`（`52ab998ba`、`7bdd4e32b`、`ea9e4013a`）：`HostModelExtras` / `HostModelWindows` 实现、旧主机降级、写后读回与边界测试。
- `fix/h19-channels`（`c2faa295b`、`a543ed4c3`、`340d63b31`）：无 DSH 配对电脑公开设置链接、Windows 平台 `pi.cmd` 解析断言、直连渠道切换后保留重启提示。
- `fix/h19-picker`（`b01173927`、`cb1d527eb`、`6b4162dfd`）：窗口失焦暂停刷新率调度、模型控件绑定活动页面、防止首次 `ready` 重放失败的目录读取并锁定重试配置。

主要修复内容：

1. **模型选择器与首次加载**：
   - 修复协程异常包装导致 `SessionDirectory` 漏判中断流的问题，保留只重试一次读取且不重放写操作的限制（`b7e27cbec`）。
   - 新增共享 `ChatModelCatalog`，在同一登录下合并标题栏、新对话与已有会话的目录读取；切换主机或工作区替换时隔离旧模型并保留草稿文本（`b96dc314f`、`4f6724002`）。
   - 补齐 `PersonalModelFooter`、`HostModelExtras`、`HostModelWindows`，区分未配置 Bot 与已确认默认模型（`4c645ca53`、`19c382c30`）。
   - 渠道/配置更新后刷新开放中的模型弹层，同时保留进行中的保存并禁止对旧列表重试或写入（`a60ab7f55`、`6b4162dfd`）。
2. **Agent 渠道入口与深色模式/刷新点击修复**：
   - 恢复列表渠道入口、摘要、登录页及后端详情接线，统一使用宿主渠道目录并返回刷新（`6cd8db767`、`340d63b31`）。
   - 修复深色主题下 Agent 顶栏标题颜色缺失，以及设置图标码点错误导致的不可见问题，改为 `dsh_glyphs.dart` 中的 `gearSix`（`0xe03c`）；在 `AgentRoute` 中按 `detection` 刷新行实例并新增 `ownsRow` 校验，确保登录页返回后相同响应的后端行仍可点击且旧按钮回调失效（`a34876592`）。
3. **手势返回与刷新率**：
   - 在 `ShellRefreshRate` 中改为窗口失焦即撤销排队的 `apply` / `release` 窗口参数写入并停止绘制监听；恢复连续两次绘制间隔不超过 45 ms 才升频、空闲 700 ms 后释放的策略（`b01173927`）。

## Windows 自动化验证

### 5 个改动模块单元测试（最终复验）

使用本地离线 Gradle 9.3.1 与 `-PdraftFlutterJar=D:/DevTools/flutter/bin/cache/artifacts/engine/android-arm64/flutter.jar` 执行：

| 模块 | 总数 | 通过 | 跳过 | 失败/错误 |
| --- | ---: | ---: | ---: | ---: |
| `core-protocol` | 450 | 450 | 0 | 0 |
| `feature-agent` | 111 | 111 | 0 | 0 |
| `feature-chat` | 249 | 249 | 0 | 0 |
| `feature-settings` | 369 | 368 | 1 | 0 |
| `feature-shell` | 325 | 325 | 0 | 0 |
| **合计** | **1,504** | **1,503** | **1** | **0** |

`python -I tooling/check_native_results.py unit` 返回 `0`。已更新 `tooling/check_native_results.py`，纳入 `ChatModelCatalogTest`、`PickerDismissalTest`、`ShellMotionFramesTest`、`HostModelExtrasTest`、`HostModelWindowsTest`、`PersonalModelFooterTest`。

### 全仓原生单元测试补充记录（此前全量运行）

此前全量 `testDebugUnitTest`（日志 `.build/h19-all-fixture.log`）总计 1,854 项：1,851 项通过，2 项跳过，1 项环境相关失败（均未放宽或删除）：

- 跳过项 1：`feature-settings` 中 `VoiceEngineModelTest.cacheLinkCannotRedirectWritesOrDeletionOutsideGuest`（既有条件跳过）。
- 跳过项 2：`feature-ssh` 中 `ManagedDshTest` 的既有跳过项。
- 失败项：`native` 根项目 `CredentialImportsTest.refusesSymlinkedCredentialStore` 在 Windows 抛出 `FileSystemException: 客户端没有所需的特权`（缺少 `SeCreateSymbolicLinkPrivilege`，待 Linux CI 验证）。

其余模块结果：`core-design` 11、`core-noise` 4、`core-platform` 64、`core-qr` 2、`feature-computer` 20、`feature-hive` 66、`feature-phone` 14、`feature-relay` 39、`feature-ssh` 32（1 跳过）、`feature-terminal` 54、`smoke` 2。

### Node 运行时测试

执行 `node --test runtime/tests/agent-host-channels.test.mjs runtime/tests/agent-host-all-backends-channels.test.mjs runtime/tests/agent-host-channel-lifecycle.test.mjs runtime/tests/personal-model-window.test.mjs`：**53 项通过，0 失败，0 跳过**（日志 `.build/h19-node-closeout.log`）。

## Android 11 隔离模拟器（`DshParity26` / `emulator-5582`）

| 测试类 | 通过 | 日志 |
| --- | ---: | --- |
| `AgentScreenTest`、`AgentActivityScreenTest` | 34 | `.build/h19-ui-gear-green-agent.log` |
| `AgentSettingsTest`、`ChannelSettingsTest` | 25 | `.build/h19-ui-final-settings.log` |
| `ChatModelSheetTest`、`PersonalModelFooterTest` | 15 | `.build/h19-ui-final-chat.log` |
| `NativeChatDeviceTest`（5 项核心场景） | 5 | `.build/h19-ui-gear-green-smoke.log` |
| `BotDetailsPageTest` | 4 | `.build/h19-ui-final-shell.log` |
| **合计** | **83** | — |

模拟器已于收尾阶段通过 `adb emu kill` 关闭。

## 真机验证（Redmi K20 Pro）

- 设备：`31c184d7`（`raphael`，Android 17，Pixel 桌面，单档 `60.000004 Hz`，分辨率 `1080x2340`，手势导航）。
- 包隔离：仅临时安装 `io.github.kouzakiumi.dsh_pocket.smoke`，连接本机 Python 模拟主机（`127.0.0.1:27839`，经 `adb reverse` 转发）。
- 已验证项：
  - 首次登录时模拟主机中断首次 `models/catalog` 读取，客户端自动重试 1 次后恢复；选择模型与思考深度后首次发送仅创建 1 次会话、写入 1 次模型、发送 1 条消息；已有会话遇到模拟 503 时显示重试并可恢复。
  - 更新到含 `a34876592` 的 `smoke-debug.apk` 后，深色主题下 `Agent` 标题与 `Claude fixture` 设置齿轮（`0xe03c`）均清晰可见。
  - 点击「登录」进入登录页再返回列表（触发内容相同的 `list` 刷新）后，立即点击 `Claude fixture` 设置齿轮成功进入后端详情页。
  - 系统手势核对（`TouchInteractionService` 日志与焦点状态）：快速上滑回桌面（`HOME` 落定 `02:45:31.854` → `02:45:32.890`）、短拖取消手势（`LAST_TASK` 落定 `02:45:38.632` → `02:45:38.642`，应用保持焦点）、上滑停留进最近任务（`RECENTS` 落定 `02:45:49.137` → `02:45:49.510`）、两次返回应用及点击返回 Agent 列表均正常响应，`logcat` 无 `AndroidRuntime` 致命异常。
- 清理确认：已停止模拟主机并删除临时 flag 文件、移除 `adb reverse tcp:27839`、卸载 `io.github.kouzakiumi.dsh_pocket.smoke`（`pm list packages dsh_pocket` 为空）。

## 待跟进与未验证项

- **待 CI 验证**：完整 GitHub Actions CI（含 Linux 环境下 `CredentialImportsTest.refusesSymlinkedCredentialStore`、Flutter 桥接与会话测试及正式签名构建）。
- **高刷真机验收**：`Redmi K20 Pro` 仅支持单档 `60 Hz` 与 Pixel 桌面，小米 15 高刷环境下的底边上滑回桌面、停留进最近任务、取消手势及重新进入应用仍待真机确认。
- **原 3080 端口报错原文核实**：虽已在本地复现并修复协程包装的断线中断异常，但缺少当时手机上的完整异常原文，尚不能确认是否为唯一原因。
- **发布说明**：本次未发版，未修改 `RELEASE_NOTES.md`；下次发布前须按 `AGENTS.md` 更新 `RELEASE_NOTES.md`。
- **代码位置**：远端 `origin/main` 与已发布版本 `v2.3.27+12272324` 仍为 `cee997559`，本次成果仅合入本地 `main`。
