# DSH Pocket 2.3.6 发布交接 · 2026-12-20

承接 [S1b/S1c 进度交接](native-progress-2026-12-19-s1bc.md) 与 [蜂群交接](native-hive-handoff-2026-12-19.md)。本轮完成 S1b/S1c/S2 + Pi/ACP 修复，准备 2.3.6 发布。**测试一律 CI，禁本机跑重度测试**（用户新规）。

## 1. 发布内容（release/native-236）

工作树 `/root/workspace/pocket-native-236`，分支 `release/native-236`（基于 main `4ec067c`）。合并链：
- `feature/native-s2` @ `70fd302`（含 S0+S1a+S1b+S1c+S2，干净合并 0 冲突）。
- `fix/pi-detection` @ `4c0eac4`（Pi executable-not-found）。
- `fix/opencode-bash-hang` @ `63da523`（ACP halt interrupt-cancel）。hub.js 双修复自动合并 0 冲突，已核验 PI_ACP_PI_COMMAND 与 interrupt 均在。
- 版本 bump `2.3.5+1`→`2.3.6+1`（+1 占位，构建号 CI 按分钟戳）；RELEASE_NOTES.md 已写 2.3.6 实际变更。

| 模块 | 提交 | 实现 | 验证 |
| --- | --- | --- | --- |
| S1b sync 契约 | `353f83a` | claude | CI 绿 + 独立复核 7/7 PASS（opencode ds1214）|
| S1c 错误/4xx/quiet/白名单 | `0e0ef53` | qwen + agy 白名单测试 | CI 绿 + 佐证 13 项无阻断 |
| S2 主聊天接线（默认关闭）| `70fd302` | claude | CI 50516867581 验证中 + s2-review 子代理复核中 |
| Pi 修复 | `4c0eac4` | opencode | CI 50500436219 绿 |
| ACP halt 修复 | `63da523` | claude | CI 50515392322 绿 + 回归 16/16 |

原生路径（S1b/S1c/S2）由编译期开关 `DSH_NATIVE_SESSION` 控制，**默认关闭**，正式包行为不变。用户可见修复：Pi 启动、ACP bash 中断。

## 2. 发布门与步骤（AGENTS.md）

**门**：S2 CI 50516867581 绿 + s2-review 复核通过 + release 组合 CI 绿。S2 未过验证不得发布（不得把未完成写成已完成）。

步骤：
1. 确认 S2 CI 绿 + s2-review 无阻断；问题转 claude 修。
2. release/native-236 提交版本/RELEASE_NOTES/交接后，推 `ci/pocket-2.3.6` 触发 verify（组合验证）。
3. release CI 绿后，`git checkout main && git merge --ff-only release/native-236`（先核对远端 main 无新提交，禁强推），推 main 触发正式签名+公开发布。
4. CI 发布作业从 RELEASE_NOTES.md 读说明（缺失/空会失败）；核对 release tag 与 APK sha256。
5. 发布后若发现 notes 缺失，立即补 RELEASE_NOTES.md 并同步 GitHub Release 正文。

## 3. 分支拓扑（功能分支均未合 main；release/native-236 待发布）

- `main` @ `4ec067c`（2.3.5）。
- `feature/native-s1b-sync` @ `353f83a`、`feature/native-s1c-sync` @ `0e0ef53`、`feature/native-s2` @ `70fd302`。
- `integration/native-full` @ `f21208c`（S0+S1b+S1c+桥，文档 c32dfdf）。
- `fix/pi-detection` @ `4c0eac4`、`fix/opencode-bash-hang` @ `63da523`。
- `release/native-236`（发布准备，含上述全部 + 版本 + notes）。
- CI 分支：`ci/pocket-native-full`、`ci/pocket-native-s2`、`ci/pocket-pi-fix`、`ci/pocket-opencode-fix`（均已推，验证用，不发布）。

## 4. 下一步

1. **S3 隔离真机验收**（用户安装）：`--dart-define=DSH_NATIVE_SESSION=true` 构建独立调试包（包名 `io.github.kouzakiumi.dsh_pocket.rootdev`，不覆盖正式包），只连本机引擎与测试会话，按设计 §9 的 22 项清单逐项记录（订阅唯一性、断网重连、鉴权、发送/审批/提问不重复、草稿与持久行一致）。安装由用户操作。
2. **S4 SSH/电脑**：SessionTransport hostHeader、SessionOwner 主机身份含 hostHeader、静默切换 close+open quiet；先 Context7 查 OkHttp 手动 Host 头对 WebSocket 升级/连接池影响。
3. **S5 默认启用评估**：S3/S4 真机记录齐全、无双订阅/双发送/双审批、性能对照有结论后由用户决定；改默认值属发布行为，更新 RELEASE_NOTES。
4. Pi/ACP 修复随 2.3.6 内置运行时更新，覆盖安装+重启引擎后生效。

## 5. 复核非阻塞备注（S2/S3 需知）

- 4MiB 缓冲按 UTF-8 字节计数，较 `toString().length` 对中文更严（符合「编码后 JSON」设计）。
- baseline 快照 header/projections 沿用原快照模板，event 期间投影变化可能偏旧（S2 应用需知）。
- quiet 仅对新 Link 生效，静默切换需 close+open（符合 S4）。
- SessionOwner.sync 与 rows 一样入口捕获 connectionEpoch，open/foreground 后队列未执行 onConnectionStarted 即 sync 可能返回 null（S1a/P2 既有模式，S2 不调 background）。

## 6. 协作与路由经验（本轮）

- 蜂群实配：claude/qwen = step-5（high/xhigh），opencode = ds1214，agy = Helium（高速代码实现，避免长等待/工具调用）。派单只给任务范围/文件/基线/验收，不重复模型身份（污染上下文）。
- 双机制：蜂群跑并行主线，子代理做杂活且主控选模型；独立复核须与实现者不同型号（ds1214 复核 step-5 实现）。
- 测试一律 CI（`ci/pocket-*` 触发 verify，main 触发发布）；禁本机重度测试。轻量 node/analyze 可。
- Harness 重启丢房间资格与对话句柄：改直聊地址/名字重连；板卡持有者应为实现者，主控假持有会触发反复结项提示。
- ACP 成员（qwen/opencode）在 bash 执行中收消息会被中断（halt bug，已修 63da523，待部署）；修复部署前避免在成员忙碌时发消息。
- opencode peer 不稳定时独立复核改 ds1214 子代理（可靠）。