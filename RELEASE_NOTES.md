# DSH Pocket 2.3.29 · 原生界面与 Flutter 2.3.25 逻辑对照修复

本版以稳定版 Flutter 2.3.25 为界面与行为基线，集中修复 Android 原生聊天、设置、Agent、文件、终端、Web 壳层和插件协议中已经核实的差异。所有改动先对照原版调用链、协议字段和现有回归，再落入原生主线。

## 新增与改进

- **聊天渲染**　代码块按语言高亮，支持 13 种语言与别名、分块 LRU 缓存和流式 250ms 冷却；时间线改为全屏悬浮顶栏、12dp 输入框叠层、顶部渐隐和底部 veil/羽化；错误、余额、SafeMode 与 RootMaintenance 横幅移到输入区上方。
- **聊天操作**　排队提示改为时间线内联用户气泡并保留批量管理；审批与提问附着到对应工具行，孤立请求排在时间线尾部；增加本地 busy 互斥和原版 Medium 风险确认、「不再提示」持久化。
- **Agent 与蜂巢**　新建/交接 Agent 会话携带工作目录；子代理与团队成员进入可续聊全屏页并保留访问级复核；Agent 回复支持分享和朗读；蜂巢编年史、讨论和工作状态线补齐；抽屉增加 DSH/Agent 引擎胶囊、状态点和管理齿轮，可原地切换当前聊天引擎。
- **文件与终端**　文件目录订阅真实变更并防抖刷新，支持下拉刷新、类型图标、缩略图、修改时间、长按直接打开/分享；终端增加可信登录链接打开/复制条，并使用主题等宽字体重建 PTY 度量。
- **设置与主题**　设置首页和搜索接入共享 scaffold；统一设置行字阶、分区间距、开关样式和无障碍语义；开关支持即时乐观更新和快速连续点击合并；外观页内联启动画面与壁纸设置，字体选择改为带真实样本的底部列表。
- **引擎页**　增加状态环、DSH/Node.js 版本、运行地址、能力摘要、安装进度和三等宽操作胶囊；移除引擎参数页重复的 Providers/MCP/Plugins 入口。
- **壁纸与启动画面**　静态受保护壁纸按 Flutter 算法生成空间遮罩；默认启动画面使用品牌标记并支持预览；壁纸预览补齐示例聊天，滑块按 5% 步进。
- **表单分组**　模型渠道、MCP、Provider 模型和朗读服务按 Basic / Endpoints / Auth / Models / Advanced 等语义分组，保留既有字段标签和测试 tag。
- **Web 与壳层**　WebHome 全屏绘制并处理安全区、镜像左右和 IME；设置搜索支持引擎焦点定位；子代理全屏路由、插件入口、引导页固定顶栏与切步动画完成接线。
- **插件协议**　设置与 features 面板使用单一滚动所有者；子资源 401 不再卸载整页；目录部分失败保留可用摘要；ACK 按普通→文件→媒体顺序并继承 deferred 手势窗口；补 stale/changed/end/失联重读、代际隔离、`effectPanel` 扩展调用、options/document 身份和冷启动 slots probe。
- **补丁与 UI 逻辑进一步对齐**　复核既有 Pocket Flutter 补丁后补齐 AGY 登录状态对账（`956401960`/`42bda51b6`）与直装 CLI 宿主能力对齐（`b0ef1d2c1`）；抽屉 `AgentEngineBar` 补齐引擎图标与渠道 chip；窄屏内嵌 Agent 列表和聊天顶栏增加抽屉菜单按钮；SafeMode/RootMaintenance 横幅改为经 `ChatScreenCallbacks.composerBanners` 无条件渲染（不受自定义 `headerActions` 影响），并补齐试用期提示横幅、停止中文案、点击查看引擎详情和「帮我修复」草稿按钮；Agent API Key 列表/表单与插件详情页完成分组卡片对齐。
- **主题与会话渲染对齐**　实现 G2 连续曲率超椭圆圆角 `SquircleShape` 并接入默认圆角与底部面板；新增 `dshGlassSurface`（顶缘高光、细描边与 API 31+ 局部实时背景模糊）及壁纸下 `outlined` 顶栏半透底托，接入 `ChatTopBar` 与 `ChatComposer`；抽取共享 `ChatChromeFrame`，以 `BlendMode.DstIn` 反向透明渐隐替代顶/底纯色遮罩带（消除壁纸与主题包背景断带），并将 `AgentScreen` 聊天页统一迁移至 `ChatChromeFrame` 与 `.chatBackdrop()`。

## 修复

- 修复 WebHome compact 属性脚本错误引用 `this` 导致布局标记不更新。
- 修复思考翻译 404 被当作可用性失败、反复显示重试的问题；500 仍保留失败提示。
- 修复设置开关异步写盘期间点击被吞、快速连续点击丢失，以及首写失败后同目标点击不重试的状态机边界。
- 修复模型渠道、MCP、Provider 和朗读表单缺少共享分组组件导致的编译阻断。
- 修复文件目录不自动刷新、文件无法直接交给其他 App、终端登录链接需手动复制等入口缺失。
- 修复 `2.3.29` 原生模块在 CI 暴露的编译与测试问题：补齐 `WallpaperBackdrop`、`WebHome`、`AppearanceChoices`、`EngineStatus`、`OnboardingPages`、`SettingsSearch`、`SessionHeaderActions` 和 `NativeConversations` 缺失导入/作用域与参数传递；补齐 TypeScript `interface` 语法高亮关键字；为子代理行增加 `key` 与销毁保护，避免切换模式后过期点击触发新节点；修复 `ChatHomeShell` 测试中筛选态未直接更新 `home.filter` 等回归用例，并在 `tooling/check_native_results.py` 注册本版新增的 6 个测试类（以及本轮新增的 `AgentLoginTest`）。
- 移植上游 `#4556`（`8d197d8a9`）Android 本机引擎运行时稳定性修复：服务重建时若引擎仍在运行则保留后台回合保护状态；非零退出的晚发 V8 堆内存不足（OOM）保留错误摘要；仅真实解包安装才会接管引擎前台服务并清除恢复状态，避免重复/受阻安装打断运行中引擎；重启退避期间若前台服务已消失，自动改走 `START` 重新拉起（保留 Pocket 的 `prepareServiceStart`、`startRequestedProcess`、`awaitingServiceStart`、`pendingPersonalRoot` 与 `RuntimeNetwork` 约束）。
- 修复 AGY 登录视图沿用过期 `signInMissing` 与 API Key 遮蔽/冒充账号登录状态的问题，登录后后台复核 CLI 状态而不回退已登录提示；修复直装 CLI 更新判断与 `alwaysListedAgents` 在 `main` 分组保底显示。
- 修复 `ui.json` 自定义 `headerActions` 非空时 SafeMode/RootMaintenance 横幅不显示的问题。

## 破坏性变化与已知限制

- 没有新增需要手动迁移的数据格式；Agent 引擎选择沿用原版 SharedPreferences 键，覆盖安装后保留。
- AgentEngineBar 的胶囊、状态点、管理齿轮、原地切换、引擎图标和渠道 chip 已完成；`signInMissing` 直达登录页仍待后续对齐。
- 工作区管理仍使用底部面板，尚未改为 Flutter 的全页路由。
- `UnknownResults` 因当前原生协议没有对应模型而跳过；子代理顶栏模型胶囊已核实窄屏与 Flutter 一致，未重复添加。
- 本机（Windows PC）已完成离线验证：最新一轮主题与会话渲染对齐覆盖 4 个受影响模块 JVM 单测 753/753 通过（`core-design` 20、`feature-chat` 272、`feature-agent` 117、`feature-shell` 344），`tooling/test_check_native_results.py` 通过；Android 11 模拟器（`DshParity26`）通过 `DshThemeAndComponentsTest`（13/13）、`ChatScreenTest`+`ChatComposerTest`+`ChatHomeShellTest`+`ChatMarkdownTest`（99/99）、`AgentScreenTest`+`AgentActivityScreenTest`（43/43）、`AppearanceSettingsTest`+`ThemeStudioSheetTest`（8/8）。此前补丁/UI 对齐轮（1,125/1,125 单测、136/136 模拟器用例）、2.3.29 全量原生 15 个模块（1,929/1,929）、`:smoke:testDebugUnitTest`、`NativeChatDeviceTest`（43/43）与 `app/android` 运行时单测（`InstallAlertTest` 4/4、`Issue75HeapOomTest` 7/7、`LaunchStartTest` 4/4、`RuntimeServiceRecoveryTest` 16/16、`SafePolicyTest` 7/9）亦已记录。**API 31+ 实时局部毛玻璃观感、完整 Linux CI、签名 Release APK 与真机行为（含小米 15 高刷上滑手势）仍待 CI 与真机验证。**

## 升级注意

- 请先等待运行中的任务完成，保存重要草稿和附件，再使用同签名的 arm64 APK 覆盖安装。**不要卸载旧版或清除应用数据。**
- 本机离线连接配置继续随内置引擎生效，不修改外部 SSH 主机配置。
