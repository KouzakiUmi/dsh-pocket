# DSH Pocket Android 原生重构交接 · 2026-12-26

## 原生应用集成

从本地 `ca576d10` 接续。2.3.24 的 Android 入口为 [app/android](../../app/android/app/build.gradle.kts)，升级基线为 `8245d304` 的 2.3.23。本轮按用户要求先发布核心功能供验收。手机只做轻量检查，重型验证交给 CI。实际构建号和签名 APK 以 [GitHub Release](https://github.com/KouzakiUmi/dsh-pocket/releases/latest) 为准。未在手机上安装。

| 路线图 | 本地落点和操作边界 |
| --- | --- |
| 0–1 主聊天 | `5951c6a9` 接管引擎代次和登录。主聊天使用同一订阅读写，`4bd85bbc` 展示有界文件变更，`6d00108e` 读取消息和工具图片，`5a4a3c4a` 和 `c600ad37` 接通待发队列。 |
| 2 Agent 与蜂巢 | `076b2ea3` 隔离成员会话，`79439c1f` 等接入仅有 Agent 的电脑和独立 DSH 转发。`3f7cc438` 让用户消息、助手回复、工具和子代理记录通过当前 Agent 连接按需读取图片。 |
| 3 页面 | 终端 `07708098`、`182648d7`，文件 `051bb3ff`，提供方 `fcc90241`，引擎 `41bedf9e`，手机 `fa910e0d`，权限与预设 `c7d596a4`，账号和插件市场 `9e4c5d71`，更新 `c318c573`，语音 `2b3e1673`，论坛、分享和壁纸 `a18259f9`。 |
| 4 系统入口 | [MainActivity](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/MainActivity.kt) 经 `3c968588` 切换为原生主壳。桌面图标、快捷方式和磁贴沿用既有标识。`d6c8edad` 限制同一登录内重复提醒。`d3ec21f9` 和 `c600ad37` 按主机恢复文字草稿。 |
| 5 远程与二进制 | `02416352` SSH，`8ef30e77`、`65c42f98` 配对电脑，`b1aee198` 中继，`e8d15c45` 集成。原生端沿用原有偏好、密钥和主机标识。启动时仅恢复远程类型，连接仍由用户选择。`.nativecheck` 使用单独包名和数据目录。 |

### 旧组件退场

`956c727e`、`3c968588` 清除旧 Android 插件、平台视图及重复应用壳。手机和插件 `38660484`、会话和工作区 `b81994a4`、远程与渠道 `20fcf02b` 和 `438f7a88`、设置 `00bb3740`、抽屉和终端 `5718e321`、聊天 `a2377a94`、公共控件和旧测试 `764f2a89`、`cb397abd`、`afc9bf10` 均已合入。桌面、iOS 和 OHOS 继续使用共享 Flutter 页面。旧编解码回放位于 [tooling/draft-replay](../../tooling/draft-replay)，仅接入测试类路径。

新草稿按主机最多保留最近 30 条纯文本，单条限制为 65,536 个 UTF-16 单元。未编辑的外部分享、附件、凭据及重试票据不写入草稿。`836ffc0a` 兼容正式版的 `last_session_selection` 和更早的 `last_session_id`。仅首次迁移能从原主机和选择记录确认归属的最后一条，不覆盖已清空的新版记录，保留原 `chat_drafts_v1`。

`9136af86` 恢复单个 `.dshgo` 文件和旧插件详情链接。外部文件必须来自已授权的内容提供方，包名只用于定位市场目录里的条目。打开文件或访问链接都不会直接导入设置或安装插件。文字大小、精简模式、默认权限、手机文件和全部功能链接指向现有原生页面。

`6738ac17` 和 `eeb7bf46` 接通主聊天及支持插话的 Agent 的发送方式选择。请求发出前复核草稿、附件和连接归属。Markdown 的内嵌图片可放大，网页图片交给用户点按打开，消息正文不直接读取设备路径。

`c908606d`、`14486723` 和 `b301dfa5` 复用系统相机、附件预算和当前工作区读取者。相机只在用户点按时使用，拍摄结果留在当前草稿。对话文件最多列出 64 个已加载记录中的结构化路径，选中才读文件。`70afd2fa` 在仅流式更新文字时复用列表行标识，性能收益仍需真机测量。

`cce40862`、`49e7554f` 和 `be5e6c21` 恢复媒体服务管理及聊天生成参数。模型来自当前主机给出的可用目录，服务与模型组合有歧义时不提供该项。密钥通过专用接口写入，预览地址与检查配置只使用本地数据。生成沿用普通会话发送和重试。`3bef8f24` 只在点按后通过当前会话预览工作区内的结果文件，上限 8 MiB。

### 验证与交接

从 `ee82933c` 起，验证分支保留原生 JVM、Android 应用打包、冒烟、共享协议和 Flutter 启动检查。Compose 设备检查集中在此批涉及的存储、主聊天、Agent 和设置。主线及其他 Android 检查分支仍使用原设备矩阵。

[51993141198](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51993141198) 对应 `f9cb3486`。Compose 在文件差异页用例执行时达到作业时限，日志未给出单独的断言错误。`42d22647`、`0823f8d3`、`5bb30f0a` 修正打包任务名、Dart 导入和字体准备问题。

[51996827267](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51996827267) 对应 `ee82933c`。原生 JVM、共享协议、Flutter 启动检查、Android 11 冒烟和未签名的隔离 Arm64 Release 包通过。检查实际 APK 中的启动入口、服务、运行时归档与 JNI 库，确认没有 Flutter 或 Dart 运行时，另在调试变体上核对启动清单、诊断和文件副本。

该次 Compose 检查在聊天第 50 个用例再次超时，前 49 个通过。两次作业结束时正在运行的用例都是 `ChatScreenTest.fileChangeOpensInThisConversationAndMissingTextCannotBeCopiedAsAPatch`。`8a7b3768` 改用同一窗口内的文件差异页，保留防截图标志、关闭返回和会话切换保护。`a7da37c6` 为此用例单独设置时限。

`1794a9cd` 接入系统限网记录，仅在托管引擎代次、当前会话后台时间窗和电池限制条件都满足时提示，手动回环与远程连接继续显示普通重试信息。

[52000542231](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52000542231) 暴露附件面板的翻译导入遗漏和渠道编辑点击不稳定。`46a8215a`、`21026c8b` 修复后由 [52001995937](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/52001995937) 复验。正式版使用 [主线发布工作流](../../.github/workflows/pocket.yml) 核验、构建、签名并发布。

`63d8c81f` 读取旧主题库，保留已选的用户主题。`e471ba61` 和 `21026c8b` 按通知总开关和 `notify_live` 显示当前主会话的通用进度。`d6fbb920` 恢复既有手机工具的日历、闹钟和计时器声明。

验收时请直接覆盖原签名包，检查旧主机、会话列表、文字草稿和审批。发送一条消息后切换会话，确认回复只进入原会话。未确认结果的请求不能自动重发。连续语音通话、后台通话、远程连接独立的音频与定位保活不在本版范围。

真机的冷暖启动、进程回收、锁屏重连、长记录滑动和内存、输入法、真实远端与 2.3.x 覆盖升级仍待验收。云语音、登录和论坛仅核对授权路径，未使用真实账户提交内容。以下各节记录此前集成过程，历史提交状态和推送授权仅适用于当时批次。

已核对 `ukffv/3a-dsh` 的现场与移植落点 `fc6b948d`、`100b9ca7`，`reference/flutter` 的运行时等价改动在 `14ebc9fd`。原工作树、他人的未提交内容和本地路线图已保留。

## 会话恢复与工作区偏好

本地 `main` 从 `1f8bfcc0` 接续，独立壳的集成与补修在 `28951bcf`。远端 `main` 和正式版 2.3.23 仍为 `8245d304`，专用验证分支仍为 `334f0ef4`。本轮未推送、发布或安装。正式应用的入口、主聊天读取资格、发送和审批路径保持不变。

手动登录本机引擎后，[主壳](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/ChatHostModel.kt) 通过已认证的 [deviceHub/list](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/core/protocol/DeviceHub.kt) 查询一次主机标识，超时为 3 秒。顶层 `hostId` 只用于区分偏好，不能证明主机身份或授予操作权限。工作区键为 `workspaces.local.engine-<hostId>`，上次会话保存在 `last_session_selection`，归属为 `local:engine-<hostId>`。手动登录不继承正式本机的 `local:local` 或未绑定主机的旧会话。主机不支持查询、超时或标识无效时，偏好仅在本次登录内有效。

[会话恢复](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/ChatViewState.kt) 等待当前登录的会话列表和工作区快照。只重新打开唯一匹配、非空、未归档的主会话。手动选择、改筛选、新建或从会话库打开会取消待恢复的选择。抽屉筛选与当前会话独立。工作区快照缺失时暂停展示列表和新建，等待 10 秒后提供只读重试，原订阅收到快照也能恢复。手动断开只清除主机和会话均匹配的选择，销毁页面保留选择。凭据、草稿、审批授权和待答请求均不写入偏好。

| 来源与本地主线落点 | 交付与核对 |
| --- | --- |
| `refactor/view-prefs` 的 `3d7b7f9b` 经 `a38688f0` 合入 | [ChatViewPrefs](../../native/core-platform/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/core/platform/storage/ChatViewPrefs.kt) 复用 `fa1d48e2` 的 Flutter 存储适配器，按 `13f1f9e0` 的工作区、会话和设备接口核对读写。主线追加旧记录归属及多窗口清除保护 |
| `refactor/workspace-view` 的 `e12a8455` 经 `e5211d5d` 合入 | [工作区面板](../../native/feature-chat/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/chat/WorkspaceManager.kt) 可在手机上置顶和分组。各组沿用主机顺序，会话置顶仍由主机管理。添加成功后记住最多四个父目录，点击最近目录才向主机请求该路径 |
| `refactor/restore-tests` 的 `9901d41b` 经 `e9120e42` 合入 | [设备回环](../../native/smoke/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/smoke/NativeChatDeviceTest.kt) 覆盖两路数据的先后顺序、不同主机的同名会话、子代理、归档和筛选抢先生效。主线追加未就绪时禁止新建、无效工作区快照重试和原选择恢复 |

手机只做轻量检查，重型验证交给 CI。已刷新并核对 66 个远端分支、原有 6 个本地分支和 4 个工作树，清理本轮已合入的三个临时分支及工作树。原有文档修改、参考树和两个 ukffv 工作树均保留。已核对 19 个 Kotlin 文件的语法、六种语言的文案键、回归接线和 `git diff --check`。新增 17 条 JVM 及 14 条设备用例，[报告校验](../../tooling/check_native_results.py) 现要求 67 个 JVM 和 31 个设备测试类。[工作流](../../.github/workflows/pocket.yml) 追加三份现有 Dart 恢复与工作区回归。

**待 CI 验证**。上次运行 `51928083066` 的两项失败及本地修正见[登录恢复记录](#会话列表的登录恢复)。本轮设备用例从预置记录启动，尚需验证真实进程回收、重新登录、锁屏与覆盖升级。正式切换前还要核对生产主机归属、容器目录迁移时的旧路径和工作区别名，以及分享或深链先于恢复到达的情况。

## 工作区管理与会话置顶

本轮按 [Phase 1 的接续顺序](android-native-phase-1.md) 推进独立壳的工作区读写和主壳交互。本地 `main` 从 `883e759b` 接续，集成和补修在 `b81eff6d`。远端 `main` 及正式版 2.3.23 仍为 `8245d304`，验证分支 `origin/ci/pocket-native-verify` 仍为 `334f0ef4`。未推送、发布或安装。正式应用入口、主聊天读取资格和发送审批路径保持不变。

在独立壳登录后，从更多菜单或抽屉的工作区选择器进入管理面板。首次添加可以浏览主机目录或输入绝对路径，确认后抽屉切换到新工作区。移除前会显示路径并要求确认，主机保留文件和会话。长按会话可置顶或取消置顶。以上操作复用当前主机和工作区订阅。

| 来源与本地主线落点 | 交付与复核 |
| --- | --- |
| `refactor/folder-picker` 的 `e8bc01d8` 经 `7153b22d` 合入 | [目录选择器](../../native/feature-chat/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/chat/WorkspaceFolderPicker.kt) 对照 [Dart 契约](../../packages/dsh_client/lib/src/workspaces_api.dart) 读取主机返回的绝对路径。原有文件浏览器限定已选会话，无法在新建首个工作区前使用 |
| `refactor/workspace-manager` 的 `ee9fe76e` 经 `0f0a71bc` 合入 | [管理面板](../../native/feature-chat/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/chat/WorkspaceManager.kt) 支持添加、改名、上下移动和确认移除。沿用 `68f40f84` 的跨主机确认规则 |
| `refactor/workspace-smoke` 的 `402615ab`、`e68eb413` 和 `5ece7ae2` 经 `b0b3a32e` 合入 | [设备回环](../../native/smoke/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/smoke/NativeChatDeviceTest.kt) 通过真实入口核对请求体和原订阅回流。集成时追加异常快照、旧归档按钮与只读重试用例 |
| 主线 `b81eff6d` | [WorkspaceActions](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/WorkspaceActions.kt) 复用 `c0bb8118` 的目录协议和 `d1cf6c30` 的工作区订阅。退后台、断线、访问范围替换时撤销旧确认。主机会话和抽屉分别由 [ChatHostModel](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/ChatHostModel.kt) 与 [NativeConversations](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeConversations.kt) 接入 |

手机只做轻量检查，重型验证交给 CI。已核对全部 66 个远端分支、6 个原本地分支和 4 个原工作树，复查后清理了本轮 3 个已合入的分支及工作树。原有文档改动、参考树和两个 ukffv 工作树保留。已做 16 个 Kotlin 文件的语法解析、六种语言文案键核对、CI 接线检查及 `git diff --check`。新增 22 条用例，含 4 个新[必查测试类](../../tooling/check_native_results.py)。**待 CI 验证**，上批 CI 的两项失败见下节。

主机应答后最多等 5 秒核对工作区订阅。若主机复用已移除的 ID，迟到更新保护可能拦下同 ID 的新增事件。界面会提示结果未确认，关闭面板后可以点工作区重试重新读取完整列表，客户端不会自动重发写入。仍需用真实主机验收此情况。下一步继续核对主壳的会话恢复和工作区偏好，尤其要区分主机持有的会话置顶和手机保存的工作区置顶、分组及最近目录。锁屏、长会话性能、输入法、进程恢复和覆盖升级仍待设备验收，正式入口尚未切换。

## 会话列表的登录恢复

本地 `main` 从 `f15aa4d0` 接续。目录重构和回归在 `195ad95f`，后台联网测试修正在 `f22e7524`。远端 `main` 和正式版 2.3.23 仍为 `8245d304`，`origin/ci/pocket-native-verify` 为 `334f0ef4`。未推送、发布或安装。

[ChatHostModel](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/ChatHostModel.kt) 在登录成功后交给聊天列表的前台生命周期启动两路读取。会话目录和工作区共用取消与错误处理。未选中会话时，HTTP 401 或 403 会暂停两路读取，返回前台也不再自动重试。[NativeConversations](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeConversations.kt) 用认证提示替换列表和抽屉。点击“重新登录”时再核对前台、连接对象、当前选择和认证状态。普通列表错误可手动刷新。已打开的主聊天沿用 `017a0556`，目录错误不会清空草稿或断开会话。正式应用的读取资格与发送、审批路径保持不变。

| 上批验证与缺口 | 本地主线处理 |
| --- | --- |
| [verify](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51928083066/job/160550591899) 的 background-net 在编译时失败。测试替身的事件字段被推断为只读的 Iterable | `f22e7524` 在 [background_net_test.dart](../../app/test/notify/background_net_test.dart) 显式声明可追加的 List，保留原行为断言 |
| [Compose](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51928083066/job/160550592047) 的请求和结果两条用例在系统通知栏找不到可点击的节点 | 已有 `f15aa4d0` 改为用 UI Automator 点击通知正文。仍检查返回原 Activity 和一次性入口失效 |
| 上批仅覆盖 `334f0ef4`，android-tests 和 legacy 通过 | `195ad95f` 的 HttpWsCarrierTest 检查状态码分类。[NativeChatDeviceTest](../../native/smoke/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/smoke/NativeChatDeviceTest.kt) 增加两条回环用例，覆盖 401、403、503、前后台切换、重复登录时旧按钮失效、列表请求次数和已打开会话的草稿 |

手机只做轻量检查，重型验证交给 CI。已核对六种语言文案、调用链、[必查测试类](../../tooling/check_native_results.py)、工作流和发布说明。改动处的语法解析与 `git diff --check` 通过。**待 CI 验证**。获专用分支推送授权后，核对实际 SHA 上的 verify、Compose、legacy 和 android-tests，复查两条通知点击用例及 `017a0556` 的聊天登录回归。真实引擎回收、锁屏与同址重启仍待真机验收。

已刷新并核对 66 个远端分支、6 个本地分支和 4 个工作树。复用 `76c88a73`、`c0bb8118` 和 `d1cf6c30` 的传输、目录与工作区实现。旧路径的 Host 转发、终态拒绝、取消和只读行逻辑已在 DshHost 与 SessionTransport 核对。未创建临时分支或工作树，保留参考树、两个 ukffv 工作树及原有文档改动。渠道补丁仍为 `daf9871f`，移植记录见下文。

## 从通知返回独立壳 · room/2dsk0

`00938537` 按通知隔离返回入口，撤回和替换时让旧入口失效。存活的任务复用原会话，冷启动先走引导或登录。`474aeebf` 和 `a7fd826a` 合入冷启动、审批和结果回归。`50f8e5c1` 补充系统通知栏点击、跨主机同名会话和首页重建检查。`bd23ef8c` 让点击用例核对实际返回入口与冷启动动作是否一致。详见[当前交接](../../HANDOFF.md)。手机只做轻量检查，重型验证交给 CI。仅合入本地 `main`，待 CI 验证。

## 独立壳后台任务结果提醒 · room/ho4gr

本地 `main` 的 `b0d92c42` 从现有会话连接取得轮次结束信息。`ea62fd31` 合入香云的投递器，`d0d945d7` 合入缂丝的设备回归，`d45fc16f` 处理新结果被系统拒绝时的旧提醒。当轮交接见 `git show da57257d:HANDOFF.md`。手机只做轻量检查，重型验证交给 CI。未推送、发布或安装，待 CI 验证。

## 独立壳后台请求提醒 · room/rrv33

本地 `main` 已在 `955044b6` 的保活基础上接入待审批和提问提醒，代码落点 `effb1633`。集成复核在 `2469f00c` 补上登录前清理旧提醒的逻辑和设备回归。见[本轮交接](../../HANDOFF.md)及[审批与后台核对表](android-native-approval-audit.md)。手机只做轻量检查，重型验证交给 CI。独立壳改动待 CI 验证，未推送。以下为历史记录。

## 2.3.23 发布复核 · room/q9g3o

[正式版 v2.3.23+12261045](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.23%2B12261045) 与本轮发布时的远端 `main` 均指向 `8245d304`。本次保留 Flutter 正式入口和既有聊天读取资格。独立原生壳仍是验证入口。下方分阶段记录中的版本、验证状态和推送授权只描述当时的操作。

- [候选验证 51883051259](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51883051259) 通过 Android 集成、旧界面、Compose 和 verify 四个作业。Node 通过 533 个测试，Android 11 模拟器完成 129 个 Compose 用例，Flutter 主套件通过 3,484 个、跳过 5 个。
- [正式发布 51885572612](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51885572612) 的两组设备测试、verify、构建、签名、发布、metadata 和 delta 均成功。独立的 android-tests 仅在候选分支运行，已在相同提交通过。
- [发布说明](../../RELEASE_NOTES.md) 与 GitHub Release 正文一致。正式 APK 为 `dsh-pocket-2.3.23-arm64.apk`，签名作业、发布资产与更新清单的 SHA-256 均为 `3009ee5541567c4cab28ef754f971badd29941968787b1624a0fcfb6d52aa51a`。两份增量补丁分别对应 2.3.22 和 2.3.21 的正式包。
- 手机只做轻量检查，重型验证交给 CI。未在手机安装 APK，也未使用真实模型账号验证第三方服务行为。所有本轮临时本地分支和工作树均已清理，参考树及既有 `ukffv` 工作树保留。

| 工作 | 来源和主线落点 |
| --- | --- |
| 正式宿主保活与通知 | 短笛 `e98028e2` 经 `b64dc499` 接入本机和远端服务。蓝山 `aaceed5e` 经 `c94d0973` 接入 ChatNotifier。共用策略位于 [core-platform](../../native/core-platform)，独立壳仍需接入服务及系统通知 |
| CI 失败修复 | 瑰夏 `5736f2ca` 修正双题草稿夹具。短笛 `633c20f9`、蓝山 `7a1cc4d1` 经 `98daca00` 修正禁用控件触摸与审批等待。瑰夏 `3d167bb8` 恢复通知的结束序号、轮次和来源会话，原先失败的六条通知回归已通过 |
| Agent 身份 | 短笛 `91c5ed06` 与蓝山 `050d3d7a` 的回归经 `9fcddc02`、`a9eaa2d6` 合入。瑰夏 `8245d304` 将身份过滤接入 Agent Host 和 Bridge 两份启动、直连与网关路径，核对打包清单和回环结果。升级时须重启已有进程并更新远端宿主 |

下一步按[审批与后台核对表](android-native-approval-audit.md)接入独立壳的后台服务、通知撤回与重连，继续真机锁屏和覆盖安装验收。避免并行启动两个会话读取者。

## 两轮集成复核 · room/q9g3o

本地 `main` 的补修提交为 `05a213fc`。此前续答只比对会话、调用编号和题目内容。撤回再投或重连后，即使内容完全相同，新卡片也必须重新选择。现在仅在同一连接中持续存在且内容不变的题目复用卡片，提交时和发出请求前均核对投递身份。正常刷新保留选择。

`SessionInteractionTest` 覆盖正常刷新、撤回重投、新连接下拒绝旧答复和新卡片成功提交，`ChatRequestCardTest` 覆盖重投后清空旧选择。已核对两轮共七个原生测试类及九份 Dart 套件的 CI 接线。手机只做轻量检查，重型验证交给 CI。该批回归已在 2.3.23 候选 CI 通过。

## 2026-12-26 审批恢复与通知回归 · room/q9g3o

主线基线为 `0c93a292`。独立壳回前台时重新订阅，收到身份匹配的有效快照后才允许操作。已发起的审批决定在同一主机、同一会话重投时留给用户手动处理。新审批仍遵循当前授权，提问始终由用户作答。

| 来源 | 本地 main 落点与验收范围 |
| --- | --- |
| 瑰夏 `810754b1`、`990a1076`、`98bc177f` | 区分未发出的认领与已发起的答复。退后台清理旧票据的提问草稿，正文草稿及同会话授权保留。旧连接的错误和续答回调不能覆盖恢复后的状态。修正两处测试握手顺序，先发 ready 再等 follow。见[阶段清单](android-native-phase-1.md) |
| 瑰夏 `8a20ab7e` | `418c67f0` 移除旧测试主机后，三份生命周期测试还保留失效引用。改由 [SessionLifecycleHost](../../app/test/runtime/session_lifecycle_host.dart) 复用 `FakeDsh` 的登录、WebSocket 和状态回执。七个 Dart 套件加入 `session_tests` |
| 短笛 `7179e909` | 经 `b11f6af0` 合入 [NativeChatDeviceTest](../../native/smoke/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/smoke/NativeChatDeviceTest.kt)。模拟主机拒绝、手动处理和回前台重投，核对新旧客户端、定时提问认领、撤销授权后的手动审批 |
| 蓝山 `c7b80aea` | 经 `5745d2d0` 合入 [Pocket CI](../../.github/workflows/pocket.yml)。后台暂停用例进入会话清单，后台联网提示单独运行行为用例，保留缺少基准图的 golden 组供独立验收 |

手机只做轻量检查，重型验证交给 CI。已检查提交祖先、工作树、CI 脚本语法、九份 Dart 套件的路径及直接本地导入、三份原生测试的报告清单、界面标签和 `git diff --check`。该批回归经修正后在 2.3.23 候选 CI 通过。本轮三个临时分支和工作树已清理。保留参考基线、原有未跟踪文件及两个历史 `ukffv` 工作树。

此阶段未改正式应用和版本号，后续发布见文首。独立壳退后台仍会停止订阅。下一步按[核对表](android-native-approval-audit.md)接入已有的后台工作信号和系统通知，验收锁屏、撤回及恢复时的去重。

## 2026-12-26 前台定时提问 · room/q9g3o

已刷新全部远端分支并核对工作树。基线 `3448872a` 已包含 `24ed4928` 的阻塞计时和续答。独立壳沿用 [Dart 协议](../../packages/dsh_client/lib/src/session_api.dart#L782-L786) 和现有会话连接，补齐前台等待认领。三方提交均已合入本地 `main`，初次集成为 `dab3b179`，整体验收补修为 `05479331`。

| 负责人和来源 | 主线落点与范围 |
| --- | --- |
| 瑰夏 `88c8cfa4`、`496af8c3` | `NativeConversations` → `ChatHostModel` → `SessionActions.claimQuestionWait` → `userQuestions/attachWait`。同一请求同时只能有一个有效认领，释放后可再次认领。卡片离开、答复发出、主机取消或会话退役时释放，关闭后的迟到帧无效 |
| 短笛 `68109cdb`、`7ee21a96` | 经 `ce7f3eb2`、`dab3b179` 接入 `ChatScreen` 和 `ChatRequestCard`。只为 `timed` 且有非空白 `callId` 的等待认领。收到主机剩余时间后才显示秒数，编辑不暂停，归零不代用户拒答，流结束或出错即撤下计时 |
| 蓝山 `3835ec01` | 经 `2909a219` 合入 `SessionInteractionTest`，覆盖同连接认领、无效请求、关闭再认领、异常帧、答复、取消和重新注册。瑰夏补充空白标识、极大时长和独立壳设备接线检查 |

整体验收时，瑰夏在 `05479331` 补齐等待转续答的交接。主机先发 `continued` 时，客户端立即释放同一会话、同一调用的等待，迟到的原答复拒绝不会恢复旧卡片。续答发送前再次核对题目和选项，防止同一调用换题后误发旧答案。主机返回 `false` 时，界面显示提交失败并保留当前卡片的选择。`SessionInteractionTest` 覆盖事件顺序与换题，`NativeChatDeviceTest` 覆盖等待、续答和失败提示。

手机只做轻量检查，重型验证交给 CI。`git diff --check`、回调与测试标签、[CI 报告清单](../../tooling/check_native_results.py) 已核对。`SessionInteractionTest`、`ChatRequestStateTest` 和设备用例 `ChatRequestCardTest`、`ChatScreenTest`、`NativeChatDeviceTest` 已在 2.3.23 候选 CI 通过。已清理本轮三个临时工作树和分支，保留旧 `ukffv` 工作树、参考基线及原有未跟踪文件。

此阶段基线为 `2.3.22+1`，保留正式应用入口和 Dart 宿主请求路径。后续优先核对后台审批保活、通知抑制和回前台重投，详见[审批与后台核对表](android-native-approval-audit.md)。

## 2026-12-26 续接记录 · room/2n8yv

天舟从本地 `0a898330` 接手，已刷新 origin 并核查所有分支、工作树和历史补丁。手机只做轻量检查，重型验证交给 CI。用户本轮仅授权推送 `ci/pocket-ukffv-native`。正式入口仍由 Flutter 启动，未改远端 main、未发布、未安装。根目录发布说明仍对应 `2.3.22+1`，以下功能属于独立壳开发进度。

| 来源 | 本地 main 落点 | 验收范围 |
| --- | --- | --- |
| 祝融 `7a343be9`、天舟 `0a90f9fc` | [安装器回归](../../runtime/tests/agent-host-install.test.mjs) | 两个安装器均通过回环 HTTP 读取部分 ZIP，收到进度后取消，检查 AbortError、连接关闭和空目录。校验和、大小、版本及禁止覆盖由独立用例检查。沿用 `f6255d7e` 的写入流关闭逻辑 |
| `ukffv/3a-dsh` 的 `t89s8a`，基线 `b86023aa`，补丁 `daf9871f` | 天舟 `fc6b948d`、`74e5d533`、`173c1dad`，羲和 `49515050` 经 `6d060158` 合入 | 独立壳更多菜单 → 模型渠道。复用 [ModelRoutes](../../native/feature-settings/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/settings/ModelRoutes.kt) 和主线列表，接入拉取模型、确认删除、网关与账号状态、备注、连接方式和认证头。保留地址校验、换址重输密钥与写后回读 |
| 鹊桥 `96144d1d` 和最终修订 `a5adef7d` | `100b9ca7`、`da835b0f` | 设备用例沿用 ChannelSettingsTest，覆盖分配、撤回和不支持渠道的主机重试。协议回归在 ModelRoutesTest。两类均在 CI 报告必查清单 |
| Dart 的 createSessionInWorkspace 与 LocalPaths.workspace | 天舟 `cc4eac04`、`f4e7d0a9` | 抽屉、新会话按钮及 /new 经 [ChatHostModel](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/ChatHostModel.kt) 创建。明确收到 workspace/not-found 后才改用 /root/workspace 一次。主机或会话失效、超时和拒绝均不会触发再次创建。回归位于 ChatHostModelTest 和 session_tests 的 workspace/session_creation_test.dart |

旧代码的另一套页面、控制器和写入后本地拼接结果没有整批移植。主线在保存成功后逐项确认分配，按当前渠道 ID 撤回，避免误清同一 Agent 的其他渠道。自定义头与环境变量不进入页面状态，含这些字段的地址只读。已绑定 DSH 独立提供商的渠道不能在此删除，仍需实现跨存储解绑。渠道速度探测、网关逐路统计及高级字段的完整编辑仍待迁移。

本轮三个临时工作树和分支已核对并清理。原 `ukffv/3a-dsh` 六个未提交文件仍原样保留，含与主线决策不同的暂存分配及单独详情页。原 `ukffv/3a-files` 干净，文件浏览已由 `12a75a2f` 接入，原房间占用情况无法确认。天舟继续跟踪这两处旧现场，未清理参考树或主树原有未跟踪文件。

### 会话复核与后续

- 第二轮收尾（羲和接手 `tefea8`，因天舟达 100 轮上限）：已合入祝融 `5aaf460c`（`tdvz7p`，创建遇 `workspace/not-found` 时若所选工作区已变则不再误开默认会话）、羲和 `2e10f56c`（`tkt5xw`，[ChannelSettingsTest](../../native/feature-settings/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/settings/ChannelSettingsTest.kt) 新增过期模型拉取不覆盖手动输入与 DSH 绑定渠道不可删除两个回归，共 10 个用例）以及鹊桥 `4230a0aa`（`td7ec3`，[审批与后台核对表](android-native-approval-audit.md)）。本轮三个临时工作树与分支均已清理。后续 `8df1e1e6` 已补 `DshSettingsRow` 禁用语义与自动审批失败重试；`24ed4928`、`0467c316`、`544f8839` 已补真实 binding、`watchTimeout`/续答和控制流恢复。独立壳后台服务/通知仍待生产化。
- **历史状态（已被顶部收尾状态取代）**：CI `51857231314`（`da835b0f`）记录时 `verify` 仍 `in_progress`，该运行随后已全链成功，并由 `c41218e7` 的 `51818467768` 完成发布验证。记录时的本轮合入提交曾**待 CI 验证**，不能据此推断当前本地 `544f8839` 已验证；该提交尚未推送。记录时未推送任何分支、未发布、未安装。
- 同 URL、同会话 ID 切换绑定见 SessionOwnerTest 和 SessionInteractionTest。同一 eventId 在新 clientId 上重送，只允许当前请求对象作答。首次快照被识别为子代理时 SessionControls 撤销写权限，前后台、分叉及队列清理已有对应回归。
- 正式应用的 quiet 降流策略仍归 ChatController。独立壳暂停时会撤销操作并停止订阅，尚未接入后台保活与通知抑制。SessionCommands.cancel 与 Dart 均只发送 sessionId，不能声称服务端会校验某一次执行。下一步核对后台审批与定时提问，再按下文生产切换清单推进。

## 上一轮交接快照 · room/ukffv

以下为接手时的历史记录，原 CI 失败、渠道工作树和待办均以顶部收尾状态为准，不再代表当前代码状态。

## 从哪里接手

| 位置 | 交接时的状态 |
| --- | --- |
| 本地 `/root/workspace/dsh-pocket` | `main` 的代码快照为 `ef0e5335`。相对 `c41218e7` 多 133 个提交，涉及 265 个文件。本交接文档在该快照后单独提交 |
| `origin/ci/pocket-ukffv-native` | `ef0e5335c295ec190801df8e44682c4f5774225a`，可从远端恢复已集成代码。未包含下文的未提交工作树 |
| `origin/main` | `c41218e7`，未推送本轮重构。版本仍为 `2.3.22+1`，本轮没有发布或安装 |
| 协作记录 | 房间 `room/ukffv`，集成负责人为蓝莓（Codex）。[底座记录](android-native-phase-0.md)和[阶段集成表](android-native-phase-1.md)列出各成员提交及等价落点。CI 和工作树状态以下文为准 |

完整蓝图位于主工作树的 `docs/design/android-full-native-plan.md`，尚未纳入 Git。换机时需另行保留，单独拉取 CI 分支拿不到该文件。不要清理主树已有的 `.qwen/`、未跟踪文档、`reference/flutter`、`reference/flutter-2.2.1`、`pocket-flutter-reference` 工作树或历史分支 `ci/pocket-native-verify`。

## 第一优先级 · 恢复完整 CI

| 代码与运行 | 已核实的结果 |
| --- | --- |
| `ef0e5335` · [51850670785](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51850670785) | **失败**。[verify](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51850670785/job/160302621092) 的 Node 测试共 519 个，517 通过，2 个 Kiro 用例失败。Android 集成、旧界面、Compose 三个作业均通过，Android 11 Compose 作业完成 107 个用例 |
| `5ecd97aa` · [51849737273](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51849737273) | AGY 在取消下载时清理目录报 `ENOTEMPTY`。随后被新推送取消。`f6255d7e` 让写入流关闭后再清理，两条 AGY 回归在最新运行均通过 |
| `e78fa3ba` · [51846779850](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51846779850) | 最近一次四个验证作业全部通过的基线，含 104 个 Compose 设备用例。此后新增的代码须单独验证 |

最新运行在 `Test the local bridge and Agent installer` 停止。本地化生成检查、独立 Kotlin JVM 测试与构建、发布说明与会话逻辑、Flutter 界面回归均被跳过。Android 集成作业只执行指定的应用测试，不能替代这些步骤。构建发布包、签名、发布和更新附件作业均跳过。

### Kiro 复现线索与通过条件

1. 查看 [agent-host-install.test.mjs](../../runtime/tests/agent-host-install.test.mjs#L222) 同一测试的 agent host 和 bridge 两个变体。新增用例用 `data:application/zip;base64` 模拟下载，在收到 `Downloading` 进度时执行 `abort()`。两个变体的失败日志均指向 Node 内置 Undici 的 `abortFetch`，报 `Cannot read properties of undefined (reading 'error')`。尚未证实实际 HTTP 下载有同样问题。
2. 建议先把取消场景拆成独立用例，用现有 AGY 测试的本机 HTTP 服务提供部分 ZIP 响应，等下载开始再取消。保留对取消异常、临时目录为空、未安装二进制的断言，并让校验和、体积、版本及拒绝覆盖测试独立执行。若 HTTP 也失败，再检查 [host 安装器](../../runtime/agent-host/lib/agents/agent-install.js) 和 [bridge 安装器](../../runtime/bridge/dsh-go-bridge/lib/agents/agent-install.js) 中的 `saveDownload` 与 `installKiro`。
3. 在同一修复提交上确认四个验证作业全部通过。检查 [工作流](../../.github/workflows/pocket.yml) 和 [测试报告检查脚本](../../tooling/check_native_results.py) 要求的 54 个 JVM 测试类、27 个设备测试类都产生成功用例。新增主聊天资格回归还要列入 `session_tests`。

## 现场保留 · 不要按分支祖先关系直接删除

| 来源 | 现场和责任 |
| --- | --- |
| `t89s8a`，柠檬（DSH），`ukffv/3a-dsh`，基线 `b86023aa` | `/root/workspace/ukffv-3a-dsh` 留有 **6 个 intent-to-add 文件、1476 行**。成员已停工，蓝莓负责后续比对。基础实现已在 `92b762db`；增量当时尚未集成，现已由 `fc6b948d`、`74e5d533`、`173c1dad`、`49515050`、`6d060158`、`100b9ca7`、`da835b0f` 移植，原工作树仍须保留 |
| `tqc4jb`，原分配给石榴（Devin），`ukffv/3a-files`，基线 `939f2f93` | `/root/workspace/ukffv-3a-files` 复查时干净，无独有提交。蓝莓已在 `12a75a2f` 接入只读目录和带版本校验的文本窗口。该树在此前清理后再次出现，先核实成员是否仍在使用 |

渠道未提交文件均在 `native/feature-settings/src` 的 `settings` 包。主代码为 `ChannelSettings.kt`、`ChannelSettingsApi.kt`、`ChannelSettingsForm.kt`、`ChannelSettingsState.kt`，测试为 `ChannelSettingsApiTest.kt` 和 `ChannelSettingsTest.kt`。当前稳定补丁 ID 为 `daf9871f8040c58e0e9088ada0e9db8be6444e23`。仅备份分支指针会遗漏全部六个文件。

接手时先比对 [ModelRoutes.kt](../../native/feature-settings/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/settings/ModelRoutes.kt) 和 [Dart 渠道契约](../../packages/dsh_client/lib/src/agent_backends_channels_api.dart)。主线已有列表、编辑、分配及写后回读。当时候选增量包括模型拉取、渠道删除、网关状态、备注、传输方式和认证头，这些功能现已落地，剩余缺口见上方续接记录。两套代码有同名页面和测试，当时不能整批覆盖；保留主线地址校验、地址改变须重新输入密钥及写后回读规则。原工作树仍须在确认没有独有内容后再处理。

## 入口与行为边界

- **正式应用** 由 [MainActivity](../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/MainActivity.kt) 启动。[ChatController](../../app/lib/state/chat_state.dart) 按[连接资格](../../app/lib/state/connection_state.dart)选择唯一读取者。合格 Android 本机、SSH 和有 DSH 的配对电脑主聊天走原生读取。中继、子代理、仅有 Agent 的电脑和其他平台仍走 Dart。正式发送、审批、宿主请求归 Dart。原生故障须提示并允许重试，禁止静默切换或双订阅。
- **独立壳** 从 [NativeMainActivity](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeMainActivity.kt) 进入聊天列表，经首次声明后使用本机端口和启动令牌登录。只连 `127.0.0.1`，Cookie 仅驻内存。会话、Agent、蜂巢、搜索、设置、终端和文件入口见 [NativeConversations](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeConversations.kt)。[PocketNativeActivity](../../app/android/app/src/debug/kotlin/io/github/kouzakiumi/dsh_pocket/PocketNativeActivity.kt) 是私有调试入口，复用现有引擎控制器，没有独立壳聊天写权限。
- **会话和审批** 复用 [SessionOwner](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionOwner.kt) 和 [SessionRpc](../../native/core-protocol/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/core/protocol/SessionRpc.kt)。认证暂停会撤销写权限并阻断迟到事件。答案与原提问对象绑定。明确拒绝才恢复手动卡片，结果不明不自动重发。分叉和队列写有并发去重。旧连接失效优先于迟到的 HTTP 结果。
- **已核对的成员提交** 包括 `c2845d33` 的宿主答复、`c0bb8118` 的 15 个目录端点、`b1c38e0e` 的本地登录、`d1cf6c30` 的工作区重订阅、`069d54d9` 的时间线修订，均已进入主线。Agent 的 `turn` 在 `8b9cdfcd` 已从 `instanceId` 与 `activeTurn.turnToken` 读取，缺字段时才为空。
- **长消息** 由 `e9218baf` 增加分块纯文本阅读。[设备用例](../../native/feature-chat/src/androidTest/kotlin/io/github/kouzakiumi/dsh_pocket/chat/ChatTimelineTest.kt) 覆盖 2001 条消息跳转和超过 1 MiB 的末尾内容。真机快滑、首字延迟、帧率和 PSS 峰值仍未验收。

## 历史接续顺序 · 已完成项以顶部收尾状态为准

1. 复核 [ChatHostModel](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/ChatHostModel.kt) 中同 URL、同会话 ID 切主机，断线更换 clientId 后重送 eventId，前后台与 quiet 切换，取消、分叉和子代理隔离。当前取消在客户端检查会话及帧，协议仅发送 `sessionId`，未证明能绑定服务端某次执行。新建会话已传 `workspaceId`；`workspace/not-found` 时一次默认目录回退已由 `cc4eac04`、`f4e7d0a9` 落地，回归见上方来源表，不再是待办。
2. 核对自动审批的通知抑制、后台订阅保活、远端身份变化时撤销授权，以及定时提问的等待和续答。不得把自动允许直接等同于提升新会话权限。
3. 对齐主机恢复、跨主机蜂巢和成员权限、剩余设置及文件预览。再接入正式启动、分享、深链、通知、更新、权限和进程恢复。原生 SSH、配对、中继和 Flutter 运行时移除仍未交付。
4. 正式切换前验证长会话、中文输入法、系统粘贴、无障碍、锁屏重连和 2.3.x 覆盖升级数据保留。最终检查 Android 发布包不含 Flutter 运行时与旧 UI，并验证其他平台。涉及安装或发布须另获授权。

## 接手检查命令

先读 [AGENTS.md](../../AGENTS.md)。手机只做轻量检查，重型验证交给 CI。以下命令在主工作树执行，仅刷新远端跟踪引用并读取状态。

```bash
git branch -a -vv
git worktree list
GIT_TERMINAL_PROMPT=0 git fetch --no-tags origin 'refs/heads/*:refs/remotes/origin/*'
git status -sb
git log --all --oneline -15 -- '*ChannelSettings*.kt' '*ModelRoutes*.kt' '*agent-host-install.test.mjs'
git -C ../ukffv-3a-dsh status -sb
git -C ../ukffv-3a-dsh diff --stat
git -C ../ukffv-3a-dsh diff --binary | git patch-id --stable
git -C ../ukffv-3a-files status -sb
gh run list --branch ci/pocket-ukffv-native --limit 3 --json databaseId,headSha,status,conclusion
gh run view --job 160302621092 --log-failed
```

仅获准推送专用验证分支 `ci/pocket-ukffv-native`。同一分支的新推送会取消进行中的旧验证。不要手动触发发布工作流，不要推送远端 `main`、发布或安装。后续迁移收尾须合入本地 `main`，核对源提交、实际入口、测试和[发布说明](../../RELEASE_NOTES.md)，再清理已交付且无独有改动的临时工作树。
