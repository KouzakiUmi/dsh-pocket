# 独立原生壳的后台任务结果提醒

房间 `ho4gr` 从本地 `main` 的 `4f6fa76e` 接续。三人的代码和回归用例都已合入本地 `main`，合并后复查的代码提交为 `c47c0793`。已刷新远端分支，`origin/main` 为 `8245d304`，对应正式版 2.3.23。本轮未推送、发布或安装。版本号和根目录发布说明仍对应正式版。正式应用入口、主聊天读取资格、发送及审批路径均未变更。

## 当前进度

独立壳在应用退到后台并保留选中主会话连接时，使用现有 `session/follow` 的持久化 `turn/end` 记录。首次快照只确定起点。重连补齐历史后按序号检查新增记录。一次补回多轮时只考虑最新一轮，新一轮已经开始就不补发上一轮结果。前台已看到的结果、重复快照、向上翻页和用户主动停止都不发提醒。首次打开会话时已有的历史不会被当作刚完成的任务。

完成及达到输出上限走完成渠道。非用户停止使用同一渠道和单独的停止文案。失败走失败渠道。每个会话保留一个结果通知，后续结果的渠道被禁用时清除旧结果。通知只显示应用名和通用文案，锁屏、解锁均无命令、回复、错误详情和操作按钮。回到前台、断开或重新启动独立壳时清理相应通知。

对照正式版 [chat_alerts.dart](app/lib/notify/chat_alerts.dart) 后补齐旧主机的两种陪伴预设。识别时优先使用会话列表的预设，缺失时读取同一连接的快照。它们的日常回复保持静默，真实的待审批和提问仍按原有规则提醒。

沿用上一轮 `d01ba1d3`、`955044b6` 的保活和 `6687201d`、`effb1633`、`2469f00c` 的手动请求提醒与启动清理。请求和任务结果各用独立标签，同名请求撤回不影响结果。完整的上一轮交接可用 `git show 4f6fa76e:HANDOFF.md` 查阅。

## 合入记录和文件

| 来源与本地主线落点 | 改动 |
| --- | --- |
| 亚麻 `b0d92c42` | core-protocol 的 [NativeTurnEnd.kt](native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/NativeTurnEnd.kt)、SessionOwner.kt、NativeChatSession.kt、NativeTurnTrackerTest.kt。feature-shell 的 ShellRequestAlerts.kt 更名为 [ShellSessionAlerts.kt](native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/ShellSessionAlerts.kt)，更新 ChatHostModel.kt、NativeMainActivity.kt、ShellNotificationAdapter.kt、ChatHostModelTest.kt、ShellNotificationAdapterTest.kt 和 [CI 清单](tooling/check_native_results.py) |
| 香云 `ho4gr/agy` 的 `bc329255` 经 `ea62fd31` 合入，亚麻 `d45fc16f` 复核 | feature-shell 的 [ShellNotificationPublisher.kt](native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/ShellNotificationPublisher.kt) 和 ShellNotificationPublisherTest.kt。保留共享策略选定的渠道，逐条撤回时区分两种标签，补上新结果投递被拒后的旧结果清理 |
| 缂丝 `ho4gr/kiro` 的 `196312fb` 经 `d0d945d7` 合入 | smoke 的 [NativeChatDeviceTest.kt](native/smoke/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/smoke/NativeChatDeviceTest.kt)。亚麻将四个场景归入两个设备用例，核对同一连接、渠道切换、非用户停止、主动停止与同名请求撤回。用后续请求抵达代替定时采样。另补 NativeNotificationStartupTest.kt 检查登录前同时清理两类遗留通知 |
| 亚麻合并后复查 `c47c0793` | NativeTurnEnd.kt、ChatHostModel.kt、ShellSessionAlerts.kt 和 ChatHostModelTest.kt。补充 `legacyCompanionTurnsStaySilentButRealRequestsStillAlert`，覆盖列表与快照两种来源，已核对 CI 接线，待 CI 验证 |

同步了[阶段清单](docs/design/android-native-phase-1.md)、[后台核对表](docs/design/android-native-approval-audit.md)和[历史交接](docs/design/android-native-handoff-2026-12-26.md)。两个临时工作树均已核对无未提交修改，来源提交都在主线，已移除工作树并删除对应本地分支。保留原有未跟踪文件、参考树和两个 ukffv 工作树。`ukffv/3a-dsh` 的六个未提交渠道文件仍为补丁 `daf9871f`，既有移植记录见历史交接。

## 验证和下一步

手机只做轻量检查，重型验证交给 CI。已核对全分支相关历史、调用链、六种语言的通知文案、CI 清单语法和测试接线。`git diff --check` 通过。2.3.23 的 CI 结果不覆盖本地新增代码。

1. **待 CI 验证**。取得推送授权后，核对 [Pocket CI](.github/workflows/pocket.yml) 的 Kotlin 编译、原生单测、文案生成和 Android 11 设备作业。重点关注 NativeTurnTrackerTest、NativeChatSessionTest、ChatHostModelTest、ShellNotificationAdapterTest、ShellNotificationPublisherTest、NativeChatDeviceTest 和 NativeNotificationStartupTest。
2. **待真机验收**。另获安装授权后验证 Android 13 及以上通知授权、拒绝、单项渠道禁用、锁屏断网重连、连续任务、返回前台和进程重建。独立壳仅覆盖当前主会话，跨主机、多会话以及进程死亡期间的任务补发未接入。
3. **建议下个独立任务**。验证从通知点击回到独立壳的路径。当前设备用例检查了通知携带返回入口，并用生命周期切换验证清理。继续覆盖真实点击、连接仍存活时恢复原会话、进程已退出时的登录边界，以及旧入口不能误开其他主机同名会话的情形。
