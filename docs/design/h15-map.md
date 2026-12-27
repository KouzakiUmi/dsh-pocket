# 蜂巢首页与地图对照表

对照 2.3.25 `147aa2cb0` 的 `app/lib/state/hive_state.dart` 和 `app/lib/ui/hive/`。开工主线为 `36aa4651e`。查过所有引用、提交祖先、工作树与回归。复用已合入的 `1898222d8` 布局与绘制、`d02f4603f` 首页、`101ddcc35` 成员操作、`450d38901` 停用规则。未合入分支没有独有的 native/feature-hive 代码。`8f7d78b05` 为旧交接材料。保留他人工作树和未提交修改。

## 对照时发现的缺口

- `hive_page.dart`、`hive_front.dart`、`hive_bits.dart` 和 `hive_timeline.dart`。现有首页只有一列和一个滑块。缺少三栏、最近一小时的事件分布、相对时间、任务事件筛选和逐项状态。
- `hive_state.dart`、`hive_map.dart`、`hive_layout.dart`、`native_hive_canvas.dart` 和 `hive_motion.dart`。现有图形布局可复用，首页未提供用户格、同群关系、发信双方和动画事件，单靠画布无法还原消息去向。
- `hive_panel.dart` 和 `hive_doing.dart`。已有模态面板占用触摸，无法再次选择同一格或换选。直连会话与群成员的权限操作、最近来往和任务详情需要重新接线。
- `hive_how.dart` 只在 `new_room_sheet.dart` 的分工方式选择中使用，随建群页核对。

手机只做轻量检查，重型验证交给 CI。实际操作与回归结果由主线集成时核对。
