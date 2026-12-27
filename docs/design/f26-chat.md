# 2.3.26 主聊天逐项核对

Flutter 稳定版以 `147aa2cb0` 为准。Android 原生对照起点为 `afba3f7bc`。下文的“已查”表示核对了源码、真实调用及现有或新增用例。文件名未写目录时，原版取自该版本的 `app/lib/ui/chat/`，原生取自 `native/feature-chat`、`feature-shell` 和 `core-protocol`。文末单列实际验证范围。

## 输入区与加号

| 2.3.25 的操作与依据 | 2.3.26 入口及行为 | 结果 |
| --- | --- | --- |
| 新建或已有对话点加号。见 `chat_screen.dart:1255`、`widgets/plus_panel.dart:90-124,191-227,321-389`、`NativePlusGrid.kt` | `NewChatPage` 和 `ActiveChat` 共用 `ChatAttachmentSheet`。底部表单可滚动，取消键独立。按 16dp 两侧、8dp 间距、60dp 色块和原字形计算 1 至 4 列。插件另起行 | 已修复平铺按钮与小屏裁切 |
| 相册、拍摄、文件。见 `compose_inbox.dart:206` | `ChatImageInput.pick/takePhoto/pickFiles`。文件可用性复用 `acceptsGuide` 的文件收据或工作区上传协商，`ChatPromptDelivery` 仍校验真实发送资格 | 已修复不支持传文件时仍显示按钮。拍照权限及各厂商文件选择器待实测 |
| 生成、语音通话。见 `chat_screen.dart:1263-1274` | 新建及已打开的会话都打开 `MediaGenerationSheet` 或 `SessionVoiceCall`。通话按钮的显示偏好仅作用于顶栏。点击会重新校验草稿或会话归属，先取消听写和朗读 | 已恢复漏掉的通话入口并改回生成标题。生成入口沿用宿主 `settings/describe` 资格，插件缺失由生成页提示，和原版已知缺失时直接隐藏有差异 |
| 插件工具和快捷按钮。见 `chat_screen.dart:1275-1282,2482,2798` 与 `native_taps.dart` | `WithChatExtensions` 按主机、会话和新草稿隔离，在还没有会话时仅提供 `composer.*`。插件调用复用 `PluginRuntime`、用户授权和失效校验。空草稿的作用域省略 sessionId，插入不自动发送，指令提示先打开对话。工具条目变化后原点击作废 | 已接通新对话，已打开对话的工具移回独立网格。插件自定义图标有未知名称时使用拼图 |
| 本对话、上下文、权限、计划模式。见 `plus_panel.dart:527-619` | `SessionUsageChoice` 打开 `SessionUsageSheet`，`SessionModeRows` 打开 `SessionPermissionSheet` 或执行 `/plan`、`/plan off`。权限需当前会话可写且主机提供目录 | 已修复未返回当前预设时无法进入选择器，保留风险确认 |
| 已启用的手机操控确认模式。见 `plus_panel.dart:621-641` | 新建和已打开的对话均由 `ComposerPhoneConfirmation` 查询 `enabledConfirmation`，仅访问状态和当前策略。进入 `HostSettingsPage(ShellPage.PhoneConfirm)`，由原设置页处理授权 | 已补入口。打开加号不重放待应用的首次引导设置。OHOS 系统操作不属于 Android |

对应新增用例为 `ChatComposerTest` 的实际点击、长内容滚动、过期插件拒绝，`ChatComposerModelTest` 的网格阈值与 `PluginExtensionsTest` 的无会话作用域。另核对 `NativeChatDeviceTest` 的相册、拍摄、文件、计划及关闭标签和 `PermissionSettingsTest` 的高风险按住确认。未模拟真实插件授权或实际语音通话。

## 消息列表、阅读位置与长内容

| 原版路径与操作 | 现有接线或本次修复 | 复核方法 |
| --- | --- | --- |
| `chat_list.dart:100-103,500,753,835`、`chat_list_follow.dart:172,390-414,448,496-497`。从末尾上划，回复续写，手动回底 | `ChatTimeline` 在嵌套滚动收到用户滚动即取消追随。`ChatTimelineState.followLayouts` 等布局变化，手指触摸、拖拽和惯性期间不抢滚动。回底按钮离尾部 160dp 出现，回到 24dp 内隐藏。短暂折叠、键盘收起和图片高度变化本身不恢复自动追随。草稿发出后先上划，迟到的发送确认也不再拉回去 | `ChatTimelineTest.userDragUnpinsUntilReaderReturnsToBottom`、`viewportShrinkAndGrowingReplyFollowUnlessAReaderIsHoldingOrScrolling`、`aTemporarilyShortReplyDoesNotTakeBackTheReadersScrollPosition`。仍须实机核查高刷新率与连续手势 |
| 同上，点加载更早、上翻历史后回到一条消息 | `ChatScreen` 把历史按钮放入同一 `LazyColumn`。原有行用稳定键。前置历史或自动折叠导致按钮消失时，`updateRows` 依照最近可见原消息的测量位置发出一次定位。外部跳转继续使用会话原始索引 | `historyHeaderScrollsWithRowsAndPrependPreservesTheFirstRealMessageTop`、`prependRestoresAnchorWithScrollOffsetSign`、`trajectoryJumpExpandsTheRequestedTurnEvenWhenNewerOnesArePresent` |
| `render/native_reply_parser.dart`、`long_text.dart`。代码或表格流式增加、长文本进入全文阅读 | `ChatMarkdown` 按时间线限制解析缓存。长文本追加解析期间保留已格式化前缀，避免旧行为在纯文本和格式化文本之间反复改变高度。`replySlices` 将长纯文本分成同一主列表中的多行，分段保留原回复身份。只在尾段放一个操作栏。超过解析预算的消息保留独立全文阅读和原文操作 | `ChatTimelineTest.appendingToLongFencedCodeKeepsItsFormattedBlockAndReadingOffset`、`aLongReplyGrowingPastTheReaderLimitKeepsTheVisiblePieceAndOneActionBar`、`longHistoryKeepsOnlyVisibleRowsAndOpensTheLastChunkBeyondOneMiB`，另见 `ChatMarkdownTest`、`ChatTimelineModelTest`。极长富文本、复杂表格仍可能在超过预算后改用纯文本 |
| `widgets/attachments.dart`、`widgets/tool_images.dart`、`widgets/image_actions.dart`。图片加载、预览和返回 | 已知尺寸按原比例，缺失尺寸时预留固定的行内预览区域。工作区图片的加载、成功和失败不再反复撑缩列表。点击预览沿用原图和当前登记，双击复位后可翻页，工具组见下表 | `ChatTimelineTest.storedPicturesOpenAtTappedIndexRetainOriginalBytesAndRetireWithTheReader`、`draggingAnEnlargedPicturePansUntilDoubleTapResetsPageSwiping`。仍需实机核对内存压力与相册权限 |

## 长按、引用、阅读器与回合

| 原版路径与操作 | 真实入口及结果 | 用例或未验证项 |
| --- | --- | --- |
| `widgets/message_menu.dart`、`message_actions.dart`、`message_selection.dart`、`native_message_selection.dart`。长按原消息、复制、选择局部文字、引用 | `ChatTimelineActions.MessageMenu` 分开原始消息、可读正文和选区。`onQuote` 设置当前会话引用。`MessageExtensions` 仅向所选插件传消息 ID 和选区。短按显示时间戳 | `ChatTimelineTest.longPressQuotesTheSelectedWordWithoutWritingTheSystemClipboard`、`pluginActsOnTheHostMessageIdAndOnlyTheSelectedPassage`、`quotedPromptUsesItsOwnBodyAndTappingMessagesSwitchesTheTimestamp`。双向文本及厂商选词菜单待实机 |
| `native_chat_reader.dart`、`chat_screen.dart`。阅读、朗读和分享 | `ActiveChat` 在会话有效且未通话时提供 `ChatReaderSource`。`ChatReaderProjection` 去除附加说明、脱敏并保留原消息锚点。审批到来或切换会话会关闭阅读。`ChatReplyMenu` 用同一回复调用朗读或 `ShellEntry.Share` | `NativeChatReaderTest`、`ChatTimelineTest.readerQuotesTheDisplayedRowAndClosesForAnApprovalOrChangedOwner`、`moreMenuUsesTheSameReplyForShareAndSpeechAndKeepsSourceOnlyForPlugins`。系统 TTS、分享目标应用待实机 |
| `chat_list.dart:1680-1748`、`chat_screen.dart:2236`。重答、版本箭头、分支和编辑重发 | 原有 `regenerableReply` 决定重答资格，`ChatHostModel.regenerate`、`editPrompt` 和 `onFork` 继续从原回复位置分支。仅对可分支的历史事件操作，版本切换沿用原会话身份 | `ChatTimelineTest.regenerateIsAvailableOnTheReplyAndItsMenuAndVersionArrowsChooseTheTarget`、`ChatHostModelTest`。历史被压缩后版本续跳待真实主机 |
| `widgets/message_menu.dart` 的叫别的 Agent 看看 | 已恢复 `SecondLookSheet`。当前主机已探测且启用的可选 Agent 才出现，`AgentRoute` 和 `AgentSettings` 提供已有探测结果。选择对象及侧重点后主动确认，`submitReplyPrompt` 重查最后回复、正在执行的请求、登录和候选清单。保留原草稿、引用和附件 | `ChatTimelineTest.eligibleReplyOpensSecondLookAndOnlyConfirmComposesAnInstructionForSelectedPeers`、`ChatReplyActionsTest`、`ChatHostModelTest`。外部 Agent 页另由对应模块接入 |
| `reply_feel.dart`、`widgets/command_result_text.dart`。回复触感、声音与 `/feedback` | `ActiveChat` 调用 `ChatReplyFeedback`，按可见状态、工具、回复进度和结束原因发信号。`ComposerCommands` 提供反馈命令，`ChatHostModel.command` 经 `SessionCommands.executeCommand` 交给主机，`ChatCommandNotice` 显示缺少参数、成功或错误 | `ChatReplyFeedbackTest`、`SessionCommandsTest`、`ChatTimelineTest.runningCommandBecomesOneLocalizedInlineResult`。未发送任何真实反馈 |

## 输入、队列、审批与失败

| 原版路径与操作 | 真实接线及本次差异 | 回归 |
| --- | --- | --- |
| `composer.dart`、`native_composer_editor.dart`、`native_composer_key.dart`、`fullscreen_draft.dart`。物理回车、换行、全屏和草稿切换 | `ChatComposer.handleKey` 在输入法处理前识别启用的硬件发送，保留 Shift 换行与组合文字保护。全屏复用当前编辑器。`ChatScreen` 隔离已卸载的编辑器，原请求完成时保留中途改写的草稿 | `ChatComposerTest.hardwareEnterSendsAndShiftEnterBreaks`、`ChatScreenTest.retiredSendCannotFollowDrawerSelectionOrBecomeLiveWhenTheSameChatReopens`、`midSendEditIsPreservedWhenEarlierAcceptedTokenArrives` |
| `chat_screen.dart:2594-2598`。运行中点发送、长按选择插话、排队、中断后发送 | `ChatScreen` 使用动态发送菜单，`ChatHostModel.send` 在相同注册上执行，重试保留首次投递模式。`ChatPromptDelivery` 和 `Attempt.stage` 保留已上传附件记录，认证失效不切换模式 | `ChatScreenTest.runningPromptOnlyInterruptsOnAnExplicitChoiceFromTheSameEditor`、`ChatQueueTest.defaultSendSteersOnlyNewRunningPromptsAndNeverChangesARetry`、`interruptionOnlyContinuesOnTheSameRegistrationAndNeverConvertsAuthFailureToASteer` |
| `chat_screen.dart:2235`、`state/chat_state.dart`。撤回、编辑或立即发送等待消息 | `SessionOwner` 仅把人类的用户消息放入可操作 `inbox`。`ChatQueue` 按当前登记与具体消息重查，附件或应用说明不能用纯文本覆盖。`ChatQueueDelivery.sendQueuedNow` 先移出目标，确认当前回合实际停止后才移动后续消息。原文重试保留请求 ID，修改后另建 ID | `ChatQueueTest.cancelAcknowledgementAloneCannotStartTheTurnOrRemoveAnythingBehindIt`、`timeoutOrMissingSelectedItemCannotDispatchAnything`、`lostReplyKeepsOnlyTheReissuedIdForAnUnchangedManualRetry`。原生仍把人类队列放在输入区上方，未复刻原版全部乐观气泡及未知来源显示 |
| `chat_list.dart:1029-1048`、`widgets/background_task_notice.dart`。后台任务等待消息 | 已补 `SessionOwner → NativeChatFrame.backgroundTasks → ActiveChat → ChatTimeline` 的独立只读行。要求当前登录、当前会话、有效登记及主机声明 `tool-jobs`。展开时才脱敏并提供选择文字，替换或失效即折叠。没有链接、回复、编辑、撤回和立即发送动作 | `NativeChatSessionTest.typedHistoryPreservesOversizeMessagesAndRetiresActionsInBackground`、`ChatTimelineTest.backgroundJobInboxIsCollapsedMaskedAndPlainAndAReplacementNeverInheritsExpansion`。未改变主订阅选择或授权流程 |
| `widgets/approval_card.dart`、`widgets/question_reply_card.dart`。允许、拒绝、会话授权、撤销、问答和计时 | `ChatRequestCard` 分开审批与问答。`allowForChat` 需二次确认，撤销按钮移除 `chat.grant`。`ChatHostModel.reply` 核对当前请求对象并防止重复提交，重投决定仍需人工确认。`answerDraft` 不将过期答复变成普通消息。等待超时由主机通知，界面不主动拒绝 | `ChatRequestCardTest.allowingTheWholeConversationRequiresConfirmationAndRetiresOnReplacement`、`questionDraftSurvivesRemountForSameTicketButResetsOnRedelivery`、`timedWaitQuestionClosesPreviousHandleAndReclaimsOnSameIdRedelivery`、`ChatScreenTest.wiresOnClaimQuestionWaitAndClosesWhenRequestDisappears` |
| `chat_list.dart:1397-1472`。失败后重试、继续、修改或检查设置 | `ActiveChat.turnAction` 按最近回合、队列及权限决定入口。`ChatHostModel.recoverTurn` 和 `ComposerPromptLedger` 记录当前登录、会话和失败回合。未确认时按原 ID 重试，确认后等待运行事件，不重发。新回合或同轮再次运行失败重新提供操作。`SessionCommands.continueConversation` 支持传原 ID | 已补 `ChatHostModelTest`、`SessionCommandsTest`。实际网络中断、重新登录和不同主机版本的分支仍待实测 |
| `widgets/unknown_results_banner.dart` | `147aa2cb0:app/lib/state/unknown_results.dart:13-14` 明确仅为 iOS、HarmonyOS 的持久工具调用记录提供。Android 不增加假入口，不在重连或读取时确认工具是否执行 | 与“发送回执未知”不同，后者由上面的投递流程负责 |

## 工具、回复卡片与图表

| 2.3.25 依据 | 实际入口与结果 | 用例和差异 |
| --- | --- | --- |
| `tool_view.dart`、`team_tool_display.dart`、`widgets/tool_row.dart`。展开工具和历史团队任务 | `TeamToolText` 按原结果显示创建、更新、获取、列表、等待、派生、发送、打断及代理列表的状态、版本、分页、依赖和写入冲突。保留失败回执与无法解析的原文。`ChatTimelineRows` 折叠时保留审批及已拆出的工具卡 | `ChatTimelineModelTest.teamToolDetailsUseTheOriginalRevisionAndDoNotInventAResultForInvalidTasks`、`ChatTimelineTest.teamTaskTogglesFromHistoricalStatusToOriginalReceipt`。未完全覆盖各代主机的回执格式 |
| `widgets/tool_row.dart` 中子代理工具及 `subagent-settled` 通知 | `rememberComposerChildren` 依据当前会话谱系授权，已知子代理通过 `SubagentVisit` 原地打开，失效、未知或伪造的对象仅可看原文 | `ChatTimelineTest.verifiedToolAndSettlementOpenTheKnownChildAndAnUnknownIdOnlyExpands`、`ChatTimelineModelTest.onlyChildToolsCanProposeAnIdAndTheRecordedIdWinsOverPrintedOutput` |
| `widgets/tool_images.dart`、`tool_view.dart`。点工具结果图和折叠组缩略图 | `ChatToolImages` 只读取成功工具结果中已有的图片附件，或主机返回的旧版 `read_image` 工作区路径。`WorkspaceReplyImages` 复用路径限制、当前会话和回合图像快照。合并组按图片去重，仅解码前三张缩略图，点击在完整图库定位 | `ChatTimelineTest.standaloneImageReadAndFoldedToolThumbnailsOpenTheirOriginalAttachments`、`ChatMarkdownTest.workspaceImageRetriesUnderTheSameOwnerAndDropsItsGalleryWhenReplaced`、`SessionArtifactsLogicTest`。未验证超大图和各厂商编解码器 |
| `widgets/tool_row.dart:124-215`、`app/lib/ui/plugins/view/plugin_view.dart:322`。工具元数据中的 `dsh-go/view` | `pluginToolCard` 复用 `PluginControls` 解析和显示。仅成功结果可显示，最多 8192 字节、40 个节点、6 层、每层 16 个子项。只读内容提供无障碍文字，不能调用插件、发请求或读外部资源。折叠时保留一份卡片，原始参数仍可展开 | `PluginControlsTest`、`PluginControlsComposeTest.toolResultKeepsAccessibleBodyAndSelectionsWithoutOfferingLivePluginActions`、`ChatTimelineModelTest.completedToolViewStaysOnceBeforeTheAnswerWhenReopeningItsProcess` |
| `dsh_ui/dsh_ui_reply.dart`、`chat_list.dart:1215`。在最新可回答消息中选择选项、提交表单 | `ChatScreenState.answerableReply` 与 `ActiveChat` 两次核对消息、当前页、审批、草稿和运行状态。`submitReplyPrompt` 仅提交用户明确选择的答案，保留未发送文字、引用和附件。已收到或投递结果未知时禁止重复提交。测验与清单上的本地操作不发送 | `ChatScreenTest.explicitCardChoiceSendsOnlyItsAnswerAndRetainsAnUnrelatedCommandQuoteAndAttachment`、`ChatHostModelTest.replyPromptLocksSurviveLostReceiptsAndOnlyARejectionAllowsResubmission`、`ChatMarkdownTest` |
| `dsh_ui/dsh_ui_block.dart:199-213`、`dsh_ui_dialect_genui.dart:34`。损坏卡片的“让它重发” | 仅主聊天最新可回答消息中闭合、未超过卡片数量的 `dsh-ui` 出现修正按钮。点击复用当前回复的投递流程，只发本地化的格式、空值、类型或大小原因。排除识别出的 `genui`，保留查看代码 | `ChatScreenTest.onlyTheLatestBrokenModelCardCanRequestExplicitCorrectionAndTheDraftSurvives`、`VisualReplyTest.invalidCardCorrectionContainsOnlyTheSafeIssueAndExcludesForeignDialects`。未迁完 `genui` 全部组件映射，未把原解析异常和卡片内容写入修正请求 |
| `dsh_ui/dsh_ui_actions.dart`、`dsh_ui_actions_csv.dart`、`dsh_ui_actions_image.dart`。长按卡片、单个图表或表格 | `VisualActionSheet` 仅在明确选择后执行保存、分享或复制。`VisualReplyCsv` 按源数据处理逗号、双引号、换行及可能被电子表格当作公式的文本。原全屏交互仍可点开 | `ChatMarkdownTest.pressingAChartOffersItsDataAndWholeCardTextWithoutExportingBeforeSelection`、`pressingMetricUsesTheWholeCardActionsWithoutOfferingSpreadsheetData`、`VisualReplyTest.cardCsvQuotesCellsAndNeverPastesAnExecutableFormula`。系统保存和分享结果仍待实测 |

## 生成结果详情与批量图片

本轮依据 `147aa2cb0:packages/dsh_client/lib/src/media_meta.dart`、`app/lib/media/media_format.dart`、`app/lib/ui/chat/media/media_viewer.dart:546-655`、`media_card.dart:84-167,639-718` 和 `media_grid.dart`。旧版行为取自 `app/test/media/media_card_test.dart` 的“详情 lists the model, size, cost, provenance and file”及 `media_grid_test.dart`。复用了 `566692710` 的会话图库和 `43e3e20f1` 的价格格式化逻辑。

| 操作 | 原生接线及保护 | 回归 |
| --- | --- | --- |
| 从同一工具的多个输出中打开指定图片 | `chatMediaResult` 在工作区相对路径校验后，按路径保留尺寸和时长。相同路径只取第一份记录，不从海报、网址或提示词增加文件。`GeneratedMediaCard` 和 `ChatMediaViewer` 使用同一批已确认文件，选择某一页时按该页路径找详情 | `ChatTimelineModelTest.generatedFileFactsFollowTheAcceptedNormalizedPathAndNeverARejectedItemOrPoster`、`malformedMediaNumbersAndUntrustedMarksCannotInventDimensionsOrACharge` |
| 更多或图库 → 详情 → 展开、复制提示词 | 首选改写后的提示词，正文默认六行，可展开，原文不同才附两行原文。保留模型名、宽高、实际时长，复用 `mediaVideoTime` 按秒四舍五入。通过 `GenerationPrice.format` 显示整批估算费用，不乘张数、秒数或实时目录价格。来源按 C2PA、隐式、可见水印排序，只显示主机明确报告的标记，未另做文件签名验证 | `MediaGenerationTest.resultFactsUseTheWholeBatchReceiptAndRoundTheActualVideoClip`、`WorkspaceBrowserTest.generatedGalleryDetailsUseTheSelectedImageAndOnlyItsVerifiedWorkspaceAction` |
| 详情 → 文件、更多 → 在文件中显示 | `verifiedMedia` 与点击时的 `mediaViewerPaths` 共用工作区资格，`openFile` 经 `ChatFilePreview` 和 `WorkspaceBrowser` 继续检查会话、当前目录及文件类型。主机实例、登记或卡片失效后拒绝旧点击。失败和运行中记录不附带文件动作 | `MediaGenerationTest.generatedFileActionsCannotEscapeTheVerifiedResultOrCarryDetailsFromAnOlderState`、`WorkspaceBrowserTest.generatedVideoDetailsRoundTheClipAndRetireAnOldFileTapWhenTheSameSessionReconnects` |
| 一至四张结果、等待和部分成功 | `MediaBatchGrid` 按第一份可信尺寸、请求比例、默认比例依次决定布局。两三张宽图竖排，三张普通图一大两小，四张两列。正常尺寸保留 4dp 间距、20dp 外圆角、8dp 内圆角，整组高度不超过 480dp 和窗口高度的 60%。缺失位置无点击操作。非常规超过四张时按每四张一组横向滚动，以限制同帧读取数量 | `MediaGenerationTest.cardGeometryReservesTheFirstKnownAspectAndLeavesTheSameGapsAtTheWindowCap`。图库用例同时核对两张有效图与一个未生成占位 |

仍有差异。生成中沿用原生进度条，未移植 Flutter 的马赛克动画和作业进度文字。视频保持原生播放器，未用元数据里的外部海报自动取图。费用缺失、负值、非有限数字或无效币种文本不显示估价。真实收费、跨设备工作区访问及系统外部打开未做端到端验证。

## 落点与验证边界

- 起点包含选词、编辑器归属、图文、投递、重答、插件、原生阅读和失败恢复的既有实现。按全分支历史追查 `69efb1f65`、`3430a8465`、`a33accbd3`、`3390748ea`、`9d78841cc`、`0a238a478`、`048ed3a5a`、`07654e3ba` 与对应测试，沿用现有主机登记、主订阅和回合数据。
- 本次新增或修复的提交为加号与插件入口 `154f7fb22`，复核选择器与主机探测缓存 `a2769787a`、`dec2f4472`，回复投递 `c29ef65bb`，图表操作 `92c0ee021`，子代理 `6b483268b`，硬件键 `72d4f3d08`，插件工具卡 `9d681bcd7`，工具图 `c85cc980b`，团队工具 `3ac429735`，失败恢复 `9c3dfaec6`，时间线和长回复 `eb6f01989`、`42d8d198f`，后台任务 `8ffa33132`，修正视图 `675fbca1d`。本地 `main` 的 `a6aaf67ee` 已合入截至 `675fbca1d` 的源码和首轮记录。生成结果详情 `e4c355950` 和网格 `ecea97fe8` 分别合入 `d5c132857`、`75da03c3a`。仅记录本地集成，不代表已发布。
- 测试入口沿用 `.github/workflows/pocket.yml` 的 JVM 和模拟器作业。`tooling/check_native_results.py` 已列出 `ChatComposerTest`、`ChatRequestCardTest`、`ChatMarkdownTest`、`ChatTimelineTest`、`ChatScreenTest`、`PluginControlsComposeTest`、`WorkspaceBrowserTest`。本轮均扩展现有用例类。
- 从集成方已有的 Windows 模拟器阶段日志核对，`f26-chat-9.log` 的输入和时间线合计 62 项通过，`f26-settings-9.log` 包含插件控制在内的四组共 30 项通过，`f26-scroll-10.log` 的时间线、聊天页与 Markdown 共 81 项通过。随后 `f26-scroll-12a.log` 覆盖长文本分段、后台任务及损坏卡片在内的 84 项，`f26-menus-12.log` 覆盖 4 项菜单用例，均通过。各轮范围有重叠，不相加。生成结果详情与网格回归晚于上述日志，待 CI 验证。
- 本次未在手机上运行编译、设备测试或构建。未深测自定义主题、媒体生成参数、外部 Agent 会话全链路、真实登录后网络故障、重启恢复或 Android 多窗口。未用手工操作替代授权和实名主机确认。测试覆盖和代码对照都不能证明与原版全量一致。
