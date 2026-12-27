# 2.3.27 发布后交接 · 2026-12-28

用户因额度要求暂停。下次由主线集成负责人继续跟进下列三项。UI、UX 按 2.3.25 实际发布行为还原，包含 Pocket 自有补丁、原生控件和运行时补丁。主题排在功能之后。手机只做轻量检查，重型验证交给 CI。未完成的工作不要发布。

## 已交付和未交付

- GitHub [最新稳定版 v2.3.27+12272324](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.27%2B12272324) 与 origin/main 均在 `cee997559`。[发布流程](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52129340499) 成功，四组 Android 11 模拟器共执行 630 项。公开包签名与旧版一致，SHA-256 为 `8b935993f8511812bd1a8f7d1e8f39b9c70f66107c887d9bc2d26f41b154735b`。在 Windows 用原生 Kotlin 更新器读线上 metadata、将 202994017 字节增量应用到 2.3.26+12271429，重建结果与正式 APK 逐字节一致。已从两版 APK 核实新版引擎包含本机 Web 离线补丁。
- 本地 main 比发布提交多 `ee71398b4`（Web 离线用例接入 CI，电脑上该文件 5 项通过）、`d6e16c449`、`b7084e2d1`（原 fix/h18-model-load 已快进合入，分支及临时树已清理）。模型相关改动只做了代码检查与 git diff --check，**待 CI 验证**。本交接文档另有提交。没有推送任何发布后的改动。
- 本轮已更新 origin 和 upstream 分支引用，upstream/main 为 `2fd1604f8`。全分支、工作树、功能、符号、文件及用例检查见主仓忽略目录 `.build/h18-*.txt`。更早的迁移及原有工作树见 [h16 记录](h16-verification.md)。接续前重新查全部分支和工作树。保留他人的旧工作树。

## 1. 模型选择器首次报错，重载后正常，布局和交互不一致

- 用户记得报错大概是 3080 端口“异常结尾”，没有原文。尚未在设备确认具体异常。Flutter 的 `app/lib/state/models_state.dart` 让顶部和弹层共用 modelCatalogProvider。原生顶部用宿主目录，已开会话经 SessionActions.directory、新对话又单独加载。先查 `rememberHeaderCatalog`、`ChatModelSheetController` 和 `NewChatModelSheet`。
- 本地 main 的 `d6e16c449` 只对 models/catalog 的 EOF、连接重置等读中断在原登录重试一次，取消、鉴权失败和写操作不重放。`b7084e2d1` 通过 NativeChatSession.modelCatalogRevision 暴露 ready、凭据、适配器和模型配置变化，**尚未接入 UI**。SessionDirectoryTest、NativeChatSessionTest 已进入现有检查清单。下一步按登录合并并发读取，切主机、重连和上述事件使旧结果失效，保留显式重载。让测试主机延迟首个请求、模拟连接截断，实点新旧会话，核对请求数、恢复、实际发送及切主机。可复用 `.build/f26-hands/h16-host.py` 及测试成员。
- `fix/h18-model` 的 `a4353724e` 位于相邻工作树 `pocket-h18-model`。保存了单渠道筛选、搜索、动态双列卡、重名副标题、深度条和延迟收起，以及部分逻辑测试。**不能单独编译**，ModelPickerBody.kt 尚缺 PersonalModelFooter。补齐团队模式、上下文长度、图像支持、保存确认与错误态。更新 ChatModelSheetTest 的旧全组和错误横幅断言，验证重选收起、深度即时生效后延时收起、其他触摸取消收起、Bot 异步保存。
- `wip/h18-integration` 的 `2194f3067` 保留 ChatModelExtras.kt 类型、HttpWsCarrier 的同源路由调用、团队开关复用及三处弹层关闭逻辑和 Agent 路由接线。**缺 HostModelExtras 实现**，还依赖两个工作分支。按原版限制本机写入、校验登录与会话归属、版本和写后读回。禁用团队前重读、按历史确认，子代理不显示。补测陈旧响应、错误确认、切换主机和只读条件。
- 对照 `git show 147aa2cb0:app/lib/ui/chat/model_sheet.dart`，并看同目录 native_model_list.dart、personal_model_footer.dart，state/personal_model_window.dart、原版 NativeModelPicker.kt 和 app/test/chat/personal_*。计入 `615896f55`、`e86160dd0`、app/assets/engine/auth/windows.mjs、personal-context.mjs、AppAuthGuest、runtime/patches/dsh-api-settings-controller.diff 和打包的 Unified Router。对照 tooling/build-pocket.sh 的实际打包路径，核对补丁后的服务响应。旧 Flutter 平台视图已被移除，沿用 Kotlin 组件。

## 2. Agent 页面缺少渠道设置等入口

原版 agents_page.dart 在蜂群、运行中会话下方有「模型通道」及摘要。已有 `a96e3826e`、`aba1063ba`、`483e44794` 的管理逻辑，当前部分入口仅在登录和后端详情可用。复用 ModelRoutes 和实际 runtime/agent-host、bridge 下的 channels.js。

`fix/h18-agent-channels` 的 `23194edda` 位于相邻工作树 `pocket-h18-launch`。两个列表入口、摘要和后端详情已暂存为独立提交。AgentRoute 的 onChannels、channelEntry、onProviders 及 AgentSettings 的 onAllChannels、onProviders、hiveEntry 在 `2194f3067` 中。尚未组合编译，未补测试。补 AgentSettingsTest、AgentScreenTest、ModelRoutesTest，实测列表进入渠道设置、登录、切换与返回刷新，区分不支持和加载失败，验证仅 Agent、安全模式和 DSH 可用情况。

## 3. 小米 15 底边上滑回桌面卡住，没有窗口缩回动画

单独测快速回桌面、停留进最近任务、取消手势和返回应用。小米 15 系统版本、桌面和刷新率设置未知。测试机 Redmi K20 Pro、Android 17、Pixel 桌面、单档 60 Hz、手势导航，窗口和转场倍率 1.0。无原有 Pocket 包，本轮临时安装公开 2.3.27，从应用列表点 LauncherMist，欢迎页底边上滑，启动器记录 HOME 和 SpringAnimationRunner。日志只能证明系统执行了该路径，未证明动画流畅。临时安装和 UI 树已清理，保留充电常亮。

本机记录 `.build/h18-initial-wm.txt`、`.build/h18-initial-gesture.txt` 中窗口 23:58:14.396 失焦，14.529 目标 HOME，15.573 落定，15.614 才回调 pause，耗时 1 ms。尚无小米复现和修复。检查失焦到 pause 之间 ShellRefreshRate 的 350 ms 延迟重设窗口模式，比较 Flutter performance/refresh_rate.dart 的 700 ms、45 ms 连续两次阈值及 MainActivity。查视频壁纸 pause 同步释放、LauncherMist 别名和任务启动方式。用同一台高刷机同一入口对照系统、自动和最高刷新率，采集启动器及窗口帧时间再定因。不要用应用内页面动画替代桌面手势。

## 续接顺序

三个未完成分支均基于 `ee71398b4`，工作已提交留存，未合入 main。先在独立集成树组合上述三个提交并补缺失类型，再检查调用、回归、设备交互和发布说明。验收后合入本地 main、核对并清理已交付工作树。推送 main 会自动发版，勿为触发 CI 而推送。
