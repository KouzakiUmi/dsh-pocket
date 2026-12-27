# 蜂群直连和中继核对

以 2.3.25 提交 `147aa2cb0` 为准。`683b3a0b2` 已提供多台电脑的连接和房间共享，后续补齐退出页面后的保活、断线恢复和跨设备操作分流。

| Flutter 依据 | Android 落点 | 核查条件 |
| --- | --- | --- |
| `app/lib/state/hive_state.dart` 的 `_hiveSources`、`_hiveViewProvider` | `HostHive.kt`、`HiveNetwork.kt` | 关闭互通仍显示当前登录的远端和手机，两者各用独立订阅。开启后连接其他已配对电脑并跟踪配对变更。前台恢复时按订阅进度刷新所有直连。 |
| 同文件的 `_relayNeed`、`_HiveRelay`，原版 `hive_relay_keep_alive_test.dart` | `96170b90c`、`HiveNetworkTest`、`HiveRouteTest` | 跨设备房间有忙碌、等待、未完成任务，或跨主机提问仍在处理时，退出页面保留同一连接。交接空档最多 15 秒，暂停或结束后释放。已登录配对电脑时仍按原版保留电脑与手机的基础连接。 |
| `packages/dsh_client/lib/src/hive/node.dart` 的 `_reroute`、`_takeData`、`_doneWith` | `5c211726f`、`HiveMeshTest` | 临时断线不会生成订阅结束帧。重新直连或改道时分开记录已收到和已确认的位置。只转发成员在线状态、房间、协作对话和定向消息，私人会话流保持隔离。 |
| `app/lib/ui/hive/hive_panel.dart` 的 `_say`、`_cell` 和 `hive_model_sheet.dart` 的 `hiveModelTarget` | `57b31f903`、`HiveMapActions.kt`、`HiveRoute.kt`、`HiveWatchClientTest` | 首次发言由成员的直连主机建房，不把当前主机路径带到另一台电脑。已有房间使用持有副本的直连主机并指定席位。模式随房间，模型随成员会话。换登录或丢失席位后旧操作失效。 |

## 首次跨设备建房

两个直连各自发布了成员，此时发起建房的主机仍可能没有收到另一端的成员列表。`runtime/agent-host/lib/agents/neighbours.js` 在 `#told` 收到对方的 `here` 后才加入名单，`rooms.js` 的 `open` 会在创建前拒绝未知成员。原 `HiveBridgeTest` 偶发 `pick agents that can be reached`，同一时序也会影响实际新建房间。

`0573ee8f1` 分开校验传输节点与房间主机标识，等发起主机确认收到目标成员的名单后才发送一次建房请求。已经同步的订阅重连时，发布端返回的最新位置与已确认位置一致即可继续，不等待新消息。连接失效时中断等待，不会重试写入。对应测试为 `HiveBridgeTest`、`HiveWatchClientTest` 和 `HiveMeshTest`。

## 操作复核

1. 当前登录手机，选一台已配对电脑上的成员，从地图直接发送首次消息。检查电脑端只新增一个房间。再从地图向该席位发言，确认没有第二个房间。
2. 让手机持有相同房间的副本。选择远端成员打开模型，再打开模式。分别确认远端成员的会话和房间的指定席位发生变更。
3. 跨端任务等待处理时退出蜂群，完成后确认收到另一端的结果。中途切换网络并恢复，检查消息和进度连续、已关闭订阅没有再次出现。
4. 登录配对电脑，关闭设备互通，确认本机和当前电脑仍可选，其他已配对电脑不再接入，不能混选跨设备席位。

手机只做轻量检查，重型验证交给 CI。新增测试由现有 `pocket.yml` 和 `tooling/check_native_results.py` 收集，新增回归与真实配对硬件操作均待验证。主题不在本次改动范围。
