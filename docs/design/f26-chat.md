# 2.3.26 主聊天逐项核对

Flutter 稳定版以 `147aa2cb0` 为准。Android 原生对照起点为 `afba3f7bc`。下文的“已查”表示核对了源码、真实调用及现有或新增用例。未在设备上执行，编译、交互与重启后行为均待 CI 验证。

## 输入区与加号

| 2.3.25 的操作与依据 | 2.3.26 入口及行为 | 结果 |
| --- | --- | --- |
| 新建或已有对话点加号。见 `chat_screen.dart:1255`、`widgets/plus_panel.dart:90-124,191-227,321-389`、`NativePlusGrid.kt` | `NewChatPage` 和 `ActiveChat` 共用 `ChatAttachmentSheet`。底部表单可滚动，取消键独立。按 16dp 两侧、8dp 间距、60dp 色块和原字形计算 1 至 4 列。插件另起行 | 已修复平铺按钮与小屏裁切 |
| 相册、拍摄、文件。见 `compose_inbox.dart:206` | `ChatImageInput.pick/takePhoto/pickFiles`。文件可用性复用 `acceptsGuide` 的文件收据或工作区上传协商，`ChatPromptDelivery` 仍校验真实发送资格 | 已修复不支持传文件时仍显示按钮。拍照权限及各厂商文件选择器待实测 |
| 生成、语音通话。见 `chat_screen.dart:1263-1274` | 新建及已打开的会话都打开 `MediaGenerationSheet` 或 `SessionVoiceCall`。通话按钮的显示偏好仅作用于顶栏。点击会重新校验草稿或会话归属，先取消听写和朗读 | 已恢复漏掉的通话入口并改回生成标题。生成入口沿用宿主 `settings/describe` 资格，插件缺失由生成页提示，和原版已知缺失时直接隐藏有差异 |
| 插件工具和快捷按钮。见 `chat_screen.dart:1275-1282,2482,2798` 与 `native_taps.dart` | `WithChatExtensions` 按主机、会话和新草稿隔离，在还没有会话时仅提供 `composer.*`。插件调用复用 `PluginRuntime`、用户授权和失效校验。空草稿的作用域省略 sessionId，插入不自动发送，指令提示先打开对话。工具条目变化后原点击作废 | 已接通新对话，已打开对话的工具移回独立网格。插件自定义图标有未知名称时使用拼图 |
| 本对话、上下文、权限、计划模式。见 `plus_panel.dart:527-619` | `SessionUsageChoice` 打开 `SessionUsageSheet`，`SessionModeRows` 打开 `SessionPermissionSheet` 或执行 `/plan`、`/plan off`。权限需当前会话可写且主机提供目录 | 已修复未返回当前预设时无法进入选择器，保留风险确认 |
| 已启用的手机操控确认模式。见 `plus_panel.dart:621-641` | 新建和已打开的对话均由 `ComposerPhoneConfirmation` 查询 `enabledConfirmation`，仅访问状态和当前策略。进入 `HostSettingsPage(ShellPage.PhoneConfirm)`，由原设置页处理授权 | 已补入口。打开加号不重放待应用的首次引导设置。OHOS 系统操作不属于 Android |

对应新增用例为 `ChatComposerTest` 的实际点击、长内容滚动、过期插件拒绝，`ChatComposerModelTest` 的网格阈值与 `PluginExtensionsTest` 的无会话作用域。另核对 `NativeChatDeviceTest` 的相册、拍摄、文件、计划及关闭标签和 `PermissionSettingsTest` 的高风险按住确认。未模拟真实插件授权或实际语音通话。
