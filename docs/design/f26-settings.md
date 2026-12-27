# 2.3.26 Android 设置交互复核

以 Flutter 2.3.25 的 `147aa2cb0:app/lib/` 为操作参照，核对原生主线起点 `afba3f7bc`。下表的「已有」表示核对了调用路径，「修复」表示本轮补了实现或测试。两者都不代表已经真机验证。「未查」保留未逐项走完的路径，不能据此认定对齐。

| 页面 | 旧版依据 | 已有或修复 | 未查 / 待验证 |
|---|---|---|---|
| 主页与搜索 | `ui/settings/native_settings_hub.dart`、索引 | 已有页面路由和按开关聚焦 | 未查逐项命中、可用条件和深层定位 |
| 系统权限 | `ui/settings/system_access_page.dart`、`state/access_state.dart`、`ui/access/access_walk.dart` | 修复文件、手机操控、后台、语音四组和厂商条目。沿用首次设置的读数、系统跳转、授权说明、访问记录。无障碍按实际限制及安装来源分步提示。返回重新探测，已开启项不可误触。厂商开关只有确认后才记为已去设置，允许重进 | 待 CI 和各厂商系统页验证。未获得通知、麦克风或存储授权时不应写成已开启。系统权限页不代开手机操控或存储挂载 |
| 通知 | `ui/settings/notification_settings.dart`、`ui/settings/index/spots.dart` | 修复总开关对子项的限制以及逐渠道警告和跳转。设置首页区分全部/部分阻止，搜索「声音、横幅与锁屏」定位到系统行。测试通知用固定示例，复用通知权限检查和渠道，并给出发送结果。恢复实时活动诊断和 HyperOS 焦点通知引导 | 待 CI 测试，实际通知呈现由 Android 及厂商策略决定。未实发通知 |
| 后台 | `ui/settings/native_background_guide.dart`、`background_guide_page.dart`、Android `RuntimePlugin.setBackgroundProtection` | 修复厂商设置及其它品牌路径、系统电池优化、通知状态、常驻指导、本机保活实读状态及粗略位置请求。保留已有远程保活和授权检查。与旧版差别为本机仍由 `PocketDeviceSettings` 校验后台位置和系统定位，打开设置不会直接启用位置保活，设置返回后再点开关 | `NativeShellBackgroundTest` 与 `NotificationSettingsTest` 分别覆盖厂商及状态、写入无效和未授权跳转。真实 ROM 的位置弹窗及厂商路径待验证 |
| 外观与主题 | `ui/settings/appearance/appearance_page.dart`、`hue_slider.dart`、`state/appearance_state.dart` | 修复主题包生效时无法切普通配色。恢复六枚色板、色相条、六个建议色、系统取色及关闭后返回上次预设。复用 OKLCH 与原有偏好，保留已选旧系统壁纸色的用户。搜索可定位到颜色、字体和功能图标 | `AppearanceSettingsTest` 覆盖切出主题包、建议色、拖动、开关及重进。拖动时本地预览，松开后写盘。主题工作室所有编辑、导入导出和真实桌面图标未逐个实测 |
| 壁纸与启动画面 | `ui/settings/appearance/wallpaper_section.dart`、`launch_screen_section.dart` | 已有选择、暂存、预览、取景、视频播放及启动音，`WallpaperBackdrop` 监听存储变化。修复保存完成的换图提示和启动媒体大小 | `WallpaperMediaTest` 增补大小格式。当前按独立页面显式保存，原版部分开关直接保存。动态壁纸遮罩与原版运动时只改文字颜色有差异，待对齐。未做真实媒体导入 |
| 界面与性能 | `ui/settings/native_interface_page.dart` | 未查 | 待核对条件与保存效果 |
| 语音输入与朗读 | `ui/settings/voice_settings_page.dart`、`ui/speech/speech_voice_settings_page.dart`、`speech/speech_voice.dart` | 已有自动、DeepSeek、系统、引擎、云端输入和通话选项。修复「预设」「自定义」只能显示未配置。MiMo、OpenAI、硅基流动、百炼用原有请求格式，支持按服务保存声音、风格及自定义 GET/POST、请求头、JSON 音频字段。试听、消息朗读及通话输出走相同服务和原有传输确认 | `feature-settings` 的 `VoiceSettingsTest` 与 `VoiceSpeechEditorTest` 使用固定离线样例，未联网、未使用真实语音。旧预设需确认保存，无法验证旧自定义头的所属端点时需重填。仅允许 HTTPS 或明确的本机服务，音频地址限同源及百炼对象存储。未接样本克隆，未验证真实厂商声音、模版兼容和设备播放 |
| 隐私与诊断 | `ui/settings/native_privacy_page.dart`、`native_diagnostics_page.dart`、`diagnostics_page.dart` | 恢复分享分组、只读链接数量、本机 OCR 披露和手机控制入口。补本机运行状态、版本、连接与密钥配置标识，手点复制仅从允许的字段生成摘要。补输入法采集上限、保留时间、权限入口、清除状态与取消后迟到回执防护。沿用自动诊断授权、ZIP 导出及 AI 文件发布。Root 版不开放使用统计 | `ShareHostedTest`、`AutomaticDiagnosticsTest`、`AutomaticDiagnosticRowsTest` 使用模拟存储、设备信息及剪贴板，待 CI。复制不附带原始错误、启动参数、日志正文和未核实的命令审批状态。未在真机授予系统权限或访问真实凭据 |
| 模型服务 | `ui/providers/native_providers_page.dart`、`native_provider_detail_page.dart` | 已有 `ProviderController` 增、改、测试、发现模型、删和重读。修复本机 DeepSeek 行只让填 Key 无法去账号页，保留单独 Key 操作和新聊天直达。远端目录只按模型列表展示 DeepSeek 状态，不带入手机登录。补空模型/拒绝配置提示，写后刷新本机目录 | `ProviderSettingsTest` 新增模拟主机切换、账号入口与放弃 Key，不接触真实凭据。已有增、删、确认、发现、默认模型等回归待 CI。远程目录为空、离线进入和订阅撤销细节需继续复核 |
| 模型通道 | `ui/remote/native_model_channel_page.dart`、`state/model_channel_presets.dart`、`ui/remote/channels/channel_draft.dart` | 已有列表、增改删、鉴权、后端分配与校验。修复新建默认值与八个服务预设、拉取后搜索多选和取消、保留手填项及默认模型顺序、六个模型槽位、最多两个网关备用通道、Pi 推理模型勾选。支持按需连通性测试，新增、替换、删除请求头和额外环境变量，重进只展示名称。整行保存保留新宿主的额外槽位，重读不一致提示失败 | `ModelRoutesTest` 和 `ChannelSettingsTest` 新增保存、重读、改址、过期回执、选择器和模拟测试请求回归，待 CI。 |
| 模型通道分配与授权 | `ui/remote/channels/dsh_credential_picker.dart`、`state/model_channels_state.dart`、`native_model_channel_page.dart` | 修复新建通道的 Agent 选择和主机拒绝后的分项提示。本机正常登录后可选已有凭据名称，确认屏列出每个服务地址和已安装 Agent。仅新建、HTTPS 或官方 Gemini 空地址，复用 `CredentialImports` 在确认后开一次性票据。自定义通道按 DSH 优先协议与尾部上下文标记转换规则，复用 `ProviderApi` 维护服务和独立地址绑定，解除时复核原提供商并要求确认 | `ModelRoutesTest`、`ChannelSettingsTest`、`ProviderSettingsTest` 使用模拟授权、模拟主机与合成凭据，待 CI。现有通道的 DSH 变更随保存一并提交，原版旧通道切换独立生效。继续保留已绑定不可直接删除保护。真实迁移和宿主拒绝未实测 |

### 插件

| 页 | Flutter 对照 | 代码核查结果 | 验收 |
| --- | --- | --- | --- |
| 已安装、市场和详情 | `ui/plugins/plugin_detail_sheet.dart`、`plugin_actions.dart`、`state/plugins/installed_plugins.dart` | 已有本机导入、安装/更新确认、允许构建重试、卸载撤销与配置编辑。修复仅中继主机不允许安装时的添加与移除命令复制页。只展示受信任来源的固定版本或可移除包名，不执行命令。为本机正常模式补安装、更新、卸载、开关写入后需要重启时的确认和受控重启请求。实际重启复用引擎恢复入口，拒绝后不补发 | `MarketEngagementTest`、`PluginSettingsTest`、`EngineReportTest` 新增模拟命令、取消、拒绝和归属变化回归，待 CI。连接器专页、消息插件和远程真实安装未实测 |

### 远程主机和备份

| 页 | Flutter 对照 | 代码核查结果 | 验收 |
| --- | --- | --- | --- |
| 备份与远程偏好 | `ui/remote/native_session_backup_page.dart`、`remote/session_backup/backup_store.dart`、`ui/settings/index/spots.dart` | 已有远程主机「更多」入口、离线读取/确认删除、v1 加密目录、合资格中继工作区和主会话筛选、恢复确认、待查回执、提交后防取消防重发。修复设置搜索中备份、自动连接、紧凑历史仅作为页面别名，补独立结果 ID，定位由外壳路由接续 | `NativeSettingsSearchIndexTest` 核对五个中文与英文远程条目，已有 `WorkspaceBackupPageTest` 和 `WorkspaceBackupTest` 覆盖离线删除、失效确认和待查回执。待 CI，未使用真实历史数据 |

## 回归和验收

- `feature-shell` 的 `SystemAccessTest` 检查分组、厂商、不可读取项与受限制设置的步骤判定。设备测试 `SystemAccessPageTest` 从真实 Compose 列表操作，覆盖取消披露、同意、系统返回、状态更新、厂商跳过与确认后重进。隔离偏好文件和系统跳转，不更改真实权限。
- `feature-shell` 的 `NotificationSettingsTest` 在独立偏好文件中点按主开关和子开关，验证保存、重进和系统页入口，使用替身记录发测试通知请求。Robolectric 的 `ShellNotificationAccessTest` 检查系统阻止、固定测试正文、锁屏版本和渠道 Intent，`NativeSettingsSearchIndexTest` 检查中英文跨语言检索。
- 手机只做轻量检查，重型验证交给 CI。以上新增测试待 CI 验证。
