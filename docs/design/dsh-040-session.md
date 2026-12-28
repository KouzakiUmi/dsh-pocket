# DSH 0.4.0-rc.1 原生会话核对

以本地 `9bf966287f` 为起点，对照 `upstream/feat/dsh-0.4.0-rc.1` 的 `9a2c6fe1f1..4052c3ac0f`。三个提交分别是 `ee031b352f` 的内核和客户端协议、`cf6b62f67c` 的模型菜单和团队、`4052c3ac0f` 的队列和模型配置。上游界面在 Dart，Android 入口使用 Kotlin，直接合并 Dart 页面不会改变 Android 运行路径。

## 读取与搜索

| 用户入口 | 原生落点与约束 | 本地提交及回归 |
| --- | --- | --- |
| 主会话、子会话、分享和诊断历史 | `SessionWire`、`CarrierSessionLink`、`SessionTransport` 优先读 `session/events`。只有端点确实缺失时才读旧 `session/page`。鉴权失败、断线或业务拒绝不应被解释成旧主机。两条读取路径均不存在时只终止所属订阅 | `0412d0d232`、`0cd40985b7`、`d18afe3ebf`。CarrierSessionTest、SessionTransportTest、SessionTransportHistoryTest、SessionWireTest、SessionOwnerTest、SessionWhitelistTest、ShareStoredSessionTest、PhoneTraceReportTest |
| 旧 Android 插件的录制回放 | `tooling/draft-replay/NativeSessionPluginTest.kt` 使用同一份 Kotlin 传输。分别验证新端点及旧端点回读，保留旧宿主覆盖 | `e5d6ca5d06`。由 `native/build.gradle.kts` 引用，NativeSessionPluginTest |
| 左抽屉搜索 | `SessionSearch` 建立独立有限流，包含归档、索引状态和续页，收到 done 才算完整。旧版本只用旧搜索，未知主机仅首屏在明确缺失时回读旧接口。SessionLibraryController 丢弃旧关键词或工作区的迟到结果，续页失败保留原列表 | `a568c43c93`、`ebbc847b1a`。SessionDirectoryTest、SessionLibraryLogicTest、NativeChatDeviceTest |
| 从搜索返回 | ChatHomeShell 仅在当前登录保留紧凑抽屉的返回意图，确认选择后清除。ChatHomeShellTest 强制卸载再组合，NativeChatDeviceTest 覆盖真导航 | `5b5fece58d`。最初 Android 17 在取消后看不到 home-session-main，最终设备结果由集成记录确认 |

## 会话操作与模型

| 用户入口 | 原生落点与约束 | 本地提交及回归 |
| --- | --- | --- |
| 消息队列 | ChatQueue 和 SessionCommands 在当前登录确认 RC1 能力后调用 `session/resumeQueue`。保留主机队列、附件和原始回执。旧主机保留原有显式投递，调用失败不会换接口重发 | `2e696cac08`。SessionCommandsTest、ChatQueueTest |
| 子会话模型 | 在可继续的子会话顶栏使用现有模型选择器，写入前复核父子归属和操作资格。只调用 `subagents/selectModelByUser` 并核对回执。NativeChatSession 识别凭据、模型目录和辅助模型变化 | `8bc2d2cce6`。ChildPromptTest、NativeChatSessionTest |
| 当前会话预设 | 详情页 SessionOverviewPreset 需要 session/control 明示允许、会话非空、非只读且空闲。提交时复核最新预设和当前会话，最终选中态来自主机控制流 | `6290189ea7`、`4cbc746d0e`。SessionInteractionTest |
| 图片元数据 | 透传 `originalDimensions` 和 `coordinateSpace` 的数值宽高，过滤无关字段 | `e08a8a9b30`。SessionRowsTest、SessionCommandsTest |
| 自定义提供商 | ProviderEditor 仅在 `llm-pi-ai` 的 schema 声明 `google-generative-ai` 后展示 Gemini。保留 compat，移除 off 和 max，只写 minimal、low、medium、high、xhigh 的同名值。手机操作员没有对应的直连传输，排除该协议 | `9b279f5631`。ProviderApiTest、ProviderSettingsTest、PhoneOperatorModelsTest |
| 团队模式 | PersonalModelFooter 和 HostModelExtras 原有开关明确仅作用于当前根会话及子代理。保留关闭确认、历史变化和登录失效检查。新增单独的新对话默认开关，复用 EngineSettingsApi 读写 `agent-team.defaultEnabled`。按版本核对，冲突后不重放 | `fef8cf7e57`。HostModelExtrasTest、PersonalModelFooterTest。与上游的区别在于切换当前会话不会顺带修改新对话默认值 |

## 辅助模型

上游 `4052c3ac0f` 的六语词表、`ModelCatalog.auxiliarySlots` 和任务设置已接到原生设置的模型页。仅主机提供 `auxiliary-model` 命名空间时展示入口，任务同时要求目录声明、精确匹配的 `auxiliary-model-$id` 和可读取的设置。展示默认目标、任务继承值、推理档位及历史、完全访问、日志提醒。只修改相应命名空间，切换路由时同步清理旧推理档位。保存前核对目录、登录和设置版本，冲突后用户须先刷新。SessionDirectoryTest 和 EngineSettingsLogicTest 验证命名空间过滤、档位和路由操作。这里只提供模型设置页的统一任务列表，未另建每个插件的独立过滤入口。

## 提问和验证边界

`24ed4928d9` 是主线已有的提问截止时间实现。DshModels 读取 timeout.id，SessionRpc 绑定当前待答票据和同一个订阅，ChatRequestCard 和 ChatScreen 分别承接问题卡及输入框交互，SessionVoiceCall 使用同一套操作。阻塞提问通过 `userQuestions/watchTimeout` 观察，首次编辑或主动暂停调用 `userQuestions/holdTimeout`。主机拒绝时等下一次明确操作，倒计时结束不会本地拒答。工具等待独立使用 `userQuestions/attachWait`。补丁 `c4315ec6bb` 拒绝空白截止编号和等待混合帧误暂停。SessionInteractionTest、NativeChatSessionTest、ChatRequestCardTest 和 RelayCarrierTest 分别覆盖协议、生命周期、UI 和端点资格。

测试类由原有模块的 JVM 或 Android 测试任务执行，重点结果清单见 `tooling/check_native_results.py`。会话组只做源码、接线和 `git diff --check` 核对。集成端已反馈历史传输、新旧端点和插件回放通过，预设编译已修复。其余以目标主线的集成结果为准，未报告的用例待 CI 验证。测试桩和模拟器不能证明真实主机的插件集合、跨设备登录及转发能力。手机只做轻量检查，重型验证交给 CI。
