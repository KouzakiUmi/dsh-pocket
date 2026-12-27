# 2.3.27 开发中 · 蜂群、导航和网页版核对

基准为 2.3.25 的 Flutter 快照 `147aa2cb0432c69e678ed608d8173fd7db259c33`。本轮从本地 `main` 的 `36aa4651e` 接续，目标为功能与交互。主题另行处理。手机只做轻量检查，重型验证交给 CI。

## 来源核实

开始时列出全部分支和工作树，刷新 origin 与 upstream，检查所有引用的功能、符号、文件及测试历史。原始列单保存在本机忽略目录 `.build/h15-*`。后续菜单核对再次刷新两个远端。本轮没有合并已分叉的其他上游主线，也没有改动 Flutter 参考树。

- `origin/feature/native-hive-handoff` 的 `8f7d78b05` 记录旧版读取开关，未发现缺失的 feature-hive 实现。旧树 `pocket-hive-disable` 中的建群和任务板改动与主线祖先 `450d38901` 等价，保留原树。旧树 `pocket-release-220` 的修改未动。
- 前三组开发分支的末提交为 `bd3f9a87c`、`39c6b06a4`、`7c0633d65`，均已包含在 `0d4633e3a`。成员、消息、跨主机接线、菜单接收回调及真机发现的草稿问题在 `683b3a0b2`。设置分支 `d0023952c` 在 `1f1ce5b73`，直连审批分支 `fb28c8fc1` 在 `487447044`。保活、回执和重连分支 `3e99b6ef4` 在 `4d11d29b9`，其中 `3a5003a3c` 修正同一时间两个订阅在各自锁内推送快照导致卡死。
- [设置层级](h15-menu.md)、[地图和入口](h15-map.md)、[房间](h15-room.md)、[成员操作](h15-actions.md)、[跨主机连接](h15-life.md)、[网页版](h15-web.md) 记录具体旧逻辑、落点和早期测试。以下记录区分代码核对和实际操作。

## Flutter 蜂群页面清单

路径相对 `app/lib/ui/hive`，原生入口默认在 `native/feature-hive`。同组的各个 Dart 文件共用同一条用户路径。

| 2.3.25 文件 | 原生落点 | 核对重点 |
| --- | --- | --- |
| hive_page、hive_front、hive_entry、hive_key | HiveRoute、HiveHome、HiveEntry、NativeConversations、SessionHeaderActions | 入口、返回房间、主页、主聊天及独立成员会话 |
| hive_layout、hive_map、native_hive_canvas、hive_motion | HiveCanvasLayout、HiveCanvas、HiveCanvasMotion、HiveHour | 地图位置、点选、回放、实时、停用动画、隐藏时停止更新 |
| hive_panel、hive_bits、hive_doing | HiveMapPanel、HiveMapActions、HiveOverview、HiveActive | 当前席位、最近行为、跨机发送及模型选择 |
| hive_ask、hive_model_sheet、hive_mode_badge | HiveActionsUi、HiveSeatControls、HiveSeats、HiveSeatClient | 请求归属、一次允许、问答、模式确认、模型回读 |
| new_room_sheet、hive_how | HiveWorkSheet、HiveHow | 目标、工作区、成员顺序、两种协作方式及启动成员 |
| room_page、room_side、room_board | HiveRoomScreen、HiveRoomSide、HiveTaskBoard、HiveRoomModel | 侧滑、成员、暂停、任务、指派和追问 |
| room_live、room_made、room_chronicle | HiveRoomCard、HiveChronicle、HiveRoomSide | 折叠实况、成果、历史和成员归属 |
| room_dock、hive_recipient、hive_files、hive_timeline | HiveRoomDock、HiveRecipientDial、HiveFiles、HiveFileUi、HiveRoomTimeline | 长按定向、编辑、附件、返回时恢复草稿与滚动位置 |
| second_look_sheet | feature-chat 和 feature-agent 中已有的 SecondLookSheet | 排除自己的会话、选择复核者及补充说明。未调用外部计费模型 |

状态层另对照 `app/lib/state/hive_state.dart`、`packages/dsh_client/lib/src/hive_watch.dart` 及实际 JS 桥。HostHive 和 HiveNetwork 维持直连，HiveMesh 接续允许转发的订阅。读取资格和主会话发送路径独立。

## 手动操作记录

- Windows 上的 Android 11 模拟器使用隔离工作区和项目中的 Agent 桥。进入地图、切换两名成员、拖动到历史后回到实时、建群、取消高权限、选择工作区、长按定向、添加任务、侧滑、打开成员再返回。复测了同一 Agent 多个房间时的发言串房。
- 无 root 的 Redmi K20 Pro 只安装独立 smoke 测试包，使用 USB 回环访问 Windows 上的测试环境。建群 PhoneReview、长按选 Leo、输入 DraftBack、进成员会话后系统返回，收件人与草稿同时保留。模型切换从 Model One 到 Model Two 且重新读取一致。模型提供者和普通聊天记录为测试数据。
- 手机冷启动设置按系统返回到应用内登录入口。已登录时从侧栏「全部功能」滚到底部，打开「全部设置」后收起搜索，再从设置回到列表原位置。底边进入系统最近任务并恢复原页面，尚无足够证据认定各机型动画表现达标。
- 网页验证采用官方 `@deepseek-ai/dsh@0.3.0-rc.4`、项目桥、空白配置与限制在回环的 Windows 服务。用临时测试入口调用实际 WebHome 与 PluginWebHost，未连接个人账号。前端入口和样式能返回 200 时仍能出现白屏。补回 Flutter 的 #root 定位后聊天区可见，但「更多」菜单的滚动区仍为零，WebView 的 100dvh 读数为 0。修正布局参数后 100dvh 和实际可见高度均为 794.91 CSS 像素。三行完整显示，设置可打开并返回侧栏。无默认网络时，用官方连接恢复配置后误报消失，首次说明及登录选择正常显示。
- 网页修复包括 `256319af6`、`c66cec83a`、`d8757cd26`、`cee26d5f5`、`f8a1c578f` 和 `afe52a471`。重测使用 rtbuild.py 实际生成的 0.3.0-rc.4 启动配置，桥路径换成 Windows 目录。测试环境用网页目录选择器代替 Windows 主机弹框。真机新建并打开 PocketReview13、输入 PocketDraft、收起键盘、展开侧栏的「更多」。第一次返回只收起菜单，第二次回到编辑器，工作区和草稿均保留。另已点开「设置」并返回、「意见反馈」和「登录」。反馈由测试入口截获外部浏览器请求，未打开外部表单。登录未使用真实账号。模式菜单展开五项，已切换至聊天模式。
- 拍摄的本机证据保存在忽略目录 `.build/f26-hands`。主要文件为 `h15-ph-b6return.png`、`h15-ph-b7featuresback3.png`、`h15-ph-web-more72.png`、`h15-ph-web-finalmenu13.png` 和 `h15-ph-web-back13.png`。测试结束后移除本轮临时应用和反向端口，保留用户要求的插电常亮设置。

## 验证范围和未结项

- Windows 上的 native 全模块验证记录为 `.build/h15-final.log`。单元报告共 1761 项，通过 1759 项，失败 0，跳过 2 项，分别是 VoiceEngineModelTest 的缓存链接与 ManagedDshTest 的 shell 进程复用。单元清单检查通过，新增 HiveNetworkTest 和 HiveMeshTest 已列入 tooling/check_native_results.py。
- Windows 模拟器第 13 轮覆盖 feature-hive 49 项、选定的 smoke 11 项、WebHomePageTest 7 项、AgentActivityScreenTest 11 项及 RelayWebPageTest 2 项，共 80 项。末轮重跑 WebHomePageTest 和 3 项双主机用例也通过，未重复计数。第 10 轮发生过双主机建房失败和并发卡死，均已定位并复测。实际配对电脑与跨网链路尚未验证。
- Windows Android 主工程 nativeCheck 的 ARM64 调试 Kotlin 和设备测试代码编译成功，筛选的 139 项主应用单元测试通过。运行时 test_pocket_inputs.py 通过 5 项。正式包尚未安装验收，CI 以及完整引擎升级、真实 SSH 登录、真实模型与网页传输仍待验证。未声明全部页面一致，也未发布。主题、长会话滚动和系统任务切换帧率继续跟踪。
- 已检查本轮七个临时工作树及其提交归属。fix/h15-actions、room、map、menu、asks、life 和 web 都没有主线外的独有改动，已移除。保留开工前的八个工作树。集成负责人继续负责待验证项目。远端 origin/main 为 `afba3f7bc`，upstream/main 为 `2fd1604f8`，本轮无推送。
