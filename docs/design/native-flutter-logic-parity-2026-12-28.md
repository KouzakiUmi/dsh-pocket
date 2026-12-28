# Android 原生与 Flutter 逻辑全面对照 · 2026-12-28

## 范围与方法

- 原生基线：本地 `main` `577bda167`（2.3.28）。
- 行为基线：稳定版 Flutter `147aa2cb0`（2.3.25）；`reference/flutter` 仅用于追溯历史接线。
- 方法：按实际入口、状态机、协议字段、共享组件和测试调用链做静态对比。手机只做轻量检查，Gradle/Flutter/Dart 测试与构建交给 CI。
- 用户反馈归纳为三类：排版与表现风格变化过大、操作逻辑或入口缺失、字段或协议变化造成兼容性问题。

## 根因概括

1. **共享骨架没有整体移植**：原生多次用传统 `TopAppBar`、通用设置行和简化 sample 替代 Flutter 的 `AppPage`、主题化组件与真实预览，因此差异会成片出现。
2. **入口被降级成“管理页/图标”**：Agents 引擎选择、工作区管理、文件直接分享等在原版是当前上下文内的操作，原生改成跳页或底部面板，导致入口、返回栈和状态承载同时变化。
3. **字段和协议被简化或漏接**：代码块语言、主题字体角色、`rule` 回退、插件 invoke/issues/pending/capability 等字段没有完全按基线投影，出现“界面能画但行为不对”。

## 1. 排版与表现风格

| 差异 | 原生代码 | Flutter 基线 | 影响与修复方向 |
| --- | --- | --- | --- |
| 二级页标题结构不同 | `DshSettingsScaffold` 使用常驻 Material3 `TopAppBar`，标题为 `titleLarge` | `AppPage` 使用 56dp 浮动玻璃返回键、内容区 `headlineLarge` 大标题，滚动后 Compact 标题渐显 | 设置、引擎、账号、插件等页面整体层级不同。共享 scaffold 应改为“大标题内容 + 浮动顶栏 + 滚动compact标题”。 |
| 设置行标题字阶不同 | `DshSettingsRow` 使用 `bodyLarge`（16sp/26.4sp） | `settingsTitleStyle` 明确为 15sp/1.4（21sp） | 所有设置行文字偏大、行高偏松。共享行组件应单独定义设置标题样式。 |
| 设置分区标题内边距不同 | `DshSettingsSection` 标题起点为 20dp | `SettingsSection` 标题起点为 24dp | 分区标题与卡片左边距差 4dp。 |
| 聊天顶栏占位而非悬浮 | `ChatScreen` 先布局 `ChatTopBar`，时间线从下方开始 | `chat_chrome.dart` 手机 `bodyTop=0`，时间线绘制到顶栏玻璃下 | 顶部滚动遮挡、渐隐和沉浸感不同。 |
| 输入框上方缺少 12dp 叠层与底部羽化 | 时间线视口在 composer 上沿结束 | Flutter `overlap=12`，并有 20/44dp 底部 veil/feather | 末条消息与输入框的间距、玻璃穿透感不同。 |
| 工作区选择器热区过宽 | `ChatHomeShell` 使用 `weight(1f)` 通栏可点 | `WorkspaceSwitcher` 固定 36dp 高、左对齐、内容宽热区 | 用户明确指出“大小有问题”。外层可保留布局空间，内部热区应 wrap-content。 |
| 引擎页信息架构不同 | `EngineStatus` 为通用设置行列表 | `EngineScreen` 为状态环 Hero、DSH/Node 统计、三等宽操作胶囊、终端日志卡 | 引擎页辨识度和操作密度差异最大，需要独立页面骨架而非继续堆设置行。 |
| 设置首页/搜索未使用主题背景 | `SettingsFrame` 只有纯 `surface`；只有 `DshSettingsScaffold` 调用 `LocalDshBackdropOverlay` | Flutter 设置页铺 `AppBackdrop` | 主题包纹路/背景在设置首页和搜索页丢失。 |
| 外观页内联分区被拆成路由 | `SettingsAppearance` 将壁纸、启动画面改为跳转行 | `AppearancePage` 内联 `LaunchScreenSection`/`WallpaperSection` | 外观页信息架构与原版不同。 |
| 主题 UI 字体映射丢失 | `Fonts.kt` 的 `headerTitleFont=ui` 在 `followTheme` 下直接返回 SystemSans，未使用 `pack.typography.uiFont` | `theme_style.dart` 保留主题包 UI 字体 | 主题包标题字体不生效。 |
| 主题等宽字体角色映射错误 | `resolvePackRole` 将 UI/阅读角色的 `mono` 映射为系统等宽 | `applyFontRole` 映射 `AppType.monoFamily`，默认 JetBrains Mono | 主题包或用户字体偏好下终端/代码/UI 字形不一致。 |
| 主题 `rule` 回退语义不同 | `DshTheme.kt` 将未设置 `rule` 强制回退 `outlineVariant` | `buildDshThemeStyle` 保持 `null` | minimal bubble/quote 被错误画上灰色分隔线。 |
| 设置开关使用 Stock Material3 样式 | `DshSettingsScaffold` 直接使用默认 `Switch` | `app_theme.dart` 配置浅色钮、透明描边和勾选色 | 开关视觉与原版不同。 |
| 引擎参数页多出入口 | `EngineSettings` 额外放置 Providers/MCP/Plugins | `engine_settings_hub.dart` 仅插件清单和插件表单 | 引擎参数页信息架构和入口范围不同。 |
| 引擎首屏缺状态环与数据 | `EngineReport` 无 Node/DSH 版本、能力、baseUrl、安装进度/失败分类 | `EngineScreen` 有 `PageHero`、`EngineRing`、DSH/Node 统计、运行地址和三胶囊操作 | 引擎页只移植了恢复/维护列表，没有移植首屏。 |
| 壁纸遮罩被简化为均匀蒙层 | `WallpaperBackdrop` 整屏同色 alpha | `wallpaper_render.dart` 按格点/顶底栏测量并空间合成 mask | 静态壁纸可读性和层次不同。 |
| 启动画面默认卡与预览不同 | 默认/自定义都用 `MediaChatSketch`，只有自定义才显示预览 | 默认卡为 `BrandMark`，默认状态也能预览，真实 overlay 含背景、标记和淡入 | 启动页视觉与时间线不同。 |
| 壁纸预览与滑块交互简化 | 预览为简化 sample；滑块连续且使用主色 | 真实 ChatHeader/工具卡/回复/Composer；5% 步进、中性轨道 | 预览参考价值和拖动反馈不同。 |
| 字体选择器退化为单选对话框 | `AppearanceChoices` 使用 `AlertDialog` + label/RadioButton | `FontPicker` 为底部列表，每项显示 label 与 “Ag 永 01” 样本 | 字体选择体验和辨识度不同。 |

## 2. 操作逻辑与入口

| 差异 | 原生代码 | Flutter 基线 | 影响与修复方向 |
| --- | --- | --- | --- |
| 会话列表缺少 Agents 引擎选择行 | `DrawerBrand` 仅有 36dp `home-agents` 管理图标 | `AgentEngineBar` 在搜索与工作区之间显示 DSH/Agent 胶囊、运行/待办点、管理齿轮和渠道 chip | 只能进入管理页，不能像原版一样直接切换聊天引擎。需补数据与 UI 接线。 |
| 抽屉内联搜索被替换 | `onOpenLibrary != null` 时禁用真实 query，改为跳转独立搜索页 | `SessionsDrawer` 始终显示 `SessionSearchBar` | 多一次导航，搜索与筛选上下文不同。 |
| 排队提示架构不同 | `ChatQueue` 为 dock 摘要 + 底部 sheet 管理 | Flutter 将 pending prompt 作为 transcript 内联 `PendingRow`，使用用户气泡和状态文案 | 插话菜单本身基本一致，但排队界面信息架构不同。 |
| 审批/提问卡位置不同 | 请求集中堆叠在 composer 上方 280dp 滚动区 | `ApprovalRow`/`QuestionRow` 内联在 transcript | 审批与发起它的工具调用上下文割裂。 |
| 审批 busy 与风险确认不同 | 长按 1200ms `DshHoldToConfirmDialog`，按钮无本地 busy 互斥 | medium 风险底部 sheet、48dp 单击确认、“不再提示”，并有 busy swap | 交互逻辑不一致，存在重复点击风险。 |
| 设置开关非即时乐观交互 | `Toggle` 只在异步写盘并重新发布配置后更新，且 busy 时禁用 | 旧原生 `NativeSettingsRow` 对普通 toggle 先复制 model 立即重绘，再发 action | 点击反馈滞后，快速操作可能被锁。 |
| 聊天辅助横幅缺失或位置不同 | 仅接 `LowBalanceBanner`；error/notice 在顶栏下 | SafeMode、RootMaintenance 在 composer 堆栈，UnknownResults 仅适用 iOS 和鸿蒙本机引擎；错误/notice 也在输入区上方 | 安全模式、根维护和会话错误入口缺失或视线位置不同。 |
| 新会话欢迎块垂直位置不同 | 剩余空间居中 | `Alignment(0, -0.25)` 偏上 | 问候语和建议卡整体偏下。 |
| 抽屉空状态对齐不同 | 所有空状态垂直居中 | 通用空状态 `Alignment(0, -0.4)`；筛选无结果从列表顶部 56dp 开始 | 空抽屉和筛选无结果视觉位置不同。 |
| 子代理顶栏多模型胶囊 | `compactModel = onNewChat == null`，子代理因此显示模型 | 窄屏已有会话模型只在 composer footer | 顶栏拥挤，且与稳定版显示条件不同。 |
| 抽屉顶部 Web 切换被 Agents 图标替代 | `DrawerBrand` 只有 Agents 管理图标和新对话 | `sessions_drawer.dart` 顶部有 `ModeKey`/Web 切换 | 原版 Web/模式入口丢失，Agents 图标占据了相同位置。 |
| 子代理页分段结构被压平 | `SubagentsTab` 用连续 `DshSettingsRow` + 纯文本标题 | `SubagentsTab` 使用 `SubagentTreeCard` + `ListPageCard`，组间 24dp | 用户截图所示“一整个列表”的直接来源。 |
| 思考翻译未启用仍渲染 | 待专项审计插件能力门控 | 待对照 Flutter 翻译插件贡献与启用状态 | 每次出现失败重试按钮。 |
| Agent 回复缺分享/朗读 | `AgentScreen` 未向 `ChatTimeline` 传 `replyMenu` | `assistant_message.dart` 和 Agent 分享作用域提供分享、朗读 | Agent 回复操作不完整。 |
| 团队成员只能只读预览 | `AgentTeamPage` 成员点击进入 `ChildPreview` | `team_page.dart` 成员进入可续聊子会话并 pop 回根 | 团队页无法继续成员对话；现有测试甚至固化了只读行为。 |
| 文件目录不自动刷新 | `WorkspaceBrowser` 只在 request 变化时读取一次 | `workspace_state.dart` 订阅 `workspaceFiles/watch` 并防抖 relist；文件页有下拉刷新 | Agent 新建/修改文件后必须手动重进。 |
| 文件长按缺直接打开方式/分享 | `WorkspaceBrowser` 只能预览、复制路径、下载、另存为 | `workspace_browser.dart` / `artifact_card.dart` 直接提供 openWith/share | 多一次保存步骤，无法直接交给其他 App。 |
| 终端缺登录链接条 | `TerminalInput` 无 login link 检测 | `TerminalLoginLinkBar` 扫描可见行并打开/复制可信 URL | CLI/Web 登录链接需手动选词复制。 |
| 终端等宽字体忽略主题 | `TerminalDisplay` 固定 `Typeface.MONOSPACE` | `terminal_screen.dart` 使用 `DshThemeStyle.resolvedMonoFamily` | 主题包/字体偏好变化后终端字形和 cell 宽度不更新。 |
| 引擎切换返回栈不同 | 原生 `SelectedBackend` 推完整 `AgentRoutePage` | Flutter 在当前 HomeShell 原地替换聊天表面 | 原生 Back 会离开 Agent 聊天；仅加胶囊不能声称返回栈已对齐。 |
| 设置搜索丢失引擎定位参数 | `EnginePage` 为 object，未携带 `focus` | Flutter 任意 spot 都可用 `SpotFocus` 包装目标页 | 搜索“引擎重置”等行后能返回搜索，但落点错误。 |
| 工作区管理使用底部面板 | `managing` 瞬态标记 + `WorkspaceDialogs` 覆盖当前列表 | Flutter push `WorkspacesPage` 全页路由 | 视觉、进程恢复和返回栈承载不同。 |
| 引导页顶栏与切步动画不同 | 步骤条在滚动内容流中，页面直接 key 切换 | 固定 56dp 顶行、居中步骤条、leading 槽和漂移淡入 | 引导页层级与切步观感不同。 |

### 分段结构丢失的代表页

| 页面 | 原生现状 | Flutter 基线 |
| --- | --- | --- |
| 模型渠道编辑 | 六类字段在一个 AlertDialog Column | Basic / Endpoints / Models / Advanced / Users / Actions 六组 |
| MCP 服务器编辑 | 连接、认证、环境、高级、探测在一个 Column | basic / remote / auth / local / account / env / advanced / probe 多组 |
| 插件配置 | 所有 schema 字段一个无标题 Section | 按 `section.id` 分组，reset/docs/web/actions 独立 |
| Provider 模型编辑 | ID/Name/Context/Output/Vision/Thinking/Levels 连续堆放 | BasicInfo / TokenLimits / Capabilities 三组 |
| 朗读服务编辑 | preset、Key、voice/style、custom request 混在一个 Column | Source / Service / Credentials / Request / Preview 分组 |
| Agent API Key 表单 | URL/Key/Model 无分组，use-account 并入已保存 Key 卡 | BasicInfo / Connection 两组，keys 与 use-account 分开 |
| 插件详情操作 | connectors/open-web/install/uninstall 裸行 | Enable / Info / Config 独立卡片 |

## 3. 字段与协议兼容性

| 差异 | 原生代码 | Flutter 基线 | 影响与修复方向 |
| --- | --- | --- | --- |
| 代码块忽略语言字段 | `ChatMarkdown` 调 `highlightCodeSimple(code, syntax)`，不传 `block.language`；仅通用 lexer | `CodeBlock` 调 `highlightCode(code, language, brightness, style, accent, syntax)`，按语言高亮并做流式增量限制 | Dart/Kotlin/TS/JSON 等颜色、注释/字符串边界和流式闪烁不同。需移植 language-aware highlighter，而不是继续扩简单关键字表。 |
| 插件面板“可显示但不可工作” | 待专项审计 `PluginDocument`、`PluginDrafts`、`PluginRuntime`、`PluginStream` | 待对照 `PluginView`、`PluginDraftController`、`runNativeTap`、`DshGoStream` | 优先核对 view/data/rev/live、action/value/context/userGesture、sub/data/patch/stale/end、effects 与 seat 字段。 |
| 其他字段/ Schema 差异 | 待矩阵补全 | 待矩阵补全 | 包括主题包、Host UI、模型目录、Agent/Hive 与设置 Schema。 |

## 修复顺序

1. **P0 兼容性**：先修插件协议/字段断点和代码块语言字段，保证功能不因渲染层差异失效。
2. **P1 入口与操作逻辑**：Agents 引擎选择、抽屉搜索、排队/审批内联、busy 与风险确认、缺失横幅。
3. **P2 共享排版与风格**：设置 scaffold、行字阶、聊天 chrome、工作区选择器、引擎页骨架、主题 token 消费。
4. **回归**：每类补现有模块测试与 CI 清单；手机仅运行 `git diff --check`、语法/配置/接线检查，重型验证标记“待 CI 验证”。

## 2.3.29 交付状态

- 原生基线：`577bda167`（2.3.28）；初始 checkpoint：`455efd16e`。
- 文件/终端：`6c36cc601`；Agent/蜂巢：`c62edc973`、`7bef9c5d9`；插件：`97ec87586`、`50793a9ef`；壳层：`a32c89ab0`，合并点 `7f849f266`。
- 聊天：`09345b92c`，合并点 `6ff34b1f4`；设置：`1591cad16`、`a99b567a7`，合并点 `18be4ddd5`。
- 设置线审查中补回缺失的 `FormGroupSection` 定义，并修正开关在外部写入期间点击被吞、失败后同目标点击不重试的边界。
- 所有新增 JVM 用例进入现有 `testDebugUnitTest`，Compose 用例进入已注册的 `connectedDebugAndroidTest` 类；未修改 CI 清单。手机未运行 Gradle/Flutter/Dart 测试或构建，全部标为「待 CI 验证」。

| 对照项 | 状态 | 落点与说明 |
| --- | --- | --- |
| 设置 scaffold、行字阶、分区间距、主题背景 | 已完成 | 初始 checkpoint + 设置/壳层线；首页与搜索接入共享骨架。 |
| 聊天悬浮顶栏、12dp 叠层、顶部渐隐、底部 veil | 已完成 | 聊天线；保留原生既有模糊，不叠加第二层 GPU 模糊。 |
| 工作区选择器热区 | 已完成 | 初始 checkpoint；外层保留布局空间，内部热区按内容宽度。 |
| 引擎页 Hero、状态环、版本/能力、三胶囊 | 已完成 | 设置线；旧行 tag 保留，恢复/维护列表未删。 |
| 外观页内联启动画面/壁纸、字体样本列表 | 已完成 | 设置线；默认启动画面与预览使用品牌标记。 |
| 主题 UI/等宽字体角色与 `rule` 回退 | 已完成 | 初始 checkpoint；未改正常主题默认值。 |
| 设置开关样式、语义与乐观状态机 | 已完成 | 设置线；快速点击 latest-wins，失败只回弹一次。 |
| 静态壁纸空间遮罩 | 已完成 | 设置线；动态播放与未保护路径保留原均匀 veil。 |
| AgentEngineBar | 抽屉切换已核实 | 胶囊、状态点、管理齿轮、原地切换、持久化、引擎图标与渠道 chip 已完成；`c553cd7e8` 明确禁止按抽屉缓存跳转登录。实时选择和设置「使用」另行核对。 |
| 抽屉内联搜索 | 已核实非缺陷 | Flutter 稳定版同样用胶囊跳独立搜索页，原生保持该行为。 |
| 排队提示内联用户气泡 | 已完成 | 聊天线；保留批量管理 sheet。 |
| 审批/提问内联、busy、Medium 风险确认 | 已完成 | 聊天线；附着卡片不重复，孤立请求进时间线尾部。 |
| SafeMode/RootMaintenance/error/balance 横幅 | 已完成 | 改经 `ChatScreenCallbacks.composerBanners` 无条件注入（不受自定义 `headerActions` 影响）；补齐试用期横幅（`safeState == "probation"`）、停止中文案、点击进入引擎详情及「帮我修复」草稿按钮。 |
| 欢迎块偏上、抽屉空状态 | 已完成 | 聊天线 + 壳层线。 |
| 子代理顶栏模型胶囊 | 已核实跳过 | 窄屏已有会话在 Flutter 也不显示顶栏模型胶囊；原生走 composer footer。 |
| Web/模式切换、子代理全屏路由、引导页 | 已完成 | 壳层线 + Agent 线。 |
| Agent cwd、分享/朗读、团队续聊、Hive 轴线 | 已完成 | Agent/蜂巢线 + 壳层接线。 |
| 文件实时刷新、直接打开/分享 | 已完成 | 文件/终端线。 |
| 终端登录链接、主题等宽字体 | 已完成 | 文件/终端线。 |
| 引擎切换返回栈、设置搜索焦点定位 | 已完成 | 壳层线；引擎选择不 push 新路由。 |
| 语言高亮、分块缓存、流式冷却 | 已完成 | 聊天线；复制仍使用纯文本。 |
| 翻译 404 UI | 已完成 | 初始 checkpoint 修生产逻辑，聊天线补 UI 回归。 |
| 插件滚动、401、部分失败、ACK/代际隔离 | 已完成 | 插件线；冷启动 slots probe 由壳层接线。 |
| Channel/MCP/Provider/Voice 表单分组 | 已完成 | 设置线；共享 `FormGroupSection`。 |
| 工作区管理全页路由 | 已接入，待回归 | `33b81d6b4` 注册 `composable<WorkspacesPage>`，保留宿主目录订阅。单目录操作仍使用底部面板。 |
| Agent API Key 表单、插件详情操作分组 | 已完成 | 已拆分已保存 Key 与回退账号/新增分组，API Key 表单按 BasicInfo/Connection 分组；插件详情增加启用开关卡片并合并操作卡片。 |
| 窄屏内嵌 Agent 菜单按钮 | 已完成 | `EmbeddedAgentSurface` 窄屏列表与聊天顶栏透传 `onOpenDrawer` 并提供 `open-session-list` 按钮。 |
| G2 连续曲率超椭圆圆角（`SquircleShape`） | 已完成 | [Shapes.kt](../../native/core-design/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/core/design/Shapes.kt) 与 `DshSheets.kt` 实现基于 `SQUIRCLE_REACH_FACTOR`/`SQUIRCLE_CONTROL_RATIO` 与边长归一化的 `SquircleShape`，区分 `squircle` / `round` / `bevel`。 |
| 玻璃边缘高光与 API 31+ 实时局部模糊 | 已完成（待真机核验） | [DshBackdrop.kt](../../native/core-design/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/core/design/DshBackdrop.kt) 增加 `recordGlassBackdrop` 与 `dshGlassSurface`（45% 顶缘高光 + 细描边 + API 31+ 局部 `BlurEffect`），[DshTheme.kt](../../native/core-design/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/core/design/DshTheme.kt) 补齐壁纸下 `outlined` 顶栏半透底托，接入 `ChatTopBar` 与 `ChatComposer`。 |
| 壁纸/主题包上下边缘纯色遮罩带 & `AgentScreen` 悬浮框架 | 已完成 | 抽取共享 [ChatChromeFrame](../../native/feature-chat/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/chat/ChatChrome.kt) 用 `BlendMode.DstIn` 反向透明渐隐替代纯色色带（消除壁纸/纹理断带）；`ChatScreen` 与 `AgentScreen`（含 `.chatBackdrop()`）共用同一套悬浮顶栏、12dp overlap、顶/底羽化框架。 |

### 既有 Pocket Flutter 补丁复核（相对本地 `main`）

- **已对齐（无需重复移植）**：
  - `c4941ba73`（更新安装优先走系统默认 APK 处理器 `ACTION_VIEW`，仅在无处理者时回退会话安装）与 `5a8e76ce4`（`.dshdelta` 差分更新与完整 APK 回退）→ `PocketUpdates.kt`、`PocketUpdateStatus.kt`。
  - `01d71fadd` + `9ca1a38a3`（受管 Pocket Agent 确认卸载、`in-use`/`unmanaged` 提示与卸载后刷新）→ `AgentBackendSettings.kt`、`AgentSettingsLogic.kt`。
  - `450d38901` + `9ba3ad97e` + `pocket-hive-disable`（按主机禁用 Agent 的 Hive 派发、接收人拨盘、侧栏、任务板、`say` 与 `hive-availability` 同步）→ `HiveSeats.kt`、`HiveRecipientDial.kt`、`HiveRoomSide.kt`、`HiveTaskBoard.kt`、`HiveRoute.kt`、`AgentSettingsLogic.kt`。
  - `20eb42831` + `47108b413` + `87de6b99e`（本机运行会话后台网络检查与独立重试提示）→ `BackgroundTransportNotice.kt`。
  - `b78a02d06` + `247267535`（校验登录链接与 Kiro/Perch/Devin CLI 自动登录）→ `AgentLogin.kt`、`AgentSignInPage.kt`。
- **已修复补丁缺口（本轮合入）**：
  - `956401960` + `42bda51b6`（AGY 登录视图与 CLI 账号状态对账、API Key 不遮蔽/冒充账号登录状态、登录后后台复核状态且不因过期 `signInMissing` 回退提示）→ `AgentLogin.kt`、`AgentSignInPage.kt`、`AgentLoginTest.kt`。
  - `b0ef1d2c1`（遵循宿主下发的 `installVersion` 能力，补齐直装 CLI 更新/非受管卸载提示与 `alwaysListedAgents` 在 `main` 分组保底展示）→ `AgentSettingsLogic.kt`、`AgentBackendSettings.kt`、`AgentSettings.kt`、`AgentSettingsLogicTest.kt`。

### 2026-12-28 收工核对

上文的初查差异保留作历史记录。当前以本节和[组件审计](native-component-audit-2026-12-28.md)为准。应用层参照 `147aa2cb0`，早期参考分支继续保留。以下证据是源码和测试接线核对，新增行为待 CI 验证。

| Flutter 行为或历史修复 | Android 落点与验证入口 |
| --- | --- |
| `52e9acb27` → `167774a26`，`mention_syntax.dart` 中文标点和引号 | `ChatMentions.kt`、`ComposerReferences.kt`、`ChatTimelineItems.kt` 保留紧邻文件引用的正文，带逗号的文件名加引号。见 `ComposerReferencesTest` 与 `ChatTimelineModelTest`。 |
| `ceddaaeb7`、`147945d07`、`46acdfb56` → `1812240f3`，自定义 Agent 模板和来源列表 | `AgentCustomPage.kt` 与 `AgentCustom.kt` 保留 15 个 ACP 模板，`NativeConversations.kt` 和 `AgentRoute.kt` 按来源主机与列表校验。`AgentCustomPageTest` 含删除、模板和切回同名主机。 |
| `36abe67bd`、`a78afdfdc` → `6e54c13d8`，Git 账号复核 | `NativeMainActivity.kt`、`SettingsHome.kt`、`PocketGitBinding.kt` 前台按 15 分钟复核并允许重试。`PullRequestAccount.kt` 核对 ID 和会话，见 `PullRequestTest`。 |
| `unknown_results.dart` 的 `durableCallsHostProvider` | `77b67c762` 已核对仅在 iOS 或鸿蒙的活动本机开放，Android 不显示对应入口。 |
| 抽屉直切与登录后明确选择 | `c553cd7e8`、`c6ca62dbb`、`892e13989` 区分缓存直切、实时缺登录选择和一般设置登录。受当前主机约束的一次选择只触发一次标准打开，草稿不自动发送。见 `AgentScreenTest` 和 `NativeChatDeviceTest`。 |
| 工作区入口和返回 | `33b81d6b4`、`0297b1f6f`、`a30d9e24e` 已在 `NativeConversations.kt` 接通 `WorkspacesPage`。`6f8f49ea5` 调整管理页、操作面板和重新打开抽屉的回归。 |
| Agent 双侧面板、当前目录和快捷功能 | `ec4595167`、`c269f95192` 接入 `AgentDrawerBinding` 和 `AgentConversationPanel`。嵌入入口不再触发普通 DSH 右面板。`NativeChatDeviceTest`、`AgentTimelineTest`、`ChatHomeShellTest` 派发实际手势或校验判定与会话归属。 |

### 剩余问题清单

1. 对比 Flutter 的进度历史计划、变更所属回合及用量详情。当前展示目标与待办，变更列表复用文件差异组件，详细上下文和压缩仍跳到既有用量面板。宽屏常驻侧栏、Hive 和独立 Agent 路由逐项实测。
2. 实测 Android 12 以上毛玻璃、高刷新率、动效关闭、浅深色和背景播放。`fb6618a70`、`5e3b7d8f2` 已改窗口与背景生命周期。默认主题的 MIUI 上滑缩小停顿仍需真机定位。
3. 复核插件页首次加载回弹、设置摘要数据来源和不同后端的真实工具流。保留未识别样本的去敏事件顺序，不记录凭据。详见[当前交接](../../HANDOFF.md)。

### 历史验证边界（结果仅适用于当时提交）

- 主题与会话渲染修复轮（`fix/h25-theme-chat-rendering`）已在 Windows 本机完成离线 Gradle 与隔离 Android 11 模拟器（`DshParity26` / `emulator-5582`）验证：4 个受影响模块 JVM 单测 **753/753** 通过（`core-design` 20、`feature-chat` 272、`feature-agent` 117、`feature-shell` 344），`tooling/test_check_native_results.py` 通过；模拟器 Compose 用例 **163/163** 通过（`DshThemeAndComponentsTest` 13/13、`ChatScreenTest`+`ChatComposerTest`+`ChatHomeShellTest`+`ChatMarkdownTest` 99/99、`AgentScreenTest`+`AgentActivityScreenTest` 43/43、`AppearanceSettingsTest`+`ThemeStudioSheetTest` 8/8）。
- 本文件仍不代表真机验收通过；API 31+ 实时局部毛玻璃观感、完整 Linux CI、签名 Release APK、小米 15 高刷上滑手势与真机回归均待推送后 CI 与真机完成。
