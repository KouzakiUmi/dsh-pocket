# Pocket Root r30 与 DSH 0.4.0-rc.1

## 来源与落点

2026-12-29 从 `9bf966287f` 的 r29 开始。已按分支、工作树、全历史中的构建入口、符号与测试查找实现。相对于共同基线 `9a2c6fe1f1`，上游 `upstream/feat/dsh-0.4.0-rc.1` 的 `ee031b352f`、`cf6b62f67c` 和 `4052c3ac0f` 都没有整笔等价提交。只移植本组负责的差异。其余界面和协议见[总验收清单](dsh-040-rc1.md)。

| 提交 | 适配范围 |
| --- | --- |
| `17191d2d93` | 复用 `ee031b352f` 的 Core 锁、公共补丁和端侧差异，保留本分支专用 Root 构建与历史 donor 校验，更新严格的版本、锁和包内容测试。 |
| `92476c4faa` | 技能 SDK 示例、槽位表及 `cf6b62f67c` 的插件模型菜单。按会话、包名、活动条目和子页归属过滤，保留 Pocket 已有插件设置页。 |
| `b947c1d110` | 旧配置、离线插件、媒体插件、手机技能与会话迁移回归。补回 Pocket 移除 Companion 后失效的技能草稿路径。 |
| `02dccaa3ab` | 适配 RC1 的服务测试，接入 Linux 真实 npm 输入及 Flutter 槽位和授权说明回归。 |

## 构建与完整性

`tooling/build-pocket.sh prepare` 调用 `tooling/pocket_release.py bootstrap` 校验并提取 r26，再用 `runtime/build-root-from-r20.py --r26` 构建，最后由 `tooling/check_runtime_bundle.py arm64` 检查。r26 仍要求 `0.3.0-rc.2`，旧 r20 的独立输入及散列保持原值。通用 `runtime/build-runtime.sh` 不负责 Pocket Root 的版本号。

`runtime/locks/dsh-0.4.0-rc.1` 源于上游。将 734 个镜像下载地址换回官方 npm 源，包版本与 integrity 保持相同。最终锁文件 SHA-256 为 `ceae59a4d08639b67b2513c52ac079a18b00880dda9236e9df853a1475ebdbe2`。发布校验拒绝 r29、旧 Core 和错误锁。

公共链有 95 个补丁。Android 合计 100 个，包含 Direct 路径、工具预算、遥测限制、安全 PTC 和官方 npm 源五个专用补丁。工作目录提交使用 RC1 提供的 host 与 move，保留切换主机时的会话工作目录。OHOS 共 127 个补丁。保留本分支禁用桌面 CUA 的处理，没有恢复 `1f28d9580a` 已移除的 Companion。旧版哈希仅供追溯，旧包重建要使用对应历史提交的完整补丁。详见[补丁目标](../../runtime/patches/TARGETS.md)。

## 升级、插件与手机技能

- 开始升级前建议备份会话、任务存储和个人配置。已有 JSONL 可继续打开。读取旧任务保留文件，首次由 RC1 编辑后，任务存储从 v2 写为 v3。旧 Core 会拒绝 v3。已有普通 v4 会话事件在回归场景可回读，无法据此保证整个配置可降级。
- 用户选择 SQLite 后，导入保留原始 JSONL。后续写入只在 SQLite 可见。备份需包含正在使用的 SQLite 数据，单独恢复旧 JSONL 不包含新增历史。本次没有强制切换存储后端。
- `RuntimeController` 在启动前调用 `ProfilePatchMigration`。它和 `runtime/boot/local-web.mjs` 都只从 `ptc-runtime` 清除 RC1 已移除的 `executionMode`、`scriptPersistence`、`replScoped`，保留其他配置。旧版其他已弃用键沿用既有规则。测试覆盖重复处理、同名非目标配置和其他用户设置。
- 离线基线为 `dsh-prompt-zh@1.3.14`、`dsh-subusage@1.1.16`、`dsh-unified-router@0.10.20` 及 `playwright-core@1.63.0`。设置 `POCKET_PLUGIN_SNAPSHOT` 后，构建脚本再由 `resolve_pocket_plugins.py` 核对宿主、Node 版本与候选包。后续发布可能选择更新的兼容版。安装端 `PocketPlugins` 仍只升级指纹匹配的未修改受管包，不覆盖用户改动、不降级。独立媒体插件额外允许精确的 RC1，未放宽到所有 0.4 版本。
- 手机技能脚本在 APK 的 `assets/phone/skills.mjs`。启用手机控制且不在安全模式时，`PhoneControl.kt` 调用 `PhoneGuest.writeFiles` 按内容更新 guest 脚本，并在配置中挂载 `dsh-app-phone-skills`。因此需要更新 APK，单独替换引擎层不会更新这段代码。
- 回归发现旧脚本调用已被 Pocket 移除的 `prepareCompanionAuxiliaryCall`，导致已授权的草稿请求落空。现在通过同一个适配器注册准备独立请求，保留原有授权票据、取消、模型切换检查及工具输出拒绝。请求不经过会话 `llm/stream` 监听器。这里依赖锁定 Core 的内部注册和模型控制解析方法，后续升级须重跑真实宿主测试。

## 验证记录

使用 Windows、Node 24.22.3、npm 11.19.1 和 Python 3.12.10，在独立目录执行。RC1 声明 Node 范围为 `^24.22.3 || >=26.13.1`，CI 的宿主测试选择前者，Root 使用 26.15.0。

1. 按 Linux arm64 glibc 锁安装 662 个包，禁用安装脚本。两平台的补丁均严格应用并重放成功。以真实 r26 目录重新组装得到 `r30-dsh0.4.0-rc.1-node26.15.0-ubuntu24.04.5-2b51a33245c7`，包校验通过。Windows 此次 `engine-arm64-v8a.tar.xz` 的 SHA-256 为 `a13821508e105122934fbcfbe50cf907c832aeb52c145f52e303219441a95bbf`，只标识这次产物。
2. `test_pocket_inputs.py` 5 项、`test_root_session_payload.py` 8 项、`test_pocket_release.py` 6 项、`test_pocket_plugins.py` 5 项、`test_patch_dsh.py` 39 项、`test_session_deletion_generator.py` 4 项、`test_android_recipe.py` 3 项全部通过。输入存储清单数量单项检查通过。插件重新解析得到相同的锁，离线 ZIP 内三个实际清单通过 RC1 自身的 `evaluatePluginCompatibility`，无需豁免。
3. `runtime-upgrade-sessions-schedule-live.mjs` 用 `9bf966287f` 当时补丁处理的 0.3.0-rc.4 和新 RC1，在临时存储中通过三项。分别覆盖会话与计划继续写入及回读边界、未压缩 JSONL 导入 SQLite、zstd JSONL 导入 SQLite。使用未打补丁的旧 npm 前缀再测也通过。授权问答使用合成任务，未读取或修改个人数据。
4. Node 的模式测试 10 项、媒体兼容性 5 项、预设委派 2 项、插件精确版本 1 项通过。直接运行插件岛模拟页面核对了菜单往返、禁用选择器、缺少隔离、非官方选择器及其他插件子页五个情形。更改的 40 个 JS 文件语法检查通过。
5. `phone-skills-host.test.mjs` 在 Windows 通过 37 项，余下 Direct 路径用例要求绝对 POSIX 路径。`test_runtime_layers.py` 通过 15 项，另 1 项受 Windows 符号链接权限限制。两项均已接入 Linux CI，不能当作 Windows 全绿。

`.github/workflows/pocket.yml` 的 verify 通过 `runtime/tests/pocket-host.sh` 准备新旧隔离前缀，检查真实补丁、手机技能、媒体、配置迁移和会话与计划。既有清单另运行 `pocket-dsh-mode.test.mjs`、`test_pocket_inputs.py` 和插件校验。Flutter 清单含槽位表、授权说明和两个插件岛测试。

交叉检查发现，原先只有部分 `ci/pocket-*` 分支的 android-tests 作业运行 `ProfilePatchMigrationTest`。现已在主线发布任务实际调用的 `tooling/build-pocket.sh test` 中补入完整类名，由 `:app:testArm64DebugUnitTest` 执行。测试使用 app 模块已有的 JUnit 4.13.2 与 org.json 20240303，文件场景使用临时目录。

已核对脚本语法与工作流 YAML。Linux CI、完整 APK 与实际设备升级仍以集成记录为准。未运行 OHOS 构建、媒体端到端生成或真实模型请求。手机只做轻量检查，重型验证交给 CI。
