# 从通知返回独立原生壳

房间 `2dsk0` 从本地 `main` 的 `da57257d` 接续。代码和测试已合入本地 `main`，功能落点为 `50f8e5c1`，整体验收补充的回归落点为 `bd23ef8c`。远端 `origin/main` 和正式版 2.3.23 仍是 `8245d304`。未推送、发布或安装。根目录发布说明和版本号仍对应正式版。正式入口、主聊天读取资格、发送和审批路径均未改动。

## 实现和边界

- 独立壳的请求和结果通知直接打开 `NativeMainActivity`。每个返回入口仅可使用一次，按通知的脱敏标签区分主机、会话、请求和结果。替换时旧入口失效，撤回、回前台、断开和启动清理都会撤销对应入口。请求编号恰好为 `turn` 时，撤回该请求仍保留同会话的结果入口。
- 任务仍在时复用原页面和连接。通知不指定主机或会话，不执行审批。新建独立壳时按正常聊天入口展示未读引导或空白登录页。忽略外部传入的端口、令牌、会话和导航参数。返回首页后旋转屏幕不会重复执行这次导航。
- 范围限于已选主会话发出的提醒。保活服务的常驻通知沿用原入口。跨进程只能按系统仍列出的通知清理旧入口。用户已划掉通知、随后进程被杀时，外部若仍持有未使用的入口，无法保证撤销。它没有选会话或登录权限。真实进程回收、锁屏和多窗口仍待真机验证。

## 本地主线对账

| 来源及落点 | 文件和回归 |
| --- | --- |
| 蝠鲼 `00938537` | feature-shell 的 [ShellNotificationPublisher.kt](native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/ShellNotificationPublisher.kt)、[NativeMainActivity.kt](native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeMainActivity.kt) 和 ShellNotificationPublisherTest.kt。覆盖同名请求与结果、主机切换和系统通知列表读取失败时的清理 |
| 章鱼 `2dsk0/agy` 的 `36b969d2` 经 `474aeebf` 合入 | [NativeNotificationStartupTest.kt](native/smoke/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/smoke/NativeNotificationStartupTest.kt)。用新 Activity 和回环服务验证伪造参数无法填充或发起登录，保留首次引导及普通启动检查 |
| 海星 `2dsk0/kiro` 的 `e33d7b5c` 经 `a7fd826a` 合入 | [NativeChatDeviceTest.kt](native/smoke/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/smoke/NativeChatDeviceTest.kt)。验证后台审批和结果返回同一 Activity、连接不增加、没有自动答复 |
| 章鱼只读复核，蝠鲼 `50f8e5c1` | 收紧新 Intent 的参数处理，补上首页重建、旧入口撤销和两个回环主机复用同名会话的检查。有效通知通过系统通知栏点击，避免应用在后台自行拉起页面。旧入口直接调用 `send()` 检查系统拒绝 |
| 蝠鲼整体验收 `bd23ef8c` | NativeChatDeviceTest.kt 和 NativeNotificationStartupTest.kt 共用独立的预期入口。用 `FLAG_NO_CREATE` 查找真实通知的不可变单次入口，核对组件、动作和标签。点击后监听原 Activity 收到的动作，并检查通知标签、URI 和附加参数已剥离。启动清理等待期间保持 Compose 帧推进 |

已刷新并逐条比对 66 个远端分支，核对全部工作树及通知相关历史。已有保活、请求提醒和结果提醒的交接可用 `git show da57257d:HANDOFF.md` 查看。两位成员的提交均是本地主线祖先，工作树清洁，已移除本轮临时树及对应分支。保留原有未跟踪文件、参考树和两个 ukffv 工作树。`ukffv/3a-dsh` 六个未提交渠道文件的补丁仍为 `daf9871f`，既有移植落点 `6d060158` 见[历史交接](docs/design/android-native-handoff-2026-12-26.md)。

## 验证与下一步

手机只做轻量检查，重型验证交给 CI。已核对清单中的启动 Activity、通知动作、生命周期、取消调用、版本和发布说明，确认三组测试已接入 [Pocket CI](.github/workflows/pocket.yml) 及[结果检查](tooling/check_native_results.py)。`git diff --check` 通过。

1. **待 CI 验证**。取得推送授权后检查 Kotlin 编译、ShellNotificationPublisherTest、NativeChatDeviceTest 和 NativeNotificationStartupTest。重点看 Android 11 模拟器是否能展开通知栏、命中本地化文案并回到原 Activity。此前正式版 CI 不覆盖这些改动。
2. **待真机验收**。另获安装授权后，在 Android 13 及以上验证通知授权和渠道禁用、锁屏点击、连续替换、断网重连、系统回收进程后从通知进入登录页。冷启动用例只模拟无登录状态，未杀测试进程。
3. **建议下一项**。根据[后台核对表](docs/design/android-native-approval-audit.md)处理独立壳保活服务启动受限。`NativeShellBackground.kt` 中 `applyAction` 的启动异常路径当前重置状态并记录日志。检查如何在回到前台后给出明确提示和重试，防止断开或已换主机时重启旧服务。
