# Android 完全原生迁移清单

正式版基线为 2.3.10（`9f14ac5e`）。原生读取按需启用，真机验收和默认启用仍待决定。详见[覆盖范围](native-session-coverage.md)及[同一应用验收步骤](native-session-in-app.md)。

**正式版已接入**　原生读取支持本机和合格的远程连接、后台静默与恢复、实时速度样本和助手显示信息。Kotlin 负责原生连接的上翻请求、连续性校验和相邻历史前插。主列表复用原生消息分组，阅读器使用窗口内的临时编号定位同文回复。原生读取下，分叉和伙伴屏幕回执查询复用当前注册，命令回执按页合并。重试与停止按已加载日志中的请求 ID 查询回显。

**2.3.10 之后的开发分支**　[合并原生草稿](native-session-coverage.md#原生草稿与持久行去重)时复用时间线已有的消息和工具索引。Kotlin 与 Dart 对空白回复的行键归属和最终答案标记使用相同规则。Dart 仍维护完整时间线和列表行键，Flutter 负责主列表渲染。

## 1. 生产入口与当前边界

- 正式入口仍是 Flutter：`app/lib/main.dart` 启动 `DshApp`；`app/lib/app.dart:314,362` 创建 `MaterialApp` 并进入 `RootGate`；`root_gate.dart:515` 进入 `ModeHome`，最终由 `HomeShell` 承载聊天、抽屉和设置。
- Android 宿主 `DshFlutterEngine.kt:40` 注册 Kotlin 插件后仍调用 `executeDefaultDartEntrypoint()`。因此“已有 Kotlin 插件/原生视图”不等于完全原生。
- `AGENTS.md` 规定 `main` 是 Android 原生重构后的发布主线，新页面优先复用 `native/` 与现有会话、审批、设置；`reference/flutter` 只作兼容参考，不发布。
- `NativeSessionPlugin` 提供可选的只读路径，包含 `history` 和 `sync`。本机与远程读取分别设置，正式版默认均关闭。远程读取仅支持符合条件的 Android SSH 和有 DSH 的已配对电脑。中继、子代理和仅提供 Agent 的电脑继续使用 Dart。
- `ChatController` 持有完整事件记录，负责发送、取消、分叉写入、审批、提问和宿主请求。原生查询不会发起写操作。

状态标记：**仍在 Dart/Flutter**＝完全原生的未完成项；**部分原生**＝Kotlin 能力已有但生产主权或 UI 仍在 Dart；**保留 Dart**＝明确不纳入 Android 原生化。

## 2. 按依赖排序的迁移工作包

| 顺序 | 工作包 | 当前状态与证据 | 剩余 Dart/Flutter 边界 | 验收举证 |
|---|---|---|---|---|
| 0 | 冻结契约与证据口径 | 部分原生。`native-session-in-app.md`、`native-session-coverage.md` 和 `.github/workflows/pocket.yml:87-121` 已有双态清单 | 需要把“完全原生”的退出条件、保留 Dart 边界和真机证据固定下来，避免后续只迁移页面而遗漏状态/权限 | 每项退出条件对应测试文件或真机步骤；未执行项明确标注待验 |
| 1 | 主会话读取与历史行 | 部分原生。`native/.../SessionFollow.kt`、`ChatTranscript.kt`、`SessionRows.kt`、`LiveChatItems.kt` 已实现协议、行投影和草稿；`NativeChatReader/Search/Feed` 已有原生视图 | 主时间线、界面补页合并、主列表滚动锚点、引用与导出仍由 `packages/dsh_client/lib/src/transcript.dart`、`session_api.dart` 和 `app/lib/ui/chat/*` 主导；原生读取默认关闭 | `native_chat_wiring_test.dart`、`native_chat_projection_test.dart`、`native_chat_reader_test.dart`、`native_draft_replay_test.dart`、`FollowProtocolTest.kt`、`SessionOwnerTest.kt`；真机核对 seq/revision/nextIndex、行键、长列表、锁屏重连和无重复/漏行 |
| 2 | 写操作与权限网关 | 仍在 Dart/Flutter。`chat_state.dart:1540,1960,2657,2878,2920` 仍负责 `watchHostRequests`、send、cancel、审批和提问 | 原生通道无写端点；命令所有权、幂等请求、审批策略、自动批准、通知按钮回写、旧 Host 回调隔离仍在 Dart | `chat_host_approval_test.dart`、`auto_approve_test.dart`、`chat_lifecycle_test.dart`、`session_sync_*`；必须证明发送/取消/审批/提问恰好一次、先关旧读源再切换、断线重连不重复、旧 Host 迟到回复不生效 |
| 3 | 外部 Agent 与蜂群 | 部分原生。`NativeModelPicker.kt`、`NativeHiveCanvas.kt` 已提供局部原生 UI | `agent_backend_state.dart` 的 attach/resume/close/模型切换/权限模式、`hive_state.dart` 的 `HiveWatch/HiveModel/RoomLog`、房间与成员状态、ACP 队列和运行时桥仍在 Dart；`AgentChatScreen`、`ui/hive/*` 仍是 Flutter | `app/test/agents/*`、`app/test/hive/*`、`runtime/tests/pocket-{agy,dsh}-model.test.mjs`；核对模型切换读回、单成员 stop 与 room stop、跨主机身份、休眠唤醒、迟到回调、审批/提问和长列表 |
| 4 | 系统服务状态机 | 部分原生。`DshFlutterEngine.kt` 已注册 Runtime、Notify、Update、Files、Media、Voice、Phone、Companion、Pet、Shortcuts、Usage 等 Kotlin 插件 | 服务生命周期、偏好、重试、缓存、权限结果、后台调度和 UI 状态仍由 `connection_state.dart`、`notify_state.dart`、`update_state.dart`、`terminal_state.dart`、`companion_state.dart` 等编排 | `app/test/update/*`、`app/test/notify/*`、`app/test/engine/*`、`app/test/files/*`、`app/test/phone/*`、`app/test/media/*`；真机核对进程死亡/强停、冷启、后台服务、通知恰一次、安装摘要/签名、文件授权与取消 |
| 5 | 功能 UI 与交互 | 部分原生。已有原生阅读、搜索、模型列表、蜂群画布、引擎/日志/长输出面板 | 主导航、会话列表、输入区、设置、渠道、文件、终端、插件、工坊、酒馆、伙伴、宠物、远程/配对、更新等大部分页面仍是 Flutter；`app/lib/ui` 与 `app/lib/state` 是主要残留 | `app/test/chat/*`、`app/test/shell/*`、`app/test/settings/*`、`app/test/hive/*`、`app/test/engine/*`；320dp、动态字号、TalkBack、键盘、旋转、手势、返回栈和长列表验收 |
| 6 | 根导航与生产入口切换 | 仍在 Dart/Flutter。`main.dart`、`app.dart`、`RootGate`、`HomeShell` 是真实生产入口 | 需要用 Kotlin 根导航/生命周期替换 Flutter `MaterialApp` 主导航，处理 onboarding、deep link、设置、启动页、返回栈、进程恢复；这是最后切换点 | `app/test/shell/*`、`app/test/launch/*`、`app/integration_test/*`；冷启/热启、前后台、进程死亡、深链、返回栈、无 Flutter 主流程依赖 |

依赖规则：1→2→3 是会话主权顺序；4 可与 1 之后并行，但必须在 6 前完成；5 依赖 1–4；6 只能在主要 feature screen 和系统服务状态机可原生承载后切换。不得先删 Flutter 入口再补状态与权限契约。

## 3. 明确保留 Dart 的边界

| 边界 | 证据 | 迁移规则 |
|---|---|---|
| S4 SSH / 已配对电脑转发 | `app/lib/remote/ssh/*`、`remote/computer/*`、`remote/ssh/local_forward.dart`、`packages/dartssh2`、`packages/dsh_client/lib/src/carrier.dart` | 保留 Dart 的建隧道、凭据、Host/Cookie、保活和连接恢复；Kotlin `SessionTransport` 只消费批准过的回环 HTTP/WS 读路径，不接管 SSH 或配对协议 |
| 中继 | `app/lib/remote/relay/*`、`packages/dsh_remote`、`RemoteTunnelCarrier` | 永久保留 Dart；不得把 WebRTC/中继会话并入原生只读资格 |
| 跨平台共享协议 | `packages/dsh_client`、`packages/dsh_remote`、`packages/dartssh2`、`packages/dsh_tavern` | 不按 Android 原生化分叉或删除；协议、游标、错误码和兼容行为由共享包测试守护，桌面/OHOS/iOS 等入口继续复用 |
| 参考实现 | `reference/flutter`、固定参考点 `reference/flutter-2.2.1` | 只作行为对照和通用修复来源，不是发布分支，也不承担 Android 原生入口 |

## 4. 读写权限边界

- 当前原生读路径不得自行发送、取消、审批或回答问题；`NativeSessionPlugin` 的被动方法集就是边界证据。
- 写操作迁移前必须定义：请求所有权、幂等键、Host 身份代次、审批策略、自动批准、通知/悬浮窗回写、旧连接迟到回调丢弃和“先关旧读源再开新源”。
- 验收必须同时看协议帧和 UI：同一 `session/follow` 只有一条主读源；send/cancel/approval/question 各有一次用户意图和一次 Host 确认；重连、切主机、回退和进程恢复不重放写操作。
- 可复用证据：`native_chat_wiring_test.dart` 的读源互斥/回退断言、`chat_host_approval_test.dart`、`auto_approve_test.dart`、`chat_lifecycle_test.dart`、`session_sync_*`。这些通过只证明现有 Dart 边界，不代表原生写网关已完成。

## 5. 历史行与主时间线

- 已有 Kotlin `ChatTranscript`、`SessionRows`、`LiveChatItems` 和 Dart 行投影对照，但主聊天仍由 Dart `ChatTranscript` 与 `chat_list.dart` 渲染持久历史。
- 待迁移：完整行字段、原生历史与界面共用同一份时间线、滚动锚点、引用定位、搜索、导出、长输出折叠、流式草稿替换和重连快照。
- 验收：同一步的最早可见回复使用 `m<turn>.<step>`，前插导致行键换主时阅读位置和分享选择仍跟随原消息；seq/revision/nextIndex 不倒退；重复、乱序、缺页和溢出帧可恢复；旧 Host/旧 lifetime 数据不串入；长列表首屏、滚动和内存有同机对照。

## 6. Agent 蜂群

- 待迁移主权：`AgentChatController` 的会话 attach/resume/detach、模型/渠道/思考深度、权限模式、ACP 队列；`HiveModel/HiveWatch/RoomLog` 的房间合并、成员状态、任务/提问/审批和 stop 语义。
- 已有原生模型列表和蜂群画布只是 UI 局部，不代表 Agent 状态机已原生化。
- 验收：模型切换“已切换 + 读回一致”；单成员停止不影响房间，房间停止不影响邻居；跨主机/休眠/迟到回调不串会话；通知、审批和提问恰一次；长成员列表与房间长列表可操作。

## 7. UI 与系统服务分组

- **UI**：`RootGate/HomeShell`、会话抽屉、聊天输入区、设置/渠道、文件/终端/插件、工坊/酒馆、伙伴/宠物、远程/配对、更新与诊断。逐组迁移，不按文件数量估算进度。
- **系统服务**：Kotlin 插件已覆盖 Runtime、Notify、Update、Files、Media/Voice、Phone、Companion、Pet、Shortcuts、Usage、Performance；未完成的是 Dart 侧状态机、偏好、重试/缓存/权限编排和对应原生 UI。
- **验收**：每个服务同时核对“OS 调用成功”和“应用状态收敛”；进程死亡、权限拒绝、用户取消、后台限制、存储不足和更新安装未确认都不能留下永久 busy 或重复任务。

## 8. 跨平台共享边界

- `.github/workflows/pocket.yml` 的 Android verify 包含 Dart 客户端、Flutter、Kotlin 和运行时测试；共享包还被 `app/lib/desktop`、OHOS/Linux、远程与 Companion 代码引用。
- 原生化不得把 Android 专用语义写回共享协议层；需要先扩展带版本的契约，再由 Android Kotlin 与共享 Dart 实现对齐。
- 验收：共享包测试、Android 双态会话测试、桌面/其他平台编译或既有 CI 均不回归；协议样本和错误码保持兼容。

## 9. 完全原生的二进制退出条件

- [ ] 生产主流程不再依赖 `main.dart → DshApp → MaterialApp/RootGate/HomeShell` 作为 UI 入口。
- [ ] 本机会话的读取、历史行、写操作、取消、审批、提问和宿主请求均有原生主权实现，且读写恰好一次。
- [ ] 外部 Agent 与蜂群的会话、模型、权限、任务和房间状态机迁入 Kotlin。
- [ ] 主要功能页面和系统服务状态机迁入 Kotlin；Flutter 仅保留明确批准的适配层或已退出主流程。
- [ ] SSH/配对转发与中继边界仍由 Dart 承担，且有独立接口和回归，不被误计入“待原生化”。
- [ ] 共享包和其他平台不因 Android 原生化破坏；协议、样本和错误码兼容。
- [ ] 真机具备同机对照：首字/长回复/内存/耗电、锁屏/后台/断线/切主机/进程死亡，无重复订阅、发送、审批或漏历史。

## 10. 证据索引

- 入口：`app/lib/main.dart`、`app/lib/app.dart`、`app/lib/ui/shell/root_gate.dart`、`app/lib/ui/shell/home_shell.dart`、`app/android/.../DshFlutterEngine.kt`
- 会话与权限：`app/lib/state/chat_state.dart`、`native_chat_follow.dart`、`native_session_bridge.dart`、`NativeSessionPlugin.kt`、`native/.../Session{Owner,Follow,Mux,Transport,Rows,Sync}.kt`
- Agent/蜂群：`app/lib/state/agent_backend_state.dart`、`hive_state.dart`、`packages/dsh_client/lib/src/{agent_*,hive_watch}.dart`、`app/lib/ui/hive/*`
- UI/服务：`app/lib/ui/*`、`app/lib/state/{notify_state,update_state,terminal_state,companion_state,connection_state}.dart`、`app/android/.../*Plugin.kt`
- 保留边界：`app/lib/remote/{ssh,computer,relay}/*`、`packages/{dsh_client,dsh_remote,dartssh2}`
- 验收：`docs/design/native-session-in-app.md`、`native-session-coverage.md`、`.github/workflows/pocket.yml:87-121`、`app/test/chat/native_*`、`app/test/hive/*`、`app/test/update/*`、`native/src/test/*`
