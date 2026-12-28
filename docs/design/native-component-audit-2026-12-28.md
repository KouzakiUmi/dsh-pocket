# Android 原生组件复核与交接（2026-12-28）

## 核对边界

Flutter 取 `147aa2cb0:app/lib/ui/`。Android 取本地 `main` 的 `8a57cf511`。本文的行号均固定在这两个快照，后续修改请按符号复找。工作树、远端主线和已发布 APK 可能位于不同的提交。手机只做轻量检查，重型验证交给 CI。

基线 `git ls-tree -r --name-only 147aa2cb0 -- app/lib/ui` 共有 39 个一级目录、914 个文件。下表覆盖全部目录的归属，逐项核对设置主页、功能目录、外观入口和选定子组件。其他区域抽查实际路由、事件或现有回归。没有逐一验收 914 个文件，也没有从文件名相似推断交互一致。本文不提供像素、动画时序、真机行为或测试通过率结论。

路径简写中，Flutter 从 `app/lib/ui/` 起算。Android 的 `SettingsHome.kt`、`NativeMainActivity.kt`、`NativeConversations.kt`、`ThemeStudio*.kt` 位于 `native/feature-shell`，`PluginHostTiles.kt` 与 `WallpaperSettings.kt` 位于 `native/feature-settings`。其余文件可用 `git ls-files 'native/*/src/*/文件名'` 定位。

## 交接更新（2026-12-28）

- 设置改动 `f4f073b7d7` 已随 `30ab0605b4` 合入本地 `main`。`SettingsHome.kt` 的 `SettingsGroupRows` 在帮助首项显示 `settings-ask-ai`，仅在 `LocalAskGuide` 可用时出现，打开 `GuideTopic.Overview`。精简模式仍单独过滤社区。`ShellPluginEntries.kt` 与 `PluginHostTiles.kt` 将已有动态行放在能力组插件管理之后，保留空列表、失败重试、登录归属检查与原功能目录分组。
- 摘要覆盖当前主机可确认的 Agent 名称、当前语音选择、SSH 书签数量、已读取的安装包数量和当前远程类型。插件数量使用既有列表结果，不额外探测主机。账户余额与警告、权限默认值、个性化、手机就绪状态、搜索配置仍缺少可直接复用的公开快照，继续按下表追踪。`AboutPageTest`、`NativeSettingsSearchIndexTest`、`PluginSettingsTest`、`VoiceSettingsTest` 新增断言待 CI 验证。
- 背景改动 `dd18fecf8d` 提交在 workspace 分支，集成时核对本地 `main`。旧 `WallpaperBackdrop.kt` 将前后台播放状态放入图片标识，静态壁纸也默认为可播放，导致禁用缓存的图片在暂停和恢复时被移除重建。现在静态图不订阅播放生命周期，视频海报随文件和播放选项保留。`ThemeArtwork.kt` 和 `ThemePackBackdrop.kt` 按 WebP 的 VP8X 动画位区分静图，避免静态 WebP 在暂停与恢复时切换解码器。`WallpaperMediaTest`、`LocalThemeLibraryTest` 已增加回归，待 CI 验证。
- 适用范围有别。`NativeConversations.kt:587–590` 在聊天挂载自定义壁纸，设置页只有主题提供背景时才由 `NativeMainActivity.kt:350–353` 叠加主题背景。`MainActivity.onPause` 通知手机控制更新可见状态，`onStop` 刷新后台保护。`ShellRefreshRate.kt` 在失焦时取消待执行请求，`PluginEntryHost` 复用 Activity 窗口。尚无真机帧记录证明这些路径导致 MIUI 上滑停顿，不能据静图改动宣称系统动画已恢复。后续请对比默认主题、静态 WebP、动态背景下的普通设置及插件设置，区分上滑取消和完整返回桌面。手机只做轻量检查，重型验证交给 CI。

## 首次审计的差异（基于 `8a57cf511`，当前进度见上节）

本表记录核对时的行为。设置项由 workspace 分支负责人跟进，集成负责人核对主线与验证结果。未接入的摘要须先确认真实数据归属，不应为了主页展示主动探测远端或从旧主机读取状态。

| 项目 | Flutter 证据 | Android 证据与跟进 |
| --- | --- | --- |
| 帮助首项 | `settings/native_settings_hub.dart:235–243` 根据 `askAiAvailableProvider` 打开 `AskAiTopic.overview` | `SettingsCatalog.kt:18` 只有社区、诊断、关于。`NativeMainActivity.kt:341–354` 已向设置树提供 `LocalAskGuide`，非托管宿主或 Web 首页为 null。复用 `AboutPage.kt:138–140` 的 `guide.open(GuideTopic.Overview)`，保留原有搜索提问和关于页入口。可用时显示在帮助首位，不可用时隐藏并去掉分隔线。 |
| 账户与引擎摘要 | `native_settings_hub.dart:113–139` 的账户标题、副标题、警告及引擎状态，另有 GitHub 登录提示 | `SettingsHome.kt:154–173` 按本机能力和远端状态决定跳转，账户使用固定标题，引擎已有阶段与安装信息，`localGit.Banner` 单独渲染。只展示当前宿主拥有的可公开信息，保留原跳转和登录提示。 |
| AI 与能力 | `native_settings_hub.dart:141–161` 的 Agent、权限警告、个性化、手机控制、搜索和插件状态 | `SettingsHome.kt:102–125,184–190` 的 `detail` 及 `warning` 尚未覆盖。按已有状态补充可确认的值，未加载或未知时省略，不把未知显示为关。 |
| 语音与远程 | `native_settings_hub.dart:208–233` 的语音与 SSH 摘要 | 同一 `detail` 仅给引擎设置标注主机。仅使用已加载的安全概要，不拼接密钥、用户名、地址或路径。 |
| 设置分区内插件 | `native_settings_hub.dart:151–171` 固定插件管理行之后枚举动态项 | `SettingsHome.kt:176–181` 在 AI 组前单列，`ShellPluginEntries.kt:83–95` 复用 `PluginHostTiles.kt:169–207`。应紧随能力组插件管理行，避免重复组标题。功能目录与设置共用入口宿主，修改时须保留目录独立分组和登录隔离。 |

## 设置主页与搜索

| 基线组件 | 本地实现及可复核行为 |
| --- | --- |
| `settings/native_settings_hub.dart:102–263` | `SettingsCatalog.kt:8–47` 声明 AI、能力、外观、通用、主机、帮助。精简模式隐藏社区，搜索命中隐藏社区时跳转界面设置。设备、引擎、启动图标分别按能力过滤。帮助首项和动态插件差异见上表。 |
| 搜索与详情返回 | `SettingsHome.kt:136–152` 进入 `ShellPage.Search`。`NativeMainActivity.kt:309–339` 区分设备页、已连接设置、冷启动远端选择，注释明确避免用 singleTop 覆盖原搜索。`SettingsSearch.kt:156–162` 允许直接提交搜索词提问，不能替代帮助组概览入口。 |
| 外观、通用与主机行 | `SettingsHome.kt:102–125,182–197,210–233` 已显示主题与模式、文本尺寸、语言、界面、通知、性能、电池与版本。文本尺寸下有折叠步骤开关。大字号切换为下置说明。`NativeMainActivity.kt:433–483,553–612` 区分设备设置、引擎和连接中页面。 |
| GitHub 与第三方页面 | `SettingsHome.kt:127,173` 使用 `PluginEntryHost` 与 `localGit.Banner`。`f4287148b` 已将全页插件表单放回 Activity 窗口并收敛退后台显示模式写入。小米上滑返回桌面的系统动画仍需真机验证。 |

## 全部功能目录

对照 `features/feature_catalog.dart:195–428` 的 `FeatureItem.id` 与 `AllFeaturesPage.kt:20–60` 的 `PocketFeature`，按声明顺序比较，Android 固定条目共 28 个，两侧相同。点击核到 `features/all_features_page.dart:65–137`、`AllFeaturesPage.kt:99–130` 和 `NativeConversations.kt:1524–1561,2043–2051`。这里核的是入口与分发，未在真机逐个打开目的页。

| 分组与条目 | 核到的 Android 动作或限制 |
| --- | --- |
| 当前会话（10）`session-detail`、`artifacts`、`files`、`terminal`、`export`、`jobs`、`plan-goal`、`skills`、`subagents`、`reference` | 前九项需要会话。详情回到面板，计划与子代理切详情标签，其余进入对应页面。引用关闭面板返回编辑器。无会话标题行禁用。 |
| 自动化（1）`schedules` | 打开 `ScheduleSettingsPage`，对应 `NativeConversations.kt:897`。 |
| 插件（6）`plugins`、`cordis`、`hive`、`agent-team`、`cot-translation`、`voice-input` | 插件管理、Cordis、蜂群房间、团队、指定翻译包、回编辑器。语音另有 `voice-input-web` 行进入 `CatalogWebRoute(voiceInput = true)`。 |
| 社区与分享（4）`forum`、`community`、`ds-bot`、`share-profile` | 前两项在精简模式隐藏。Bot 进 `BotsRoute`，分享提交 `ShellEntry.Share`。 |
| 工具（3）`search`、`workspaces`、`web` | 搜索进会话库，工作区进 `manage()`，Web 使用非语音目录路由。 |
| 设置（4）`models`、`permission`、`phone`、`remote` | 供应商、权限、手机操控、远程主机各有分发。另有 `all-settings` 触发 `settings-search`。 |

`feature_catalog.dart:430–456` 的 `system-actions` 是非 Android 环境替代手机操控的分支，不计 Android 缺口。`483–523` 的 `plugin-panel` 源于动态席位。Android `PluginHostTiles.kt:37–113` 也区分功能与设置，功能目录在 `AllFeaturesPage.kt:130` 将动态行放在插件组后方的独立列表项，Flutter 在原组尾部插入。此处仍有分组外观差异，需与设置页的插入位置分开验收。

## 外观、主题编辑与背景

| Flutter 证据 | Android 证据与边界 |
| --- | --- |
| `settings/appearance/appearance_page.dart:94–138` 的模式、主题色、字体与功能图标 | `SettingsHome.kt:249–284` 的 `HostModeSource`、`AppearanceModes`、`AccentPalette`、`FontChoiceRows`、`TileStylePicker`。主机指定模式时本机模式选择受限，颜色选择走 `chooseAccent`。未逐个核对色值、字号与自定义字体度量。 |
| `app_icon_picker.dart` 与 `icon_shortcut_sheet.dart:42–53,139,217` | `SettingsHome.kt:285` 仅在有 `launcherIcons` 时挂载 `LauncherOptions`。`LauncherSettings.kt:48–116` 有选择、失败重试和 `PictureShortcutHost` 条件下的图片快捷方式。桌面图标刷新、固定快捷方式授权需真机。 |
| `theme_packs_section.dart:66–155` 的选择、导入、导出、移除和工作室 | `SettingsHome.kt:302–305` 接 `ThemePacksSection.kt:68–101,119–169`，有默认主题、各包菜单、编辑或基于已有包新建、ZIP 导入导出、删除入口。未对各来源的包做导入导出往返。 |
| `theme_studio_groups.dart:30,121,392,677,781,957,1140` 的七区，`theme_studio_sheet.dart:161–229,397` 的 JSON、模板、保存和预览 | `ThemeStudioSheet.kt:37–42,104–112,226,296` 的七区、素材、提交、预览与 JSON 编辑器，`ThemeStudioGroups.kt:142,210,238,274,324` 连接背景、字体、形状、组件、新对话。这里只确认分区和操作存在，颜色与插图的逐字段消费、错误定位及动效需另核。 |
| `launch_screen_section.dart:42–52,148,224,353–389` 和 `wallpaper_section.dart:55–125,301,382,599` | `SettingsHome.kt:286–300` 分别以 `launch-screen`、`wallpaper` 调用 `WallpaperInlineSection`。`DeviceSettings.kt:209–211` 保留独立页。`WallpaperSettings.kt:109–220,265–360,386–407,434–475` 有草稿、默认及自定义卡片、预览、替换、启动背景、声音和独立页保存。 |
| `wallpaper_section.dart:103–108,226–244` 的缩略烘焙、取景与强度滑块 | `WallpaperSettings.kt:361–382,593–610` 有缩放平移、亮度、暗度、保护、动图及音量。Flutter 依当前亮暗模式只显示一个色调滑块，Android 同时显示亮暗两个。Android 模糊滑块限 API 31 以上且轻量模式禁用。旧系统模糊效果、预览与应用后一致性仍待复核，不能据此声明全版本一致。 |

## 全目录范围与抽查索引

| 基线目录（文件数） | 证据与未覆盖部分 |
| --- | --- |
| `settings` 66、`features` 27、`theme` 27、`wallpaper` 3、`launch` 3 | 见上三节。外观选项与预览抽查止于入口和选定编辑控件，未遍历底层主题包解析器。 |
| `shell` 37、`common` 56、`fx` 55、`modes` 2 | `NativeMainActivity.kt:309–354` 的页面切换、动效、主题背景与共享环境，`DeviceSettings.kt:246–252` 的精简和原生／Web 选择。共享特效、手势与模式切换全链未逐个验收。 |
| `chat` 242、`session` 12、`workspace` 7、`files` 4、`terminal` 7 | `NativeConversations.kt:473,535–545,951,1174–1210,1528–1540,2172` 包括会话生命周期、产物、工作区、文件、终端和会话面板。`bb740a2d9`、`33b81d6b4`、`150cddcb7`、`af9ee28a6` 已覆盖工作区全页与宿主接线变化，后续查 `WorkspaceManagerTest` 及 `NativeChatDeviceTest`。没有重验每种会话请求。 |
| `agents` 5、`hive` 27、`bots` 28、`cordis` 2、`plugins` 67 | `NativeConversations.kt:672,789,920,1210,1535–1545` 有 Agent、插件、团队、蜂群、Bot 和 Cordis 入口。`e52ef6440`、`5d2bc9a2a` 有实时选择与登录回归，`7e3fd5155`、`d96017c1f` 涉及工具识别和结果显示。尚未穷举真实 Agent 的所有事件体与插件表单。 |
| `engine` 12、`engine_settings` 18、`providers` 17、`remote` 54、`account` 2、`speech` 7 | `NativeMainActivity.kt:553–572` 及 `NativeConversations.kt:661–672,809–843,1104–1111` 分流本机引擎、远端、MCP、语音、账户与供应商。仅核对入口，未使用真实账号或接入远程主机。 |
| `access` 7、`phone` 38、`onboarding` 14、`safe_mode` 7、`notify` 4 | `DeviceSettings.kt:226` 调用系统访问页，`NativeConversations.kt:282,345,428,1555` 涉及引导、手机控制、安全模式和提醒过滤。系统授权、首次启动与恢复流程仍需设备验证。 |
| `forum` 9、`community` 2、`share` 10、`share_code` 8、`share_hosted` 5、`replay` 7、`web` 11 | `NativeMainActivity.kt:315,442,484–544` 有已托管分享、社区、分享预览和回放转草稿，`NativeConversations.kt:905–913,1546–1552` 有论坛、社区与 Web。分享码的每种编码未逐项查，回归入口包括 `ShareCodecTest`、`ShareHostedTest`、`ReplayTimelineTest`。 |
| `update` 3、`star` 2 | `SettingsHome.kt:83,123` 读取更新与关于标记，`PocketUpdateSheetTest` 在设备清单。Flutter `shell/home_shell.dart:332` 的 `StarPromptHost` 受 `app/lib/state/star_prompt.dart:30–33` 的 `DSH_STAR_PROMPT` 环境开关约束，默认关闭。未确认目标构建启用该开关，暂不新增弹窗。 |

## 交接与验证

- 历史 `native-migration-inventory.md`、`android-flutter-parity.md` 和 `native-flutter-logic-parity-2026-12-28.md:148–159` 仅用于定位。工作区全页、Agent 选择和蜂群入口以当前主线符号为准。尤其早期清单的蜂群移除记录不再代表 `RoomsRoute` 当前行为。
- `tooling/check_native_results.py:32–63` 已列出 `WorkspaceManagerTest`、`NativeChatDeviceTest`、`AboutPageTest`、`AppearanceSettingsTest`、`PluginSettingsTest`、`ThemeStudioSheetTest`、`WallpaperMediaTest`、`WallpaperSettingsTest` 等。新增断言优先放入对应现有套件。列入清单不能替代实际测试结果，待 CI 验证。
- 集成时复核帮助首项可见性与单次打开、精简模式、切换主机后的摘要清空、动态插件空列表和登录变更、目录返回位置。另保留真机项，包括 MIUI 上滑、启动器图标、背景播放及 API 31 前后的效果。本文不改变运行时代码、发布配置或设备状态。
