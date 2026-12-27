# 从设置逐级返回

参照 2.3.25 的 Flutter 快照 `147aa2cb0`。开工基点是本地 `main` 的 `0d4633e3a`。检查全部分支、工作树、远端指向及导航与回归历史后，复用 `b7cb4b085` 的主机设置子栈、`6f2c40d58` 的搜索定位和 `b38b872b5` 的同窗口功能目录。

| 操作 | 原版依据 | 原生返回目标 |
| --- | --- | --- |
| 从会话抽屉点设置或长按设置 | `app/lib/ui/shell/sessions_drawer.dart`、`drawer/open_destination.dart`、`home_shell.dart` | 点按进设置，长按直接进搜索。页面覆盖抽屉后抽屉收起。返回保留原会话与草稿 |
| 从全部功能点全部设置 | `app/lib/ui/features/all_features_page.dart` 的 `openAllSettings` | 连续打开设置与搜索。返回顺序为搜索结果子页、原查询、设置、全部功能、会话 |
| 从设置或搜索打开独立子页 | `app/lib/ui/settings/settings_screen.dart`、`index/settings_pages.dart`、`voice_settings_page.dart` | 系统返回和顶部返回均只退出当前层。从搜索直达朗读声音时，退出即回搜索。从语音页进入朗读声音时，先回语音页 |
| 冷启动独立测试包 | 该包没有托管引擎，单独展示简化设置，正式包默认从会话开始 | 当设置是唯一页面时，用会话入口替换根页面，沿用首次说明或登录。主动点打开会话仍可返回设置。无会话宿主的只读预览不提供此按钮 |

## 修复与复核

- `1c5421a5b` 为根设置补上系统和顶部返回，普通页面继续由 NavHost 处理返回与手势动画。旧页离场时忽略迟到的顶部返回，避免多退一层。
- `3807f2a1a` 和 `0eb4be77f` 让尚未打开会话的本地语音等页面沿用原菜单。临时页面退出时不会清除宿主收到的分享或链接。
- `a96d59831` 和 `116e3da72` 为冷启动搜索进入远程主机保留来源和行定位。首次说明仍由登录入口负责。用户取消后回原查询，接受连接时继续使用当前会话所有者。外部链接不能伪造菜单来源。接收取消回调的落点在集成方维护的 `NativeConversations.kt`。

`tooling/check_native_results.py` 已收集 `NativeMainActivityTest`、`NativeShellDeviceTest`、`NativeNotificationStartupTest`、`ShellInboxTest` 和 `NativeChatDeviceTest`。重点检查冷启动硬件返回、活动重建、首次说明中途取消后重进、远程搜索定位、朗读子页、菜单返回与草稿保留。设备侧按实际运行的提交和测试名确认，未运行的项目待 CI 验证。手机只做轻量检查，重型验证交给 CI。
