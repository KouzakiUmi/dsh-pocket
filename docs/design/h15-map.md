# 蜂巢首页与地图对照表

对照 2.3.25 `147aa2cb0` 的 `app/lib/state/hive_state.dart` 和 `app/lib/ui/hive/`。开工主线为 `36aa4651e`。查过所有引用、提交祖先、工作树与回归。复用已合入的 `1898222d8` 布局与绘制、`d02f4603f` 首页、`101ddcc35` 成员操作、`450d38901` 停用规则。未合入分支没有独有的 native/feature-hive 代码。`8f7d78b05` 为旧交接材料。保留他人工作树和未提交修改。

## 对照时发现的缺口

- `hive_page.dart`、`hive_front.dart`、`hive_bits.dart` 和 `hive_timeline.dart`。现有首页只有一列和一个滑块。缺少三栏、最近一小时的事件分布、相对时间、任务事件筛选和逐项状态。
- `hive_state.dart`、`hive_map.dart`、`hive_layout.dart`、`native_hive_canvas.dart` 和 `hive_motion.dart`。现有图形布局可复用，首页未提供用户格、同群关系、发信双方和动画事件，单靠画布无法还原消息去向。
- `hive_panel.dart` 和 `hive_doing.dart`。已有模态面板占用触摸，无法再次选择同一格或换选。直连会话与群成员的权限操作、最近来往和任务详情需要重新接线。
- `hive_how.dart` 只在 `new_room_sheet.dart` 的分工方式选择中使用，随建群页核对。

手机只做轻量检查，重型验证交给 CI。实际操作与回归结果由主线集成时核对。

## 实现与核对

- `36e65f08a` 对齐消息与任务事件、跨机提问、同群关系，保留先前仅显示副本的合并路径。认领和完成按群、格、任务去重。步骤仍计入时间轴，列表只取其余最近 24 条。
- `55e7d8013` 恢复 960dp 三栏分界、窄屏横排房间卡、最近一小时 44 柱分布、点按与拖动、松手百倍播放、近末端吸附、前后台停表、非模态成员与设备面板、同格再次进入、权限与模型入口。地图只给直连活跃会话开私聊。非群权限切换由主线补 `HiveRoute` 和 `HiveWatchClient` 接口。消息沿既有网格路径流动，回退时清空，超过六条的突发更新不逐条重播。
- 复用聊天页 `ChatAgentMark`，设备徽标与设备名都能打开没有 Agent 的设备。选择跟随原主机和会话，避免会话排序改变后误入另一个会话。原版每设备最多画十格，更多可由设备面板进入。
- 原始对照 `app/test/hive/{hive_page,hive_model,hive_timeline,hive_idle_refresh,hive_map_perf}_test.dart`。新增 `HiveRouteTest.overviewKeepsPeerAsksRoomActivityAndPlaybackOnTheSameCells` 和 `HiveCanvasTest` 的面板切换、远端隔离、空设备、再次点选、下滑关闭、时间直方图、历史只读回归。已有 `pocket.yml` 通过 `tooling/check_native_results.py` 调用两类测试，无须新增作业。

## 待核验

手机只做轻量检查，重型验证交给 CI。实际点选需覆盖进入成员对话后返回原位、配对主机断线、跨机消息和群授权。仍需集成端核对从主聊天顶栏返回、群内私人发言跟随和通知前台抑制，以及真机上的动画节奏。主题另行处理。

## 集成复核

- `7cd895c5a` 接入 `HiveSeatPanel.Model` 与 `Mode`。首页待审批默认窄屏两条、宽屏一条，面板省略重复标题与第二个进入对话入口。标题可下拉关闭，内容滚动到顶后下滑同样关闭。
- `f55b89411` 对照 `room_live.dart` 复用房间侧 `HiveWorkTrace` 和 `roomSpan`，忙碌与等待分别计数。回放按记录的发生时刻复用同一快照，入群等不在动态列表中的变更仍会刷新。
- 主线实操发现同一个 Agent 跨群时会把另一个群的定向消息显示在当前成员面板。`2ed556614` 将房间、席位、主机和 Agent 绑定。动态收件人沿用该群的原始席位名，未绑定的席位不再借用其他会话所在的格。回归 `sameBackendInTwoRoomsNeverReceivesAnotherSeatsDirectedMessage` 覆盖同名记录、同席位 ID、两个会话与回放。
- 地图输入框支持键盘发送和按钮发送。失败保留原文，成功后清空。此项、直接点权限与模型、同一 Agent 多会话和设备计数均列入 `HiveCanvasTest` 或 `HiveRouteTest`。执行结果待 CI 验证。

## 入口与直连会话

- `142a6a651` 对照 `hive_entry.dart`。Agent 页面没有成员时隐藏卡片，主机切换页保留入口。优先显示有问题待答的群，无群时卡片显示引导，切换行显示设备、Agent 和忙碌数量。入口只读已有快照，不自行创建连接。
- `80ee1741a` 对照 `hive_panel.dart`。原先只对当前主机开放对话，现扩展到直连表内的其他设备。已加入直连表、会话、座位、Agent 与主机身份检查。普通邻居不能借用当前主机的同名会话。新增 `peerChatRequiresItsOwnDirectProfileAndNeverUsesLocalKey`，主机切换页和 Agent 页面由外层接线。
- `524a13cdf` 修正选中后再次点击仍读旧闭包的问题。集成侧第四轮 Android 实操日志报告 37 项通过，保留面板退出断言。后续新入口、跨机对话、会话活动标记和关闭动画时的消息显示仍需新一轮验证。手机只做轻量检查，重型验证交给 CI。
