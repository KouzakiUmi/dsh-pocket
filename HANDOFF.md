> **最新交接**　[Android 原生应用集成](docs/design/android-native-handoff-2026-12-26.md#原生应用集成)。本地实现 `d6fbb920` 已合入 main，2.3.24 的签名包与构建号以 [GitHub Release](https://github.com/KouzakiUmi/dsh-pocket/releases/latest) 为准。升级基线为 2.3.23。手机只做轻量检查，重型验证交给 CI。下方为历史记录。

# 正式 Android 宿主在前台服务存活期间重启引擎

本轮从 `7807df51` 接续。网络回调重构和回归已合入本地 `main`，代码及测试落点为 `2c7e5088`。远端 `origin/main` 和正式版 2.3.23 仍为 `8245d304`。未推送、发布或安装。版本号和发布说明保持不变。

## 已改文件与运行路径

| 本地主线提交 | 改动 |
| --- | --- |
| `a7f5e3c1` | [RuntimeController](app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/RuntimeController.kt) 和 [DshService](app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/DshService.kt) 通过 [RuntimeNetwork](app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/RuntimeNetwork.kt) 协调运行编号、系统注册和 DNS 写入。复用 [NetworkAccess](native/core-platform/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/core/platform/background/NetworkAccess.kt)。[RuntimePlugin](app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/RuntimePlugin.kt) 首次发送和控制器后续推送共用状态事件格式。 |
| `a1c32309` 经 `bfdcc860` 合入 | [Flutter 回归](app/test/runtime/runtime_bridge_parsing_test.dart) 用同一条 RuntimeBridge 订阅回放[七个状态事件](app/test/fixtures/runtime_network_restart.json)，检查重启时清空旧记录、新限网解除后保留新时间。 |
| `2c7e5088` | [RuntimeNetworkRestartTest](app/android/app/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/RuntimeNetworkRestartTest.kt) 新增四项回归。[Gradle](app/android/app/build.gradle.kts) 把共享样本加入测试资源。[Android 集成作业](.github/workflows/pocket.yml)和[构建脚本](tooling/build-pocket.sh)均选中该类和已有 AutoRestartPolicyTest。Flutter 用例已在 session_tests。 |

引擎退出时立即撤销旧回调。自动重启直接调用 `startProcess()`，即使服务没有收到新的 `ACTION_START`，也会在主线程按当前运行重新注册。旧 DNS 事件到达时和排队写入前都会检查归属。同一运行中服务换代时，旧服务销毁不会清掉新服务的限网记录。正式主聊天资格、读写路径和审批没有变化。独立壳仍不能仅凭回环地址认定本机引擎归属。

## 验证边界

手机只做轻量检查，重型验证交给 CI。已核对调用链、两端事件字段、七帧 JSON 的值和类型、测试资源路径、CI 清单、版本号和发布说明。`git diff --check` 及构建脚本和 Android 集成步骤的 `bash -n` 语法检查通过。独立复核已覆盖生产改动和四项回归。

JVM 用例用可控队列和模拟的系统注册驱动生产组件，在临时目录核对 `etc/resolv.conf` 的实际内容。七帧样本覆盖先注册再就绪的时序。引擎先就绪时，注册会再推送一次当前状态，另有用例检查。Flutter 端用模拟平台通道解码同一份样本。尚未在 Android 上实际启动服务、终止引擎或触发系统限网。

开工前刷新并核对全部 66 个远端分支、全部本地分支及四个工作树。按功能、符号、文件与测试核查历史，复用主线 `99eae34b`、`6dde63b5`、`1f973a67` 的实现。参考分支 `aaca44ea` 未包含独有的网络重启回归。协作分支 `refactor/network-restart-events` 已合入并删除，两个临时工作树已核对并移除。保留原有未跟踪文件、参考树及两个 ukffv 工作树。渠道补丁 `daf9871f` 的移植见[既有记录](docs/design/android-native-handoff-2026-12-26.md)。

## 下一步

1. **待 CI 验证**。获专用验证分支推送授权后，检查 Android 集成作业的 RuntimeNetworkRestartTest、AutoRestartPolicyTest、NetworkAccessTest，原生 NetworkAccessRunTest，Flutter 的 runtime_bridge_parsing_test 和 background-net 非 golden 组。此前独立壳后台服务、通知与重试的 CI 也仍待核对。
2. **待真机验收**。另获安装授权后检查引擎运行超过一分钟后被系统回收、服务存活并自动启动新运行，核对切网、锁屏限网又解除、恢复同一会话、手动停止和个人 Root 重启。
3. **下次会话建议只做一项**。按[后台核对表](docs/design/android-native-approval-audit.md)核查独立壳通知权限被撤销或渠道被禁用后的提醒撤回与恢复。先查全分支和实际入口，再补缺失的行为与回归。

上轮限网归属说明可用 `git show 7807df51:HANDOFF.md` 查看。独立壳后台重试见 `bc53eb1b`，通知返回和同名会话隔离见 `git show 10a142b0:HANDOFF.md`。
