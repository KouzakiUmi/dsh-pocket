# DSH Pocket 原生重构交接 · 2026-12-19

> 历史交接：伙伴、宠物、酒馆和创意工坊已移除；蜂巢跨设备 Agent 与房间 UI 保留。下文相关记录仅供追溯。

## 2.3.5 发布与生产桥 · 12 月 19 日晚（最新）

**2.3.5 已正式发布；生产只读桥第一/二阶段与加固已完成并推送 `feature/native-session-bridge`；第三阶段迁移设计在 `feature/native-switch-design`。下一项是按设计实施 S0–S5，需先定下方待决问题。** 正式聊天仍由 Dart 订阅、发送、审批；原生只读路径默认关闭，未接正式聊天。

### 发布记录

- [2.3.5+12191731](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.5%2B12191731) 对应 main `4ec067c`。CI 运行 50470827882 的 verify/build/sign/release/delta 全 success。唯一资产 `dsh-pocket-2.3.5-arm64.apk`（422344602 字节，sha256:`e2e0bd1ed5b567e5b4b54998e72bf91782e20e6f8290de1a0784073ce2851dcf`）。[发行说明](../../RELEASE_NOTES.md)如实描述新增传输层与探针、正式行为不变。
- 2.3.5 含探针专用生命周期宿主（loopbackOnly=true）与隔离探针；**不含生产通道插件**（生产桥在功能分支，未发布）。

### 生产桥（feature/native-session-bridge，已推送）

| 提交 | 内容 | 验证 |
| --- | --- | --- |
| `7252631` | 第一阶段：SessionOwner loopbackOnly 参数、生产通道 `dsh/native/session`（NativeSessionPlugin）、Dart NativeSessionBridge 默认关闭封装 | Kotlin 176、Dart 6 |
| `29b0d1f` | 第二阶段：有界 rows 行投影（SessionRows）、readRows 队列纯读、SessionWatch.revision；修复 open 先构造后换状态（阻断） | Kotlin 187、Dart 10 |
| `b89f5bb` | 加固 A–H：字段 60k 截断不丢整行、预扫描+Throwable 回 null、锁外回调、预算计字段名、ready/totalLength/windowStart、PendingRead+close 补偿保 STPE 恰好一次 | Kotlin 190、Dart 10 |

- 独立复核：第一阶段（Astra）发现 open 状态污染阻断，已修；第二阶段（Opus）无阻断，A–H 建议已采纳。整合者每阶段亲自复跑。
- 契约：open/close/background/foreground/resume/dispose/stats + `rows{session}`→{generation,session,cursor,revision,ready,durableLength,totalLength,windowStart,truncated,items}；事件 published/authRequired/stopped。rows 文本字段可带 *Truncated。省略 assistant.time/usage、tool 审批元数据、notice failure/details（有意范围，见 SessionRows KDoc）。
- 默认关闭（`DSH_NATIVE_SESSION`），未接 chat_state/dsh_client，探针未改。

### 第三阶段设计（feature/native-switch-design @ dc58d82，已推送）

[native-session-production-switch.md](native-session-production-switch.md)（490 行，S0–S5 分期，22 项真机清单）。核心：单数据源源令牌互斥（chat_state._listen 切换点）；原生输出与 Dart watch 同事件契约（持久事件转交 Dart，_listen 照用）；审批/提问/会话状态只走 Dart（原生 mux ready 后丢弃宿主请求，无写端点，无双发送/双审批来源）；S2 仅替换流式草稿行（已落库行仍 Dart）；首步仅本机引擎（SSH/电脑待 Host 覆盖 S4，中继永久 Dart，::1 不放行）；attach/detach+lifetime 取代终态 dispose，主机绑定序号+注册序号。
关键风险：两份 transcript 并存（按行键去重、Dart 已落库为准）、握手 4xx 无限重试（现状）、会话删除后用户留原地、超 240k 草稿整行丢（S2 回退 Dart）、速度/首字指标缺失、OkHttp Host 头与宿主双 follow 限制待验证。

### 待用户决策（实施 S0–S5 前）

1. 开关仅编译期常量，还是加运行时隐藏开关便于同包对照？
2. 首步仅本机引擎、中继永久 Dart，是否同意？
3. 速度/首字计时是否保留（保留需 sync 多返回不含内容的统计字段）？
4. 是否把「已落库行也切原生、最终去 Dart transcript」定为第四阶段（需先补行投影字段）？
5. 是否要多主机同时实时（需每主机一个 owner）？
6. 后台是否全暂停订阅省电（改变后台回显与伙伴小屋行为）？
7. 设计要求的 sync 方法与 lifetime/binding/registration 接口：在 P2 一起改还是留 S1 统一改（两线都动 SessionOwner/NativeSessionPlugin，需协调）？

### 如何继续

- 实施从 `feature/native-session-bridge`（b89f5bb，含全部实现）取代码，设计见 `feature/native-switch-design`（dc58d82）。两分支均未合 main（合 main 会触发发布）。
- 复测：native 全量 `./gradlew --offline ... testDebugUnitTest`（190 项）；Dart `flutter test test/state/native_session_bridge_test.dart`（10 项）。
- 本机构建完整 APK 受 bash 工具槽内存限额限制，用持久终端 + 低内存内联 Kotlin 配置（见下文探针包段落）。

---

**（2.3.5 前交接，保留追溯）从本机工作树 `/root/workspace/pocket-dsghw-follow` 的 `feature/dsghw-native-follow` 继续。Android 隔离入口的生命周期宿主与探针已实现并通过 JVM 回环验证，下一项是真机验收（下方验收顺序 1–3 的实机复核与第 4 项对照）。** 正式聊天仍由 Dart 建立连接、订阅会话、发送消息和处理审批。

## 从哪里接手

| 位置 | 交接时的基线 | 内容 |
| --- | --- | --- |
| [正式版 2.3.4+12191510](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.4%2B12191510) 与 `origin/main` | `ad9bdca` | Pi 思考深度、新对话默认值和模型搜索修复。正式 APK 与两份增量包已发布。[发行说明](../../RELEASE_NOTES.md) |
| 本机 `main`，目录 `/root/workspace/dsh-pocket` | 本次交接前为 `2ea8fa1` | 已加入[蜂群分工](agent-routing.md)和项目入口。此工作树的 `docs/design/pocket-android-performance.md` 是原有未跟踪文件，保留原样 |
| 本机 `feature/dsghw-native-follow` | 数据层 `152c44b`，生命周期 `e8dac1e`，探针 `063b734` | 包含原生网络层、Android 生命周期宿主、隔离探针和测试，尚未推送或发布。需要开发分支中的 `docs/design/native-session-coverage.md` 对照逐项验收 |

提交号用于核对基线，开发请使用分支最新提交。新克隆只有远端历史，缺少本机开发提交时，先从上述工作树取得分支。推送 `main` 会触发正式发布，发布前遵循 [AGENTS.md](../../AGENTS.md) 的版本与发行说明要求。

```bash
cd /root/workspace/pocket-dsghw-follow
git status -sb
git merge-base --is-ancestor 2bfc184 HEAD
git log -5 --oneline
```

## 已完成的底层链路

从开发分支的 `native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/` 进入。以下约定决定了 Android 接线时如何处理连接、界面和会话的生命周期。

- `SessionTransport` 对应一个宿主。它通过 OkHttp 打开 `/api/remote.mux`，按需请求 `/api/session/page`。调用方提供与该宿主匹配的 Cookie。握手或补页遇到 401、403 时暂停整条连接，凭据更新后调用 `resume`。目前只测过临时凭据，登录和凭据存储仍由应用负责。
- `SessionMux` 让多个会话共用一次 `$events` 握手。`SessionWatch` 只管理自身订阅。退出单个会话调用 `cancel(watch)`，只有连接拥有者才能关闭整个传输。补页返回 404 或明确的永久拒绝时只停对应会话，408、429 和服务端临时错误可重试。收到有效快照会清除普通失败计数，后续连续帧才清除丢帧重试计数。
- `SessionFollow` 检查会话 ID、快照窗口和回包归属。持久记录按 `seq` 排序，流按 `revision` 判断连续性，草稿按 `nextIndex` 去重。补页期间暂存实时帧，补齐后按原顺序处理。若中途跳号，先展示已校验的部分，再重新同步。
- 发布回调在串行后台线程执行。先复制界面所需数据，再切到主线程。切换宿主、退出页面或重新挂接时，主线程消费前再次检查归属，防止已排队的旧更新写进新页面。

## 下一轮的验收顺序

第 1–3 项已在 JVM 回环与组件测试中实现并验证（见下文「Android 生命周期与隔离探针」），以下是真机复核清单。第 4 项仍待实机。

1. **隔离入口。** [Android 离线探针](../../app/integration_test/android_session_probe.dart) 的只读会话段已驱动新网络层，使用两台合成回环主机。真机核对订阅、连接和请求计数与服务端计数一致，不记录凭据或聊天正文。
2. **前后台与销毁。** 同一主机打开会话 A、B，开「延迟补页」，切后台再恢复触发 A 补页，随后关闭 A。核对 A 的在途请求已取消（取消补页计数），B 仍能收到下一帧。连续进出页面或锁屏恢复后，每个会话只能保留一个有效订阅。
3. **切主机与重新登录。** 「切换主机」把已打开会话同名重开到另一台主机，故意延迟旧主机回包。新页面只显示新主机数据。开「下次握手/补页 401」后切后台再恢复，确认等待新凭据期间没有重试，「恢复凭据」后只打开仍被订阅的会话。
4. **真机对照。** 用同一设备和负载记录首段时间、长回复帧耗时、断网恢复、内存峰值及退出后的活动请求数。SSH 转发、中继、真实登录、审批与提问尚未接管。接入主聊天前先验证不会重复发送或重复审批。安装由用户操作。

分工见[协作与派单](agent-routing.md)。唢呐优先接连续短单，芦笙在额度恢复后承担跨模块验收。古琴待用户完成渠道切换并确认新会话模型，扬琴仍暂停派单。按当前主机状态和用户最新指示调整。

## 如何复测

原生库 Debug 和 Release 均构建成功，Kotlin 172 项通过（含生命周期宿主 15 项），Flutter 探针三份测试 12 项、跨端草稿桥 33 项通过。8 组脱敏样本共 267 帧，逐帧对照了消息行和工具状态。网络用例使用真实回环连接和模拟服务端。这些结果未覆盖正式设备上的登录和前后台切换。

下列命令适用于本机已经准备好 Flutter 依赖、Guardian 资源、测试字体和 Gradle 缓存的开发工作树。新环境先按[主线工作流](../../.github/workflows/pocket.yml)准备工具链和资源，首次解析依赖时去掉 `--offline`。新工作树需重新生成 JVM 类路径。

```bash
set -e
cd /root/workspace/pocket-dsghw-follow
source /root/dev/env.sh
export TMPDIR="$PWD/native/.gradle/temp"
mkdir -p "$TMPDIR"
export JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$TMPDIR"
(
  cd native
  ./gradlew --offline --max-workers=2 \
    -Pandroid.aapt2FromMavenOverride="$ANDROID_HOME/build-tools/36.0.0/aapt2" \
    -PdraftFlutterJar="$FLUTTER_ROOT/bin/cache/artifacts/engine/android-arm64/flutter.jar" \
    testDebugUnitTest assembleDebug assembleRelease draftBridgeClasspath
)
test -s native/build/draft-bridge.classpath
export DSH_DRAFT_CLASSPATH="$(cat native/build/draft-bridge.classpath)"
export DSH_TEST_FONT_DIR="$PWD/native/.gradle/fonts"
cd app
flutter test --no-pub --concurrency=2 -r expanded \
  test/chat/native_draft_bridge_test.dart \
  test/chat/native_draft_replay_test.dart \
  test/chat/native_live_draft_test.dart
```

若跨端用例显示跳过，先检查 `DSH_DRAFT_CLASSPATH` 及其中的路径是否属于本工作树。若需要回顾整体架构和过往各轮决策，见[原生重构接手指南](native-refactor-next.md)。

## Android 生命周期与隔离探针 · 12 月 19 日续

**本轮代码为 `e8dac1e`（Kotlin 生命周期）与 `063b734`（Dart 探针与 CI），未推送或发布。** 独立复核由不同模型完成：9 项清单全过、无阻断缺陷，4 项建议（UI 单主机建模、建连钩子竞态、同主机 open 误清鉴权高亮、dispose 后校验顺序）均已修复并复验。

### 接线与边界

- [SessionOwner](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt) 是探针专用生命周期宿主，仅接受回环地址。一次一个主机代次：同主机同会话 open 幂等；切主机先关旧传输、清空旧注册、代次加一，每代次新建 SessionWatch，绝不跨传输队列复用 watch。后台取消全部订阅但保留注册与 transcript，前台重订并由新快照修复历史。401、403 暂停后 resume 只重开仍注册会话。dispose 终态，之后合法调用 no-op、非法参数仍报错。
- 发布门控两层：传输串行线程复制 cursor，主线程消费前在 owner 监视器内再查代次、订阅 epoch 与 watch 身份，过期计入 staleDrops；Dart 侧再忽略非当前代次事件。
- [NativeSessionProbePlugin](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSessionProbePlugin.kt) 在主线程注册 `dsh/native/session_probe` 通道，attach 新建 owner、detach 关闭；引擎注册但启动不打开任何原生会话。正式聊天路径未改。
- [SessionTransport](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt) 仅经批准的最小扩展：建连、补页开始、补页取消三个无内容聚合钩子（只计当前代次）；最后订阅主动取消且已 ready 时先分离 active 再 close(1000)，1 秒兜底硬取消，定时器在正常关闭、失败、dispose 时撤销；建连钩子返回后复查 closed/disposed，杜绝滞留握手。失败重连、切主机、dispose 仍硬取消。
- [探针入口](../../app/integration_test/support/native_session_probe.dart) 按「当前主机 + 多会话」建模：两台[合成回环主机](../../app/integration_test/support/probe_session_server.dart)懒绑端口，打开/关闭会话、前后台、切主机（同名重开全部已打开会话）、延迟补页与 401 开关、恢复凭据、销毁；显示订阅/连接/补页/取消/发布/丢弃/鉴权计数与每主机连接/跟随/取消/补页计数，事件日志 50 行。凭据为合成值，不显示不记录。

### 验证与未覆盖

- Kotlin 172/172（既有 157 + SessionOwnerTest 15），Debug/Release 构建成功。新测试覆盖：幂等订阅与关闭只取消自身补页、后台 flush 两条 cancel 且恰好重订一次、补页取消后保留基线再补页、排队发布不跨越切主机/后台/关闭重开、握手 401 与补页 403 暂停无重试、dispose 终态与迟到发布丢弃、后台 open 延迟建连、1 秒兜底窗口内立即重开且原始 TCP 流 EOF、阻塞建连钩子后关闭无滞留连接、切主机取消在途补页。
- Flutter 探针三份 12/12（widget 7、合成服务协议 3、既有入口 2），跨端草稿桥 33/33，变更文件静态分析通过。widget mock 与宿主单主机语义一致。
- 未覆盖：真机通道线程与真实前后台、引擎重新挂接、真实登录与 SSH 转发；插件坏参无 JVM/widget 自动化测试（通道层转 bad_args）。

### 探针包与复测

探针包构建（工作树根目录，调试签名、未捆绑运行时，仅供隔离调试，安装由用户操作）：

```bash
tooling/build-apk.sh --debug -f arm64 -t integration_test/android_session_probe.dart -- --dart-define=DSH_FRAME_PROBE=true
```

本轮探针包已构建并核验：`app/build/app/outputs/flutter-apk/app-arm64-debug.apk`，构建号 12191717、版本名 2.3.4、205817319 字节。包名 `io.github.kouzakiumi.dsh_pocket.rootdev`（DSH Go Root Test），仅 arm64-v8a，V2 调试签名（CN=Android Debug），不覆盖正式包。SHA-256 `82584605eb957b725cf0bc406c5f71344ac48545d12f0ac78b73b30f2e507df4`。副本在 `/sdcard/Download/DSH-Go/dsh-pocket-probe-2.3.4-12191717-arm64-debug.apk`，安装由用户操作。本机 bash 工具槽的内存限额不足以跑完整应用构建（默认堆、降堆双 JVM、CI 式内联 Kotlin 三次均被终止）；本包在持久终端中以低内存内联 Kotlin 配置（Gradle 1536m、workers=1、parallel/caching 关）构建成功，`gradle.properties` 已恢复原样。后续本机构建可沿用持久终端方式。

在上一节命令之后追加复测（app 目录，字体与类路径已就绪）：

```bash
flutter test --no-pub --concurrency=2 -r expanded \
  test/agents/native_session_probe_test.dart \
  test/agents/probe_session_server_test.dart \
  test/agents/android_session_probe_test.dart
```

---

## 历史记录 · 2.3.1

[2.3.1+12190522](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.1%2B12190522) 对应 `0418bca91ced29ecc38476f63f6ebf9f15839d20`。[主线工作流](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50390611466) 已通过测试、构建、正式签名和发布。确认了标签、发行说明、唯一的 arm64 APK 及 GitHub 摘要。增量作业也已通过，清单包含两份补丁，已对照发布资产的大小与摘要。2.3.0 的更新解析器接受正式版完整包和对应增量包，分别为 421979883 和 222577033 字节。未在真实设备上覆盖安装。具体变更以 [2.3.1 发行说明](https://github.com/KouzakiUmi/dsh-pocket/blob/0418bca/RELEASE_NOTES.md) 为准。

## 重连时恢复长回复 · 第四轮独立开发

本轮从 2.3.1 主线提交 `0418bca` 分出，**不在 2.3.1 的 APK 中**。重连迁移代码固定在 [`checkpoint/native-c33a20c`](https://github.com/KouzakiUmi/dsh-pocket/tree/checkpoint/native-c33a20c)，[独立工作流](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50392326326) 不签发正式包。本轮另有默认模型修复，后续开发请从下文的最新检查点创建独立工作树。再次发版时先把未发布段改为对应版本的实际变更，核对升级注意、版本号和根目录发行说明。

**最新代码检查点** 为 [`201c457`](https://github.com/KouzakiUmi/dsh-pocket/tree/ci/pocket-verify-201c457)，包含上述迁移和 [默认模型回归修复](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50394308194)。该工作流只验证，不发布。首轮在 Gradle 解析 Kotlin 2.4.0 插件时失败，同一提交第 2 次运行通过，未修改依赖或跳过测试。`c33a20c` 的独立工作流已通过验证并构建临时 APK。该包未包含后续默认模型修复，不可用于覆盖正式版。

- 额外测试中的 9 项失败已在 2.3.0 的 `b733c12` 和 2.3.1 的 `0418bca` 同环境逐项复现。两版均有一个操作问题。默认模型原有的思考深度被移除时，控制条会高亮推荐档位，但直接点击高亮项不会更新待保存的值。旧版可先选择其他可用档位，再切回需要的档位。
- `207d213` 只在显式确认模式下允许重新点选失效档位对应的建议值。仍需手动保存。同步更新渠道菜单测试，核对远端面板取消和重新打开后不会误写。保留空目录前往渠道管理的覆盖。
- 另 4 个设置用例对齐当前索引与默认关闭的宠物设置，新增无宠物时的折叠检查。未改设置功能。本地在 `201c457` 复测同一组额外测试及新增用例，150 项通过。修改的 Dart 文件静态分析通过。

### 接线与数据边界

1. `app/lib/state/chat_state.dart` 在 Android 非静默主会话的现有 `watch` 中设置 `prepareActiveStream`。没有创建第二条订阅。客户端仅在首次连接和重连的开场快照中处理 `assistantStream.activeAttempt.stream`，保持历史记录、游标、修订号和 `nextIndex`。等待期间如果会话已关闭或连接代次失效，则丢弃过期结果。
2. `app/lib/state/native_draft_replay.dart` 只取至少 64 个分片的连续正文或思考记录。通道负载含类型、记录位置和文本分片，不传会话标识、工具参数或整份快照。重复块号按记录位置隔开。上限为输入 4096 条、送往原生的记录 128 条、分片 16384 个、文本共 256000 个 UTF-16 码元。
3. 共享 `DshFlutterEngine` 注册 `NativeDraftPlugin`，通过 `dsh/native/draft_replay` 的 `reduce` 在串行后台队列上调用 Kotlin 的 `NativeDraftReplay` 和 `Draft`。Dart 校验返回的记录数、位置、类型和每个分片的内容。缺少插件、超时 500 毫秒、无效返回或字符损失均使用整份原始快照。分片横跨表情的代理对时须检查这一回退。
4. 合并后每段只保留首个时间戳。主会话恢复时只消费分片内容，不能将此回调直接用于逐词计时、导出或历史回放。后续实时消息、工具事件、审批、发送和主时间线仍由 Dart 与 Flutter 处理。原生模块中的完整协议解析和消息投影尚未接管主会话。

### 回归与复测

- `201c457` 的远端验证通过 180 项 Node 测试，Flutter 本地和远端分别通过同一组 344 项测试，分组为 324、19、1。Flutter 用例与上述 150 项有重叠，不能累加。按工作流清单单独复测的 105 项 Dart 客户端测试也全部通过。原生代码与 `c33a20c` 一致，独立 Kotlin 模块通过 84 项测试和 `assembleDebug`。
- `app/test/chat/native_draft_replay_test.dart` 对仓库的 `follow_approval_with_resync.jsonl` 逐帧比较 130 帧，覆盖角色行标识、正文、思考、工具状态和结果。回环 HTTP 与 WebSocket 用例验证旧序号去重、恢复后续写和最终消息替换。
- `packages/dsh_client/test/session_watch_prepare_stream_test.dart` 覆盖空输入、异常、超时、取消和过期代次。离线客户端套件通过 3183 项，另有 5 项因缺少老版 SQLite、索引样本或独立服务而跳过。复测客户端时在 `packages/dsh_client` 运行 `dart test --exclude-tags live --concurrency=2`，不要设置真实主机地址。
- 在本机容器内，根文件系统的挂载号未列入 `/proc/self/mountinfo`。两项 SQLite 已删除硬链接的测试依赖可见的挂载号。使用独立的临时目录重测即可，例如 `TMPDIR=$(mktemp -d /dev/shm/dsh-test.XXXXXX) dart test test/companion_screen_memory_store_test.dart`。不要修改生产恢复逻辑或断言来绕过环境差异。
- 本地额外用 Flutter 标准编解码器、Android Flutter embedding、编译后的 Kotlin 插件和独立模块 AAR 做了 JVM 往返验证。复核时通过回环会话把现有客户端接到 JVM 上的插件，7 项临时联调检查全部通过，涵盖原生成功、故意损坏返回值后回退续写、稀疏的 4096 条输入与 16384 个分片的上限等。测试使用模拟消息信使，未实际运行 Android 调度器。仍需在测试设备上切后台、断网、重连和退出会话，检查重复块号、思考段、表情、审批卡以及提交后行位置。不报告尚未实测的性能收益。

### 整体复核

`201c457` 还通过了 133 项聊天页面回归，覆盖审批、前插历史、滚动锚点、流式动画、回复定位和长输出。以下命令从仓库根目录执行，使用已按 `pocket.yml` 准备好字体和依赖的环境。

```bash
cd app
flutter test --no-pub --concurrency=1 -r expanded \
  test/chat/{chat_completion_anchor,chat_host_approval,chat_lifecycle,chat_prepend_anchor}_test.dart \
  test/chat/{chat_scroll_notification_phase,chat_stream_motion,chat_top_boundary,reply_lookup_snapshot}_test.dart \
  test/chat/{chat_rows,long_output,rows_fold}_test.dart
```

## 模型面板迁移 · 12 月 19 日第三轮

**最新检查点为 `checkpoint/native-7e92cae`**，对应 `7e92cae504951584e3865592000f4f4d5c0e08ef`。[本轮 GitHub Actions](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50388606606) 在记录时仍在执行。接手请从此检查点继续，旧轮次的命令和状态仅供追溯。远端功能分支 `ci/pocket-session-model` 在记录时是 `19f3fb2`，主线未动，未发布。

| 位置 | 本轮行为 | 复查重点 |
| --- | --- | --- |
| `model_sheet.dart`、`native_model_list.dart`、`session_model_picker.dart` | DSH 的当前渠道超过 8 个模型时使用 Android 列表，与外部 Agent、蜂群共用平台通道实现。保留名称和描述搜索、确认保存及思考深度。 | 两个渠道返回相同模型 ID 时切换渠道，旧视图点击不能生效。只读、撤销和关闭动画期间不应提交选择。 |
| `agent_settings_page.dart` | Agent 新对话默认模型长列表可搜索、清除，提交前复核连接、主机、默认值和模型是否仍可用。 | 选择时切换主机，核对新旧主机的默认值都不变。现有会话、模式和思考深度独立。 |
| `NativeModelPicker.kt` | 长名称保留首尾，同名选项补充 ID，按整个目录识别重名。读屏节点使用完整文本和当前绑定的选中状态。 | 实机以 320dp、深色及 TalkBack 检查滚动复用和同名选项，再放大字号检查 Flutter 回退。 |

### 第三轮整体复核

九项任务的提交均已纳入 `7e92cae`。核对了模型、阅读、引擎日志、长输出四个插件的注册和通道名称，并检查了独立模块 AAR 中的实现类。下表按最终检查点的一次本地回归记录，不重复累计分项测试或重试。

| 范围 | 通过项数 | 覆盖 |
| --- | ---: | --- |
| Kotlin | 80 | 12 个测试类，包含目录增量、滚动锚点、引用身份和 ANSI 分行。`assembleDebug` 成功 |
| Flutter | 306 | 按工作流的 37 个文件及其筛选条件，使用 CI 字体配置，分别通过 286、19、1 项 |
| Dart 客户端 | 70 | Agent 订阅、会话记录、后端操作 |
| Node | 180 | 运行时桥接、安装与卸载、模型切换、蜂群等。本机 Node 26，CI 使用 Node 24 |

本机 `/tmp` 是符号链接，宿主还可能设置 `DSH_ROOT_NO_COMPANION=1`。前者会触发凭据和卸载测试的路径保护，后者会让默认桥接能力测试缺少陪伴功能。复测时只调整测试子进程。Kotlin 参照第二轮的 `java.io.tmpdir` 命令。以下命令可单独复测受影响的两个文件。完整的 Node 文件列表见 `pocket.yml`。

```bash
env -u DSH_ROOT_NO_COMPANION TMPDIR="$(realpath /tmp)" node --test --test-concurrency=1 runtime/tests/bridge-http-errors.test.mjs runtime/tests/pocket-agent-uninstall.test.mjs
```

修改涉及的 Dart 文件静态分析通过。仓库没有模型页的截图基准，未执行截图对比。没有安装 APK、验证实机交互或操作真实会话。以上结果不代替 GitHub Actions 的 APK 构建。

合入前先核对目标运行的完整提交号以及 `verify`、`build` 结果。检查功能分支有无新提交，在其干净工作树仅快进至通过验证的提交，不强推，不推送 `main`。若测试失败，在独立工作树修复后另建检查点。正式版继续保持 2.3.0。

## 续接进度 · 12 月 19 日第二轮

**本轮送验版本是 `2b6bafe`。** [完整验证与临时签名构建](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50386450638) 的目标为 `2b6bafe542329d30f9bd8e15885731c6e7f06099`。记录时仍在运行。主线未改，未发版，正式版仍为 2.3.0。下文第一轮记录留作追溯，其中的接手命令已由本节取代。

- 上一轮 [c31ada8 的完整验证](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50382041555) 的 `verify` 和 `build` 均通过。已核对 `19f3fb2` 仅增加交接文档，本地和远端 `ci/pocket-session-model` 均已快进到该提交。
- `bfce9d4` 汇合四项改动。两次验证分别遇到 NDK 下载包无法解压、Kotlin Gradle 插件解析失败。后续提交在准备 SDK 和 Gradle 插件时最多尝试三次，测试与编译失败仍会直接阻止合入。旧检查点的结果不覆盖第二轮最终代码。
- Kotlin 原生模型列表复用已确认的目录，筛选时接收行号。切换视图、目录变化或上一次更新尚未确认时发送完整目录。点击须与当前绑定的版本及模型 ID 匹配。
- 阅读窗口滑动时，Flutter 根据已脱敏且不可变的显示行判断重叠部分。确认行身份后用一次更新发送 `drop` 和新增 `rows`。普通编辑保持原有拼接方式。Kotlin 先检查版本、行数、字符预算再提交。原生搜索复用重叠区的结果，重复文本分行处理，引用仍校验行对象。
- 引擎日志的待执行滚动按代次取消，连续裁剪累积锚点偏移。长输出避免在异常高代理码元与 ANSI 转义相邻时拆开控制序列。用户可见行为写入根目录未发布说明。
- 本地独立 Kotlin 模块 77 项测试全部通过，`assembleDebug` 成功。模型、蜂群、阅读、引用、日志与长输出共 40 项 Flutter 回归测试通过。两处改动的 Dart 入口及测试静态分析均通过。此设备的 `/tmp` 是符号链接，凭据测试需把 `java.io.tmpdir` 设为规范目录。不要放宽应用的路径校验。

```bash
# 从送验工作树根目录执行
mkdir -p native/.gradle/ep8rr-tmp
(cd native && JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$(pwd -P)/.gradle/ep8rr-tmp" ./gradlew --max-workers=2 testDebugUnitTest assembleDebug)
gh run view 50386450638 -R KouzakiUmi/dsh-pocket --json headSha,status,conclusion,jobs
git ls-remote origin refs/heads/ci/pocket-session-model refs/heads/checkpoint/native-2b6bafe
```

接手时，新改动从 `checkpoint/native-2b6bafe` 建独立工作树。核对完整提交号、`verify` 和 `build` 均通过后，复查远端功能分支及本地工作树。只把已验证的提交快进合入 `ci/pocket-session-model`，禁止强推和推送 `main`。失败则在新检查点修复送验。实机项目沿用第一轮清单，另测连续出现相同消息、拖动日志时切换筛选、快速搜索模型后立即点击的行为。

## 第一轮历史记录

**目前先交接，未合并。** 最新代码是 `c31ada8`。交接分支 `handoff/native-20261219` 在此提交之上只增加本文档。请先确认 [CI 50382041555](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50382041555) 的 `verify` 和 `build` 结果，再决定是否合入功能分支。

本批只在功能分支验证。正式版保持 [2.3.0+12190314](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.0%2B12190314)，未发布 2.3.1。待确认实机行为后再决定是否发版。

## 从哪里接手

| 引用 | 用途 |
| --- | --- |
| `ci/pocket-session-model` | 待合入的功能分支。交接时远端为 `5093a4b`，本地为 `a19395d`，均早于最终检查点 |
| [`checkpoint/native-c31ada8`](https://github.com/KouzakiUmi/dsh-pocket/tree/checkpoint/native-c31ada8) | 冻结送验代码，含模型、启动、会话、长输出和日志变更 |
| `main` · `b733c12` | 正式版主线。推送会触发正式签名和发布 |
| `reference/flutter` · `8874bc9` | 原 Flutter 架构，仅同步适用的通用修复和上游功能，不发布 |
| `reference/flutter-2.2.1` · `c9b392c` | 切换前固定对照，保持不动 |

本批没有更新宿主、操作用户会话、修改全局模型默认值或安装 APK。功能分支 CI 的 APK 使用临时签名，不能直接覆盖正式版。请勿为了安装测试包卸载主力应用。

## 检查点与取舍

| 提交 | 变更 | 复查重点 |
| --- | --- | --- |
| `19e6da8`、`5093a4b` | 会话模型接口、原生选择器和运行时兼容补丁 | 真实 AGY 回读、拒绝反馈与新对话默认值隔离 |
| `129bfdd`、`a19395d` | 启动参数规划、阅读字符预算与窄屏适配 | 安全模式及 320dp 布局 |
| `083c762`、`eaadde4`、`45384d2` | 阅读搜索和长输出索引 | 重复消息、续行、增量替换 |
| `3581522`、`ff9fc4c`、`68c69e0` | 就绪检测、日志筛选、列表首帧、测试修正 | 旧启动回调、筛选变更、颜色状态和深色模式 |
| `c31ada8` | 交叉复核后修正 AGY 恢复时的模型优先级、默认值缓存、思考深度及错误提示 | 旧会话和新会话不能串值 |

早期的 `checkpoint/models-129bfdd` 与 `checkpoint/native-6a5be79` 仅供追溯失败用例，不能作为最终验收依据。回滚到上一版正式代码请使用 `b733c12`，保留现有工作树。

## 代码与行为

| 模块 | 入口与实现 | 行为边界 |
| --- | --- | --- |
| 已有会话 | `app/lib/state/agent_backend_state.dart`、`agent_settings_state.dart`、`app/lib/ui/chat/agent/agent_model_sheet.dart` | 已有休眠会话手动唤醒后拉取列表。新会话默认值单独保存。Antigravity 切换后回读当前会话，拒绝或未确认时显示提示，丢弃已切走会话的迟到回复 |
| 蜂群 | `app/lib/ui/hive/hive_model_sheet.dart`、`room_page.dart`、`room_side.dart`、`hive_panel.dart` | 成员列表、侧栏、详情共用入口。按设备、房间、席位、Agent 和会话键匹配。仅对可直连且唯一匹配的活动会话发请求，不创建会话、不代发消息、不切权限。休眠成员需先开始工作 |
| Android 模型列表 | `app/lib/ui/chat/session_model_picker.dart` → `NativeModelPlugin.kt` → `native/.../NativeModelPicker.kt` | Kotlin 列表复用行，Flutter 管弹窗与会话。超过 8 项可按名称或 ID 搜索。按视图和版本号检查返回的选择。非 Android、大字号或原生渲染失败时保留 Flutter 选项 |
| 模型协议 | `packages/dsh_client/lib/src/agent_backends_api.dart`，两套运行时的 `lib/agents/{hub,peers,dsh-peer}.js` 和 `lib/vendor/agent-backends/` | 调用 `capabilities` 和 `model`。内置 DSH 按活动会话读写，服务商目录分批读取。AGY 处理旧模型列表、延迟配置和不完整响应。切换不能改变已生成的文字，当前生成中的回复可能仍使用旧模型 |
| 引擎启动 | `DshProcess.kt` → `NativeGuestLaunch.kt`、`NativeStartupReadiness.kt` | Kotlin 模块处理 PRoot、Direct、tawcroot 共用环境与挂载，保留安全模式、补丁顺序和回退。进程归属与就绪超时按启动代次及单调时钟检查，超时仍为启动令牌 180 秒、端口 90 秒 |
| 原生阅读 | `NativeChatFeed.kt`、`NativeChatReader.kt`、`NativeChatPlugin.kt` | 按已接受的增量维护字符预算。搜索时末行变化只重查受影响行，未命中的草稿不会反复刷新结果。保留重复消息身份与引用校验。窗口仍限制 500 条、共 24 万 UTF-16 码元 |
| 长输出与引擎日志 | `NativeOutputText.kt`、`NativeOutputDialog.kt`、`NativeLogView.kt`、`app/lib/ui/engine/log_view.dart` | 长输出按行边界读取样式并复用跨行颜色状态。引擎日志卡片可搜索，筛选时只匹配新增行。退出筛选后恢复整份日志的复制和分享 |

Android 宿主仍保留 Flutter 导航、发送、会话订阅和审批。没有完成全 Kotlin 迁移。没有同设备、相同负载的性能前后对照，因此不报告加速百分比。

## 验证与现场复现

- [功能分支完整验证](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50382041555) 在交接时仍在执行。北京时间 2026-12-19 04:31，`verify` 正执行独立 Kotlin 模块测试，`build` 正在构建临时签名包。尚未确认最终通过。无需轮询，接手时查看一次结果即可。
- [前一检查点 68c69e0](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50380427404) 的 `verify` 通过，含 178 项 Node、70 项客户端、273 项 Flutter 测试及 Kotlin 模块验证。该结果未覆盖 `c31ada8` 的 AGY 回读修复，不能据此合并最终代码。
- 本地使用模拟会话跑过 12 项会话、模型和成员界面测试，另有 5 项日志测试。最后一轮另复测 8 项会话相关用例和 31 项 Node 用例，均通过。各轮重复的用例不累计。Flutter 静态分析覆盖修改的应用代码。
- 先前检查点暴露了 320dp 成员卡片溢出、两个测试环境设置错误及 ANSI 继承色断言错误。窄屏操作按钮已换行，测试分别验证上一行带入的底色与本行设置的前景色。
- 关键回归分布在 `app/test/agents/`、`app/test/hive/hive_{model_entry,session_model}_test.dart`、`app/test/engine/native_log_view_test.dart`、`native/src/test/` 和 `runtime/tests/pocket-{agy,dsh}-model.test.mjs`。已比对两边的 hub、peers、dsh-peer、Agent 后端包与清单，核对包体字节数、SHA-256 和 6 种语言的键集合。运行时镜像与 manifest 必须同步，更新上游时保留 Codex 上下文和 AGY 兼容补丁。

### 关键故障如何定位

1. 如果旧会话只有模型名且点不开，先看该会话是否休眠，再查目标会话的 `capabilities.models`。AGY 可能先回放历史选项，随后仅在 `models.currentModelId` 提供新的当前值。恢复时只允许本次响应确认的模型覆盖新值。两份 vendor 清单的补丁名为 `pocket-agy-model`。
2. 单聊或蜂群切换失败时核对两次应答。第一个 `model` 操作要返回 `switched`。第二次 `capabilities` 的当前值要匹配所选 ID。收到 `refused` 或第一步 RPC 失败时提示切换失败，已经接受但读回值不符时提示未确认。不要把新对话默认设置当成现有会话切换成功的证据。
3. 未连到成员所在设备时不能转发给房主的同名会话。旧远端 Host 可能缺少这批接口，需单独核对远端版本。排查时不要保存密钥、授权链接、聊天正文或真实会话标识。
4. 若启动时发生停止和就绪竞态，同时检查 `DshProcess` 的进程代次及 `RuntimeController.onReady` 对活动进程、停止代次和重置状态的判断。避免在持有进程锁时回调控制器。

### 待实机确认

1. 在 Antigravity 原有会话与休眠会话各选一次模型，关闭后重开菜单核对实际模型。确认新对话默认值不变，切换失败时不显示虚假成功。
2. 蜂群中给两个同类 Agent 不同席位分配不同模型。核对单聊、房间和成员详情，检查跨设备、离线、生成中和锁屏恢复后的状态。用测试会话验证真实回复，避免在生产任务中改模型。
3. 在 320dp、深色和放大字体下打开模型列表。检查搜索、滚动、切后台和返回，确保按钮可点击且无白闪。
4. 按原引擎选择启动，验证标准 PRoot 和适用的 Direct、Root、安全模式。确认覆盖升级和连续停止再启动时旧进程不会报告新进程已就绪。
5. 用重复文本、长 ANSI 日志和多轮流式输出测试检索、引用、换行和滚动锚点。检查日志筛选时未命中的追加不会打断阅读。

## 下一位开发者的 Git 操作

从冻结检查点继续，避免从较旧的功能分支漏掉改动。以下命令只检查、拉取和检出，适用于只跟踪 `main` 的克隆。已有本机工作树时，先用 `git worktree list` 确认位置。`pocket-native-next` 保存最终代码，`pocket-handoff` 保存交接文档，`pocket-model-fix` 对应功能分支。

```bash
gh run view 50382041555 -R KouzakiUmi/dsh-pocket --json headSha,status,conclusion,jobs
git fetch origin refs/heads/checkpoint/native-c31ada8:refs/remotes/origin/checkpoint/native-c31ada8
git worktree add -b feature/native-followup ../pocket-native-followup origin/checkpoint/native-c31ada8
git -C ../pocket-native-followup diff --stat b733c12 HEAD
```

若验证失败，在新工作树修复并创建新检查点。若验证通过，核对任务的 headSha 为 `c31ada8` 对应的完整提交，确认交接分支与该检查点仅差本文件，再在 `ci/pocket-session-model` 工作树执行 `git merge --ff-only handoff/native-20261219`。先核对远端没有其他新提交，禁止强推。仅推送功能分支，不能推到 `main`。

送验前用新的 `checkpoint/...` 分支固定提交。CI 运行时在另一工作树继续，验证成功后只合入通过验证的提交。合并冲突若改变代码树，重新验证。回看旧实现可直接检出固定检查点，无需重置工作区或重写远端历史。

本轮交付到功能分支即暂停。若将来获准正式发布，需重新核对版本、根目录 `RELEASE_NOTES.md`、真实差异、升级说明和发行证书。禁止把临时签名 APK 当作升级包。
