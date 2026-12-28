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
| 聊天辅助横幅缺失或位置不同 | 仅接 `LowBalanceBanner`；error/notice 在顶栏下 | SafeMode、RootMaintenance、UnknownResults 在 composer 堆栈；错误/notice 也在输入区上方 | 安全模式、根维护、未知结果和会话错误入口缺失或视线位置不同。 |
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

## 当前边界

- 已完成快进：本地 `main` 从 `a4d1b779` 到 `577bda167`；旧未提交文档保存在 `stash@{0}`（`pre-fast-forward-2.3.28-local-docs`）。
- 本文件是静态对照矩阵，不代表真机验收通过。
- 未运行 Gradle/Flutter/Dart 测试或构建，未安装、未推送、未发布。
