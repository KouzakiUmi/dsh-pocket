# 蜂群建群、任务与成员操作核对

参照 2.3.25 的 147aa2cb0（app/lib/ui/hive），目标为 2.3.27 开发版。范围包括 new_room_sheet、room_board、hive_ask、hive_model_sheet、hive_mode_badge、hive_doing 和 second_look_sheet，按功能复用原生模块并核对协议。

开工时复查全部分支、工作树与功能历史，主线基点为 36aa4651e。未发现主线外的 feature-hive 补丁。旧 pocket-hive-disable 树的 new_room_sheet 和 room_board 变更与 450d38901 的 patch-id 相同，已是主线祖先。沿用 c96a5081d、9f103b2f7 和 61925f4ac 的原生入口与请求，避免再实现一套连接和会话。

房间原有提问卡、任务列表拆至 HiveActionsUi，配套房间入口提交 3074699de，列表底部补回新增任务。手机只做轻量检查，重型验证交给 CI。未执行的操作与回归均待验证。
