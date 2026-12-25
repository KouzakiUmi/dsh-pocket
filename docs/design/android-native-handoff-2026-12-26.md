# DSH Pocket Android 原生重构交接 · 2026-12-26

**先修 Kiro 取消下载回归，再核对未提交的渠道设置。** 用户要求先收尾交接，功能开发已暂停。正式应用仍由 Flutter 启动，独立原生壳可以单独验证。当前没有可据此发布的全量原生版本。

## 从哪里接手

| 位置 | 交接时的状态 |
| --- | --- |
| 本地 `/root/workspace/dsh-pocket` | `main` 的代码快照为 `ef0e5335`。相对 `c41218e7` 多 133 个提交，涉及 265 个文件。本交接文档在该快照后单独提交 |
| `origin/ci/pocket-ukffv-native` | `ef0e5335c295ec190801df8e44682c4f5774225a`，可从远端恢复已集成代码。未包含下文的未提交工作树 |
| `origin/main` | `c41218e7`，未推送本轮重构。版本仍为 `2.3.22+1`，本轮没有发布或安装 |
| 协作记录 | 房间 `room/ukffv`，集成负责人为蓝莓（Codex）。[底座记录](android-native-phase-0.md)和[阶段集成表](android-native-phase-1.md)列出各成员提交及等价落点。CI 和工作树状态以下文为准 |

完整蓝图位于主工作树的 `docs/design/android-full-native-plan.md`，尚未纳入 Git。换机时需另行保留，单独拉取 CI 分支拿不到该文件。不要清理主树已有的 `.qwen/`、未跟踪文档、`reference/flutter`、`reference/flutter-2.2.1`、`pocket-flutter-reference` 工作树或历史分支 `ci/pocket-native-verify`。

## 第一优先级 · 恢复完整 CI

| 代码与运行 | 已核实的结果 |
| --- | --- |
| `ef0e5335` · [51850670785](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51850670785) | **失败**。[verify](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51850670785/job/160302621092) 的 Node 测试共 519 个，517 通过，2 个 Kiro 用例失败。Android 集成、旧界面、Compose 三个作业均通过，Android 11 Compose 作业完成 107 个用例 |
| `5ecd97aa` · [51849737273](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51849737273) | AGY 在取消下载时清理目录报 `ENOTEMPTY`。随后被新推送取消。`f6255d7e` 让写入流关闭后再清理，两条 AGY 回归在最新运行均通过 |
| `e78fa3ba` · [51846779850](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51846779850) | 最近一次四个验证作业全部通过的基线，含 104 个 Compose 设备用例。此后新增的代码须单独验证 |

最新运行在 `Test the local bridge and Agent installer` 停止。本地化生成检查、独立 Kotlin JVM 测试与构建、发布说明与会话逻辑、Flutter 界面回归均被跳过。Android 集成作业只执行指定的应用测试，不能替代这些步骤。构建发布包、签名、发布和更新附件作业均跳过。

### Kiro 复现线索与通过条件

1. 查看 [agent-host-install.test.mjs](../../runtime/tests/agent-host-install.test.mjs#L222) 同一测试的 agent host 和 bridge 两个变体。新增用例用 `data:application/zip;base64` 模拟下载，在收到 `Downloading` 进度时执行 `abort()`。两个变体的失败日志均指向 Node 内置 Undici 的 `abortFetch`，报 `Cannot read properties of undefined (reading 'error')`。尚未证实实际 HTTP 下载有同样问题。
2. 建议先把取消场景拆成独立用例，用现有 AGY 测试的本机 HTTP 服务提供部分 ZIP 响应，等下载开始再取消。保留对取消异常、临时目录为空、未安装二进制的断言，并让校验和、体积、版本及拒绝覆盖测试独立执行。若 HTTP 也失败，再检查 [host 安装器](../../runtime/agent-host/lib/agents/agent-install.js) 和 [bridge 安装器](../../runtime/bridge/dsh-go-bridge/lib/agents/agent-install.js) 中的 `saveDownload` 与 `installKiro`。
3. 在同一修复提交上确认四个验证作业全部通过。检查 [工作流](../../.github/workflows/pocket.yml) 和 [测试报告检查脚本](../../tooling/check_native_results.py) 要求的 54 个 JVM 测试类、27 个设备测试类都产生成功用例。新增主聊天资格回归还要列入 `session_tests`。

## 现场保留 · 不要按分支祖先关系直接删除

| 来源 | 现场和责任 |
| --- | --- |
| `t89s8a`，柠檬（DSH），`ukffv/3a-dsh`，基线 `b86023aa` | `/root/workspace/ukffv-3a-dsh` 留有 **6 个 intent-to-add 文件、1476 行**。成员已停工，蓝莓负责后续比对。基础实现已在 `92b762db`，以下增量尚未集成 |
| `tqc4jb`，原分配给石榴（Devin），`ukffv/3a-files`，基线 `939f2f93` | `/root/workspace/ukffv-3a-files` 复查时干净，无独有提交。蓝莓已在 `12a75a2f` 接入只读目录和带版本校验的文本窗口。该树在此前清理后再次出现，先核实成员是否仍在使用 |

渠道未提交文件均在 `native/feature-settings/src` 的 `settings` 包。主代码为 `ChannelSettings.kt`、`ChannelSettingsApi.kt`、`ChannelSettingsForm.kt`、`ChannelSettingsState.kt`，测试为 `ChannelSettingsApiTest.kt` 和 `ChannelSettingsTest.kt`。当前稳定补丁 ID 为 `daf9871f8040c58e0e9088ada0e9db8be6444e23`。仅备份分支指针会遗漏全部六个文件。

接手时先比对 [ModelRoutes.kt](../../native/feature-settings/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/settings/ModelRoutes.kt) 和 [Dart 渠道契约](../../packages/dsh_client/lib/src/agent_backends_channels_api.dart)。主线已有列表、编辑、分配及写后回读。候选增量包括模型拉取、渠道删除、网关状态、备注、传输方式和认证头。两套代码有同名页面和测试，不能整批覆盖。保留主线地址校验、地址改变须重新输入密钥及写后回读规则。逐项移植并接入回归后，记录落点，再确认工作树没有独有内容。

## 入口与行为边界

- **正式应用** 由 [MainActivity](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/MainActivity.kt) 启动。[ChatController](../../app/lib/state/chat_state.dart) 按[连接资格](../../app/lib/state/connection_state.dart)选择唯一读取者。合格 Android 本机、SSH 和有 DSH 的配对电脑主聊天走原生读取。中继、子代理、仅有 Agent 的电脑和其他平台仍走 Dart。正式发送、审批、宿主请求归 Dart。原生故障须提示并允许重试，禁止静默切换或双订阅。
- **独立壳** 从 [NativeMainActivity](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeMainActivity.kt) 进入聊天列表，经首次声明后使用本机端口和启动令牌登录。只连 `127.0.0.1`，Cookie 仅驻内存。会话、Agent、蜂巢、搜索、设置、终端和文件入口见 [NativeConversations](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeConversations.kt)。[PocketNativeActivity](../../app/android/app/src/debug/kotlin/io/github/kouzakiumi/dsh_pocket/PocketNativeActivity.kt) 是私有调试入口，复用现有引擎控制器，没有独立壳聊天写权限。
- **会话和审批** 复用 [SessionOwner](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt) 和 [SessionRpc](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/core/protocol/SessionRpc.kt)。认证暂停会撤销写权限并阻断迟到事件。答案与原提问对象绑定。明确拒绝才恢复手动卡片，结果不明不自动重发。分叉和队列写有并发去重。旧连接失效优先于迟到的 HTTP 结果。
- **已核对的成员提交** 包括 `c2845d33` 的宿主答复、`c0bb8118` 的 15 个目录端点、`b1c38e0e` 的本地登录、`d1cf6c30` 的工作区重订阅、`069d54d9` 的时间线修订，均已进入主线。Agent 的 `turn` 在 `8b9cdfcd` 已从 `instanceId` 与 `activeTurn.turnToken` 读取，缺字段时才为空。
- **长消息** 由 `e9218baf` 增加分块纯文本阅读。[设备用例](../../native/feature-chat/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/chat/ChatTimelineTest.kt) 覆盖 2001 条消息跳转和超过 1 MiB 的末尾内容。真机快滑、首字延迟、帧率和 PSS 峰值仍未验收。

## 通过 CI 后的接续顺序

1. 复核 [ChatHostModel](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/ChatHostModel.kt) 中同 URL、同会话 ID 切主机，断线更换 clientId 后重送 eventId，前后台与 quiet 切换，取消、分叉和子代理隔离。当前取消在客户端检查会话及帧，协议仅发送 `sessionId`，未证明能绑定服务端某次执行。新建会话已传 `workspaceId`，仅在 `workspace/not-found` 时按 Dart 规则改用默认目录的逻辑尚缺。
2. 核对自动审批的通知抑制、后台订阅保活、远端身份变化时撤销授权，以及定时提问的等待和续答。不得把自动允许直接等同于提升新会话权限。
3. 对齐主机恢复、跨主机蜂巢和成员权限、剩余设置及文件预览。再接入正式启动、分享、深链、通知、更新、权限和进程恢复。原生 SSH、配对、中继和 Flutter 运行时移除仍未交付。
4. 正式切换前验证长会话、中文输入法、系统粘贴、无障碍、锁屏重连和 2.3.x 覆盖升级数据保留。最终检查 Android 发布包不含 Flutter 运行时与旧 UI，并验证其他平台。涉及安装或发布须另获授权。

## 接手检查命令

先读 [AGENTS.md](../../AGENTS.md)。手机只做轻量检查，重型验证交给 CI。以下命令在主工作树执行，仅刷新远端跟踪引用并读取状态。

```bash
git branch -a -vv
git worktree list
GIT_TERMINAL_PROMPT=0 git fetch --no-tags origin 'refs/heads/*:refs/remotes/origin/*'
git status -sb
git log --all --oneline -15 -- '*ChannelSettings*.kt' '*ModelRoutes*.kt' '*agent-host-install.test.mjs'
git -C ../ukffv-3a-dsh status -sb
git -C ../ukffv-3a-dsh diff --stat
git -C ../ukffv-3a-dsh diff --binary | git patch-id --stable
git -C ../ukffv-3a-files status -sb
gh run list --branch ci/pocket-ukffv-native --limit 3 --json databaseId,headSha,status,conclusion
gh run view --job 160302621092 --log-failed
```

仅获准推送专用验证分支 `ci/pocket-ukffv-native`。同一分支的新推送会取消进行中的旧验证。不要手动触发发布工作流，不要推送远端 `main`、发布或安装。后续迁移收尾须合入本地 `main`，核对源提交、实际入口、测试和[发布说明](../../RELEASE_NOTES.md)，再清理已交付且无独有改动的临时工作树。
