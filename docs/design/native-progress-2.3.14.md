# DSH Pocket · Android 原生重构进度报告

2026-12-22  ·  v2.3.14+12221658  ·  [06734819](https://github.com/KouzakiUmi/dsh-pocket/commit/067348191baf39f8546b8fa5b74d4040d2334140)

## 01　本次发布

本版重点迁移聊天阅读和设置页面。聊天正文、代码、表格和图片已用原生控件显示。主列表滚动、输入、会话写入和导航仍由 Flutter 与 Dart 负责。

| 指标 | 2.3.13 → 2.3.14 或本版结果 |
|---|---|
| 原生视图类型 | 18 → 32 |
| 复用设置整页的文件 | 3 → 12 |
| 模拟器设备测试 | 130 / 130 |

### 版本与范围

- **正式发布**　2.3.14+12221658 · arm64 · 主线提交 06734819。对照上一正式版 2.3.13+12220326（85235bc4），共 31 次提交，涉及 302 个文件。
- **升级方式**　正式 APK 约 423.0 MB。已发布从 2.3.13 和 2.3.12 升级的差分包，分别约 39.2 MB 和 44.7 MB。建议使用应用内更新，已有会话和设置无需迁移。

### 日常使用变化

- **阅读与操作**　普通消息支持原位选字。长代码可横滑或换行，长表保持列宽对齐。长按菜单、回复操作、文件改动卡、步骤详情和本轮轨迹使用原生控件。
- **模型与主题**　DSH 根据名称宽度切换单列或双列，Agent 以单列显示名称和说明。渠道菜单支持点外部或按返回键收起。模型卡片、设置和蜂群更多区域跟随主题包。
- **蜂群恢复**　回到前台时补读房间消息、进度和成员状态。已打开或重新点开的成员会话检查最新回复，刷新不重发任务。
- **删除提醒**　永久删除成功后，顶部悬浮提醒可关闭，4 秒后自动消失。回归测试中，抽屉搜索栏原先下移 86 个逻辑像素，修复后位置不变。永久删除仍需确认且不可撤销。

**统计口径**　视图类型按 Android 宿主 nativeui 目录的插件注册名去重。新增 16 种，移除 2 个独立入口并合入设置整页。设置复用按 app/lib 中直接返回 NativeSettingsPage 的文件计数。一个文件可服务多个页面，两项指标均不代表项目完成率。

[正式版](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.14%2B12221658) · [下载 APK](https://github.com/KouzakiUmi/dsh-pocket/releases/download/v2.3.14%2B12221658/dsh-pocket-2.3.14-arm64.apk) · [发布说明](https://github.com/KouzakiUmi/dsh-pocket/blob/067348191baf39f8546b8fa5b74d4040d2334140/RELEASE_NOTES.md) · [源码差异](https://github.com/KouzakiUmi/dsh-pocket/compare/85235bc4472a0941ea6ef23ad582955f373e2c08...067348191baf39f8546b8fa5b74d4040d2334140) · [原生视图注册](https://github.com/KouzakiUmi/dsh-pocket/blob/067348191baf39f8546b8fa5b74d4040d2334140/app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/nativeui/NativeActionPanelPlugin.kt)

## 02　哪些功能已迁移

按用户实际经过的界面和操作划分。一个页面可以同时包含 Kotlin 控件、Flutter 容器和 Dart 业务逻辑。下表列出 2.3.14 累计状态。

### Android 已接管的部分

- **设置页面**　首页、搜索、界面、个性化、系统权限、通知、诊断、隐私与分享、后台运行、会话权限、引擎参数首页及多项表单、图像与视频设置和服务详情。路由和保存仍复用现有控制器。
- **会话与工具**　搜索和归档浏览使用原生输入及结果列表。恢复、永久删除确认、等待和失败详情使用原生面板。日志、完整输出、文件改动详情直接使用原生视图，失败时提示并可重试。
- **消息内容**　普通正文、链接、标题、常规引用、代码、表格、提示框、Markdown 位图与独立公式已接入原生控件。跨段选字通过「选择文字」完成。

### 仍由两端协作的部分

- **聊天与输入**　Flutter 管理主列表、滚动锚点、抽屉和输入框。Android 显示斜杠指令、主聊天引用候选和模型选项。SVG、行内公式、交互卡片与特殊提问仍保留专用渲染。
- **主会话读取**　本机与远程原生读取均默认关闭。诊断页分别设置，完整重启后生效。仅支持符合条件的 Android 本机、SSH 和装有 DSH 的已配对电脑。中继、子代理及仅装 Agent 的电脑沿用 Dart。
- **Agent 与蜂群**　地图底图等局部视图使用 Kotlin。房间界面、成员会话、模型与权限状态、任务同步和断线恢复仍主要由 Flutter 与 Dart 管理。
- **系统与入口**　Android 插件提供运行环境、文件、媒体、通知和更新能力。权限、重试及偏好仍有 Dart 编排。启动、页面导航、深链及返回栈仍依赖 Flutter。

**需保留的边界**　原生读取仅接管读取。发送、取消、审批、提问及宿主请求继续走 Dart。SSH 和配对隧道、中继、跨平台共享协议按现有约定保留，后续界面迁移不应改变这些权限和连接规则。

[设置整页](https://github.com/KouzakiUmi/dsh-pocket/blob/067348191baf39f8546b8fa5b74d4040d2334140/app/lib/ui/settings/native_settings_page.dart) · [主聊天列表](https://github.com/KouzakiUmi/dsh-pocket/blob/067348191baf39f8546b8fa5b74d4040d2334140/app/lib/ui/chat/chat_list.dart) · [会话控制器](https://github.com/KouzakiUmi/dsh-pocket/blob/067348191baf39f8546b8fa5b74d4040d2334140/app/lib/state/chat_state.dart) · [迁移清单](https://github.com/KouzakiUmi/dsh-pocket/blob/067348191baf39f8546b8fa5b74d4040d2334140/docs/design/native-migration-inventory.md)

## 03　验收结果与后续安排

候选验证和正式发布使用同一提交。候选流程覆盖模拟器和应用集成，正式流程重新构建、校验签名并发布。以下测试数按各自范围列出，重复配置不相加。

### 本次验证

- **Android 控件**　Android 11 模拟器通过 130 项设备测试，覆盖 33 个测试类。独立 Kotlin 模块本地通过 353 项 JVM 单测。应用端设备测试编译和运行环境集成检查通过。
- **聊天与会话**　候选版 Flutter 各组累计通过 3,376 次，含双配置重复执行，另有 13 次跳过。客户端通过 257 项，3 项需要在线环境的测试跳过。蜂群回前台和成员会话恢复在两种读取配置下均有覆盖。
- **删除与更新**　本地串行通过 35 项删除与归档回归，包括确认、切主机、部分失败、悬浮层关闭和键盘弹出。候选构建另通过 28 项版本检查和更新相关测试。
- **发布核验**　构建首次遇到 Maven Central 限流，同一提交重跑后成功。已核对签名校验结果、发布标签、说明正文、整包摘要、更新元数据与差分包。
- **任务板核对**　本轮 105 张任务卡均已关闭。「原生聊天图片」已在 6199e237 实现并经复核，两个用例已纳入设备测试。任务卡只覆盖本轮拆分出的工作。

### 建议按以下顺序继续

- **1　先做真机对照**　用同一台手机、同一会话对照长回复、滚动、内存和耗电。覆盖锁屏、后台完成、断线、切主机及进程重启，确认无漏消息、重复订阅或重复操作。
- **2　迁移聊天外层**　优先主列表和滚动锚点，再推进输入框、附件与会话抽屉。逐项验证上翻不跳动、草稿不丢失、选区和键盘行为稳定。
- **3　迁移房间与导航**　逐步迁移蜂群房间与成员会话界面，再处理文件、终端、远程等外围页面。根导航最后切换，单独验收深链、返回栈与进程恢复。

**验收边界**　同机性能和第三方主题还需实测。图片需补测动图、大图采样上限及 Android 8 的照片方向。另需检查图片和代码栏取消触摸后是否会误打开或复制，代码审阅提出的这一风险尚未复现。

[候选版验收](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50993893841) · [正式发布记录](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/51011823291) · [蜂群恢复用例](https://github.com/KouzakiUmi/dsh-pocket/blob/067348191baf39f8546b8fa5b74d4040d2334140/app/test/hive/hive_foreground_test.dart) · [删除提醒用例](https://github.com/KouzakiUmi/dsh-pocket/blob/067348191baf39f8546b8fa5b74d4040d2334140/app/test/state/drawer_delete_test.dart) · [同机验收步骤](https://github.com/KouzakiUmi/dsh-pocket/blob/067348191baf39f8546b8fa5b74d4040d2334140/docs/design/native-session-in-app.md)

## 安装包核对

文件 `dsh-pocket-2.3.14-arm64.apk`，共 423,049,114 字节。

SHA-256 `f7c84dd84a171fadfc1853adc4f11536c352d5e2e50a7dc0d0b14a719d0a78fc`
