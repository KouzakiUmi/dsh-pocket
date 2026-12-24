# DSH Pocket 原生重构 · S1b/S1c 进度交接 · 2026-12-19（晚）

> 历史交接：补回 `origin/integration/native-full` 的 `c32dfdf8` 验证记录。下文的运行号、工作树和待办仅指 12 月 19 日当时的状态，不是本版 CI 结果。现状见[迁移清单](native-migration-inventory.md)。

承接 [蜂群交接原稿](https://github.com/KouzakiUmi/dsh-pocket/blob/8f7d78b05c43d32e6fc8be8ad3059e8b490362e8/docs/design/native-hive-handoff-2026-12-19.md)。本轮蜂群完成 S1b、S1c 与 S0+S1b+S1c 完整集成；测试一律上 CI（用户新规：本机测试已阻塞，禁止本机跑测试）。

## 1. 本轮完成

| 项 | 分支 / 提交 | 实现者 | 状态 |
| --- | --- | --- | --- |
| S1b sync 契约 | `feature/native-s1b-sync` @ `353f83a` | claude（step-5） | 已提交；Dart 桥+探针 27/27（本机验，重启前）；Kotlin 218/218（实现者报）；独立复核进行中 |
| S1c 错误码/4xx/quiet/白名单 | `feature/native-s1c-sync` @ `01ae8e7` | qwen（step-5）实现 + agy（Helium）白名单测试 | 已提交（`4fd3079` 实现 + `01ae8e7` 纳入白名单测试）；链于 S1b 之上 |
| 完整集成（S2 前置） | `integration/native-full` @ `d3dea63` | 主控 | S0 干净合并（`0e370bb`，0 冲突）+ CI 桥测试（`d3dea63`）；链含 bridge+S0+S1a+S1b+S1c |
| Pi executable-not-found 修复 | `fix/pi-detection`（基于 main，未提交） | opencode（ds1214） | 根因+最小修复+反例测试；install test 25/25（本机验）；部署待用户同意 |

S1b 实现要点：修复 `Epoch.snapshotFrame`；`SessionRows.draft` 仅草稿尾部、分清历史裁窗/草稿缺行/字段截断；`SessionSync` 无损 wire 转交（`rawData`、`JSONObject.NULL`→null、递归 Map/List）、2048/4MiB 溢出、gap/旧 cursor/超前 cursor 转 baseline、快照 records 重建并清 `activeAttempt`；`SessionOwner.sync` 传输队列原子取值 + lifetime/generation/epoch/watch/registration 双门控；`NativeSessionPlugin.sync` 复用 `pendingRows` 恰回一次；Dart `NativeSessionSync`/`NativeSessionDraft` 严格解析。

S1c 实现要点（主控代码审查通过）：`SessionTransport` 握手非 401/403 的 4xx → 清订阅报 `REFUSED` 停重连（修复无限重试）；`onStopped` 三参 `(SessionWatch, Reason, String?)` 传 `stopped.code`；`SessionWire.follow` 增 `assistantStream` 参数支持 quiet；`SessionMux` 帧/路径白名单（`$events`/`session/follow`/`cancel`/`api/remote.mux`/`api/session/page` 放行，其余拒绝）；agy `SessionWhitelistTest` 10 例（放行/拒绝/边界/端到端抓包）。

## 2. 分支拓扑（均未合 main；合 main 触发正式发布）

- `main` @ `4ec067c`（2.3.5 发布，未动）。
- `feature/native-s1b-sync` @ `353f83a`（S1a→S1b）。
- `feature/native-s1c-sync` @ `01ae8e7`（S1b→S1c→白名单测试）。
- `integration/native-full` @ `d3dea63`（S1c→S0 合并→CI 桥测试）；工作树 `/root/workspace/pocket-native-full`。
- `integration/native-s0-s1a` @ `b67dd5b`（桥+S0+S1a 基线，已验收）；工作树 `/root/workspace/pocket-native-integration`。
- `fix/pi-detection`（Pi 修复，未提交）；工作树 `/root/workspace/pocket-fix-pi`。

## 3. 验证（CI 为准）

- **CI 全绿**：refactor 运行 `50500349860`（`ci/pocket-native-full` @ `f21208c`，含 refusal cancel flush 修复）verify 7m10s 全过（node + Kotlin `BUILD SUCCESSFUL` + session 逻辑 + flutter 屏幕套件含桥测试）；Pi 运行 `50500436219`（`ci/pocket-pi-fix` @ `4c0eac4`）verify 6m52s 全过。旧运行 50499294584/50499564644 已取消/取代。
- CI 缺口已补：`native_session_bridge_test.dart` 原不在 flutter 套件，本轮纳入（`d3dea63`）。
- 独立复核（ds1214，与 claude/qwen step-5 不同型）：**S1b 7/7 PASS**（opencode a8，整体接受）；**S1c 佐证 13 项无阻断**（s1bc-review 子代理读码审查）；opencode S1c 最终复核进行中。
- 非阻塞备注（S2 需知）：①4MiB 按 UTF-8 字节略严于契约；②baseline 快照 header/projections 沿用原快照模板，event 期间投影变化可能偏旧；③quiet 仅对新 Link 生效（静默切换需 close+open，符合 S4）。
- 本机已验（重启前/轻量）：S1b Dart 27/27、Pi install 25/25、集成基线 Kotlin fresh 196/196 + Dart 23/23。**此后测试一律 CI。**

## 4. Pi 修复（顺带）

根因（opencode 独立复现）：`runtime/direct/processes.mjs:24-27` 把 `direct/bin` 从子进程 PATH 过滤，`pi-acp` 内部 spawn `pi` 时 ENOENT；引擎本身探测得到 Pi（非探测缓存）。修复：`hub.js`（agent-host + bridge）给 `acp:pi` 传 `PI_ACP_PI_COMMAND` 绝对路径（chroot rootfs→guest 映射），尊重用户显式覆盖。部署需用户同意：运行时更新+重启引擎，或快速 workaround `ln -s /opt/dsh-app/direct/bin/pi /usr/local/bin/pi` + 重开座位。

## 5. 下一步

1. opencode S1c 最终复核回报后结项 S1 复核；opencode bash 卡住+发指令 bug 由 claude 修复中（`fix/opencode-bash-hang`，`peers.js` halt 中断路径）。
2. S2 本机引擎主聊天接线（设计 §8）：`ChatController._listen` 源令牌互斥、原生适配器与 Dart watch 同事件契约、仅 `HostKind.local`、只替换草稿尾部、可回退、单有效读源。完整集成 `integration/native-full` 已备 S2 前置。
3. S3 隔离真机验收（用户安装）；S4 SSH/电脑；S5 无收益不启用。
4. Pi 修复部署（用户同意）；`fix/pi-detection` 提交并走 CI。

## 6. 协作与路由（本轮实配）

- 蜂群默认：claude/qwen = step-5（high/xhigh），opencode = ds1214，agy = Helium（高速代码实现，避免长等待/工具调用）。
- 双机制：蜂群跑并行主线，子代理做杂活且主控选模型。独立复核须与实现者不同型号。
- Harness 重启会丢房间资格与对话句柄；改直聊地址/名字重连成员。
- 测试一律 CI（`ci/pocket-*` 触发 verify）；禁本机跑测试。
