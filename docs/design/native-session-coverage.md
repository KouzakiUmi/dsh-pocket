# 原生会话迁移验收清单

## 当前覆盖范围（2026-12-22）

| 版本或阶段 | 已接入 | 尚未覆盖 |
| --- | --- | --- |
| [2.3.6 正式版](native-release-2.3.6-handoff.md)（`6534f59`） | S0–S2 已并入，本机引擎的主聊天可以在编译时选择原生读取。正式包默认关闭 | 应用内没有切换入口 |
| 2.3.7 正式版（`v2.3.7+12201646` / `ec120c1`） | Android「设置 → 诊断」可保存下次启动偏好，查看本次状态和活跃原生订阅数。未设置时采用编译默认值（正式包默认关闭）。持久消息、发送、取消、审批和提问仍由 Dart 处理 | 尚未完成[同一应用真机验收](native-session-in-app.md) |
| [2.3.8 正式版](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.8%2B12210028)（`afb6084`） | [正式工作流](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50650016441)已完成。重同步、鉴权去重、关闭确认、迟到事件隔离和通话豁免已接入 | 原生读取仍只开放给本机引擎，远程由 Dart 读取 |
| [2.3.9 正式版](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.9%2B12210409)（S4，`fc3491db`） | 独立开启 SSH 和已配对电脑的 DSH 主聊天读取。支持向上翻页、静默切换、重连、转发端点更换和活动条流速。原生助手行可附带时间、用量及已播报标记 | 两个开关默认关闭。中继、子代理、仅有 Agent 的电脑不启用。持久时间线、控制请求、审批和提问仍由 Dart 处理。真机实测待补 |
| [2.3.10 正式版](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.10%2B12210731)（`9f14ac5e`） | 主聊天复用原生消息分组。编辑重发和伙伴回执查询复用当前原生连接。阅读器在补页后保留窗口内的同文定位 | 主列表渲染和写操作仍由 Flutter 与 Dart 负责。两个原生读取开关仍默认关闭 |
| [2.3.11 正式版](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.11%2B12211136)（`a568cfd9`） | 原生草稿合并复用消息和工具索引，统一空白回复的可见性与最终答案标记 | 原生读取仍默认关闭，完整时间线仍由 Dart 维护 |
| [2.3.14 正式版](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.14%2B12221658)（`06734819`） | 原生正文控件独立于原生读取开关。默认读取与启用原生读取两种配置均覆盖蜂群房间和成员会话的前台恢复 | 主列表布局与滚动仍由 Flutter 负责。原生读取默认关闭，发送、审批、宿主请求仍由 Dart 处理。同机性能和后台恢复待真机对照 |

[自动检查](../../.github/workflows/pocket.yml) 在两种编译默认值下运行同一组会话测试，覆盖[偏好保存](../../app/test/state/native_session_settings_test.dart)、[诊断统计](../../app/test/state/native_session_stats_test.dart)、[切换与回退](../../app/test/chat/native_chat_wiring_test.dart)。

[CI 50608563493](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50608563493) 验证了 2.3.8 开发分支的 `e6af5b2`。默认关闭时综合套件通过 640 项，跳过 9 项仅适用于原生开启态的测试。开启态会话套件通过 244 项，无跳过。后续新增的重同步和桥接回归也在同一份双态清单中。

2.3.8 还覆盖了多会话共享鉴权失效、同主机更换客户端、旧挂接超时和远程通话豁免。该版原生读取只接收有 DSH 的本机引擎，检查当前客户端、主机身份、回环地址和登录 Cookie 的有效期与归属。转发连接继续由 Dart 读取。

[S4 首轮自动检查](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50653128796)对应 `48f6703`。后续开发在同一批快照或增量中附带最近 500 个持久行窗口内的助手显示信息，只包含序号、时间、已播报标记和最终答案标记。正文仍取自原始事件。历史前插可能改变行键归属，接收端按合并后的顺序分配行键。旧版插件和窗口外消息继续由 Dart 计算。同一客户端刷新 Cookie 后，所有已打开的原生聊天都须重新绑定。

[跨端回放](../../app/test/chat/native_session_replay_test.dart)在两种默认开关下读取 8 组共 267 帧的合成记录，经 [Kotlin 订阅和真实编解码器](../../tooling/draft-replay/SessionSyncReplay.kt)返回 Dart，对照持久游标、草稿游标、显示时间、行键、工具结果及通知。另有 5 项附件回放，覆盖空值与零值、64 位字节数、整组超限省略、重连去重和历史补页。订阅注册由测试代替，无法据此判定 Android 生命周期和真机性能。首次快照才确认的子代理在发布草稿和控制状态前退回 Dart，按正常切换处理。

真机验收仍需记录以下三组结果。

1. 在同一设备和构建上依次关闭、开启、关闭，每次完整重启应用。核对宿主的常驻订阅，锁屏恢复、快速切换和同名跨主机会话不能造成重复订阅或串话。
2. 长回复期间中断连接、重新登录、触发回退，核对历史连续性、草稿去重、发送和审批次数。另查同一次鉴权失效只计一次，三个独立故障后是否暂停新的原生订阅。
3. 保留多轮首屏、首字、长回复帧耗时、恢复时长、内存和耗电对照。真机性能收益目前未知。

## 向上翻页

2.3.9 的原生主聊天在第一次收到基线时保留 `hasMore`，重新同步时沿用已加载前缀。向上翻页由同一原生连接请求 `session/page`，每次最多 500 条消息，按至少 50 条消息和两轮的窗口请求。Kotlin 检查返回页的连续性，并将相邻的历史前插到原生日志。实时读取游标独立前进。Dart 的界面时间线仍需应用这一页，保留滚动位置和行键。重新注册后，界面可能比新的原生读取器多持有几页，此时原生端不会跨缺口拼接。

[插件测试](../../tooling/draft-replay/NativeSessionPluginTest.kt)覆盖翻页期间的新消息、拒绝缺页、取消、替换注册及鉴权暂停。[主聊天测试](../../app/test/chat/native_chat_wiring_test.dart)覆盖首屏入口、重复请求、迟到页、错误后重试与重新同步后保留行键。

### 2.3.9 之后的开发分支

首次连接和重连时，同步模板只保留静态元数据。生成基线时直接从当前会话读取完整历史和最新修订号，草稿单独返回。同步过程不再把整份快照转成 JSON 字符串后重新解析。[快照回归](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionSyncTest.kt)检查未知字段、重读基线和草稿去重。

原生同步直接读取草稿尾部和持久行末尾 500 行内的助手显示信息。工具占位行仍占一个位置。同步仍需合并事件、维护行键，首次快照和重新同步仍会返回所需的完整事件。[草稿缓存回归](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/LiveChatItemsTest.kt)核对多个草稿、补页、提交及新快照。真机内存和耗时仍需同机对照。

向上加载历史时，Kotlin 只从本次返回的事件提取回复的显示时间、已播报标记和最终答案标记。每页最多附带 500 条可见助手回复的显示信息，按序号升序返回。原始事件仍完整传递，正文、思考和工具参数不在显示信息里重复发送。Dart 对照本页的序号范围检查结果。缺少投影、序号越界、序号重复或字段损坏时整页回到原有计算方式。已播报标记与消息 ID 不符时只对该条回复回退。

[编解码回放](../../app/test/chat/native_session_replay_test.dart)分别检查用户主动上翻和断线补缺。上翻不推进实时游标，不会取走同期到达的新消息。[插件测试](../../tooling/draft-replay/NativeSessionPluginTest.kt)核对同一个注册中的历史页和实时消息，[主聊天测试](../../app/test/chat/native_chat_wiring_test.dart)核对显示值和原始事件的区别。

### 主聊天消息分组

开启原生读取后，[Kotlin 同步层](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionSync.kt)在首屏、重连、实时增量和历史页中附带可选的 `messageLayout`。只处理当前批次最后 500 个事件中的人类消息和助手消息，总计最多 8,192 个内容块。从最新消息向前选择，遇到放不下的消息即停止。每项只含序号和内容块类型，正文、思考、工具参数与附件对象仍取自原始事件。

[接收端](../../app/lib/state/native_session_bridge.dart)核对序号和预算。[主列表](../../packages/dsh_client/lib/src/transcript.dart)复用按类型分好的内容，补页后仍按合并顺序分配行键。缺省或超限时使用通用解析路径，单条消息的类型与原始内容不一致时只放弃该条的分组。完整历史、工具结果关联和实时审批仍由 Dart 维护。

[跨端回放](../../app/test/chat/native_session_replay_test.dart)对照同一组消息的原生行、通用解析和应用分组后的结果，覆盖混合文本、图片、文件、未知块、思考和工具调用。[客户端测试](../../packages/dsh_client/test/message_display_parts_test.dart)检查分组结果和原始对象的一致性。

### 原生草稿与持久行去重

从 2.3.11 起，[主聊天](../../app/lib/state/chat_state.dart)把原生草稿交给 [ChatTranscript.itemsWithDraftTail](../../packages/dsh_client/lib/src/transcript.dart) 合并。常规草稿直接查询已加载步骤和工具，省去持久列表变化后单独遍历全部行来建键集合的操作。遇到可能和其他行重名的特殊键时，才按需建立完整的行键集合，同一份持久列表上的后续草稿可以复用它。持久列表本身仍需构建，真机性能待测。

- 同一步最早的可见回复使用 `m<turn>.<step>`。Kotlin 以 Dart 的 `String.trim()` 为准判断正文和思考是否为空白。仅含 BOM 或 NEL 的普通回复不会占用行键。被中断的回复仍可显示，空白正文不能标为最终答案。
- 工具声明和草稿同为 `t<id>` 时只显示持久行。普通工具派发后使用 `tool-call:<seq>:<id>`，手机任务使用 `phone-call:<seq>:<id>`，新草稿可以复用该 ID。只有结果的旧记录可能仍占用 `t<id>`，上翻补入派发记录后重新核对。

[客户端测试](../../packages/dsh_client/test/transcript_incremental_test.dart)覆盖补页、同 ID 调用、特殊键和快照替换。[主聊天接线](../../app/test/chat/native_chat_wiring_test.dart)在两种编译默认值下显式开启原生读取，检查工具派发前后显示的行及订阅数。[Kotlin 工具行测试](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionToolKeyBoundaryTest.kt)、[显示信息测试](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionSyncTest.kt)和[跨端回放](../../app/test/chat/native_session_replay_test.dart)核对持久行、草稿和重连后行键归属。

本地验证（`fe2874af`）使用默认的 `/tmp` 实体目录。原生模块和插件 JVM 测试 311 项全部通过，`assembleDebug` 成功。客户端相关测试通过 108 项，未配置 `DSH_LIVE_URL` 的 3 项跳过。Flutter 复跑主聊天接线、会话回放、聊天投影、前插定位、助手轮次、回复查询、流式重建和会话桥 8 个文件。默认关闭时通过 227 项，跳过 9 项仅开启时运行的测试。默认开启时通过 236 项。未跑整套云端工作流或同一应用真机验收。

### 回复分叉与消息归属（开发主线）

[主聊天](../../app/lib/state/chat_state.dart)按当前日志的 `eventAt(seq)` 查找反馈、用户消息和操作卡片的目标。序号缺失或角色不符时不借用相邻消息的 ID。中断的回复仍可查询反馈目标，但不能作为操作卡片的目标。

[回复分叉](../../packages/dsh_client/lib/src/messages_api.dart)只接受含正文的助手消息。遇到后续回复、工具调用、工具结果或重试就停止；遇到非错误的 `turn/end` 才能在该序号分叉。只追加事件时复用已确定的结果，尚未结束的回复只检查新增部分。补页、重同步和同序号替换会使原结果失效。见[按步对照](../../packages/dsh_client/test/messages_api_test.dart)与[快照替换](../../app/test/chat/reply_lookup_snapshot_test.dart)。

[Android 阅读器](../../app/lib/ui/chat/native_chat_reader.dart)用窗口版本和完整列表中的行号引用已脱敏的正文。更新未确认时，仍可匹配紧邻的上一份快照；确认后旧版本失效。搜索结果不直接使用过滤后的行号，同文消息也不能互相替代。旧插件仅回传文本时仍核对发送过的窗口和当前会话。

### 编辑重发与命令回执

编辑重发和重新回答先从提示词之前的事件逐条倒查分叉点，遇到缺口就停止。原生读取已启用且本地事件不足时，[主聊天](../../app/lib/state/chat_state.dart)使用当前注册查询提示词前的历史。请求沿用 `session/page`，只读到提示词序号减一，窗口为 4 条消息和 2 轮。查询必须返回连续记录，最后一条紧邻提示词。普通上翻可接受没有更多历史的空页，分叉查询遇到空页则报错并停止。查询结果只用于定位，不改变列表、翻页状态或同步基线。上翻与分叉查询可以同时进行，关闭会话时两者都取消。分叉请求仍由 Dart 发出。普通 Dart 连接沿用原查询路径。

[命令补页](../../app/test/chat/command_history_test.dart)只处理新页内的记录。先到达的命令结果按命令 ID 暂存，加载更早的执行记录后合并。切换主机或替换整份快照时清除尚未匹配的结果。[分叉点测试](../../packages/dsh_client/test/messages_api_test.dart)对照普通事件列表和按序号查询的结果，[原生插件测试](../../tooling/draft-replay/NativeSessionPluginTest.kt)核对请求范围、并发取消和实时游标。

### 伙伴回执和发送对账

2.3.9 发布后的开发分支中，[伙伴完整会话](../../app/lib/companion/companion_agent_full_session.dart)通过当前主聊天读取路径查找已经送达的屏幕播报。开启原生读取时，Kotlin 在同一注册上按快照的 `throughSeq` 请求历史，每次根据前一页最早记录更新 `beforeSeq`。请求上限 500 条消息，不附加轮次窗口。普通 Dart 连接仍用原有的 `client.history`。回执查询、编辑重发查询和上翻可以并行，前两者不扩展原生日志或可见历史。切换快照后不采纳旧查询结果。屏幕播报写入和发出提示词仍由 Dart 负责。

[主聊天接线测试](../../app/test/chat/native_chat_wiring_test.dart)使用模拟的原生通道，核对快照更换、主机退出、实时消息与分页交错、Dart 回退，以及同一页用于回执查询和正式上翻时的对账差异。[插件测试](../../tooling/draft-replay/NativeSessionPluginTest.kt)在 JVM 上核对实际请求字段、并发取消和下一次同步基线。[伙伴专项](../../app/test/companion/companion_agent_visit_test.dart)检查旧回执复用、失败重试和同一步的多条回复。

[回显索引](../../packages/dsh_client/test/prompt_echo_test.dart)按请求 ID 记录完整已加载日志中最早的人类输入。尾部新增按条更新，前插、同序号替换、重同步或重置后在首次查询时重建。失败重试和队列移动使用此索引，实时对账仍只核对本批新事件。停止指定提示词和伙伴回复还要求来源不含 `principal` 键。同一步的多条助手回复以轮次、步骤归属，排除插话前已经开始的旧步骤。旧草稿缺少坐标时仍能用行键匹配。

伙伴完整会话每次从当前日志查找本机回显。前插、替换或重建日志后，重新确认插话之前有哪些步骤已经开始。若新快照将原序号归给其他来源，伙伴会跟随同一请求在新日志中的本机回显。若已确认过的本机回显消失，伙伴结束本次等待并提示失败，避免保存其他来源的回复。首次回显尚未到达时仍继续等待。

## 远程读取的接入边界

[SSH](../../app/lib/remote/ssh/ssh_link.dart)和[已配对电脑](../../app/lib/remote/computer/computer_link.dart)登录时使用转发器的本机地址，HTTP 的 `Host` 对应远端引擎地址。测试时分开核对以下两点。

- 在同一转发端口更换目标时，WebSocket 握手、重连和 `api/session/page` 都应携带与当前登录匹配的 `Host` 和 Cookie。省略覆盖时恢复 URL 默认值。错误的目标地址不能影响原有会话。参考[主机切换](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwnerTest.kt)和[补页测试](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransportHistoryTest.kt)。
- 2.3.9 用不同的本机端口隔离新的转发目标。配对网关须先确认远端 DSH 端口和令牌，SSH 须等新登录成功才能提交端点。真实主机还要复核网络中断、锁屏、换端点和登录失败的恢复。

### 隔离宿主验证（2026-12-21）

使用临时 HOME、DSH_HOME 和合成会话，在 DSH 0.3.0-rc.4 上分别直连和通过本地 TCP 转发器连接，转发请求携带远端 Host 和对应 Cookie。原生按正常、静默、恢复正常的顺序重新订阅。显式发送 `assistantStream: false` 会被拒绝，错误码为 `gateway/input-invalid`。宿主契约为 `assistantStream?: true`，改为静默时省略字段后，两条路径都取得了三次有效快照，每次关闭后订阅数归零。[编码测试](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionWireTest.kt)与[订阅切换测试](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwnerTest.kt)检查该字段的存在性。

另在 JVM 上模拟 2,048 条历史消息和 20,000 个逐字分片。草稿提交后重连，正文一致，仍是同一个行键，最终持久行共 2,049 条。这两组结果不覆盖实际 SSH、配对网关、Android 锁屏或真机性能。

### 远程读取的自动检查与待验项

| 项目 | 当前约束与下一步验证 |
| --- | --- |
| 连接身份 | [主机资格回归](../../app/test/chat/native_chat_wiring_test.dart)覆盖远程类型、只有 Agent 的电脑、主机错配、伪装回环地址和本机 HTTPS。已核对目标 ID、DSH 可用性、转发地址、`Host` 和登录 Cookie 的绑定。需复测真实主机切换 |
| 后台静默与关闭顺序 | 切换主机与回退时等待原生注册关闭。手动重同步可替换仍在等待读取的注册。[桥接层](../../app/lib/state/native_session_bridge.dart)拒绝旧主机或上次挂接的迟到回包。自动测试核对前后台往返、通话豁免及静默恢复时的关闭顺序。实际隧道需复核宿主订阅数和审批交付次数 |
| 转发连接保活 | [原生传输](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt)与 [Dart](../../packages/dsh_client/lib/src/carrier.dart)都对转发连接启用 15 秒心跳。直连本机保持关闭。回环测试覆盖握手后静默断线、重连及取消。还需验证真实隧道中断和锁屏恢复 |
| 慢速补页 | 远程补页的读取与请求总时限设为 120 秒，直连本机保留 30 秒总时限。回环测试覆盖超时重试、补页期间再次断线、迟到回包隔离和相邻会话隔离。还需用真实慢连接验证持续超时后的回退 |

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

另用临时 SSH 服务和独立配对网关连接上述宿主，Flutter 测试中的 ChatController 通过 StandardMethodCodec 对接 JVM 上的 NativeSessionPlugin 和 SessionOwner。配对电脑能接收两次标题更新并手动刷新。SSH 在两次更新之间断开并重连，Dart 先恢复时收到 `awaiting_snapshot`，等待原生重新发布后恢复控制，两次更新使用同一份注册。手动刷新先关闭旧注册再开启新注册。该验证用单线程执行器代替 Android 主线程，不覆盖手机网络或系统生命周期。

在 SSH 和配对网关上另取同一段合成历史，原生插件和 Dart 客户端分别请求序号 4 之前的记录，均返回 4 条，序号、事件类型和是否还有更早消息一致。多页上翻时的界面锚点仍待真机确认。

用模拟转发宿主、真实原生插件及 Flutter 主聊天再验证长对话。首屏 500 条，首次向上翻页期间插入一条新消息，4 次翻页后可见数依次为 1,001、1,501、2,001、2,049。分别在第一页加载后与全部加载后断开原生套接字，再手动重同步，两次均保留前缀。所有行序号连续，正文匹配，行键唯一，首屏原有行键均保留。测试端关闭了模拟 WebSocket 的压缩协商，未修改生产传输配置。本项只检查控制器的可见行，不代表 Android 屏幕滚动实测。

### Android 阅读器搜索定位

2.3.9 发布后，开发分支的[实时阅读器](../../app/lib/ui/chat/native_chat_reader.dart)在最多 500 条可见文本的窗口内为持久消息分配临时正整数 `anchorId`。助手按序号与消息 ID 识别，同一条伙伴投递拆出的多段文本各有编号。共享行键换了归属、正文被截短或列表重新生成时，仍在窗口内的消息保留编号。原始序号和消息 ID 留在 Dart 端。移出窗口后再进入会重新编号。草稿与旧版无编号数据沿用原有定位逻辑。

[投影测试](../../app/test/chat/native_chat_projection_test.dart)和[通道测试](../../app/test/chat/native_chat_reader_test.dart)覆盖窗口滚动、增量与草稿提交。[Android 搜索测试](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeChatReaderTest.kt)检查同文前插后首行与偏移量。真机仍需检查搜索中补页、清空查询和引用。主聊天完整时间线仍由 Dart 维护。

### 只读行窗口

2.3.11 之后的开发分支中，[SessionRows.snapshot](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionRows.kt) 先从最新草稿往前读取，再用剩余预算读取持久行。最多返回连续的 500 行和 240,000 个 UTF-16 单元，遇到放不下的整行就停止。返回顺序仍从旧到新，`windowStart` 等于总行数减去返回行数。草稿单独同步时独享同样的预算。正文和跨分片工具结果在代理对处截断时，预算按实际保留的前缀和截断标记计量。

[ChatTranscript](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/ChatTranscript.kt) 仍合并完整日志并维护全局工具和审批归属。首次读取或前插后仍可能重建这些索引。窗口读取只解析候选行的工具状态，显式访问 `items` 才组装完整持久列表。主聊天继续使用 `sync`，本次未切换主列表数据源。

[窗口回归](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionSyncTest.kt)检查完整列表缓存和草稿超限。[工具回归](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionToolRowsTest.kt)核对窗口外的派发、迟到结果、审批与补页。[插件回归](../../tooling/draft-replay/NativeSessionPluginTest.kt)从 501 条持久行开始，检查草稿更新、提交和只读查询后的增量同步，确认查询不会消费持久事件或流速采样，采样在同步后不重复返回。

### 持久行字段

助手持久行与草稿分别携带事件中的 `turn` 和 `step`。同一步出现多次时，最早可见的回复使用 `m<turn>.<step>`，后续回复使用 `a<seq>`。补入更早历史可能改变共享行键归属。图片定位优先读取轮次，旧数据仍可按行键和时间线查找。分享面板记录持久回复的序号与消息 ID，再从实际展示或导出的那份记录中解析行键。[轮次和分享回归](../../app/test/chat/assistant_turn_test.dart)覆盖选择器打开时加载历史。[链接与文件回归](../../app/test/share/share_panel_test.dart)验证补页后同一回复仍可使用原链接，切换回复后不会复用该链接，导出文件只包含选中的回复。

`rows` 只读投影已带上用户消息的请求编号、工具实际派发序号、手机任务编号、已记录的审批结果、工具失败摘要、通知详情及发送方会话编号。工具编号重复时，派发序号仍区分两次调用。错误和通知只传显示所需字段，正文和详情分别受截断上限及总窗口预算约束。原始错误对象、工具私有元数据和可执行的审批请求不进入行投影。旧格式缺省字段可继续解码。

[用户附件回归](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionRowsTest.kt)覆盖图片和文件的 64 位字节数、缺省和空值。单行共用 64 个附件和 60,000 个 UTF-16 单元的上限。超过任一上限时保留正文，省略整组附件并标记 `attachmentsTruncated`。附件路径、原始对象和二进制内容不进入投影。

[工具和通知回归](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionToolRowsTest.kt)检查文本分片拼接、重复调用编号、迟到结果和审批归属。工具结果只拼接文本分片。正文和结果在 60,000 个 UTF-16 单元内预留截断标记，截断点遇到代理对时保留完整字符，两个代理分属不同文本分片时也适用。

这部分覆盖 Kotlin 到 Dart 的行数据契约。主界面仍通过事件日志合并工具、通知和附件，实时审批仍由 Dart 宿主请求处理。
