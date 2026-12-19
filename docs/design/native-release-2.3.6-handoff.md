# DSH Pocket 2.3.6 · 原生会话与发布交接

2026-12-20 更新。版本 `2.3.6+1`，构建号由发布流程按北京时间生成。正式包保持 `DSH_NATIVE_SESSION` 关闭。本文记录送验快照与核对入口，发布结果可从 [2.3.6 验证分支](https://github.com/KouzakiUmi/dsh-pocket/actions/workflows/pocket.yml?query=branch%3Aci%2Fpocket-2.3.6-signed)、[主线工作流](https://github.com/KouzakiUmi/dsh-pocket/actions/workflows/pocket.yml?query=branch%3Amain) 和 [发布页](https://github.com/KouzakiUmi/dsh-pocket/releases) 按提交核对。

## 一、基线与分支

- 上一正式版是 [2.3.5+12191731](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.5%2B12191731)，主线基线 `4ec067c`。`release/native-236` 的 `8bb3b7a` 已通过 `6584b6a` 合入 `feature/native-s2` 的 `18d29c4`，无需重复合并。
- [S1b/S1c 记录](native-progress-2026-12-19-s1bc.md) 保留原始实现历史。2.3.6 从主线基线生成单个签名快照，包含发布分支的完整文件树及本次修复。原开发分支保留用于追溯，后续开发从实际发布提交出发。
- `ci/pocket-2.3.6` 的[旧检查](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50536127632)针对 `8f3411f`，关闭态 4 个失败均为版本探测。新快照使用独立的 `ci/pocket-2.3.6-signed`；仅同一提交验证通过、签名有效且主线未变时快进主线。

## 二、会话切换与修复

| 职责 | 当前行为与维护入口 |
| --- | --- |
| 连接资格 | [LocalConnectionController](../../app/lib/state/connection_state.dart) 声明本机引擎支持原生读取。[ChatController](../../app/lib/state/chat_state.dart) 还要检查编译开关、Android、主机、客户端身份、传输和会话状态。回环地址本身不提供原生能力。 |
| 主会话 | 原生只替代一个主读取源。持久事件仍由 Dart 处理，原生草稿按行键合并。发送、取消、审批、提问和宿主请求保留在 Dart。重建不重复打开；拒绝后先关闭再回退。 |
| 重连 | [NativeChatFollow](../../app/lib/state/native_chat_follow.dart) 在首个发布通知前重连时，等待已有打开请求拿到首张基线，使用当前连接代次；收到基线前不放行控制请求。 |
| 测试隔离 | [SyncHarness](../../app/test/chat/support/session_sync_host.dart) 保留真实 HTTP 版本探测与 WebSocket，不再覆写活动主机，断连替换连接也无需增减容器覆盖项。原生通道由[主聊天接线测试](../../app/test/chat/native_chat_wiring_test.dart)单独模拟。 |
| 内置运行时 | Pi 启动使用已解析路径；团队中断清空 ACP 后续队列，普通停止保留队列。原接收方可以给已答复的本机询问补发结果；停止、失败或发起方已离开的询问不能重新唤醒。宿主与桥接端保持一致。 |

## 三、复核与复现

- [发布工作流](../../.github/workflows/pocket.yml) 的 `session_tests` 同一份清单跑两次：默认关闭、`--dart-define=DSH_NATIVE_SESSION=true`。包含版本探测、首帧前后重连、回退、草稿、审批、手机路由、模型及会话切换。宿主转发、成员消息、房间及 ACP 队列另有回归。
- 本地在 `app/` 执行 `flutter test --no-pub --concurrency=2 -r expanded test/chat/`，开启态追加上述编译参数。`DSH_TEST_FONT_DIR` 使用工作流的三份字体别名。`DSH_DRAFT_CLASSPATH` 由同次构建的 `draftBridgeClasspath` 提供；缺少类路径时 JVM 回放和探针跳过，需在 CI 查看真实执行结果。
- 同环境对照 `4ec067c`，按测试名称区分本版回归和历史差异。仓库不跟踪本机 `goldens/`，不自动覆盖预期图。旧版平台示例对照依赖当前 Android 分支未携带的 iOS 与鸿蒙文件。模型面板按实际可选项检查，队列按消息来源和真实操作回调检查；Windows 测试等待缓存落盘并区分系统与访客路径。
- 发布检查依次核对：验证分支 `verify`；主线 `verify` 和 `build`；`sign` 的包名、版本与证书；`release` 的目标提交、[发行说明](../../RELEASE_NOTES.md)、唯一 arm64 APK 和 SHA-256。`delta` 是独立的增量包作业。

## 四、后续边界

本版不启用原生读取。下一阶段是隔离安装的 Android 真机验收，参考[原生会话覆盖清单](native-session-coverage.md)，重点测前后台、重新登录、切主机、首字延迟和读源互斥。SSH、电脑连接与默认启用分别留到后续阶段。升级 2.3.6 后需重启引擎以载入内置运行时。
