# Android 主聊天只读订阅切原生 · 第三阶段迁移设计

> 伙伴小屋已移除；蜂巢跨设备 Agent 与房间 UI 保留。文中伙伴相关行为只记录当时背景，不再作为当前产品范围。

> 历史设计，恢复自 `origin/feature/native-switch-design` 的 `5e1489e8`。下文为实施前的方案和当时的行号，现行边界见[同应用验收](native-session-in-app.md)和[迁移清单](native-migration-inventory.md)。

2026-12-19 · 分支 `feature/native-switch-design`（基线 `7252631`）· 状态：设计待评审，未改代码。

本文只设计「Android 主聊天的会话订阅（历史、状态、流式正文）由 Kotlin 执行」这一步。发送、停止、审批、提问、工具和模型切换继续走 Dart。原生路径默认关闭，可随时回退到现有 Dart 订阅，真机验收后再启用。

引用的行号以 `7252631` 为准。第二阶段的行投影位于 `feature/native-session-bridge` 的 `b89f5bb`（已完成加固：逐字段截断、ready/totalLength/windowStart），引用时标注「P2」。7 项决策已确认（见交接文档），S0–S2 实施中。

## 0. 结论摘要

1. **一个会话只有一个数据源。** 每个 `ChatController` 在任一时刻只认一个跟随源：现有 Dart `client.watch`，或新的原生跟随适配器。两者由同一个源令牌互斥，切换时先废弃旧源再打开新源。
2. **原生适配器输出与 Dart watch 相同的事件契约。** 原生负责 `session/follow` 套接字、快照与补页、重连、流式分片和消息行折叠。它把快照和持久事件（不含逐字分片）转交 Dart，Dart 继续用现有 `_listen` 处理代码维护游标、收件箱、回合、命令、用量和发送对账。界面行改由原生行投影提供。
3. **审批、提问和会话状态不经过原生。** 原生 mux 收到 ready 后丢弃所有宿主请求（[SessionMux.kt:53-54](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionMux.kt#L53-L54)）。Dart 新增一个不打开 `session/follow` 的宿主请求监听，语义照搬 `_forwardHost`。原生线路上没有任何发送、审批或应答端点，因此不存在双发送或双审批的来源。
4. **首个可启用范围只有本机引擎。** SSH 与已配对电脑需要给 `SessionTransport` 增加 `Host` 覆盖；中继使用加密隧道载体，没有 HTTP 地址，保持 Dart。
5. **生产启用前必须补的原生契约**：主机绑定标识（同 URL 不同主机也换代次）、每会话注册序号、插件终身号（取代终态 dispose）、`Host` 覆盖、不可重试的握手状态停止重连、行投影增量与逐字段裁剪、持久事件转交、停止原因带错误码、静默（不收逐字流）订阅。详见第 8 节。

## 1. 范围与开关

### 1.1 范围

| 项目 | 本阶段 | 说明 |
| --- | --- | --- |
| 主聊天 `chatProvider` 的会话跟随 | 切原生（可回退） | [chat_state.dart:965-1122](../../app/lib/state/chat_state.dart#L965-L1122) 的 `_listen` 是唯一切换点 |
| 发送、插话、排队、立即发送、停止 | 不动 | [send](../../app/lib/state/chat_state.dart#L1526)、[_stop](../../app/lib/state/chat_state.dart#L2069-L2085)、[cancel](../../app/lib/state/chat_state.dart#L2216) 仍走 Dart RPC |
| 审批、提问、自动允许 | 不动 | [respond](../../app/lib/state/chat_state.dart#L2432-L2440)、[answer](../../app/lib/state/chat_state.dart#L2469)、[_autoAllow](../../app/lib/state/chat_state.dart#L1216-L1232) |
| 模型、命令、分叉、动作卡 | 不动 | 依赖 Dart 持久日志，由转交事件维持 |
| 会话详情页、Agent 列表、分叉回执、自动诊断里的其他 `watch` | 不动 | 各自独立订阅，现状即存在，本阶段不合并 |
| 外部 Agent（ACP）与蜂群 | 不动 | 另一套协议 |
| 回合结束提醒、后台运行行 | 不动 | 由主机级 `HostAlertTracker` 自己的事件源驱动（[notify_state.dart:587-592](../../app/lib/state/notify_state.dart#L587-L592)），不读聊天订阅 |
| 子代理会话（`isSubagentRecipient`） | 保持 Dart | `SessionOwner.open` 不接受父路由；Dart 有 `adoptSubagentRoute` 重试（[session_api.dart:1392](../../packages/dsh_client/lib/src/session_api.dart#L1392)） |

### 1.2 开关与资格判断

开关沿用 [native_session_bridge.dart:11](../../app/lib/state/native_session_bridge.dart#L11) 的编译期常量 `DSH_NATIVE_SESSION`，默认 `false`。正式包不带该定义时，所有新代码路径都不会执行，`dsh/native/session` 通道上也不会有 `open` 调用。

每次 `ChatController.build` 以及每次重新监听时求值一次资格，任一条件不满足即用 Dart：

1. `NativeSessionBridge.enabled` 为真，且 `!kIsWeb && Platform.isAndroid`。
2. 当前连接是 `DshHttpCarrier`。`DshClient.connection` 对其他载体直接抛错（[session_api.dart:314-320](../../packages/dsh_client/lib/src/session_api.dart#L314-L320)），中继的 `RemoteTunnelCarrier`（[tunnel_carrier.dart:112](../../packages/dsh_remote/lib/src/carrier/tunnel_carrier.dart#L112)）因此天然排除。
3. 主机种类在当前阶段的放行名单内：S2 只放行 `HostKind.local`；S4 起放行 `ssh` 与 `computer`（需 `Host` 覆盖）。
4. `connection.baseUri` 是 https，或主机为 `127.0.0.1`、`localhost`。不放行 `::1`：[network_security_config.xml](../../app/android/app/src/main/res/xml/network_security_config.xml) 只允许这两个名字明文，OkHttp 会按系统策略拒绝 `[::1]` 的明文请求，而 `SessionTransport` 的 `LOOPBACK` 集合包含它（[SessionTransport.kt:375](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt#L375)）。
5. 会话不是子代理接收方。
6. 本进程的熔断器未打开，本控制器在当前绑定下没有发生过回退（见 3.4）。

是否需要额外的运行时开关（例如开发者设置里的隐藏项，且仍要求编译期常量为真）列入第 10 节。

## 2. 双订阅防护

### 2.1 现状

- Dart 每个会话只有一条主跟随：`_listen` 先把 `_listenOwner` 换成新对象，再取消旧的 `_sub`（[chat_state.dart:967](../../app/lib/state/chat_state.dart#L967)、[973](../../app/lib/state/chat_state.dart#L973)），每个事件回调先检查 `current()`（[969](../../app/lib/state/chat_state.dart#L969)、[996](../../app/lib/state/chat_state.dart#L996)）。
- 快照还要通过两道检查：快照的 `followEpoch` 必须是当前 `_followEpoch`，且其 mux 代次与 `client.mux.generation` 相同（[1008-1016](../../app/lib/state/chat_state.dart#L1008-L1016)）。
- 控制门 `_canControl` 要求已应用快照、跟随纪元有效、快照代次等于当前 mux 代次（[637-638](../../app/lib/state/chat_state.dart#L637-L638)）。
- `_SessionWatch._loop` 每轮新建 `SessionFollowEpoch` 并在 ready 后再绑定代次（[session_api.dart:1299-1318](../../packages/dsh_client/lib/src/session_api.dart#L1299-L1318)）。
- 原生侧同一 owner 内同主机同会话 `open` 幂等（[SessionOwner.kt:50-54](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt#L50-L54)），切主机时先关旧传输再换代次（[41-49](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt#L41-L49)）。

### 2.2 源令牌

`ChatController` 增加 `_FollowSource? _source`，取值为 `_DartSource` 或 `_NativeSource`，每次切换都新建对象。规则：

1. 任何把数据写进 `ChatState` 或 `_transcript` 的路径，进入前都比对 `identical(source, _source)`。Dart 路径复用现有 `current()`，在其中加入源比对。原生路径在通道回调、`sync` 结果和计时器里都做同样比对。
2. `_listenOwner` 继续表示「当前这一次监听」，`_source` 表示「当前数据来源种类与实例」。两者一起换，旧源的迟到事件在任一检查处失败。
3. 同一时刻至多一个源能通过检查。这是客户端侧的「有效订阅」定义。

### 2.3 切换顺序

**Dart → 原生**（`build` 判定资格为原生，或运行中由回退恢复为原生，后者本阶段不做）：

1. `_source = _NativeSource(...)`，`_listenOwner = Object()`。
2. `await _sub?.cancel()`。`_SessionWatch._stop` 会取消 ready 等待、废弃纪元并取消 mux 上的 follow 流（[session_api.dart:1179-1188](../../packages/dsh_client/lib/src/session_api.dart#L1179-L1188)）。
3. 取消完成后再调用 `bridge.open(...)`。
4. 启动 Dart 宿主请求监听（第 3.2 节）。

**原生 → Dart**（回退）：

1. `_source = _DartSource()`，先切令牌，使原生迟到事件立即失效。
2. 停止宿主请求监听（Dart watch 自带 `includeHostEvents`，不能两路同时转发）。
3. `await bridge.close(session)`。
4. 调用现有 `_listen(client, pulse)`，从全新快照开始。

两条套接字不同，Dart 的 cancel 帧与原生的 open 帧到达宿主的先后无保证。宿主侧允许至多一个往返的重叠，此期间旧源的数据在客户端被令牌丢弃。验收以客户端计数为准：原生 `stats.subscriptions` 与 Dart 侧活动 follow 流数量之和对每个会话不超过 1（第 9 节）。

已有的短时激活 follow（`activateSessionForInteraction` 的 `maxMessages: 1` 辅助流，[session_activation.dart:130-150](../../packages/dsh_client/lib/src/session_activation.dart#L130-L150)）不是常驻订阅，两种模式下行为一致，不计入。

### 2.4 重建、重连与代次失效

| 事件 | Dart 模式（现状） | 原生模式 |
| --- | --- | --- |
| Notifier 依赖重建（客户端、主机、`runPulseProvider` 变化，[chat_state.dart:695](../../app/lib/state/chat_state.dart#L695)、[739](../../app/lib/state/chat_state.dart#L739)、[795](../../app/lib/state/chat_state.dart#L795)） | `onDispose` 取消 `_sub`，`build` 重新 `_listen` | `onDispose` 废弃 `_source`。若新 `build` 的绑定与会话不变，保留原生注册，只 `_markSyncing` 并拉一次基线（3.1 的 `sync(baseline: true)`），不重新跟随；否则 `close` 旧会话再按新绑定 `open` |
| Dart mux 断线或换代 | `_markSyncing`，watch 自行重开 | 原生套接字独立，不受影响；控制门关闭，等 Dart mux 新代次到达后拉一次基线并绑定新代次 |
| 原生断线、重同步 | 不适用 | 原生停止时适配器发 `SessionSyncEvent`，控制门关闭，等原生下一次快照 |
| 原生切主机（代次 +1） | 不适用 | Dart 桥丢弃旧代次回调（[native_session_bridge.dart:70-71](../../app/lib/state/native_session_bridge.dart#L70-L71)），控制器另比对注册序号（第 5 节） |
| `resync()`（[chat_state.dart:919-957](../../app/lib/state/chat_state.dart#L919-L957)） | 重开 Dart watch | 原生模式下改为 `close` + `open` 同一会话，强制新快照，仍受 10 秒期限约束；超时按回退处理 |

## 3. 双发送与双审批防护

### 3.1 原生适配器对 ChatController 的契约

新增 `NativeChatFollow`（Dart，`app/lib/state/native_chat_follow.dart`），对 `ChatController` 暴露一个 `Stream<DshEvent>`，事件种类是现有 watch 的子集：

| 事件 | 来源 | ChatController 现有用途 |
| --- | --- | --- |
| `SessionSyncEvent(epoch)` | 适配器在 open、原生停止、原生代次变化时生成 | `_markSyncing(epoch:)`（[chat_state.dart:1001-1004](../../app/lib/state/chat_state.dart#L1001-L1004)） |
| `SessionSnapshotEvent`（含 `followEpoch`） | 原生快照应用后转交的基线 | 游标、收件箱对账、命令、模型、`_followSnapshot`、`_synchronized`（[1084-1093](../../app/lib/state/chat_state.dart#L1084-L1093)） |
| `SessionLogEvent` | 原生已校验连续的持久事件 | `_dropEchoed`、`_settleClaims`、`_countTokens`、`_observeUsageTurn`、命令、动作卡失效 |
| `AssistantStreamStarted` / `AssistantStreamEnded` | 原生流事件中的边界帧（不含 `AssistantChunkEvent`） | 只交给 `RunPulse.observe` 与 `_observeUsageTurn` 判断回合归属，**不进入** `_transcript.apply`，否则 Dart 会建一个空草稿与原生草稿并存 |
| `ApprovalRequestedEvent`、`UserQuestionRequestedEvent`、`HostRequestCancelledEvent`、`SessionStatusEvent`、`SessionErrorEvent`、`SessionRemovedEvent` | **Dart** 宿主请求监听（3.2），不经过原生 | 审批卡、提问卡、`_trackApprovals` |

转交用新通道方法 `sync`（第 8 节契约）。它把原生 `SessionFollow` 接受过的持久事件原样转成线格式 JSON（`seq`、`time`、`type`、`data`，[DshEvents.kt:138-147](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/DshEvents.kt#L138-L147) 与 Dart 的 [models.dart:1366-1372](../../packages/dsh_client/lib/src/models.dart#L1366-L1372) 读取同一组字段），Dart 端用 `SessionLogEvent.fromJson` 解析。这样 `_listen` 里的 `onData` 主体（[995-1097](../../app/lib/state/chat_state.dart#L995-L1097)）可以原样复用，只换事件来源。

逐字分片不转交。因此原生模式下：

- 运行中的速度与压缩提示（`RunPulse._chunk`，[run_pulse.dart:219-223](../../app/lib/state/run_pulse.dart#L219-L223)）和「首字」计时（[chat_state.dart:1843-1846](../../app/lib/state/chat_state.dart#L1843-L1846)）拿不到分片。可选方案见 10.2，S2 先接受这两项显示为未知。
- `NativeLiveDraft` 不再使用（原生侧整段合并草稿）。

### 3.2 Dart 宿主请求监听

审批与提问的唯一投递口是 Dart mux 的 `$events`。原生 mux 收到 ready 之后对 `$events` 流不再处理任何帧（[SessionMux.kt:51-55](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionMux.kt#L51-L55)），只是旁观的第二个客户端。

在 `dsh_client` 新增 `DshClient.watchHostRequests(sessionId)`：复用 `_SessionWatch._start` 中的宿主事件部分（[session_api.dart:1163-1169](../../packages/dsh_client/lib/src/session_api.dart#L1163-L1169)）和 `_forwardHost` 的过滤与 ready 后对账（[1190-1239](../../packages/dsh_client/lib/src/session_api.dart#L1190-L1239)），不打开 `session/follow`。实现上把 `_forwardHost` 抽成可复用类，`_SessionWatch` 改为组合它，保证两条路径同一份逻辑。

`ChatController` 在原生模式把这个流与原生事件合并后送入同一处理函数，审批卡仍由 Dart `_transcript.pendingApprovals` 和 `_pendingApprovalsList` 提供（[1437-1449](../../app/lib/state/chat_state.dart#L1437-L1449)）。

### 3.3 为什么不会重复发送或重复审批

1. **原生线路没有写端点。** `SessionWire` 只编码 `$events` 打开、`session/follow`、`cancel`、`session/page`（[SessionWire.kt:6-70](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionWire.kt#L6-L70)）。`SessionWatch` 的文档写明不含凭据、激活、提交或权限应答（[SessionWatch.kt:6-10](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionWatch.kt#L6-L10)）。`$events/result` 需要 Dart mux 代次的 `clientId`（[session_api.dart:812-817](../../packages/dsh_client/lib/src/session_api.dart#L812-L817)），原生拿不到它。设计要求在 S1 加一条 JVM 测试，断言原生发出的每一帧的 `endpoint` 和 HTTP 路径都在上述白名单内。
2. **原生 follow 不带 `activate`。** 激活只由 Dart 的辅助流发起（[session_activation.dart:133-135](../../packages/dsh_client/lib/src/session_activation.dart#L133-L135)），原生 `SessionWire.follow` 不写该字段。原生模式下 `_activateInteraction` 改用 3.4 中的 Dart 纪元。
3. **发送、停止、审批都是用户动作触发的 Dart RPC。** 原生事件只可能让 Dart 「删掉」待发气泡或「标记失败」，不会自动重发：`send` 只在用户调用或 `retryFailed` 时执行，后者复用原请求号（[chat_state.dart:1740-1762](../../app/lib/state/chat_state.dart#L1740-L1762)），宿主按 `requestId` 去重（[2857-2866](../../app/lib/state/chat_state.dart#L2857-L2866)）。
4. **自动允许只看 Dart 宿主请求。** `_trackApprovals` 只在 `ApprovalRequestedEvent` 上触发（[1205-1214](../../app/lib/state/chat_state.dart#L1205-L1214)），该事件只来自 3.2 的单一监听；`_autoAnswered` 按 `eventId` 去重（[1218](../../app/lib/state/chat_state.dart#L1218)）。原生模式不会让同一请求经两条路径到达。
5. **审批的主机作用域不变。** `_approvalHost` 与 `_approvalScope` 仍按 `activeHostProvider` 重置（[695-710](../../app/lib/state/chat_state.dart#L695-L710)）。

### 3.4 控制门与回退时不重发

`_canControl` 目前把「快照代次」与 Dart mux 代次绑定。原生快照来自另一条套接字，需要换一种绑定：

- 适配器为每个原生快照创建 `SessionFollowEpoch(generation: client.mux.generation)`，即 **Dart mux 当前代次**，表示「本 Dart 连接可以对这个基线操作」。
- `_snapshotGeneration` 继续取 `client.mux.generation`（[1087](../../app/lib/state/chat_state.dart#L1087)）。Dart mux 断线或换代时，`_canControl` 与 `_currentOperation`（[648-656](../../app/lib/state/chat_state.dart#L648-L656)）立即为假，正在进行的发送事务按现有规则退役。
- Dart mux 恢复后，`ChatController` 现有的 `client.mux.states` 监听（[799-810](../../app/lib/state/chat_state.dart#L799-L810)）在原生模式改为调用 `sync(baseline: true)`，拿一份带新纪元的快照。不重开原生订阅。

回退（原生 → Dart）时：

- 切源前不清 `_pending`、`_unsettled`、`_delivering`。`_listen` 本身也不清它们，只调用 `_markSyncing` 与 `_retireHostRequests`（[965-977](../../app/lib/state/chat_state.dart#L965-L977)）。
- 新 Dart 快照到达后由现有对账决定待发气泡状态：在收件箱中则保留，已回显则删除，否则标记失败等用户重试（[1387-1403](../../app/lib/state/chat_state.dart#L1387-L1403)）。没有任何路径自动重发。
- 回退只换读路径，不重放原生期间的任何动作。

### 3.5 回退触发条件

适配器在以下情况回退到 Dart，并在本控制器当前绑定内不再尝试原生：

1. `open` 抛 `PlatformException`（含 `bad_args`）或 `MissingPluginException`。
2. 原生停止原因为 `REFUSED`、`PROTOCOL`，或同一会话累计停止 3 次（`SessionTransport` 自身已在第 6 次连续失败时停止，[SessionTransport.kt:329-333](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt#L329-L333)）。`REFUSED` 需要区分 `session/not-found`，后者按现有逻辑回到新对话（[chat_state.dart:1104-1108](../../app/lib/state/chat_state.dart#L1104-L1108)），需在停止回调中带错误码（第 8 节）。
3. 首个快照 15 秒未到。
4. `sync` 返回 `truncated` 且 `durableFrom` 无法与 Dart 已有游标衔接（第 6 节）。
5. 原生插件终身号变化且重建失败（第 5 节）。

进程级熔断：同一进程内 3 个不同会话回退后，本进程后续新建的控制器都直接走 Dart，并写一条不含会话内容的诊断记录。

## 4. 凭据与主机

### 4.1 取值来源

| 字段 | 来源 | 说明 |
| --- | --- | --- |
| `host` | `client.connection.baseUri.toString()` | 已去掉尾斜杠，包含挂载路径（[connection.dart:758-767](../../packages/dsh_client/lib/src/connection.dart#L758-L767)）。`SessionTransport.request` 用 `addPathSegments` 追加 `api/...`（[SessionTransport.kt:167-170](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt#L167-L170)），多段挂载路径保留 |
| `cookie` | `client.connection.cookie?.header` | `name=value` 形式（[connection.dart:50](../../packages/dsh_client/lib/src/connection.dart#L50)），满足原生可打印 ASCII 校验 |
| `hostHeader`（新增） | `client.connection.hostHeader` | SSH 为 `127.0.0.1:<远端端口>`（[ssh_link.dart:349-351](../../app/lib/remote/ssh/ssh_link.dart#L349-L351)），已配对电脑为 `127.0.0.1:<dsh 端口>`（[computer_link.dart:241](../../app/lib/remote/computer/computer_link.dart#L241)） |
| 主机绑定标识（新增） | `ChatController` 生成的 `Object` 对应的整数序号，随 `HostRef` 与 `DshClient` 身份变化 | 见 4.4 |

凭据只经过 `open`、`resume` 两个参数，原生不落盘、不打日志。`SessionTransport.close` 会清空 `credential`（[SessionTransport.kt:126](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt#L126)）。

### 4.2 各主机类型

| 主机 | 地址 | 原生可行性 | 阶段 |
| --- | --- | --- | --- |
| 本机引擎 | `RuntimeStatus.baseUrl`，`http://127.0.0.1:<端口>`（[connection_state.dart:97-115](../../app/lib/state/connection_state.dart#L97-L115)） | 现有契约即可。回环明文允许，`Host` 即 URL 权威名，Cookie 绑定一致 | S2 |
| SSH | `http://127.0.0.1:<本机转发端口>` + `hostHeader`（[ssh_link.dart:348-352](../../app/lib/remote/ssh/ssh_link.dart#L348-L352)） | 需要 `Host` 覆盖。Cookie 按 `hostHeader` 的权威名签发（[connection.dart:283-284](../../packages/dsh_client/lib/src/connection.dart#L283-L284)），不带覆盖时宿主会拒绝。转发器监听只在本进程内（[local_forward.dart:25-30](../../app/lib/remote/ssh/local_forward.dart#L25-L30)），OkHttp 可以连接；SSH 断开时转发器切断所有连接，原生按传输层规则重连，新连接在转发器里等待 SSH 恢复 | S4 |
| 已配对电脑 | 网关 `LocalForwarder` 的回环端口（[computer_road.dart:107-111](../../app/lib/remote/computer/computer_road.dart#L107-L111)） | 同 SSH | S4 |
| 本电脑（桌面） | 回环 | 非 Android，不适用 | — |
| 中继 | `RemoteTunnelCarrier`，端到端加密，无 HTTP 地址 | 不可行。原生不实现隧道协议 | 不迁移 |
| 自定义 https 主机（若存在） | `https://...` | 传输层只允许 https 或回环（[SessionTransport.kt:46-49](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt#L46-L49)），重定向关闭（[51-55](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt#L51-L55)）。目前生产连接里没有直连 https 的主机类型，保留能力但不在放行名单 | 未排期 |

`Host` 覆盖的约束（S4 契约）：

- `SessionTransport` 构造参数增加 `hostHeader: String?`，格式 `host[:port]`，拒绝空白、`/`、`@` 与控制字符。只有 `base` 为回环时才接受覆盖，避免把非回环地址的 Cookie 发往另一权威名。
- OkHttp 对 WebSocket 升级和 `session/page` 都要显式设置 `Host` 头。实现前需用 Context7 或 OkHttp 源码确认手动 `Host` 头在 HTTP/1.1 与连接复用下的行为，并用 JVM 回环测试断言服务端收到的 `Host`。
- `SessionOwner.open` 把 `hostHeader` 视为主机身份的一部分：URL 相同但覆盖不同，按切主机处理。

### 4.3 401、403 与重登

现状：

- 原生握手或补页遇到 401、403 时清空凭据、暂停连接、回调 `authRequired`（[SessionTransport.kt:223-230](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt#L223-L230)、[367](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt#L367)），只有 `resume(cookie)` 能恢复（[107-117](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt#L107-L117)）。
- Dart 侧：本机引擎每次进程启动都新建 `DshClient` 并重新登录（[connection_state.dart:115](../../app/lib/state/connection_state.dart#L115)）；SSH 收到 `unauthorized` 时置 `_needsRelogin`，下次连上时新建客户端（[ssh_link.dart:337-377](../../app/lib/remote/ssh/ssh_link.dart#L337-L377)、[383-384](../../app/lib/remote/ssh/ssh_link.dart#L383-L384)）。仓库内没有「同一 `DshConnection` 原地换 Cookie」的路径，生产代码只在 `DshClient.connect` 里调用 `login`（[session_api.dart:254](../../packages/dsh_client/lib/src/session_api.dart#L254)）。

协调规则：

1. **新 Cookie 总是伴随新 `DshClient`。** `ChatController.build` 因 `activeConnectionProvider` 的 `client` 变化而重建（[739](../../app/lib/state/chat_state.dart#L739)），4.4 的绑定标识随之变化，适配器以新 Cookie 重新 `open`，原生切换代次并新建传输。这条路径覆盖所有现有重登。
2. **`resume` 只用于同一绑定下的 Cookie 刷新。** 当前没有这种来源。保留 `resume` 接口，由适配器在收到 `authRequired` 后检查 `client.connection.cookie`：若与 open 时不同（未来出现原地刷新时），调用 `resume(newCookie)`；若相同，不重试，等待 Dart 连接层自己发现失效并重建客户端。
3. **原生 401 而 Dart 未失效时**（例如原生 Cookie 已过期但 Dart 仍持有长连接），控制门关闭、显示「同步中」，并按 3.5 回退到 Dart。Dart watch 会在自己的下一次握手得到同样结论并进入现有的 `unauthorized` 流程，由连接层负责重登。原生不自行重登，也不持有启动令牌。
4. `authRequired` 期间原生无重试（`needsAuth` 阻止 `connect`，[SessionTransport.kt:152](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt#L152)），验收时核对握手计数不增长。

### 4.4 主机身份

`SessionOwner.open` 只比较 URL（[SessionOwner.kt:41](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt#L41)）。生产中两个不同主机可以有相同 URL：本机引擎重启可能复用端口；SSH 转发端口在 `LocalForwarder` 存活期间不变（[local_forward.dart:10-15](../../app/lib/remote/ssh/local_forward.dart#L10-L15)），而同一端口背后可能已经换成另一进程或经重登的新客户端。仅按 URL 判断会把新 Cookie 留在旧传输里，或者让旧传输继续用旧 Cookie。

因此 `open` 增加必填参数 `binding: Int`，由 Dart 端每个 `(HostRef, DshClient)` 组合分配一个单调递增序号。`binding` 或 `hostHeader` 与当前值不同，即按切主机处理：关闭旧传输、清空注册、代次加一。同一 binding 下 Cookie 不同时，按 4.3 第 2 条处理，不静默替换。

## 5. 代次与单例终身

### 5.1 现有终身模型

- 进程内只有一个缓存引擎 `dsh-main`（[DshFlutterEngine.kt:21-27](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/DshFlutterEngine.kt#L21-L27)）。Activity 销毁时只调用 `cleanUpFlutterEngine`，引擎和 Dart isolate 留在缓存里（[MainActivity.kt:290-298](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/MainActivity.kt#L290-L298)），伙伴服务也持有同一引擎。仓库内没有销毁该引擎的代码。
- `NativeSessionPlugin` 在 `onAttachedToEngine` 建 owner，在 `onDetachedFromEngine` 关闭（[NativeSessionPlugin.kt:16-37](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSessionPlugin.kt#L16-L37)、[68-73](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSessionPlugin.kt#L68-L73)）。插件跟引擎同生共死，不随 Activity 重建。
- 通道方法 `dispose` 调用 `SessionOwner.close()`，这是**终态**：之后 `open` 只返回旧代次，不建传输（[SessionOwner.kt:40](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt#L40)、[87-96](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt#L87-L96)）。
- Dart 侧 `NativeSessionBridge` 构造时抢占通道的方法处理器，`dispose` 时置空（[native_session_bridge.dart:7-9](../../app/lib/state/native_session_bridge.dart#L7-L9)、[37-48](../../app/lib/state/native_session_bridge.dart#L37-L48)）。

### 5.2 问题

第一阶段复核指出：Dart 端一旦调用 `dispose`，同一引擎里的新 `NativeSessionBridge` 再 `open` 只能拿到旧代次，原生不再订阅，而 Dart 端会以为原生已打开。以下情况都会创建新的 Dart 实例：

1. 热重启（开发期）或未来的 isolate 重启：Dart 状态全部丢失，Kotlin owner 仍持有注册和套接字。
2. Provider 容器被替换。`app/lib` 内目前没有重建 `ProviderContainer` 或 `ProviderScope` 的代码，但任何持有桥的 Provider 被 `invalidate` 都会重建实例。
3. 两个 Dart 对象同时构造桥：第二个会覆盖第一个的方法处理器，第一个从此收不到回调。

### 5.3 设计

**每引擎一个 owner，可重置，不终态。** 通道协议改为：

| 方法 | 语义 |
| --- | --- |
| `attach` → `{lifetime, generation}` | Dart 新实例第一个调用。原生关闭当前 owner（若有）并新建一个，`lifetime` 加一，返回值作为之后所有调用与回调的必带字段。旧实例的注册、套接字、在途补页随旧 owner 一并关闭 |
| `open/close/rows/sync/resume/background/foreground/stats` | 都带 `lifetime`。与当前不等时返回 `stale_lifetime` 错误，不执行 |
| 回调 `published/authRequired/stopped` | 都带 `lifetime` 与 `generation`。Dart 端两者都比对 |
| `detach`（取代 `dispose`） | 关闭当前 owner，但插件仍可接受下一次 `attach` |

**Dart 侧单例。** 新增 `nativeSessionBridgeProvider`（`Provider`，非 `autoDispose`，`keepAlive`），进程内只有它构造桥，`onDispose` 调用 `detach`。所有 `ChatController` 共享这一个桥与原生 owner，与 `SessionOwner` 的「一个主机代次、多个会话」模型一致。

**单主机约束。** `SessionOwner` 一次只服务一个主机（[SessionOwner.kt:17-19](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt#L17-L19)），而应用里同一时刻只有一个活动连接 `activeConnectionProvider`。`chatProvider` 实例会在离开页面后保留 60 秒（[chat_state.dart:724-738](../../app/lib/state/chat_state.dart#L724-L738)），切主机后旧主机的控制器会因 `client` 变化而重建并绑定新主机，不会与新主机争用 owner。若后续出现两个主机同时活动的需求，需要改为每主机一个 owner（列入第 10 节）。

**注册引用计数。** 同一会话只可能有一个 `ChatController`（`chatProvider` 按会话 ID 分族，[2868](../../app/lib/state/chat_state.dart#L2868)），所以每会话注册数恒为 0 或 1，不需要计数。但控制器重建时新旧 `build` 之间可能交错，`close` 必须带「注册序号」：`open` 返回 `{generation, registration}`，`close(session, registration)` 只关闭序号相符的注册，避免旧 `onDispose` 关掉新 `build` 刚打开的订阅。这需要 `SessionOwner` 为每个 `SessionWatch` 记录序号（第 8 节）。

### 5.4 重建时序

```text
Dart 新 isolate / 新桥实例
  └─ attach ──► 原生：close 旧 owner（取消套接字、补页，计数清零）
                新建 owner，lifetime = n+1
  ◄─ {lifetime: n+1, generation: 0}
ChatController.build（原生资格成立）
  └─ open(lifetime, binding, host, hostHeader, cookie, session)
  ◄─ {generation: g, registration: r}
  …published(lifetime, generation, session, cursor, registration)…
  └─ sync(lifetime, session, registration, sinceSeq, baseline?)
ChatController.onDispose
  └─ close(lifetime, session, registration)
```

旧 isolate 遗留的回调因 `lifetime` 不符在 Dart 端丢弃。原生端在 `attach` 时已经关闭旧 owner，因此不会出现「旧 isolate 的订阅在新 isolate 看不见却继续占用」的情况。

### 5.5 前后台

- `SessionOwner.background()` 取消全部订阅、保留注册与 transcript；`foreground()` 重订，由新快照修复（[SessionOwner.kt:64-78](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt#L64-L78)）。
- Dart 现有策略是「远程主机离开 30 秒后静默」（不收逐字流，仍收持久事件和审批），本机引擎不静默（[chat_state.dart:779-793](../../app/lib/state/chat_state.dart#L779-L793)、[814-849](../../app/lib/state/chat_state.dart#L814-L849)）。通话中的会话（`callChatProvider`）即使在后台也保持实时。
- 原生的 `background()` 是全量取消，与 Dart 语义不同：后台期间持久事件会停止，`_pending` 的回显对账与 `waitForSync` 会卡住。

因此 S2 **不调用 `background()`**。前后台由 `ChatController` 按 Dart 现有规则决定：本机引擎始终保持原生订阅；远程主机（S4）在静默条件成立时，原生需要「静默订阅」能力，即 follow 请求不带 `assistantStream`。`SessionWire.follow` 当前写死 `assistantStream: true`（[SessionWire.kt:32](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionWire.kt#L32)），S4 前需增加参数，并在切换静默时 `close` + `open`。

`background()/foreground()` 保留给「进程级省电」的后续优化，本阶段不接线。

## 6. 数据对齐

### 6.1 三个序号

沿用既有验收约定（[native-refactor-next.md:356](native-refactor-next.md)）：持久消息用 `seq`，助手流用 `revision`，草稿用 `nextIndex`。

| 量 | 原生 | Dart（原生模式下） | 一致性要求 |
| --- | --- | --- | --- |
| 游标 `cursor` | `ChatTranscript.cursor`，`published` 回调携带（[SessionOwner.kt:118](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt#L118)） | `_transcript.cursor`，由转交的快照与持久事件推进 | 每次 `sync` 返回后两者相等。不等即视为错位，丢弃本次结果并请求基线 |
| 流修订 `revision` | `SessionFollow.revision`（P2 `SessionWatch.revision`） | 不维护。原生模式不转交流分片，Dart 不检查流连续性 | 仅用于行投影的变化判断与诊断 |
| 草稿索引 `nextIndex` | 原生 `Draft.nextIndex`（[ChatTranscript.kt:172-179](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/ChatTranscript.kt#L172-L179)） | 不维护 | 草稿只在原生行投影里出现 |

### 6.2 Dart 侧仍需要的持久日志

以下功能读取 `ChatController` 的持久事件或 `ChatState` 的派生字段，原生模式下仍由 Dart `_transcript` 提供，所以必须转交持久事件：

- `events`、`header`、`projections`：聊天列表的工作目录与分叉入口（[chat_list.dart:423](../../app/lib/ui/chat/chat_list.dart#L423)、[1624-1631](../../app/lib/ui/chat/chat_list.dart#L1624-L1631)）、后台网络策略（[background_net.dart:186-192](../../app/lib/runtime/background_net.dart#L186-L192)）。
- `followSnapshot`、`eventsAfterFollowSnapshot`：聊天页的回执判断（[chat_screen.dart:191-192](../../app/lib/ui/chat/chat_screen.dart#L191-L192)）。
- `replyMessageId`、`userMessageId`、`branchPointAfter`、`forkBeforePrompt`（[chat_state.dart:2666-2744](../../app/lib/state/chat_state.dart#L2666-L2744)）。
- `turns`、`todos`、`goal`、`title`、`running`、`inbox`、`hasMoreHistory`（[_publish](../../app/lib/state/chat_state.dart#L1363-L1435)）。
- 命令行、模型、用量统计（[_trackCommands](../../app/lib/state/chat_state.dart#L1251-L1261)、[_trackModel](../../app/lib/state/chat_state.dart#L1337-L1352)、[_countTokens](../../app/lib/state/chat_state.dart#L1864-L1883)）。

结论：原生模式下 Dart 少做的只有 `session/follow` 线路处理、逐字分片折叠与 `items` 的构建，Dart `ChatTranscript` 仍要折叠全部持久事件。性能收益集中在流式正文（每个分片的 Dart 解析与 `_Draft` 重建），持久事件的折叠成本不变。这是本设计的主要权衡，第 9 节的性能对照要按这一点设计负载。

### 6.3 行投影

P2 的 `rows` 返回最新的整行后缀，上限 500 行、240000 个 UTF-16 码元（预算计字段名与字符串值），`durableLength` 记录裁剪前持久行数，`totalLength` 裁剪前总行数，`windowStart` 窗口首行绝对索引，`ready` 区分已建基线的空会话与首快照未到，`truncated` 仅表示窗口丢弃了行（`b89f5bb` 的 `native/.../nativeclient/SessionRows.kt`；Dart 侧解析见同提交 `native_session_bridge.dart`）。每个展示文本字段上限 60000 码元，超限只截断该字段并带 `*Truncated` 标志（`textTruncated`/`reasoningTruncated`/`argumentsTruncated`/`resultTruncated`），不丢整行。

原生模式下 `ChatState.items` 的组成：

```text
items = DartDurablePrefix(seq < nativeFrom) ++ NativeRows(seq >= nativeFrom)
```

- `nativeFrom` 是行投影中最旧一行的 `seq`。行投影之前更早的历史（`loadOlder` 补的页、或超出 500 行的部分）继续来自 Dart `_transcript.items`，因为 Dart 已折叠了全部持久事件。
- 对接处按行键去重，原生行优先。
- `loadOlder`（[chat_state.dart:2586-2627](../../app/lib/state/chat_state.dart#L2586-L2627)）保持 Dart 实现：它只往 Dart `_transcript` 前插，原生 transcript 不需要知道更老的历史。

P2 行字段与界面实际读取的字段差距较大。界面在 `ui/chat`、`ui/session` 中读取 `pendingApproval`、`resultParts`、`meta`、`images`、`files`、`usage`、`failure`、`requestId`（各有 3 到 21 个文件引用，`phoneRunId` 无引用）。P2 只有 `key/seq/time/text/sourceKind`（用户）、`id/seq/text/reasoning/streaming/interrupted/isFinalAnswer/model`（助手）、`callId/name/arguments/status/resultText/seq`（工具）、`seq/kind/text`（提示）。因此：

1. **持久行仍用 Dart 构建。** 原生行投影在 S2 只替换「草稿尾部」：即 `LiveChatItems` 的 draft 部分（[transcript.dart:598-604](../../packages/dsh_client/lib/src/transcript.dart#L598-L604)）。持久行有完整字段，且 Dart 已经有它们。
2. **草稿行的字段足够。** 草稿只产生 `AssistantChatItem`（文本、思考、流式标志、行键）和状态为 `STREAMING/RUNNING` 的 `ToolChatItem`（[ChatTranscript.kt:604-658](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/ChatTranscript.kt#L604-L658)），P2 行字段能完整表达。
3. **持久行整体切原生**留到界面直接消费原生行时（例如主时间线改为 Kotlin 列表）再做，届时需补齐上述富字段。

这把 `rows` 的需求收窄为「只取草稿尾部」，需要新增方法 `draft(session)` 或给 `rows` 加 `tailOnly` 参数，并返回 `durableCursor` 以便 Dart 确认草稿依附的持久前缀与自己一致。

### 6.4 截断对界面的影响

`b89f5bb` 已把 P2 的整行丢弃改为逐字段截断，须分清三种情形，不能只用顶层 `truncated` 判断：

- **历史裁窗**：超过 500 行或 240000 码元时从最旧整行丢弃，`truncated=true`、`windowStart>0`。这是窗口边界，不是草稿不完整；更早历史由 Dart `loadOlder` 提供。
- **字段截断**：单个展示文本字段超 60000 码元时保留末尾并带 `textTruncated` 等标志，行仍在。长回复草稿可能带 `textTruncated=true`，界面显示「仅显示末尾」提示。
- **草稿缺行**：草稿尾部行因窗口预算被丢（与历史裁窗同源）。S2 回退条件须基于草稿是否完整：当 `running` 为真而草稿尾部缺失或关键草稿字段被截断到无法呈现时回退 Dart，而非仅 `truncated && 草稿为空`（字段截断现在保留行，旧判据失效）。

工具结果超 60000 码元时只截断 `resultText` 并带 `resultTruncated=true`，不再丢整行；持久工具行在 S2 仍由 Dart 构建，呈现不受影响。S1 须在契约中分清历史裁窗、草稿缺行、字段截断三者，S2 草稿不完整即回退，避免长回复看似停更。

### 6.5 审批卡与工具状态的只读呈现

审批卡来自 Dart（3.2）。原生 transcript 不收宿主事件，因此原生工具行永远不会是 `AWAITING_APPROVAL`（[ChatTranscript.kt:330](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/ChatTranscript.kt#L330) 依赖 `pending`）。草稿里的工具行只有 `STREAMING/RUNNING`，持久工具行由 Dart 构建并已带 `pendingApproval`，所以呈现与现状一致。

## 7. 线程与门控

### 7.1 现有两层门控

1. 传输串行队列（`session-transport` 线程，[SessionTransport.kt:58-63](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt#L58-L63)）是 watch 与 transcript 的唯一读写者。`publish` 在该线程复制 `cursor`，再检查前台和 `connectionEpoch == epoch`（[SessionOwner.kt:128-146](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt#L128-L146)）。
2. 主线程消费前在 owner 监视器内再查代次、订阅纪元与 watch 身份，过期计入 `staleDrops`（[SessionOwner.kt:138-145](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt#L138-L145)）。Dart 桥再按代次过滤（[native_session_bridge.dart:68-71](../../app/lib/state/native_session_bridge.dart#L68-L71)）。

### 7.2 本阶段新增的门控

| 层 | 检查项 | 失败处理 |
| --- | --- | --- |
| 原生主线程投递（`deliver`） | `lifetime`、`generation`、`subscription == epoch`、`sessions[session] === watch`、注册序号、未 `disposed`、未 `paused`、前台（若用 background） | 丢弃并计数 |
| `sync` / `rows` 的 `Result` | 同上，另加「请求时的注册序号」 | 回 `stale` 错误，**不悬挂**：每条路径都必须调用 `success` 或 `error` 恰好一次。P2 用 `pendingRows` 集合在 detach 时统一回 `detached`（`29b0d1f` 中 `NativeSessionPlugin.kt` 第 51-60、84-86 行），新增方法沿用同一模式，`attach` 重置 owner 时也要清空该集合 |
| Dart 桥 | `lifetime`、`generation` | 丢弃 |
| `NativeChatFollow` | `identical(source, controller._source)`、`registration`、请求发出时的 `cursor` 与返回的 `fromSeq` 衔接 | 丢弃；衔接失败请求基线 |
| `ChatController` | 现有 `current()`、`followEpoch`、`_canControl` | 现有逻辑 |

### 7.3 拉取节奏

`published` 只带游标，不带数据。适配器按以下规则拉取：

- 收到 `published` 后，若没有在途的 `sync`，立即发一个；否则只记下「有新变化」，在途请求返回后再发一个。保证同一会话至多一个在途 `sync`，消除乱序。
- 草稿尾部通过同一个 `sync` 返回，跟随 Dart 现有 32 毫秒合帧节奏（[chat_state.dart:1355-1361](../../app/lib/state/chat_state.dart#L1355-L1361)）：一帧内多次 `published` 只拉一次。
- `sync` 结果在主线程（Dart UI isolate）应用。原生侧序列化在传输队列完成（P2 `SessionTransport.readRows`，`29b0d1f` 中第 108-121 行），主线程只做门控与 `Result.success`。
- 一次 `sync` 返回的持久事件与草稿尾部必须在同一个传输队列任务里取得。最终消息落库时原生同时删除草稿（[ChatTranscript.kt:150-155](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/ChatTranscript.kt#L150-L155)），Dart 在同一次应用里收到 `AssistantMessageEvent` 并拿到不含该草稿的尾部，不会出现同一回复显示两遍或短暂消失。草稿的行键 `m<turn>.<step>` 由原生按自己的已提交键决定是否占用（[ChatTranscript.kt:87-104](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/ChatTranscript.kt#L87-L104)），Dart 持久前缀按同一组事件折叠，两边的已提交键集合一致；对接时仍按行键去重，原生行让位于 Dart 持久行。

### 7.4 `sync` 的事件缓冲

原生需要为每个会话保留「已接受但 Dart 尚未取走」的持久事件。规则：

- 缓冲上限 2048 条或 4 MiB 编码后 JSON，超过即丢弃缓冲并把下一次 `sync` 标记为 `baseline`（返回整份快照），Dart 当作 resync 处理。
- `sync(sinceSeq)` 返回 `seq > sinceSeq` 的事件；若最旧缓冲事件的 `seq > sinceSeq + 1`，同样返回 `baseline`。
- 原生快照（首连、重连、补页完成）一律令下一次 `sync` 为 `baseline`，带 `isResync` 标志，Dart 侧按现有快照路径处理，包括 `_trackSnapshotClaims` 和收件箱对账（[chat_state.dart:1030-1063](../../app/lib/state/chat_state.dart#L1030-L1063)）。

缓冲只在传输队列线程读写，与 transcript 同一线程，不新增锁。

## 8. 分阶段实施计划

每一阶段单独提交、单独验收，前一阶段未通过不开始下一阶段。S0–S3 期间开关默认关闭，正式包行为不变。

### S0 · 宿主请求监听抽取（纯 Dart，不涉及原生）

| 项目 | 内容 |
| --- | --- |
| 文件 | `packages/dsh_client/lib/src/session_api.dart`（抽出 `_HostRequestForwarder`，`_SessionWatch` 改为组合它）、新增 `DshClient.watchHostRequests(sessionId)` |
| 契约 | 输出与 `watch(includeHostEvents: true)` 中宿主事件部分逐条相同：开流时先回放 `mux.pendingRequests`，ready 后 `hostRequestGrace` 对账撤回未重投的请求，`HostRequestCancelledEvent` 只对已转发的 `eventId` 发出 |
| 测试 | 在 `packages/dsh_client/test/` 新增 `host_request_forwarder_test.dart`：同一组 mux 脚本分别驱动 `watch` 与 `watchHostRequests`，比较宿主事件序列；重连新 ready 重投同 `eventId` 会再次转发（与 watch 一致，`client_test.dart` 断言 `['evt-1','evt-1']`），稳定代次内 pending 回放不重复转发同一 `eventId`；其他会话的请求不转发。运行既有 `watch_generation_recovery_test.dart`、`session_watch_close_gap_test.dart`、`watch_activation_test.dart` 作回归 |
| 反例 | 抽取后 `_SessionWatch` 行为有任何变化（既有测试失败即不通过） |

### S1 · 原生生产契约（Kotlin + 插件，Dart 桥只加类型）

| 项目 | 内容 |
| --- | --- |
| 文件 | `native/.../nativeclient/SessionOwner.kt`、`SessionTransport.kt`、`SessionWatch.kt`、`SessionWire.kt`、新增 `SessionSync.kt`（事件缓冲与线格式编码）；`app/android/.../nativeui/NativeSessionPlugin.kt`；`app/lib/state/native_session_bridge.dart` |
| 契约变更 | ① `attach/detach` 与 `lifetime`（第 5.3 节），所有方法与回调带 `lifetime`；② `open(binding, host, hostHeader?, cookie?, session, quiet?)` 返回 `{generation, registration}`，`binding` 或 `hostHeader` 变化即换代次；③ `close(session, registration)`；④ `sync(session, registration, sinceSeq)` 返回 `{generation, registration, baseline, cursor, events[], snapshot?, draft{durableCursor, items[], truncated}}`；⑤ `stopped` 带 `code`（远端错误码，如 `session/not-found`）；⑥ `SessionTransport` 对握手返回的 400、404 等非 401/403 的 4xx 停止重连并报 `REFUSED`，目前 `onFailure` 只区分 401/403，其余一律重试（[SessionTransport.kt:223-236](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt#L223-L236)）；⑦ 静默订阅参数（`assistantStream` 可关） |
| 不变量 | 所有回调先过 7.2 的门控；每个 `MethodChannel.Result` 恰好回一次；原生发出的帧和 HTTP 路径只在白名单内（`$events` 打开、`session/follow`、`cancel`、`api/remote.mux`、`api/session/page`） |
| 测试 | Kotlin：扩展 `SessionOwnerTest.kt`（attach 重置后旧 lifetime 回调全部丢弃、同 URL 不同 binding 换代次、注册序号防误关、sync 缓冲溢出转 baseline、sync 与草稿同任务取值、草稿行超限）；扩展 `SessionTransportTest.kt`（握手 404 不重试、`stopped.code` 透传）；新增白名单测试，用 `SessionPeer.kt` 记录所有收到的帧。Flutter：扩展 `app/test/state/native_session_bridge_test.dart`（lifetime 过滤、`stale_lifetime` 错误、`sync` 解析与拒绝畸形字段） |
| 反例 | 任何 `Result` 在 detach、attach、owner 关闭三种路径上未回；sync 返回的 `cursor` 与事件末尾 `seq` 不一致 |

S1 依赖 P2 的 `rows`/`readRows` 合入，`sync` 复用其传输队列读取方式。若 P2 合入时字段仍是整行裁剪，S1 只用它的草稿尾部部分。

### S2 · 本机引擎主聊天接线（开关关闭）

| 项目 | 内容 |
| --- | --- |
| 文件 | 新增 `app/lib/state/native_chat_follow.dart`（适配器）、`app/lib/state/native_session_provider.dart`（单例桥 Provider）；修改 `app/lib/state/chat_state.dart`（`_source` 令牌、`_listen` 分流、`resync` 与 mux 状态监听的原生分支、`_publish` 的 items 组合） |
| 接线点 | `_listen`（[chat_state.dart:965](../../app/lib/state/chat_state.dart#L965)）开头判定资格。原生分支：取消 Dart `_sub`，订阅 `NativeChatFollow.events` 与 `watchHostRequests` 的合流，用同一个 `onData`。`_publish`（[1363-1435](../../app/lib/state/chat_state.dart#L1363-L1435)）的 `items` 改为 Dart 持久行 + 原生草稿尾部 |
| 放行范围 | 仅 `HostKind.local`，`DshHttpCarrier`，非子代理，`!_quiet`（本机引擎不进入静默，[chat_state.dart:780-781](../../app/lib/state/chat_state.dart#L780-L781)） |
| 测试 | widget/单元测试用 mock 通道（沿用 `native_session_bridge_test.dart` 的写法）：① 开关关闭时 `dsh/native/session` 无任何调用；② 开关打开时 Dart `mux.open('session/follow')` 调用次数为 0、原生 `open` 为 1，`activateSessionForInteraction` 的辅助流仍可发生；③ 重建 `build` 不重复 `open`；④ 原生 `stopped(REFUSED)` 后回退，回退后 Dart follow 恰好 1 条、原生 `close` 已调用、`respondApproval` 与 `send` 调用次数为 0；⑤ 发送中回退不重发：`session/prompt` 调用次数保持 1；⑥ 审批请求经 Dart 宿主监听到达一次，`setAutoApprove(true)` 只调用一次 `$events/result`；⑦ `session/not-found` 回到新对话；⑧ 草稿与最终消息同帧替换不重复行。回归：`chat_host_approval_test.dart`、`session_sync_draft_test.dart`、`session_sync_network_test.dart`、`session_sync_screen_test.dart`、`stream_rebuild_guard_test.dart` 在开关打开与关闭两种配置各跑一次 |
| 反例 | 任何测试中同一会话同时存在 Dart follow 流和原生注册；发送、审批 RPC 次数多于用户动作次数 |

### S3 · 隔离真机验收（用户安装）

用 `--dart-define=DSH_NATIVE_SESSION=true` 构建独立调试包（包名 `io.github.kouzakiumi.dsh_pocket.rootdev`，不覆盖正式包），只连本机引擎与测试会话，按第 9 节逐项记录。期间开关在正式构建中保持关闭。

### S4 · SSH 与已配对电脑

| 项目 | 内容 |
| --- | --- |
| 文件 | `SessionTransport.kt`（`hostHeader`）、`SessionOwner.kt`（主机身份包含 `hostHeader`）、`chat_state.dart`（放行名单、静默切换时 `close` + `open quiet`） |
| 前置 | 用 Context7 查 OkHttp 手动设置 `Host` 头对 WebSocket 升级与连接池的影响；JVM 回环测试断言服务端收到的 `Host` 与 Cookie 权威名一致 |
| 测试 | Kotlin：覆盖 `hostHeader` 校验（拒绝非回环 base 上的覆盖）、同端口不同 `hostHeader` 换代次。Flutter：静默切换时原生 follow 先关后开，计数不超过 1 |
| 真机 | 第 9 节的 SSH 相关项 |

### S5 · 默认启用评估

只在 S3、S4 真机记录齐全、无双订阅/双发送/双审批记录、性能对照有结论后，由用户决定是否把开关改为运行时可控或默认打开。改变默认值属于发布行为，按 [AGENTS.md](../../AGENTS.md) 更新 `RELEASE_NOTES.md`。

## 9. 真机验收清单

安装由用户操作。使用测试会话与测试主机，不记录凭据和聊天正文。每项记录构建号、主机类型、操作顺序、原生 `stats`（`subscriptions`、`connections`、`pages`、`pagesCanceled`、`publishes`、`staleDrops`、`authPauses`）和 Dart 侧计数（活动 follow 流数、`session/prompt` 与 `$events/result` 调用数）。

### 9.1 订阅唯一性

1. 冷启动进入已有会话：原生 `subscriptions=1`，Dart follow 流 0；宿主侧同一会话只有一个常驻 follow。
2. 快速进出同一会话 10 次：每次稳定后计数同上；`connections` 只在第一次增长。
3. 两个会话来回切换：每个会话至多 1 条订阅；离开 60 秒后（无运行中回合、无待发、未开自动允许）原生注册数减一。
4. 锁屏 5 分钟后解锁、切后台 5 分钟后回来：订阅数不变；若中途断线，恢复后只有一次重连。
5. 开发期热重启（调试包）：`attach` 后旧 `lifetime` 的回调全部丢弃，`subscriptions` 只计新实例。

### 9.2 断网与重连

6. 生成长回复时开关飞行模式 10 秒：恢复后正文无重复、无缺字，持久 `seq` 连续，草稿与最终消息只显示一条。
7. 在补页期间断网：`pagesCanceled` 增长，恢复后基线一致。
8. 本机引擎重启（端口可能复用）：新 `DshClient` 触发 binding 变化，`generation` 加一，旧传输关闭。

### 9.3 鉴权

9. 让 Cookie 失效（本机引擎更换签名密钥或测试宿主拒绝）：原生 `authPauses=1`，此后握手计数不再增长；控制器回退 Dart，由连接层重登；重登后只有一条有效订阅。
10. SSH 主机（S4）：断开 SSH 再恢复、远端 dsh 重启触发重登，核对同上。

### 9.4 发送、审批、提问不重复

11. 运行中依次插话、排队、立即发送、停止：宿主日志里每个 `requestId` 只出现一次；`session/prompt` 调用数等于用户动作数。
12. 审批卡：单次允许、拒绝、「本对话都允许」，再断网重连使同一请求重投：每个 `eventId` 的 `$events/result` 只调用一次。
13. 提问卡：回答、拒绝、超时保持：同上。
14. 发送过程中强制让原生回退：消息不重发，待发气泡状态由新快照决定。

### 9.5 主机切换与退出

15. 从本机引擎切到 SSH 主机再切回：本机会话的原生注册关闭；SSH 会话在 S4 前走 Dart（Dart follow 1、原生 0）。
16. 同名会话在两台主机间切换（测试主机）：新页面只显示新主机数据，旧主机迟到的 `published` 计入 `staleDrops`。
17. 删除当前会话（另一端删除）：回到新对话，原生注册关闭。
18. 退出应用（从最近任务划掉）后重开：无遗留套接字（宿主侧连接数回到 0 后再建立 1 条）。

### 9.6 性能对照

同一设备、同一测试会话、同一负载，分别用开关关闭与打开的两个包：

19. 首段显示时间（进入会话到首屏消息可见）。
20. 长回复（例如 20000 字）流式期间的 UI 线程帧耗时分布（`DSH_FRAME_PROBE`），以及完成后的最终行替换耗时。
21. 断网恢复到首个新快照应用的耗时。
22. 进程内存峰值与空闲 10 分钟的耗电差异。

调试包只用于流程核对，性能结论需在 profile 构建上复测。持久事件仍由 Dart 折叠（第 6.2 节），因此预期收益只在流式期间出现；若对照显示无改善，S5 不启用。

## 10. 风险与未决问题

### 10.1 风险

| 风险 | 影响 | 缓解 |
| --- | --- | --- |
| 两套 transcript 并存，Dart 与 Kotlin 对同一事件序列折叠结果不同 | 草稿与持久行的行键冲突，出现重复或缺失行 | 已有 8 组 267 帧的逐帧对照（[native-session-coverage.md:10](native-session-coverage.md)）；S2 对接处按行键去重并以 Dart 持久行为准；首次差异时回退并记录事件序号 |
| 原生与 Dart 两条物理连接 | 宿主侧连接数翻倍，后台耗电与中继流量增加 | 本机引擎为回环，代价小；S4 前评估远程主机的成本 |
| 宿主切换瞬间的 follow 重叠 | 宿主短时为同一客户端推两份流 | 客户端令牌丢弃旧数据；验收只看稳定后计数 |
| 原生 `REFUSED` 未区分错误码 | `session/not-found` 被当成普通回退，用户留在已删除的会话 | S1 的 `stopped.code` |
| 握手 4xx 无限重试（现状） | 路径错误或挂载变化时原生持续重连 | S1 第 ⑥ 项 |
| 草稿单行超过 240000 码元 | 草稿被整行丢弃 | S2 回退 Dart；后续改为逐字段截断 |
| `RunPulse` 与首字计时缺少分片 | 速度显示与用量统计的「首字」项为未知 | 见 10.2 第 3 问 |
| 编译期开关一旦打开即全员生效 | 无法灰度 | 见 10.2 第 1 问 |

### 10.2 需要用户或后续决策的问题

1. **开关形式。** 继续只用编译期常量（只能整包打开），还是增加运行时开关（例如开发者设置中的隐藏项，且要求编译期常量为真）以便同一测试包内对照？后者需要新增设置存储与重建控制器的入口。
2. **首个放行范围。** 本文建议 S2 只放行本机引擎。是否同意 SSH 与已配对电脑延后到 S4、中继永久保持 Dart？
3. **分片指标。** 原生模式下是否需要保留速度显示与首字计时？若需要，可让 `sync` 额外返回「本批分片数、首个文本分片时间、累计码元」等无内容统计，由 Dart 喂给 `RunPulse` 与用量统计；这会扩大 S1 的契约。
4. **持久行何时切原生。** 本文让 S2 只替换草稿尾部，持久行仍由 Dart 构建，Dart 继续折叠全部持久事件。若目标是去掉 Dart transcript，需要先让行投影补齐富字段（附件、工具结果分片、审批状态、用量、失败信息），并让界面直接消费原生行。是否把这作为第四阶段目标？
5. **多主机并存。** 目前 `SessionOwner` 一次一个主机，与应用只有一个活动连接相符。若计划支持同时保持多个主机的会话实时，需要改为每主机一个 owner。
6. **静默与后台策略。** S2 不调用原生 `background()`。是否需要在后续版本引入进程级「后台全部暂停」以省电？这会改变后台回显行为，需要产品决定。
7. **P2 契约调整。** 本文要求在 P2 的 `rows` 之外新增 `sync`（含事件转交与草稿尾部），并给 `open/close` 增加 `binding`、`registration`、`lifetime`。需与第二阶段开发者确认是在 P2 内调整还是在 S1 统一修改，避免两条线同时改 `SessionOwner.kt` 与 `NativeSessionPlugin.kt`。

### 10.3 本设计未验证的假设

- OkHttp 手动设置 `Host` 头可用于 WebSocket 升级（S4 前需查文档并写 JVM 测试）。
- 宿主对同一客户端的两条 follow（Dart 辅助激活流与原生常驻流）没有互斥或配额限制。现状 Dart 本身已同时存在常驻 follow 与激活辅助流，推断可行，但原生连接是独立套接字，需在 S3 用宿主侧连接计数确认。
- `durableCursor` 对接在 `loadOlder` 与原生快照同时到达时仍然成立。S2 的单元测试需覆盖这一交错。
