# 蜂群建群、任务与成员操作核对

参照 2.3.25 的 147aa2cb0（app/lib/ui/hive），目标为 2.3.27 开发版。范围包括 new_room_sheet、room_board、hive_ask、hive_model_sheet、hive_mode_badge、hive_doing 和 second_look_sheet，按功能复用原生模块并核对协议。

开工时复查全部分支、工作树与功能历史，主线基点为 36aa4651e。未发现主线外的 feature-hive 补丁。旧 pocket-hive-disable 树的 new_room_sheet 和 room_board 变更与 450d38901 的 patch-id 相同，已是主线祖先。沿用 c96a5081d、9f103b2f7 和 61925f4ac 的原生入口与请求，避免再实现一套连接和会话。

## 页面与操作

| 2.3.25 参照 | 原生入口和检查项 |
| --- | --- |
| new_room_sheet、hive_how | HiveWorkSheet、HiveHow。先写目标，选分工或各想各的，再按设备选择成员。默认取可用人数最多的设备前三位，同数取后者。成员顺序决定发起设备和默认起步者。分工可指定多人同时开始，保留至少一人。各想各的支持单人，提交时不传 first。目录使用壳层的工作区选择器。 |
| hive_mode_badge | HiveSeatControls、HiveSeats。建群和成员管理共用权限底板，显示当前权限、手机 Codex 说明及主机代管审批提示。仅首位属于本机直连时，本机 DSH 才可选择完全权限。旧的 DSH 完全权限不会在下一个房间生效。已保存的其他跳过审批选项仍需对本房间确认。 |
| hive_model_sheet | HiveSeatSheet、HiveSeatClient。成员列表的模型和权限打开各自的面板，查询模型不会附着聊天。只使用同主机、房间、席位、Agent 和唯一会话键。AGY 渠道目录与会话能力取交集，渠道或网关路径改变时提示重启。写入前复查，写后读回。刷新已确认目标值时无需重发。 |
| room_board | HiveTaskBoard、HiveRoomDock。按房间记录的顺序展示任务，点一行展开步骤、依赖、详细内容和耗时。空闲且可用的席位才能直接接手开放任务。给执行中任务补充说明会使用 roomAbout 并定向给执行人。列表尾部直接新建任务。待回答的任务支持选项和自填。 |
| hive_ask | HiveActionsUi、HiveSeatClient。首页和房间仅展开前两条，更多可展开再收起。成员入口、一次允许、拒绝并说明原因、自填答案和额外选项均保留。批量只取明确标记的一次许可，问答、永久规则与已处理项不参与。类似操作的授权范围复用 ChatAllowLabel。 |
| hive_doing | HiveMapActions 的 hiveNowText。实况、地图和任务板共用聊天工具动词、路径末段、重试次数和等待分钟数。时间使用房间已有生命周期时钟。 |
| second_look_sheet | 复核 feature-chat 的 secondLookAgents 和 SecondLookSheet 及 feature-agent 调用。已具备首项预选、排除自身和停用或缺少登录的成员、多选、可选关注点、确认及返回。复用原生 ChatReplyActionsTest、ChatTimelineTest 及 AgentScreenTest。 |

## 协议与边界

- 对照 app/lib/state/hive_state.dart、agent_settings_state.dart、agent_backend_state.dart，packages/dsh_client/lib/src/hive_watch.dart 和 runtime/bridge/dsh-go-bridge/lib/agents 下的 commands.js、rooms.js、peer-defaults.js、asks.js。
- HivePreferences 在当前直连主机读完 agent_defaults 后再写 peer-defaults。未学习过目录时，只保留 Flutter 允许预设的后端字段。仅当已保存 agent_disabled 时发送 hive-availability.initial。两种旧主机能力分别容错，取消或主机切换后不会继续下发。
- HiveRoomSetup.forHost 保留选人顺序。实际下发客户端按自身设备标识拼接异地地址、权限与起步者。活动设备不是发起设备且在群内时才为它加 folders 覆盖。没有认证凭据的邻居不读取其它主机的本地偏好。
- HiveTaskAction 发送前复查房间所属设备、当前任务版本、受理状态和目标成员。任何失败保留可重试入口，不自动重发。room-seat-mode 仅在主机明确返回不支持时才尝试同一会话的 mode。若原问题仍存在，再按它提供的一次允许选项回答。网络故障不触发第二次写入。

## 操作路径与验证

1. 蜂群首页打开建群，切换两种分配方式，删到单人再加人，多选起步者，取消和确认权限变更，切换工作区并创建。跨设备时核对发起端日志中的 agents、first、modes、cwd 和 folders。
2. 打开房间，展开折叠的实况和任务卡。点任务看步骤，切换另一行只保留一行详情。分配给空闲者，向正在执行的人补充说明，回到列表底部新增任务，检查三类请求的 room、task、to 和 text。
3. 从成员列表打开权限，选当前项返回，切换权限遇到失败留在面板重试。再开模型并刷新或切换。无会话成员显示休眠提示，仍可给它定向添加工作。发送后收件人保持，主动点清除后恢复全员。
4. 在多个待处理项中展开更多，打开对应私聊，取消一次房间授权，填写拒绝理由。批量允许一次后，独立问题仍可自填。确认没有重复写入或更改其他成员权限。
5. 主聊天或外部 Agent 的最新空闲回复打开二次审阅，切换成员，填写关注点，先取消，再确认。确认前不提交发言。

手机只做轻量检查，重型验证交给 CI。测试入口在 tooling/check_native_results.py，包含 HiveRoomModelTest、HiveSeatControlsTest、HiveSeatClientTest、HiveSeatScreenTest 等。各操作路径需区分模拟器桩主机、实际桥接和真机。跨机配置映射的单元覆盖不等于已操作过两台实机。发布说明、合入本地主线及最新设备验证由集成负责人统一核对。

### 阶段核对

- 原生房间提问与任务列表从 HiveRoomScreen 移出，1abb1077d 配对 3074699de。任务板 e6db1b4b4、成员独立面板 b0f3ee1ab、主机同步 fa7a40bed 与目录分配 126ca1349 已在本地 main 可追溯。b80bc5bf9 复用已存在的 945e6d31f 审批范围文案，其它模块的调用由集成负责人接线。
- 集成方 Windows 的 feature-hive 测试报告显示 HiveRoomModelTest 14 项、HiveSeatClientTest 8 项、HiveSeatControlsTest 8 项失败数均为零。模拟器 f26-h15-pass4.log 显示当次 37 项通过，其中 HiveSeatScreenTest 17 项。该轮不含之后两条独立面板用例，不能将它视作最终版本的完整验证。后续结果以集成记录为准，未运行的 CI 验证仍待完成。
