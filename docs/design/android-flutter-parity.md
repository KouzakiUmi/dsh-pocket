# Android 界面与交互对账

**基线结论**　原生开发线有可调用的主流程，仍有整页入口缺失、操作被合并、状态分支未接和设备验证空白。这里没有一项据此判为验收通过。表中差异固定在下列两个提交，后续进展按主线提交逐项复核，避免把后续修复倒算进基线。

- 需求来自稳定版 `147aa2cb0`（2.3.25）。与 `8245d3046`（2.3.23）按目录比对，`app/lib/ui` 相同，`app/lib/state` 仅 `app_info.dart` 版本有变化。测试以 2.3.25 为准，包括 `notify/background_net` 和 `runtime/runtime_bridge_parsing` 的修复。`origin/reference/flutter` 的 `8874bc984` 和 `origin/reference/flutter-2.2.1` 的 `c9b392ca7` 用来追溯，不覆盖稳定版修复。
- 接收端固定为 `f5ff6210f`（恢复原生开发，2.3.26 未发布）。实现沿用 [原生交接中的来源提交及退场记录](android-native-handoff-2026-12-26.md) 和 [历史迁移清单](native-migration-inventory.md) 中的滚动、阅读器、输入、存储与协议约束。旧清单记录了 Flutter 挂载 Android 视图的阶段，不能直接标记当前 APK 的完成度。尤其要同时看稳定版 `native/src/main/**/nativeui`、旧视图事件回传和接收它们的 Dart 控制器。现有 Kotlin 组件能承接的交互优先复用，已拆除的平台通道和 Flutter 回退路径不重新接入。
- 按 README 和历史清单 2.3.19 的范围，排除酒馆、创意工坊、伙伴小屋、宠物、桌宠及鲸屿娱乐，保留原数据和备份。`be244856b` 恢复了蜂巢。Agent 房间、DS Bot、Cordis、社区和论坛也在范围内。`chat/widgets/whale_tail.dart` 等普通渲染组件按使用处核对。其他平台独有入口单列，Android 原有的系统工具继续验收。
- **责任**　全部未结项由 Android 主线集成负责人跟进至验收。表内 Kotlin 类所在模块负责实现与回归，涉及多模块时由入口模块牵头。跨模块移交须记录接手人、源提交、主线落点及 CI 结果。`缺` 表示所列入口链没找到对应动作，`替` 表示改到另一入口或操作方式，`核` 表示能追到部分实现但等价性待查，`限` 表示已有明确平台或版本边界。末列均为待做或待证动作。

## 2.3.26 发布前复核

- [52062379367](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52062379367) 在 `deed08853` 完成当时七项验证。启动器在首次打开、强制关闭后重开以及预置旧 Flutter 引导与语言偏好时到达预期页面。聊天、抽屉和工作区截图使用模拟会话。
- [52064676185](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52064676185) 的 `9fb5ce8db` 包含本次所有 Android 应用与测试代码。四个 Android 11 模拟器分组共完成 514 项，分别为聊天 219、设置 172、平台 81、综合 42。独立原生 APK、宿主和冷启动检查通过。Windows 上的 23 项升级测试失败保留记录，Linux 的宿主测试任务包含相同的 EngineUpgradeTest、RuntimeUpgradeIntegrationTest、RuntimeUpgradeCompatibilityTest 并已通过。该轮 Dart 依赖下载遇到 HTTP 403，整个运行未通过。
- [52065812603](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52065812603) 在 `22a6fab9d` 复跑通过。唯一差异是 verify 作业在临时工作区让三个 Dart 测试根目录加载 Ubuntu SQLite。应用源码、锁文件和打包作业不变。四组 Android 11 设备测试、宿主、原生单测、Dart 协议和 Flutter 回归均通过。
- 本轮协作提交及跟进修复已合入 main 并核对，临时工作树已清理。原参照、本轮前已有工作树与未提交修改保留。以下记录按时间排列，早期基线不代表发布候选状态。
- 本次未给用户手机安装新包。带个人环境的 arm64 原地升级、真实账号与远程主机、麦克风、锁屏后台行为和厂商系统差异仍需真机检验。截图核对只覆盖所列条件，未做逐像素全场景认证。

## 2.3.26 续迁记录

本地 `main` 以 `1694e7153` 为本轮起点。接手时刷新了 origin 与 upstream，核对全部分支和工作树及 `git log --all` 的相关入口、符号和测试。远端正式主线为 `147aa2cb0`。独立历史的 upstream/main `9a2c6fe1f` 仅供核对。旧 Flutter 参考分支不变，既有 hive-disable 的改动已由 `450d38901` 等主线提交承接，保留原工作树和另两个带日志的旧工作树。以下各行的验收和剩余问题均由主线集成负责人跟进。手机只做轻量检查，重型验证交给 CI。

| 原版入口 | 源提交与本地主线 | 接入与回归 |
| --- | --- | --- |
| 首启、长按输入、通话和实时字幕 | `00a608e20` 至 `f79ac9863` → `e09c30acf`，主壳 `f35e38e4a`、`3c59d4d19` | 共享原会话和审批。NativeOnboardingTest、SetupPagesTest、VoiceCallPageTest、VoiceCallServiceStateTest、SpeechCaptionReaderTest。真实麦克风、锁屏通话、模型下载、升级待验。 |
| 指令、提及、回答版本、队列 | `147aa2cb0` 的 NativeComposerPalette 和 NativeCardStyle → `d54ce1b93`、`167774a26`。原 Flutter 通道已移除，保留列表和样式实现，重新绑定 Compose 编辑器。回合操作 `5e831afbb`、`9d78841cc`、`2329bf7f8`、`3390748ea`、`c0a239e4e` → `80a0f051e`、`96ad9cc39`、`551ee44a8` | ComposerReferencesTest、ChatComposerTest、ChatReplyActionsTest、ReplyVersionsTest、ChatQueueTest。重点核对全屏首个回车、重复请求、跨版本附件和超时后恢复。 |
| 工作区导入、目录、备份、设备 | `9baa0b57e`、`f4e1943a8`、`ac6cd15dc`、`e55f95854` → `80a0f051e`、`96ad9cc39`。`991a206c2`、`74f30ec4e`、`8575d137f` → `b8de5119a`、`8a2f7f8cd`、`3debb1239` | WorkspaceImportTest、WorkspaceImportPaneTest、WorkspaceFolderPickerTest、NativeChatDeviceTest、WorkspaceBackupTest、WorkspaceBackupPageTest、DevicesPageTest。需验证切换账户、旧备份、撤销、无回执恢复及系统选择器返回。 |
| 远程后台 | `147aa2cb0` 的 remote_background.dart、RuntimePlugin 和保留的 RemoteBackgroundService → `c014435b5` | 重用现有主读取链路的状态事件和目录快照。NativeShellBackgroundTest、NativeChatSessionTest、RemoteWakeLockPolicyTest。真机后台权限撤销、系统省电策略和切换主机待验。 |
| 文件、交付物、上下文 | `745130ea7`、`fbc4bec0e` → `273227970`、`0a85e7624`、`167774a26`。`27a3ef5bd` → `f1a987754` | SessionOutputTextTest、SessionArtifactsTest、SessionDetailScreenTest、NativeChatProgressTest。检查同工具多文件、授权后下载扫描、图片快照、容量和原版空价格表。 |
| 子代理、团队和 DS Bot | `cb89c0a36` 至 `7e156a6ec` → `daf2638c3`、`0a238a478`。`a4fdd55a2`、`77b764c72` → `810748a70`、`e3b268b77` | 子会话补页和草稿、团队刷新、Bot 详情、记忆、文件和审批。BotDetailsPageTest、BotCardsTest、AgentTimelineTest、ChildPromptTest。房间切换、流式呈现和真实附件待验。 |
| 插件、Cordis、社区、论坛 | `8d4be82b7` 至 `b9ac2beb9` → `fa3ce5e57`、`83a5f34c3`、`0a238a478`。`b12f4a751` → `c21ea0f58`。`ae8794b33`、`835b679ff`、`8e37c01ab` → `80a0f051e`。`d0fcb7acd`、`34825db4d`、`1203485e1` → `b4d637bfb`、`b79e01738`、`92a821bbb` | PluginBridgeTest、PluginExtensionsTest、PluginControlsComposeTest、MarketEngagementTest、ForumSettingsTest。核对启用、撤销、流重连、音频、语音和悬浮层。 |
| 运行信息与轨迹 | `55dc5c182` → `7f689b8cd`，`bb376edfa` → `08d9dfa8d`，`4ee93775b` → `eb651bbdf`，`5b78c1dcd` → `ba869a1d2`、`5d1cbe1ce` | NativeChatProgressTest、SessionDetailTest、SessionProgressDockLogicTest。接入工具重试、主机时间、用量与回合尾注跳转。待核对复杂轮次及压缩期间的估算。 |
| 回放、分享 | `1474dc0c7`、`3f5108876` → `d66557f1b`、`988aa1252`。`b1e61c374`、`a59e9343f` → `cf3dd4a35`、`dc8e4cf9e` | ShareHostedTest、ShareCodecTest、ShareSelectionTest、ShareStoredSessionTest、ShareScreenTest。托管撤销、只读快照、附件、导出及续聊。待验证升级后的分享文件关联、换主机与跨页选择。 |
| 主机界面配置、插件席位 | `56fcc9078`、`9d2a4cab7`、`496dd7988`、`f69c34ce3` → `b3b8ff117`、`5ebc66083`、`368f6328d`、`f583f553b`，宿主接线 `8945f1c2a` | HostUiConfigTest 采用原版 27 组 JSON 样例，另有 HostUiSourceTest、ConversationPluginsLogicTest、PluginIslandTest。需要验证恢复顺序、快捷键、远端文件更新与插件浮层。 |
| 会话抽屉和批量操作 | `db0afea53`、`a41a2a283` → `9363aed03`、`3546e2c21` | ChatHomeShellTest、ChatHomeShellModelTest、WorkspaceActionsTest、HttpWsCarrierTest。文件夹、筛选、归档与撤销、删除限制、分享。仍需验证权限撤销和未读恢复。 |
| 续迁接线 | `e717f574e`、`b23546d8e` → `917e2b13a`，`b72a8d710`、`c8cd86b4f` → `98b60373f`、`70465f11b`，`08921d6cf`、`d155a59c1` → `c34b02155`、`69a3b8504` | 抽屉待处理及已读，主机配置缓存恢复后按授权展示浮层，回答分享、图片输出与回放节拍。NativeChatSessionTest、ConversationPluginsTest、ShareScreenTest、ReplayTimelineTest。`4794e6244` → `b4271f05d` 修正两份与 2.3.25 parser_test.dart 不符的旧宠物期望，保留全部 27 组样例。 |
| 远程页和工作区 | `031a720da`，`54bab89f1` → `76c66120f` | 远程服务发现和登录入口、工作区长按。RelaySettingsTest、WorkspaceManagerTest。仍需带真实账户验证重定向和切换。 |
| 自动化任务与扩展 | `147aa2cb0` 的 header_schedule.dart 及原生 ScheduleSettingsLogic，插件 `4a6195361` → `91f2b81bc` | HeaderScheduleTest、NativeChatDeviceTest、PluginExtensionsTest。时钟跟随主订阅刷新，选择任务立即运行或管理。插件页面由登录持有。 |
| 执行主机 | `24eb06401` → `c7d786bd3`，`f6acca7ee` → `f4c9e1e5b`、`cf28bd46f` → `1e0756bf1` | ExecHostOptionTest、HttpWsCarrierTest、ChatConnectionTest、SshBookTest。仅限已登录的本机引擎及授权 SSH 档案。`9390cc8b2` → `f51220d3e`，`2e3d2fc7b` → `8ee8c2f91`。ExecHostBridgeTest 覆盖桥接。实际主机切换与断开待验。 |
| 配置分享、PR 信息 | `7423fd275` → `4e354b41a`，`5415c5bde` → `0cebb4f13` | ShareProfileTest、PullRequestTest。PR 查询、授权与面板 `abf05fc0e` → `aca52d5b1`、`d098dbbab` 至 `5ef283730` → `cdba425b0`、`fddba4c3c` → `e4953185f`、`f60603187` → `f4119d15a`。PullRequestPanelTest。`4fbdfe77a` → `b4e819691` 接入配置 Gist。ShareGistTest 仅使用隔离测试服务，未对外创建。 |
| 附件草稿 | `147aa2cb0` 原版 draft_store.dart 和切换会话逻辑 → `b81eec5d8` | ChatImageInputTest。仅保留已完成读取的附件，登录变更、删除、在途选择与过期回调隔离。 |
| 归档、搜索和执行主机 | `8f5092653` → `34709efdd`、`57f43dfad` → `89cbb3922`、`02d499b41` → `0d0da42f5` | ChatHomeShellTest、SessionLibraryTest、SessionLibraryLogicTest、ExecHostBridgeTest。 |
| 网页首页 | `afce41808` → `50a8f6062` | WebHomeTest、WebHomeTransferTest、WebHomePageTest。对照原版 web_phone_layout、手动草稿确认和返回路径。中继及受控主机实测待验。 |
| 主标题、快捷面板、权限 | `1605df643` → `eb925524d`、`aefe61250` → `9cf558ae9`、`386281296` → `8a8bc016a` | 恢复新建、运行任务和归档操作。SessionLibraryTest、PermissionSettingsTest、NativeChatProgressTest、NativeChatDeviceTest。 |
| 主输入框作答与图片 | `147aa2cb0` 的 chat_screen.dart、composer.dart、empty_actions.dart、backdrop.dart → `7e55b9c51` 与 `8e86b8e9a` 主输入框接线 | ChatScreenStateTest、ChatScreenTest、NativeChatDeviceTest。保留审批优先、选项授权、附件和命令分支。 |
| 中继网页 | `61fbd90e3` → `5b982b922`、`2d3d796e4` → `1055e8617` | RelayWebTest、RelayWebPageTest。协议能力、单次登录、页面关闭与重开、主帧导航。真实中继代理待验。 |
| 聊天概览、详情和未读 | `e0c897b15` → `4deb20fd7`、`4c53e9b67` → `571d046d4`、`25d6605ac` 至 `ce42fa1dc` → `9fe7c7aa9`、`35b9291ff` → `957add64c`、`3bb442f24` → `6cc878c85`，并排跳转 `ad926d776` | ChatHostModelTest、ChatViewStateTest、AgentTimelineTest、NativeChatSessionTest、WorkspaceFeedTest、SessionDetailScreenTest。原版远程已读只在授权且可见时同步。 |
| 群聊和主题库 | `5f938c2ed` → `1780399c7`、`58ad5cd93` → `789b24ee6` | BotDetailsTest、BotDetailsPageTest、LocalThemeLibraryTest。群审批绑定房间和原请求。主题库替换及回滚，编辑入口另验。 |
| 原版触感、声音和横屏 | `147aa2cb0` 的 FeelPlugin.kt、feel_patterns.dart、feel.dart、reply_feel.dart、chat_chrome.dart | Flutter 引擎与 MethodChannel 已移除，保留原马达调度及 SoundPool，读取 APK 中 14 个原 WAV。ChatReplyFeedbackTest、ManagedEngineTest、ChatScreenStateTest。待真机核对马达分级、静音、勿扰、通话与转屏。 |
| 主题编辑和外部 Agent | `fffd0ca66` → `ed736c5cd`，`4c6c99a56`、`09236be25` → `20795ec41`，`41d8c095e` → `8a9fc0196`，`f40ebc752` → `787df0e6a` | ThemeStudioDraftTest、ThemeStudioSheetTest、AgentTimelineTest。主题素材和 JSON、禁用插件状态、切换会话与登录的草稿隔离。 |
| 任务、背景反馈和新会话 | `10fbc4358` → `ac4534267`，`da0a4ca09` → `b48b3e653`，`9eaa1d1d1`、`db5a4f05a` | JobsPageTest、SessionTimelineTest、ChatHostModelTest、NativeChatDeviceTest。恢复任务讨论、计划收展和远程工作区默认目录。 |
| 折叠、文件改动与回执 | `0eaf88b84` → `3b449c736` 和 `916f31890`，`1c556837d` → `6d5767689` | ChatTimelineModelTest、ChatTimelineTest、NativeSettingsSearchIndexTest。按回合合并文件改动并保留消息定位、审批与提问回执。 |
| 终端、Agent 附件与操作 | `a83f7fdd8` → `37e0cafa5`，`2afa30d7b` → `11aeaf034`，`02b1fbcd8` → `206756d56`，`0bbc5984a` → `8675e9893`，`7c7dbe9be` → `4d475c983` | AgentOperationsTest、AgentScreenTest、AgentCommandsTest、AgentControllerTest、TerminalControllerTest。计划、登录、预算、清单与终端身份。 |
| 主题背景与资源校验 | `fa2a8b7c5` → `71195696e`、`925b89c37`，`8a073dd6f` → `210a19725` | ThemeStudioSheetTest、LocalThemeLibraryTest。用户壁纸优先，核对图案、动图与损坏图片。 |
| 媒体生成、查看与分享 | `01c13a7a9`、`c90dd903c`、`4b2bbed26`，`566692710` → `2c8a6ae4e` 与 `6e54c13d8` | MediaGenerationTest、WorkspaceReaderTest、WorkspaceBrowserTest、ChatTimelineModelTest。按会话和文件版本取图，模型不唯一时先让用户选择，图片回填附件、播放视频和批量分享待真机验收。 |
| 本机账号与未发草稿升级 | `e685b9de5` → `979339081`，`1b013ca11` → `6ab1d82ca`，`6e54c13d8` | ProviderApiTest、ManagedEngineTest、ChatViewStateTest、PermissionSettingsLogicTest、PullRequestTest。仅对当前受管本机的空缺、可写且绑定匹配的模型恢复凭据，避免覆盖已有配置。Git 工具使用独立 v2 账号，沿用本机桥接。2.3.25 的 tooling/build-pocket.sh 未打开 DSH_STAR_PROMPT，保留旧 Star 记录。 |
| 交互式回复 | `3d87f265b` → `f8cd1464d`、`5c96fa1f4` → `4c0aac7c9` | VisualReplyTest、ChatMarkdownTest。清单、填写选项、暂停与重置，后台系统提醒另验。 |

52041920461（`e85166f6b`）的 verify、Android 单测、聊天、平台、无签名 APK 通过。设置组任务优先级按钮未打开 P0，冒烟组重开草稿未收到旧连接的正常关闭帧。`389d5b2c1` 按原版换行显示任务操作及分段选择，模拟服务记录 SessionTransport.dispose(false) 强制断开及空闲关闭两种路径，检查新旧连接不同、同会话共用连接，待复测。

52039658090（`f59e5480f`）通过设置、平台、Android 单测和无签名 APK。全屏输入一次换行超时，自动恢复会话和重开草稿各有一条断言失败。`db5a4f05a` 区分已提交文字和输入法组词，先等主会话恢复，再打开操作面板，并在重新选择会话前检查原订阅退出。待新一轮模拟器复测。

前两次模拟器验证发现 Compose 内联返回导致 D8 报错和全屏换行失败。前者由 `c2108d7b1` 修正。运行 52027973384 的 verify、android-tests 与 smoke 通过，完整 Compose 矩阵仍有一条全屏输入断言失败。52031461089 的无签名 APK 检查及设置、平台组通过，聊天组和冒烟组发现硬件键盘、文件换行偏好、重复拉取目录与工作区弹层状态问题，已安排复测。52033900005 的聊天组仅全屏第一次回车失败，冒烟、平台、设置、无签名 APK 通过。`ff456e37d` 补充等待编辑器实际窗口与输入法关联，保留按键、光标、两次换行与退出后发送断言。起始页同时恢复问候、28 条提示、主题与建议偏好。`3aac5df2c` → `041652d93` 将文件夹选择接入新对话，`1a097f539` → `e2d8cd4ea` 接插件详情页。52036654744（`031a720da`）的 verify、android-tests、冒烟、设置、平台、无签名 APK 已通过。聊天测试有三条失败，涉及输入法前的按键分发及模型栏收起时机。改为在焦点所属 AndroidComposeView 上走真实的 pre-IME 和转发路径，验证按下事件已被消费，保留换行、发送及光标断言。新增会话截图前通过 follow 流发送完整一轮消息。后续构建在 `ci/pocket-flutter25` 进行，分支结果只代表对应提交。正式发布必须单独核对版本、签名、升级和功能差异。

### 续迁验收补记

| 范围 | 来源及本地 main | 核查与回归 |
|---|---|---|
| 思考翻译和终端 | `f44fd8955`、`45846f270` → `0282cd2e8` | ReasoningTranslationTest、TerminalControllerTest、TerminalInteractionTest。按已完成片段缓存译文，终端恢复缩放。 |
| Agent、Bot 与子代理 | `befa15eba` → `ce7ee95b7`、`fc7546176` 和 `638e2a2e0` → `c90562185`、`b24776574` → `c63167c90`、`5722e8ed5` → `19c5a706e`、`8202a7262` → `59621062c` | AgentControllerTest、BotCardsTest、ChildPromptScreenTest。MCP、CLI、不同登录方式、草稿恢复与断线后授权隔离。 |
| 图片、表格和代码 | `227d00588` → `c10a100ab`、`bdbaf4f7a` → `bcc52fed7`、`c0b7b42fc` → `6dbea5fa7`、`892feda1c` → `406ffc1e8` | ChatMarkdownTest、PluginControlsComposeTest、PluginBridgeTest。预览、导出、复制、差异和 Mermaid 图。 |
| 引导、语音和主机 | `d083fbfeb`、`a698e0770`、`ad50fd737` → `b1a1dfc75`、`453a216a8` → `66f04f474` | ShellShortcutPolicyTest、NativeChatDeviceTest、VoiceEngineModelTest、SetupPagesTest、NativeOnboardingTest。实际计时提醒、语音下载与本机授权仍需设备复核。 |
| 升级和首次设置 | `233e2976d` → `59da6942c`，`5a91caf0a` → `89adbb7df`，`fbb972e24` → `84c7ed463` | SetupPagesTest、NativeOnboardingTest、ManagedEngineTest、ChatViewPrefsTest、SshBookTest、RelaySettingsTest、RelayAccountTest。授权实际生效、保留上次远程、删除和注销按身份清理。 |
| 聊天图文 | `a33accbd3` → `71a759265`、`3c542dca9` → `49c2a4d71`，`b72ee0b9f` | ChatTimelineTest、VisualReplyTest、ShareSelectionTest、MediaGenerationTest、GenerateHeaderTest。整条操作使用可见摘要，图片布局和长按，直接读取 Flutter 的 header_grammar_v1.json。 |
| 主聊天与外部 Agent | `168d48782`、`8aa2cd5ee` → `181a35953`、`0bb0076e7`，`0de8cd30f` → `9348ba9dd`，`7fa100e44` | BotFeedTest、BotAlertsTest、AgentControllerTest、ShellNotificationPublisherTest。独立补拉与群聊实时刷新、迟到点击、通知仅回到当前登录。2.3.25 的 dsbot_api.dart 只支持 text 发送，房间长帖按原 file-text 受限预览。 |
| 失败恢复与阅读 | `07654e3ba`、`5056e84b5` → `9b238ef26` | ChatReplyActionsTest、SessionCommandsTest、ChatRequestCardTest、ChatTimelineTest、NativeChatReaderTest、NativeChatSearchTest、NativeChatScrollStateTest。区分主机 continuation 和兼容重试，复用 Flutter 时期的原生阅读器。 |
| 应用更新 | `0b1a8542a` → `ba420975e`、`957a4b26f`，`4b0d3483e`、`e30570d16` → `1962bb7b7`，`3ad72eab6` → `9be9cab92`，`0b8e73df1`、`8ce87fa89` → `089e81853` | 恢复首页检查和关于页、权限返回续接、后台下载和导出。PocketReleaseTest、PocketUpdateSheetTest、PocketGithubBridgeTest。面板初始显示 APK 大小，下载匹配后再显示增量大小。 |
| 交互命令与压缩 | `f86ce9864`、`0fb6834f2` → `79910b217`，`e0a2736b4` → `eb927529a` | SessionCommandsTest、ComposerReferencesTest、RelayCarrierTest、ChatTimelineTest。中继协商后追踪压缩，按身份保存回执，显式取消。 |
| 外观与图片 | `a5e6ad0bc`，`9b0cfa679` → `2264db4fb` | HostUiConfigTest、ThemeStudioSheetTest。三种预览，按主机恢复配置及翻译。主机相对图片、工作区绝对路径沿用登录和大小限制。 |
| 协作消息 | `ea34540f4` → `3f7a21664`，`8c6954532` → `f4aa04d75` | AgentTimelineTest、ChatTimelineModelTest、ChatTimelineTest、NativeChatReaderTest。按房间、轮次和收发人还原协作消息、发送、等待及阅读锚点。 |
| 主机身份和发送 | `8dd7c51ac` → `b3ece771d`，`3430a8465` → `390ba89da`，`f2bd7fd69`，`16e41554e` → `932559077` | NativeChatSessionTest、ChatQueueTest、ChatScreenTest、WorkspaceFileUploadTest、RelayCarrierTest。鉴权过期停原连接、回调按编辑器失效，运行中默认补充，长按中断后确认空闲才发送。明确拒绝图片时才转文件，未知响应不重投。 |
| 旧安装启动和登录 | `26980cb8c` → `825b85aac`，`d63eb826c` → `b38a2a4a4`，`7dc41c9ef` | NativeOnboardingTest、SetupPagesTest、ManagedEngineTest、AccountSettingsTest。安全模式升级不启动进程，维护锁由用户明确处理，当前本机账号登录成功后记住引导状态。 |
| 消息选词和交互卡片 | `69efb1f65`，`d5e9c653f` → `03677b06e`，`a1541d856`，`601e8cb49` → `84b500274` | ChatTimelineModelTest、ChatTimelineTest、VisualReplyTest、ChatMarkdownParserTest、ChatMarkdownTest、PluginControlsTest。原地选词、图形公式及表单，复用原 dsh_ui_app_document.dart 的样式和网页脚本，运行错误按确认填回草稿。 |
| 手机操控 | `23c0dc649` → `b36a34be8` | PhoneSettingsTest、PhoneStatusTest。从系统设置返回读取实际结果，受限时按机型说明引导。Harmony 单独的系统操作设置不在 Android 入口范围。 |
| 诊断和模型设置 | `edaa00e82` → `9de3b11da`，`cde2340ed` → `67493c003`，`1199b7135` → `3d79320fa` | EngineReportTest、SetupPagesTest、ChatModelSheetTest、ProviderApiTest、VisualReplyTest。启动方式及 Guardian 手动导出，空模型目录的提供方与密钥入口，图表触摸和导出。 |
| 附件回归 | `5b528fb60`、`c5d441eb2` | 补齐本地化导入，ChatQueueTest 在协程恢复堆栈时检查异常类型及原始 cause，并继续断言不降级、不重发。 |
| 帮助和新对话 | `fc8b17741`、`96a86c8a1`、`9086b1567` | NativeSettingsSearchIndexTest、SetupPagesTest，按主机能力填入技能或分章指南，回到草稿后保持编辑，不自动发送。 |
| 手机轨迹与路线复核 | `08a2214b9` → `1be147077`，`96a86c8a1`、`c1324ad14` | ChatQueueTest、SetupPagesTest、PhoneSkillReplay、PhoneSkillBundleReaderTest。重新核对来源、已安装 App 和授权范围，换应用重新确认，结果不明不重发。无匹配回执的操作保留未知状态。 |
| Agent 渠道和重启 | `a96e3826e` → `4937cc475`，`cfdd55c4e` → `88dfa3529`，`a5ba11f8d` → `6a42feb4a` | AgentControllerTest，按进程与会话复查关闭事件及恢复目标的 sessionId、cwd。 |
| 图表、问答和模型卡片 | `9755bd950`、`e32a4afb0` → `86e0e1bc5`，`49290eb4d` → `2d908e62b`，`4aae90221` → `de220393e`，`4a974ac78` → `0d5212474`，`181867235` → `a3f29928f` | VisualReplyTest、ChatMarkdownTest。雷达图维度、空段、历史答卷、模型格式兼容、触摸抬起读数与双击复位。 |
| 本机维护和安全模式 | `f17c9e964` → `606fe9b13`，`c059010fa` → `534762a1d`，`2ccdc7361` → `e2607905c` | EngineReportTest、ManagedEngineTest、ProfilePatchMigrationTest、SetupPagesTest。Root 复查、重启、共享目录、索引救援、保留选项、恢复预检和日志。未对真实数据做重置。 |
| MCP 运行和导入 | `acda41f84` → `c867438a6`，`a4225dc26` → `cad97482f`，`a806919ad` → `ab0ef2ec0` | McpSettingsLogicTest、McpSettingsTest。订阅状态，显式探测和重启，预览后导入，登录变化或摘要失效不重放。 |
| 设置导航与搜索 | `af85a3573`、`bb3caa92b`、`945e6d31f` | NativeSettingsSearchIndexTest、EngineSettingsTest。多语言别名、一次性打开当前主机、界面页通用字段和隐私页分享配置。开启日志上报仍需确认。 |
| 低权限和本机工具 | `709996e42` → `59db15e96`，`957582338` → `7d0c333a2`，`f7cabaa9e` → `fe9d2de03`、`25593ace9` | EngineReportTest、SetupPagesTest、PhoneTraceReportTest、PhoneOperatorModelsTest、RuntimeLogsTest。安全模式修复草稿、同任务操作回执、启动日志。宿主 mkfifo 用例依赖 Linux。 |
| 插件、账号和 MCP | `66256524e` → `79006c5b9`，`dcc0297ba` → `abe8a9050`，`a6c06128f` → `061e02711`，`871211ea5` → `09a3c75d9`、`25593ace9`，`00e016c42` → `410521523`，`53d16a13b`、`bb706ba48` → `75b295b46` | HttpWsCarrierTest、McpSettingsLogicTest、McpSettingsTest、PluginSettingsLogicTest。按随包 bridge 的 /dsh-go/v1/plugin-config 接口读写，主机配置、高级页、官方连接器、授权与嵌套类型。只在直连主机开放该配置接口。 |
| 对话展示 | `d16195e51` → `476c74d70`，`b725eb73f` → `3dbcc2893`，`6d4833319` → `eb73f0471`，`c34ae6262` → `f5a8746cc`，`5f788a764` → `f6c1d7efa` | VisualReplyTest、ChatMarkdownTest、ChatScreenStateTest、ChatScreenTest、SetupPagesTest、ManagedEngineTest。模型组件、表格、动态工具栏与按偏好显示的动效。旧 Android 的模糊效果分段近似。 |
| 计划与文件 | `9605bfa04`、`0198e3589`、`18199e0e3` | ChatTimelineModelTest、ChatTimelineTest、SessionArtifactsTest。计划工具按回执区分已执行和下一步，保留原文。修改卡最多三项，交付卡默认四项，预览沿用会话隔离和历史快照。 |
| 外观与应用图标 | `3a169866d` → `064e482f6`，`3bfaac0ed` → `bbc362e4a` | SetupPagesTest、ManagedEngineTest、ShellShortcutsTest。恢复三套图标、四列桌面图标和图片快捷方式，实际固定以系统回执为准。 |
| Agent 审批与发送 | `945e6d31f`、`0f4abe1aa` → `a6106eb76` | AgentTimelineTest、AgentControllerTest、AgentScreenTest、EngineSettingsLogicTest。展示授权规则范围，中断等待旧轮次停止，同一登录和同一进程才继续。 |

[52054536302](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52054536302)（`af85a3573`）的 Android 宿主、平台和综合交互通过。Linux 上的符号链接和文件覆盖用例已通过。verify 发现字幕下载取消后删除没有等写入 Job 完全退出，见 `25593ace9`。函数图已通过。小应用报错、阅读器、渠道快捷弹层由集成负责人跟进复验。

[52052040531](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52052040531)（`1d544d9e7`）除聊天外验证通过。阅读器对话框与延时创建 WebView 的主线程调度见 `a89b4fe77`，函数图点按见 `a3f29928f`，由主线集成负责人跟进。Windows 宿主补测的两项符号链接用例在创建链接时因系统权限失败，交 Linux CI 复验。

[52046508199](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52046508199) 的四组设备回归和 verify 通过。新加的独立启动器检查因隐式 Intent 的默认分类失败，`9eb16221d` 改为从系统查询唯一实际桌面别名并显式启动。后续 [52049607560](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52049607560)（`3f7a21664`）已通过独立启动器、原生包、verify、platform、settings、smoke。聊天组的图片遮罩标记在未合并语义树，阅读器需要直接核验真实对话框，均由主线集成负责人修复和复验。启动用例在空白 Android 11 x64 上使用合成 Flutter 偏好，不代表已经在用户的 ARM64 环境覆盖安装。

`52044330305`（`f44fd8955`）的 verify、android-tests、platform、smoke 和未签名包通过。settings 的切换主机关闭预览见 `e2ef1d320`，chat 的子代理断线见 `59621062c`，由集成负责人跟进设备复验。`003b9bc2e` 增加独立模拟器的实际启动器测试，含全新安装、重开及合成 Flutter 偏好，不替代 ARM64 覆盖升级。手机只做轻量检查，重型验证交给 CI。

### 续迁的入口与状态核对

| 2.3.25 来源及操作 | 本地 main 的提交与验证 |
|---|---|
| Agent 管理、通道编辑，阅读、HTML、搜索、应用图标 | `048ed3a5a` 接回入口，通道编辑滚动 `aba1063ba` → `b0261dae0`、单通道选中与读回 `483e44794` → `0d2d4147d`。`4ebc51ec4` 修正裁剪精度，`06194c227` 将 LauncherIconsTest 和 PictureShortcutsTest 接入 Android 宿主检查。 |
| 空状态、回底和输入菜单 | `8628d1e79` → `632001bc3` 按图标偏好显示九处空状态。`7154fa1ca` → `819092a19`、`c09e77934` → `d39f202ce` 接回错峰入场、未读数、待确认项和 Esc。`c6a9260e3` → `1687b593a` 为可续写子会话接入发送菜单，保持被动订阅。 |
| 工具步骤、输出结尾 | `3a151c0a2` 依据 tool_glyph.dart 合并动作标题和图标，只剔除指定的搜索附注。ChatTimelineModelTest 使用多行实际输出并保留权限错误。 |
| 主机 MCP 授权 | `5f8a29284` 快进合入。McpHostForm 读回同名账号与服务端授权。只有原主机、当前尝试、可打开的地址才提供手动继续，未开启账号订阅也可用。McpSettingsLogicTest、McpSettingsTest 覆盖状态变更。 |
| 插件管理和本机导入 | `030439f5d` 快进后由 `5b2a2f66b` 接入已安装与市场、主机连接器入口、多语言检索和本机 .tgz 确认。源 `ff28f5637` → `338c4fbe9`，`e328607b1` → `cb1cd8024`，`19bb9a3dd` → `b1552320b`。压缩、展开、清单依次限制在 32 MiB、128 MiB、128 KiB，按引擎启动方式使用对应路径。LocalPluginArchiveTest、PluginSettingsLogicTest、PluginSettingsTest。|
| 直接保存与取消 | `13609810a` → `7f1c3b7bd`。文件和产物复用分区存储与旧系统下载接口，保存前核对文件版本和会话。WorkspaceReaderTest、SessionArtifactsLogicTest、SessionArtifactsTest、LegacyDownloadsTest。|
| 卸载确认后撤销 | `157af2f76` → `f29a8c15d`，`f6b68a7d4` 接入 PluginChange 并公开下载宿主依赖。4 秒内撤销、关闭页面、主机变化都不发送卸载。PluginRemovalTest、PluginRemovalComposeTest。|
| 外部 Agent 权限 | `3091c6f93` → `77311075d`，`e4f2ef01f` → `6745d378f`。按 callId 显示命令、目标路径和原因，对话级放行二次确认，拒绝推断未知权限，参数变化后旧确认失效。AgentControllerTest、AgentTimelineTest、AgentScreenTest。|
| 阅读器 | `b3dab5c92` 在 setContentView 后设置系统栏，修正 Android 11 首次加载时的空指针。ChatTimelineTest 同时覆盖引用、再次打开、出现审批和切换所有者。|
| 插件清单和操作卡 | `34b35f322`。引擎页、搜索及 plugin-inventory 链接进入同一只读清单。启用、构建、页面创建必须命中 session/projections 的持久消息 ID，响应不明不重发。PluginInventoryTest、EngineSettingsTest、ShellInboxTest、HostActionCardsTest、HostActionCardTest。|
| 宿主重启后选择恢复 | `3a03365af` → `f1f6047f9`。抽屉复用工作区现有连接，决策绑定当前报告。SessionAutoResumeTest、AutoResumeBannerTest。|
| 余额和用量 | `d67d4ae33`、`b74025c1c` → `c8decbc8f`。按个人版规则显示余额提醒与上下文用量，Root 构建不查询 OAuth 订阅额度。AccountSettingsLogicTest、AccountSettingsTest、SessionDetailScreenTest。|
| 自动诊断 | `15ec3a71d` → `8d819d77b`。沿用已授权的本机前台条件、报告会话、故障指纹和持久化检查点，二次校验禁工具预设。AutomaticDiagnosticsTest、DiagnosticSessionSenderTest、AutomaticDiagnosticRowsTest。|
| 诊断和语音记录 | `ed18f8b22`、`aee231537` → `7761dbb12`。恢复中退出或持久化失败时不恢复自动发送。只记录通话和朗读阶段，不记录音频或正文。AutomaticDiagnosticsTest、VoiceCallLogicTest。|
| 操作卡和语音转写 | `322236f61` 按 decision 事件重读会话投影，模型文本仅预览。NativeChatProgressTest、ChatMarkdownParserTest。`76e90438e` → `2745272c0`、`deed08853`，`614968d33` → `d411fe47a`。插件清单中恢复语音转写设置、返回和重试。VoiceScribeSettingsLogicTest、VoiceScribeSettingsTest、HttpWsCarrierTest。|
| 返回和草稿 | `e13e69153`、`c174aab2b`、`4f1ad0c81`。系统返回先收起提及、命令和参数提示，首帧前停止时保留已分配会话的首条草稿。沿用 Flutter 的 400 毫秒延迟，明确绑定本机且关闭远程自动连接时允许迁移本机文字。SetupPagesTest、ManagedEngineTest、ChatHostModelTest、ChatViewPrefsTest。|
| 更新与关于 | `4ad307942` → `46c04e6f1` 恢复无旧欢迎标记时的自动检查和网络故障后的备用查找。PocketReleaseTest。`632a60729` → `5a90df637` 恢复作者、上游、连续点击、纪念船票、徽章和原偏好。AboutKeepsakesTest、AboutPageTest。|

[52057180685](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52057180685) 在 `0d2d4147d` 暴露阅读器的系统栏崩溃。后续 [52059305692](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52059305692) 在 `6745d378f` 的聊天、设置、平台、综合设备测试和 Android 宿主、独立包、Flutter 验证均已通过。以上运行没有覆盖 `34b35f322` 之后的补充入口。

复核样图时使用 2.3.25 的实际代码和个人版资源。旧样图中有蓝色鲸尾和默认显示的通话键。个人版的 `whale_tail.dart` 从 `assets/pocket/activity.json` 取图，静态时使用第 1 组第 0 帧，`speech_settings.dart` 则只在用户启用 `showInChatHeader` 后显示通话键。不同设备的字体、状态栏高度、主题、问候时间和会话数据均会影响截图，按实际条件校验。

## 2.3.26 早期接线记录（截至 1694e7153）

以下记录以 2.3.25 的 Flutter 行为为准。后面的静态清单固定在 `f5ff6210f`，其中标为缺失的入口有一部分已在下表接通。主线负责人继续跟进未验收项。仍需在同一主机、同一会话数据和相同屏幕条件下分别操作两个版本。没有给页面数或编译成功折算完成度。

| 原版入口和操作 | 移植提交与主线接线 | 回归和仍需核实的差异 |
| --- | --- | --- |
| 新对话、主聊天、草稿、引用和语音 | `e1a3dd14b`、`7b8c49cba`、`41e397868` → `b2bf284ec`、`cd047481c`。NewChatPage 在首次发送时才建会话，工作区失效时复用已确认的默认目录会话。ChatScreen 复用同一编辑器和时间线。 | ChatHostModelTest、ChatScreenTest、NativeChatDeviceTest。实测软键盘收放、全屏返回、长按语音上滑取消、附件、旋转、较暗壁纸和进程被收回后的恢复。连续通话、后台通话和全面的跨登录草稿迁移未完成。 |
| 抽屉、工作区、设置搜索、快捷面板 | `660e9eb68`、`0f6fd88c9`、`3acbb2b58` → `b2bf284ec`、`8987d6569`。沿用 Flutter 键、顺序、标签和图标。无会话左滑只展示所选快捷入口，已选会话左滑显示概览与插件。 | ChatHomeShellModelTest、QuickPanelPreferencesTest、NativeChatDeviceTest。验收窄屏、折叠屏、侧栏换位和全局搜索。原生管理操作暂留在更多菜单。逐页复核启动向导、四十个设置页和搜索落点。 |
| 点击标题、轨迹回看、变更与上下文 | `ec32a226c` → `3efc4d2c6`、`8987d6569`。ConversationDetails 在当前阅读器上显示手机全屏、中窗底部弹层和宽窗并排详情。当前轮默认展开，摘要定位提问，按路径合并改动。 | SessionDetailTest、SessionDetailScreenTest、ChatHostModelTest、NativeChatDeviceTest。上下文统计只覆盖已加载事件，缺主机时钟修正、价格表和容量分解。未恢复文件间横滑、跨编辑的逐行定位、完整重试原因和专用 ANSI 输出页。子代理标签的访问级授权另列。 |
| 目标、计划、待办、运行条、后台任务 | `27dae2a7b`、`08df3e4ba`、`71c625840`、`7bd0afd42`、`e7591a8b4` → `7e52f95a0`、`8987d6569`。主聊天从同一日志派生活动状态，按目标编号和版本校验写入。详情的任务数和列表共用 job/list。 | NativeChatProgressTest、SessionProgressDockLogicTest、SessionProgressDockTest、SessionProgressPageTest、JobsLogicTest、JobsPageTest。核对旧目标事件、切换登录、执行中回退、输出截断和停止确认。待核对长时间运行、按主机配置显隐和完整跟手动画。原版呜咪素材由 `f841154d3` → `1ab8a74d0` 接入，`6842fc19e` 将静态和活动帧纳入包内检查。模型阶段文案、自述、时间与工具提示见 `d04abf546`，主机时差、速度与压缩状态仍需补齐。 |
| 任务树、报告、讨论、暂停与恢复 | `12317317b`、`db86d30ad` → `463a62897`、`12ba4a454`、`44214e468` 沿用当前 session/control 和跟随快照。`b73f168e9`、`ec8b0ea81` → `bba1efc18` 从原版 /timeline/edit 保存请求并在需要时通知当前会话。 | NativeChatProgressTest、SessionTimelineLogicTest、SessionTimelineActionsTest、HttpWsCarrierTest、SessionTimelineTest。验证新旧投影、清空、主机切换、丢失回执、仅直连展示操作。尚需用实际插件验收任务、报告和讨论流转。 |
| 标题栏、派活与子代理续聊 | `6842fc19e` 复用原版谱系和蜂巢显示条件。`25c9a93ca` 读取当前登录的主机版本，`1799442d4` → `d1f815eae` 按访问授予可继续子会话的发送权。子地址单独跟随，不更换主订阅。 | AgentTimelineTest、ChildPromptTest、ChildPromptScreenTest、HttpWsCarrierTest。一次性及未确认的子会话只读。缺历史补页、断线未发草稿持久化和跨访问收据恢复。需要核对不同版本的停止端点。 |
| 文件与交付物、导出、网页 | `4035c2b46` → `3830a1852`、`cd047481c`。日志 ZIP、网页模式与系统文件选择见 `b2bf284ec`。 | NativeChatSessionTest、SessionArtifactsLogicTest、SessionArtifactsTest、HttpWsCarrierTest、PluginSettingsLogicTest。交付物依据已载入的已结束轮次，缺手机工作区外输出扫描、首次读取的图片快照。验证本机和 SSH 网页模式、授权失败与下载取消。 |
| Agent、团队、DS Bot 和 Cordis | `25a776ad1`、`bbee5473d`、`0ee34a26d`、`e99c50344` → `b2bf284ec`、`cd047481c`、`8987d6569`。Agent 交接需确认。DS Bot 通过专用接口发消息，操作前重读目标会话和审批。 | AgentScreenTest、ChatHostModelTest、CordisTest、CordisScreenTest。只读成员预览有记录条数上限，团队清单缺实时刷新。DS Bot 记忆与卡片见下一行，缺文件传输，刷新记录尚未逐片呈现回答。Cordis 缺嵌入式实时视图。 |
| DS Bot 的记忆和回复 | `59ef8015b` → `68f349a45` 复用 BotClient 和 ChatTimeline，依服务能力启用记忆增改，保存和删除前重读身份与条目。表单须手动提交，行内回复先写草稿。 | BotInteractionsTest、BotCardsTest。记忆仍通过会话底部表单打开，未恢复独立详情页。公式等未支持的卡片只能显式跳过，缺专用网页入口。 |
| 会话插件、社区 | `1892fb8ab`、`72eb79dc4` → `58fced57a`、`8987d6569`。ConversationPluginsPane 使用已启用贡献和隐藏偏好，复用已有网页登录校验。 | ConversationPluginsLogicTest、ConversationPluginsTest、ForumSettingsTest。仍缺交互式原生插件控件、动作、实时数据流、内嵌网页与主动入口探测。社区缺自定义源、安装状态和点赞状态等分支。 |

**核验范围**　`8ca1127e7` 的设备矩阵已纳入 feature-shell，运行 BotCardsTest。六个原生模块在 Windows 上已有 884 个 JVM 用例通过，正式宿主另有 28 个针对性用例通过。上述界面模块的 Android 测试、smoke 测试及正式宿主的设备测试均已编译，尚未在设备执行。对照脚本会列出 28 项功能、40 个设置页和 86 处入口。它只用于查缺，不判断操作等价。

**设备验收次序**　手机只做轻量检查，重型验证交给 CI。专用验证构建运行已有 Android 模拟器矩阵后，再在获准的测试设备逐项核对。先测冷启动和覆盖升级、首次发送和失败重试、长记录回看与输入法、审批和切换主机，再测各功能入口、返回与系统生命周期。本轮只发布稳定版修复，原生开发提交保留在本地。

## 如何复核

在仓库根目录执行 [只读清单脚本](../../tooling/android_flutter_parity.py)。只依赖 Python 标准库与已有 Git 对象，不切换工作树，不调用构建工具。默认报告两个固定提交，`--native HEAD` 用于检查后来提交。

```powershell
python tooling/android_flutter_parity.py
python tooling/android_flutter_parity.py --catalog
python tooling/android_flutter_parity.py --files | Select-String 'chat/composer|ChatComposer|NativeComposer'
python tooling/android_flutter_parity.py --native HEAD --catalog
git diff --name-status 8245d3046 147aa2cb0 -- app/lib/ui app/lib/state app/test
git show 147aa2cb0:app/lib/ui/features/feature_catalog.dart
```

`--files` 去掉筛选即给出完整 TSV，逐行含提交、路径、Git blob 和 Dart 静态关联。`main_import_graph` 从 `app/lib/main.dart` 跟进相对路径和 `package:dsh_app/` 的 import、export、part，包含条件引用的候选分支。`direct_test_imports` 只记直接引用的测试文件。静态引用无法证明平台选择、实际执行、断言覆盖或可见性。Android 项的引用列留空标记 `-`，用下面的宿主分派核实。脚本用源码格式匹配入口，改名、动态注册和生成代码需要人工核查。

| 固定扫描范围 | 结果与复核边界 |
| --- | --- |
| 稳定版 `app/lib/**/*.dart` | 1,400 个文件，含 UI 914、state 199。入口静态图分别命中 907、198，测试文件直接引用分别为 719、165。 |
| 稳定版 `app/test/**/*.dart` | 1,551 个文件，含 1,442 个 `*_test.dart`，包括其他平台、辅助夹具和非 UI 回归。 |
| 两端 `native` 与 `app/android/app/src` | Kotlin 和 Java 文件按源码集分别统计，稳定版 1,300，原生基线 1,379。包括运行时、夹具、smoke 和测试。APK 挂载仍须核对 Manifest、Gradle 依赖和回调。 |
| `--catalog` | 稳定版 28 个 Android 固定功能、40 个页面映射、86 个固定设置行声明、44 个显式链接。原生外层 6 个路由、会话壳 17 个路由、显式链接与手机链接共 65 个。`ci-unit` 114、`ci-device` 45 为检查脚本要求的类名数，不能当成已执行用例数。 |

静态图外的 UI 文件为 `engine_settings/plugin_namespace_copy_zh.dart`、`fx/beam/{beam_data,beam_engine,beam_painter,border_beam}.dart`、`plugins/islands/islands.dart` 和 `settings/voxel_badge.dart`，状态文件为 `stargazer_verify_state.dart`。其中有测试直接引用的导出文件和预览。逐个查调用者、生成或测试用途后再判断，不能据此补出新页面或删除代码。

以下为 `app/lib/ui` **全部直接目录**及本层 Dart 文件数，父目录不含子目录。每个目录可按 `--files` 找到所有文件及直接测试来源。

| 范围 | 目录与数量 |
| --- | --- |
| 启动、外壳 | access 7，account 2，onboarding 14，safe_mode 7，shell 16，shell/adaptive 6，shell/drawer 15，modes 2，web 11，notify 4 |
| 聊天与音频 | chat 57，chat/agent 15，chat/dock 10，chat/dsh_ui 65，chat/media 10，chat/mention 5，chat/preview 3，chat/render 20，chat/voice 4，chat/widgets 53，speech 3，speech/call 4 |
| 工具与协作 | agents 5，bots 28，cordis 2，hive 27，community 2，forum 9，features 14，features/preset_editor 3，features/schedule_editor 10，session 12，files 4，terminal 7，workspace 7 |
| 引擎、设备与模型 | engine 12，engine_settings 18，phone 37，phone/trace 1，providers 17，remote 37，remote/channels 15，remote/remote_web 2 |
| 插件与分享 | plugins 16，plugins/config 5，plugins/islands 13，plugins/mcp 9，plugins/native 13，plugins/seats 10，plugins/view 1，replay 7，share 10，share_code 8，share_hosted 5 |
| 设置与呈现 | settings 39，settings/appearance 17，settings/index 3，settings/media 5，settings/search 2，common 56，theme 27，launch 3，wallpaper 3，star 2，update 3 |
| 效果 | fx/beam 4，fx/bot_avatar 11，fx/gooey 6，fx/image_gen 6，fx/metal 8，fx/orbs 4，fx/voice_glow 4，fx/voice_ring 8，fx/waves 4 |

## 先沿实际入口走一遍

1. 稳定版 `app/lib/app.dart:347` → `shell/root_gate.dart:499` → `web/mode_home.dart:57`。偏好读回后决定 `WebHome` 或 `HomeShell`。`shell/home_shell.dart:367–368` 分流 Agent 和主聊天，宽屏布局、抽屉、侧面板分别看第 495、530、551 行。另查 `system_entry_host` 的外部启动、`quick_panel_state` 中的排序和可用条件。
2. `features/feature_catalog.dart` 的 `featureSectionsProvider` 依平台、精简模式过滤并插入 `plugin-panel:<package>#<cell>`。`session-detail`、`artifacts`、`files`、`terminal`、`export`、`jobs`、`plan-goal`、`skills`、`subagents` 需要会话。`reference`、`voice-input` 会返回聊天。核对操作前置条件和落点，避免为这些项目擅自新增独立页。
3. 原生 `app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/MainActivity.kt` 提供 `PocketApplication` 的宿主服务，并继承 `feature-shell/NativeMainActivity`。外层 `NavHost`（277–394 行）分配 `Home / PreferencesPage / SharePreview / EnginePage / Conversations / Appearance`。系统入口另看 `ShellInbox`、`ShellShortcuts`、`ShellNotificationAdapter`。
4. `feature-shell/NativeConversations.kt:119–182,311–539` 按主机、登录、当前会话分派，含仅提供 Agent 的电脑、无主机时开放的语音和手机设置。第 752 行后是 `ChatHomeShell`，787–834 为工具菜单，872 附近为未选会话入口，1067 后为 `ActiveChat`，1254 附近装配 `ChatScreen`。`DeviceSettings.kt:132–216` 和 `HostSettingsPage` 分别处理设备与主机设置。核对入口启用、返回去向和主机代次，不只检查目标页能否单独构造。

下表旧 UI 路径相对 `app/lib/ui/`，状态名相对 `app/lib/state/`，省略 `.dart`。回归列中 `x/y` 指 `app/test/x/y_test.dart`，箭头后为原生基线可参考的测试类，省略末尾 `Test`。箭头仅表示对照关系，空缺处写明要补的断言。Kotlin 类和文件名可从 `--files` 定位。

### 旧 Android 视图也要对照

稳定版 `native/src/androidTest` 有 43 个 Kotlin 文件，含触摸测试宿主。旧视图退出 APK 后，原生基线的同一源码集已无对应测试。复核时把旧设备断言和 Flutter 调用方的断言一起移植到当前模块，优先核对以下几组。

- `NativeComposerEditorTest`、`NativeComposerKeyTest`、`NativePlusGridTest`、`NativeModelPickerViewTest` 对照 `feature-chat` 和 `feature-agent`。旧 `chat/widgets/attachments.dart:113–149` 提供独立无障碍长按，按住滑离原点超过 32 逻辑像素即取消，未取消则在松开时展开。`chat/agent_chat_screen.dart:1147–1154` 有自己的模型页脚和展开条件。
- `NativeMessageSelectionTest`、`NativeMessageCodeTest`、`NativeMessageImageTest`、`NativeProcessRowTest`、`NativeStepDetailPageTest`、`NativeTrajectoryPanelTest` 对照消息、处理过程和详情。保留长按选择与滚动交接、内容刷新后旧触摸失效和键盘操作。
- `NativeSessionListTest`、`NativeSessionSearchPageTest`、`NativeQuickPanelItemsTest`、`NativeSettingsSearchPageTest`、`NativeSettingsRowTest` 对照壳、抽屉、页内搜索和偏好回读。`NativeScheduleWheelTest`、`NativePhoneRecordsTest` 对照具体功能页。完整旧测试路径可在 `--files` 中筛选 `native/src/androidTest`。

## 会话、输入与阅读

| 旧入口和关联状态 | 基线落点与缺口 | 回归对照与验收动作 |
| --- | --- | --- |
| `shell/home_shell`、`adaptive`、`quick_panel`，`adaptive_layout_state`、`quick_panel_state` | **替** `ChatHomeShell` 加 `chat-tools` 下拉。核对右侧手势、左侧抽屉、顶栏、侧栏常驻、宽屏详情和精简模式。 | `shell/quick_panel_native`、`shell/shell_geometry` → `ChatHomeShell`、`NativeShellDevice`。按窄屏、横屏、键盘升降、返回优先级补入口截图。 |
| `shell/drawer`、`visit_calendar`、`talk_heatmap`、`session_search_page`（`search`），`drawer_view_state`、`sessions_state`、`session_deletion_state`、`session_search` | **替** `ChatHomeShell` 长按与 `LibraryRoute → SessionLibrary`。核对分组文件夹、批量选取、置顶、归档清空、历史内容检索、统计及搜索结果定位。 | `drawer/drawer_flows`、`search/session_search_reconnect` → `SessionLibraryLogic`、`SessionLibrary`。断线和切换主机时旧搜索不能打开新主机同名会话。 |
| `chat/chat_screen`、`native_chat_reader`，`connection_state`、`chat_state`、`native_session_provider`、`session_control_stream` | **核** `ChatConnection → ChatHostModel → NativeChatSession`、`SessionOwner`。沿用主机身份、凭据和读取资格校验，核对单一主订阅、子代理首快照、断线恢复、错误重试和未登录分支。 | `chat/native_chat_wiring`、`chat/native_session_replay` → `SessionOwner`、`SessionWhitelist`、`NativeChatSession`、`NativeChatDevice`。逐连接核对读写归属和迟到事件。 |
| `chat/chat_header`、`header_schedule`、`empty_state`、`new_chat_options`、`model_sheet`，`header_schedule_state`、`model_defaults_state`、`balance_state` | **替** `ChatScreen.ChatTopBar`、`ChatModelSheet` 和 `ActiveChat` 的额外行。恢复单行标题、模型及上下文、用量、日程、空会话快捷操作和新建前选项。 | `chat/chat_header_geometry`、`chat/new_chat_options` → `ChatScreen`、`ChatModelSheet`。测长标题、余额失败、首条发送前后和只读子会话。 |
| `chat/composer`、`fullscreen_draft`、`native_composer_editor`、`widgets/attachments`，`draft_store`、`attachments`、`composer_quote` | **缺** 基线 `ChatComposer` 尚缺原展开链。`chat_screen:2607–2618` 加号长按展开、聚焦页脚，`composer:617` Android 空框也保留编辑长按。旧 `NativeComposerEditor` 还负责选区与 IME。 | `chat/compact_composer`、`chat/native_composer_editor`、`chat/user_bubble_quote` → `ChatComposer`、`ChatImageInput`。验证同一草稿、返回、长按粘贴、引用遮挡、录音权限、相机和跨会话回填。 |
| `chat/mention`（`reference`）、`slash_palette`、`widgets/plus_panel`、`plugins/native/composer_strip`，`mention_state`、`commands_state` | **替** `NativeConversations:1208` 只列前三条命令。补齐触发范围、引用和参数选取、工具与插件项、键盘高亮及取消。 | `chat/composer_mention_picker`、`chat/slash_pick_intent`、`chat/native_plus_grid` → `ChatScreen`。补异步建议过期和选择后光标测试。 |
| `chat/widgets/send_mode`、`approval_card`、`question_card`、`unknown_results_banner`，`unknown_results`、`timeline_actions` | **核** `ChatQueue`、`ChatRequestCard`、`onHoldQuestion/onRespond` 与 `SessionCommands`。保留排队编辑、插话、停止、审批、续答、超时及状态未知后的防重发。 | `chat/chat_host_approval`、`chat/question_card_draft`、`chat/issue47_question_reject` → `ChatRequestCard`、`SessionCommands`、`ChatHostModel`。测多请求切换、旋转和断线后迟到回执。 |
| `chat/chat_list_follow`、`chat_list_layout`、`chat_rows_cache`，`timeline_state`、`timeline_chronicle`、`native_draft_replay` | **核** `ChatTimeline`、`ChatTimelineState`、`SessionSync`。对齐历史前插、流式贴底、脱离底部、长段内锚点、折叠、搜索返回和草稿去重。 | `chat/chat_prepend_anchor`、`chat/chat_completion_anchor`、`chat/native_draft_replay` → `ChatTimeline`、`SessionSync`。复现同帧图片变高、历史到达和手指拖动。 |
| `chat/render`、`widgets/native_message_*`、`diff_page`、`output_page`、`step_detail_page`、`trajectory_sheet`，`reply_versions_state`、`regenerate` | **核** `ChatTimelineItems`、`ChatMarkdown`、`ChatFileDiff`、`LongMessage`。对照段落、代码、公式、表格、图片、选择复制、工具输出、版本切换、编辑分叉和重试。 | `chat/native_message_body`、`chat/native_step_detail`、`chat/fork_guard` → `ChatMarkdown`、`ChatTimeline`、`ChatScreen`。补跨段选择、错误重试、附件归属和返回位置。 |
| `chat/dsh_ui`、`widgets/action_card`，`action_cards` | **核** `VisualReplyCard`、`VisualReply`。逐控件核对图表、字段、计时、交互提交、全屏和不支持格式的提示。 | `chat/dsh_ui/dsh_ui_reply`、`chat/dsh_ui/dsh_ui_fullscreen` → `VisualReply`。需另补设备交互断言，解析测试无法覆盖点击。 |
| `session/session_detail_page`（`session-detail`）、`chat/dock`（`plan-goal`、`subagents`）、`exec_host_sheet`、`pull_request_panel`，`session_detail_state`、`goal_dock_state`、`exec_host_state`、`pull_request/pull_request_state` | **缺** `LibraryRoute` 负责会话查找，`WorkspaceBrowserPage` 负责文件，未找到同等详情分栏链。补概览、计划和目标编辑、子代理授权与跳转、执行宿主、PR 和进度面板。 | `session/session_detail`、`session/exec_host_sheet`、`session/pull_request_panel`、`chat/dock/goal_dock_state` → 由 `feature-shell` 补从聊天进入各标签、更新和返回的设备回归。 |
| `features/jobs_page`（`jobs`）、`session_export_page`（`export`），`session_export`、`run_activity` | **缺** 在 17 个会话路由及工具菜单中未见对应后台任务与完整会话导出链。`ShareScreen` 只处理已加载消息选择。 | `features/job_output`、`features/session_export_lifecycle` → `feature-shell` 补任务输出、停止、导出范围、失败重试、一次性消费及会话切换。 |

## 工作区、设备与多智能体

| 旧入口和关联状态 | 基线落点与缺口 | 回归对照与验收动作 |
| --- | --- | --- |
| `workspace/workspaces_page`、`directory_picker`、`deepseek_import_pane`（`workspaces`），`workspaces_state`、`workspace_state`、`deepseek_import_state` | **核** `WorkspaceManager`、`WorkspaceFolderPicker`、`WorkspaceActions`。核对创建、切换、目录授权、默认目录、空目录、导入与新会话绑定。 | `workspace/issue52_empty_workspace`、`workspace/session_creation` → `WorkspaceManager`、`WorkspaceFolderPicker`、`WorkspaceActions`。补跨主机返回与过期选择。 |
| `session/session_artifacts`（`artifacts`）、`files/files_page`（`files`）、`chat/preview`、`session/workspace_upload`，`artifacts`、`sheet_files` | **替** `WorkspaceBrowserPage → WorkspaceBrowser` 有会话文件来源，另有 `WorkspaceFileTransfers`。核对产物时间顺序和来源跳转、搜索、表格、上传下载、归档及预览上限 8 MiB。 | `session/native_session_artifacts`、`session/workspace_upload`、`files/text_preview_pagination_owner` → `WorkspaceBrowser`、`WorkspaceFileClient`、`WorkspaceFileUpload`。测二进制、大文件、取消与切换目录。 |
| `terminal/terminal_open`、`terminal_page`、`terminal_keyboard`（`terminal`），`terminal_state` | **核** `TerminalRoutePage` 要求已选会话，进入 `TerminalRoute → TerminalScreen`。对照会话绑定、ANSI、软键、硬键、选择粘贴、登录链接、尺寸与后台恢复。 | `terminal/terminal_shell_owner`、`terminal/terminal_paste_owner`、`terminal/terminal_login_link` → `AnsiScreen`、`TerminalInteraction`、`TerminalScreen`。验证粘贴前切宿主、断线与重连。 |
| `remote/remote_screen`（`remote`）、`devices_page`、`pairing_page`、`ssh_host_form`、`session_backup_page`，`hosts_state`、`computers_state`、`remote_pairing_state`、`session_backup_state` | **核** `RemoteHostsPage`、`SshSettings`、`ComputerSettings`、`RelaySettings`。核对首次指纹、配对二维码、主机切换、自动重连、备份恢复与历史压缩。区分完整 DSH 和仅 Agent 主机。 | `remote/ssh_recovery_ownership`、`remote/native_session_backup` → `SshForward`、`ComputerConnection`、`RelayCarrier`、`ChatConnection`。补备份端到端、认证失效与旧回调隔离。 |
| `chat/agent_chat_screen`、`chat/agent`、`agent_chat_list`，`agents_state`、`agent_transcript_cache`、`agent_live_state` | **替** `AgentRoutePage → AgentRoute`、`AgentScreen`、`AgentController` 有独立路由。对照原壳切换、草稿附件、历史窗格、任务、用量、推理力度、活动日志与权限确认。 | `agents/agent_attachment_owner`、`agents/agent_lane_owner`、`agents/native_agent_history_sheet` → `AgentController`、`AgentScreen`、`AgentActivityScreen`。测仅 Agent 主机、重连、成员和主聊天切换。 |
| `remote/agents_page`、`agent_setup`、`agent_sign_in_page`、`agent_instruction_file_page`，`agent_backend_state`、`agent_host_state`、`agent_install_state` | **核** `AgentSettingsPage → AgentSettings`、`AgentOperations`。逐后端核对检测、安装、登录、凭据、提供方、指令文件和失败恢复。 | `remote/agent_instruction_owner`、`agents/agy_list_auth` → `AgentSettingsLogic`、`AgentSettings`、`AgentOperations`。验证账号和主机在保存中切换。 |
| `agents/team_page`（`agent-team`）、`lineage_sheet`、`chat/agent` 的交接页，`agents_state` | **缺** `AgentOperations.handoff` 有协议入口，`RoomsRoute` 有成员聊天跳转。未找到对应团队与原交接表单的完整导航。 | `agents/native_team`、`agents/native_agent_handoff` → `AgentOperations` 之外补团队启停、谱系、交接确认与失败留在原会话。 |
| `hive/hive_entry`、`hive_page`、`room_page`（`hive`），`hive_state`、`hive_front_state`、`hive_timeline`、`hive_private_chat` | **核** `RoomsRoute → HiveRoute`、`HiveRoomScreen`、`HiveCanvas`、`HiveSeats`。逐项对照建房、设备席位、收件人、私聊、提问与审核、工作成果、房间时间线和前后台订阅。 | `hive/hive_private_chat`、`hive/hive_timeline`、`hive/hive_permissions_ui` → `HiveRoute`、`HiveRoomScreen`、`HiveSeatScreen`、`HiveWatchClient`。补断线重进、私聊隔离和返回原房间。 |
| `bots/bots_page`（`ds-bot`）、`new_bot_page`、`bot_chat_page`、`room_chat_page`，`bots_state`、`bot_draft_quote` | **缺** `RelayEndpoints` 接受 `dsBot/feed`、`dsBot/call`，未见壳层 Bot 页面。按原流程恢复安装、房间、提及、引用、文件、记忆卡、审批和停止。 | `bots/bots_approval`、`bots/bot_view_submit` → `feature-shell` 补单聊和群聊设备回归，核对切房后审批归属。 |

## 设置、服务和系统入口

`settings/index/settings_pages.dart:96–113` 根据链接打开页面或以 `SpotFocus` 滚动并高亮一行。`settings/index/spots.dart` 还声明层级、同义词、频率与条件。`DeviceSettings.kt:166–216` 的检索输入是过滤后的 `ShellPage.entries`。`ShellInbox.parse` 和 `PhoneSettingsHost.PhonePage` 可以识别许多链接，但 `all-features → Search`、`plugin-inventory → Plugins`、`chat-text-size → Interface`、`permission-default → Permissions` 都还要复核是否精准到位。`--catalog` 输出全部固定设置行和所属页，另查 `pluginFormSpot` 及动态插件。

44 个显式链接中，`linux` 对应 OHOS，`usage-stats` 受 `app/lib/usage/usage_net.dart` 的 `UsageBuild.blocked` 限制。二者未在原生解析表中匹配。保留个人 Android 构建禁用统计的约束，不为匹配链接打开遥测。`systemActions` 和 `linuxEnvironment` 在旧索引为 `ohosOnly`。Android 版已有的系统操作仍按权限独立核实。下面首列以设置页 ID 或功能 ID 定位，关联功能串联验收。

| 页面、旧入口与状态 | 基线落点与缺口 | 回归对照与验收动作 |
| --- | --- | --- |
| `hub`、`allFeatures`，`settings/settings_screen`、`features/all_features_page`、`settings/search`，`settings_state`、`features_state` | **替** `Home`、`DeviceSettingsLinks`、`NativeSettingsSearchIndex`。恢复分区、功能格、最近搜索、行级定位、暂不可用原因和原返回栈。 | `features/reach_catalog`、`settings/settings_hub_geometry`、`links/page_links` → `NativeSettingsSearchIndex`、`ShellInbox`。从搜索、功能区和深链分别进入同一项。 |
| `onboarding/onboarding_flow`、`access/access_walk`、`safe_mode`，`onboarding_state`、`access_state`、`safe_mode_state` | **核** `NativeOnboarding`、`ManagedEngine`、`EngineStatus`。对照首次运行本机和远程、密钥、外观、授权、精简、安装并行进度、跳过和失败恢复。 | `onboarding/parallel_setup`、`access/access_finish_retry`、`safe_mode/issue24_launch_failure` → `NativeOnboarding`、`ManagedEngine`、`NativeMainActivity`。核对冷启动与覆盖升级。 |
| `engine`、`diagnostics`，`engine/engine_screen`、`log_view`、`settings/diagnostics_page`，`engine_control` | **核** `EnginePage → EngineStatus`、`DiagnosticsPage`。核对启动、自启、安全模式、日志选取导出、工作区恢复、文件共享授权、维护、重置与卸载前清单。 | `engine/engine_screen_actions`、`engine/file_sharing_ui`、`engine/workspace_recovery_ui` → `EngineReport`、`ManagedEngine`。补失败可恢复、数据保留与取消确认断言。 |
| `engineParams`、`webSearch`、`subagent`、`agentLoop`、`shell`，`engine_settings`，`engine_settings_state` | **核** `EngineSettingsPage(section) → EngineSettings`、`EngineSchema`、`EngineEditor`。按各命名空间对照条件项、位集、序列、默认值、文档和密钥脱敏。 | `engine_settings/schema_fields`、`engine_settings/secret_target_affinity` → `EngineSettingsLogic`、`EngineSettings`。测保存冲突、切主机和只读能力。 |
| `models`、`agentChannels`，`providers/providers_page`、`remote/model_channels_page`，`providers_state`、`model_channels_state`、`subscriptions_state` | **核** `ProviderSettingsPage`、`ChannelSettingsPage`。对照提供方、模型上下文、订阅和默认模型，渠道的凭据、用户、刷新及 Agent 路由切换。 | `providers/native_provider_form`、`remote/channel_models_refresh` → `ProviderSettings`、`ChannelSettings`、`ModelRoutes`。补密钥编辑不回显、切换失败回读。 |
| `permission`、`personalization`、`replyPrefs`、`agentPresets`，`features/permission_page`、`preset_editor`，`permission_default_repair`、`preset_editor_state` | **核** `HostSettingsPage → PermissionSettings / PersonalizationSettings / PresetSettings`。区分当前会话和全局权限、只读状态、回复偏好、可视回复、预设组合和创建会话。 | `features/permission_default_owner`、`features/preset_editor`、`settings/reply_prefs_entry` → `PermissionSettings`、`PresetSettings`。补新建失败、切账号后旧预设不可提交。 |
| `skills`、`schedules`，`features/skills_page`、`schedule_editor`，`phone_skill_use`、`schedule_editor_state`、`time_zones` | **核** `SkillSettingsPage` 和 `ScheduleSettingsPage`。核对本机技能与主机技能的使用位置、授权卡、时区、重复规则、启停和详情修改。 | `features/skill_use`、`features/schedule_zone_horizon` → `SkillSettings`、`ScheduleSettingsLogic`、`ScheduleSettings`。测无会话、换时区、失效授权。 |
| `plugins`、`pluginInventory`，`plugins/config`、`mcp`、`connectors_page`，`plugins_state`、`plugin_config/plugin_config_state`、`custom_mcp_state` | **替** `PluginSettingsPage`、`McpSettingsPage`、`PluginMarket`。核对清单与市场、安装同意、升级、撤销移除、重新加载、安全模式、连接器、配置冲突、MCP 导入和探测。 | `plugins/plugin_remove_undo_widget`、`plugin_config/plugin_config_live_conflict`、`plugins/connectors_mcp` → `PluginSettings`、`McpSettings`。按旧账号和插件身份检查页面重入。 |
| `cordis`、`cot-translation`、`plugin-panel:*`，`cordis/cordis_page`、`plugins/islands`、`plugins/seats`、`plugins/native`，`cordis_state`、`cot_translation_state` | **缺** `PresetSettingsLogic` 能创建 Cordis 会话，`PluginWeb` 有受限页面。尚需独立核实 Cordis 插件页、翻译包入口、动态席位、聊天菜单和扩展生命周期。 | `cordis/cordis_page`、`plugins/islands/island_host_lifecycle` → `feature-settings` 补有无插件、重载、销毁、切主机与受限导航。 |
| `media`，`settings/media`、`chat/media`，`media_catalog`、`media_settings`、`media_generation` | **核** `MediaSettingsPage → MediaSettings`、`MediaGeneration`、`ActiveChat`。核对服务地址与模型、图像编辑、视频模式、参考附件、预览、下载和失败重试。 | `settings/media_save_failure`、`media/generate_mode`、`media/media_image_retry` → `ChatTimeline`、`ChatImageInput` 之外补服务配置至生成结果的设备用例。 |
| `phone`、`phoneAppRules`、`phoneAlwaysAllow`、`phoneAndroidShell`、`phoneDnd`、`phoneSkills`、`phoneUnlocks`，`phone/phone_control_screen`、`phone/trace`，`phone_state`、`phone_skills_state`、`phone_operator_state`、`system_actions_state` | **核** `HostSettingsPage → PhoneSettings`、`PhoneSettingsHost` 与 APK 的 `PocketPhoneSettingsHost`。核对无障碍恢复、风险提示、确认规则、勿扰、受限页面、技能脚本与导入、操作记录、自检、停止、后台预览和系统工具。 | `phone/phone_approval_generation`、`phone/phone_trace_history`、`phone/phone_skill_use_ui` → `PhoneSettings`、`PhoneStatus`、`PhoneSkillModels`。补权限撤销、切任务、日历拒绝和远程禁用。 |
| `account`、`privacy`、`star`，`account/account_page`、`settings/credential_recovery_dialog`、`star/star_prompt_host`，`account_state`、`pocket_git_account`、`usage_state` | **核** `AccountSettings`、`DeviceSettingsPage`、`FlutterSecureSecretStore`。核对账号切换、凭据异常、偏好升级、GitHub 关联与提示、统计可见性、上传同意和撤销。 | `account/account_live`、`settings/credential_recovery`、`star/star_prompt`、`usage/root_telemetry` → `AccountSettings`、`SecretStoreRecovery`。补个人构建隐私边界。 |
| `forum`、`community`，`forum/forum_home_page`、`community/community_page`，`community_state`、`slim_mode_state` | **替／缺** `DeviceSettingsPage → ForumSettings` 可分派论坛链接，未见单独社区入口。对照登录、搜索、发帖与回复、图片、通知、社区跳转和精简过滤。 | `forum/forum_auth_owner`、`forum/forum_notification_refresh_owner`、`community/community_page` → `ForumSettings`、`ForumSettingsLogic`。验证精简模式外链处理。 |
| `share-profile`、`sharedLinks`，`share/share_panel`、`share_code/profile_share_sheet`、`share_hosted/hosted_links_page`、`replay/replay_page`，`compose_inbox`、`session_export` | **限** `SharePreview → ShareScreen`、`ShareHosted`、`ReplayPage`。原生基线分享限已加载的选中消息与附件名。对照配置分享、图片导出、授权导入、回放续聊、托管链接、过期与删除。 | `share/share_image_budget`、`share_code/conversation_authorization`、`share_hosted/hosted_timeout`、`replay/open_conversation` → `ShareCodec`、`NativeShareIntakeInstrumented`。补导入预览、取消和重复外部投递。 |
| `interface`、`web`，`modes/mode_switch`、`web/web_home`、`remote/remote_web`，`ui_mode_state`、`web_target`、`remote_web_state` | **缺** `ShellPage.Interface` 有部分显示选项，`PluginWeb` 仅加载插件。未见等价本地与远程网页模式入口。保留同主机同会话移交、文件选择、返回和网页显示偏好。 | `modes/mode_switch`、`web/web_mode`、`web/web_file_chooser` → `feature-shell` 补模式切换、冷启、返回、失效连接和附件隔离。 |
| `appearance`、`performance`，`settings/appearance`、`launch`、`wallpaper`、`theme`、`common`、`fx`，`appearance_state`、`wallpaper_state`、`launch_screen_state`、`app_icon_state` | **核** `AppearanceChoices`、`LocalThemeLibrary`、`WallpaperSettings`、`LauncherSettings`、`ShellRefreshRate`、`core-design`。对照字体、主题编辑、卡片与表格、图标和快捷方式、壁纸与启动媒体、动效减弱、刷新率、震动与音效。 | `settings/theme_studio`、`wallpaper/wallpaper_editor`、`launch/launch_overlay`、`theme/palette_contrast` → `DshThemeAndComponents`、`PaletteAndFonts`、`WallpaperMedia`。补深浅色、字号、动效、无障碍和失败恢复截图。 |
| `notifications`、`background`、`systemAccess`，`notify`、`settings/background_guide_page`，`notify_state`、`live_activity_state`、`app_foreground` | **限** `ShellNotificationAdapter`、`ShellNotificationPublisher`、`NativeShellBackground`、`DeviceSettings.ProtectionRows`。远程独立音频和定位保活尚缺。核对前台抑制、完成和失败、审批与提问、实时进度、点按回原主机、权限及后台恢复。 | `notify/turn_end_race`、`notify/live_resume`、`notify/background_net`、`remote/webrtc_peer_audio` → `NativeNotificationStartup`、`ChatNotificationPolicy`、`NativeShellBackground`。测锁屏重连、去重和正文隐私。 |
| `voice-input`、`voice`、`voiceReading`，`chat/voice`、`speech/voice_call_page`、`speech/call`，`voice_state`、`voice_settings`、`streaming_asr_state`、`streaming_pcm_state` | **限** `VoiceInput`、`VoiceReading`、`VoiceSession`、`VoiceSettings:291 VoiceCallDialog`。基线以语音草稿和朗读为主。连续及后台通话、打断、通话转写页与远端音频需另接。保留旧云密钥重新确认地址的要求。 | `chat/voice_reconnect_owner`、`speech/voice_call_page`、`voice/streaming_asr`、`voice/voice_model_cancel_owner` → `VoiceSettings` 单测之外补麦克风拒绝、模型下载中断、音频焦点、切会话、来电与后台恢复。 |
| `about`、`update`，`settings/about_page`、`update/update_sheet`、`shell/system_entry_host`，`update_state`、`icon_shortcut_state`、`compose_inbox` | **核** `PocketUpdates`、`PocketRelease`、`ApkInstaller`、`ShellInbox`、`ShellShortcuts`。核对版本、许可、更新下载取消与恢复、安装失败、桌面磁贴、旧图标、分享文件和会话快捷方式。 | `update/download_range_number`、`system_entry/current_session_host_restore`、`links/share_consumption` → `PocketRelease`、`ApkInstallerFailure`、`ShellShortcuts`、`ShellInbox`。补冷暖启动和进程重建。 |

## 回归与销项

- **手机只做轻量检查，重型验证交给 CI**。本表是源码对账。Flutter 回归提供行为样本，应用现有 [工作流](../../.github/workflows/pocket.yml) 的 `session_tests` 核对主聊天资格和控制路径。新增原生用例进入相应模块 `src/test` 或 `src/androidTest`，结合 [结果检查清单](../../tooling/check_native_results.py) 的 `unit`、`device` 及 smoke、conversations、compose 分组核对真实发现结果。全部重型验证待 CI。
- 实现前从稳定提交打开该行的 Flutter 测试、截图或 Android 旧视图，记录操作顺序、条件与结果。至少覆盖正常、空态、加载失败和返回，按入口再覆盖输入法、窄宽屏、深浅色、无障碍、旋转、断线、切会话及切主机。对照原控件位置、文案、手势、焦点、滚动位置和持久化回读。设备端截图、长会话性能、覆盖升级与锁屏重连仍需实测。
- 销项记录应写明旧入口和条件、原生调用点、来源提交及主线落点、对应断言、CI 运行链接、设备证据和剩余差异。若同一页面只有部分分支接通，应逐项拆开。保留已有修复与平台限制，未覆盖项目继续由主线集成负责人跟进。不得据文件数、某一测试类存在或一次单页运行推断整项完成。
