# 独立原生壳的后台保活失败提示与重试

房间 `j5i43` 从本地 `main` 的 `4b1a8171` 接续，功能和回归已合入本地 `main`，初次集成落点为 `1e71b930`，整体验收补强为 `f3ad7466`。远端 `origin/main` 和正式版 2.3.23 仍是 `8245d304`。未推送、发布或安装。正式入口、主聊天读取资格、发送和审批路径没有改动。上一轮通知返回入口的交接可用 `git show 4b1a8171:HANDOFF.md` 查看。

## 本轮行为

- Android 拒绝启动保活服务、返回空值或服务无法进入前台运行时，返回聊天页会看到连接可能中断的提示和重试按钮。聊天订阅保持原状。提示不显示异常、主机或凭据。
- 点击重试会重新请求服务。若成功时应用仍可见，服务立即停止。若此时已退到后台，服务按原有规则运行。前台重试成功不代表系统允许下一次后台启动。
- 同一次退后台不会循环重试，下一次从前台转到后台仍自动尝试。断开连接或移除聊天入口会清除失败记录。旧按钮、取消后的服务回调不能覆盖后续请求。提示只保留在当前连接中，不跨进程恢复。

## 合入记录

| 来源和本地落点 | 入口与回归 |
| --- | --- |
| 猎户 `d4b4bde7` | [NativeShellBackground.kt](native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeShellBackground.kt) 按启动编号处理失败、取消和迟到回调。[NativeConversations.kt](native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeConversations.kt) 绑定 Activity 可见状态，在聊天页核对当前连接后重试。新增六种语言的 `shellBackgroundStartFailed` 文案。 |
| 双子 `j5i43/kiro` 的 `e00894ed` 经 `7385e726` 合入 | [NativeChatDeviceTest.kt](native/smoke/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/smoke/NativeChatDeviceTest.kt) 在测试应用中临时禁用保活组件。集成时修正首次事件流读取和按钮点击，检查连续拒绝、恢复组件后重试、再次退后台和返回前台的常驻通知及连接数。 |
| 狮子 `j5i43/agy` 的 `2345f1f0` 经 `1e71b930` 合入 | [NativeShellBackgroundTest.kt](native/feature-shell/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeShellBackgroundTest.kt) 适配原状态测试，新增 5 个用例，覆盖同次隐藏去重、重试成功与再次失败、重试途中退后台、断开重连和旧回调。 |
| 猎户整体验收 `f3ad7466` | 手动重试发出时提示就会消失。设备回归现通过服务的只读快照区分两次拒绝和成功进入前台运行的请求，核对系统服务列表与常驻通知，确认可见时已停服后再退后台。下一次启动必须使用新编号。单测核对断开清空记录和旧回调无效。 |

开工时比对全部 66 个远端分支和所有工作树，沿用主线已有的 `d01ba1d3`、`955044b6`。其他分支未发现缺失的独立壳保活重试实现。两位成员提交均已成为本地主线祖先，核实没有独有改动后移除了本轮临时工作树和分支。保留原有未跟踪文件、参考树和两个 ukffv 工作树。`ukffv/3a-dsh` 的六个未提交渠道文件仍为补丁 `daf9871f`，[既有移植记录](docs/design/android-native-handoff-2026-12-26.md)对应 `6d060158`。

## 验证与下一步

手机只做轻量检查，重型验证交给 CI。已核对服务声明、调用链、测试标签、六种语言新增键值与 Dart 访问器、版本和发布说明。`git diff --check` 通过。版本和发布说明仍对应正式版。

1. **待 CI 验证**。取得推送授权后，核对 [Pocket CI](.github/workflows/pocket.yml) 的本地化生成、Kotlin 编译、`testDebugUnitTest` 和 `:smoke:connectedDebugAndroidTest`。两组回归已纳入[结果检查](tooling/check_native_results.py)。重点看 Android 11 模拟器上组件禁用、恢复和通知清理的时序。设备回归使用 `ActivityManager.getRunningServices` 查询测试应用自己的服务，同时核对后台运行时的前台服务标志。
2. **待真机验收**。测试中禁用组件只能模拟启动失败。另获安装授权后验证系统实际限制后台启动、前台提升失败、锁屏断网与进程回收。上一轮通知授权、通知点击和冷启动验收仍待完成。
3. **建议下一项**。按[后台核对表](docs/design/android-native-approval-audit.md)对照正式宿主的 [background_net.dart](app/lib/runtime/background_net.dart)，核对独立壳后台限网提示。区分系统限网、服务启动失败和普通连接错误，先确认本机回环连接受影响的条件。
