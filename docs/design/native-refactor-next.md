# DSH Pocket 原生重构接手指南

> 历史交接：伙伴、宠物、酒馆和创意工坊已移除；蜂巢跨设备 Agent 与房间 UI 保留。下文相关实现与验收记录仅供追溯。

## 2026-12-19 · 只读订阅开发分支

**正式包与本节代码的边界**　[2.3.4+12191510](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.4%2B12191510) 对应主线 `ad9bdca`。以下内容在 `feature/dsghw-native-follow` 分支（传输层 `152c44b`，Android 生命周期 `e8dac1e`，隔离探针 `063b734`），不在该安装包中。整体架构见下节。

- [SessionMux](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionMux.kt) 负责一条物理连接的只读协议。连接拥有者发送一次 `opening`，收到 `$events` 的 ready 后才为每个 [SessionWatch](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionWatch.kt) 打开 `session/follow`。同一会话的子任务路由在重连和翻页时保持不变。一次订阅出错或被取消，其他会话仍可读取。
- [SessionWire](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionWire.kt) 生成订阅、取消、历史请求。[SessionPageReply](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionPageReply.kt) 校验请求编号和响应。补历史时每个会话最多暂存 512 帧，超限后重新同步。补齐后若暂存区出现跳号，先按 `Stop.publish` 展示已通过校验的部分。
- 连接失效要先调用旧 mux 的 `close()`，消费所有停止动作，包括取消每条在途 HTTP 请求，再将会话附着到新连接。旧连接上的回复不可转交新 mux。所有回调按顺序处理。不要记录真实会话正文。
- 原生订阅在发布快照前核对声明的会话 ID、游标和记录窗口。非空窗口必须连续并结束于快照游标。若窗口内部缺失记录，只让对应订阅重新同步，保留原有历史和流修订号。窗口之前的缺口仍通过分页补齐。
- [SessionTransport](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt) 使用 OkHttp 连接同一宿主挂载路径下的 WebSocket 和历史 HTTP 端点。构造时传入与该宿主匹配的 Cookie 请求头。握手或补页收到 401、403 后暂停整个连接，回调调用方，等待调用方通过 `resume` 提供新凭据。补页遇到 HTTP 408、429 或服务端临时错误时退避重试。明确拒绝时只停止对应订阅。重定向关闭，明文仅用于回环。
- 连接和首张快照分别有 15 秒期限。重试随机退避，最长 10 秒。单个会话被拒绝或同类失败连续 6 次会停止并回调，其他会话继续。收到有效快照后清除普通失败计数，后续连续帧通过才清除丢帧重试计数。WebSocket 读线程最多排队 32 条待处理文本帧，历史补齐时另按会话限量。回调在串行后台线程执行，界面需复制所需状态后再切到主线程。
- 本地 Kotlin 172 项（含生命周期宿主 15 项）、Flutter 探针三份 12 项、跨端草稿桥 33 项通过。回放桥驱动 8 组 267 帧，网络测试使用真实回环连接与临时数据。未使用个人主机或真实会话。
- **Android 生命周期已接隔离探针，下一步真机验收。** [SessionOwner](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt) 管理主机代次、前后台、鉴权暂停与销毁，发布双层门控；[离线探针](../../app/integration_test/support/native_session_probe.dart)用合成回环主机驱动只读订阅并显示计数。独立复核无阻断，建议项已修。按[原生会话迁移验收清单](native-session-coverage.md)在真机复核前后台、切主机、关闭与重新登录，再记录性能对照。传输层尚未接入正式聊天，未接管登录、SSH 转发、中继、发送、审批或提问。

## 2026-12-19 · 2.3.4 架构与交接

**继续开发先读[最新交接](native-handoff-2026-12-19.md)。** 下文记录 2.3.4 发布时的状态。发布后原生传输已在独立分支完成回环验证。

**Pocket 仍是 Flutter 主应用，Android 系统集成和部分高频操作已由 Kotlin 执行。** 下面按正式包的执行路径划分。回放验证表示已有 Kotlin 实现和测试，线上控制权仍在 Dart。服务端 DSH 与 Agent Host 保持独立，客户端原生化无需同时重写服务端。

| 层次 | 当前 Android 原生职责 | 仍在 Dart、Flutter 或宿主的职责 |
| --- | --- | --- |
| 本机引擎与系统服务 | [DshProcess](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/DshProcess.kt) 使用 Kotlin 生成启动计划、启动进程并探测就绪。文件授权、通知、后台服务、APK 安装和部分音视频能力也在 Android | 安装引导、引擎状态与界面调度、更新查询和下载仍有 Dart 逻辑。DSH 和 Agent Host 在运行时执行 |
| 连接与传输 | Android 维持远程后台服务 | [SSH](../../app/lib/remote/ssh/ssh_transport.dart)、[多路复用传输](../../packages/dsh_client/lib/src/carrier.dart)、连接代次、鉴权恢复和断线重试由 Dart 负责 |
| 主会话数据 | Android 后台合并部分长快照和实时分片。Kotlin 已有 [SessionFollow](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionFollow.kt)、协议解析和消息状态实现，完整链路用于回放验证 | 正式包仍由 [Dart 订阅](../../packages/dsh_client/lib/src/session_api.dart) 请求快照与历史，处理重连，交给 [ChatController](../../app/lib/state/chat_state.dart) 和 Dart ChatTranscript。发送、取消、工具、审批和提问仍走现有路径 |
| 外部 Agent 与蜂群 | 模型长列表、蜂群画布、部分凭据导入 | [Agent 会话](../../app/lib/state/agent_backend_state.dart)、[蜂群状态](../../app/lib/state/hive_state.dart)、消息与审批在 Dart。渠道、ACP 进程和任务在宿主 |
| 应用与页面 | 独立阅读窗口、部分日志和输出、性能和引擎面板等 [Kotlin 组件](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui) | [应用根](../../app/lib/app.dart)、[主导航](../../app/lib/ui/shell/home_shell.dart)、[聊天列表](../../app/lib/ui/chat/chat_list.dart)、输入框、设置、渠道、文件浏览、终端和插件等页面仍以 Flutter 为主。独立阅读窗口与主聊天列表是两个入口 |

### 底层先行

1. 本轮在 Kotlin 增加单会话订阅代次、首帧检查、持久序号去重、流修订号校验和多页历史补齐。新连接使旧代次失效。收到 HISTORY 后暂停读帧，按当前请求对象回填历史，补齐后再发布快照。只有回放桥调用完整状态机。8 组脱敏样本 267 帧已逐帧对照 Dart 的行键、正文、思考、流式与中断标志及工具结果。
2. 下一步接隔离传输，验证首连、断线、鉴权恢复、历史请求取消与前后台切换。先只读，在相同输入下核对游标、工具和审批状态。正式连接保持单一订阅，禁止重复发送、审批或调用工具。
3. 依次迁移主会话历史与状态、发送与审批、外部 Agent 和蜂群客户端。再切换主时间线及其余页面。真机需测首段显示时间、长回复帧耗时、断线恢复与旧会话隔离。回放通过不能替代真机验收。

### 2.3.4 装机检查

- 从 [正式发布页](https://github.com/KouzakiUmi/dsh-pocket/releases/latest) 核对版本和签名 APK，源码版本 `2.3.4+1`，正式构建号由 CI 生成。以 [发行说明](../../RELEASE_NOTES.md) 为准。下面旧版本的任务与状态仅供追溯。
- 对支持思考的自定义模型，从「思考深度 → Pi 思考模型」核对勾选并保存。无需预先开聊，重开设置后应能选择高档。用测试渠道核对首发实际模型与档位。保留未勾选、同名跨渠道和旧会话回归。
- 模型搜索由主会话、Agent 和蜂群共享。1000 项样本中从 “model 99” 追加到 “model 999” 只扫描原有 11 项。清空搜索恢复全量，原生增量拒绝错误的基线版本。

## 2026-12-19 · 2.3.3 发布交接

本次将第六轮、第七轮和最后的空目录修复合入 `main`。发布前基线为 `0cec132`，集成分支为 `feature/dsghw-transcript`。下一轮从更新后的 `main` 建独立工作树。下面各轮记录中的开发分支和发布状态仅供追溯。

- 核对[主线发布工作流](https://github.com/KouzakiUmi/dsh-pocket/actions/workflows/pocket.yml?query=branch%3Amain)与[正式发布页](https://github.com/KouzakiUmi/dsh-pocket/releases/latest)的提交。源码版本为 `2.3.3+1`，构建号由 CI 生成。安装包名为 `dsh-pocket-2.3.3-arm64.apk`。升级说明见[发行说明](../../RELEASE_NOTES.md)。
- 空白 Pi 会话使用当前渠道允许的目录，不能从已失效的默认值补回最后一个模型或旧思考档位。保留设置页的清空入口。已有会话不能通过新设置凭空添加当前进程未提供的选项。
- 优先验证 Pi 卸载后重新检测与界面重装、取消最后一项、首次发送和蜂群新建成员。使用临时渠道核对上游收到的模型和思考参数，不记录凭据或聊天内容。客户端与远端宿主需分别更新，设备安装由用户操作。
- 性能回归继续使用隔离回放和长目录搜索。模拟通道验证了重建与传输次数，仍需在同一设备测量帧耗时和手势响应。

## 2026-12-19 · dsghw 第七轮

继续使用本地分支 `feature/dsghw-transcript`。本轮从 `961a914` 开始，第七轮集成代码为 `eceb8ff`，收尾修复为 `635aeff`。请取分支最新提交以包含渠道界面测试与 CI 更新。这两轮改动纳入 2.3.3，客户端和远端宿主需要配套更新。

- **首次选择。** `PiChannelModels.forNewChat` 保留仍可用的已学习模型，再补齐已启用的 Pocket 自定义端点。设置页和空白会话共享 `piDefaultModelsProvider`。内置登录的模型依赖 Pi 实际提供的目录。已有会话只过滤实时目录，不能凭新渠道配置给旧进程添加可选项。首次保存模型时不需要先发送消息。立即发送时等同一主机、同一 Agent 的偏好写入完成。
- **蜂群新成员。** 两份 `hub.js` 在会话创建队列外核对 Pi 的模型和思考深度。未确认前拒绝投递，失败时只关闭这次新建的实例。恢复已有会话不重设默认值。保持 `agent-peer-pi-pending.test.mjs` 的同键重开与跨 Agent 并发测试。
- **原生列表。** `NativeModelList` 每个原生视图最多保留一个在途请求。搜索变化立即废弃旧点击，后续增量以最后确认的版本作为 `baseRevision`，版本号可能跳跃。1000 个选项的模拟通道在首次回包前连续过滤 20 次，只传一次完整目录和一次最终可见行索引。此结果不代表真机帧率。
- **验证。** Node 190 项、Flutter 145 项、Kotlin 109 项通过，Dart 静态分析与原生模块调试构建通过。Flutter 包含 6 项模型面板截图对照。仓库未跟踪基准图片，本轮用独立工作树在 `961a914` 生成对照图，再以相同字体和 Flutter 环境运行新版测试。不要在待测版本上直接更新基准。
- **收尾复核。** 将默认模型换到未标记为支持思考的 Pocket 自定义端点时，在同一次偏好写入中清除不兼容的思考深度。保留显式关闭，内置登录和独立服务商继续使用自身能力。若某个既有模型的渠道配置后来改变，仍需手动核对默认值，不自动改投另一个模型。
- **集成验证。** 宿主 292 项和客户端 153 项通过。Flutter 首轮 439 项通过，14 项跨端用例缺少 JVM 测试类。按 CI 的 `-PdraftFlutterJar` 参数重新构建并生成 `draftBridgeClasspath` 后，包含这 14 项、Pi 默认值及并发回归的 69 项复测通过。另有渠道页面 19 项通过，包含只改备注时保留思考模型的检查。宿主测试若在 Root 版终端运行，测试子进程需去掉继承的 `DSH_ROOT_NO_COMPANION`，让普通版与 Root 版分别设置各自环境。
- **待真机验收。** 在测试主机上用从未开过会话的 Pi 自定义渠道，选择模型后立即发送，核对上游的模型与思考档位。改选不提供思考档位的模型时可在设置中清空旧的默认思考深度。用隔离蜂群确认失败配置不会发送首条消息，再测 Android 搜索、快速关闭重开和旧行点击。设备安装由用户操作。

## 2026-12-19 · dsghw 第六轮

### 当前进度

从本地分支 `feature/dsghw-transcript` 继续，首批集成代码为 `ce04a73`，请取分支最新提交以包含后续网关思考参数修复。基线为 `main` 的 `0cec132`。本轮改动纳入 2.3.3。[2.3.2+12190815](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.2%2B12190815) 和[对应工作流](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50413916903) 仅供核对上一版。

- Pi 自定义渠道的模型范围由 `app/lib/state/pi_channel_models.dart` 和宿主 `channels.js` 共同约束。按提供商与完整 ID 匹配，保留 ID 内部的斜杠。旧会话仍可能报告已移除的当前模型，选择器提示重新确认，宿主同时拦截过期切换和提交。旧版宿主不具备该保护。
- `agent_backend_state.dart` 在首次提交前核对默认模型和思考档位，切换等待期间发送也会等待确认。自定义渠道可通过 `piReasoningModels` 逐个声明思考支持。网关推理和 token 计数优先使用 Pi 明确选择的目录模型，避免分档别名覆盖。协议转换到 OpenAI Chat 时要用当前候选渠道的 `piReasoningModels` 和映射后的 `targetModel` 判断是否传递 `reasoning_effort`。隔离回环复现了主渠道返回 503、备用渠道更换模型后该参数丢失的问题，修复后验证了勾选与未勾选两种请求体。
- Agent 详情区分尚未检测、未安装和已安装。禁用项可手动重检，保留启用偏好。修改 `agent-uninstall.js` 时要同步核对标准与 Direct 两个安装目录的包名、版本、实际路径和链接目标。不要清除登录、渠道或会话目录。两份运行时的共享文件保持一致。
- Kotlin `LiveChatItems` 复用历史前缀。Dart `AgentItemsView.firstChangedIndex`、`AgentItemFilter` 和 `ChatRowsCache` 复用可见行映射，覆盖隐藏行、插话和换会话。600 条历史追加 20 次的组件测试中，历史行重建与行列表重新推导均为 0。

### 已验证与待验收

本地 Kotlin 109 项、Dart 客户端 109 项、Flutter 138 项、Node 151 项通过。修改的 Dart 源码与测试静态分析通过。已运行 Kotlin 调试构建与跨端草稿桥接测试。Pi 1.10.0 与 pi-acp 0.0.36 在隔离回环服务中验证了模型切换和思考参数。该结果不代表用户上游的实际路由。

1. 更新客户端与宿主后，在测试环境检验 Pi 仅剩一个命令时的重新检测、修复及卸载。确认未安装时没有启用开关或使用按钮，安装完成后可手动启用。设备安装由用户操作。
2. 同一自定义渠道保留 A、取消 B，分别查看 Agent 新对话默认值与已打开的 Pi 会话。B 应不可选，旧会话若仍在 B 上应拦截发送。改选 A，确认独立登录的同名模型仍在正确的服务商下。
3. 在「高级配置 → Pi 思考模型」标记支持思考的模型，保存后新建会话。核对默认值、会话内切换、思考档位及服务端收到的模型与思考参数。不要将密钥、请求正文或私有日志写入仓库。若模型只支持关闭，取消相应的默认思考深度。

## 2026-12-19 · dsghw 第五轮

### 2.3.2 交接与装机验收

**下次开发从更新后的 `main` 新建独立工作树。** 2.3.1 的主线起点为 `0418bca`，本轮集成分支为 `feature/dsghw-reader-search`，第五轮基线为 `e99f3e3`，阅读器代码为 `dac29ce`，离线回放为 `48d1797`。下面旧轮次中的分支起点和构建状态仅作历史记录。

[主线工作流](https://github.com/KouzakiUmi/dsh-pocket/actions/workflows/pocket.yml?query=branch%3Amain) 在推送主线后执行验证和构建，两项通过才会正式签名、发布并生成可选增量包。按提交核对工作流、标签和[正式发布页](https://github.com/KouzakiUmi/dsh-pocket/releases/latest)。发布说明使用根目录 [RELEASE_NOTES.md](../../RELEASE_NOTES.md)。源码版本为 `2.3.2+1`，正式版后缀由 CI 按构建分钟生成。安装时确认发布标题以 `DSH Pocket 2.3.2+` 开头，选择 `dsh-pocket-2.3.2-arm64.apk`。先保存任务并备份，覆盖安装后等待引擎完成更新。遇到签名冲突或版本降级提示请保留原应用和数据。远端宿主需要单独更新。

真机验收建议使用测试会话，记录版本、主机类型、操作顺序和实际结果。以下项目尚待实机验证。

1. 分别在 OpenCode 和 Pi 的活跃会话切换模型。等待时关闭面板，确认聊天界面可以点按，重开后进度仍在，完成后核对当前模型。若超时，在同一会话重试。切换和回读各有自己的 12 秒客户端应答超时。
2. 设置 Pi 新对话默认模型并保存，退出设置再进入确认。新开会话，核对宿主实际报告的模型。已有会话保留自身选择。
3. 在临时蜂群中让两位成员分别运行独立任务，在其中一位的对话面板停止回复。确认另一位仍在工作，原任务回到列表，指定成员的任务未被其他人接走。另测房间的“全部停止”。
4. 在 Android 原生阅读窗口搜索流式回复中的词，滚离底部后清空搜索，检查阅读位置、引用选择和手动滚动。重连长回复后检查正文与思考无重复，审批或停止后无迟到的草稿。

### 搜索与缓存

- [NativeChatSearch](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeChatSearch.kt) 按当前搜索词保存每个行对象的匹配结果。同文消息分别处理。只有作者不变、旧正文确为新正文前缀时才复用旧命中，旧内容未命中时从接缝前最多「关键词长度减一」个 UTF-16 码元起查。仍要检查前缀，不能把查找范围的缩减当作总耗时比例。重写、改名、查询变化及中间行更新均有对照测试。
- 原生窗口丢头和换尾同时发生时，核对保留段的对象身份，移除旧头部和旧草稿的匹配状态，补查新尾部。命中行未变时保留显示列表。若清空搜索与消息更新同帧到达，使用用户此前看到的结果定位，避免列表滑动导致锚点偏到下一行。
- [Flutter 投影](../../app/lib/ui/chat/native_chat_projection.dart) 优先保留可见消息的缓存，再用剩余位置保存空投影。保留 512 项和 1,048,576 个 UTF-16 码元的缓存预算，原有脱敏、弱引用、会话清理和窗口限制不变。没有改平台通道协议。
- [查找范围测试](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeChatSearchTest.kt) 在 15000 个字符后分段追加「日本🌱eND」，追加后的四次关键词查找范围依次为 7、9、8、7 个 UTF-16 码元，命中后再次追加无需查找。固定种子另对照 250 步窗口更新与查询变更，逐行核对身份和顺序。

### 验证与下一步

本地通过 105 项 Kotlin 单元测试、93 项 Flutter 测试和 56 项房间、权限与 ACP 运行时测试。变更的 Dart 文件静态分析、原生模块和离线调试包构建通过。两项引用截图测试使用改动前的 e99f3e3 生成四张临时基准图，比对一致，未提交这些图。ADB 无在线设备，尚无真机性能结论。

按下文准备字体与依赖后，在根目录重点复测。单独的引用卡片截图测试在仓库内无基准图，不能直接运行并假定其结果可用。

```bash
(cd native && ./gradlew --max-workers=2 testDebugUnitTest assembleDebug)
(
  cd app
  export DSH_TEST_FONT_DIR="$(mktemp -d)"
  for weight in Light Regular Bold; do
    cp assets/fonts/NotoSansSC-VF.ttf "$DSH_TEST_FONT_DIR/NotoSansCJK-$weight.ttc"
  done
  flutter test --no-pub --concurrency=2 -r expanded test/chat/native_chat_projection_test.dart \
    test/chat/native_chat_reader_test.dart test/chat/session_quote_scope_test.dart \
    test/agents/android_session_probe_test.dart
)
```

[离线测试入口](../../app/integration_test/android_session_probe.dart) 保留模拟 OpenCode、Pi 和分片测量，新增「回放 500 条消息，搜索『春风』」。每 250 毫秒追加一个字，每四次更新一起移除旧行、提交上一条并开始新草稿，最多 240 次，关闭窗口即停止。建议手动滚离底部，搜索「春风」，在列表滑动时清空查询，核对同一条消息与顶部偏移。该入口使用合成文本，构建命令沿用第四轮。下一步需在 Android 实机核对列表锚点、文本选择、输入法和模型面板触控。

本轮本地离线包位于集成工作树的 `app/build/app/outputs/flutter-apk/app-arm64-debug.apk`。已核对 `io.github.kouzakiumi.dsh_pocket.rootdev`、arm64、V2 调试签名和回放入口。该包版本名为 `1.0`，未捆绑运行时，仅供隔离调试。SHA-256 为 `c0989beed3f8126b2faabf7c7966ad0a8f7d97841c48662c870827df3925db80`。

---

## 2026-12-19 · dsghw 第四轮（历史）

**从本地分支 `feature/dsghw-measure` 建独立工作树。** 本轮工作树 `../pocket-dsghw-measure`，基线 `65e2eb2`，代码检查点 `868c2a5`。未推送或发布。以下旧轮次的起点和验证数字仅供追溯。

### 流式合并

[NativeLiveDraft](../../app/lib/state/native_live_draft.dart) 现在等到下一个微任务才开始编码，先核对待合并批次是否仍然有效。当前同步调用中已经刷新、取消、换块或替换的批次不发请求。同批后续分片仍按原始顺序追加，只取前 64 片参与合并。保留第一片直写、32 毫秒刷新和原有回退。

本地使用 [JVM 测量入口](../../app/test/chat/live_draft_probe_test.dart) 重放相同的合成输入。每组预热 10 次，再交替执行两条路径 40 次，核对完整正文、行键和生成状态。下表的立即刷新代表同一次同步调用内执行 flush。调用次数含预热，合并命中只计正式样本。

| 输入 | 修改前调用 | 修改后调用 | 修改后命中 |
| --- | ---: | ---: | ---: |
| 8 或 64 片，立即刷新（每组） | 0 | 0 | 0/40 |
| 65、128 或 256 片，立即刷新（每组） | 50 | 0 | 0/40 |
| 65 或 128 片，32 毫秒后刷新（每组） | 50 | 50 | 40/40 |

本地一次修改后的独立测量中，64 片往返中位数 970 微秒，第 95 百分位 1208 微秒。65 片、32 毫秒场景的同步处理时间中位数为 Dart 直接写入 48 微秒、走桥接 610 微秒。同步时间只计写入、发起调用和发布，不含刻意等待或异步回包处理。桥接使用 Flutter 测试引擎、真实编解码器及 Kotlin 插件，包含 JVM 进程间标准输入输出和 Base64 开销。当前数据不能说明 Android 真机更快。仓库 8 份 follow 样本的实时正文和思考连续段都短于 65 片，不能用重连快照的长段推断实时命中率。先保留原门槛。

### 复测与下一步

按第一轮命令生成 JVM classpath 并准备字体。在 app 目录执行以下重点测试。

```bash
export DSH_DRAFT_CLASSPATH="$(cat ../native/build/draft-bridge.classpath)"
test -n "$DSH_DRAFT_CLASSPATH" || exit 1
flutter test --no-pub --concurrency=2 -r expanded test/chat/live_draft_probe_test.dart \
  test/chat/native_live_draft_test.dart test/chat/native_draft_bridge_test.dart \
  test/chat/native_draft_replay_test.dart test/agents/android_session_probe_test.dart \
  test/agents/agent_model_reopen_test.dart test/agents/session_model_picker_test.dart
```

[Android 手动测试入口](../../app/integration_test/android_session_probe.dart) 使用真实单聊控制器、模型面板和注册的原生插件，以内存里的模拟宿主代替 Agent。用空白测试设备及独立调试包，不要覆盖已有测试数据。原生 MainActivity 在 Dart 入口之前就会检查本安装的运行时自动启动设置。以下构建命令从仓库根目录运行。

```bash
tooling/build-apk.sh --debug -f arm64 -t integration_test/android_session_probe.dart -- --dart-define=DSH_FRAME_PROBE=true
```

- 选择模拟 OpenCode 或 Pi，搜索 `model-1` 并选择 `model-11`。在写入和回读各 3 秒的等待期间关闭重开，检查键盘、关闭键、返回、列表滚动和请求计数。再验证拒绝、无应答和重试。此入口不检查真实 Agent 的模型服务。
- 点击「测量分片合并」查看 JSON 对照。日志前缀为 `DSH_DRAFT_PROBE`，帧诊断为 `DSH_FRAME_PROBE`。调试构建适合查手势和流程，正式性能结论需在独立的 profile 构建及目标设备上复测。

本地通过 96 项 Kotlin 测试、88 项 Flutter 测试（含 JVM 对照与测量）、变更文件静态分析、原生模块构建以及 Android arm64 离线调试包构建。上面两段命令是复测入口。本次 APK 由本地 Gradle 离线构建，未运行 GitHub Actions。ADB 无在线设备，本地没有可用模拟器。尚未验证 Android 实际触控、实际模型或真机性能。

本轮工作树内的测试包位于 `app/build/app/outputs/flutter-apk/app-arm64-debug.apk`。核验包名 `io.github.kouzakiumi.dsh_pocket.rootdev`、V2 调试签名和离线入口。Gradle 直接构建的版本名为 `1.0`，没有捆绑运行时，不能替代正式包。该文件仅在本地构建目录，后续构建可能覆盖。SHA-256 为 `20cf4ecf36b4a8e35dde3c2d5627d0ee91dec79c2465194cca9628bec39132c8`。

---

## 2026-12-19 · dsghw 第三轮（历史）

**从本地分支 `feature/dsghw-picker` 新建工作树继续。** 本轮工作树 `../pocket-dsghw-picker`，基线 `8130808`，代码检查点 `b145518`。未推送或发布。原主工作树的未跟踪文档保持原样。下列前两轮是历史记录。

- [单聊](../../app/lib/state/agent_backend_state.dart) 在控制器内记录当前连接和会话代次的请求。切换模型、回读、刷新和切换思考深度互斥。相同动作复用请求，等待时的其他选择不排队。旧会话的回包不能清掉新会话的请求。新对话的默认值保存仍走原路径。
- [蜂群](../../app/lib/ui/hive/hive_model_sheet.dart) 以客户端、节点、会话键区分正在处理的请求。重开面板会复用旧的显示选项和未完成的请求。请求结束即移除，之后重开会再次查询。仍使用临时通道，不接管成员的消息订阅。
- [两种面板](../../app/lib/ui/chat/session_model_picker.dart) 的标题和关闭键固定在滚动区域上方，保留拖动和系统返回。关闭面板不会取消已发送的请求。切换与回读分别计时，12 秒是单次应答超时，非整个操作的耗时上限。
- 修复前，模拟宿主在首个切换尚未结束时收到了相同选择两次和另一选择一次。修复后同一时段只收到一次，结束后可以再次切换。新增面板重开测试已加入 CI。

### 重点复测

按下方第一轮准备 Flutter 依赖、生成本地化文件和字体，运行以下命令。无需启动真实 Agent。

```bash
(
  cd app
  export DSH_TEST_FONT_DIR="$(mktemp -d)"
  for weight in Light Regular Bold; do
    cp assets/fonts/NotoSansSC-VF.ttf "$DSH_TEST_FONT_DIR/NotoSansCJK-$weight.ttc"
  done
  flutter test --no-pub --concurrency=2 -r expanded test/agents/agent_model_reopen_test.dart \
    test/agents/agent_permissions_state_test.dart test/agents/session_model_picker_test.dart \
    test/hive/hive_session_model_test.dart
)
(cd packages/dsh_client && dart test test/agent_backend_ops_test.dart test/agent_feeds_test.dart test/agent_transcript_test.dart)
```

本轮本地通过 82 项 Flutter 测试和 83 项 Dart 客户端测试，变更文件静态分析及 `git diff --check` 通过。上述命令为重点复测子集。AndroidView 通道和键盘布局由测试模拟。未运行 GitHub Actions、完整 APK 构建或 Android 真机触控验证。

**下一步** 在隔离的 Android 会话用 OpenCode 和 Pi 长列表，搜索后切换，分别在等待写入和回读时用关闭键、系统返回退出，再重开并等待结果。观察输入法、原生列表滚动、超时重试和接下来首条消息的实际模型。若仍无法点按，同时采集 Flutter 帧时序和 Android 主线程记录。实时分片的真机性能对照仍待进行。

---

## 2026-12-19 · dsghw 第二轮（历史）

**继续开发从本地分支 `feature/dsghw-live` 新建工作树。** 本轮工作树为 `../pocket-dsghw-live`，基线为第一轮的 `24ed249`，代码检查点为 `5d6f95d`。未推送或发布，主线和 2.3.1 安装包保持原样。以下旧轮次的分支与测试数字仅供追溯。

### 改动和边界

- [主会话](../../app/lib/state/chat_state.dart) 的 Android 非静默订阅使用 [NativeLiveDraft](../../app/lib/state/native_live_draft.dart)。首片立即交给 ChatTranscript，只有接受首片后，同一回复、同块、同类型且修订和索引均连续的后续 64 片才尝试合并。Kotlin 只收到类型、局部编号和文字。Dart 按 UTF-16 校验，使用批末索引、修订和时间。订阅游标、用量、首字和速度统计仍看每个原始事件。
- 缓存至多 128 片、256000 个 UTF-16 码元。原有 32 毫秒刷新、换块、审批、工具、结束、重同步或销毁都会先同步处理缓存。结果未就绪或校验失败时按原顺序处理。500 毫秒是本地请求占用的上限，界面无需等待。上一批仍在处理时，新批可直接走原始路径。快照继续复用同一插件。
- [配置请求](../../packages/dsh_client/lib/src/agent_backends_api.dart) 的能力查询、模型、权限模式和思考深度各自使用 12 秒应答超时。切换模型后回读是另一个请求。超时无法证明后端取消了操作。[单聊控制器](../../app/lib/state/agent_backend_state.dart) 按连接、会话键和代次筛掉过期配置回包。回归测试在修复前复现旧会话回包将新会话的 medium 改成 high，修复后验证旧会话的 not-live 也不会休眠新会话。

### 验证与接续

本地通过 Kotlin 96 项、Dart 客户端 184 项、Flutter 126 项（含 13 项 JVM 联调），共 406 项。原生模块 `assembleDebug`、变更 Dart 文件静态分析与 `git diff --check` 通过。CI 已加入实时分片测试。未运行 GitHub Actions 或完整 APK 构建。按第一轮的 Gradle 命令生成 JVM classpath，再在项目根目录复测本轮重点用例。

```bash
(
  cd packages/dsh_client
  dart test test/agent_backend_ops_test.dart test/session_watch_prepare_stream_test.dart \
    test/watch_generation_recovery_test.dart test/transcript*.dart
)
(
  cd app
  export DSH_DRAFT_CLASSPATH="$(cat ../native/build/draft-bridge.classpath)"
  test -n "$DSH_DRAFT_CLASSPATH" || exit 1
  export DSH_TEST_FONT_DIR="$(mktemp -d)"
  for weight in Light Regular Bold; do
    cp assets/fonts/NotoSansSC-VF.ttf "$DSH_TEST_FONT_DIR/NotoSansCJK-$weight.ttc"
  done
  flutter test --no-pub --concurrency=2 -r expanded test/chat/native_live_draft_test.dart \
    test/chat/native_draft_replay_test.dart test/chat/native_draft_bridge_test.dart \
    test/chat/stream_rebuild_guard_test.dart test/state/run_pulse*test.dart \
    test/agents/agent_permissions_state_test.dart test/hive/hive_session_model_test.dart
)
```

下一步在隔离的 Android 会话上对照原始路径，测量典型输出的合并命中率、通道开销和帧耗时。当前测试确认顺序及回退，尚无真机提速数据。继续检查 OpenCode 和 Pi 的单聊、蜂群长列表，尤其是切换中关闭再立即重开、重复选择、返回和拖动。新面板有独立忙碌状态，上一请求可能仍在执行。尚未真机复现整页无法点按。

---

## 2026-12-19 · dsghw 第一轮（历史）

本轮在独立工作树 `../pocket-dsghw-codex` 的本地分支 `feature/dsghw-reader` 开发。基线为已核对远端的 `handoff/ep8rr-draft`（`63e75b2`），代码检查点为 `2c355c9`。继续开发请从该本地功能分支建工作树。没有推送或发布。原主工作树中的 `docs/design/pocket-android-performance.md` 仍是未跟踪文件。下方 ep8rr 记录中的起点、待办和测试数字只描述上轮。

- **蜂群成员停止。** 两份 `lib/agents/rooms.js` 的 `ended` 原先在一个成员停止时调用全房 `#pause`。现在单独记录停止的席位，退出自动派单与收尾选择，直到用户再次发言或调整任务。仅将该席位的进行中任务退回列表，保留专属指派和待答问题。房间级 `room-stop` 保留原行为。覆盖普通任务转接、专属任务、全房暂停及重启恢复。
- **模型切换。** 已复现默认值与目录并发保存时丢失选择、首次目录缺失时未下发默认模型。每个主机和 Agent 的写入按顺序执行，ACP 新会话在目录缺失所选项时多查询一次。单聊与蜂群切换后回读。ACP 配置请求等待 10 秒后移除本地等待项，客户端模型 RPC 的应答超时为 12 秒。超时不会杀死进程，无法保证后端未执行操作。更新运行时依赖时，核对两份 vendor 与 manifest，保留已有 AGY、Codex 补丁及 `pocket-acp-timeout`。
- **界面。** 禁用的 Android 模型列表让外层面板接收拖动，等待时有关闭键。隔离配置中的 OpenCode 1.19.6 和 Pi 1.10.0（pi-acp 0.0.36）均能切换测试模型。还没有在真机复现整页无法点按。请在单聊和蜂群分别验证搜索后选择、响应超时、返回、关闭后重开和再次切换。确认新会话首条消息的实际模型，避免使用生产会话。旧远端宿主需要同步升级。
- **原生阅读。** `dropAndReplace` 在一次滑窗中移除旧头部和原末行。只在保留行身份全部匹配时复用中段，其他情况沿用普通拼接。搜索、跳顶、用户拖动和关闭会取消待执行的滚动。
- **重连草稿。** [跨端测试](../../app/test/chat/native_draft_bridge_test.dart) 通过 [JVM 测试信使](../../tooling/draft-replay/DraftBridge.java) 调用真实 Flutter 编解码器与 Android 插件。重连样本 130 帧逐帧核对行键、正文、思考、流式状态、中断标记、工具状态、审批结果和输出。主聊天实时分片仍由 Dart 处理。下一步补齐实时分片重复、修订跳变和落库顺序的跨端对照，再评估是否批量迁移。

### 本轮复测

按下文第 4 节准备好开发环境后，在根目录运行。只在提供 Flutter embedding 时才编译跨端测试入口。普通独立 Kotlin 构建不依赖 Flutter。

```bash
set -e
flutter precache --android
(
  cd native
  mkdir -p .gradle/test-tmp
  export JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$(pwd -P)/.gradle/test-tmp"
  ./gradlew --max-workers=2 -PdraftFlutterJar="$FLUTTER_ROOT/bin/cache/artifacts/engine/android-arm64/flutter.jar" \
    testDebugUnitTest assembleDebug draftBridgeClasspath
)
(
  cd app
  export DSH_DRAFT_CLASSPATH="$(cat ../native/build/draft-bridge.classpath)"
  test -n "$DSH_DRAFT_CLASSPATH"
  export DSH_TEST_FONT_DIR="$(mktemp -d)"
  for weight in Light Regular Bold; do
    cp assets/fonts/NotoSansSC-VF.ttf "$DSH_TEST_FONT_DIR/NotoSansCJK-$weight.ttc"
  done
  flutter test --no-pub --concurrency=2 -r expanded test/chat/native_draft_bridge_test.dart \
    test/chat/native_chat_reader_test.dart test/agents/agent_permissions_state_test.dart \
    test/agents/session_model_picker_test.dart test/hive/hive_session_model_test.dart
)
(cd packages/dsh_client && dart test test/agent_backend_ops_test.dart)
node --test runtime/tests/pocket-acp-model.test.mjs runtime/tests/pocket-agy-model.test.mjs runtime/tests/agent-rooms.test.mjs
```

本地最终回归通过 96 项 Kotlin 单测及 `assembleDebug`、117 项 Flutter 测试（含 7 项 JVM 联调）、107 项 Dart 客户端测试、249 项 Node 测试。改动的 Dart 文件静态分析通过。上方命令是重点复测子集。未运行 GitHub Actions、完整 APK 构建、Android 触摸调度或真机性能对照。

---

## 历史交接 · ep8rr

更新于 2026-12-19（北京时间） · 房间 `room/ep8rr` · 上轮 18 项任务均已完成

**从 `handoff/ep8rr-draft` 建独立工作树。** 已验证的最新代码是 `201c457`，交接分支在它之上只补了文档。建议下一轮先把重连草稿的跨端测试纳入仓库，再用同一组事件验证实时回复的 Kotlin 处理。应用更新面板的延迟排查已暂停。

## 1. 先确认版本

| 位置 | 已有内容 | 验证范围 |
| --- | --- | --- |
| [正式版 2.3.1+12190522](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.1%2B12190522) · `main` 在交接时为 `0418bca` | 会话、蜂群和新对话的模型选择，原生列表、阅读搜索、日志筛选、长输出和引擎启动调整 | [主线五项作业通过](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50390611466)，含签名、发布和增量包 |
| [重连检查点 `c33a20c`](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50392326326) | Android 主会话恢复长回复时，Kotlin 合并符合条件的正文和思考分片 | 验证和临时 APK 构建通过。临时包不能覆盖正式版 |
| [最新代码 `201c457`](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50394308194) · `ci/pocket-verify-201c457` | 包含前两行代码，另修复默认思考深度失效后点选推荐档位不能保存的问题，更新设置回归用例 | 同一提交第 2 次验证通过。该提交尚未构建完整 APK，也未发布 |

**不要从旧交接记录中的 `c31ada8`、`2b6bafe` 或 `7e92cae` 重新拼分支。** 这些改动已在正式版中。先前的 [分轮记录](native-handoff-2026-12-19.md) 保留了具体实现、现场复现方法和历史构建状态。

### 新建工作树

在仓库根目录用 Bash 执行。命令会检查远端交接分支是否仍基于已验证的代码，若出现额外代码差异，先核对差异和新的 CI 结果。分支名或目录已占用时换一个新名称。

```bash
set -e
git status --short --branch
git worktree list
git fetch origin refs/heads/handoff/ep8rr-draft:refs/remotes/origin/handoff/ep8rr-draft
base=201c457e260a1bb8b5a95efbae25f7072d6cf770
tip=refs/remotes/origin/handoff/ep8rr-draft
git merge-base --is-ancestor "$base" "$tip"
git diff --exit-code "$base" "$tip" -- . ':!docs/'
git worktree add -b feature/native-stream-next ../pocket-native-stream-next "$tip"
cd ../pocket-native-stream-next
git diff --stat 0418bca "$base"
```

本机主工作树为 `/root/workspace/dsh-pocket`。同级的 `pocket-ep8rr-draft` 保留了已配置的 `201c457` 测试环境，`pocket-ep8rr-draft-handoff` 用于交接文档。主工作树里原有未跟踪的 `docs/design/pocket-android-performance.md`，请保留。多人协作时按文件划分工作树，避免同时编辑会话控制器。

## 2. 当前架构和入口

主会话仍由 Flutter 展示、Dart 管理连接和会话状态。Android 宿主注册插件，独立的 `native/` 模块提供 Kotlin 组件。已有原生阅读窗口与主聊天时间线是两个入口。修改阅读窗口不会自动改变主聊天列表。

| 要改的行为 | 从哪里跟进去 | 目前谁负责 |
| --- | --- | --- |
| 会话订阅与重连 | [ChatController._listen](../../app/lib/state/chat_state.dart) → [WatchOptions 和 _SessionWatch](../../packages/dsh_client/lib/src/session_api.dart) | Dart 维护唯一的 `session/follow` 订阅，校验连接代次、历史游标和流修订号 |
| 恢复生成中的长回复 | [NativeDraftReplay.prepare](../../app/lib/state/native_draft_replay.dart) → [NativeDraftPlugin](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeDraftPlugin.kt) → [NativeDraftReplay.reduce](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/NativeDraftReplay.kt) | Android 非静默主会话可走 Kotlin 后台队列。注册点在 [DshFlutterEngine](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/DshFlutterEngine.kt) |
| 实时回复与正式消息替换 | [Dart ChatTranscript.apply 和 _Draft](../../packages/dsh_client/lib/src/transcript.dart) → [主聊天列表](../../app/lib/ui/chat/chat_list.dart) | Dart 仍处理实时分片、工具、审批、取消和历史合并。[Kotlin ChatTranscript](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/ChatTranscript.kt) 已有对应实现和测试，主会话尚未整体切换 |
| 阅读、日志、长输出、模型选择 | [原生阅读入口](../../app/lib/ui/chat/native_chat_reader.dart)、[模型列表入口](../../app/lib/ui/chat/native_model_list.dart) → [Kotlin 组件](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui) | 优先复用现有组件。Flutter 保留弹窗、会话归属、选择确认、发送和审批 |

### 已接通的快照路径

`_prepareSnapshotFrame` 只处理首次连接和重连时的开场快照。它从 `assistantStream.activeAttempt.stream` 取出记录，通过 `dsh/native/draft_replay` 的 `reduce` 方法发送符合条件的分片。后续实时帧经 `_onFrame` 处理。

- 单条 `text-chunks` 或 `reasoning-chunks` 至少 64 个分片才进入原生批次。输入最多 4096 条，原生批次最多 128 条、16384 个分片、256000 个 UTF-16 码元。
- 通道传记录类型、位置和分片。相同块号可能在新块开始后复用，因此按记录位置隔离，返回后恢复原块号。工具参数、会话标识、凭据和整份快照不进入该通道。不要记录聊天正文或思考内容。
- 超过限制、插件不可用、等待超过 500 毫秒或内容校验失败时，仍有效的订阅使用原始快照。连接已失效或会话已取消时丢弃过期结果。合并只保留每段的首个时间戳，逐词计时或导出不能使用该结果。

## 3. 下一轮建议按这个顺序做

以下是待办建议，尚未实现。第一项可以直接开始，不需要先发布新版本。

1. **把跨端回归留下来。** 现有 [Flutter 用例](../../app/test/chat/native_draft_replay_test.dart) 用模拟通道验证回环会话，[Kotlin 用例](../../native/core-protocol/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/NativeDraftReplayTest.kt) 单独运行。上轮把两端编解码器和实际插件串起来的 7 项检查只在临时环境跑过。建议将测试固定到仓库，覆盖正常返回、故意损坏返回文本、超限、拆开的表情代理对和插件解绑。使用脱敏样本，不依赖个人会话或上轮的临时文件。
2. **先对照实时事件，再切换主会话。** 复用 [130 帧重连样本](../../packages/dsh_client/test/fixtures/follow_approval_with_resync.jsonl) 和 [FollowProtocolTest](../../native/core-protocol/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/FollowProtocolTest.kt)。逐帧对比 Dart 与 Kotlin 的正文、思考、行键、工具状态和最终结果。补上重连后重复分片、修订号跳变、消息先落库和流先结束两种顺序。首次出现差异时定位到事件序号。
3. **小范围迁移实时正文和思考。** 先测现有路径，再决定是否批量处理连续文本。沿用当前订阅，避免每个 token 单独往返平台通道。遇到块边界、工具调用、取消和最终消息时保持原事件顺序。网络连接、审批、发送和历史补齐继续走原路径，直到相应回归覆盖充分。
4. **实机验证后再扩大范围。** 同一设备、同一负载比较首段显示时间、长回复卡顿和重连耗时。检查锁屏恢复、断网、切换会话、向上翻历史、引用重复文本及审批卡可操作性。现有结果尚不能证明实机性能提升。

验收时特别区分三个数。持久消息用 `seq`，助手流用 `revision` 检查连续性，草稿用 `nextIndex` 去重。不能用合并后的记录数重算其中任意一个。最终消息应替换同一轮同一步的草稿，保留行键 `m<turn>.<step>`，不能多出一条回复。切换主机或会话后，旧请求不得回写。

## 4. 最小回归和构建

以下命令从新工作树根目录执行。CI 使用 JDK 17、Flutter 3.47.7 和 Android NDK 28.2.13676358。首次准备依赖参考 [pocket.yml](../../.github/workflows/pocket.yml)。本机可先加载 `/root/dev/env.sh`。已配置好的工作树可以跳过依赖准备。

```bash
set -e
if [ -f /root/dev/env.sh ]; then source /root/dev/env.sh; fi
(cd packages/dsh_client && dart pub get --enforce-lockfile)
(
  cd app
  python3 -I ../guardian/build.py --ndk "$ANDROID_HOME/ndk/28.2.13676358" --output assets/guardian/dsh-pocket-guardian.zip
  flutter pub get --enforce-lockfile
  python3 -I tool/l10n_merge.py
)
```

```bash
set -e
(
  cd native
  mkdir -p .gradle/test-tmp
  export JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$(pwd -P)/.gradle/test-tmp"
  ./gradlew --max-workers=2 testDebugUnitTest assembleDebug
)
(
  cd packages/dsh_client
  dart test test/session_watch_prepare_stream_test.dart test/watch_history_ownership_test.dart test/watch_generation_recovery_test.dart
)
(
  cd app
  export DSH_TEST_FONT_DIR="$(mktemp -d)"
  for weight in Light Regular Bold; do
    cp assets/fonts/NotoSansSC-VF.ttf "$DSH_TEST_FONT_DIR/NotoSansCJK-$weight.ttc"
  done
  flutter test --no-pub --concurrency=1 -r expanded \
    test/chat/native_draft_replay_test.dart test/chat/stream_rebuild_guard_test.dart \
    test/chat/chat_host_approval_test.dart test/chat/chat_completion_anchor_test.dart
)
git diff --check
git status --short
```

上轮基线包括 84 项 Kotlin、344 项 Flutter、105 项客户端和 180 项 Node 测试。上面的最小回归在 `201c457` 上覆盖 84 项 Kotlin、35 项客户端和 47 项 Flutter 测试。离线客户端扩展套件通过 3183 项，跳过 5 项。各轮用例有重叠。若遇到本机 SQLite 已删除硬链接用例失败，参阅[分轮记录](native-handoff-2026-12-19.md)中的挂载环境说明。

## 5. 暂停事项和发布边界

- **更新面板暂缓。** 用户反馈检测到新版本后，点击有时无法进入更新面板，随后恢复，已明确先搁置。网络复查和本地 APK 哈希等待是排查线索，根因未确认。没有提交修复。若以后恢复排查，从 [checkForUpdates](../../app/lib/ui/update/update_sheet.dart) 和 [AppUpdateController.check](../../app/lib/state/update_state.dart) 区分点击、元数据请求、哈希完成和弹窗打开四个时点。
- **验证与发布分开。** 推送 `ci/pocket-*` 只触发验证。完整临时构建可在固定的开发分支上手动运行 `pocket.yml`。核对工作流的 `headSha`，构建期间在另一工作树继续独立任务。推送 `main` 会触发正式签名和公开发布。上次授权的 2.3.1 已发布，本次交接不发版。
- **下次发布前**按 [AGENTS.md](../../AGENTS.md) 核对版本号、实际差异和根目录 [RELEASE_NOTES.md](../../RELEASE_NOTES.md)。开发分支还有未发布段，须按目标版本整理新增、修复、破坏性变化和升级注意。原架构保留在 `reference/flutter`，固定参考点为 `reference/flutter-2.2.1`，不用于发版。
