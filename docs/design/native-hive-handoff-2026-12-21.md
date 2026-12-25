# DSH Pocket 原生迁移交接 · 2026-12-21 · g5o0a

**从本机 `ci/pocket-g5o0a-native` 接手。** 本轮接续 t1c8s 的 `6e4b6bbd`，本地分支尚未推送。正式版仍为 2.3.9。本轮将伙伴回执查询接入原生读取，发送重试和停止操作使用已加载日志中的回显索引。Flutter 继续渲染主列表，Dart 继续执行写操作。云端验证和同一应用的真机对照仍待完成。

## 先定位代码

| 用途 | 分支、提交和位置 |
| --- | --- |
| 当前正式版 | `main` 与 `origin/main` 为 `fc3491db`，主目录 `/root/workspace/dsh-pocket` |
| 本机开发代码 | `ci/pocket-g5o0a-native`，工作树 `/root/workspace/pocket-g5o0a-native`，从本机 `ci/pocket-t1c8s-native` 的 `6e4b6bbd` 继续开发 |
| 上轮云端验证 | [Actions 50676429161](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50676429161) 对应 `ci/pocket-bq5oq-native` 的 `8f20c58a`。verify、android-tests 与 settings-ui 均通过。该次运行未包含 t1c8s 和 g5o0a 的改动 |

先在已有工作树核对分支与提交，保留未提交内容。重型构建与模拟器优先走 GitHub Actions，避免在手机上并发启动 Gradle 和 Flutter。

```bash
cd /root/workspace/pocket-g5o0a-native
git status -sb
git log -6 --oneline
git diff --check 6e4b6bbd..HEAD
```

换机器前先确认远端是否已有本轮分支。仓库默认只获取 main，上一轮远端分支为 `ci/pocket-bq5oq-native`。主目录保留用户的 `.qwen/`、12 月 19 日交接和 `pocket-android-performance.md`，勿清理或混入提交。主目录的同名文档仍记录上一轮，交接以本分支为准。

## 本轮接手要点

| 改动与集成节点 | 代码入口 | 维护时要保留的行为 |
| --- | --- | --- |
| 提示词回显 `66fdcf16` | [客户端索引](../../packages/dsh_client/lib/src/transcript.dart) → [主聊天](../../app/lib/state/chat_state.dart) | 已加载日志按请求 ID 查找最早的人类输入。停止和伙伴回复额外排除含 `principal` 的来源。伙伴同一步的多条回复按轮次和步骤归属，不依赖共享行键 |
| 伙伴回执 `b2a848a6` | [伙伴会话](../../app/lib/companion/companion_agent_full_session.dart) → [原生历史查询](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt) | `receiptLookup` 固定当前快照游标，不前插历史。只有普通上翻能扩大原生日志。旧快照过期时丢弃迟到的结果 |
| 阅读器定位 `93929597` | [Dart 行投影](../../app/lib/ui/chat/native_chat_projection.dart) → [Android 阅读器](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeChatReader.kt) | `anchorId` 只在实时阅读窗口内有效。前插同文回复时按原消息定位，目标离开窗口后不跳到同文消息。单次快照不带编号 |
| 分叉与命令 `789b6c18` | [主聊天](../../app/lib/state/chat_state.dart) → [原生历史查询](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionTransport.kt) | 先倒查已有事件。缺页时 `lookupOnly` 只读到提示词前一条，空页或断档停止分叉，不改可见历史。先收到的命令结果等到上翻加载执行记录后再配对 |
| 消息分组 `766c9fd9` | [原生同步](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionSync.kt) → [Dart 桥](../../app/lib/state/native_session_bridge.dart) → [持久行](../../packages/dsh_client/lib/src/transcript.dart) | `messageLayout` 只含序号与类型，限本批最后 500 个事件、合计 8,192 个内容块。缺省、超限或类型不符时从原始事件解析 |

表中节点均在本机集成分支。阅读器的 500 条可见文本和同步时的 500 个事件是两个独立范围，都不能代替完整历史。

### 快速复查跨模块行为

在已装好依赖的开发工作树中运行[联合回归](../../app/test/chat/native_chat_wiring_test.dart)。该测试模拟原生通道，分别运行两种编译默认值，场景内显式启用原生读取。

```bash
cd /root/workspace/pocket-g5o0a-native/app
flutter test --no-pub test/chat/native_chat_wiring_test.dart --name 'mixed prepend|native send echo reconciliation|native companion receipt history|a receipt scan cannot'
flutter test --no-pub --dart-define=DSH_NATIVE_SESSION=true test/chat/native_chat_wiring_test.dart --name 'mixed prepend|native send echo reconciliation|native companion receipt history|a receipt scan cannot'
```

补页请求尚未返回时，先送达命令完成事件。返回的历史中包含执行记录和同一步的更早同文回复。预期只显示一条已完成命令，附件保留，原回复换行键后阅读编号不变。随后编辑重发应复用已补入的历史，累计只查一次原生历史、只发一次 Dart 分叉，既不重复执行命令也不额外请求 Dart 历史页。

发送对账用例通过回环宿主记录实际的 `session/prompt` 请求，模拟原生通道返回实时增量和两页历史。检查回显比发送响应先到时只发一次，两个请求乱序回显时各自结清。合成消息、缺少请求 ID 或 ID 不匹配的消息均不清除待发送记录。停止和伙伴回复查找本机输入时排除带 `principal` 的来源。

伙伴回执测试固定首次快照游标，查两页历史，中间插入一条实时消息。以消息出现在界面为准，再核对第二页不会改变列表。查询期间替换快照或断开主机时，迟到的旧页应被拒绝。关闭原生读取后，检查同一请求只经 Dart 发出一次。

[伙伴重同步回归](../../app/test/companion/companion_agent_visit_test.dart)可在 `app` 下用 `flutter test --no-pub test/companion/companion_agent_visit_test.dart --name 'full room reconciles a replaced echo'` 单独复测。原序号被其他来源接管后，旧实现会把其他来源的回复保存到本机输入下。`d4d674fa` 改为按当前日志重新核对输入与步骤归属。若已经确认的本机回显消失，结束等待、提示失败且不自动重发。

## 发布后的开发分支

- [伙伴回执和发送对账](native-session-coverage.md#伙伴回执和发送对账)已接入。可在 `app` 下用 `flutter test --no-pub test/chat/native_chat_wiring_test.dart --name 'a receipt scan cannot'` 核对同一个历史页先查回执、后正式上翻时，只有后者能够结清待发送记录。伙伴完整会话以往会漏存同一步第二条回复，相关回归在修复前只收到第一句，修复后两句按顺序保存。
- [主聊天消息分组](native-session-coverage.md#主聊天消息分组)已接入原生同步与上翻。Dart 校验内容块类型后复用分组，主列表仍由 Flutter 渲染，旧版插件沿用通用解析。
- [分叉查页与命令回执](native-session-coverage.md#编辑重发与命令回执)已接入。主聊天读取缺失的提示词前缀时复用原生连接。命令上翻只合并新页，保留先收到的执行结果。
- [Android 阅读器搜索定位](native-session-coverage.md#android-阅读器搜索定位)使用对话框内的临时编号。补入更早的同文回复后，仍在窗口内的目标消息保留原来的阅读位置。主聊天列表、原生读取开关和写操作的归属均未变化。
- 历史翻页复用原生助手显示时间、播报与最终答案标记。原始事件和 Dart 回退均保留。
- 同步时按需读取草稿与最近 500 个持久行中的助手显示信息。重连快照从当前会话取回历史，避免把整份快照重复序列化。相关验收见[翻页与同步](native-session-coverage.md#向上翻页)。这些改动未进入 2.3.9。

## 2.3.9 已发布增量

- [原生会话](native-session-coverage.md)已覆盖 64 位附件大小、跨片段 Unicode 截断、工具和通知的跨端回放。回复使用事件中的轮次和步骤。向上补页时，同一步的首条回复仍可接管共享行键，阅读位置、分享选择和链接跟随原消息。旧格式回放没有步骤字段，保留空值。
- 性能和开发者引擎设置复用 [SettingsIndicator](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/SettingsIndicator.kt)。[设备测试](../../native/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/SettingsIndicatorTest.kt)检查轨道、滑块、单选标记、禁用行和从右向左布局。
- [清理看护 release14](../../guardian/README.md)删除了后台 Bash 配额与临时目录轮换。应用启动和文件浏览不再替换既有临时目录。已安装的旧模块独立于 APK，更新步骤见模块说明。手机内存不足仍可能触发系统终止进程。

## 历史协作记录（mh48e）

- 目标是完成 Android 原生迁移。用同一个日常应用验收，不发独立测试包，不中断用户正在使用的应用。
- 新房间按[协作说明](agent-routing.md)和当前用户指示分工。使用独立工作树，按文件划分任务。以集成分支的代码和回归结果核对完成度。
- 旧单的网关隔离和退出、凭据重绑、行键前插、开关持久化都已接入并有回归。旧房间最后三单 `t8xkdh`、`tjguwr`、`trajh2` 因直接唤醒失败，已改由独立工作树完成并集成。无需重复派单。

## 2.3.9 正式发布与更新检查

- [v2.3.9+12210409](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.9%2B12210409) 对应 [正式工作流](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50673607256)。已核对标签、提交、发布说明与唯一的签名 APK `dsh-pocket-2.3.9-arm64.apk`，422418330 字节。GitHub 记录的 SHA-256 为 `c0e5ed9fff35f2d9e75743798967688ca8ecc8995b9313d9d5d321f6fd0d5d8c`。
- 已核对更新快照、两份增量包的清单与 GitHub 资产摘要。用应用更新检查器从 2.3.8 查询，GitHub API 和模拟 API 限流后的发布页跳转都返回 2.3.9 与相同的 APK 摘要。模拟已安装本版时不会重复提示。未在手机上安装或应用补丁。
- 默认关闭时综合测试通过 948 项，跳过 9 项。开启态会话套件通过 508 项。Android 11 模拟器上的两项开关与单选指示测试已通过。
- 已修复蜂群点「正在进行」先展开任务、收起按钮被遮挡的问题。任务和动态详情互斥，叠起时清空详情。测试覆盖 71 个任务、7 位成员、键盘和成员退出过渡。
- 开发分支暂时保留已发布的版本号与说明，下次发布前需同步更新。**推送 main 会发正式版**。验证用 `ci/pocket-*` 的 push，勿用手动 workflow_dispatch 代替验证。发布前按 [AGENTS.md](../../AGENTS.md) 对照实际差异、版本号、用户可见行为和发布正文。

## 迁移到了哪里

1. **本机与远程主聊天**。本机和远程原生读取分别选择，正式默认均关闭，完整重启生效。远程资格限 Android SSH 与有 DSH 的已配对电脑。检查活跃主机、客户端、回环转发、Host 与有效 Cookie。中继、仅 Agent、子代理仍用 Dart。首屏才发现子代理会先退役原生，避免误记故障。端口、令牌或 Cookie 轮换会清理旧读取，防止同一连接上的多个会话相互挤掉。
2. **断线与后台**。远程后台 30 秒后暂停逐字显示，当前通话豁免，恢复前先关旧订阅。真实 DSH 0.3.0-rc.4 的静默订阅必须省略 `assistantStream`，显式 false 会被拒绝（`05b7e23`）。控制连接先恢复时，原生返回 `awaiting_snapshot`，等待发布后重新取得基线，期间不开放控制，不提前回退或重复注册（`463a57a`）。
3. **历史和持久行**。原生首屏保留 `hasMore`，上翻由原生同一注册请求 `session/page`，校验记录连续性，前插相邻页并保留实时游标（`ec5cccc`）。Dart 仍合并界面历史与分配行键。Kotlin 提供速度样本和最近 500 个持久行范围内的助手显示信息。只读 `rows` 能投影工具派发序号、手机任务、已记录审批结果、失败摘要与通知信息（`1856bec`）。
4. **已发布的附件处理**。`65ba49e` 隔离蜂群截图偏好。`ad52edc`、`07866ed`、`e974ccb` 补齐用户行图片和文件的只读元数据。单行超过 64 个附件或 60,000 个 UTF-16 单元时省略整组附件，标 `attachmentsTruncated`，保留正文。接收端区别缺省空列表和被省略的列表。原始附件对象、文件路径、二进制不进入投影。**行字段就绪不代表正式聊天已直接用原生列表展示。**
5. **仍在 Dart**。聊天持久行与界面状态、发送、取消、审批、提问、宿主请求和重连对账仍由 Dart 负责。禁止在现有读取桥重复发送操作。SSH 与配对隧道、凭据、中继及共享跨平台协议的保留边界见[完整清单](native-migration-inventory.md)。Flutter 仍是根入口，Agent、蜂群、服务及主要页面尚未全部原生化。

## 验证记录

各行分别记录当时的测试范围，存在重叠，不能累加。

| 范围 | 结果 |
| --- | --- |
| `1856bec` | 云端 verify 成功。本地 34 个会话测试文件，默认关通过 444、跳过 9，默认开通过 453。另 60 个相关文件通过 565，跳过两项截图，随后单独补跑。心跳与插件测试重复 12 轮共 168 项通过 |
| 真实隔离宿主 | 临时 HOME 和合成会话，不访问个人会话，不发模型请求。Flutter ChatController 经 StandardMethodCodec 对 JVM 插件，SSH 和配对网关分别并发 4 个会话，3 批标题更新均匹配。SSH 强制断开后 4 个注册保留；手动刷新其中一个只关闭并重开一个。两种连接各取同一页历史，与 Dart 返回的 4 条记录一致 |
| 长列表和工具 | 模拟宿主的 WebSocket 压缩关闭，首屏 500，4 次前插加期间新增一条，共 2,049 条。两次断线和两次手动刷新后序号、正文和行键正确。重复工具 ID 的两次调用分别被拒和成功，原生与 Dart 的行键、错误与通知一致 |
| `e974ccb` | 当时的本地验证。JVM 会话和插件 177 项、Dart 桥 35 项、蜂群亮暗截图 10 项通过，涉及的 Dart 文件分析无问题。另有 6 个合成截图检查「正在进行」展开、直接收起和叠起，均通过 |
| t1c8s 本地集成 | 原生模块 JVM 单测通过 284 项，含阅读器相关 44 项。手机上的 `/tmp` 是符号链接，改用真实目录作为测试进程的 `java.io.tmpdir` 后全套通过。未改凭据路径检查。Flutter 双态各通过 62 项，分别为 `native_chat_reader` 10 项、`native_chat_projection` 13 项、`chat_prepend_anchor` 25 项、`assistant_turn` 6 项和 `session_quote_scope` 8 项。改动的 Dart 文件静态分析通过。未跑完整云端工作流 |
| t1c8s 分叉与命令 | 原生模块和插件共 300 项通过。客户端消息操作和增量日志通过 50 项，未设置真实宿主地址的 3 项跳过。Flutter 相关 8 个文件默认关闭通过 170 项、跳过 9 项，开启通过 179 项。分叉查询覆盖成功、失败、空页与主机退出后迟到的响应。普通上翻仍接受没有更多历史的空页。相关 Dart 文件静态分析通过。未跑完整云端工作流 |
| t1c8s 主聊天消息分组 | 原生模块和插件通过 304 项，其中 SessionSyncTest 18 项。客户端通过 57 项，跳过 3 项真实宿主测试。Flutter 8 个相关文件在默认关闭时通过 199 项、跳过 9 项，开启时通过 208 项。随后补跑 [16 项主聊天接线回归](../../app/test/chat/native_chat_wiring_test.dart)，两态均通过。旧 Kotlin 缺少分组时新增的混合消息回放按预期失败，集成后通过。相关 Dart 文件静态分析通过。未跑云端工作流或真机验收 |
| **t1c8s 最终联合验收** | 本地跑完 CI 的 41 个 `session_tests` 文件。默认关闭通过 579 项、跳过 9 项，另补跑新增的联合回归 1 项通过。默认开启通过 589 项，已包含联合回归。分享面板另选 7 项，两态均通过。客户端 10 个测试文件通过 181 项，未配置 `DSH_LIVE_URL`，跳过 3 项。17 个改动的 Dart 文件静态分析通过。复核同一版原生代码的 JVM 报告，304 项全部通过。本轮未跑云端工作流 |
| **g5o0a 本地验证** `7e15de15` | 原生库 `assembleDebug` 成功，JVM 307 项通过，其中插件 19 项另重复 3 轮均通过。客户端 11 个文件通过 190 项，跳过 3 项需要真实宿主的测试。Flutter 分批运行，原有 41 个会话文件默认关通过 581 项、跳过 9 项，默认开通过 590 项。新增两个发送和停止文件两态各通过 116 项，另补跑回执和发送联合用例两态各 1 项。伙伴专项两态各通过 13 项。9 个改动的 Dart 文件静态分析通过。未运行云端工作流 |
| **g5o0a 发送对账** `2f9e87d6` | 合入 5 个回显回归后复跑 [主聊天接线测试](../../app/test/chat/native_chat_wiring_test.dart)，默认关通过 102 项、跳过 9 项，默认开通过 111 项。新增 5 项两态均通过。客户端 11 个文件通过 190 项，跳过 3 项真实宿主测试。对账相关 4 个 Dart 文件静态分析通过 |
| **g5o0a 回执联合验收** `e8689272` | 集成 5 项伙伴回执接线回归后，本地完整运行 `session_tests` 的 43 个文件，默认关闭通过 708 项、跳过 9 项仅适用于开启态的用例，默认开启通过 717 项、无跳过。另跑伙伴专项，两态各 13 项通过。原生库构建成功，JVM 307 项通过。客户端通过 190 项、跳过 3 项真实宿主测试。9 个改动的 Dart 文件静态分析通过。未运行云端工作流或真机验收 |
| **g5o0a 最终复核** `d4d674fa` | 修复伙伴重同步后沿用旧回显序号的问题。复跑 43 个会话文件，默认关闭通过 708 项、跳过 9 项，默认开启通过 717 项。伙伴专项含新增的两种回显替换场景，两态各通过 15 项。开启态另测数据库写锁和冷启动恢复，10 项通过。9 个 Dart 文件静态分析通过。Kotlin 与共享客户端代码同 `e8689272`，沿用上行结果 |
| 真机 | ADB 没有连接设备。锁屏、真实网络、进程恢复、滚动锚点、首字、内存、帧耗时、耗电未实测。JVM 与 Flutter 测试不代表真机性能。默认开启须等同机对照并由用户决定 |

参见[验收清单](native-session-coverage.md)、[同一应用验收](native-session-in-app.md)和[双态测试清单](../../.github/workflows/pocket.yml)。临时联调夹具在旧开发树的 `app/.dart_tool/` 和本机 `/tmp/mh-s4-codec/`，未入库，不作为新工作树的依赖。

## 下一步

1. 获准推送后，仅推送 `ci/pocket-g5o0a-native`，按提交号核对 verify、android-tests 和 settings-ui。保留 `session_tests` 双态清单。不要将上轮 `8f20c58a` 的结果记作本轮通过。
2. 按[真机步骤](native-session-in-app.md)在同一应用中对照开关两态，重点复测补页期间的同文定位、附件、分叉与命令回执。记录设备、版本、首字延迟、帧耗时与内存。切换主列表前还要在真机核对引用、伙伴回执和发送对账，保留完整 Dart 回退。
3. 按[迁移清单](native-migration-inventory.md)推进写操作所有权和幂等、Agent 与蜂群状态、系统服务、功能页面，最后再做根导航切换。真机验收可并行。不要把此次开发分支当成已发布成果。

## 旧房间的 20 次限制

设置页没有对应条目。以下是仓库实现，**未改动限额**。

- [peers.js 第 19、382–397 行](../../runtime/agent-host/lib/agents/peers.js#L382) 默认 `BUDGET = 20`。直接发送且要求答复时，取正在处理的请求或当前轮次的根上下文，按 `root.limit ?? BUDGET` 检查 `spent + lent`。后续子请求也会消费同一额度。普通留言不唤醒。旧房间的 `work(add)` 成功，随后三个定向 `send` 均返回 “this request has already led to 20 asks between agents”。[现有回归](../../runtime/tests/agent-peers.test.mjs#L145) 已单独复跑通过。
- [rooms.js 第 34、201、764–804 行](../../runtime/agent-host/lib/agents/rooms.js#L764) 建立房间上下文，房间唤醒和使用该上下文的询问共用 60 次。达到上限后房间暂停并询问用户。[第 961 行](../../runtime/agent-host/lib/agents/rooms.js#L961) 的 `#afresh` 重置房间计数。房间内发言不保证另一个根请求的计数跟着重置。
- 本次只能确定命中数值为 20，不能凭报错判定上下文在哪一步改变。若继续排查，跟踪 `started / took / call / #send` 与 `#wake` 传递的 room、limit、spent、lent，仅记录计数，不打印对话或凭据。两份运行时 `runtime/agent-host/lib/agents/` 与 `runtime/bridge/dsh-go-bridge/lib/agents/` 的 peers.js 和 rooms.js 内容一致。
