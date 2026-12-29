# 原生滚动和返回路径检查 · 2026-12-30

本次从 main 的 native 各模块及 app/android/app/src/main 的 Kotlin 源码查找。表中是代码命中数，同一个页面可能有多个列表，多个入口也可能共用一个页面。未把静态覆盖当作逐屏实测。手机只做轻量检查，重型验证交给 CI。

| 模块 | 主源码文件 | 纵向容器 | 设置布局 | 底部面板 | 返回处理 | 主动定位与焦点 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| native/core-design | 19 | 1 | 1 | 1 | 0 | 0 |
| native/feature-agent | 41 | 27 | 7 | 13 | 10 | 10 |
| native/feature-chat | 136 | 34 | 2 | 16 | 4 | 30 |
| native/feature-computer | 9 | 1 | 1 | 0 | 1 | 0 |
| native/feature-hive | 34 | 15 | 0 | 7 | 2 | 4 |
| native/feature-phone | 18 | 1 | 2 | 0 | 0 | 0 |
| native/feature-relay | 24 | 2 | 2 | 6 | 2 | 0 |
| native/feature-settings | 222 | 63 | 50 | 36 | 31 | 11 |
| native/feature-shell | 154 | 61 | 17 | 23 | 12 | 14 |
| native/feature-ssh | 10 | 0 | 1 | 0 | 0 | 0 |
| native/feature-terminal | 16 | 5 | 0 | 1 | 2 | 6 |
| app/android/app | 411 | 0 | 0 | 0 | 0 | 5 |

纵向容器统计 LazyColumn、LazyVerticalGrid、LazyVerticalStaggeredGrid、verticalScroll 和 VerticalPager。设置布局和底部面板分别查 DshSettingsScaffold 和 DshBottomSheet。返回处理查 BackHandler、PredictiveBackHandler、onBackPressed、onBackInvoked。定位与焦点查 bringIntoView、scrollTo、scrollToItem、scrollToPage、相应动画及请求调用、scrollToBottom、requestFocus。计入声明，排除注释。自绘、内嵌网页和外部 CLI 自己的滚动仍需在对应环境验证。

## 复核结果与回归入口

| 用户操作 | 触发条件与处理 | 验证位置 |
| --- | --- | --- |
| 在外观页从壁纸滑到主题包再回来 | 保留页面的配置、文件选择、预览和编辑状态。预览打开时不移除原分组。 | AppearanceSettingsTest、WallpaperSettingsTest |
| 上滑工坊、输入文字并收键盘 | 可用高度跨过 420 dp 时原预览会整块消失或重建。改为连续分配高度，测试比较按住和松手后字段位置。 | ThemeStudioSheetTest |
| 从搜索打开设置后继续浏览 | 自动定位仅在当前导航入口第一次生效，避免滚回目标时再次拉动。 | SetupPagesTest |
| 阅读旧消息时收到回执或新一轮语音 | 用户已经拖动或改稿时保持阅读位置。继续保留跳到最新和排队确认后的正常跟随。 | AgentScreenTest、VoiceCallPageTest |
| 子代理加载更早的历史 | 将加载入口放进列表，避免列表高度和入口可见性互相改变。 | ChildPromptScreenTest |
| 未登录时从本机引擎返回 | 初次进入时引擎管理嵌在会话根页面。箭头和系统返回先到设置，再返回连接选择。子页面与弹窗优先退出。 | SetupPagesTest、NativeOnboardingTest |
| 普通运行实例被替换 | 等到新实例就绪后按原意图登录。手动退出、安全启动、切换远程时不接管。丢弃旧实例的延迟读取。 | ManagedEngineTest、NativeOnboardingTest |
| 首次发送的模型被拒绝 | 手机窄屏的模型入口可能随键盘收起。错误条直接进入选择器，保留原稿，不重连、不自动重发。 | NativeChatDeviceTest、ChatScreenStateTest |

另核对 RemoteHostPicker、VoiceSettings、PhoneSettings 的返回处理。独立 Web 首页退到后台和后台探测活动结束自己的任务保持原行为，普通聊天、设置、引擎子页不使用这条退出路径。

## 实机范围

- Redmi K20 Pro，独立包与隔离配置。正常登录从聊天进入设置和引擎再返回，停止状态从嵌入引擎经设置返回连接选择，从远程页返回仍停在连接选择。模拟引擎换代时原版本停在管理页，新版本记录两代各登录一次，回到聊天。
- 自定义壁纸、主题包、工坊字段拖动，松手后多帧对照位置。未稳定重现用户所说的持续上下抖动。自定义主题内容、第三方键盘和远程 Web 视图不在本轮逐项验收范围。
- 上述控制在手机上只做轻量交互。模拟器自动化使用 Windows 电脑，发布验证另走 GitHub Actions。
