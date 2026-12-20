# 原生会话迁移验收清单

## 当前覆盖范围（2026-12-20）

| 版本或阶段 | 已接入 | 尚未覆盖 |
| --- | --- | --- |
| [2.3.6 正式版](native-release-2.3.6-handoff.md)（`6534f59`） | S0–S2 已并入，本机引擎的主聊天可以在编译时选择原生读取。正式包默认关闭 | 应用内没有切换入口 |
| 2.3.7 正式版（`v2.3.7+12201646` / `ec120c1`） | Android「设置 → 诊断」可保存下次启动偏好，查看本次状态和活跃原生订阅数。未设置时采用编译默认值（正式包默认关闭）。持久消息、发送、取消、审批和提问仍由 Dart 处理 | 尚未完成[同一应用真机验收](native-session-in-app.md) |
| S4 传输准备与切换保护（开发中，`7cf21e9`） | 在 2.3.7 之上新增：主机资格矩阵回归（`8b245e7`）；跨主机切换与重新同步时经 `_retireNative` 先关闭旧原生注册再建替代读取（`c77ebd5`、`2223c55`）；回环 `hostHeader` 转发 WebSocket 心跳（`f8b6dcc`、`6e12e41`）；远程补页 120 秒预算（`c810f29`、`65801b1`） | 本轮改动尚未记入 CI 通过结论；[主聊天](../../app/lib/state/chat_state.dart)仍只允许合格的本机引擎使用原生读取，SSH、已配对电脑和中继仍由 Dart 读取；真机与远程均未放开 |

[自动检查](../../.github/workflows/pocket.yml) 在两种编译默认值下运行同一组会话测试，覆盖[偏好保存](../../app/test/state/native_session_settings_test.dart)、[诊断统计](../../app/test/state/native_session_stats_test.dart)、[切换与回退](../../app/test/chat/native_chat_wiring_test.dart)。

历史记录：[CI 50598375759](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50598375759) 验证的是 2.3.7 发布前的 `fbb2f95`（Kotlin 单测和宿主回归通过；默认关闭时 Flutter 综合套件通过 623 项、跳过 9 项仅适用于原生开启态的测试；开启态会话套件通过 227 项、无跳过）。两次运行范围不同，数量不能直接比较。本轮 `7cf21e9` 的 CI 结论待补。

真机验收仍需记录以下三组结果。

1. 在同一设备和构建上依次关闭、开启、关闭，每次完整重启应用。核对宿主的常驻订阅，锁屏恢复、快速切换和同名跨主机会话不能造成重复订阅或串话。
2. 长回复期间中断连接、重新登录、触发回退，核对历史连续性、草稿去重、发送和审批次数。另查三个不同会话回退后是否暂停新的原生订阅。
3. 保留多轮首屏、首字、长回复帧耗时、恢复时长、内存和耗电对照。真机性能收益目前未知。

## 远程读取的接入边界

[SSH](../../app/lib/remote/ssh/ssh_link.dart)和[已配对电脑](../../app/lib/remote/computer/computer_link.dart)登录时使用转发器的本机地址，HTTP 的 `Host` 对应远端引擎地址。测试时分开核对以下两点。

- 在同一转发端口更换目标时，WebSocket 握手、重连和 `api/session/page` 都应携带与当前登录匹配的 `Host` 和 Cookie。省略覆盖时恢复 URL 默认值。错误的目标地址不能影响原有会话。参考[主机切换](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwnerTest.kt)和[补页测试](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransportHistoryTest.kt)。
- 远程连接尚未声明原生读取能力。放行前需验证 SSH 断开与恢复、重新登录、电脑仅有 Agent 时的行为，以及后台 30 秒后暂停逐字显示、保留审批、通话豁免和恢复后去重。共享回环地址不足以判定连接资格。

### 开启远程读取前需要解决的问题

这些风险仅在放开远程资格后出现。本轮保持远程走 Dart，不能只移除本机条件就启用远程读取。

| 项目 | 当前约束与下一步验证 |
| --- | --- |
| 连接身份 | 对照当前主机的种类和 ID、DSH 可用性、回环转发地址、`Host` 和登录 Cookie 的绑定。本轮已补[主机资格矩阵回归](../../app/test/chat/native_chat_wiring_test.dart)（`8b245e7`），但远程连接仍未声明原生读取能力，放行前仍需验证与 CI 确认失效主机回落本机、只有 Agent 的电脑及中继场景 |
| 后台静默与关闭顺序 | [主聊天](../../app/lib/state/chat_state.dart)进入静默模式时会重新监听。本轮已通过 `_retireNative`（`c77ebd5`、`2223c55`）在主机切换与重新同步路径串行等待旧原生注册关闭后再建立替代读取；但本轮 CI 尚未签收，将来放开远程后仍需核对前后台静默往返时只有一条主读取源 |
| 转发连接保活 | [Dart](../../packages/dsh_client/lib/src/carrier.dart)为转发连接启用心跳。本轮已在[原生传输](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt)为带 `hostHeader` 的转发连接启用 15 秒 WebSocket `pingInterval`（直连回环保持 `0`，`f8b6dcc`），并新增[心跳回归](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransportPingTest.kt)（`6e12e41`）。尚未通过 CI 与真机验证远端无响应的检测与恢复 |
| 慢速补页 | 本轮已在[原生传输](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt)为带 `hostHeader` 的转发补页独立配置 `pageClient`，默认 `callTimeout` 与 `readTimeout` 为 120 秒（与[Dart 默认请求时限](../../packages/dsh_client/lib/src/connection.dart)对齐，直连回环保持 30 秒，`c810f29`），并新增[慢补页测试](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransportHistoryTest.kt)（`65801b1`）。尚未通过 CI 与慢连接验证超时、重试、回退及邻居隔离 |

## 历史清单（2026-12-19，2.3.4 / `feature/dsghw-native-follow`）

正式包 2.3.4 对应 `ad9bdca`，开发实现位于 `feature/dsghw-native-follow`（传输层 `152c44b`，Android 生命周期 `e8dac1e`，隔离探针 `063b734`）。当时主聊天仍使用 Dart 订阅。下表保留该版本的探针记录，当前验收以上文为准。

| 层次 | 正式包由谁执行 | 开发分支已验证 | 切换前还要验证 |
| --- | --- | --- | --- |
| 登录与主机 | [Dart 连接](../../packages/dsh_client/lib/src/connection.dart) 换取 Cookie 并绑定主机，[SSH](../../app/lib/remote/ssh/ssh_transport.dart) 管理转发 | [SessionTransport](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt) 在回环端点用临时 Cookie 握手、补页。401、403 后暂停，传入新 Cookie 后恢复。跨地址重定向未收到请求 | 接入实际登录和注销。切到同名会话的另一台主机，旧凭据和迟到回包不能越界。另测 SSH 的 Host 覆盖、中继和多段挂载路径 |
| 共享连接 | [carrier.dart](../../packages/dsh_client/lib/src/carrier.dart) 和 [mux.dart](../../packages/dsh_client/lib/src/mux.dart) 打开并重连物理链路 | [SessionMux](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionMux.kt) 复用一次 ready 握手。单流取消、首帧超时或错序不影响邻居。慢消费者收到的 256 条记录顺序一致 | 锁屏、切后台、网络切换后只能有一条有效订阅。核对重连次数、内存峰值和空闲耗电 |
| 快照与历史 | [Dart 会话 API](../../packages/dsh_client/lib/src/session_api.dart) 调用 session/follow 和 session/page | [SessionFollow](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionFollow.kt) 检查会话归属和记录连续性。断线后补齐 5、6，再应用 7、8。取消补页后丢弃迟到成功和错误。429 后重试，404 只停止请求方 | 在隔离主机上连续翻页并打断恢复。对照持久序号、流修订号和草稿索引，拒绝缺页和旧代次。核对服务端实际返回的分页格式 |
| 消息与操作 | [ChatController](../../app/lib/state/chat_state.dart) 管理状态、发送与审批，[Flutter 列表](../../app/lib/ui/chat/chat_list.dart) 展示消息 | [JVM 回放桥](../../tooling/draft-replay/DraftBridge.java) 对照 8 组 267 帧的行键、正文、思考、中断和工具状态 | 原生只读路径尚未转发审批和提问。验证取消、重连重发、重复点击与权限响应，确保每条操作只执行一次 |
| Android 入口 | [DshFlutterEngine](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/DshFlutterEngine.kt) 注册 [NativeDraftPlugin](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeDraftPlugin.kt)，处理部分草稿合并 | [SessionOwner](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt) 管理主机代次、前后台与销毁，发布双层门控；[探针插件](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSessionProbePlugin.kt)与[离线入口](../../app/integration_test/support/native_session_probe.dart)用合成回环主机驱动只读订阅。Kotlin 172 项、探针 12 项通过，独立复核无阻断 | 真机实测启动、退出、销毁和重新挂接：没有双订阅、重复发布或遗留请求，计数与合成服务端一致；锁屏恢复后每会话仅一条有效订阅 |
| 外部 Agent 与蜂群 | [AgentChatController](../../app/lib/state/agent_backend_state.dart)、[蜂群状态](../../app/lib/state/hive_state.dart) 和宿主协作 | 本轮只覆盖 DSH 会话。AgentChannel 与蜂群协议仍单独维护 | 用相同模型名的不同渠道验证归属。单成员停止后其余成员继续，切模型失败时不按旧选项发送 |

[工作流](../../.github/workflows/pocket.yml) 中的 Kotlin 单测包含回环传输。Flutter 跨端用例依赖 Gradle 的 `draftBridgeClasspath` 和环境变量 `DSH_DRAFT_CLASSPATH`。检查是否跳过用例，分别记录验证范围。回放用于核对状态，回环连接用于核对网络行为，Android 真机用于核对实际接线和性能。分支本地验证不代表正式 APK 已启用新路径。
