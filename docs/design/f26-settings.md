# 2.3.26 Android 设置交互复核

以 Flutter 2.3.25 的 `147aa2cb0:app/lib/` 为操作参照，核对原生主线起点 `afba3f7bc`。下表的「已有」表示核对了调用路径，「修复」表示本轮补了实现或测试。两者都不代表已经真机验证。「未查」保留未逐项走完的路径，不能据此认定对齐。

| 页面 | 旧版依据 | 已有或修复 | 未查 / 待验证 |
|---|---|---|---|
| 主页与搜索 | `ui/settings/native_settings_hub.dart`、索引 | 已有页面路由和按开关聚焦 | 未查逐项命中、可用条件和深层定位 |
| 系统权限 | `ui/settings/system_access_page.dart`、`state/access_state.dart`、`ui/access/access_walk.dart` | 修复文件、手机操控、后台、语音四组和厂商条目。沿用首次设置的读数、系统跳转、授权说明、访问记录。无障碍按实际限制及安装来源分步提示。返回重新探测，已开启项不可误触。厂商开关只有确认后才记为已去设置，允许重进 | 待 CI 和各厂商系统页验证。未获得通知、麦克风或存储授权时不应写成已开启。系统权限页不代开手机操控或存储挂载 |
| 通知与后台 | `ui/settings/notification_settings.dart` | 已有总开关及分类偏好 | 未查逐个通知渠道、测试发送和厂商后台引导 |
| 外观、界面、主题、壁纸 | `ui/settings/appearance/` | 未查 | 待对照保存、预览、重进 |
| 语音 | `ui/settings/` 语音偏好 | 未查 | 待对照语音模型及系统能力 |
| 隐私与诊断 | `ui/settings/native_privacy_page.dart`、`native_diagnostics_page.dart` | 未查 | 待对照本机条件、授权、记录和故障提示 |

## 回归和验收

- `feature-shell` 的 `SystemAccessTest` 检查分组、厂商、不可读取项与受限制设置的步骤判定。设备测试 `SystemAccessPageTest` 从真实 Compose 列表操作，覆盖取消披露、同意、系统返回、状态更新、厂商跳过与确认后重进。隔离偏好文件和系统跳转，不更改真实权限。
- 手机只做轻量检查，重型验证交给 CI。以上新增测试待 CI 验证。
