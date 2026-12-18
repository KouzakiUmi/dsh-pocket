# DSH Pocket 原生重构交接 · 2026-12-19

> 本文保留 2.3.1 发布前各轮开发现场。下文的分支位置、构建状态和合入步骤均为当时记录。后续开发请从最新主线创建独立工作树，发行说明见根目录 [RELEASE_NOTES.md](../../RELEASE_NOTES.md)。

## 模型面板迁移 · 12 月 19 日第三轮

**最新检查点为 `checkpoint/native-7e92cae`**，对应 `7e92cae504951584e3865592000f4f4d5c0e08ef`。[本轮 GitHub Actions](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50388606606) 在记录时仍在执行。接手请从此检查点继续，旧轮次的命令和状态仅供追溯。远端功能分支 `ci/pocket-session-model` 在记录时是 `19f3fb2`，主线未动，未发布。

| 位置 | 本轮行为 | 复查重点 |
| --- | --- | --- |
| `model_sheet.dart`、`native_model_list.dart`、`session_model_picker.dart` | DSH 的当前渠道超过 8 个模型时使用 Android 列表，与外部 Agent、蜂群共用平台通道实现。保留名称和描述搜索、确认保存及思考深度。 | 两个渠道返回相同模型 ID 时切换渠道，旧视图点击不能生效。只读、撤销和关闭动画期间不应提交选择。 |
| `agent_settings_page.dart` | Agent 新对话默认模型长列表可搜索、清除，提交前复核连接、主机、默认值和模型是否仍可用。 | 选择时切换主机，核对新旧主机的默认值都不变。现有会话、模式和思考深度独立。 |
| `NativeModelPicker.kt` | 长名称保留首尾，同名选项补充 ID，按整个目录识别重名。读屏节点使用完整文本和当前绑定的选中状态。 | 实机以 320dp、深色及 TalkBack 检查滚动复用和同名选项，再放大字号检查 Flutter 回退。 |

### 第三轮整体复核

九项任务的提交均已纳入 `7e92cae`。核对了模型、阅读、引擎日志、长输出四个插件的注册和通道名称，并检查了独立模块 AAR 中的实现类。下表按最终检查点的一次本地回归记录，不重复累计分项测试或重试。

| 范围 | 通过项数 | 覆盖 |
| --- | ---: | --- |
| Kotlin | 80 | 12 个测试类，包含目录增量、滚动锚点、引用身份和 ANSI 分行。`assembleDebug` 成功 |
| Flutter | 306 | 按工作流的 37 个文件及其筛选条件，使用 CI 字体配置，分别通过 286、19、1 项 |
| Dart 客户端 | 70 | Agent 订阅、会话记录、后端操作 |
| Node | 180 | 运行时桥接、安装与卸载、模型切换、蜂群等。本机 Node 26，CI 使用 Node 24 |

本机 `/tmp` 是符号链接，宿主还可能设置 `DSH_ROOT_NO_COMPANION=1`。前者会触发凭据和卸载测试的路径保护，后者会让默认桥接能力测试缺少陪伴功能。复测时只调整测试子进程。Kotlin 参照第二轮的 `java.io.tmpdir` 命令。以下命令可单独复测受影响的两个文件。完整的 Node 文件列表见 `pocket.yml`。

```bash
env -u DSH_ROOT_NO_COMPANION TMPDIR="$(realpath /tmp)" node --test --test-concurrency=1 runtime/tests/bridge-http-errors.test.mjs runtime/tests/pocket-agent-uninstall.test.mjs
```

修改涉及的 Dart 文件静态分析通过。仓库没有模型页的截图基准，未执行截图对比。没有安装 APK、验证实机交互或操作真实会话。以上结果不代替 GitHub Actions 的 APK 构建。

合入前先核对目标运行的完整提交号以及 `verify`、`build` 结果。检查功能分支有无新提交，在其干净工作树仅快进至通过验证的提交，不强推，不推送 `main`。若测试失败，在独立工作树修复后另建检查点。正式版继续保持 2.3.0。

## 续接进度 · 12 月 19 日第二轮

**本轮送验版本是 `2b6bafe`。** [完整验证与临时签名构建](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50386450638) 的目标为 `2b6bafe542329d30f9bd8e15885731c6e7f06099`。记录时仍在运行。主线未改，未发版，正式版仍为 2.3.0。下文第一轮记录留作追溯，其中的接手命令已由本节取代。

- 上一轮 [c31ada8 的完整验证](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50382041555) 的 `verify` 和 `build` 均通过。已核对 `19f3fb2` 仅增加交接文档，本地和远端 `ci/pocket-session-model` 均已快进到该提交。
- `bfce9d4` 汇合四项改动。两次验证分别遇到 NDK 下载包无法解压、Kotlin Gradle 插件解析失败。后续提交在准备 SDK 和 Gradle 插件时最多尝试三次，测试与编译失败仍会直接阻止合入。旧检查点的结果不覆盖第二轮最终代码。
- Kotlin 原生模型列表复用已确认的目录，筛选时接收行号。切换视图、目录变化或上一次更新尚未确认时发送完整目录。点击须与当前绑定的版本及模型 ID 匹配。
- 阅读窗口滑动时，Flutter 根据已脱敏且不可变的显示行判断重叠部分。确认行身份后用一次更新发送 `drop` 和新增 `rows`。普通编辑保持原有拼接方式。Kotlin 先检查版本、行数、字符预算再提交。原生搜索复用重叠区的结果，重复文本分行处理，引用仍校验行对象。
- 引擎日志的待执行滚动按代次取消，连续裁剪累积锚点偏移。长输出避免在异常高代理码元与 ANSI 转义相邻时拆开控制序列。用户可见行为写入根目录未发布说明。
- 本地独立 Kotlin 模块 77 项测试全部通过，`assembleDebug` 成功。模型、蜂群、阅读、引用、日志与长输出共 40 项 Flutter 回归测试通过。两处改动的 Dart 入口及测试静态分析均通过。此设备的 `/tmp` 是符号链接，凭据测试需把 `java.io.tmpdir` 设为规范目录。不要放宽应用的路径校验。

```bash
# 从送验工作树根目录执行
mkdir -p native/.gradle/ep8rr-tmp
(cd native && JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$(pwd -P)/.gradle/ep8rr-tmp" ./gradlew --max-workers=2 testDebugUnitTest assembleDebug)
gh run view 50386450638 -R KouzakiUmi/dsh-pocket --json headSha,status,conclusion,jobs
git ls-remote origin refs/heads/ci/pocket-session-model refs/heads/checkpoint/native-2b6bafe
```

接手时，新改动从 `checkpoint/native-2b6bafe` 建独立工作树。核对完整提交号、`verify` 和 `build` 均通过后，复查远端功能分支及本地工作树。只把已验证的提交快进合入 `ci/pocket-session-model`，禁止强推和推送 `main`。失败则在新检查点修复送验。实机项目沿用第一轮清单，另测连续出现相同消息、拖动日志时切换筛选、快速搜索模型后立即点击的行为。

## 第一轮历史记录

**目前先交接，未合并。** 最新代码是 `c31ada8`。交接分支 `handoff/native-20261219` 在此提交之上只增加本文档。请先确认 [CI 50382041555](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50382041555) 的 `verify` 和 `build` 结果，再决定是否合入功能分支。

本批只在功能分支验证。正式版保持 [2.3.0+12190314](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.0%2B12190314)，未发布 2.3.1。待确认实机行为后再决定是否发版。

## 从哪里接手

| 引用 | 用途 |
| --- | --- |
| `ci/pocket-session-model` | 待合入的功能分支。交接时远端为 `5093a4b`，本地为 `a19395d`，均早于最终检查点 |
| [`checkpoint/native-c31ada8`](https://github.com/KouzakiUmi/dsh-pocket/tree/checkpoint/native-c31ada8) | 冻结送验代码，含模型、启动、会话、长输出和日志变更 |
| `main` · `b733c12` | 正式版主线。推送会触发正式签名和发布 |
| `reference/flutter` · `8874bc9` | 原 Flutter 架构，仅同步适用的通用修复和上游功能，不发布 |
| `reference/flutter-2.2.1` · `c9b392c` | 切换前固定对照，保持不动 |

本批没有更新宿主、操作用户会话、修改全局模型默认值或安装 APK。功能分支 CI 的 APK 使用临时签名，不能直接覆盖正式版。请勿为了安装测试包卸载主力应用。

## 检查点与取舍

| 提交 | 变更 | 复查重点 |
| --- | --- | --- |
| `19e6da8`、`5093a4b` | 会话模型接口、原生选择器和运行时兼容补丁 | 真实 AGY 回读、拒绝反馈与新对话默认值隔离 |
| `129bfdd`、`a19395d` | 启动参数规划、阅读字符预算与窄屏适配 | 安全模式及 320dp 布局 |
| `083c762`、`eaadde4`、`45384d2` | 阅读搜索和长输出索引 | 重复消息、续行、增量替换 |
| `3581522`、`ff9fc4c`、`68c69e0` | 就绪检测、日志筛选、列表首帧、测试修正 | 旧启动回调、筛选变更、颜色状态和深色模式 |
| `c31ada8` | 交叉复核后修正 AGY 恢复时的模型优先级、默认值缓存、思考深度及错误提示 | 旧会话和新会话不能串值 |

早期的 `checkpoint/models-129bfdd` 与 `checkpoint/native-6a5be79` 仅供追溯失败用例，不能作为最终验收依据。回滚到上一版正式代码请使用 `b733c12`，保留现有工作树。

## 代码与行为

| 模块 | 入口与实现 | 行为边界 |
| --- | --- | --- |
| 已有会话 | `app/lib/state/agent_backend_state.dart`、`agent_settings_state.dart`、`app/lib/ui/chat/agent/agent_model_sheet.dart` | 已有休眠会话手动唤醒后拉取列表。新会话默认值单独保存。Antigravity 切换后回读当前会话，拒绝或未确认时显示提示，丢弃已切走会话的迟到回复 |
| 蜂群 | `app/lib/ui/hive/hive_model_sheet.dart`、`room_page.dart`、`room_side.dart`、`hive_panel.dart` | 成员列表、侧栏、详情共用入口。按设备、房间、席位、Agent 和会话键匹配。仅对可直连且唯一匹配的活动会话发请求，不创建会话、不代发消息、不切权限。休眠成员需先开始工作 |
| Android 模型列表 | `app/lib/ui/chat/session_model_picker.dart` → `NativeModelPlugin.kt` → `native/.../NativeModelPicker.kt` | Kotlin 列表复用行，Flutter 管弹窗与会话。超过 8 项可按名称或 ID 搜索。按视图和版本号检查返回的选择。非 Android、大字号或原生渲染失败时保留 Flutter 选项 |
| 模型协议 | `packages/dsh_client/lib/src/agent_backends_api.dart`，两套运行时的 `lib/agents/{hub,peers,dsh-peer}.js` 和 `lib/vendor/agent-backends/` | 调用 `capabilities` 和 `model`。内置 DSH 按活动会话读写，服务商目录分批读取。AGY 处理旧模型列表、延迟配置和不完整响应。切换不能改变已生成的文字，当前生成中的回复可能仍使用旧模型 |
| 引擎启动 | `DshProcess.kt` → `NativeGuestLaunch.kt`、`NativeStartupReadiness.kt` | Kotlin 模块处理 PRoot、Direct、tawcroot 共用环境与挂载，保留安全模式、补丁顺序和回退。进程归属与就绪超时按启动代次及单调时钟检查，超时仍为启动令牌 180 秒、端口 90 秒 |
| 原生阅读 | `NativeChatFeed.kt`、`NativeChatReader.kt`、`NativeChatPlugin.kt` | 按已接受的增量维护字符预算。搜索时末行变化只重查受影响行，未命中的草稿不会反复刷新结果。保留重复消息身份与引用校验。窗口仍限制 500 条、共 24 万 UTF-16 码元 |
| 长输出与引擎日志 | `NativeOutputText.kt`、`NativeOutputDialog.kt`、`NativeLogView.kt`、`app/lib/ui/engine/log_view.dart` | 长输出按行边界读取样式并复用跨行颜色状态。引擎日志卡片可搜索，筛选时只匹配新增行。退出筛选后恢复整份日志的复制和分享 |

Android 宿主仍保留 Flutter 导航、发送、会话订阅和审批。没有完成全 Kotlin 迁移。没有同设备、相同负载的性能前后对照，因此不报告加速百分比。

## 验证与现场复现

- [功能分支完整验证](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50382041555) 在交接时仍在执行。北京时间 2026-12-19 04:31，`verify` 正执行独立 Kotlin 模块测试，`build` 正在构建临时签名包。尚未确认最终通过。无需轮询，接手时查看一次结果即可。
- [前一检查点 68c69e0](https://github.com/KouzakiUmi/dsh-pocket/actions/runs/50380427404) 的 `verify` 通过，含 178 项 Node、70 项客户端、273 项 Flutter 测试及 Kotlin 模块验证。该结果未覆盖 `c31ada8` 的 AGY 回读修复，不能据此合并最终代码。
- 本地使用模拟会话跑过 12 项会话、模型和成员界面测试，另有 5 项日志测试。最后一轮另复测 8 项会话相关用例和 31 项 Node 用例，均通过。各轮重复的用例不累计。Flutter 静态分析覆盖修改的应用代码。
- 先前检查点暴露了 320dp 成员卡片溢出、两个测试环境设置错误及 ANSI 继承色断言错误。窄屏操作按钮已换行，测试分别验证上一行带入的底色与本行设置的前景色。
- 关键回归分布在 `app/test/agents/`、`app/test/hive/hive_{model_entry,session_model}_test.dart`、`app/test/engine/native_log_view_test.dart`、`native/src/test/` 和 `runtime/tests/pocket-{agy,dsh}-model.test.mjs`。已比对两边的 hub、peers、dsh-peer、Agent 后端包与清单，核对包体字节数、SHA-256 和 6 种语言的键集合。运行时镜像与 manifest 必须同步，更新上游时保留 Codex 上下文和 AGY 兼容补丁。

### 关键故障如何定位

1. 如果旧会话只有模型名且点不开，先看该会话是否休眠，再查目标会话的 `capabilities.models`。AGY 可能先回放历史选项，随后仅在 `models.currentModelId` 提供新的当前值。恢复时只允许本次响应确认的模型覆盖新值。两份 vendor 清单的补丁名为 `pocket-agy-model`。
2. 单聊或蜂群切换失败时核对两次应答。第一个 `model` 操作要返回 `switched`。第二次 `capabilities` 的当前值要匹配所选 ID。收到 `refused` 或第一步 RPC 失败时提示切换失败，已经接受但读回值不符时提示未确认。不要把新对话默认设置当成现有会话切换成功的证据。
3. 未连到成员所在设备时不能转发给房主的同名会话。旧远端 Host 可能缺少这批接口，需单独核对远端版本。排查时不要保存密钥、授权链接、聊天正文或真实会话标识。
4. 若启动时发生停止和就绪竞态，同时检查 `DshProcess` 的进程代次及 `RuntimeController.onReady` 对活动进程、停止代次和重置状态的判断。避免在持有进程锁时回调控制器。

### 待实机确认

1. 在 Antigravity 原有会话与休眠会话各选一次模型，关闭后重开菜单核对实际模型。确认新对话默认值不变，切换失败时不显示虚假成功。
2. 蜂群中给两个同类 Agent 不同席位分配不同模型。核对单聊、房间和成员详情，检查跨设备、离线、生成中和锁屏恢复后的状态。用测试会话验证真实回复，避免在生产任务中改模型。
3. 在 320dp、深色和放大字体下打开模型列表。检查搜索、滚动、切后台和返回，确保按钮可点击且无白闪。
4. 按原引擎选择启动，验证标准 PRoot 和适用的 Direct、Root、安全模式。确认覆盖升级和连续停止再启动时旧进程不会报告新进程已就绪。
5. 用重复文本、长 ANSI 日志和多轮流式输出测试检索、引用、换行和滚动锚点。检查日志筛选时未命中的追加不会打断阅读。

## 下一位开发者的 Git 操作

从冻结检查点继续，避免从较旧的功能分支漏掉改动。以下命令只检查、拉取和检出，适用于只跟踪 `main` 的克隆。已有本机工作树时，先用 `git worktree list` 确认位置。`pocket-native-next` 保存最终代码，`pocket-handoff` 保存交接文档，`pocket-model-fix` 对应功能分支。

```bash
gh run view 50382041555 -R KouzakiUmi/dsh-pocket --json headSha,status,conclusion,jobs
git fetch origin refs/heads/checkpoint/native-c31ada8:refs/remotes/origin/checkpoint/native-c31ada8
git worktree add -b feature/native-followup ../pocket-native-followup origin/checkpoint/native-c31ada8
git -C ../pocket-native-followup diff --stat b733c12 HEAD
```

若验证失败，在新工作树修复并创建新检查点。若验证通过，核对任务的 headSha 为 `c31ada8` 对应的完整提交，确认交接分支与该检查点仅差本文件，再在 `ci/pocket-session-model` 工作树执行 `git merge --ff-only handoff/native-20261219`。先核对远端没有其他新提交，禁止强推。仅推送功能分支，不能推到 `main`。

送验前用新的 `checkpoint/...` 分支固定提交。CI 运行时在另一工作树继续，验证成功后只合入通过验证的提交。合并冲突若改变代码树，重新验证。回看旧实现可直接检出固定检查点，无需重置工作区或重写远端历史。

本轮交付到功能分支即暂停。若将来获准正式发布，需重新核对版本、根目录 `RELEASE_NOTES.md`、真实差异、升级说明和发行证书。禁止把临时签名 APK 当作升级包。
