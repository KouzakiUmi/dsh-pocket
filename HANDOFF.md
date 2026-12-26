# 独立原生壳的后台模型请求重试提示

本轮从本地 `main` 的 `ffb24e9f` 接续，代码和回归已合入本地 `main`，集成落点 `ba3aa672`，显示次数修正 `007704e1`。远端 `origin/main` 和正式版 2.3.23 仍为 `8245d304`。未推送、发布或安装。上一轮保活服务重试记录可用 `git show ffb24e9f:HANDOFF.md` 查看。

## 行为和范围

- [独立壳](native/smoke/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/smoke/SmokeApplication.kt)打开聊天后，退后台继续使用当前会话的唯一订阅。回到前台时，若会话已就绪，且最近新增的模型传输重试发生在本次后台时段，聊天页会提示模型请求遇到网络问题并自动重试。点击“知道了”关闭。没有增加重试请求或订阅。
- 首份快照、向上翻页、已见序号、普通断线、限流和前台重试不触发提示。离开聊天路由会暂停读取。保活启动失败时优先显示原有服务重试按钮。每次选中的会话实例最多显示两次网络提示，重复渲染或保活提示遮挡不多计。换会话、重新打开或重新登录后重新计数。
- 正式宿主的 [DshService](app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/DshService.kt) 监测自身 UID 的网络限制。独立壳手动登录 `127.0.0.1`，不能确认引擎和壳共用 UID。只报告实际发生的模型重试，不判断系统限网、豁免状态或重试结果。Pocket 私有调试页只提供引擎设置。正式聊天入口、原生读取资格、发送、审批和通知内容不变。

## 本地合入与核查

| 提交 | 文件和接线 |
| --- | --- |
| `6e8c2a70` | [NativeTurnEnd.kt](native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/NativeTurnEnd.kt) 复用已有日志游标。SessionOwner 和 NativeChatSession 将 `llm/retry` 中 `failure.code == TRANSPORT` 的最新序号和时间交给提示逻辑。NativeTurnTrackerTest 覆盖历史、重复快照、补页和轮次变化。 |
| `4e01633f`、`bc62c8fe` | [ChatHostModel](native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/ChatHostModel.kt) 在 Activity 停止和恢复时调用 [BackgroundTransportNotice](native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/BackgroundTransportNotice.kt)。[NativeConversations](native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeConversations.kt) 共用提示行。ChatHostModelTest 和 NativeShellBackgroundTest 覆盖保留订阅、切出路由、时间边界和旧按钮。 |
| `refactor/background-retry-l10n` 的 `47108b41` 经 `d13459a0` 合入 | [本地化资源](app/lib/l10n) 的六种语言 shell 分片、合并目录和 Dart 访问器新增 `shellBackgroundTransportRetry`。 |
| `refactor/background-retry-device` 的 `7ccbdf69` 经 `ba3aa672` 合入 | [NativeChatDeviceTest](native/smoke/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/smoke/NativeChatDeviceTest.kt) 在同一连接推送前台重试、后台限流和后台传输重试。用同一事件流的后续任务结束通知确认后台事件已处理，检查新提示不含原始错误、可关闭且不重复显示。 |
| `007704e1` | 复查发现保活错误可能遮住提示并消耗次数。改为提示行进入组合后按序号计数。补充遮挡、重复渲染和连续三次后台传输重试的上限回归。 |

开工前刷新并核对全部 66 个远端分支、全部本地分支和四个工作树。按符号、文件和测试查过全分支历史，复用主线已有的 `b0d92c42` 和 `d4b4bde7`，未发现其他分支独有的同类实现。两个协作提交均已成为本地主线祖先，核实无独有改动后已移除临时分支和工作树。保留原有未跟踪文件、参考树和两个 ukffv 工作树。`ukffv/3a-dsh` 的渠道补丁仍为 `daf9871f`，对应[已移植记录](docs/design/android-native-handoff-2026-12-26.md)中的 `6d060158`。

## 验证和下一步

手机只做轻量检查，重型验证交给 CI。已核对调用链、设备测试标签、六种语言新增键值和 Dart 访问器、版本号及发布说明。`git diff --check` 通过。版本和发布说明仍对应正式版。

1. **待 CI 验证**。获得推送授权后核对 [Pocket CI](.github/workflows/pocket.yml) 的本地化生成、Kotlin 编译、`testDebugUnitTest` 和 `:smoke:connectedDebugAndroidTest`。四个测试类均在[结果检查清单](tooling/check_native_results.py)中。重点看 Android 11 模拟器连续退后台时通知撤回、序号去重和显示上限。
2. **待真机验收**。另获安装授权后验证回环引擎遇到真实网络故障、锁屏断网、保活被拒和恢复。回前台时只读取已经到达的最新记录。延迟到恢复之后的记录、引擎时间与手机时间不一致、恢复时仍在重连，均可能不显示提示。上一轮通知权限、点击和冷启动验证仍待完成。
3. **下一项建议**。按[后台核对表](docs/design/android-native-approval-audit.md)核对正式宿主 `RuntimeController.networkBlockedAt` 状态字段与当前引擎实例的归属和重启清理。确认引擎身份和电池优化豁免后再接入系统限网提示。独立壳的手动回环连接不能直接套用宿主的限网状态。
