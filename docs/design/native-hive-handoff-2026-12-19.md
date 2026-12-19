# DSH Pocket 原生重构 · 蜂群交接 · 2026-12-19

本文自包含，供蜂群模式接手。主代理本轮已完成 2.3.5 发布与 S0/S1a，S1b 起交由蜂群。先读本文与 [第三阶段迁移设计](native-session-production-switch.md)（在 `feature/native-switch-design`），再按 [蜂群分工](agent-routing.md) 派单。

## 1. 当前状态

- **正式版 2.3.5 已发布**：[v2.3.5+12191731](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.5%2B12191731)，main `4ec067c`，CI 运行 50470827882 全 success。唯一资产 `dsh-pocket-2.3.5-arm64.apk`（422344602 字节，sha256 `e2e0bd1ed5b567e5b4b54998e72bf91782e20e6f8290de1a0784073ce2851dcf`）。含原生只读传输层 + 探针专用生命周期宿主 + 隔离探针；**正式聊天仍全 Dart，原生只读路径默认关闭、未接主聊天**。
- 生产桥第一/二阶段 + 加固、S0、S1a 已完成并各自推送功能分支（未合 main）。S1b 起待实施。

## 2. 分支拓扑（均未合 main；合 main 会触发正式发布）

| 分支 | 尖端 | 内容 | 基线 |
| --- | --- | --- | --- |
| `main` | `4ec067c` | 2.3.5 发布 | origin/main 同步 |
| `feature/native-session-bridge` | `f754297` | 探针→生产桥 P1/P2/加固 + 交接段落 | main |
| `feature/native-s0-host-listener` | `80b6a7f` | S0 宿主请求监听抽取（纯 Dart） | main |
| `feature/native-s1-contract` | `eaef912` | S1a 终身/身份/注册（Kotlin `026ef76` + Dart `eaef912`） | bridge `f754297` |
| `feature/native-s1b-sync` | `c4486d7` | S1b **WIP 半成品（不可编译）**，见 §5 | S1a `eaef912` |
| `feature/native-switch-design` | `5e1489e` | 第三阶段设计 + S0/基线修正 | bridge `7252631` |

生产桥关键提交（在 `feature/native-session-bridge`）：`7252631` P1（生产通道+默认关闭 Dart 封装）→ `29b0d1f` P2（有界 rows+修复 open 阻断）→ `b89f5bb` 加固 A–H → `f754297` 交接。

**整合建议**：S2 需要 S0 + S1（a/b/c）+ 生产桥。建议蜂群先建集成分支，把 `feature/native-session-bridge`（含 P2）、`feature/native-s0-host-listener`、`feature/native-s1-contract` 合并（文件大体不相交：S0 改 `packages/dsh_client/session_api.dart`；桥/S1 改 `native/` 与 `app/lib/state/native_session_bridge.dart`、`app/android/.../nativeui/`），冲突主要在 `native_session_bridge.dart` 与插件注册行，按 S1a 版本为准。S1b/S1c 在 `feature/native-s1b-sync`（含 S1a）上接续。

## 3. 已确认的 7 项决策（主代理与 Astra 讨论后用户确认）

1. **开关**：S0–S3 仅编译期常量 `DSH_NATIVE_SESSION`（默认 false）；S5 放量前再加编译期门控下的运行时 opt-in。
2. **范围**：S2 仅本机引擎（按 `HostKind.local`+HTTP+获准回环+非子代理判定，**不能只看 127.0.0.1**，SSH/电脑本地转发也用它）；SSH/电脑延后 S4（需 Host 覆盖）；中继永久 Dart；`::1` 不放行（network_security_config 只允许 127.0.0.1/localhost 明文）。
3. **指标**：S2 不扩契约，速度/首字显示「未知」非 0；S5 前再评估按 attempt 去重的无内容统计。
4. **持久行**：S2 只替换草稿尾部，持久行以 Dart 为准；「去 Dart transcript」单列第四大阶段（需补富字段并迁移分叉/历史/命令/伙伴回执/发送对账读者）。
5. **多主机**：一引擎一 owner、单活动主机多会话；共享桥为同一 HostRef/client 统一分配 binding（`NativeSessionBindings` 已在 S1a 加入）；有并发需求才拆。
6. **后台**：S2 不调原生 `background()`（其会取消全部订阅）；S4 复刻远程「离开 30s 停逐字、保留持久/审批、通话豁免」；全停会卡回显与 waitForSync。
7. **P2 契约**：冻结已加固 P2，S1 单线统一改（lifetime/binding/registration → 原子 sync/错误码/恰回一次），不回填 P2。

## 4. 已完成与验证（主代理每阶段亲自复跑）

| 阶段 | 提交 | 验证 |
| --- | --- | --- |
| 探针轮（生命周期宿主+探针） | main `e8dac1e`/`063b734` | Kotlin 172、Dart 探针 12、草稿桥 33 |
| 生产桥 P1 | `7252631` | Kotlin 176、Dart 6 |
| 生产桥 P2（rows+open 阻断修复） | `29b0d1f` | Kotlin 187、Dart 10 |
| 加固 A–H | `b89f5bb` | Kotlin 190、Dart 10 |
| S0 宿主请求监听 | `80b6a7f` | dsh_client 全量 3199 通过/35 跳过/2 环境失败（独立 TMPDIR 通过）；关键 5 文件 60/60 |
| S1a 终身/身份/注册 | `026ef76`/`eaef912` | Kotlin 196、Dart 桥 16+探针 7=23 |

独立复核：桥 P1（Astra）发现 open 状态污染阻断已修；P2（Opus）无阻断、A–H 采纳；S0/S1a 主代理审查+复跑。**S1b/S1c/S2 尚需独立复核**（路由要求实现者不承担唯一验收）。

## 5. 待办（蜂群接手）

### S1b · sync 与事件转交（WIP 半成品，`feature/native-s1b-sync` @ `c4486d7`，**不可编译**）
**已有未完成的骨架（Step 5 停止前留下，已提交为 WIP，勿当作可运行成果）**：
- `SessionSync.kt`（新）：2048 条/4MiB 缓冲、snapshot/溢出/gap 转 baseline、org.json→StandardMethodCodec Java 集合转换、从 transcript 合成当前 baseline、调用 `SessionRows.draft`（**尚未实现**）。
- `DshEvents.kt`（改）：SessionLogEvent 保留原始 wire JSON 供无损转交。
- `SessionFollow.kt`（改）：接入 sync.add/snapshot/retire；**`snapshotFrame` 变量未声明（约 :74/:130/:133 引用），当前不可编译**。
**蜂群接手须先**：声明 `snapshotFrame`（publish 时留住原始快照帧）修复编译；再实现 `SessionOwner.sync`、`SessionRows.draft`、`NativeSessionPlugin.sync`、Dart sync 类型与全部测试。未跑过任何测试。
交付目标：`SessionOwner.sync(lifetime,session,registration,sinceSeq)`→{generation,registration,baseline,cursor,events[],snapshot?,draft{durableCursor,items[],truncated}}、插件 sync（Result 恰回一次）、Dart sync 类型、测试。冻结 P2/S1a。
**设计结论（Opus 与 Step 5 一致，供参考）**：
- 事件缓冲按会话挂 SessionFollow/SessionWatch，仅传输队列线程读写、无需新锁。入缓冲点：`SessionFollow.kt:79-92` 已校验 SessionLogEvent 且 `seq==cursor+1` 分支、`transcript.apply` 之前（跳过重复与流分片）。转 baseline 点：`Epoch.publish(snapshot)`（首连/重连/补页完成）清缓冲并标下次 sync 为 baseline+isResync；`resync()`/`retire()` 同样清缓冲置 baseline。
- 线格式：SessionLogEvent 编码 `{seq,time,type,data: rawData?:data}`（Dart `SessionLogEvent.fromJson` 读这组）。JSONObject/JSONArray 须递归转 Map/List，`JSONObject.NULL`→null，不能直接交 StandardMethodCodec。上限 4MiB（入缓冲 `toString().length` 累计）+2048 条，超任一转 baseline。
- baseline 快照：Kotlin `SessionSnapshotEvent` 未留原始帧（header/projections 已解析）；要么 publish 时留住原始 header/projections/cursor/hasMore/assistantStream，要么从 transcript 重建。
- 原子取值无需改传输层：`readRows` 回调本就在队列线程，sync 照搬 `SessionOwner.rows`（约 211-238）在回调里一次取缓冲事件+草稿尾部。门控沿用 rows 入口+deliver 两处检查，各加 `sessions[session]?.id==registration`。
- 草稿尾部：`transcript.items` 为 LiveChatItems 时 durableLength 之后即草稿；SessionRows 需加只取草稿尾部入口，分清历史裁窗/草稿缺行/字段截断（沿用各行 `*Truncated`）；durableCursor=transcript.cursor。
- cursor 一致性：返回 `seq>sinceSeq` 事件，cursor=末事件 seq；无新事件 cursor==sinceSeq；最旧缓冲 `seq>sinceSeq+1` 转 baseline；`sinceSeq>transcript.cursor`（Dart 跑前面）也转 baseline。
- 插件复用现有 `pendingRows`/`failPendingRows`（attach/detach/onDetachedFromEngine 三路径统一回错）即满足 Result 恰回一次。

### S1c · 错误码/4xx/quiet/白名单（S1b 后）
`stopped.code`（远端错误码如 session/not-found）；SessionTransport 握手非 401/403 的 4xx（400/404）停止重连报 REFUSED（现状 onFailure 只区分 401/403 其余重试）；SessionWire quiet（assistantStream 可关）；帧/路径白名单测试（$events 打开、session/follow、cancel、api/remote.mux、api/session/page）。Host 头实际设置留 S4。

### S2 · 本机引擎主聊天接线（S0+S1 验收后，开关关闭）
按设计 §8 S2：ChatController 源令牌互斥（`_listen` 切换点），原生输出与 Dart watch 同事件契约（持久事件转交 Dart），审批/提问/会话状态走 S0 的 `watchHostRequests`，只替换草稿尾部，可回退、单有效读源、不双发送/双审批。资格判断见决策 2。

### S3+（留待用户/真机）
S3 隔离真机验收（22 项清单见设计 §8）；S4 SSH/电脑（Host 覆盖、重登、静默、耗电）；S5 无收益不启用。安装由用户操作。

## 6. 路由偏好（用户指示）

- **长实现任务用 Step 5 xhigh**（stepfun/step-5，额度充足、较快）；**Opus（kiro-native/claude-opus-5.5）慢，只做短任务/复核**，勿给长任务（本轮 S1 整段给 Opus 曾上下文耗尽、S1b 给 Opus 22 分钟无产出后改 Step 5）。
- Codex（kxyai-codex/gpt-6.3-astra）额度低（约 6%），谨慎派单；复核位由 Opus 接替。
- 独立复核须与实现者不同模型。蜂群成员默认模型见 [agent-routing.md](agent-routing.md)。
- 子代理可再委派；团队模式（team_task_*）可并行。

## 7. 验证命令

Kotlin（任一含 native 的工作树）：
```bash
source /root/dev/env.sh
export TMPDIR="$PWD/native/.gradle/temp"; mkdir -p "$TMPDIR"
export JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$TMPDIR"
(cd native && ./gradlew --offline --max-workers=2 \
  -Pandroid.aapt2FromMavenOverride="$ANDROID_HOME/build-tools/36.0.0/aapt2" \
  -PdraftFlutterJar="$FLUTTER_ROOT/bin/cache/artifacts/engine/android-arm64/flutter.jar" \
  testDebugUnitTest assembleDebug)
```
Dart 桥/探针（app 目录）：
```bash
export DSH_TEST_FONT_DIR="/root/workspace/pocket-dsghw-follow/native/.gradle/fonts"
flutter test --no-pub --concurrency=2 -r expanded \
  test/state/native_session_bridge_test.dart test/agents/native_session_probe_test.dart
```
Dart 客户端（packages/dsh_client）：`dart pub get --offline && dart test --concurrency=2`。

## 8. 环境注意

- **本机构建完整 APK 受 bash 工具槽内存限额限制**（默认堆/降堆双 JVM/CI 式内联均曾被杀）。用**持久终端**（terminal_open）+ 低内存内联 Kotlin 配置（Gradle 1536m、workers=1、parallel/caching 关、`kotlin.compiler.execution.strategy=in-process`）可成功；构建后恢复 `app/android/gradle.properties`。
- dsh_client 全量有 2 个 `companion_screen_memory_store_test` 文件系统环境失败（/tmp 符号链接/挂载号），用独立 `TMPDIR=$(mktemp -d /dev/shm/dsh-test.XXXXXX)` 复测通过，**非生产问题，勿改断言绕过**。
- 新工作树跑 Flutter 测试需：`flutter pub get --offline`；字体用上面 DSH_TEST_FONT_DIR 既有目录；guardian ZIP 从已有工作树 `app/assets/guardian/` 复制（git 忽略，不提交）。
- 不记录凭据或聊天正文；探针/桥用合成回环主机与临时 cookie。

## 9. 关键风险（设计 §10.1）

两套 transcript 并存（按行键去重、Dart 已落库为准）；握手 4xx 无限重试（S1c 修）；会话删除后用户留原地（S1c stopped.code）；超 240k 草稿（b89f5bb 已逐字段截断，S2 草稿不完整回退）；速度/首字指标缺失（决策 3）；OkHttp Host 头与宿主双 follow 限制待 S3/S4 验证。

## 10. 发布约束（AGENTS.md）

推送 main 触发正式签名发布；发布前必须更新根目录 RELEASE_NOTES.md（写明实际变更、不得空/通用、不得把未完成写成已完成），CI 从该文件读说明。功能分支推送不触发发布。当前所有功能分支未合 main。