# 蜂群房间的交互核对

本轮按 2.3.25 的 Flutter 快照 `147aa2cb0` 核对。范围是房间、成员、消息、任务和实况的展开关系、附件与成果。主题外观另行处理。

## 已有实现和落点

开工基点为本地 `main` 的 `36aa4651e`。已查全部本地和远端引用、工作树与 `git log --all`。在该基点之外没有待移植的 `native/feature-hive` 分支提交。旧工作树 `pocket-hive-disable` 的禁用席位语义已由主线 `450d38901` 承接，保留其原工作树。原生入口沿用 `792c04bb7` 的侧栏、`8274b5de2` 的消息与文件、`9ea14addc` 的底栏、`35118c68c` 的直连成员校验和 `f26cd801a` 的位置恢复。旧底栏把对话整个替换成任务页，旧成员键长按调用另一张列表，无法在这些入口上直接复用原交互。

下表的 Flutter 文件位于 `app/lib/ui/hive`，另行标注的状态文件除外。原生文件位于 `native/feature-hive`。任务和审批组件由操作分工维护，路由由集成分工维护。

| Flutter 依据 | 原生入口和检查点 | 工作分支来源 | 已核实的本地 main 落点 |
| --- | --- | --- | --- |
| room_page.dart、room_board.dart | HiveRoomScreen、HiveRoomFrame，房间内保留对话和输入框，窄屏展开任务，宽度至少 960dp 时并排 360dp 任务板。任务、审批复用 HiveTaskBoard、HiveActionsUi | 3074699de、d908e8f16 | 0d0d7dca0、903facc18、df6e14c41、c4f7d7d8d |
| hive_recipient.dart、room_side.dart | HiveRecipientDial、HiveRoomSide，短点成员、长按 180ms、拖选、转盘停留、滑出取消，选项超过五项时保留当前席和更多入口。侧栏随手势移动，系统返回先关侧栏 | a97d7ae7f、630e311ed | e9e095d42、c6a8dc7d2 |
| room_page.dart、app/lib/state/hive_timeline.dart | HiveRoomTimeline，按时间稳定合并本房间、成员直聊和本地私聊。跨设备双方均按会话、主机和席位校验。问答显示来源和摘要，长文展开、长按复制，点击标题进入对应会话 | 4e3939d94 | c6a8dc7d2 |
| room_chronicle.dart、room_side.dart | HiveChronicle、HiveRoomSide，单独从房间记录生成进展、待决策、受阻和最近八组时间脉络。五分钟内同类事件成组，半小时以上间隔显示休止。成员可分别点模型、权限、定向发言 | 39838efac、6dbcd8f2b | b27ba9994 |
| room_dock.dart、room_live.dart、chat/dock/dock_stack.dart | HiveRoomDock，读取聊天共用的 chat_dock_folded，默认双卡叠放、上下划换卡，点击铺开，实况和任务只展开一个。保存每席最近两次动作，最后一个成员停止时仍能操作任务 | 62ebd2b6d、8b8c83141、1af35e9d6 | 77c76ab60、6d1f89f98、2bd9032d2 |
| hive_bits.dart 的 HiveInput、room_page.dart 的问题卡 | HiveRoomComposer、HiveTaskAnswer，键盘发送、最多五行、选择其他后改为自由回答。发送成功后保留收件人，路由只清空已投递的草稿与附件 | 143b6a8c7 | 419e98497、e91b91455 |
| room_made.dart、hive_files.dart | HiveFileUi、HiveFiles，消息图片预留尺寸、选择后显示缩略图，任务先列前三项，其余从更多打开，提供成果路径复制和读取失败重试。显示图片、Markdown、无零字节的源码文本及不可预览提示 | 4e3939d94、3b0dbf5f6、6b3e43d14 | c6a8dc7d2、547790246、dc670f209 |
| app/lib/state/hive_state.dart 的 HiveModel.of | 在 HiveRoomScreen 物化个人作答模式的席位标题，保留 Host 原值。宽屏标题在对话和任务板上方 | dc5f4dc5c | 3b2216b58 |
| room_page.dart 的 _enter、room_live.dart、room_side.dart | HiveRoomScreen 的 memberAction 为侧栏、成员、消息、实况和等待权限入口选择对话。只有来源主机有可用直连配置、在其自身房间内能唯一反查到会话时，才传递 nodeId 和对应会话给 onPeerChat | 76e23e3b6、e33c9fcc7 | dc670f209、1be6ecf79 |
| hive_timeline.dart | 该文件负责首页最近一小时的拖动和回放，见地图分工的 HiveHour。房间消息合并依据是状态层的同名文件 | 地图分工 | 16e74d284 |

## 操作路线

1. 从蜂群首页进入有任务且有人工作的房间。上下划叠卡切换前卡，轻点铺开。依次展开任务和实况，滚动到列表底部，再折叠。保持输入框有未发草稿，打开键盘重复操作。检查草稿和阅读位置不被重置。
2. 短按右上成员键，逐个检查成员聊天、休眠席管理、模式徽章、模型入口和 @。按住原键滑到正下方松手选最后一席，向左选大家，滑出圆盘取消，按住原地松手后再点选。超过四名可用成员时，选靠后成员后重开转盘，确认其仍在盘内。禁用席不能成为新目标。
3. 正文左滑或点标题进入详情，右滑或系统返回关闭详情。在详情检查完成项、等待处理、受阻、成员发言与任务数、工作目录、全部成果和时间脉络。展开更早记录，确认成员私聊不计入房间发言统计。
4. 发送定向消息后再发送一条，确认目标保留。通过转盘选大家或点击当前收件人清除选择。检查仅附件发送、超限、失败保留草稿，以及切换房间后旧回调不串入新房间。
5. 点击问答和成员消息标题，检查引用来源、跨设备收发双方及时间。长按复制正文，点开长文再收回。完成任务带四个文件时，点 `+1` 查看第四项，检查复制路径、重试、源码或图片预览。远端成果只提示文件在其他设备。
6. 有 71 项任务和 7 名在忙成员时，打开键盘，滚到最后一个任务和最后一名成员。让全部成员停止工作，确认仍能合起任务板并继续输入。
7. 准备两个直接连接且会话键相同的设备。先只暴露网状邻居信息，确认成员不会误开本机会话。为目标机补齐直连配置与所属房间，依次从成员名、消息标题、实况和等待提示进入。断开对方直连或把目标会话移到另一房间，确认原入口不能再跳转。

## 验证边界

手机只做轻量检查，重型验证交给 CI。回归通过已有 `HiveRoomScreenTest`、`HiveSeatScreenTest`、`HiveRoomModelTest`、`HiveWatchClientTest` 和 `NativeChatDeviceTest` 进入 `.github/workflows/pocket.yml` 与 `tooling/check_native_results.py`。房间分工没有单独启动 Gradle 或 ADB。

Windows 集成端第二轮模拟器日志 `f26-h15-pass2.log` 显示 25 项通过，覆盖长按拖动和原地松手再点。第三轮 `f26-h15-pass3.log` 中房间七项及席位十七项没有失败，全组 32 项有一项地图二次点选失败，由地图分工跟进。第四轮 `f26-h15-pass4.log` 全组 37 项通过，房间九项覆盖长列表与第四项成果操作。后续新增个人作答标题、点预览不删除附件和跨主机同名会话测试，须以新一轮日志为准。上述记录不代表真实多设备主机、真实授权写入、系统照片选择器或发布包已经验证。CI 结果和最终主线提交由集成记录补充。
