# DSH Pocket 2.3.6 发布交接 · 2026-12-20（电脑接续版）

承接 [S1b/S1c 进度交接](native-progress-2.3.6-handoff.md) 与 [蜂群交接](native-hive-handoff-2026-12-19.md)。**发布尚未完成**：S2 生产逻辑已验证正确，但测试 harness 全套件验证未闭环（本机内存不足，转电脑继续）。

## 1. 当前状态总览

| 模块 | 分支 / 提交 | 状态 |
| --- | --- | --- |
| S1b sync 契约 | `feature/native-s1b-sync` @ `353f83a` | ✅ CI 绿 + 独立复核 7/7 PASS |
| S1c 错误/4xx/quiet/白名单 | `feature/native-s1c-sync` @ `0e0ef53` | ✅ CI 绿 + 佐证无阻断 |
| S2 主聊天接线（默认关闭）| `feature/native-s2` @ `18d29c4`（WIP）| ⚠️ 生产逻辑复核可接受；测试 harness 精修中，全套件未验证 |
| 完整集成 S0+S1b+S1c | `integration/native-full` @ `c32dfdf` | ✅ CI 50500349860 绿 |
| Pi 修复 | `fix/pi-detection` @ `4c0eac4` | ✅ CI 50500436219 绿 |
| ACP halt 修复 | `fix/opencode-bash-hang` @ `63da523` | ✅ CI 50515392322 绿 + 回归 16/16 |
| peer 消息修复 | `fix/peer-messaging` @ `84aea44`（含 `bbad66f` room 资格）| ✅ 轻量回归 22+63 绿；待 CI |
| 发布准备 | `release/native-236`（见 §3）| ⚠️ 待 S2 全套件绿 |

以上分支均已推 origin。原生路径由编译期开关 `DSH_NATIVE_SESSION` 控制，**默认关闭**，正式包行为不变。

## 2. S2 调试详情（电脑接续重点）

**生产逻辑已验证正确**：s2-final-review（ds1214）复核 eac24f8 可接受（源令牌互斥、回退 close 顺序、首发送跨回退等待、不双发送/审批、P2/S1a 冻结）。失败均为**测试 harness 问题**，非生产 bug。

S2 提交链：`70fd302`（接线）→ `6e48e4b`（harness container 初始化）→ `d0a434a`（显式 baseline 契约+epoch+15s 首快照超时+CI 关闭态回归）→ `eac24f8`（首发送跨回退等待+mock 契约）→ `bf90114`（wiring/stream_rebuild_guard/session_sync_draft harness）→ `18d29c4`（WIP：activation_discovery 隔离精修）。

已修测试根因：
- wiring 9 项超时：mock 在 open reply 前发 published 被 generation gate 丢弃→改 open 回复后发；mux rebaseline fixture 的 snapshot.records 须包 `{'type':'event','event':...}`。
- stream_rebuild_guard「Mocked response」：fake client 用 DshHttpCarrier 被开启态生产 native 接管触发真实 WebSocket→改 FakeRpcCarrier。
- session_sync_draft / activation_discovery：loopback harness（local+android）开启态命中 `_nativeEligible` 进 native→MissingPlugin/fallback 竞态。

**18d29c4 WIP 精修方向（关键）**：`bf90114` 曾用 DartSyncCarrier 隐藏 DshHttpCarrier 类型，但破坏了 `session_activation.dart` release 探测（`carrier.hostVersion` 变 null、激活缓存失效，activation_discovery 关闭/开启态都 4/4 失败）。`18d29c4` 改为：SyncHarness **保留真实 DshHttpCarrier**（activation 契约不变），仅 `activeHostProvider.overrideWith(_DartSyncHost.new)` 覆盖为**非 local** HostRef（`HostRef.computer('dart-sync-test')`）使 `_nativeEligible=false`。文件 `app/test/chat/support/session_sync_host.dart`。

**待验证（电脑做）**：
1. 本机/电脑跑整个 `test/chat/` 目录两态（`--no-pub --concurrency=2`，`DSH_TEST_FONT_DIR` 字体；开启态加 `--dart-define=DSH_NATIVE_SESSION=true`），确认 18d29c4 修好 activation_discovery 且无其它 harness 受影响。本机内存不足跑不全，电脑跑。
2. 若仍有失败，按同类隔离思路修（保留真实 carrier，覆盖 activeHostProvider 非 local；勿隐藏 carrier 类型破坏 activation）。
3. 全绿后提交 feature/native-s2，re-merge release/native-236，推 ci/pocket-2.3.6 触发 CI 全套件绿。

## 3. 发布门与步骤（AGENTS.md，未完成）

**门未过**：S2 全套件（关闭+开启态）CI 绿。不得把未完成写成已完成。

release/native-236 当前含：S2 bf90114（**注意：需 re-merge 18d29c4 WIP 及后续修复**）+ Pi 4c0eac4 + ACP halt 63da523 + peer messaging bbad66f/84aea44 + 版本 2.3.6+1 + RELEASE_NOTES.md（含全部修复）+ 本交接。

步骤：
1. 电脑完成 S2 全套件验证（§2），修到全绿，提交 feature/native-s2。
2. `cd /root/workspace/pocket-native-236 && git merge feature/native-s2`（re-merge 最新 S2）。
3. 推 `ci/pocket-2.3.6` 触发 verify，确认全套件绿（node+Kotlin+session+flutter 两态）。
4. CI 绿后核对远端 main 无新提交：`git checkout main && git merge --ff-only release/native-236`（禁强推），推 main 触发正式签名+公开发布。
5. CI 发布作业从 RELEASE_NOTES.md 读说明；核对 release tag 与 APK sha256。发布后若 notes 缺失立即补并同步 GitHub Release。

## 4. 分支拓扑（均已推 origin）

- `main` @ `4ec067c`（2.3.5，未动）。
- `feature/native-s1b-sync` @ `353f83a`、`feature/native-s1c-sync` @ `0e0ef53`、`feature/native-s2` @ `18d29c4`（WIP）。
- `integration/native-full` @ `c32dfdf`（S0+S1b+S1c+桥）。
- `fix/pi-detection` @ `4c0eac4`、`fix/opencode-bash-hang` @ `63da523`、`fix/peer-messaging` @ `84aea44`。
- `release/native-236`（发布准备，待 re-merge 最新 S2）。
- CI 分支 `ci/pocket-2.3.6` 等（验证用，不发布）。

## 5. 测试政策与协作经验

- 重度测试（Gradle/APK）一律 CI；**轻量本机 flutter test（单文件/目录）经用户批准可用于调试**，但本机内存不足跑不全 chat 目录，电脑跑全套件。
- 蜂群 peer 消息回流有独立 bug（reply_to 已答 ask 被拒→note 不唤醒），fix/peer-messaging @84aea44 已修（待部署）；部署前 peer 完成报告可能不自动唤醒主控，需主动 peers_read 或用户提示。**收尾改用子代理模式**（子代理回报可靠）。
- 独立复核须与实现者不同型号；静态复核与 CI 实测可能脱节，运行时问题须本地跑测试复现（本次 S2 教训）。
- Harness 重启丢房间资格/对话句柄，改直聊重连。

## 6. 后续阶段（发布后）

S3 隔离真机验收（用户安装，`--dart-define=DSH_NATIVE_SESSION=true` 独立调试包 rootdev，设计 §9 22 项）；S4 SSH/电脑（hostHeader、静默 close+open）；S5 默认启用评估。Pi/ACP/peer 消息修复随 2.3.6 内置运行时更新，覆盖安装+重启引擎生效。