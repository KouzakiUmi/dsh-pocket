# Android 完全原生迁移清单

正式版基线为 [2.3.15+12230540](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.15%2B12230540)（`1d317f54`）。原生读取按需启用，真机验收和默认启用仍待决定。详见[覆盖范围](native-session-coverage.md)及[同一应用验收步骤](native-session-in-app.md)。

**正式版已接入**　原生读取支持本机和合格的远程连接、后台静默与恢复、实时速度样本和助手显示信息。Kotlin 负责原生连接的上翻请求、连续性校验和相邻历史前插。主列表复用原生消息分组，阅读器使用窗口内的临时编号定位同文回复。原生读取下，分叉和伙伴屏幕回执查询复用当前注册，命令回执按页合并。重试与停止按已加载日志中的请求 ID 查询回显。

**2.3.11**　[合并原生草稿](native-session-coverage.md#原生草稿与持久行去重)时复用时间线已有的消息和工具索引。Kotlin 与 Dart 对空白回复的行键归属和最终答案标记使用相同规则。

**开发分支**　[只读行窗口](native-session-coverage.md#只读行窗口)按需组装最近的聊天行。Dart 仍从 `sync` 维护完整时间线和列表行键，Flutter 负责主列表渲染。

**2.3.15 聊天阅读**

- [主列表](../../app/lib/ui/chat/chat_list.dart)补历史和跳到指定回合时共用[行定位逻辑](../../app/lib/ui/chat/chat_list_layout.dart)。补齐回合信息会让工具调用重新折叠。当屏幕里只有历史消息时，以仍可见的第一条历史消息为锚点，在同一次布局中补偿偏移。主列表和滚动仍由 Flutter 管理。
- DSH 和 Agent 聊天共用[滚动视口](../../app/lib/ui/chat/chat_list_follow.dart)，保留各自的行构建和缓存。Android 正文等控件回报高度后，列表用变更前后都可见或仍在缓存的消息校正位置。同一帧多条测量合并处理，贴底时继续跟随，拖动中不调用跳转。新增[平台通道回归](../../app/test/chat/native_message_body_test.dart)覆盖历史段和进行中的回合。
- 一条回复跨越多屏时，列表会在[回复内部](../../app/lib/ui/chat/chat_list_layout.dart)定位顶部可见的原生段落。上下两处内容同帧改变高度、补页同时到达、代码块或图片切换到错误提示并重试时，都用布局前后的段落位置校正滚动。目标段落已卸载时按所在行的位置处理。
- [原生图片](../../app/lib/ui/chat/render/native_message_image.dart)首次加载时，带宽高提示的占位和初始预览使用相同的可用宽度和比例，高度上限为 480 个逻辑像素。图片滚出屏幕后重新创建时，等待下载的占位和原生视图的初始高度都可复用上次测量结果。缓存保留最近 256 个尺寸，按来源和显示宽高限制区分，连接客户端变化时清空。内嵌图片用临时标识查尺寸，行内表情保持原有大小。图片仍按当前来源重新读取。
- [Android 阅读器](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeChatReader.kt)清空无结果的搜索时，按消息身份和行内偏移恢复搜索前的位置。原消息已离开窗口时定位到邻近行的起点。有匹配时仍保留当前命中位置，原先贴底时继续跟随末尾。
- Android 8 的聊天预览与分享图片共用 [EXIF 方向变换](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/media/ExifTransform.kt)，按转正后的宽高计算缩采样和显示比例。Android 9 及以上仍使用系统图片解码器。
- 图片和代码块按钮共用[触摸处理](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/MessagePress.kt)。手指按住期间刷新内容，旧点击不能操作新内容。松手后按 Android 点击队列的顺序清理按压状态。TalkBack 和键盘激活直接使用当前内容，即使前一次触摸还在等待处理。
- [双配置测试](../../.github/workflows/pocket.yml)覆盖补页、跳转、键盘变化和顶部边界。[设备测试](../../native/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/MessageTouchActivity.kt)让 Android 滚动容器接管从图片和代码复制按钮开始的拖动，检查子控件收到取消事件且没有触发点击。另有照片旋转与镜像、按下后刷新与无障碍点击用例。设备测试待执行，Flutter 主列表与原生控件之间的手势交接仍需按[同机验收步骤](native-session-in-app.md)核对。

**2.3.15 聊天输入区与 Agent**

- [聊天加号菜单](../../app/lib/ui/chat/widgets/plus_panel.dart)在 Android 的 DSH 和 Agent 聊天中使用[原生网格](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativePlusGrid.kt)。内置入口按连接能力显示，DSH 可另列最多八个插件工具。跨端只传显示信息、版本和位置。等值重建和主题、字号调整保留当前操作版本，插件被替换或操作内容改变后旧点击失效。按钮内的竖向拖动超过系统阈值后取消点击。弹层滚动、会话设置、插件执行、文件选取和草稿归属仍由 Flutter 与 Dart 管理。原生加载失败可在弹层内重试或取消。
- 参考上游 DSH Go 提交 8529e7e5 的运行状态修复（历史出处，上游仓库已删除），外部 Agent 在长记录裁剪、重新连接或休眠恢复后，以当前主回合与实时事件确定运行状态。保留停止按钮及对应的主回合标识，子任务结束不会覆盖它。
- Pi 的自动压缩改用会话压缩状态显示。若摘要因达到输出上限被截断，在同一会话请求一次短摘要，确认完成后再接续中断的工作。已完成的回答、原始输入和附件不会再发送。会话关闭或只显示缓存时结束压缩忙态。单次压缩等候最多五分钟，超时时断开该进程，保留会话供重新打开。手动发送 `/compact` 也会请求短摘要，自带参数时按原指令处理。
- 蜂群房间任务及成员间委派遇到连接重置、超时和临时服务错误时，宿主在原会话中最多重试两次，分别等待 0.5 秒和 1.5 秒。成员状态显示重试进度。DSH 没有返回文字说明时也会按传输错误码判断，明确的套餐耗尽不会按临时限流重试。只有确认未投递的消息可以原样重发，已经启动的任务会收到续做提示。停止、撤回、权限拒绝、配额耗尽和结果未知的投递不自动重发。
- 「切换主机」将 Agent 引擎默认折叠，展开时在固定高度内加载和滚动。[自定义 Agent 预设](agent-cli-acp.md)新增 TRAE、WorkBuddy Code CLI 与 IDE、Qoder、MiniMax、Kiro、Devin、Perch、Kimi、GitHub Copilot、Cursor、Cline、Kilo 和 Mistral Vibe，仅填入命令，需先在目标主机安装并登录。
- Antigravity 新对话和设置页通过当前主机的 `agy models` 获取可用模型及其思考档位。单聊与蜂群新成员在会话支持时优先 Gemini Helium High，手选模型与档位优先，旧会话保持原样。旧宿主可沿用最近会话目录。更换提供商后以新会话回读为准。
- 移除独立 Gemini CLI 的探测、登录、安装、渠道和蜂群成员入口。旧主机与本机缓存中的该预设也会隐藏。保留已有文件、会话记录、Gemini 协议和 Antigravity。
- [Agent 模型选择](../../app/lib/ui/chat/agent/agent_model_sheet.dart)与[新对话默认值](../../app/lib/ui/remote/agent_settings_page.dart)共用渠道模型列表。Codex 使用原始模型 ID，OpenCode 和 Pi 使用宿主配置的完整提供商与模型 ID。切换或编辑渠道后重新读取运行中会话，忽略上个渠道的迟到回复。只有当前会话回报的选项可以直接切换。Claude、Qwen 和 Antigravity 的渠道模型单列展示，避免将上游名称当成会话档位。Codex 运行中的网关会话按实际路由更新可选项，切回直连或官方登录后，未重启的旧会话保留原网关列表。更换地址、协议、密钥和请求头后，旧的模型发现与连接测试结果失效，保留手动编辑。
- [Agent 聊天](../../app/lib/ui/chat/agent_chat_screen.dart)在切换会话或主机后丢弃旧菜单的点击、文件选择结果和报错。切回原会话也不会恢复已失效的选择。正常选取保留草稿文字。

- [聊天输入区](../../app/lib/ui/chat/composer.dart)和蜂群使用[原生按键](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeComposerKey.kt)和[原生横条](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeComposerStrip.kt)。覆盖添加、发送、停止、语音开始与结束、取消、音量、全屏完成、待发文件、脱敏引用和发送方式。Android 只接收显示字段与最长边 160 像素的首帧缩略图。DSH 新旧对话和 Agent 长按空输入框均可粘贴，有文字时长按选字。按住麦克风说话，松手停止。输入法编辑、麦克风的松手判定、原始附件、会话身份和发送仍由原控制器管理。
- [侧滑快捷入口](../../app/lib/ui/shell/quick_panel.dart)、[会话抽屉](../../app/lib/ui/shell/drawer/folder_sheets.dart)的排序、文件夹操作和移动菜单，以及[终端](../../app/lib/ui/terminal/terminal_page.dart)的标签菜单和 Shell 选择使用 Android 列表。通道测试覆盖快捷入口创建超时后重试、抽屉菜单关闭时连续选择和终端关闭确认。文件夹编辑、拖动排序和终端文字输入仍沿用既有界面。

**2.3.15 功能与管理页面**

- [全部功能](../../app/lib/ui/features/all_features_page.dart)用原生分组行保留当前会话、机器人未读数、插件、网页次入口和全部设置。外部 Agent 会话不具备 DSH 会话操作资格。技能目录和详情、后台任务列表、会话日志导出、Agent 预设列表、操作与可选取的配置文档复用原生页面。技能只写入指定草稿，手机技能复核仍检查来源。后台输出沿用已有日志视图。
- [自动化任务](../../app/lib/ui/features/schedules_page.dart)的查询、筛选、列表、详情和运行记录由一个列表页和一个详情页承载。原生输入框保留输入法组合文字和光标，Dart 继续按名称、指令和规则筛选。删除仍需确认，切换主机后旧详情失效。新建和编辑表单沿用原流程。
- [Agent 团队](../../app/lib/ui/agents/team_page.dart)的成员、任务看板、消息及详情和[子代理目录](../../app/lib/ui/agents/lineage_sheet.dart)直接使用 Android 页面。切换成员仍由 Dart 登记父子会话关系。安全模式下不能启用已停用的团队插件。
- [会话交付文件](../../app/lib/ui/session/session_artifacts.dart)完整列表和文件操作菜单已接入原生视图，按轮次倒序显示，按路径统计文件数。预览、分享和下载仍由 Dart 执行。主机切换后原菜单失效，原位置换文件后忽略旧点击。
- [工作区](../../app/lib/ui/workspace/workspaces_page.dart)总览、切换列表、操作与分组菜单使用原生行。长按工作区打开操作菜单，点按切换。搜索输入、目录选择器、重命名和移除确认沿用原流程。[关于](../../app/lib/ui/settings/about_page.dart)的版本、更新偏好、项目链接、许可入口和作者彩蛋使用原生行，更新与安装流程仍由已有控制器负责。

**2.3.15 之后的会话与 Agent 页面（已随 2.3.18 或更早版本发布）**

- [主聊天进度](../../app/lib/ui/session/session_detail_page.dart)与 [Agent 进度](../../app/lib/ui/session/agent_conversation_panel.dart)在 Android 共用原生目标、受阻原因、待办状态和完成比例。主聊天保留轮次和计划模式，只有主机没有提供待办时才读取日志。Agent 显示预算和用时，默认预览最新计划，点「展开全部计划」可在原生阅读器中选字和复制。这里不提交计划审批。
- [Agent 子代理列表](../../app/lib/ui/session/agent_conversation_panel.dart)按派出关系展示层级、状态、工具统计与往来消息。点行进入[子代理详情](../../app/lib/ui/chat/agent/agent_lane_page.dart)，聊天、概览和嵌套入口共用导航校验。断线重连后丢弃旧历史请求，切主机或会话后旧页面不能停止新任务。列表在目标和可见内容都没变时不重复刷新原生视图。概览外壳和详情页的历史分页仍由 Flutter 管理。
- [Agent 后台任务](../../app/lib/ui/chat/agent/agent_tasks_panel.dart)从输入框上方原有任务条打开，Android 列表显示运行状态、时长、命令、错误、进度与最近 20 行输出。点「任务输出」在原生阅读器打开当前可用的输出。已有流式输出时不再请求副本。停止前确认，任务重建或重连后旧确认失效。入口任务条与确认框仍由 Flutter 管理，主聊天的后台任务页不在此次迁移范围内。
- [用量和上下文](../../app/lib/ui/chat/agent/agent_usage_sheet.dart)的弹层和会话详情页共用 Android 原生操作面板。用量、限额和费用只读；压缩需再次确认，切换主机或对话后旧确认失效，旧请求失败也不能使新会话休眠。
- [思考深度](../../app/lib/ui/chat/agent/agent_model_sheet.dart)使用原生选项行。新对话可以清除默认档，运行中的 Pi 只接受当前会话提供的档位并核对回读。渠道切换前询问是否重启受影响的会话；支持会话路由的主机按实际渠道显示，不把新对话默认值当成已运行会话的渠道。
- [聊天过程行](../../app/lib/ui/chat/widgets/native_process_row.dart)覆盖工具、工具组、回合摘要、通知和命令结果。Codex 长时间无响应时，提示行提供「停止生成」按钮，不再要求手机按 Esc。仅在当前会话、当前轮次仍可中断时发出原有停止请求。恢复输出后移除提示，历史回放不提供该操作。
- [主聊天模型选择器](../../app/lib/ui/chat/model_sheet.dart)的搜索与提供方控件跟随卡片底色和主题形状。Android 普通选择或重选后收起，重选不重复写入；设置页仍需保存。正式版正常启动时单独加载[窗口接口](../../app/assets/engine/auth/windows.mjs)，仅可写的本机模型显示多档选择，不启用订阅登录。安全模式不加载该接口。
- [列表排版](../../app/lib/ui/chat/widgets/native_message_document.dart)只在块边界分行，行内代码、链接、强调文字和相邻标点连续排版。内置 Noto Sans SC 使用常规字重，设置标题和说明不再各叠加字体上下留白。
- 历史补回：`feat/u8xvh-chat-process` 的 `78043d1f`、`5f130d23`、`4b99e7cb` 分项移植了字体、模型列表、聊天及蜂群主题、过程行、渠道和相应测试。保留主线后续入口、日志容量与模型刷新逻辑，不沿用旧版本号或发布说明。原生触控、实际字体效果与真实账号的窗口写回仍须在设备验收。
- [权限模式](../../app/lib/ui/chat/agent/agent_mode_sheet.dart)在 Android 使用原生操作面板。当前选项可由读屏识别，启用完全访问或将其设为默认仍需风险确认。保留休眠会话的待生效设置、失败重试和非 Android 界面。主机、会话或生效范围变化后，旧确认不能修改新对话。
- [历史会话](../../app/lib/ui/chat/agent/agent_history_sheet.dart)在 Android 复用原生列表，先显示缓存，再刷新运行标记、当前会话和工作目录。同名会话替换后旧点击失效，原生视图加载失败可在原处重试。
- [换个 Agent 接着做](../../app/lib/ui/chat/agent/agent_handoff_sheet.dart)在 Android 使用原生目标列表，交接正文只在原预览页显示。确认后，摘要追加到目标引擎的新对话草稿，不覆盖来源草稿，不自动发送。取消、切换会话或目标已停用时，不再写入或切换引擎。
- [内置引擎](agent-cli-acp.md)新增 Kiro CLI、Perch 和 Devin。仅在目标主机提供对应后端时显示；保留同名自定义入口和原有历史。安装与登录沿用各自 CLI，蜂群按独立引擎身份区分。
- [扩展与指令](../../app/lib/ui/remote/agent_inventory_pages.dart)下的 MCP 服务器、技能与子代理、指令文件三个列表及 MCP 操作菜单在 Android 使用原生视图。从聊天和 Agent 设置进入时共用当前会话清单。重新连接、切换会话或更换主机后，旧列表和菜单失效。指令正文仍由现有编辑器处理，原会话失效后禁用保存。迟到的保存结果不能关闭其他页面。
- [自定义 Agent](../../app/lib/ui/remote/agent_custom_page.dart) 列表和复制、移除菜单已接入原生视图。原生命令列表只显示名称，命令行和参数留在 Dart。添加表单保留现有预设，删除仍需确认。
- [Agent API 配置](../../app/lib/ui/remote/agent_api_keys_page.dart)列表和操作菜单已原生化。密钥最多显示末四位。当前密钥仍可编辑和删除，旧主机上打开的表单无法向新主机写入。添加与编辑沿用原表单。旧主机没有共享模型渠道时，Pi 从自定义端点读取模型。编辑后保留仍然有效的选择，移除已下线的默认模型和对应的思考档位，独立登录的其他提供商保持原样。

**当前优先级**　先推进 Android 前端，复用已有会话与权限逻辑。迁移后的 Android 页面直接使用原生实现，取消旧页面回退。见[文件改动详情页](#文件改动详情页)和[原生页面入口](#原生页面入口)。[Node 运行期优化与 Bun AOT 兼容性](../node-runtime.md)留待前端迁移完成后再评估。

## 1. 生产入口与当前边界

- 正式入口仍是 Flutter：`app/lib/main.dart` 启动 `DshApp`；`app/lib/app.dart:314,362` 创建 `MaterialApp` 并进入 `RootGate`；`root_gate.dart:515` 进入 `ModeHome`，最终由 `HomeShell` 承载聊天、抽屉和设置。
- Android 宿主 `DshFlutterEngine.kt:40` 注册 Kotlin 插件后仍调用 `executeDefaultDartEntrypoint()`。因此“已有 Kotlin 插件/原生视图”不等于完全原生。
- `AGENTS.md` 规定 `main` 是 Android 原生重构后的发布主线，新页面优先复用 `native/` 与现有会话、审批、设置；`reference/flutter` 只作兼容参考，不发布。
- `NativeSessionPlugin` 提供可选的只读路径，包含 `history` 和 `sync`。本机与远程读取分别设置，正式版默认均关闭。远程读取仅支持符合条件的 Android SSH 和有 DSH 的已配对电脑。中继、子代理和仅提供 Agent 的电脑继续使用 Dart。
- `ChatController` 持有完整事件记录，负责发送、取消、分叉写入、审批、提问和宿主请求。原生查询不会发起写操作。

状态标记：**仍在 Dart/Flutter**＝完全原生的未完成项；**部分原生**＝Kotlin 能力已有但生产主权或 UI 仍在 Dart；**保留 Dart**＝明确不纳入 Android 原生化。

## 2. 按依赖排序的迁移工作包

| 顺序 | 工作包 | 当前状态与证据 | 剩余 Dart/Flutter 边界 | 验收举证 |
|---|---|---|---|---|
| 0 | 冻结契约与证据口径 | 部分原生。`native-session-in-app.md`、`native-session-coverage.md` 和 `.github/workflows/pocket.yml:87-121` 已有双态清单 | 需要把“完全原生”的退出条件、保留 Dart 边界和真机证据固定下来，避免后续只迁移页面而遗漏状态/权限 | 每项退出条件对应测试文件或真机步骤；未执行项明确标注待验 |
| 1 | 主会话读取与历史行 | 部分原生。`native/.../SessionFollow.kt`、`ChatTranscript.kt`、`SessionRows.kt`、`LiveChatItems.kt` 已实现协议、行投影和草稿；`NativeChatReader/Search/Feed` 已有原生视图 | 主时间线、界面补页合并、主列表滚动锚点、引用与导出仍由 `packages/dsh_client/lib/src/transcript.dart`、`session_api.dart` 和 `app/lib/ui/chat/*` 主导；原生读取默认关闭 | `native_chat_wiring_test.dart`、`native_chat_projection_test.dart`、`native_chat_reader_test.dart`、`native_draft_replay_test.dart`、`FollowProtocolTest.kt`、`SessionOwnerTest.kt`；真机核对 seq/revision/nextIndex、行键、长列表、锁屏重连和无重复/漏行 |
| 2 | 写操作与权限网关 | 仍在 Dart/Flutter。`chat_state.dart:1540,1960,2657,2878,2920` 仍负责 `watchHostRequests`、send、cancel、审批和提问 | 原生通道无写端点；命令所有权、幂等请求、审批策略、自动批准、通知按钮回写、旧 Host 回调隔离仍在 Dart | `chat_host_approval_test.dart`、`auto_approve_test.dart`、`chat_lifecycle_test.dart`、`session_sync_*`；必须证明发送/取消/审批/提问恰好一次、先关旧读源再切换、断线重连不重复、旧 Host 迟到回复不生效 |
| 3 | 外部 Agent 与蜂群 | 部分原生。`NativeModelPicker.kt`、`NativeHiveCanvas.kt` 已提供局部原生 UI | `agent_backend_state.dart` 的 attach/resume/close/模型切换/权限模式、`hive_state.dart` 的 `HiveWatch/HiveModel/RoomLog`、房间与成员状态、ACP 队列和运行时桥仍在 Dart；`AgentChatScreen`、`ui/hive/*` 仍是 Flutter | `app/test/agents/*`、`app/test/hive/*`、`runtime/tests/pocket-{agy,dsh}-model.test.mjs`；核对模型切换读回、单成员 stop 与 room stop、跨主机身份、休眠唤醒、迟到回调、审批/提问和长列表 |
| 4 | 系统服务状态机 | 部分原生。`DshFlutterEngine.kt` 已注册 Runtime、Notify、Update、Files、Media、Voice、Phone、Companion、Pet、Shortcuts、Usage 等 Kotlin 插件 | 服务生命周期、偏好、重试、缓存、权限结果、后台调度和 UI 状态仍由 `connection_state.dart`、`notify_state.dart`、`update_state.dart`、`terminal_state.dart`、`companion_state.dart` 等编排 | `app/test/update/*`、`app/test/notify/*`、`app/test/engine/*`、`app/test/files/*`、`app/test/phone/*`、`app/test/media/*`；真机核对进程死亡/强停、冷启、后台服务、通知恰一次、安装摘要/签名、文件授权与取消 |
| 5 | 功能 UI 与交互 | 部分原生。普通消息正文、标题、普通引用、围栏代码、表格、提示框、Markdown 位图、块级公式、长文分段、链接及原位选字、单步详情、消息选文、回合脚注、本轮轨迹与会话详情的步骤列表、回复操作栏、文件改动卡、消息与会话操作菜单、删除确认、会话搜索和归档浏览、设置首页、设置搜索、界面、个性化、系统权限、通知、诊断、后台运行、隐私与分享、会话权限、图像与视频、语音设置、引擎参数首页和多项引擎表单已迁移到原生界面，以及原生阅读、搜索、输入区候选列表和加号菜单网格、模型选择器、蜂群底图、文件改动、长输出、日志、性能、引擎设置、使用统计、个人偏好编辑器、语言选择、对话字号、字体选择、快捷入口编辑、精简模式开关、启动模式、首页选择、表格底色和手机记录。会话抽屉整体已改为单一原生列表，聊天输入编辑器已改为原生多行编辑，模型渠道总览与快捷切换/操作面板已原生，子代理目录与加号面板已按原生行/网格排版并支持首帧占位 | 主导航、主题预览、渠道表单与登录、文件管理、终端正文、插件、工坊、酒馆、伙伴、宠物、远程配对、更新安装等仍含 Flutter 界面；`app/lib/ui` 与 `app/lib/state` 是主要残留 | `app/test/chat/*`、`app/test/shell/*`、`app/test/settings/*`、`app/test/hive/*`、`app/test/engine/*`、`app/test/drawer/native_drawer_list_test.dart`、`app/test/chat/native_composer_editor_test.dart`、`app/test/remote/native_model_channels_test.dart`、`app/test/remote/native_channel_actions_test.dart`、`app/test/common/native_panel_placeholder_test.dart`、`native/.../NativeSessionListTest.kt`、`native/.../NativeComposerEditorTest.kt`；320dp、动态字号、TalkBack、键盘、旋转、手势、返回栈和长列表验收；本批新增用例待 CI 实跑，横滑/IME/弹层观感待真机核对 |
| 6 | 根导航与生产入口切换 | 仍在 Dart/Flutter。`main.dart`、`app.dart`、`RootGate`、`HomeShell` 是真实生产入口 | 需要用 Kotlin 根导航/生命周期替换 Flutter `MaterialApp` 主导航，处理 onboarding、deep link、设置、启动页、返回栈、进程恢复；这是最后切换点 | `app/test/shell/*`、`app/test/launch/*`、`app/integration_test/*`；冷启/热启、前后台、进程死亡、深链、返回栈、无 Flutter 主流程依赖 |

1→2→3 是会话主权迁移顺序。4 可与 1 之后的工作并行。5 中的数据展示页面可先用现有控制器和原生视图交付。涉及会话写入、权限或系统服务的能力，仍按 1–4 的契约逐项验收。6 在主要页面和服务可由原生承载后切换，保留现有入口直至验收完成。

## 3. 明确保留 Dart 的边界

| 边界 | 证据 | 迁移规则 |
|---|---|---|
| S4 SSH / 已配对电脑转发 | `app/lib/remote/ssh/*`、`remote/computer/*`、`remote/ssh/local_forward.dart`、`packages/dartssh2`、`packages/dsh_client/lib/src/carrier.dart` | 保留 Dart 的建隧道、凭据、Host/Cookie、保活和连接恢复；Kotlin `SessionTransport` 只消费批准过的回环 HTTP/WS 读路径，不接管 SSH 或配对协议 |
| 中继 | `app/lib/remote/relay/*`、`packages/dsh_remote`、`RemoteTunnelCarrier` | 永久保留 Dart；不得把 WebRTC/中继会话并入原生只读资格 |
| 跨平台共享协议 | `packages/dsh_client`、`packages/dsh_remote`、`packages/dartssh2`、`packages/dsh_tavern` | 不按 Android 原生化分叉或删除；协议、游标、错误码和兼容行为由共享包测试守护，桌面/OHOS/iOS 等入口继续复用 |
| 参考实现 | `reference/flutter`、固定参考点 `reference/flutter-2.2.1` | 只作行为对照和通用修复来源，不是发布分支，也不承担 Android 原生入口 |

## 4. 读写权限边界

- 当前原生读路径不得自行发送、取消、审批或回答问题；`NativeSessionPlugin` 的被动方法集就是边界证据。
- 写操作迁移前必须定义：请求所有权、幂等键、Host 身份代次、审批策略、自动批准、通知/悬浮窗回写、旧连接迟到回调丢弃和“先关旧读源再开新源”。
- 验收必须同时看协议帧和 UI：同一 `session/follow` 只有一条主读源；send/cancel/approval/question 各有一次用户意图和一次 Host 确认；重连、切主机、回退和进程恢复不重放写操作。
- 可复用证据：`native_chat_wiring_test.dart` 的读源互斥/回退断言、`chat_host_approval_test.dart`、`auto_approve_test.dart`、`chat_lifecycle_test.dart`、`session_sync_*`。这些通过只证明现有 Dart 边界，不代表原生写网关已完成。

## 5. 历史行与主时间线

- 已有 Kotlin `ChatTranscript`、`SessionRows`、`LiveChatItems` 和 Dart 行投影对照，但主聊天仍由 Dart `ChatTranscript` 与 `chat_list.dart` 渲染持久历史。
- 待迁移：完整行字段、原生历史与界面共用同一份时间线、滚动锚点、引用定位、搜索、导出、长输出折叠、流式草稿替换和重连快照。
- 验收：同一步的最早可见回复使用 `m<turn>.<step>`，前插导致行键换主时阅读位置和分享选择仍跟随原消息；seq/revision/nextIndex 不倒退；重复、乱序、缺页和溢出帧可恢复；旧 Host/旧 lifetime 数据不串入；长列表首屏、滚动和内存有同机对照。

## 6. Agent 蜂群

- 待迁移主权：`AgentChatController` 的会话 attach/resume/detach、模型/渠道/思考深度、权限模式、ACP 队列；`HiveModel/HiveWatch/RoomLog` 的房间合并、成员状态、任务/提问/审批和 stop 语义。
- 已有原生模型列表和蜂群画布只是 UI 局部，不代表 Agent 状态机已原生化。
- 验收：模型切换“已切换 + 读回一致”；单成员停止不影响房间，房间停止不影响邻居；跨主机/休眠/迟到回调不串会话；通知、审批和提问恰一次；长成员列表与房间长列表可操作。

## 7. UI 与系统服务分组

### 文件改动详情页

聊天[改动卡](../../app/lib/ui/chat/widgets/change_card.dart)、[步骤详情](../../app/lib/ui/chat/step_detail_page.dart)和[会话详情](../../app/lib/ui/session/session_detail_page.dart)沿用 [ChangeDiffPage](../../app/lib/ui/chat/diff_page.dart)。Android 通过[视图插件](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeDiffPlugin.kt)打开 [Kotlin 页面](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeDiffView.kt)。文件切换、换行、横向滚动和行号显示由原生控件处理。Flutter 保留路由、文案、差异数据整理与剪贴板操作。复制补丁只对当前文件且改动完整时可用。

- 页面不依赖会话读取开关，不创建会话订阅。Android 的小屏、横屏、大字号和大改动均走同一原生视图。超过 64 个文件时，文件选择器复用列表行。原生页先接收文件目录，仅加载选中文件的正文，每批最多 512 行、64,000 个 UTF-16 单元。超过 16,000 个单元的行分段显示，续段不增加行号，复制使用完整原文。
- 切换文件后，旧批次不能写入新视图。初始化或正文批次超时、渲染失败时可重试或返回，重试保留文件与换行选择。非 Android 继续使用 Flutter。
- [路由回归](../../app/test/chat/native_diff_test.dart)和[跨端回放](../../tooling/draft-replay/NativeDiffReplay.kt)覆盖目录与正文消息、行号、复制、切换竞态和重试。[Android 布局检查](../../native/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeDiffViewTest.kt)覆盖窄屏、低高度、不换行宽度和首行位置。

### 原生页面入口

- 主聊天和 Agent 通过 [ReplyActionRow](../../app/lib/ui/chat/widgets/message_actions.dart) 与 [ChangeCard](../../app/lib/ui/chat/widgets/change_card.dart) 使用 Android 原生操作栏和文件改动卡。回放共用文件改动卡。操作栏仅接收可见按钮和状态，改动卡只接收前三个文件的显示信息与汇总。回调按版本和下标校验，复制、分享、分叉和打开详情仍使用原业务入口。主列表滚动容器仍由 Flutter 绘制。
- [回合脚注](../../app/lib/ui/chat/widgets/turn_footnote.dart) 在宽度足够时与回复操作栏共用一个原生视图，窄屏和独立脚注另起一行。DSH 进入[本轮轨迹](../../app/lib/ui/chat/trajectory_sheet.dart)，Agent 沿用进度入口，回放脚注只读。弹层和会话详情中的步骤列表共用 [NativeTrajectoryPanel](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeTrajectoryPanel.kt)，嵌入列表由外层页面滚动。
- [单步详情](../../app/lib/ui/chat/step_detail_page.dart) 在 Android 上由 [NativeStepDetailPage](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeStepDetailPage.kt) 显示。模型请求、工具调用和审批记录共用详情数据。复制、打开全文、查看改动和进入工具步骤按版本与下标校验，完整文本和导航目标由页面持有。
- [选择文字](../../app/lib/ui/chat/widgets/native_message_selection.dart) 将 Markdown 转为一个带格式的原生可选文本，图片显示替代文字，公式展示文本。引用用可见文字的 UTF-16 范围，复制全部取原消息。
- [普通消息正文](../../app/lib/ui/chat/widgets/native_message_body.dart) 在 Android 上使用 [NativeMessageBody](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeMessageBody.kt)。原生选区回传版本、动作下标及 UTF-16 范围，引用、编辑、朗读和插件授权由原消息处理。纵滑归外层列表，选区移动时限制在当前消息的边界。原生加载失败只提供重试。
- 文字长消息按可用宽度和行高分段使用原生正文，保留跨段样式与链接。段内原位选字，跨段通过「选择文字」查看整条消息。链接只传可见文字范围，点击按版本和下标交给 Markdown 原有的页面、外链和文件预览路由。
- 标题和普通引用沿用主题包样式，内容通过 NativeMessageBody 分块展示。[围栏代码](../../app/lib/ui/chat/render/code_block.dart)复用原语法高亮和分段逻辑，[NativeMessageCode](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeMessageCode.kt)负责原生选字、横滑和首段工具栏。整块复制、切换换行和 Mermaid 预览由 Dart 校验版本后处理。
- [表格分段](../../app/lib/ui/chat/widgets/native_message_table.dart)共用 Markdown 的列宽上限与表格底色设置。[NativeMessageTable](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeMessageTable.kt)按当前表格同步横滑，链接及选区用版本、行列和格内偏移定位。[NativeMessageAlert](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeMessageAlert.kt)复用五类提示的本地化标题、图标与状态色。两者都复用原生正文选字和点击处理。
- [Markdown 图片](../../app/lib/ui/chat/render/markdown_image.dart)继续用当前会话、回合快照和引擎连接读取资源。[NativeMessageImage](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeMessageImage.kt)只接收位图字节与显示参数，后台缩采样，原图查看、保存和分享仍由 Dart 路由。Android 8 的预览使用静态帧，Android 9 及以上用系统解码器显示支持的动图。
- [块级公式](../../app/lib/ui/chat/render/native_message_math.dart)沿用 val_latex 排版，向 [NativeMessageMath](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeMessageMath.kt)发送字形路径、线条与文本坐标。无效、超限或内嵌外部图像的公式提供可选源码，原生控件加载失败时提示重试。
- SVG、行内公式、含嵌套媒体的复杂 Markdown、交互卡片仍由专用组件排版。带凭据、提及或引文的用户气泡、主题气泡外框、列表布局和主滚动仍由 Flutter 负责。
- [消息菜单](../../app/lib/ui/chat/widgets/message_menu.dart)和[抽屉与归档菜单](../../app/lib/ui/shell/drawer/session_action_sheet.dart)共用 [Android 操作面板](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeActionPanel.kt)。菜单只返回版本、分组和行号，自定义缩略图仍由原组件提供。[永久删除](../../app/lib/ui/shell/drawer/session_deletion.dart)用独立面板确认，确认时再次检查主机、选择、权限和会话状态。Dart 保留业务操作与路由，只有主机确认的会话才移出列表。
- [会话搜索和归档浏览](../../app/lib/ui/shell/native_session_search.dart)共用 [Android 输入框与结果列表](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSessionSearchPage.kt)。输入法组合范围与文字一起更新，Dart 负责检索和归档操作确认。点击按视图、输入和结果版本匹配，主机、连接或会话列表变化后丢弃旧点击。主聊天消息渲染与读取资格不变。
- [聊天输入区候选列表](../../app/lib/ui/chat/native_composer_palette.dart)在 DSH 和 Agent 共用斜杠指令入口，主聊天还支持文件、文件夹、子代理和会话引用。[Android 视图](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeComposerPalette.kt)负责滚动、分组、选中和打开文件夹。输入框、主题外框、查询、草稿和执行仍由 Flutter 与 Dart 管理。跨端仅传显示信息和候选版本，点击按版本与行号匹配，重试、切换草稿或失去当前路由后拒绝旧点击。
- 桌宠悬浮窗在后台无法录音时，[两种首页](../../app/lib/ui/web/mode_home.dart)共用[前台语音入口](../../app/lib/pets/pet_voice_dialog.dart)。[原生面板](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativePetVoicePanel.kt)完成布局且应用回到前台后才可开始录音，保留权限检查与本机离线识别。关闭或加载失败时停止录音，识别结果只回填桌宠草稿。
- Android [模型选择器](../../app/lib/ui/chat/native_model_list.dart)按入口排版。DSH 按主题字体测量所有名称，在半宽内都能排进两行时用双列，否则整组用单列，同一行等高，单出的末项占满整行。Agent 对话与新对话默认模型均用原生单列卡片展示说明和勾选标记，没有渠道菜单的短列表省略搜索框，蜂群沿用紧凑按钮。主题包的卡片底色、边框、切角和字体传给原生视图，字体在后台加载。同一渠道的重复 ID 取首项，过滤和点击使用同一份目录。重试保留搜索条件。
- [蜂群底图](../../app/lib/ui/hive/native_hive_canvas.dart)使用 Android 原生纹理，失败时可重试。后台释放纹理，恢复时按最新布局创建。成员点击、标记和动画仍由 Flutter 处理。
- [长输出页](../../app/lib/ui/chat/output_page.dart)从聊天长文本和步骤详情进入，统一由 [NativeOutputPlugin](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeOutputPlugin.kt) 打开原生对话框。每次打开或重试使用独立编号。打开失败或 4 秒内未收到确认时可重试或关闭。旧编号的关闭请求、关闭通知和行数字数汇总不能影响新对话框。非 Android 页面保留独立实现。
- [日志视图](../../app/lib/ui/engine/log_view.dart)在引擎、安装、安全模式和后台任务入口均使用 [Android 原生日志列表](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeLogView.kt)。创建视图、读取初始滚动状态或更新日志超时（4 秒）时提供重试。重试使用当前日志、样式和筛选条件，后续更新只传差量。已销毁视图的消息不能改变新视图。
- [诊断](../../app/lib/ui/settings/native_diagnostics_page.dart)把运行信息、自动诊断、输入法证据、导出、会话读取和[开发者选项](../../app/lib/ui/settings/direct_engine_settings.dart)合到同一原生滚动区域。开发者选项与匿名统计的独立平台视图及插件注册已移除。主聊天的读取资格、下次启动生效规则及安全恢复不变。
- [性能页](../../app/lib/ui/settings/performance_page.dart)从搜索和行链接打开时由原生面板定位目标，按需展开动效详情。系统禁用动效时定位到控制开关。面板创建超时或渲染失败时可重试，重试保留搜索目标并读取最新偏好。偏好写入和热状态策略沿用原控制器。
- [手机操作记录](../../app/lib/ui/phone/action_log_page.dart)和[任务轨迹](../../app/lib/ui/phone/trace/phone_trace_page.dart)复用 [NativePhoneRecords](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativePhoneRecords.kt)。列表接收最多 200 条展示数据。操作记录只接受最新请求的结果，读取失败保留上次数据。轨迹导出核对列表版本和索引，再按原轨迹 ID 读取并生成脱敏摘要。离页后放弃迟到的复制，已发起的下载继续执行。
- [隐私与分享](../../app/lib/ui/settings/native_privacy_page.dart)在匿名统计行中心进入原生视口后接收可见通知，Dart 校验页面、行号和视图代次后交给 usageStatsProvider 记录已告知。正式版不创建该行。与通用设置共用对话日志上传确认。
- 个性化中的[个人偏好编辑器](../../app/lib/ui/settings/reply_prefs_page.dart)在 Android 使用原生多行输入和保存栏。`GuestFs` 仍负责 `/root/.agents/AGENTS.md` 的读写；编辑器专用严格读取把缺文件与 I/O 错误分开，失败可重试并保留草稿。输入和保存按扩展字素簇计数，程序加载不过滤已有长文件；编辑、保存和视图代次阻止旧回调覆盖草稿或误退路由。
- 通用设置中的[语言选择列表](../../app/lib/ui/settings/language_tile.dart)在 Android 使用原生单选行。七项固定语言和当前选中态由 Dart 模型提供，`appLanguageProvider` 仍负责持久化；连续点击只提交一次，旧视图和覆盖路由不能误写或误退。其他平台保留原 Flutter 列表。
- 外观中的[对话字号](../../app/lib/ui/settings/chat_text_size_tile.dart)在 Android 使用 [NativeChatTextSizePanel](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeChatTextSizePanel.kt)。预览使用聊天正文的字体，先取系统缩放后的基准字号，再乘对话字号比例。输入和恢复默认只更新草稿，重试时恢复草稿。键盘上方空间不足时操作栏随正文滚动，加载失败时重试和取消也可滚动到达。Dart 校验当前弹层和视图编号，保存时复核 8 至 32 的十进制输入，沿用原有比例偏好。其他平台保留 Flutter 编辑器。
- 主题页的[界面字体和代码与终端字体](../../app/lib/ui/settings/appearance/font_picker.dart)在 Android 使用 [NativeFontPickerPanel](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeFontPickerPanel.kt)。字体选择器与字号编辑器共用[后台字体加载](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeFontPanelView.kt)，加载失败可重试。字号预览只按主题 ID 和文件名读取当前主题已加载的自定义字体。选择时核对类别、选项、视图编号和当前弹层，由原有控制器分别保存。其他平台保留 Flutter 预览。
- [设置搜索](../../app/lib/ui/settings/search/settings_search_page.dart)把当前语言、中英文词条和可用性发送到 [Android 原生搜索页](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSettingsSearchPage.kt)。Kotlin 在本机按标题、同义词、路径和使用频率排序，同分保持目录顺序，最多显示 20 条。输入和清空不经过 Flutter。Dart 只在选中结果时记录最近搜索并打开对应入口，页面已被覆盖时丢弃旧操作。
- Android 的[设置首页](../../app/lib/ui/settings/native_settings_hub.dart)、[通知](../../app/lib/ui/settings/notification_settings.dart)、[界面](../../app/lib/ui/settings/native_interface_page.dart)、[个性化](../../app/lib/ui/settings/personalization_page.dart)和[系统权限](../../app/lib/ui/settings/system_access_page.dart)使用同一个[整页原生容器](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSettingsPage.kt)。每页只有一个平台视图，原生侧负责标题栏、返回按钮、滚动、分组、搜索高亮与[行内编辑](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSettingsRow.kt)。界面页在同一滚动容器中嵌入精简模式、启动模式、首页和表格底色面板。各面板独立校验操作序号。Dart 保留本地化、既有偏好、路由和宿主写入校验。系统权限的具体授权步骤仍使用原流程。
- [后台运行](../../app/lib/ui/settings/native_background_guide.dart)和[会话权限](../../app/lib/ui/features/permission_page.dart)使用同一原生容器。权限单选行等待风险提示和主机结果，手机文件授权仍调用系统权限请求。
- [语音设置](../../app/lib/ui/settings/voice_settings_page.dart)在 Android 使用同一个[整页原生容器](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSettingsPage.kt)，覆盖朗读入口、识别模式、云端服务、本地与主机语音模型、实时字幕模型和通话设置。Dart 继续持有语音偏好、权限、模型下载与删除、远程语音准备及确认和密钥编辑窗口；原生行只显示密钥是否已配置，不接收密钥值。其他平台保留原 Flutter 页面，原生加载失败只提供重试。[整页与行为回归](../../app/test/settings/native_voice_settings_test.dart)和[跨端设置回归](../../app/test/settings/voice_settings_test.dart)进入默认与原生读取双态测试。
- [引擎参数首页](../../app/lib/ui/engine_settings/engine_settings_hub.dart)按当前主机列出运行设置与可配置的插件，用设置搜索的条目标识定位。离线提示与表单共用同一重试操作。
- [原生引擎表单](../../app/lib/ui/engine_settings/native_engine_fields.dart)复用宿主编辑会话、字段校验与单位换算，覆盖通用设置、Agent 循环、命令执行、联网搜索、子代理和媒体限制。[图像与视频](../../app/lib/ui/settings/media/native_media_settings_page.dart)的安装、首页与服务详情共用原生设置行。专用密钥、地址和服务添加窗口仍由 Dart 打开，密钥值不进入原生行模型。
- 界面设置中的[左滑快捷入口编辑器](../../app/lib/ui/settings/quick_panel_items_sheet.dart)在 Android 使用 [NativeQuickPanelItems](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeQuickPanelItems.kt)。打开时先读取已保存顺序，未选项也可移动。Dart 按视图编号和操作序号接收勾选、排序，只按顺序写入已选入口的名称。重试保留已确认的勾选和排序。聊天侧的左滑手势和目标页面保持原样。
- 界面设置的[精简模式](../../app/lib/ui/settings/slim_mode_section.dart)在 Android 使用 [NativeSlimModePanel](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSlimModePanel.kt) 显示五项开关。设置页保留标题、说明和搜索定位，读取偏好后才可操作。Dart 核对视图和操作序号，[原控制器](../../app/lib/state/slim_mode_state.dart)继续处理显示范围、伙伴服务和正式版的独立启用记录，偏好写入按序执行。首次引导不变。
- 界面设置与[模式弹层](../../app/lib/ui/modes/mode_switch.dart)共用[启动模式选择](../../app/lib/ui/modes/startup_mode_tile.dart)，酒馆设置也通过这个弹层修改。Android 使用 [NativeStartupModePanel](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeStartupModePanel.kt)，其他平台保留 Flutter 分段控件。只显示精简模式允许的选项，仅剩工作时隐藏控件。选项变化后拒绝旧操作。原选择被隐藏时以工作代显，明确点选工作才写入。选择只更新 `app_mode.startup`，不改变当前页面或原生和网页首页的选择。
- 界面设置的[首页选择](../../app/lib/ui/settings/ui_mode_section.dart)在 Android 使用 [NativeUiModePanel](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeUiModePanel.kt) 显示「原生」和「网页」。读取偏好后才可选择，重复点击当前项不退出设置。有效切换回到根页面，[ModeHome](../../app/lib/ui/web/mode_home.dart) 沿用现有会话交接，[UiModeController](../../app/lib/state/ui_mode_state.dart) 按选择顺序写入 `ui.mode`。其他平台保留 Flutter 控件。
- 界面设置的[表格底色](../../app/lib/ui/settings/table_tint_section.dart)在 Android 使用 [NativeTableTintPanel](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeTableTintPanel.kt) 显示三档单选预览。缩略图与聊天正文共用[主题配色](../../app/lib/ui/theme/table_tint.dart)，沿用本机偏好 `chat.table_tint`。与首页选择共用 [Android 单选行和高度测量](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSettingsRadioList.kt)，与首页选择和精简模式共用[原生列表接线](../../app/lib/ui/settings/native_settings_list.dart)，分别校验操作顺序，路由恢复或重试后丢弃旧消息。其他平台保留 Flutter 控件。
- 手机记录、性能、语音设置、设置整页、个人偏好编辑器、语言选择、对话字号、字体选择、快捷入口编辑、精简模式开关、启动模式、首页选择、表格底色和引擎设置共用 [NativePanelHost](../../app/lib/ui/common/native_panel_host.dart)。创建或渲染超过 4 秒时显示重试，旧视图不能再提交操作。若同一视图已成功渲染更新的数据，先前请求的超时或失败不再打断操作。

### 开发主线：会话抽屉筛选条

- Android 的[会话状态筛选](../../app/lib/ui/shell/drawer/drawer_filter_bar.dart)复用[原生横向条](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeComposerStrip.kt)，显示全部、运行中、待确认、未读。只传当前范围的显示文案、无障碍说明、选中位置和样式，不传主机或会话 ID。切换主机后旧点击无效；缓存列表隐藏实时计数，并在当前项标明读取状态。失败时原位重试。桌面和其他移动平台仍用原控件。
- 筛选逻辑、工作区范围和抽屉列表仍由 Dart 管理。[双态回归](../../app/test/drawer/native_drawer_filters_test.dart)和[Android 设备回归](../../native/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeComposerKeyTest.kt)待 CI 验证；窄屏横滑与抽屉关闭手势的交接待真机核对。

### 开发主线：聊天只读提示条

- 聊天输入区的[只读提示条](../../app/lib/ui/chat/widgets/read_only_bar.dart)在 Android 复用原生横向条，只传锁定图标和提示文案；外层继续使用主题玻璃，非 Android 保留原 Flutter 排版。

### 开发主线：命令完成稳定性与默认性能

- Android [过程行](../../app/lib/ui/chat/widgets/native_process_row.dart)只在实际显示字段变化时递增版本并重绘；相邻条目重建不再让在途点击失效。[工具组](../../app/lib/ui/chat/widgets/tool_row.dart)保留存活工具的 State，不再用实时键集合交叉叠画；[回合收尾](../../app/lib/ui/chat/widgets/turn_process.dart)的摘要在动画交接前后保留同一原生视图。回归位于 `native_process_row_test.dart`，回合收尾和过程布局相邻用例已接入默认 CI，均待 CI 验证。
- 性能自动档保留基础磨砂与普通过渡，默认关闭灵动动效、渐进边缘模糊、文字扫光和动态工具栏；显式完整模式或单项偏好仍可开启。默认主题移除玻璃饱和度合成并缩小模糊核，自定义主题包参数不变。背景页和聊天顶栏不再提前加载渐进模糊着色器，实际条带启用时才加载；选择手柄的呼吸辉光归入灵动档。性能与主题回归待 CI，真机帧耗时、GPU 和内存收益待同机测量。

### 开发主线：模型渠道总览

- Android 的[全部渠道](../../app/lib/ui/remote/model_channels_page.dart)使用原生设置整页展示渠道、添加入口、Agent 路由、DSH 和网关。已安装 Agent 的[渠道页](../../app/lib/ui/remote/channels/channel_agent_view.dart)也复用原生设置列表，顶部切换 Agent 或返回总览；单选和 Pi 多选均等待主机回读。编辑、新增、登录、渠道切换与网关详情仍调用原有 Dart 流程；非 Android 保留原 Flutter 界面。
- 原生操作绑定主机、连接和当前渠道快照，旧代次点击与旧闭包均不能操作替换后的数据。[原生回归](../../app/test/remote/native_model_channels_test.dart)覆盖显示、编辑、新增、Agent、网关、加载、离线、重试和过期操作，已接入 CI 并待实跑；原生返回栈与网关弹层交接待真机核对。

### 开发主线：渠道快捷操作

- Android 的[快捷渠道切换](../../app/lib/ui/remote/channels/agent_channel_sheet.dart)与[渠道更多操作](../../app/lib/ui/remote/channels/channel_rows.dart)改用现有原生操作面板：官方登录、适用渠道、添加与「管理与新增渠道」，以及编辑、测速、删除。切换、登录与删除仍由原有 Dart 流程执行；删除确认后复核原主机、连接与渠道页快照。
- 面板按主机、连接、渠道快照、路由与操作令牌校验，切换请求进行中换主机或换快照后的旧完成回调不再关闭新弹层或清掉新的忙碌状态。[回归](../../app/test/remote/native_channel_actions_test.dart)已接入 CI 并待实跑；弹层高度、字体放大和大字号观感待真机核对。

### 开发主线：伙伴通知

- Android 的[伙伴通知](../../app/lib/ui/companion/companion_notices_page.dart)由[原生设置整页](../../app/lib/ui/companion/native_companion_notices_page.dart)承载标题、总开关、授权入口、今日统计、应用列表、空态和底部说明；应用等级复用[原生操作面板](../../app/lib/ui/common/native_action_panel.dart)的选中项与选项说明。非 Android 保留原 Flutter 页面，Android 不保留旧界面回退。
- `CompanionNotices` 仍由 Dart 持有：状态与最近应用读取、单次加载合并、忙碌保护、生命周期与信号重载、授权跳转、等级写回、失败提示和推荐应用优先排序均未迁入 Kotlin。原生只接收翻译后的显示字段与 `notice-app-<序号>` 等位置标识，不接收包名；点击按主机、连接、页面代次和当前快照校验，旧视图与旧闭包不能操作新状态。
- 原生视图加载失败时沿用整页容器的原位重试，并为该页提供明确取消。[Dart 回归](../../app/test/companion/native_companion_notices_test.dart)覆盖渲染数据、开关/授权/等级回读、加载重试、忙碌保护、生命周期与信号合并重载、失败提示、切主机与重建后的旧回调拒绝，以及非 Android Flutter 保留；已接入 `single_mode_tests`，全部待 CI 验证。真机仍待核对原生行图标、大字号、TalkBack、授权返回与弹层手势。

### 开发主线：始终允许

- Android 的[始终允许](../../app/lib/ui/phone/always_allow_page.dart)在 `operatingSystemProvider == 'android'` 时直接进入[原生设置整页](../../app/lib/ui/phone/native_phone_always_allow_page.dart)，承载标题、总开关（`always-allow-row`，副标题 `phoneAlwaysAllowSwitchHint`）、已允许应用列表与空态（`always-allow-empty`）和「添加应用」（`always-allow-add`）。应用行使用位置标识 `always-allow-<序号>`，标题为 `policies.labelFor(package)`，与包名不同时以包名作副标题；点击后在[原生操作面板](../../app/lib/ui/common/native_action_panel.dart)提供「移除」操作。未加载完成显示 loading info 行，`policies == null` 时总开关禁用且关闭，非开启时不显示列表与添加入口，与原页一致。非 Android 保留原 Flutter 页面，Android 不保留旧界面回退；原生视图加载失败在原位提供重试与明确取消（`onCancel` 返回上一页）。
- 状态与业务全部留在 Dart：`phoneProvider` 读取、postFrame `refresh`、`_busy` 保护、`setAlwaysAllow` 写回、开启前的 `showAppDialog` 风险确认（取消不写回，确认后重读最新列表）、`_add` 的包名输入弹窗（共用 `PhoneAlwaysAllowAddDialog`，格式校验与规则未改）、重复包名忽略、失败 `showBriefNotice` 提示 `phoneAlwaysAllowSaveFailed`。原生只接收翻译后的显示字段与位置标识，包名只作为 Dart 闭包捕获和必要的标题/副标题显示文本，不作为行标识或额外数据键传给原生；开关使用 `awaitConfirmation` 等待权威状态回写。行/开关/移除/添加回调按页面代次、`viewEpoch`、当前主机、连接身份、`policies` 实例快照与忙碌态校验，换主机（含切回原主机）、连接或 provider 快照变化后的旧回调与旧 epoch 均丢弃。
- [Dart 回归](../../app/test/phone/native_phone_always_allow_test.dart)覆盖渲染数据与位置标识、包名不进入行标识或额外字段、加载/关闭/无 policies 语义、开关确认弹窗取消与写回、移除菜单写回、添加格式校验与重复忽略、忙碌保护、写失败提示、原生视图失败原位重试与取消返回、切主机（含切回原主机）/连接/快照后的旧回调与旧 epoch 拒绝、非 Android 保留 Flutter；原 `phone_always_allow_test.dart` 的页面用例显式 override `operatingSystemProvider` 继续守护 Flutter 行为。两个文件均已接入 `single_mode_tests`，全部待 CI 验证，未在本机运行；原生移除菜单、图标与大字号、TalkBack、真机弹窗与写回手感仍待真机核对。

### 开发主线：应用名单

- Android 的「设置 → 手机操控 → [应用名单](../../app/lib/ui/phone/app_rules_page.dart)」由[原生设置整页](../../app/lib/ui/phone/native_phone_app_rules_page.dart)承载标题、副标题、「不碰」「每一步都确认」「照常 · 你改过的」分组、每个 App 的名称与副标题（包名、与默认规则不同时的默认说明）、添加入口、读不到名单时的提示和底部说明；规则选择复用[原生操作面板](../../app/lib/ui/common/native_action_panel.dart)的选中项与规则说明。设置索引、手机操控页和解除限制页的入口都经同一公开页进入。非 Android 保留原 Flutter 页面，Android 不保留旧界面回退。
- `phoneProvider` 的名单、`listedPackages` 分组、标签与默认规则、放宽前的风险确认弹层（`confirmLoosening`）、`setRule` 写回、失败提示和「添加 App」的包名与规则对话框及其校验仍由 Dart 持有，业务规则未改。原生只接收翻译后的显示字段与 `app-rule-<规则>-<序号>`、`app-rules-add` 等位置标识，包名只作为可见副标题出现，不作标识或其他字段。行点击按页面代次、主机、连接和当前名单快照校验，换主机（含切回原主机）或名单重建后旧视图与旧闭包失效；规则面板的作用域含页面代次、主机、连接、名单快照、包名、当前规则和行位置，旧面板版本与面板打开后快照变化的选择均被丢弃；风险确认后再次核对页面代次、主机、连接、名单快照和该 App 的原规则；写入期间禁用全部行。
- 原生视图加载失败时沿用整页容器的原位重试，并提供取消。[Dart 回归](../../app/test/phone/native_phone_app_rules_test.dart)覆盖分组与行数据、包名不作标识、面板选中项与说明、收紧直写与放宽风险确认（取消/确认）、风险确认期间主机往返后拒绝、写入失败提示、忙碌禁用、添加对话框校验与取消、读不到名单、原生视图重试、切主机/旧代次/旧闭包/旧面板版本/名单快照变化后的拒绝，以及非 Android Flutter 保留，已接入 `single_mode_tests`；[Flutter 页面回归](../../app/test/phone/phone_pages_test.dart)的「应用名单」分组显式固定非 Android，并以独立 `phone-app-rules` 套件接入。以上全部待 CI 验证；真机仍待核对行图标与危险色、大字号、TalkBack、面板与风险弹层手势交接。

### 开发主线：解除限制

- Android 的「设置 → 手机操控 → [解除限制](../../app/lib/ui/phone/phone_unlock_page.dart)」在 `operatingSystemProvider == 'android'` 时直接进入[原生设置整页](../../app/lib/ui/phone/native_phone_unlock_page.dart)，承载标题、副标题、任务忙碌提示、加载提示、三个解锁开关（`unlock-<规则名>`）、「银行、支付类 App」（`unlock-banks`）和最后分组脚注。开关值只来自 `policies.unlocks`，无 policies 或写入中禁用；忙碌只阻止开启，不阻止关闭。非 Android 完整保留原 Flutter 页面，Android 不保留旧界面回退；原生视图加载失败在原位提供重试与取消（`onCancel` 返回上一页）。
- `phoneProvider` 读取、postFrame `refresh`、`_busy`、任务忙碌检查、开启前的 `PhoneUnlockConfirmPage`（含 1.5 秒 hold 与免责声明）、关闭时的 `setUnlock(unlock, false)`、成功/失败 `showBriefNotice` 和「银行、支付类 App」的 `PhoneAppRulesPage` 路由全部留在 Dart，确认页与 `HoldToConfirmButton` 本次不原生化。原生只接收翻译后的显示字段、规则名位置标识和图标码点。开关使用 `awaitConfirmation` 等待权威状态；行/开关/银行入口及确认页返回处理核对页面代次、主机、连接身份、policies 快照、任务忙碌快照与忙碌态，换主机（含切回原主机）、连接或快照重建后的旧 epoch 与旧闭包均丢弃。确认页返回只接受原快照对目标规则的唯一开启变化，其他迟到重建不提示成功。
- [Dart 回归](../../app/test/phone/native_phone_unlock_test.dart)覆盖原生渲染、忙碌提示与只阻止开启、确认页取消与确认回读、关闭写回与提示、开启/关闭写失败、忙碌保护、银行入口、加载与无 policies、原生视图失败重试/取消、主机往返/连接/快照变化后的旧回调拒绝，以及非 Android Flutter 保留；已接入 `single_mode_tests`，原 `phone_unlock_test.dart` 本次不整体加入 CI。以上均待 CI 验证，本机未运行测试或构建；真机仍待核对原生开关图标与危险色、大字号、TalkBack、确认页返回手势及写回手感。

### 开发主线：Android 壳

- Android 的「设置 → 手机操控 → [Android 壳（Shizuku / ADB）](../../app/lib/ui/phone/android_shell_page.dart)」在 `operatingSystemProvider == 'android'` 时直接进入[原生设置整页](../../app/lib/ui/phone/native_android_shell_page.dart)；手机操控页、设置索引和更新弹层的入口都经同一公开页 `AndroidShellPage`。原生页沿用原页结构与行标识：顶部提示（`androidShellConfirmationNote`，总开关关闭时加 `androidShellMasterOff`）、总开关 `android-shell-enable`（`awaitConfirmation` 等待通道状态回读）、状态 `android-shell-status`、刷新 `android-shell-refresh`、操作错误 `android-shell-operation-error`、后端单选 `android-shell-backend-shizuku` / `-adb`、按条件出现的授权 `android-shell-authorize`、配对 `android-shell-start-pairing` / `android-shell-pair`、连接 `android-shell-connect-shizuku` / `android-shell-connect`、危险色停止 `android-shell-stop`，以及原折叠区的说明与事实行，原生上作为不折叠的 `android-shell-details` 分组（`android-shell-uid`、`android-shell-reason`、`android-shell-error-code` 等）。文案全部来自原有 L10n key。非 Android 保留原 Flutter 页面（状态类改为私有 `_FlutterAndroidShellPage`），Android 不保留旧界面回退；原生视图加载失败在原位重试，或经 `onCancel` 返回上一页。
- 状态与业务全部留在 Dart：`AndroidShellChannel` 的 `status/configure/requestPermission/startPairing/pair/connect/stop` 调用参数与顺序未改，`_status/_loading/_busy/_stopping/_errorCode/_read/_operation` 状态机、`AppLifecycleListener` 恢复刷新、`phoneSettingsObservingProvider`/`phoneProvider` 依赖、开启前的高风险确认、确认后手机操控未就绪返回 `disabled`、`androidShellErrorText` 错误映射，以及停止在配对/连接进行中仍可用均与原页一致。配对口令与端口的 Flutter 对话框通过 `showAndroidShellAdbInput` 两端共用，校验未改。新增页面代次：主机或连接变化时递增并重新读取状态；`_run`/`_stop`/`_refresh` 的迟到结果按代次、主机与连接身份丢弃；行、开关和单选回调另按构建时的 `phoneProvider` 快照与通道状态实例校验；`scope` 含主机、连接、状态、加载/忙碌/停止中、错误码、手机状态与代次，旧 `viewEpoch` 一律丢弃。
- [Dart 回归](../../app/test/phone/native_android_shell_test.dart)覆盖原生渲染与行标识、条件步骤、风险确认取消/确认与关闭、总开关关闭时的设置与停止、确认后未就绪返回 `disabled`、后端切换、授权、开始配对、Shizuku 连接、配对/连接对话框校验与取消、忙碌禁用与停止中禁用、连接进行中停止并丢弃迟到回复、失败错误码与不外露原始原因、刷新与恢复只读状态及旧读丢弃、主机（含切回原主机）/连接/手机快照变化后的迟到结果、旧 epoch 与旧闭包拒绝、原生视图失败重试与取消返回、非 Android 保留 Flutter；已接入 `single_mode_tests`。[Flutter 页面回归](../../app/test/phone/android_shell/android_shell_page_test.dart)显式固定非 Android 继续守护原页，原本不在 CI 清单，本次未加入。以上全部待 CI 验证，未在本机运行；真机仍待核对 Shizuku 授权返回、无线调试配对、行图标与危险色、大字号、TalkBack 以及风险弹层与对话框的手势交接。

### 开发主线：聊天文字视图与快速滚动稳定性（未发布）

- 现场：快速滑动长会话时先卡顿随后进程退出。诊断记录 `ApplicationExitInfo` 的 `reason=4`（CRASH）、`status=0`，崩溃前 PSS 为 682–762 MB；2.3.17 与 2.3.18 均有同型记录。审计确认不是每视图泄漏线程（Flutter 引擎各 `TaskQueue` 共享线程池），而是长回复拆出的多个原生文字平台视图一次全部挂载、每个视图重复加载字体/持有离屏缓冲、父级重建重发整段 model，以及平台通道处理器只捕获 `RuntimeException` 而让 `Error`（如 `OutOfMemoryError`）交给未捕获异常处理器杀进程。
- Dart 侧：[native_panel.dart](../../app/lib/platform/native_panel.dart) 以深比较 `sameNativeField` 取代浅 `mapEquals`；`_InlineMessage` 缓存不含 revision 的内容与 model，内容深比较相等（含链接目标）时复用同一 model 实例且不递增 revision，真实变化才重发；[native_message_body.dart](../../app/lib/ui/chat/widgets/native_message_body.dart) 对不换行的代码块按硬换行扫描分段并按行高估算，不再以 `double.infinity` 宽度对全文做 `TextPainter` 排版，换行文本的排版结果进入容量 24 的有界 LRU（监听系统字体变化清空）；长消息的多段原生视图（及多 band 表格）由 `_LazyNativePart` 按相对垂直滚动视口的位置惰性挂载，新挂载范围约上 0.5/下 0.75 视口、已挂载保留到约上 1.5/下 2.5 视口，远处用最近实测高度占位，选区激活时不卸载，无滚动视口时直接挂载。代码块 hybrid composition 设置未改。
- Kotlin 侧：[NativeFontPanelView.kt](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeFontPanelView.kt) 的排队面板与 [ProcessRowSnapshots.kt](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/ProcessRowSnapshots.kt) 在 `prepare`/渲染/快照路径捕获 `Throwable` 并回复错误，`disposed` 使用 `@Volatile`；[NativeActionPanelPlugin.kt](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeActionPanelPlugin.kt) 每个引擎共享一份线程安全的 `NativePanelFonts`（自定义字体缓存为 4 项 LRU）和一条后台串行队列，避免每个消息视图各自加载字体。`NativeMessageBody`/`NativeMessageCode`/`NativeMessageTable` 新增忽略 revision 的 `hasSameContent`，仅 revision 不同时只更新当前 revision 与模型，不重建视图、不重排高度；链接 span 只绑定下标并在点击时校验仍在当前 span 列表，回传当前 `activeRevision`；表格分组变化不走早退。
- 崩溃证据：[CrashEvidence.kt](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/diagnostics/CrashEvidence.kt) 在 `MainActivity.onCreate` 与 `DshFlutterEngine.getOrCreate` 幂等安装默认未捕获异常处理器，把白名单异常类型与最多 6 行应用/Flutter 类名+文件名:行号写入 `diagnostic-evidence/appErrors`（`source=platform`）后原样委托旧处理器；不写异常消息、聊天内容或系统堆栈。`EvidenceStore` 与 Dart 诊断白名单、位置正则接受这些 Kotlin/Java 位置并新增 `OutOfMemoryError`、`StackOverflowError`、`IllegalStateException`、`NullPointerException`、`IndexOutOfBoundsException`。
- 回归：[native_message_body_test.dart](../../app/test/chat/native_message_body_test.dart)、[native_message_links_test.dart](../../app/test/chat/native_message_links_test.dart)、[native_panel_placeholder_test.dart](../../app/test/common/native_panel_placeholder_test.dart) 覆盖等价重建不重发、长回复按视口挂载/释放并保持滚动高度、无换行超长代码分段有界且 `join('\n')` 还原原文、嵌套 model 深比较；Kotlin 侧新增 `NativeMessageRenderContentTest`、`CrashEvidenceTest`、扩展 `EvidenceStoreTest` 并更新 `NativeMessageBody/Code/TableTest` 设备回归；Dart 诊断测试覆盖 Kotlin 栈映射。这些 Dart 测试与原生测试类位于既有清单/单测任务，全部待 CI 验证；真机仍需复测长会话快速往返滑动的帧耗时与 PSS 峰值，并在下次崩溃后核对诊断证据是否出现 `source=platform` 的白名单元数据。

### 开发主线：不打扰模式（未发布）

- Android 的[不打扰模式](../../app/lib/ui/phone/dnd_mode_page.dart)（`PhoneDndPage`）在 `operatingSystemProvider == 'android'` 时直接进入[原生设置页](../../app/lib/ui/phone/native_phone_dnd_page.dart)，非 Android 保留原私有 `_FlutterPhoneDndPage`；公开 `dndSummary`、`PhoneChannelLabel`、`shizukuDownloadUrl` 的签名与行为不变，配对/连接弹窗经 `showDndPairDialog`、`showDndConnectDialog` 与原 Flutter 页共用。
- 状态与业务留在 Dart：`phoneProvider`、`phoneSettingsObservingProvider`、恢复时刷新、`_busy`/`_closing`/`_error`、Root 风险确认、Shizuku 官网跳转、ADB 配对/连接对话框、背景预览弹窗与预览任务过滤、keep/parallelism/视口文案均沿用原页；channel 调用的方法、参数和顺序未改，打开页面、刷新或展开折叠都不会自行选择/授权/keep/运行 su。原生页用 `NativeSettingsPage` 分组平铺原折叠区，折叠状态存在 Dart 的 `_unfolded`，通道行仅展开详情。
- 回调绑定页面代次、当前主机、连接、`phoneProvider` 的 status/policies 实例与 `_busy`/`_closing`；主机或连接变化（含切回原主机）递增代次并清错误，旧闭包、旧 scope 版本、确认对话框返回后的旧目标都被丢弃，换目标后才返回的写入结果只清 busy；繁忙时禁用写入行并拒绝重复提交，「关闭」仍可取消进行中的授权。原生视图加载失败原位重试/取消，无 Flutter 回退。
- [Dart 回归](../../app/test/phone/native_phone_dnd_test.dart) 21 用例覆盖原生行与条件块、通道选择与 Root 风险确认、授权成功/失败、ADB 配对/连接弹窗、预览/keep/parallelism/视口、关闭、旧目标/旧快照拒绝、失败重试/取消与非 Android 保留 Flutter；旧 Flutter 页相关测试显式固定非 Android 且断言保留；已接入 `single_mode_tests`。全部待 CI 验证；真机仍需核对折叠行、风险弹窗、ADB 输入与 TalkBack。

### 开发主线：伙伴记忆（未发布）

- Android 的[伙伴记忆](../../app/lib/ui/companion/companion_memory_page.dart)（`CompanionMemoryPage`）在 Android 时直接进入[原生设置页](../../app/lib/ui/companion/native_companion_memory_page.dart)，非 Android 保留私有 `_FlutterCompanionMemoryPage`。Dart 保留 `CompanionMemoryOwner`/`maintenanceWork` 监听、生命周期与 `TickerMode` 感知、3 秒 readiness 轮询、卡片缓存、来源过滤、编辑/忘记/清空弹窗及 `saveManual`/`deleteCard`/`clearNoticeMemories` 的 `expectedRowRev`、`currentValueChange`、`realityKnown` 语义；原生页用 `NativeSettingsPage` 行与 `NativeActionPanel` 承载添加、来源筛选、卡片编辑/忘记与清空通知，卡片只传展示文本、翻译标签、图标与 identity 颜色，位置 id 不携带记忆 ID，通知来源卡只读。
- 回调凭据包含页面代次、`CompanionMemoryOwner` 实例、`characterId` 与当前主机/连接；更换 owner 或角色、路由返回、页面重建、切主机/连接后旧提交被拒绝，繁忙时禁用写入并防重复；原生加载失败原位重试/取消。合计 512 runes 校验与保存冲突沿用原逻辑。
- [Dart 回归](../../app/test/companion/native_companion_memory_test.dart) 14 用例覆盖渲染/位置 id/空态/横幅、过滤、编辑保存与冲突、忘记与清空确认、通知卡只读、旧 owner/角色/主机/连接/路由拒绝、生命周期轮询、失败重试/取消与非 Android Flutter；旧 Flutter 页/owner 测试显式固定 iOS 并保留原断言；已接入 `single_mode_tests`。全部待 CI 验证；真机仍需核对长文本行高、TalkBack、轮询与弹窗手势。

### 开发主线：远程设备、会话备份、模型提供方与 Agent 登录渠道（未发布）

- Android 的[设备页](../../app/lib/ui/remote/devices_page.dart)（`DevicesPage`）在 Android 进入[原生设置页](../../app/lib/ui/remote/native_devices_page.dart)：Dart 保留 `deviceHubProvider` 读取与按主机间隔轮询（被盖住/后台时暂停，恢复后补刷一次）、设备排序与详情、登出确认弹窗、`requestDeviceLogout` 结果/异常文案、完成后重读与 SnackBar；`deviceName` 公开签名不变，排序/文案/详情/图标抽为公开函数供两版共用。旧目标（代次、主机、两种连接、列表快照、页面是否在顶层）拒绝，切换主机/连接清空折叠与忙碌；登出改为同一时间只允许一个设备（原页可并行），忙碌时全部禁用。新增 [native_devices_page_test.dart](../../app/test/remote/native_devices_page_test.dart) 并将原 `devices_page_test.dart`（`deviceName` 单测）接入 `single_mode_tests`，待 CI。
- Android 的[会话备份页](../../app/lib/ui/remote/session_backup_page.dart)（`SessionBackupPage`）在 Android 进入[原生设置页](../../app/lib/ui/remote/native_session_backup_page.dart)：Dart 保留 workspace/session 选择与主机变化重置、备份/恢复/检查/确认恢复/删除、取消与未知结果、进度/消息、错误码映射、确认弹窗与 `PopScope(canPop: !_busy)`；workspace/session 与备份菜单用 `NativeActionPanel`。回调凭据覆盖代次、主机、两种连接/client/carrier/session/store/relay backend/account，换目标与弹窗返回后复核，旧结果不更新新页面。新增 [native_session_backup_test.dart](../../app/test/remote/native_session_backup_test.dart) 20 用例，原 `session_backup_page_test.dart` 固定 iOS，原生与原备份测试均接入 `single_mode_tests`，待 CI。
- Android 的[模型提供方主页](../../app/lib/ui/providers/providers_page.dart)（`ProvidersPage`）在 Android 进入[原生页](../../app/lib/ui/providers/native_providers_page.dart)：官方 DeepSeek/OpenAI、legacy 订阅、自定义渠道与加载/错误/不支持/只读态改为原生行，打开账号/订阅/渠道详情/新增渠道/登录流程继续走原 Dart 逻辑与现有子页（订阅登录等 Flutter 流保留）。`NewChatDefaultsCard` 的保存/选择状态机抽到[共享 helper](../../app/lib/ui/providers/new_chat_defaults_actions.dart) 供 Flutter 与原生页共用，保留 `editor.active`、revision、可编辑性、继承 effort、写入顺序、refresh 后确认与错误文案；summary/官方就绪判定抽到 `providers_page_data.dart`。回调校验代次、主机/连接、readOnly 与 snapshot/status 实例，主机变化关闭旧登录 sheet。新增 [native_providers_page_test.dart](../../app/test/providers/native_providers_page_test.dart) 22 用例，原 providers/golden/new-chat 测试固定非 Android 且保留断言，已接入 `single_mode_tests`，待 CI。
- Android 的[Agent 登录渠道页](../../app/lib/ui/remote/agent_providers_page.dart)（`AgentProvidersPage`）在 Android 进入[原生设置页](../../app/lib/ui/remote/native_agent_providers_page.dart)：Dart 保留 `AgentChannel` 生命周期、`backendAuthStatus` 检查、连接/断开/确认弹窗、`resetModels`、后端刷新与模型渠道失效、状态错误/未安装/空态重试、`choose` 流程；已连接分组仅 `stored` 来源可断开，账号/API Key/全部服务商折叠/自定义地址行与原顺序一致，`agentSignsInPerService` 与共享 helper 保留。主机/连接变化会关闭旧 channel 并递增代次，迟到响应与旧回调被拒绝。单服务登录子页 `_ProviderLoginPage`、`ModelChannelsPage`、`AgentApiKeysPage` 本轮暂留 Flutter 并由原生页原样 push，待下轮接续。新增 [native_agent_providers_test.dart](../../app/test/remote/native_agent_providers_test.dart) 并接入 `single_mode_tests`，全部待 CI 与真机验证。

### 开发主线：手机技能与 Agent 设置（未发布）

- Android 的[手机技能页](../../app/lib/ui/phone/phone_skills_page.dart)（`PhoneSkillsPage`）在 Android 进入[原生设置页](../../app/lib/ui/phone/native_phone_skills_page.dart)：学习开关（`awaitConfirmation`）、导入入口、mine/drafts 计数与页签选择、技能排序与操作面板（启用/暂停/删除确认）、legacy 删除、空态/脚注、草稿过滤/排序/update 差异与接受/编辑/来源/丢弃 undo 均改为原生行与 `NativeActionPanel`；文件读取与预览弹窗抽到 `phone_skill_import.dart`，草稿丢弃逻辑抽为共享 helper。Dart 保留全部 channel 调用、导入预览/确认/错误映射、编辑返回与来源跳转、状态/提示及代次+主机+连接+listing/hidden 过期校验，主机往返/连接变化/路由离开后旧回调拒绝。详情、脚本、编辑子页暂留 Flutter 由原路由 push。新增 [native_phone_skills_page_test.dart](../../app/test/phone/native_phone_skills_page_test.dart) 并接入 `single_mode_tests`；旧页面/导入测试固定非 Android，待 CI 验证。
- Android 的[Agent 设置主页](../../app/lib/ui/remote/agent_settings_page.dart)（`AgentSettingsPage`）在 Android 进入[原生设置页](../../app/lib/ui/remote/native_agent_settings_page.dart)：状态/版本/ACP、使用与需登录跳转、禁用开关、探测/安装/修复/更新/卸载确认与进度、登录/密钥/渠道/自定义/inventory/新会话模型思考权限/Codex 扩展上下文/指令/版本等区块映射为原生行，子页与选择/确认弹层保留原 Dart 路由（部分公开页在 Android 已自动原生）。Dart 保留全部业务与写入参数，并加固 `agent_install_state`/`agent_live_state`/`channel_ops` 的旧连接/旧目标结果守卫（安装卸载进度在主机/连接变化时退役）。新增 [native_agent_settings_test.dart](../../app/test/remote/native_agent_settings_test.dart) 并接入 `single_mode_tests`；旧 Android 默认模型测试改为操作原生行，相关 Flutter 用例固定 iOS，待 CI 验证。

### 开发主线：伙伴语音设置（未发布）

- Android 的[伙伴语音/朗读设置页](../../app/lib/ui/companion/companion_voice_page.dart)（`CompanionVoicePage`，保留 `shared`/`beforePreview` 参数）在 Android 进入[原生设置页](../../app/lib/ui/companion/native_companion_voice_page.dart)：总开关（`awaitConfirmation`）、来源规则（follow/DeepSeek/系统/预设/OpenAI/自定义，保留 `ohos` 与 room 条件）、DeepSeek 音色、预设列表、克隆与录音、试听/错误/提示改为原生 toggle/radio/action/info 行；密钥与自定义字段输入弹层保留 Flutter 并以掩码状态行展示，密钥/headers/body/样本路径不进入原生模型字段，行 id 全部为位置/角色标识。
- Dart 保留 `_seen/_watch/_fill`、字段控制器与 400ms flush/dispose 补存、写入/切换/预设选择、试听与录音/克隆、样本描述、错误映射与忙碌状态；回调凭据含页面代次、主机、连接、speaker/client/os、settings/shared 快照与路由，主机或连接变化（含 A→B→A）递增代次并退休旧闭包，迟到写入/试听/录音/弹层结果不更新新页面或弹旧错误；自有弹层不增代次，外部路由返回增代次。原生加载失败原位重试/取消。
- [Dart 回归](../../app/test/companion/native_companion_voice_test.dart) 16 用例覆盖 shared/非 shared、来源与 footer、DeepSeek、预设/掩码/弹层保存取消、克隆录音失败重试、OpenAI/custom 字段与方法、试听 busy/成功/失败、总开关与写失败、旧主机/连接/快照/路由/迟到结果、原生失败重试/取消与非 Android Flutter；旧 Flutter 页面测试的 Android key 断言改为非 Android 并保留 Flutter 断言；已接入 `single_mode_tests`，全部待 CI 与真机验证。

### 开发主线：模型渠道详情与订阅（未发布）

- Android 的[渠道详情页](../../app/lib/ui/providers/provider_detail_page.dart)（`ProviderDetailPage`）与[订阅页](../../app/lib/ui/providers/subscription_page.dart)（`SubscriptionPage`）在 Android 进入[原生详情页](../../app/lib/ui/providers/native_provider_detail_page.dart)与[原生订阅页](../../app/lib/ui/providers/native_subscription_page.dart)，非 Android 保留原 Flutter 页面；公开构造不变。Dart 保留探针三态与 RPC/文案、编辑/模型/删除入口与原确认弹窗、订阅账号/signOutPending/planEnabled、模型目录与 previous official models、`ModelContextPage`、登录 sheet 轮询、登出错误分支与 `refreshAfterSubscriptionChange` 顺序；按原文未新增登录/换账号/重连/管理入口，这些仍在 ProvidersPage/共享 sheet。
- 共享 `ProviderActions.saveModel`/`delete` 增加可选 `isCurrent` 守卫（默认 null 保持原 Flutter 行为），原生页传入页面代次+主机+active/live 连接+client；`delete` 在 remove、clearKey、本地清理后分级阻止新主机清理/刷新，`saveModel` 在 update 后守卫，RPC 参数与顺序未变；`ProviderFormPage` 等子页仍暂留 Flutter。
- 回调凭据含页代次、主机、两种连接/client、AsyncValue/Provider/Subscription/Model 快照与 busy/readOnly，主机或连接变化（含 A→B→A）递增代次并退休旧闭包；确认/弹层/子页返回与迟到结果均复核，原生加载失败原位重试/取消。
- 新增 [native_provider_pages_test.dart](../../app/test/providers/native_provider_pages_test.dart)（24 处声明、循环展开 25 用例）覆盖两页状态/探针/删除/模型保存/订阅目录/上下文/登录 sheet 轮询/登出/旧目标与迟到 RPC/原生失败重试取消/非 Android；旧 providers/golden/模型/上下文/订阅/列表与 index 测试显式固定非 Android 并保留断言，`native_providers_page_test` 验证原生返回；已接入 `single_mode_tests`，全部待 CI 与真机验证。

### 开发主线：Agent 密钥表单与渠道模型编辑（未发布）

- Android 的[Agent 密钥/自定义端点表单](../../app/lib/ui/remote/agent_api_key_form_page.dart)（`AgentApiKeyFormPage`）在 Android 进入[原生表单页](../../app/lib/ui/remote/native_agent_api_key_form_page.dart)：按 claude/codex/agy/pi 显示标题、官方/vendor/自定义预设、pi 四种协议、label/URL/model/API Key、替换提示、安全说明、字段/全局错误与保存行；label/URL/model/API Key 均通过 Flutter 编辑弹层保留键盘/粘贴/校验/取消恢复体验，API Key 使用 `MaskedTextController` 且原生模型仅含掩码/已设置状态，不传 key/secret/headers。Dart 保留规范化、校验、`saveApiKey` 参数与顺序、错误码映射、`Feel.finished`、`Navigator.pop(saved)`/非 current 但 active 时 `removeRoute(route, saved)`、DiscardGuard 与 channel/controller dispose；代次+主机+连接/client+target+表单快照守卫使 A→B→A、连接替换、旧弹层/剪贴板与迟到保存失效。新增 [native_agent_api_key_form_test.dart](../../app/test/remote/native_agent_api_key_form_test.dart) 16 用例，旧密钥页测试改为覆盖原生表单入口/弹层并保留原断言，已接入 `single_mode_tests`，待 CI。
- Android 的[渠道模型编辑页](../../app/lib/ui/providers/provider_model_page.dart)（`ProviderModelPage`）在 Android 进入[原生设置页](../../app/lib/ui/providers/native_provider_model_page.dart)：模型名/上下文/最大输出/图片输入/思考开关/档位多选/容量快捷项/错误/保存/取消全部映射为 draft/toggle/info/action 行，容量快捷项用 toggle 保留「再点已选项清空为默认」语义。Dart 保留 `_result` 同一性规则、精确/格式化数字解析、`offersOff` 与思考关闭保留 levels 再开启恢复、`withReasoningEfforts` 只在集合变化时应用、校验错误、`onSave`/pop 两种入口与 DiscardGuard；回调捕获代次、主机、连接/live 连接/client/model/defaults/onSave/editRevision/saving，旧目标/旧弹层/迟到保存均不更新新页，busy 防重复与失败恢复。新增 [native_provider_model_test.dart](../../app/test/providers/native_provider_model_test.dart) 20 用例，旧模型/golden 测试固定非 Android，Android 模型入口改原生交互并验证原 update payload/摘要刷新，已接入 `single_mode_tests`，待 CI 与真机 IME 验证。

### 开发主线：模型渠道表单（未发布）

- Android 的[新增/编辑渠道表单](../../app/lib/ui/providers/provider_form_page.dart)（`ProviderFormPage({existing?})`）在 Android 进入[原生设置页](../../app/lib/ui/providers/native_provider_form_page.dart)，非 Android 保留原 Flutter 表单；公开 `ModelPickerSheet`/`showModelPicker` 不变，抽出共享 `providerModelDefaults` 与 `showProviderManualModel`/`ProviderManualModelDialog`。名称/协议/Base URL/API Key/headers/模型列表/发现/手动模型/保存/部分创建重试/丢弃守卫全部迁入原生行与弹层；API Key 与 header 值不进原生模型（只显示掩码/已设置摘要），模型编辑走已迁移的 `ProviderModelPage`，发现仍用 Flutter `ModelPickerSheet`。
- Dart 保留字段控件/校验/URL 规范化与 `ProviderActions.save(draft, existing:)` 调用参数顺序、错误映射、连接/探测状态与只读/快照守卫；回调凭据含页面代次、主机、两种连接、backend/actions、`customProvidersProvider` 快照、readOnly、edit revision、表单签名、busy 与 overlay token，A→B→A/旧连接/旧弹层/旧子页/迟到保存均失效，保存成功只 pop 自己的 route（非 current 时 `removeRoute`），卸载时 dispose 控制器并 cancelPaste。
- 新增 [native_provider_form_test.dart](../../app/test/providers/native_provider_form_test.dart) 15 用例覆盖新增/编辑预填、校验、密钥/headers 弹层与清除、发现 picker/404 fallback、手动与原生模型编辑、部分创建重试、丢弃确认、旧目标与迟到保存、原生失败重试/取消、非 Android Flutter；旧 form/golden/字段几何/onboarding/discard guard/native providers 测试显式固定或改验原生入口并保留断言；已接入 `single_mode_tests`，待 CI 与真机验证。

### 开发主线：Agent 单服务登录流程（未发布）

- Android 上 `agentProviderLoginRoute` 打开的单服务登录页（原 `_ProviderLoginPage`）改为进入[原生设置页](../../app/lib/ui/remote/native_agent_provider_login_page.dart)，非 Android 保留原 Flutter 流程，`Route<bool>`/pop 结果与调用参数 `loginBackend`、`backendAuthStatus`、`submitBackendLoginCode`、`cancelBackendLogin` 顺序不变。Dart 持有 starting/waiting/done/failed/cancelled 全状态、设备码与浏览器提示、URL 自动打开一次/复制链接、code 复制与打开、prompt text/secret 掩码粘贴弹层、select 选项、2 秒轮询、900ms done 后 `pop(true)`、重试/关闭与 1.5 秒复制状态；答案明文不进入原生模型。
- 回调凭据含页代次、attempt、主机、连接/client、channel、loginId/prompt/answer/revision 与提交状态；主机或连接变化（含 A→B→A）先释放旧 channel 再绑定新目标，迟到轮询/提交/弹层结果不 pop 新路由、不更新新页面、不重排定时器；dispose 取消全部计时器并释放 channel。原生失败原位重试/取消（pop(false)）。
- 新增 [native_agent_provider_login_test.dart](../../app/test/remote/native_agent_provider_login_test.dart) 17 用例，旧 `native_agent_providers_test.dart` 子页断言改为原生页并保留原行为覆盖；已接入 `single_mode_tests`，暂留 Flutter 的 shared model channels/custom endpoints 页面与非 Android 登录页，全部待 CI 与真机验证。

### 开发主线：手机技能详情、编辑与脚本（未发布）

- Android 的[技能详情/编辑页](../../app/lib/ui/phone/phone_skill_detail_page.dart)（`PhoneSkillDetailPage`/`PhoneSkillEditPage.skill/.draft`）与[脚本页](../../app/lib/ui/phone/phone_skill_script_page.dart)（`PhoneSkillScriptPage`）分别进入[原生详情/编辑页](../../app/lib/ui/phone/native_phone_skill_pages.dart)与[原生脚本页](../../app/lib/ui/phone/native_phone_skill_script_page.dart)，非 Android 保留原 Flutter 页；公开构造不变。详情保留描述/状态/最近结果/when/五 sections/脚本入口/编辑/聊天使用/历史恢复/删除确认与删除后 pop；编辑保留 skill/draft 两构造、8 个控制器、section 顺序、trim/CRLF 规范化、仅提交改动字段、accept edited+fingerprint、onHandled、保存中继续编辑与 DiscardGuard；长字段使用 Flutter 多行弹层以保留 IME/选择/粘贴/换行体验，原生行显示原文本。
- 脚本页按真实原页仅保留参数改名、人类可读只读步骤与移除，不新增脚本正文编辑/保存/校验/复制或新建/启停等入口；`renameScriptParameter` 的 `expectedTarget`、remove 确认/错误/返回语义不变。三页行 id 均为稳定位置标识，不把技能 name/draft id/包名/脚本原文放入 id；脚本只传展示所需人类可读步骤。
- 三页回调凭据含 generation、主机、连接、phoneChannel 与详情/listing/技能对象/编辑 revision/字段签名等快照；A→B→A、页面名字/技能对象变化、路由离开再返回均退休旧闭包，弹层打开不递增；保存/恢复/删除/改名/移除 busy 防重复，迟到结果不提示、不 pop 新路由，卸载时 dispose 控制器。原生失败沿用 NativeSettingsPage 原位重试/取消。
- 新增 [native_phone_skill_pages_test.dart](../../app/test/phone/native_phone_skill_pages_test.dart)，覆盖三页渲染/状态/字段/加载错误重试/缺失、详情删除确认与编辑返回刷新、脚本导航、编辑 skill/draft 初始化与保存参数/冲突/onHandled/丢弃/保存中二次编辑、脚本 rename wire 参数/只读步骤/移除、旧目标与迟到结果、原生失败重试/取消、非 Android Flutter；现有 `phone_skills_page_test` 与 `phone_skill_rename_pending_test` 显式固定 Linux 并保留断言，已接入 `single_mode_tests`，全部待 CI 与真机验证。

### 开发主线：模型渠道编辑（未发布）

- Android 的[添加/编辑模型渠道页](../../app/lib/ui/remote/model_channel_page.dart)（`ModelChannelPage`）在 Android 进入[原生设置页](../../app/lib/ui/remote/native_model_channel_page.dart)，非 Android 保留原 Flutter 表单；公开构造参数不变。Dart 保留 `ChannelDraft` 全部状态、DSH 凭据导入/批准、名称/多协议端点/密钥/模型发现与手动添加/测速、高级 note/model slots/auth header/transport/fallback/Pi reasoning/headers/extraEnv、目标 agent 与 DSH 切换、保存/删除/部分失败/重启提示和 DiscardGuard；`actions.save` 的完整 payload/顺序、`fits` 检查、`actions.use`/`switchAgentChannel`、DSH `giveToDsh` 与刷新均未改。
- 密钥、header 值、extraEnv 值不进入原生模型；密钥通过 Flutter `MaskedTextController` 弹层编辑/粘贴，header/env 值仅显示掩码。DSH 凭据选择/确认、模型选择、手动模型、Pi reasoning 清单、headers/env 编辑、切换风险/重启确认和删除确认暂留原 Flutter helper。`focusPiModel` 打开高级区并定位 Pi reasoning 行；原生失败原位重试/取消。
- 回调凭据含页面代次、路由、active/live 连接/client、ModelChannels 快照、channel identity/revision、draft signature/modelSourceRevision、credential/importHost、busy/saving/selecting 与 overlay token；A→B→A、旧连接/快照/弹层/剪贴板/保存/切换均拒绝旧闭包。新增 [native_model_channel_test.dart](../../app/test/remote/native_model_channel_test.dart) 17 用例，旧导入 Flutter 测试固定 iOS、原断言保留并增加原生入口断言，已接入 `single_mode_tests`，待 CI 与真机 IME/键盘/ TalkBack 验证。

### 开发主线：Agent 指令文件编辑（未发布）

- Android 的[Agent 指令文件页](../../app/lib/ui/remote/agent_instruction_file_page.dart)（`AgentInstructionFilePage`）在 Android 进入[原生设置页](../../app/lib/ui/remote/native_agent_instruction_file_page.dart)，非 Android 保留原 Flutter 页；`instructionFileName`、构造参数与 `route` 签名不变。Dart 保留 owner 身份、加载/错误/未支持提示、正文控制器、DiscardGuard、`saveInstructionFile(path,text)`、成功后 `Feel.finished` → invalidate `agentInventoryProvider(backendId)` → 更新 clean → 仅原 route 仍 active/current/同一实例时 pop，以及原错误映射。
- 因当前 Kotlin draft 的 multiline 字段未传入编辑模型，正文使用 Flutter 多行编辑弹层（12 行起、multiline、关闭自动纠正/建议），Dart 仍是正文真源；原生页只展示路径/状态/摘要与保存/取消操作，正文不进入原生模型。回调校验 mounted、route、主机、连接/client、owner、路径、代次、编辑版本/文本快照与 busy；A→B→A、owner 变化、旧弹层与迟到加载/保存均被拒绝。
- 新增 [native_agent_instruction_test.dart](../../app/test/remote/native_agent_instruction_test.dart) 16 项回归，旧 owner 测试固定 iOS 并保留断言，已接入 `single_mode_tests`；全部待 CI 与真机验证。

### 开发主线：Agent 单账号登录（未发布）

- Android 的[Agent 登录页](../../app/lib/ui/remote/agent_sign_in_page.dart)（`AgentSignInPage`）在 Android 进入[原生设置页](../../app/lib/ui/remote/native_agent_sign_in_page.dart)，非 Android 保留原 Flutter 流程；`route()`、pi→AgentProvidersPage、现有 helper 签名不变，新增共享 `agentKnownAccountAuth` 与 `agentLoginPageUri`（原 URL 白名单逻辑）。Dart 保留状态检测、账号/API key/渠道/终端方法、设备码与 agy/Claude code、Host 命令、Kiro 刷新/终端登录、切账号确认、2 秒轮询、URL 自动打开一次、复制 code 1.5 秒、错误/tail/重试/关闭、choose 与子页返回刷新；channel 调用参数/顺序与原页一致。
- code 明文仅在 Flutter 弹层编辑（关闭自动纠正/IME 学习、URL 键盘、粘贴、取消恢复），原生行只显示掩码/简短 code 与错误。失败 tail 改为常显 mono info 行，Kiro 已登录的换账号用展开行模拟 ExpansionTile；TerminalPage、API keys/channels 子页与确认弹层暂留原实现。choose 成功按原页单次 `pop()`，不改为 `popUntil first`。
- 回调凭据含 generation/attempt、主机、连接/client、channel/view/backend 快照、loginId、codeRevision 与 busy；主机或连接变化（含 A→B→A）取消定时器、按原 `_release` 语义取消运行中登录并释放旧 channel 后重绑，迟到 poll/apply/submit/复制/打开/弹层/子页结果均拒绝。新增 [native_agent_sign_in_test.dart](../../app/test/remote/native_agent_sign_in_test.dart) 22 用例，已接入 `single_mode_tests`，全部待 CI 与真机验证。

### 开发主线：插件配置（未发布）

- Android 的[插件配置页](../../app/lib/ui/plugins/config/plugin_config_page.dart)（`PluginConfigPage`）在 Android 进入[原生设置页](../../app/lib/ui/plugins/config/native_plugin_config_page.dart)，非 Android 保留原 Flutter 页；公开构造不变。原生页承载标题/hostLabel、scope/未启动/失败/不支持/加载错误/只读/fixedByFile、搜索、schema/高级分组折叠、字段摘要、空态/无匹配、文档、reset all、网页编辑、保存/放弃/重试/回滚及 busy；Dart 保留 provider watch/listen/lazy load、标题解析、layout/cache/search/userSet、SaveBar 状态机、DiscardGuard 与 dispose 时 `discardIfIdle`。
- 复杂字段控件（toggle/choice/number/text/multiline/secret/list/objectList/dict/sequence/jsonValue/bitset/readOnly viewer）暂留 Flutter `SchemaFieldView` 弹层，由原生字段行打开；弹层包装 settings/schema/字段引用/lease 版本守卫，旧快照/旧弹层/主机变化拒绝写入。fallback 字段走原生网页编辑入口，Android 无旧 Flutter 整页回退。共享 `schemaCollapsedGroupsForField` 与 `pluginConfigStatusText` 保证折叠祖先和保存状态文案一致。
- 回调凭据含代次、主机、连接/client、plugin config/settings/bundle 快照、ns、字段引用/编辑版本、dirty/busy；A→B→A、旧连接/快照/弹层/迟到保存均被拒绝。新增 [native_plugin_config_test.dart](../../app/test/plugin_config/native_plugin_config_test.dart)，旧 Flutter 夹具固定 OHOS 并保留 golden/断言，已接入现有 plugin config 清单，全部待 CI 与真机验证。

### 开发主线：MCP 服务端表单（未发布）

- Android 的[MCP 服务端表单](../../app/lib/ui/plugins/mcp/mcp_server_form_page.dart)（`McpServerFormPage`）在 Android 进入[原生设置页](../../app/lib/ui/plugins/mcp/native_mcp_server_form_page.dart)，非 Android 保留原 Flutter 页；`openMcpServerForm` 签名/返回语义不变。Dart 保留 `_initial/_base`、名称/URL/command/cwd/token/OAuth/args/headers/env 全部控制器、`_Pair` secret/ref/autoSecret、HTTP/stdio 字段裁剪、四类必填校验、`save(draft, base:)`、删除确认与 `remove(_base ?? existing)`、advanced 返回主机身份检查与 `ensure()`、DiscardGuard 和控制器 dispose。
- 原生页覆盖名称/transport/URL 或 command/cwd/认证/token 摘要/OAuth/headers/env/args/advanced/probe/restart/错误/保存取消删除；token 与 header/env 值只以掩码或已设置摘要进入原生模型，行 id 为稳定角色/位置。密钥、header/env 增改、删除确认、OAuth 确认、advanced 页与 probe 结果 sheet 暂留原 Flutter 实现；`mcp_probe.dart` 增加可选 `active` 守卫，旧 probe/restart 结果不再冒到新界面。
- 回调凭据含代次、路由、主机、连接/client、actions/rowApi、existing/base id、revision、draft signature、overlay 与 saving/deleting/dialog/child 状态；A→B→A、旧连接/base/弹层/迟到保存删除均被拒绝。新增 [native_mcp_server_form_test.dart](../../app/test/plugins/mcp/native_mcp_server_form_test.dart)，旧 connectors 测试固定 Linux 并保留断言，新增 `mcp-form` CI 套件，全部待 CI 与真机验证。

### 开发主线：MCP 高级选项（未发布）

- Android 的[MCP 高级选项页](../../app/lib/ui/plugins/mcp/mcp_server_advanced_page.dart)（`McpServerAdvancedPage`）在 Android 进入[原生设置页](../../app/lib/ui/plugins/mcp/native_mcp_server_advanced_page.dart)，非 Android 保留原 Flutter 页；公开构造与 `openMcpServerAdvanced` 返回语义不变。Dart 保留打开时 Host 的 `McpServerRowApi`、`api.read(server.id)` 与 inherited base、`McpAdvancedFields` 全部文本/选择/数值/OAuth 字段及校验、`changes(l10n)` 有序 ops、`api.write(entryId,revision,ops)`、无变更 `pop(false)`、成功 `Feel.tick`/`pop(true)`、冲突与其他错误文案、PopScope 与 DiscardGuard。
- 原生页承载标题/副标题、加载/不可用/重试、只读、tools/timeouts/reconnect/OAuth 分组、错误与保存/取消；数值编辑保留 Flutter 弹层和原输入过滤器，字段错误同时写入 detail 以确保可见。行 id 为稳定 `mcp-advanced-*`，不含 server/entry/revision。
- route/form ticket 覆盖代次、路由、主机、连接/client、api/liveApi、server、detail/fields/entryId/revision、编辑版本/签名、saving 与 overlay；A→B→A、rowApi 变化、旧弹层与迟到 load/save 均被拒绝。新增 [native_mcp_advanced_test.dart](../../app/test/plugins/mcp/native_mcp_advanced_test.dart) 14 用例，MCP 表单→高级页集成回归改为原生行操作并保留原 base/旧 save 断言，已加入 `mcp-form` 套件，全部待 CI 与真机验证。

### 开发主线：创意工坊发布（未发布）

- Android 的[创意工坊发布页](../../app/lib/ui/workshop/workshop_publish_page.dart)（`WorkshopPublishPage`）在 Android 进入[原生设置页](../../app/lib/ui/workshop/native_workshop_publish_page.dart)，非 Android 保留原 Flutter 页；构造与 `open()` 返回 true 打开我的上传语义不变。原生页将 loading/unreachable/closed/signIn/disclosure/profile/checkFailed/sending/result/unfinished/sources/form/review 全部映射为 `workshop-step-*`/`workshop-action-*` 行；Dart 保留 `_restoreOnce/_onPublishChanged/_stepOf/_coverOf`、seen/felt/editing/formEpoch/seed/carry/rechecks/cover/autoCover/letGo 状态及 provider 调用顺序/参数。
- 复杂 `WorkshopPublishForm`、封面选择/预览、来源列表/ZIP picker、披露/登录 sheet、review、放下记录确认暂留原 Flutter 子页/弹层；Android 主界面无旧整页回退。ticket 覆盖 generation/overlay/route/host/connection/client/access session/publish session/worker/account/accountId/publish state/source/input/phase/result/prepared，A→B→A、旧请求/旧渠道/新路由迟到结果均被拒绝，busy/operation token 防重复发送/重查，子页只移除本页拥有的 route。
- 新增 [native_workshop_publish_test.dart](../../app/test/ui/workshop/native_workshop_publish_test.dart) 19 用例，旧 publish/browse/mine 测试固定非 Android 并保留断言，已接入 workshop 清单，全部待 CI 与真机验证。

### 开发主线：模型上下文编辑（未发布）

- Android 的[模型上下文页](../../app/lib/ui/providers/model_context_page.dart)（`ModelContextPage`）在 Android 进入[原生设置页](../../app/lib/ui/providers/native_model_context_page.dart)，非 Android 保留原 Flutter 页；公开构造不变，只迁移真实原页的 `contextWindow` 字段，不新增 maxOutput。Dart 保留控制器、初始 `formatTokens`、`parseTokenCount`/`tokenCountError`、preset、保存 `ModelOverride` 其他字段、空且无其他字段才 clear、last 按 `subscriptionProfile` 快照计算与 pop 返回语义。
- 字段采用原生 action 行 + Flutter 编辑弹层，保留原 `[0-9kKmM., _]` 过滤器、12 字符限制、IME done、精确输入与 K/M 解析；原生页补未保存离开确认，非 Android 保持原行为。行 id 为稳定 `model-context-*`，不携带 model id/密钥。
- 回调监听 activeHost、activeConnection、readListLiveConnection、providerBackend，变化即递增 generation/revision/overlay；route/model/current/backend/client 均做 identity 校验，保存与弹层按钮复核 mounted、route、代次、文本、current 与 busy，旧 accept/cancel 不 pop 新路由。新增 [native_model_context_test.dart](../../app/test/providers/native_model_context_test.dart) 20 用例，Android 订阅模型入口改原生交互并保留详情刷新断言，已接入 `single_mode_tests`，全部待 CI 与真机验证。

### 开发主线：酒馆预设详情（未发布）

- Android 的[酒馆预设详情页](../../app/lib/ui/tavern/tavern_preset_page.dart)（`TavernPresetPage`）在 Android 进入[原生设置页](../../app/lib/ui/tavern/native_tavern_preset_page.dart)，非 Android 保留原 Flutter 页；公开 `route`、`tavernPresetProvider`、`TavernPresetPrompt`、`tavernOverridablePrompts`、`tavernPromptRoles`、`tavernPresetPrompts` 不变。Dart 保留三个生成数字与采样参数、范围/预设/自定义编辑、prefill enabled/target/text、prompts 顺序/启用/角色/inChat/depth/order/forbidOverrides、marker/content/null、步进、拖拽排序、错误与刷新。
- 原生页用 settings 行重组参数、prefill 与 prompt 摘要/操作；自定义数字对话框、prefill/prompt 文本编辑、prompt 编辑 sheet 与拖拽排序 sheet 暂留原 Flutter 实现。原详情页无添加/删除操作，未新增。行 id 为稳定位置/角色，不携带 preset id/正文。
- ticket 覆盖 generation、presetId、preset/raw、主机、active/live 连接/client、tavern、route、editVersion、overlay；prompt/order lease 另捕获 id/index/version 与 busy。主机/连接/tavern/preset 变化与外部文档变化退休旧闭包，自身写入 receipt 可 reconcile；迟到结果不写新 preset、不 pop 新路由、不弹旧错误。新增 [native_tavern_preset_test.dart](../../app/test/tavern/native_tavern_preset_test.dart) 16 用例，旧测试固定 Linux 并保留断言，新增 `tavern` CI 套件，全部待 CI 与真机验证。

### 开发主线：酒馆世界书（未发布）

- Android 的[酒馆世界书列表与条目编辑](../../app/lib/ui/tavern/tavern_lorebook_page.dart)（`TavernLorebookPage`/`TavernLorebookEntryPage`）在 Android 进入[原生列表](../../app/lib/ui/tavern/native_tavern_lorebook_page.dart)与[原生编辑页](../../app/lib/ui/tavern/native_tavern_lorebook_entry_page.dart)，非 Android 保留原 Flutter 页；`TavernLorebookTestPage` 仍从原生入口 push 原 Flutter 测试页。Dart 保留书名/排序条目摘要/关键词/常驻/启用、编辑/加条目/测试/空态/错误重试，以及 name/keys/content/secondary/order、enabled/constant、position/depth/role/logic/chance/case/whole 字段与保存/删除/测试。
- 文本字段使用原生 draft，content 通过原 `TavernMessageEditPage` 多行编辑且只传摘要到原生模型；number 按 Kotlin 实际 String payload 解析并校验范围。保存只写 `_changes`，新增写完整 `_fields`；删除确认、错误文案、DiscardGuard 保留。`TavernEntryHome` 新增默认 `currentEntry`，card/library home 检测条目移除/替换。行 id 仅位置/角色，不携带 entry id/正文。
- ticket 覆盖 generation/revision/overlay、主机、active/live 连接/client、tavern、route、characterId、home 与 entry raw 快照；A→B→A、外部文档变化与迟到结果不 pop/不弹旧错误，busy 拒绝重复保存/删除。新增 [native_tavern_lorebook_test.dart](../../app/test/tavern/native_tavern_lorebook_test.dart) 24 用例，旧 lorebook/library/narrow 测试固定 Linux 并保留断言，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆预设列表（未发布）

- Android 的[酒馆预设列表](../../app/lib/ui/tavern/tavern_presets_page.dart)（`TavernPresetsPage`）在 Android 进入[原生设置页](../../app/lib/ui/tavern/native_tavern_presets_page.dart)，非 Android 保留原 Flutter 页；公开构造、`route`、provider/helper/picker sheet 签名不变。Dart 保留 stream/selection、SillyTavern 默认项、BOM 导入与逐文件结果、invalidate、默认切换、编辑/报告/导出/删除确认、空态/错误/busy。
- 原生页用 `NativeSettingsPage` + `NativeActionPanel` 承载导入、ST 默认项、预设摘要（名称/更新时间/envelope/默认标记）与动作；文件选择/系统分享仍走现有 `tavern_chat_files.dart`，导入报告仍走 `TavernImportReportPage`，预设编辑复用已迁移的 `NativeTavernPresetPage`。行 id 为稳定位置/角色，不携带 preset id/正文。
- ticket 覆盖 generation/revision/overlay、preset/id、selection/default、主机、active/live 连接/client、tavern、route、operation serial 与 busy；自身 receipt 可 reconcile，外部变化退休旧闭包，迟到结果不写新 preset、不 pop 新路由。新增 [native_tavern_presets_test.dart](../../app/test/tavern/native_tavern_presets_test.dart) 22 用例，旧 presets/library report 测试固定 Linux 并保留断言，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：世界书测试（未发布）

- Android 的[世界书测试页](../../app/lib/ui/tavern/tavern_lorebook_test_page.dart)（`TavernLorebookTestPage`）在 Android 进入[原生测试页](../../app/lib/ui/tavern/native_tavern_lorebook_test_page.dart)，非 Android 保留原 Flutter 页；公开 `route`、`tavernBookEntryForHit`、`tavernHitReason`、`tavernHitPosition` 不变。Dart 保留多行输入、`_test` trim/ticket/busy/error/tried/result、`previewCharacterBook(characterId,text)`、`tavernCardBookProvider`、hits/overflow、命中打开条目编辑后重测上次 line。
- 多行输入使用 Flutter 编辑弹层（autofocus、2–6 行、multiline、原 hint），原生页承载输入摘要、测试、busy、错误、加载重试、无命中、命中标题/原因/位置/关键词与 overflow；命中打开原 `TavernLorebookEntryPage.route`。行 id 仅位置/角色，不携带 characterId、正文或 hit uid。
- generation/revision/documentVersion/overlay/ticketSerial 与 route/characterId/主机/连接/client/tavern 身份共同校验；book provider 变化退休旧闭包，编辑返回显式等待 book future 作自有回执对账，迟到结果不覆盖新测试。新增 [native_tavern_lorebook_test_page_test.dart](../../app/test/tavern/native_tavern_lorebook_test_page_test.dart) 15 用例，旧测试 fake 提升复用、原断言保留并固定 Linux，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆导入报告（未发布）

- Android 的[酒馆导入报告页](../../app/lib/ui/tavern/tavern_report_page.dart)（`TavernImportReportPage`）在 Android 进入[原生报告页](../../app/lib/ui/tavern/native_tavern_report_page.dart)，非 Android 保留原 Flutter 页；公开构造、`route`、`tavernImportReportProvider`、`tavernVerdictText` 不变，新增共享 `tavernReportCountName` 保持原双语映射。Dart 保留 report provider、`recheckImport(kind,assetId)` + invalidate、checking、empty/error/loading、verdict、checkedAt/renderLevel、stale、非零 counts、findings 图标/消息/路径。
- 原生页承载空报告检查、加载/错误重试、verdict 图标/tint、检查时间/render level、stale 重查、counts/findings/空 findings 与 busy；共享 schema 无标题文字色字段，verdict 语义色通过图标 tint 表达，标题沿用原生默认前景。行 id 为稳定角色/位置，assetId/正文不入 id，路径用 mono detail。
- ticket 覆盖 generation/revision/route/kind/assetId/主机/active/live 连接/client/tavern/report 快照；host/connection/tavern/report 变化退休旧闭包，recheck 返回复核后再 invalidate 同一 family，旧成功不 invalidate、旧错误不显示。新增 [native_tavern_report_test.dart](../../app/test/tavern/native_tavern_report_test.dart) 16 用例，旧 report/import files 测试固定 Linux 并保留断言，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆书签（未发布）

- Android 的[酒馆书签页](../../app/lib/ui/tavern/tavern_bookmarks_page.dart)（`TavernBookmarksPage`）在 Android 进入[原生书签页](../../app/lib/ui/tavern/native_tavern_bookmarks_page.dart)，非 Android 保留原 Flutter 页；公开构造与 `route` 不变。Dart 保留书签列表、空态、`selectSibling(chatId,nodeId)`、backup busy/gone 错误、gone 清理、成功 `Feel.tick` + `tavernJumpProvider.go` + pop 与删除。
- 原生页承载摘要、跳转/删除独立 action 行、错误/busy；行 id 仅位置，不携带 chatId/nodeId/preview。请求 ticket 覆盖 generation/chatId/route/主机/active/live 连接/client/tavern/列表快照/位置/bookmark；列表精确 remove/gone cleanup 可自对账，其他列表或路由变化退休旧闭包，迟到成功/错误不跳新聊天、不删新书签、不 pop 新路由。新增 [native_tavern_bookmarks_test.dart](../../app/test/tavern/native_tavern_bookmarks_test.dart)，旧 bookmarks/branch navigation 测试固定非 Android 并保留断言，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆用量统计（未发布）

- Android 的[酒馆用量页](../../app/lib/ui/tavern/tavern_usage_page.dart)（`TavernUsagePage`）在 Android 进入[原生用量页](../../app/lib/ui/tavern/native_tavern_usage_page.dart)，非 Android 保留原 Flutter 页；公开构造与 `route` 不变。Dart 保留 `tavernAllUsageProvider`/`tavernCharactersProvider`、名称映射、prompt/cacheHit/completion/cost/replies/unpriced、缓存百分比、token/USD 格式化、每 chat 摘要/total 与原 `TavernChatPage.route` 导航。
- 原生页承载加载/空态、总量 tokens/cache/cost/unpriced/note 与 chat action 行；schema 无尾部 value，chat total 作为 detail 最后一行展示，文字格式不变。行 id 为稳定角色/位置，不携带 chatId/characterId/标题。
- usage/character/host/connection/live connection/tavern 变化递增 generation/revision，route/current 变化也退休旧闭包；行 ticket 捕获快照/位置/chatId，导航前复核 mounted、route active/current、代次、快照身份与 chat 仍存在。新增 [native_tavern_usage_test.dart](../../app/test/tavern/native_tavern_usage_test.dart) 13 用例，旧 usage/lifetime 测试固定 Linux 并保留断言，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆快捷回复（未发布）

- Android 的[酒馆快捷回复页](../../app/lib/ui/tavern/tavern_quick_replies_page.dart)（`TavernQuickRepliesPage`）在 Android 进入[原生快捷回复页](../../app/lib/ui/tavern/native_tavern_quick_replies_page.dart)，非 Android 保留原 Flutter 页；公开构造与 `route` 不变。Dart 保留 provider/store、空态、`add(text)`、`replaceAt(index,text)`、`removeAt(index)`、删除 `Feel.thud`、原 l10n 与精确未 trim 文案。
- 抽出共享 `showTavernQuickReplyEditor`，原 `_ReplyDialog` 标题/输入 key/hint/取消保存/空值过滤/字段生命周期不变；原生页用 action 行表达编辑/删除/添加，正文不进 id，额外 error/busy 行仅 Android。
- route ticket 覆盖 route/host/active/live 连接/client/tavern；行 ticket 覆盖 generation/revision/列表快照/index/initial。列表变化退休旧闭包，唯一例外是当前写操作首个精确匹配 expected 的自身回执；弹层路由单独跟踪，外部列表/主机/连接/路由返回只关闭自己旧弹层，迟到结果不写新列表、不 pop 新路由。新增 [native_tavern_quick_replies_test.dart](../../app/test/tavern/native_tavern_quick_replies_test.dart) 14 用例，旧测试固定 Linux 并保留断言，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆玩法包（未发布）

- Android 的[酒馆玩法包页](../../app/lib/ui/tavern/tavern_packs_page.dart)（`TavernPacksPage`）在 Android 进入[原生玩法包页](../../app/lib/ui/tavern/native_tavern_packs_page.dart)，非 Android 保留原 Flutter 页；公开构造与 `route` 不变。Dart 保留 `tavernPacksProvider(withdrawn)`、按 installedPackId 分组/最新版本、逐文件导入 `importGameplayPack`、reused/错误 notice、invalidate、单文件打开、global bindings、withdrawn filter 与 pack page 导航。
- 原生页承载导入、global、加载/空态/错误重试、pack 摘要与 withdrawn switch；行 id 为稳定角色/位置，不携带 installedPackId/标题。ticket 覆盖页面/context 代次、revision、route/host/active/live 连接/client/tavern/withdrawn/pack 快照；host/connection/tavern A→B→A、packs 变化与无关路由返回退休旧闭包，文件 picker 返回后仍 fence 迟到结果/错误/卸载，busy 拒绝重复导入。
- 新增 [native_tavern_packs_test.dart](../../app/test/tavern/native_tavern_packs_test.dart) 18 用例，旧 packs 测试固定 Linux 并保留断言，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆全局正则（未发布）

- Android 的[酒馆正则页](../../app/lib/ui/tavern/tavern_regex_page.dart)（`TavernRegexPage`）在 Android 进入[原生正则页](../../app/lib/ui/tavern/native_tavern_regex_page.dart)，非 Android 保留原 Flutter 页；公开构造、`route`、`tavernRegexProvider` 不变。Dart 保留逐文件 `importRegexScripts`/notice、`tavernDisplayRulesProvider` invalidate、export/sink、delete 确认/Feel.thud、toggle、edit/test/report 导航与原六动作顺序。
- 原生页用 `NativeSettingsPage` + `NativeActionPanel` 承载标题/导入/加载错误重试/空态、脚本名称/pattern/不兼容/开关摘要与动作；文件选择、分享、规则编辑、试一下、导入体检暂留原 Flutter helper/子页。行 id 为稳定角色/位置，不携带 script id/pattern。
- route/context/row/operation ticket 覆盖代次、快照、路由、主机、active/live 连接/client、tavern、script 身份与 busy；A→B→A、脚本变化、确认框/动作面板/子页路由返回均 fence，旧 picker 错误不弹到新页，busy 拒绝重复 import/export/delete/toggle。新增 [native_tavern_regex_test.dart](../../app/test/tavern/native_tavern_regex_test.dart) 23 用例，旧 regex/edit/try 测试固定 Linux 并保留断言，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆草稿（未发布）

- Android 的[酒馆草稿页](../../app/lib/ui/tavern/tavern_drafts_page.dart)（`TavernDraftsPage({characterId})`）在 Android 进入[原生草稿页](../../app/lib/ui/tavern/native_tavern_drafts_page.dart)，非 Android 保留原 Flutter 页；公开构造与 `route` 不变。Dart 保留 drafts/character/lorebook 状态、全部/角色过滤、target 名称、`createAuthoringDraft` 原参数、文件识别与 `createAuthoringSeed` 原参数、原 l10n 错误/unsupported、空态/加载/busy 与子页返回 invalidate。
- 原生页承载标题/副标题、新草稿或从文件起稿、草稿摘要与打开操作；行 id 为稳定角色/位置，不携带 draftId/characterId/标题。route/generation/contextGeneration/revision/serial/request/overlay 快照覆盖 host、active/live 连接/client、tavern、characterId、draft 位置/对象与名称；A→B→A、数据/角色/世界书变化、卸载与无关路由返回退休旧闭包，文件 picker 单独放行后仍复核 route，旧结果不开页、不 seed、不弹旧错误。
- 新增 [native_tavern_drafts_test.dart](../../app/test/tavern/native_tavern_drafts_test.dart) 18 用例，旧 drafts 测试固定 Linux 并保留断言，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆正则编辑（未发布）

- Android 的[酒馆正则编辑页](../../app/lib/ui/tavern/tavern_regex_edit_page.dart)（`TavernRegexEditPage`）在 Android 进入[原生正则编辑页](../../app/lib/ui/tavern/native_tavern_regex_edit_page.dart)，非 Android 保留原 Flutter 页；公开构造与 `route` 不变。Dart 保留全部控制器、placement 集合、`_Phase` 四态、substitute/runOnEdit/enabled、`_fields/_changes/_dirty`、`updateRegexScript(id,changes)`、invalidate、兼容提示/gone/其他错误、无变更 pop、当前未保存字段 `_try`、DiscardGuard 与 dispose。
- find/replace/trim 使用 Flutter 多行编辑弹层，原生行显示摘要；diagnostics、placement、phase、深度、选项、保存/取消/试一下与错误/busy 均为原生设置行。行 id 为稳定字段角色，不携带 script id/正文。
- route ticket 覆盖 generation/script id/raw/route/host/active/live 连接/client/tavern，另捕获 revision、编辑 signature、overlay 与脚本列表快照；保存用 serial/operation/acceptedRaw 对账，自身刷新不误判、外部脚本变化仍退休草稿。旧弹层/迟到结果不 invalidate、不提示、不 pop 新路由。新增 [native_tavern_regex_edit_test.dart](../../app/test/tavern/native_tavern_regex_edit_test.dart) 21 用例，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆正则测试（未发布）

- Android 的[酒馆正则测试页](../../app/lib/ui/tavern/tavern_regex_test_page.dart)（`TavernRegexTestPage`）在 Android 进入[原生正则测试页](../../app/lib/ui/tavern/native_tavern_regex_test_page.dart)，非 Android 保留原 Flutter 页；公开构造与 `route` 不变，新增仅测试用 `runDisplay` seam。Dart 保留 `RegexWorker` 首次创建/卸载 close、强制 `_rule`、`RegexEngine.applyDisplay` 原参数、ticket/busy/error/result、warnings/replacements/output、find/replace 与 macros 提示。
- 原生页承载摘要、多行输入弹层（autofocus、3–8 行、multiline、原 hint）、测试、busy、错误、warnings、无替换与输出；空输出用替换次数标题满足 Kotlin info.title 非空约束。行 id 为稳定角色，不携带 script id/正文。
- generation/revision/overlay/ticketSerial 与 route/script/id/raw/host/active/live 连接/client/tavern 快照共同校验；异步结果与弹层返回复核 mounted、route、代次、script/raw、ticket/overlay/busy，旧结果不覆盖新测试、不 pop 新路由。新增 [native_tavern_regex_test_test.dart](../../app/test/tavern/native_tavern_regex_test_test.dart) 15 用例，编辑页试一下断言改原生入口，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆草稿历史（未发布）

- Android 的[酒馆草稿历史页](../../app/lib/ui/tavern/tavern_draft_history_page.dart)（`TavernDraftHistoryPage`）在 Android 进入[原生历史页](../../app/lib/ui/tavern/native_tavern_draft_history_page.dart)，非 Android 保留原 Flutter 页；公开构造与 `route(source)` 不变。Dart 保留 `_versions` future、加载/空态/错误重试、`_operation/_busy`、恢复确认、`tavernNewId` operationId、`restoreAuthoringRevision(physicalResourceId, revision, expectedAuthorityRevision, operationId)` 参数与顺序、receipt 三种结果、authority_conflict/其他错误、notice、`tavernCharacterDetailProvider` invalidate 与 `_versions=_read()` 刷新。
- 原生页承载标题/副标题、版本 revision/current/time、恢复操作、busy/notice/error；恢复确认暂留 Flutter AlertDialog。行 id 为稳定位置，不携带 physicalResourceId/domainId。
- ticket 覆盖 generation/source/physicalResourceId/route/host/active/live 连接/client/tavern/revision/overlay/busy/future/version/current；source/路由/主机/连接变化退休旧闭包，overlay 单调 token + open 状态防止旧确认 finally 污染新 overlay，迟到结果不 notice、不 invalidate、不 pop 新路由。新增 [native_tavern_draft_history_test.dart](../../app/test/tavern/native_tavern_draft_history_test.dart) 16 用例，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆运行记录（未发布）

- Android 的[酒馆运行记录页](../../app/lib/ui/tavern/tavern_runs_page.dart)（`TavernRunsPage`）在 Android 进入[原生运行记录页](../../app/lib/ui/tavern/native_tavern_runs_page.dart)，非 Android 保留原 Flutter 页；公开构造、`route(chatId)` 与 `limit=100` 不变。Dart 保留 `readAgentRuns(chatId,limit)`、family label/icon/line、danger、raw JSON 与 Flutter sheet。
- 原生页承载标题、加载/空态/错误重试、运行摘要与 raw 记录操作；行 id 为稳定位置，不携带 run id/nodeId。route ticket 覆盖 generation/chatId/route/host/active/live 连接/client/tavern，row ticket 另捕获 revision、列表快照、位置、run 实例/id/nodeId；read serial、sheet overlay token 与自身返回 skip 标志拒绝迟到结果，卸载后忽略回调。新增 [native_tavern_runs_test.dart](../../app/test/tavern/native_tavern_runs_test.dart) 12 用例，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆玩法包详情（未发布）

- Android 的[酒馆玩法包详情页](../../app/lib/ui/tavern/tavern_pack_page.dart)（`TavernPackPage`）在 Android 进入[原生详情页](../../app/lib/ui/tavern/native_tavern_pack_page.dart)，非 Android 保留原 Flutter 页；公开构造与 `route` 不变。Dart 保留 catalog(true)、installedPackId 过滤、版本切换、`exportInstalledGameplayPack`/sink、withdraw 确认/expected/operationId/invalidate、global bindings、cast import、resources/declaration issues、loading/not found/removed/error/busy。
- 原生页承载版本、global、cast、resources/declaration、导出/撤回与状态；版本选择、withdraw/cast 确认、issues sheet 与 global bindings 子页暂留原 Flutter helper。`tavern_pack_widgets.dart` 的 confirm/issues 增加可选 route observer，cast helper 增加可选 tavern/owns/waitForIssues，默认行为与 API 参数不变。
- route/data ticket 覆盖 generation、packRef、route、主机、active/live 连接/client、tavern、AsyncValue/list/version 对象身份、位置、availability domain/revision；pack/version/host/connection/tavern/route 变化退休旧闭包，busy 拒绝重复 export/withdraw/cast，被覆盖路由拒绝迟到 export/sink。新增 [native_tavern_pack_test.dart](../../app/test/tavern/native_tavern_pack_test.dart) 25 用例，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆玩法包绑定（未发布）

- Android 的[酒馆玩法包绑定页](../../app/lib/ui/tavern/tavern_pack_bindings_page.dart)（`TavernPackBindingsPage`）在 Android 进入[原生绑定页](../../app/lib/ui/tavern/native_tavern_pack_bindings_page.dart)，非 Android 保留原 Flutter 页；公开构造与 `route` 不变。Dart 保留 snapshot/loadError/rows/busy/operation、排序与全部 edit、expected/operationId、committed/conflict/timer/details/unanswered、scope+packs invalidate、add/version/enable/remove/reset/cast/reorder/preview 与 DiscardGuard。
- `_edits()` 保持 reorder 在先，随后按 rows 顺序 create/selectVersion/remove|setEnabled/resetOnce/setCastImports；`updateGameplayBindings` 仍传原 scope target、snapshot.token、operationId、edits，成功后 invalidate 顺序仍为 scope 后 packs。原生页使用合法 settings kind，启用态为独立 toggle；add/version/cast/actions sheet 与 preview 子页暂留原 Flutter helper。`showTavernActions` 增加可选 route observer，原调用行为不变。
- ticket 覆盖 generation/revision/serial、route/current、host/active/live 连接/client/tavern、snapshot identity/scope、packs identity、row identity/index/packRef、busy 与 overlay；上下文变化清空旧 snapshot 并 reload，catalog 变化保留本地 edits 但退休旧闭包，版本/cast 子弹层不误退休。新增 [native_tavern_pack_bindings_test.dart](../../app/test/tavern/native_tavern_pack_bindings_test.dart) 28 用例，旧 packs fake 提升复用并保留断言，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆玩法包组合预览（未发布）

- Android 的[酒馆玩法包预览页](../../app/lib/ui/tavern/tavern_pack_preview_page.dart)（`TavernPackPreviewPage`）在 Android 进入[原生预览页](../../app/lib/ui/tavern/native_tavern_pack_preview_page.dart)，非 Android 保留原 Flutter 页；公开构造与 `route` 不变。Dart 保留 `resolveGameplayConfig(context, proposedScopes, validateCurrentState)`、sources/definitions/conflicts/fieldSources/resources/currentState、definition issues、`_plain` 递归、state validated/valueExists/issues 与错误/加载。
- 原生页承载标题/副标题、加载/错误重试、来源/定义/冲突/字段/资源/当前状态与 note；Kotlin 拒绝空标题，纯文本行使用非空「·」标题 + selectable mono detail。definition issues sheet 暂留原 Flutter helper；行 id 为稳定角色/位置，不携带 pack id/路径/正文。
- proposed 深拷贝为请求快照；activeHost/activeConnection/liveConnection/tavern 监听、didUpdateWidget 输入快照与 route 代次共同 fence。issues 弹层记录自己的 route，覆盖返回显式退休并重载，context 变化只关闭自己弹层，不 pop 替代路由。新增 [native_tavern_pack_preview_test.dart](../../app/test/tavern/native_tavern_pack_preview_test.dart) 21 用例，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆独立世界书列表（未发布）

- Android 的[酒馆世界书列表](../../app/lib/ui/tavern/tavern_lorebooks_page.dart)（`TavernLorebooksPage`）在 Android 进入[原生世界书列表](../../app/lib/ui/tavern/native_tavern_lorebooks_page.dart)，非 Android 保留原 Flutter 页；公开构造、`route`、`tavernLorebooksProvider` 与共享 binding tile/picker 不变。Dart 保留逐文件 import/notice/invalidate、global bind/unbind 顺序、export/sink、删除确认/先解绑后删/Feel.thud/invalidate、打开条目与报告导航。
- 原生页用 `NativeSettingsPage` + `NativeActionPanel` 承载标题/导入/加载错误重试/空态、世界书摘要/global、打开/绑定/报告/导出/删除；文件 picker、分享 sink 与 `TavernLibraryBookPage` 条目页暂留原 Flutter helper/子页。行 id 为稳定角色/位置，不携带 book id/标题。
- ticket 覆盖 generation/revision/route/host/active/live 连接/client/tavern、AsyncValue/books/global 列表身份、位置与 book 对象；operation serial + busy lease 防重复，文件 picker 返回保留当前 import lease，动作/确认 overlay 纳入跟踪。新增 [native_tavern_lorebooks_test.dart](../../app/test/tavern/native_tavern_lorebooks_test.dart) 23 用例，旧 lorebooks/binding 测试固定 Linux 并保留断言，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：世界书条目主页（未发布）

- Android 的[世界书条目主页](../../app/lib/ui/tavern/tavern_library_book_page.dart)（`TavernLibraryBookPage`）在 Android 进入[原生条目主页](../../app/lib/ui/tavern/native_tavern_library_book_page.dart)，非 Android 保留原 Flutter 页；公开构造、`route`、`TavernLibraryBook`、provider 与 `TavernLibraryBookHome` 不变。Dart 保留标题/空态/note、条目摘要/关键词/常驻、`home.update(tavern,index,{'enabled':on})` 后 `home.refresh(ref)`、添加/编辑 `TavernLorebookEntryPage.routeIn` 与错误重试。
- 原生行 id 仅稳定角色/位置，不携带 bookId/entry id/正文。书快照替换递增代次；写操作另校验 revision、busy、provider 快照、entry index/raw，迟到结果不 refresh、不弹旧错误；子页 overlay 返回只做带代次/overlay 的清理，旧闭包不能打开新页面，`_closeOverlays` 不弹出替代路由。新增 [native_tavern_library_book_test.dart](../../app/test/tavern/native_tavern_library_book_test.dart) 17 用例，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 开发主线：酒馆草稿编辑（未发布）

- Android 的[酒馆草稿编辑页](../../app/lib/ui/tavern/tavern_draft_page.dart)（`TavernDraftPage`）在 Android 进入[原生草稿编辑页](../../app/lib/ui/tavern/native_tavern_draft_page.dart)，非 Android 保留原 Flutter 页；公开构造与 `route` 不变。Dart 保留 draft/runs 读取、选择依赖、预览校验、apply/save-as/rebase/remove/delete、AI run 订阅/重连、历史/提示词/试玩/导出导航、结果文案、busy、DiscardGuard 与迟到结果 fence。
- 原生页承载字段摘要、保存/另存为/历史/试玩/导出/删除与 AI 操作；单条变更 before/after、AI 对话/历史全文、提示词预览、试玩、角色页与打包导出暂留 Flutter 弹层/子页。行 id 为稳定位置/角色，不携带 draftId/标题/正文。
- 新增 [native_tavern_draft_test.dart](../../app/test/tavern/native_tavern_draft_test.dart) 23 用例，覆盖读取/校验/apply/save-as/rebase/delete/AI 流式完成、历史/提示词/试玩返回刷新、DiscardGuard、busy、A→B→A 与迟到结果，已加入 `tavern` 套件，全部待 CI 与真机验证。

### 原生界面验证分工

- [子代理目录](../../app/lib/ui/agents/lineage_sheet.dart)只传完整标题、简短状态和完整读屏信息，Android [设置行](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSettingsRow.kt)按实际宽度省略。窄屏、大字号、视图复用和 Pi 多选回读由 [Android 设备测试](../../native/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSettingsRowTest.kt)覆盖；加号网格临界值由 [Kotlin 单测](../../native/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/PlusGridModelTest.kt)覆盖。上述新增项待 CI 验证。
- [工作流](../../.github/workflows/pocket.yml)在主线签名前要求原生设备测试通过。主聊天读取、连接资格和诊断默认值仍按双配置验证，独立功能页、外部 Agent 状态和纯链路测试按默认配置跑一次。Flutter 保留实际通道、Dart 业务和非 Android 布局回归。

### 开发主线：会话抽屉列表

- Android 的[会话抽屉列表](../../app/lib/ui/shell/drawer/native_drawer_list.dart)整体改为一个原生 `ListView`（`dsh/native/session_list`），承载 DS Bot 前导行、置顶、日期分组、文件夹标题与折叠、成员、筛选结果与空态；不再是每行一个平台视图，也不嵌套第二个滚动列表。分组、排序、筛选、多选、文件夹和所有业务动作仍由 Dart 管理；非 Android 保留原 `ListView.builder` 与任意 `leading` 组件。
- 跨端只传显示字段与不透明整数行标识，会话 ID 和文件夹 ID 不出 Dart。回调按 `viewEpoch`、`revision`、事件序号、行下标与行标识五重校验，并用当前 `SessionSummary` 实例比对，主机或连接变化、同 ID 替换、筛选移动和隐藏路由的旧点击都不能操作新数据。只读态在 Dart 与原生两侧都禁长按。
- 原生侧按 6 种行类型复用视图、稳定 ID、恢复滚动到顶部仅在筛选或换代时发生，并复用现有触摸处理拒绝「按下后模型已换」的点击；TalkBack 提供 Button 类名、选中/勾选/展开状态。[Dart 回归](../../app/test/drawer/native_drawer_list_test.dart)与[设备回归](../../native/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSessionListTest.kt)已接入 CI 并待实跑；真机仍需核对横推关闭与纵向滚动的方向判定、返回手势、大字号行高和断网重连后的滚动位置。

### 开发主线：聊天输入编辑器

- Android 的[聊天输入编辑器](../../app/lib/ui/chat/native_composer_editor.dart)（`dsh/native/composer_editor`）替换原 Flutter `TextField`，普通与全屏、DSH 与外部 Agent、新旧对话统一走原生实现，不再保留 Android 旧输入框回退；非 Android 的 `TextField` 配置逐字保留。原生加载失败在原位提供明确重试。
- `TextEditingController` 仍是草稿真相源。模型带单调 `viewEpoch`、`revision`、仅非回显编辑才推进的 `externalRevision` 与 `ackInputSeq`：纯回显不改文字、光标或组合区，避免输入被打断；原生 `edit` 快照（文本、选区、组合区、递增序号）按代次与序号去重，控制器被外部规范化时回推一次修正。切会话/控制器、重试和销毁后的旧回调一律拒绝。
- 焦点双向桥接保留既有硬件键链路（Ctrl/⌘+Enter 发送、双击 Esc 停止、全屏 Esc 退出、组合输入期间不发送）；只读与听写期间拒绝 IME 写入与粘贴/剪切但保留复制和选字；`commitContent` 按 PNG/JPEG/GIF/WebP 白名单校验、申请并释放 URI 读权限、有界读取后走原 `onContentInserted`。全屏复用同一编辑器 State、平台视图与输入连接。
- [Dart 回归](../../app/test/chat/native_composer_editor_test.dart)与[设备回归](../../native/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeComposerEditorTest.kt)已接入 CI 并待实跑；真机待验收 Gboard/搜狗组合上屏、长按系统粘贴、输入法图片插入、实体键盘行为、杀进程恢复与重试后的草稿同步。

### 开发主线：默认主题材质与侧栏首帧

- 默认主题的玻璃模糊改用按参数缓存的直接 `ui.ImageFilter`，使同一 `BackdropGroup` 内的顶栏胶囊共享一次背景采样/模糊 pass；此前每枚胶囊各自解析带自身边界的配置，是默认主题明显比 `paper`、`outlined` 主题包卡顿的主因。自定义主题包的饱和度合成与各包参数保持不变，减少透明效果、系统高对比度和关闭模糊时仍完全不创建 `BackdropFilter`。
- 默认[用户气泡](../../app/lib/ui/chat/widgets/message_surface.dart)不再是实心色块：改为竖向半透明渐变加 0.8 发丝边的静态材质，复用原有 `DecoratedBox`，每条消息零背景采样、零额外合成层、无逐条 painter；关闭模糊或高对比度时退化为不透明 AA 底色。文字与引文在六套预设强调色、浅深两色下按渐变端点核算对比度不低于 4.5，主题包的 `userBubbleStyle` 分支未改。
- [首页侧栏](../../app/lib/ui/shell/home_shell.dart)在手指按到左缘或菜单键区域时，先在完全离屏位置预热抽屉/快捷面板，让原生筛选条与列表提前合成，松手未打开即恢复隐藏、暂停 ticker 与语义；同时把关闭态的全屏遮罩显式排除出语义树，避免残留可点击的不可见关闭按钮。相关回归见 `sliding_glass_test.dart`、`theme_seams_wiring_test.dart` 与已接入 CI 的 `home_shell_perf_test.dart`，真机帧耗时与首帧观感仍待同机测量。
- `0abe161e` 让默认主题的[滑动玻璃](../../app/lib/ui/theme/glass.dart)在弹层或侧栏首次可见到关闭前保持同一材质，关闭与离屏预热时不采样背景；主题包保留移动时实色底与停稳后淡入。`sheet_glass_test.dart` 已加入 CI 清单，Flutter 回归待 CI 验证，真机帧耗时仍待同机测量。

### 开发主线：原生弹层首帧占位与目录排版

- [子代理目录](../../app/lib/ui/agents/lineage_sheet.dart)的 Android 行不再被 `workbuddy / kimi-k3.2-flash` 这类长路径挤成多行：标题与详情各按实测宽度收敛到单行，详情优先保留短模型名（`compactSubagentModelName`），完整未截断标题与 `provider / model` 保留在语义标签和详情页；非 Android 副标题同样改为最多两行并显示短模型。层级、状态、时长、下级数量与打开行为不变。
- [加号面板](../../app/lib/ui/chat/widgets/plus_panel.dart)与原生 [网格](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativePlusGrid.kt)共用同一列数规则（最多 4 列，窄屏或大字号降到 3/2 列），内置入口不再硬挤一行，插件区与之对齐；实测宽度导致列数变化时原生只重建一次网格，避免测量循环。
- [NativePanel](../../app/lib/platform/native_panel.dart)新增可选 `placeholder`：首次 `render` 成功前以同尺寸静态覆盖层遮住平台视图，成功后原位移除且不重建视图、不跳高，失败或超时撤除并走原有重试；默认不传时其他面板行为不变。回归见 `native_panel_placeholder_test.dart`、`native_plus_grid_test.dart`、`NativePlusGridTest.kt`，`lineage_test.dart` 与 `plus_panel_test.dart` 的过期 golden 暂按名字排除，待桌面刷新基线。

### 开发主线：内置 ACP CLI 与字体优先级

- Kiro CLI、Perch、Devin 不再只是预设壳子。`~/.local/bin` 下的官方安装位置会被检测并启动（仅这三个后端在求值时补 PATH，不改全局 `process.env`）；Perch 与 Devin 的本地凭据文件只做限 64 KiB 的非空探测，不判断过期也不回传 token，Kiro 不伪造登录态。无头/远程登录分别展示 `kiro-cli login --use-device-flow` 与 `devin auth login --force-manual-token-flow`，均不自动执行；未登录错误归 `agent-backends/login-required` 并落到登录引导。
- 权限与历史按真实能力处理：Perch 不再追加合成 bypass，计划审批（`think`）与提问（`other`）不再被自动批准；Devin `bypass`、Perch `take_the_wheel`/`full_access` 走风险确认。厂商自带 `status`/`usage`/`mcp`/`agents` 等斜杠命令不再被 Pocket 空面板替换；不支持 `session/list` 的后端显示专属说明而非「暂无历史」，缺 `updatedAt` 不再显示 1970，空 `session/resume` 回放不再清空已缓存会话。legacy `session/set_model` 只在服务端确认后才更新读回，档位切换在所有 ACP 后端读回核对，不一致报未确认。进程组按 SIGTERM→SIGKILL 回收。inventory 不再显示假 0 和永久 pending，改为 CLI 自管与状态未由 ACP 回报。
- 回归：`runtime/tests/pocket-builtin-acp.test.mjs`、`runtime/tests/pocket-cli-recognition.test.mjs` 已在既有 CI 步骤中，新增 home-bin、原生 Perch mode、误批准、登录码、历史 unsupported、模型读回、进程组与临时 HOME 隔离用例；Dart 侧 8 个已入 `session_tests` 的文件覆盖上述行为。真实厂商账号、OAuth 流程、各 CLI 的 authMethods 与真实 Perch mode 列表仍需真机/厂商验收，不得据 fixture 声称已通过。
- Perch 模型选择：Perch 2.4 的 ACP 不返回模型、也没有切换方法，原先模型面板为空。宿主与桥的 vendor ACP 后端现为 `acp:perch` 列出 Standard / Standard 1M / Pro / Pro 1M，读取 `cli-settings.json` 的 `roostChoice`（手动固定的 `manualModelOptionId` 显示为当前项）。切换写回该文件并在空闲时重启进程、`session/load` 同一会话，回放不转发；忙碌、设置损坏或重载失败时拒绝并保留原进程。App 侧沿用通用 `capabilities.models` 读回，无改动。细节见[外部 CLI 的 ACP 接入](agent-cli-acp.md#perch-模型选择未发布)。回归在 `pocket-builtin-acp.test.mjs`，待 CI 验证；真实账号下模型生效待真机验收。
- 字体选择新增「跟随主题」默认档（`followTheme`）：未存过偏好或值不可识别时生效，不静默迁移旧选择；显式选择系统无衬线、思源黑体或各等宽字体时，主题包的 uiFont/readingFont/headingFont/codeFont 家族角色不再覆盖用户选择，但 `headingWeight`、`headingScale`、`readingScale`、`codeScale` 等排版度量继续生效。Flutter 正文/标题/代码/diff/终端与 Android 原生消息、设置行、字体选择器使用同一出口，`NativeFontPickerPlugin` 同步支持 `followTheme` 的主题字体预览。回归 `app/test/settings/font_priority_test.dart` 已接入 CI，其余字体用例仍在既有清单。

### 开发主线：折叠吸顶、思考深度横向条与回合结束口径

- 长代码块之外的 [回合过程](../../app/lib/ui/chat/widgets/turn_process.dart) 与 [工具组](../../app/lib/ui/chat/widgets/tool_group.dart) 改用既有 [DisclosureColumn](../../app/lib/ui/chat/widgets/disclosure_column.dart)：展开滚动时收起按钮吸顶跟随，动画交接沿用思考块同一包装链，收起不再要求先翻回顶部。回归在既有 `app/test/chat/disclosure_column_test.dart`，随 CI 运行。
- Agent「选择模型」弹层的思考深度不再是竖排 `NativeOptionList`：Android 走 [NativeComposerStrip](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeComposerStrip.kt) 新增的 `levels` 模式（一行胶囊、可横向滚动、选中高亮描边，无 `BackdropFilter`、无持续动画），与 DSH 的 `SegmentedPill` 同口径；`quote/draft/hive/modes/filters/readonly` 既有契约未动。非 Android 仍用 `AgentEffortPicker`（横向分段或换行胶囊）。`_pickEffort` 的会话/主机归属校验、Pi 不允许选默认档、读回不一致提示、revision 与 event 双水位、重试后水位清零全部保留。回归 `app/test/agents/native_agent_effort_test.dart`、`app/test/agents/agent_effort_layout_test.dart`、`NativeComposerKeyTest.testEffortLevelsScrollHighlightLockAndStaleRevision` 已接入 CI 清单。
- 外部 Agent 手动点「停止生成」不再提示「引擎重启过，本轮已中断」。折叠层按 hub 广播的 `turn.cancel.request` 区分：有人停止过的回合与后端自报 `aborted` 一律记为 `aborted`（界面「已停止」、通知 `AlertKind.stopped`），只有没人停止过的 `interrupted` 才归因引擎重启；会话切换或重放时上一回合的取消记录不会串到下一回合。回归见 `packages/dsh_client/test/agent_transcript_test.dart`（已在 CI 清单）。
- 会话抽屉文件夹行的读屏状态改用 API 19 起可用的 `ACTION_EXPAND`/`ACTION_COLLAPSE` 动作并接管该动作触发切换；API 36 的 `setExpandedState` 只在版本守卫后附加，CI 的 API 30 模拟器不会命中高版本分支。设备断言改为校验 `actionList` 成员，不再引用不存在的布尔属性。TalkBack 实际播报待真机验收。
- 项目独立化：上游 DSH Go 仓库已删除，README（中英）、`THIRD_PARTY_NOTICES.md`、`AGENTS.md`、设计文档与使用指南统一改为独立维护口径，失效的上游 compare/commit 链接改为提交号历史表述，`runtime/agent-host` 与 `runtime/media/dsh-media` 的包元数据指向本仓库；App 内开源许可页同步。`go.chimneys.ai` 系列是在线服务地址，不属于上游仓库依赖，保持不变。

### 2.3.18：子代理发送权限

[聊天页](../../app/lib/ui/chat/chat_screen.dart)在 Android 将「允许给子代理发消息」并入输入区胶囊条。权限警示固定在左侧，授权胶囊与快捷操作一起横滑；生成中或横屏输入时，授权胶囊移到仍可见的状态区。只读会话不显示，其他平台保留原开关。

[授权胶囊](../../app/lib/ui/chat/widgets/native_subagent_grant.dart)复用 [原生输入条](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeComposerStrip.kt)的受控开关。Android 只收到显示字段，不接收会话标识或草稿。写入仍走 `subagentSendGrantProvider`，切换主机、连接或会话后拒绝旧点击。原生加载失败仅提供重试。横屏键盘、读屏与大字号观感待真机确认。

### 2.3.18：Android 会话顶栏

[主聊天与外部 Agent 顶栏](../../app/lib/ui/chat/native_chat_header.dart)在 Android 使用同一 [Kotlin 控件](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeChatHeader.kt)。菜单或返回、标题与状态、任务、成员、模型、蜂群、通话和宽窗详情按可用性展示；窄屏先压缩文字，再横滑。Dart 核对主机、连接、会话、版本和事件，加载失败只重试，其他平台保留现有顶栏。

- `1eea2a10` 只登记待办，并未实现开关。现已移除 Android 顶栏重复的「新对话」键，保留右滑菜单、输入区和其他平台的入口及几何回归。
- [设置 → 语音 → 语音通话](../../app/lib/ui/settings/voice_settings_page.dart)新增「会话界面语音通话」，新装和旧存档均默认关闭，开关只影响顶栏。外部 Agent 限已连接且空闲的活跃会话；仅跟随本次消息的回显，不唤醒、排队或替人审批。听写、按住说话及其他通话入口不变。
- 窄屏、大字体、TalkBack、切主机和真实通话待实机确认。

### 2.3.18：会话自动化任务

- `5b7f95db` 和 `865f239f` 已提供全局任务详情和目录；会话顶栏与概览原先仍打开 Flutter 快捷面板。现在两个入口都在 Android 打开[会话任务页](../../app/lib/ui/chat/native_header_schedule.dart)，复用原生设置页，保留近期运行时间、过期提示、刷新重试、立即运行和管理。非 Android 继续使用原面板。
- [任务来源](../../app/lib/state/header_schedule_state.dart)按会话和连接区分。同一连接刷新失败保留上次结果；旧快照不能直接发送。目标协议走 `schedule/run`，旧协议仍向原会话排队发送；不自动补发。
- `17ff5908` 已迁移重复类型、对话、工作区和[时区搜索](../../app/lib/ui/features/schedule_editor/native_schedule_zone.dart)，不包括主表单或日历控件。现在 Android 新建和编辑都从[同一编辑器](../../app/lib/ui/features/schedule_editor/schedule_editor_page.dart)进入[原生表单](../../app/lib/ui/features/schedule_editor/native_schedule_editor.dart)。名称、指令、间隔和 Cron 输入同步到草稿，不触发保存。校验错误定位到表单行，原有设置的逐行保存行为不变。
- [日期和时间](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeScheduleWheel.kt)按日历分量传递，不用手机时区换算；日期从任务时区的当天到第五年年底。[星期和每月日期](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeScheduleDays.kt)多选至少一天。[原生选择页](../../native/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeSchedulePicker.kt)只在完成时返回选择，返回键取消，失败显式重试。非 Android 仍走原表单和面板。
- 提交、时区与夏令时校验、运行预览和冲突处理共用原有 Dart 逻辑；审批卡、放弃修改确认和模型选择沿用现有组件。等待目录基线时切主机不能继续发送。[2.3.18 正式流水线](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51504067674)通过两种会话模式、34 个任务编辑器用例和 186 个 Android 11 设备用例。键盘输入法、窄屏大字、TalkBack、跨时区及重连仍需实机验收。

### 2.3.18：CLI 和历史分支核对

- 内置 Devin、Perch、Kiro 按后端 ID 读取[官方标志](../../THIRD_PARTY_NOTICES.md)，不按显示名匹配。Kiro 在本机桥和独立宿主上调用只读 `whoami`，终端返回后重新检测；只传状态，无法判断时保留人工确认入口。双端合成用例待 CI，未使用真实账号验证。
- 2026-12-24 修复 Kiro 登录状态识别：探针的 fail-closed 代理环境下 Kiro 3.14 只返回 `accountType` 和 `region`、`email` 为空，解析现接受身份字段或 `region`/`startUrl` 作为证据，仍拒绝仅 `accountType`、未知类型、API key、失败退出码与坏输出。本机真实 CLI 探针返回 `ok`，`pocket-cli-recognition.test.mjs` 定向 16 项通过；其他平台与账号待 CI/真机复核。
- 2026-12-24 刷新远端后按祖先关系核对 28 个未直接合并的远端分支。15 个归到 `8bb3b7a6`（`6534f590` 以发布快照纳入并补强），5 个归到 `fbb2f955`（`13de5c0d` 纳入），另两个早期集成点 `b67dd5b5`、`c32dfdf8` 的代码由后续版本承接。恢复[设计原稿](native-session-production-switch.md)和[历史核验记录](native-progress-2026-12-19-s1bc.md)；`8f7d78b0` 的蜂群交接与原工作区未跟踪副本逐字相同，保留原件，链接到远端提交。
- 其余为 Flutter 参考线、专用旧签名流程 `c26bf881` 和两条依赖升级提案 `393987dc`、`39346c1c`。不将参考架构、一次性签名任务或未经验证的运行时锁文件更新并入本轮功能。

### 开发主线：Agent 预设编辑器（未发布）

- `8e3b3206` 迁移了[预设列表和操作菜单](../../app/lib/ui/features/agent_presets_page.dart)，未覆盖表单。新建、复制、编辑现在从同一入口进入[原生预设表单](../../app/lib/ui/features/preset_editor/native_preset_editor.dart)。基础预设复用原生单选页；工具、技能和上下文按原有规则分组。`d2bb6c74` 给原生草稿行增加可选的自动跟随，标识手动编辑后不再接受派生值，编辑已有预设时锁定标识。
- [原有编辑器](../../app/lib/ui/features/preset_editor/preset_editor_page.dart)负责校验、放弃确认、生成组合包与显式发起创造模式会话，不新增直接安装接口。换主机或客户端后需重新打开，读取错误原位重试。非 Android 保留原表单。预设功能、创建归属、原生输入法组合区域与自动标识回归待 CI 验证。

### 待迁移范围

- **UI**：`RootGate/HomeShell`、会话抽屉、聊天输入区、设置/渠道、文件/终端/插件、工坊/酒馆、伙伴/宠物、远程/配对、更新与诊断。逐组迁移，不按文件数量估算进度。
- **系统服务**：Kotlin 插件已覆盖 Runtime、Notify、Update、Files、Media/Voice、Phone、Companion、Pet、Shortcuts、Usage、Performance；未完成的是 Dart 侧状态机、偏好、重试/缓存/权限编排和对应原生 UI。
- **验收**：每个服务同时核对“OS 调用成功”和“应用状态收敛”；进程死亡、权限拒绝、用户取消、后台限制、存储不足和更新安装未确认都不能留下永久 busy 或重复任务。

## 8. 跨平台共享边界

- `.github/workflows/pocket.yml` 的 Android verify 包含 Dart 客户端、Flutter、Kotlin 和运行时测试；共享包还被 `app/lib/desktop`、OHOS/Linux、远程与 Companion 代码引用。
- 原生化不得把 Android 专用语义写回共享协议层；需要先扩展带版本的契约，再由 Android Kotlin 与共享 Dart 实现对齐。
- 验收：共享包测试、Android 双态会话测试、桌面/其他平台编译或既有 CI 均不回归；协议样本和错误码保持兼容。

## 9. 完全原生的二进制退出条件

- [ ] 生产主流程不再依赖 `main.dart → DshApp → MaterialApp/RootGate/HomeShell` 作为 UI 入口。
- [ ] 本机会话的读取、历史行、写操作、取消、审批、提问和宿主请求均有原生主权实现，且读写恰好一次。
- [ ] 外部 Agent 与蜂群的会话、模型、权限、任务和房间状态机迁入 Kotlin。
- [ ] 主要功能页面和系统服务状态机迁入 Kotlin；Flutter 仅保留明确批准的适配层或已退出主流程。
- [ ] SSH/配对转发与中继边界仍由 Dart 承担，且有独立接口和回归，不被误计入“待原生化”。
- [ ] 共享包和其他平台不因 Android 原生化破坏；协议、样本和错误码兼容。
- [ ] 真机具备同机对照：首字/长回复/内存/耗电、锁屏/后台/断线/切主机/进程死亡，无重复订阅、发送、审批或漏历史。

## 10. 证据索引

- 入口：`app/lib/main.dart`、`app/lib/app.dart`、`app/lib/ui/shell/root_gate.dart`、`app/lib/ui/shell/home_shell.dart`、`app/android/.../DshFlutterEngine.kt`
- 会话与权限：`app/lib/state/chat_state.dart`、`native_chat_follow.dart`、`native_session_bridge.dart`、`NativeSessionPlugin.kt`、`native/.../Session{Owner,Follow,Mux,Transport,Rows,Sync}.kt`
- Agent/蜂群：`app/lib/state/agent_backend_state.dart`、`hive_state.dart`、`packages/dsh_client/lib/src/{agent_*,hive_watch}.dart`、`app/lib/ui/hive/*`
- UI/服务：`app/lib/ui/*`、`app/lib/state/{notify_state,update_state,terminal_state,companion_state,connection_state}.dart`、`app/android/.../*Plugin.kt`
- 保留边界：`app/lib/remote/{ssh,computer,relay}/*`、`packages/{dsh_client,dsh_remote,dartssh2}`
- 验收：`docs/design/native-session-in-app.md`、`native-session-coverage.md`、`.github/workflows/pocket.yml:87-121`、`app/test/chat/native_*`、`app/test/hive/*`、`app/test/update/*`、`native/src/test/*`
