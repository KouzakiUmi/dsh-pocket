# Android 正式宿主的后台限网记录与引擎重启

本轮从本地 `main` 的 `007704e1` 接续，功能和回归已合入本地 `main`，集成提交为 `20eb4283`，空白会话与重启回归补强为 `87de6b99`。远端 `origin/main` 和正式版 2.3.23 仍为 `8245d304`。未推送、发布或安装。上轮已写好但未提交的交接和核对表原样保存在 `bc53eb1b`，可用 `git show bc53eb1b:HANDOFF.md` 查看。

## 当前行为

- 正式 Android 宿主的网络回调属于一次引擎运行和一次系统注册。限网解除后保留本次开始时间，方便回前台判断。手动停止、重置、退出或重启会撤回旧记录。即使前台服务没有重建，下一次运行也要重新注册。旧回调不能修改新记录或刷新新引擎的 DNS。
- [主界面](app/lib/ui/shell/home_shell.dart)挂载 [BackgroundNetHost](app/lib/ui/notify/background_net_host.dart)。回到前台时，只有同一本机连接、运行编号和已选会话仍有效，且电池优化明确未豁免，才判断这次后台时段内的系统限网或模型传输重试。空白新聊天、远端连接、未知运行编号和过期的豁免查询不会触发这两类提示。切换会话或引擎会撤下旧提示。每类最多两次，首次完成任务的厂商引导保留。
- [DshProcess](app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/DshProcess.kt) 直接启动本机引擎。个人 Root 模式传入应用 UID，[启动程序](guardian/native/root-session.c) 在执行引擎前调用 `drop_to_app(uid)`。运行编号只在当前应用进程内用于提示判断。手动登录回环地址的独立壳无法确认引擎 UID，继续只显示已有的模型重试提示。主聊天读取资格、订阅、发送、审批和通知内容均未改动。

## 主线提交与文件

| 落点 | 变更及回归 |
| --- | --- |
| `99eae34b` | 将原 [NetworkAccess](native/core-platform/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/core/platform/background/NetworkAccess.kt) 移至 core-platform。一次读取运行编号、当前状态和时间。新增 [NetworkAccessRunTest](native/core-platform/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/core/platform/background/NetworkAccessRunTest.kt)，更新 [NetworkAccessTest](app/android/app/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/NetworkAccessTest.kt) 和 [CI 结果清单](tooling/check_native_results.py)。 |
| `99eae34b`、`6dde63b5` | [RuntimeController](app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/RuntimeController.kt) 按 runGen 启停监测，[DshService](app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/DshService.kt) 在主线程重新注册。独立复核后修正旧服务销毁误清新服务运行标志、手动停止等待服务命令期间仍显示旧状态两处问题。 |
| `1f973a67` | [RuntimeStatus](app/lib/runtime/runtime_bridge.dart) 解析 `networkRunId`，仅接收运行中的正整数。更新 [事件流回归](app/test/runtime/runtime_bridge_parsing_test.dart) 并接入 [Pocket CI](.github/workflows/pocket.yml) 的 `session_tests`。 |
| `refactor/background-net-return` 的 `a373b80c`、`597d1dd8` 经 `20eb4283` 合入，`87de6b99` 补强 | [BackgroundNetController](app/lib/runtime/background_net.dart) 跟踪连接、运行编号、会话和后台起止时间。[后台提示回归](app/test/notify/background_net_test.dart) 覆盖同地址换连接、退回空白页、重启、异步豁免、重复退后台、销毁及 Riverpod 重建。 |

开工前刷新并比对 66 个远端分支，核对全部本地分支和原有四个工作树。按功能、符号、文件和测试追查全分支，复用 `13f1f9e0` 的监测逻辑。参考分支 `aaca44ea` 未包含独有的限网改动。协作提交均已成为本地 main 的祖先，核对无独有改动后已删除本轮临时分支和两个工作树。参考树和 ukffv 工作树原样保留，渠道补丁 `daf9871f` 的移植落点为 [既有交接](docs/design/android-native-handoff-2026-12-26.md)中的 `6d060158`。未动原有未跟踪文件。

## 验证与下一步

手机只做轻量检查，重型验证交给 CI。已复核调用链、注册与撤销时序、Dart 字段、测试入口、结果清单、版本号和发布说明。`git diff --check` 通过。当前版本和发布说明仍对应 2.3.23。

1. **待 CI 验证**。获得推送授权后检查原生 `testDebugUnitTest` 的 NetworkAccessRunTest、Android 集成作业的 NetworkAccessTest、Flutter sessions 的 runtime_bridge_parsing_test 和 background-net 非 golden 用例。上轮独立壳后台服务、通知与模型重试的 CI 验证仍待完成。
2. **待真机验收**。另获安装授权后，验证锁屏限网又解除、同一服务自动重启、停止后复用地址、个人 Root 重启、切换远端与豁免设置。当前回归覆盖状态与事件判断，尚未实际触发 Android 的系统限网或厂商后台限制。
3. **建议下一次会话只做一项**。补正式宿主在服务存活时自动重启的集成回归。让旧注册的限网和 DNS 回调在新运行开始后到达，确认新注册只生效一次、旧事件无效且新状态能到达 Flutter。独立壳接入系统限网前仍需可核实的本机引擎归属，见[后台核对表](docs/design/android-native-approval-audit.md)。
