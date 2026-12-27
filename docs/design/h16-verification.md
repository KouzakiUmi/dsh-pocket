# 2.3.27 开发版交互复核

接续 [上一轮记录](h15-verification.md)。本轮从本地 main 的 `6474da5ad` 开始，参照 `147aa2cb0432c69e678ed608d8173fd7db259c33` 中 2.3.25 实际使用的 Flutter 代码。只核对功能和交互，主题留待后续。手机只做轻量检查，重型验证交给 CI。

## 代码来源和落点

开工前已列出所有分支和工作树并更新 origin、upstream 两个远端的分支引用。origin/main 是 afba3f7bc，upstream/main 是 2fd1604f8。两个项目的主线已经分叉，没有整线合并。按功能、调用符号、文件及测试查过所有引用。原有 8 个工作树中，旧 pocket-hive-disable 的 20 个文件与 450d38901 相同，另两份 rooms.js 和 agent-rooms.test.mjs 与 9ba3ad97e 相同，两次提交都已在 main。保留该树和旧发布树的原有修改及日志。

| 2.3.25 参照 | 本地 main 接线和行为 | 来源与落点 |
| --- | --- | --- |
| ui/hive/hive_panel.dart、room_page.dart、state/agent_backend_state.dart | HiveRoute → NativeConversations → ChatHostModel / AgentRoute。点未建会话的席位可发起私聊，长按保留管理。休眠成员只读预览，发送才恢复原会话。新建、历史和主机切换使用各自的会话标识。 | 9bef0dded → a5efd1b54，4cd6c9543 |
| ui/hive/room_side.dart、room_board.dart、room_page.dart | 已有房间可给暂时离线的成员留言或分配任务。HiveWatchClient 回放握手期间先到的 open、close、ack。即时审批和配置仍校验直连状态。 | 4e4b361ce → 73826b5eb，4519278b3 → 70d0b9510 |
| ui/hive/hive_panel.dart、房间视图与私聊记录 | 通知或读端断线时选择实际持有房间的直连主机。核对开场记录和定向席位，避免覆盖另一份草稿。附件与授权不跨主机复用。私聊只保留在本次登录的内存里。 | b3785996d → 074aba0ae，b2c32b851 → d06b129e9，4cd6c9543 |
| ui/chat/chat_list.dart、chat_list_follow.dart | ChatScreen 按日志游标预取历史，跳到指定回复期间不竞争翻页。ChatTimeline 在拖动和惯性滑动结束后定位消息和像素偏移。手指按下中止自动跟随。流式回复出现 Markdown 后，保留已分段的完整纯文本。 | 48fcdfbd2 → 3316338e9，a58ce5a8c 和 9d5477b68 → 311024f23，86d679587 → 51d33341e，5586f84ee → 0fb2e260d，4cd6c9543 |
| ui/web/web_handle.dart、web_back.dart、web_home.dart、web_view_page.dart | WebHomeRoute 通过 RemoteHostPicker 打开主机选择。独立页面共用网页布局与返回处理。WebHomeTransfer 仅在同次登录消耗明确的全页请求。中继沿用自身的入口。调整 IME、横竖屏和旧版内核的弹窗边界。 | abda10c12 → f6b65433b，b1c921795 → 2117f08fd，36d1c6e2f 和 e58d0df43 → 7340ef123，3ff16a9de → 5d1b6be92，4cd6c9543 |
| WebView 实际 DOM 回归 | Android 11 WebView 83 不识别部分 CSS 选择器及 inset。调试时测到三个布局的坐标全为 8，随后显式设置四边，并为旧内核区分模态层和菜单。 | a7fff5741 → 97a8f831f，cf83d98f5 → d67af5a16，e1053b8fb → a983ab192 |

## 手工操作

- 无 root 的 Redmi K20 Pro 上只装独立 smoke 包。测试主机在 Windows 本机，通过 USB 回环连接。手机开启充电保持唤醒。没有使用真实模型账号或正式应用数据。
- 第一轮在 Alpha report 的长回复停在 20.23 段。进入系统最近任务，确认启动器状态为 Overview，点卡片回来。再从会话抽屉进入设置并系统返回。三次该段的顶边均为 327 px。这项观察发生在本轮改动前，只说明这条路径没有跳行，无法据此评价系统动画帧率。
- 用正式 AgentHub 加测试成员的 PhoneReview 群，重启主机后点 Leo，修复前显示“对话有变化”。修复后打开已休眠会话，服务不支持预览时没有擅自创建或唤醒。主动发送后恢复 claude/s1。首次验证漏掉消息时间时，群里只剩回复。修复后确认原提示和回复各显示一次，私聊方向正确，点回复回到原会话，系统返回仍是同一群。
- 在隔离的 0.3.0-rc.4 网页前端、WebView 158、测试入口调用真实 WebHome。点击侧栏下方“更多”可见设置、意见反馈和登录。进入设置后旋转，转回仍在设置。创建 PocketWeb16，输入未发送的 PocketDraft16，展开菜单，两次返回依次收起菜单和侧栏，工作区及草稿保留。首次试点时有一次未观察到展开，之后原位置多次单击可以展开。未登录真实账号。独立入口不覆盖正式应用完整的登录和主机切换流程。

- 横屏输入时，输入框可见而发送按钮被键盘遮住，旧版实测发送按钮在 y=379–464。34bdbe3f5 在紧凑布局中只调整新对话输入卡片所属的滚动区域。再次实测按钮到 y=275–396，完整露出，切回竖屏仍保留 KeepWeb16。WebHomePageTest 同时验证已有会话的滚动区域不被改写。

普通测试包更新到 34bdbe3f5 对应代码后又走了一遍 Alpha report，手势进入最近任务并点回应用，再从抽屉进入设置并按系统返回。相同段落三次顶边均为 345 px。两轮手势滚动距离略有不同，分别按各自起点比较。两次操作都确认进入系统 Overview，没有测量系统启动器完整动画的帧时间。

已卸载本轮安装的独立包，移除 USB 回环端口和测试机临时文件，停止本轮启动的两个测试服务与 Windows 模拟器，移除临时网页登录令牌。手机旋转恢复原值 lock 0，继续按要求充电常亮。

## Windows 验证

- 原生模块单测共 1779 项，1777 项通过，2 项跳过。跳过项是 VoiceEngineModelTest 的 cacheLinkCannotRedirectWritesOrDeletionOutsideGuest 和 ManagedDshTest 的 shellFixtureReusesTheTrackedProcessAndRefusesReplacementWithoutConsent。tooling/check_native_results.py unit 返回 0。
- Android 11 模拟器 DshParity26，共 157 项去重后的交互检查通过。ChatTimelineTest 和 ChatScreenTest 共 68 项、feature-hive 53 项、AgentActivityScreenTest 11 项、WebHomePageTest 13 项、指定 smoke 用例 12 项。涵盖原有成员、未创建会话的 DSH 成员、回到房间与侧栏、设置搜索和主机选择。测试沿用现有 CI 中对应的类。检查日志位于本机 .build/f26-h16-{chat5,hive4,agent4,web6,smoke4}.log。
- 首轮高屏模拟器的三条短消息测试无法滚到指定下标。限定测试可视区域后检查消息键及 16 px 偏移。发送后的测试目录仍把新会话标作空白，修正主机模拟后，侧栏选中断言通过。双 Node 测试曾在离线消息重放时超时，修复握手后通过。网页布局测试曾报 8 px 的错误边界，修复后 13 项全部通过。
- app/android 使用 nativeCheck 的 ARM64 调试代码与 Android 测试代码编译完成。选定的 140 项单测通过，含启动 Activity 配置回归。该配置由系统处理主题、语言、字体及密度更改，横竖屏和键盘变动由正在显示的 Activity 处理。
- 本轮只合入本地 main。已逐树核对状态、祖先、等价补丁、忽略文件及独有提交，清理 fix/h16-hive、fix/h16-web、fix/h16-timeline 及其临时工作树。无推送，无发布。

## 后续验收

本轮集成负责人继续跟进真实配对电脑、跨网切换、SSH 长时间后台与登录恢复、真实模型回复、系统任务切换时的动画帧率及其余页面的逐项实机验收。长列表预取按当前可见行平均高度估计距顶距离，行高差异很大时与 Flutter 的 800 dp 阈值会有偏差。本轮未覆盖所有设备、主题或插件。完整 CI、Linux 专用用例和正式签名包验证均待 CI 验证。
