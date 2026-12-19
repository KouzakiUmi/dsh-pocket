# 原生会话迁移验收清单

2026-12-19 核对。正式包 2.3.4 对应 `ad9bdca`，下表的开发实现位于 `feature/dsghw-native-follow`（传输层 `152c44b`，Android 生命周期 `e8dac1e`，隔离探针 `063b734`）。当前 Android 主聊天仍使用 Dart 订阅。先用隔离主机验证原生只读路径，验收时记录构建号、输入样本、断线位置、预期和实际结果。

| 层次 | 正式包由谁执行 | 开发分支已验证 | 切换前还要验证 |
| --- | --- | --- | --- |
| 登录与主机 | [Dart 连接](../../packages/dsh_client/lib/src/connection.dart) 换取 Cookie 并绑定主机，[SSH](../../app/lib/remote/ssh/ssh_transport.dart) 管理转发 | [SessionTransport](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt) 在回环端点用临时 Cookie 握手、补页。401、403 后暂停，传入新 Cookie 后恢复。跨地址重定向未收到请求 | 接入实际登录和注销。切到同名会话的另一台主机，旧凭据和迟到回包不能越界。另测 SSH 的 Host 覆盖、中继和多段挂载路径 |
| 共享连接 | [carrier.dart](../../packages/dsh_client/lib/src/carrier.dart) 和 [mux.dart](../../packages/dsh_client/lib/src/mux.dart) 打开并重连物理链路 | [SessionMux](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionMux.kt) 复用一次 ready 握手。单流取消、首帧超时或错序不影响邻居。慢消费者收到的 256 条记录顺序一致 | 锁屏、切后台、网络切换后只能有一条有效订阅。核对重连次数、内存峰值和空闲耗电 |
| 快照与历史 | [Dart 会话 API](../../packages/dsh_client/lib/src/session_api.dart) 调用 session/follow 和 session/page | [SessionFollow](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionFollow.kt) 检查会话归属和记录连续性。断线后补齐 5、6，再应用 7、8。取消补页后丢弃迟到成功和错误。429 后重试，404 只停止请求方 | 在隔离主机上连续翻页并打断恢复。对照持久序号、流修订号和草稿索引，拒绝缺页和旧代次。核对服务端实际返回的分页格式 |
| 消息与操作 | [ChatController](../../app/lib/state/chat_state.dart) 管理状态、发送与审批，[Flutter 列表](../../app/lib/ui/chat/chat_list.dart) 展示消息 | [JVM 回放桥](../../tooling/draft-replay/DraftBridge.java) 对照 8 组 267 帧的行键、正文、思考、中断和工具状态 | 原生只读路径尚未转发审批和提问。验证取消、重连重发、重复点击与权限响应，确保每条操作只执行一次 |
| Android 入口 | [DshFlutterEngine](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/DshFlutterEngine.kt) 注册 [NativeDraftPlugin](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeDraftPlugin.kt)，处理部分草稿合并 | [SessionOwner](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt) 管理主机代次、前后台与销毁，发布双层门控；[探针插件](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSessionProbePlugin.kt)与[离线入口](../../app/integration_test/support/native_session_probe.dart)用合成回环主机驱动只读订阅。Kotlin 172 项、探针 12 项通过，独立复核无阻断 | 真机实测启动、退出、销毁和重新挂接：没有双订阅、重复发布或遗留请求，计数与合成服务端一致；锁屏恢复后每会话仅一条有效订阅 |
| 外部 Agent 与蜂群 | [AgentChatController](../../app/lib/state/agent_backend_state.dart)、[蜂群状态](../../app/lib/state/hive_state.dart) 和宿主协作 | 本轮只覆盖 DSH 会话。AgentChannel 与蜂群协议仍单独维护 | 用相同模型名的不同渠道验证归属。单成员停止后其余成员继续，切模型失败时不按旧选项发送 |

[工作流](../../.github/workflows/pocket.yml) 中的 Kotlin 单测包含回环传输。Flutter 跨端用例依赖 Gradle 的 `draftBridgeClasspath` 和环境变量 `DSH_DRAFT_CLASSPATH`。检查是否跳过用例，分别记录验证范围。回放用于核对状态，回环连接用于核对网络行为，Android 真机用于核对实际接线和性能。分支本地验证不代表正式 APK 已启用新路径。
