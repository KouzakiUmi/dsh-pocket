# 独立原生壳的后台请求提醒

房间 `rrv33` 的代码已合入本地 `main`，最终复核的代码提交为 `2469f00c`。开工基线为 `955044b6`。已刷新全部远端分支，`origin/main` 为 `8245d304`，对应上轮正式版 2.3.23。本轮未推送、发布或安装。根目录发布说明和版本仍对应正式版。正式应用入口、主聊天读取资格、发送与审批路径均未改动。

## 当前行为

独立壳只观察已选主会话的现有连接。退后台后，已有和新到的手动审批、提问都会产生通用提醒。前台继续显示请求卡片。锁屏和解锁时都隐藏命令与问题内容。点击通知返回应用，通知本身没有审批按钮。会话授权只抑制仍可自动批准的请求，明确被拒后需要手动处理的审批仍提醒。后台观察者不代答。

主机撤回、旧连接失效、返回前台或断开时清理提醒。每次重投按新票据判断。对同一主机和会话，保留最近 256 个已提醒的事件编号用于静音恢复，切换目标时重置。应用进程重建后不保留这份记录。重新打开独立壳时，首页先清除上次遗留的请求提醒，即使不再登录也生效。通知渠道仍在连接成功后创建。

## 提交与文件

| 来源 | 本地落点与文件 |
| --- | --- |
| 已有 `d01ba1d3`、`955044b6` | 复用 [独立壳后台服务](native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeShellBackground.kt) 和通知策略，未新增会话读取者 |
| 日出 `rrv33/agy` 的 `e204ae2e` | 快进合入。修改 feature-shell 的 AndroidManifest.xml，新增 ShellNotificationPublisher.kt 与 ShellNotificationPublisherTest.kt |
| 清晨 `6687201d`、`effb1633` | feature-shell 的 NativeConversations.kt、ChatHostModel.kt、ShellRequestAlerts.kt、ShellNotificationAdapter.kt、ShellNotificationPublisher.kt 及 ChatHostModelTest.kt、ShellNotificationPublisherTest.kt。投递器在前台初始化通知渠道，通知标签使用定长摘要。更新 [CI 必查清单](tooling/check_native_results.py) |
| 黄昏 `rrv33/kiro` 的 `64df99ca` | 经 `541b39c0` 合入 [NativeChatDeviceTest](native/smoke/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/smoke/NativeChatDeviceTest.kt)，清晨修正重复导入、通知读取和重连时序，区分保持连接与主机重启 |
| 清晨 `2469f00c` | 复核发现原先须等重新登录才会清理旧提醒。由 NativeMainActivity.kt 中的 ShellModel 持有投递器，NativeConversations.kt 登录后再初始化渠道。ShellNotificationPublisher.kt 复用同一套清理规则。[NativeNotificationStartupTest](native/smoke/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/smoke/NativeNotificationStartupTest.kt) 预置同编号的旧请求、普通通知和无标签常驻通知，检查启动时只移除旧请求，已加入 CI 必查清单 |

[阶段清单](docs/design/android-native-phase-1.md)、[后台核对表](docs/design/android-native-approval-audit.md)和[历史交接](docs/design/android-native-handoff-2026-12-26.md)已同步。本轮两个临时分支无独有提交、工作树干净，已移除。保留原有未跟踪文件、参考树及两个 ukffv 工作树。旧 `ukffv/3a-dsh` 的六个文件补丁仍为 `daf9871f`，对应功能已由前轮按主线架构移植，来源与落点见历史交接。

## 验证与下一步

手机只做轻量检查，重型验证交给 CI。已核对分支祖先、调用链、六套语言资源、Android 清单、CI 脚本语法及测试接线，`git diff --check` 通过。

1. **待 CI 验证**。有推送授权后，在候选分支核对 [Pocket CI](.github/workflows/pocket.yml) 的 Kotlin 编译、单测及 Android 11 设备作业。重点看 NativeShellBackgroundTest、ShellNotificationAdapterTest、ShellNotificationPublisherTest、ChatHostModelTest、NativeChatDeviceTest 和 NativeNotificationStartupTest。2.3.23 的成功结果不覆盖这批改动。
2. **待真机验收**。核对 Android 13 及以上首次授权、拒绝或关闭渠道、锁屏断网重连、重复锁屏静音、点击通知恢复同一会话、进程死亡后的陈旧通知清理。安装须另获授权。
3. **下一项独立任务**。接入当前会话的完成、失败和停止通知。核对终态序号与轮次、用户主动停止时静默、重连重放去重。跨主机、进程级恢复与正式入口切换仍待后续验收。
