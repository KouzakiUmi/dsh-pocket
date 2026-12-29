# DSH Pocket

[English](README.en.md)

DSH Pocket 是 KouzakiUmi 维护的独立 Android 项目，面向日常工作，使用 Core 0.4.0-rc.2 和 Node.js 26.15.0。项目源自对 DSH Go 2.1.0 及后续更新的非官方修改。Pocket 独立维护 Android 原生客户端，[本次内核适配](docs/design/dsh-040-rc2.md)在 DSH Go 的 RC1 运行时与协议变更基础上升级到 RC2。感谢原作者 ccch1mneyyy 和上游贡献者。构建、签名与更新渠道均由本仓库自行维护。

[下载最新版 APK](https://github.com/KouzakiUmi/dsh-pocket/releases/latest) · [查看源码](https://github.com/KouzakiUmi/dsh-pocket) · [第三方声明](THIRD_PARTY_NOTICES.md) · [AGPL-3.0](LICENSE)

## 开发主线

Android 开发入口位于 [app/android](app/android)，由 Kotlin 和 Compose 实现。[native/](native/) 提供主聊天、Agent、蜂巢、设置、远程连接及协议模块。应用 APK 直接打包 Android 服务和运行时，构建不依赖 Flutter SDK。桌面、iOS、OHOS 的共享 Dart 代码及历史协议回放另行验证。

2.3.24 的原生预览已撤回。[2.3.25](https://github.com/KouzakiUmi/dsh-pocket/releases/tag/v2.3.25%2B12270605) 是本次移植使用的 Flutter 参照。本版的改动与限制见[发布说明](RELEASE_NOTES.md)和[迁移核对记录](docs/design/android-flutter-parity.md)。从 2.3.x 升级时，请复制未发送的文字，等当前任务结束后用同签名的正式 APK 直接覆盖安装，保留原应用数据。CI 专用验证包使用单独的应用标识，不访问正式包的数据。

[原架构参考分支](https://github.com/KouzakiUmi/dsh-pocket/tree/reference/flutter) 仅保留作历史行为对照，不再同步上游变更。切换前的版本保留在 [2.2.1 固定基线](https://github.com/KouzakiUmi/dsh-pocket/tree/reference/flutter-2.2.1)。只有 `main` 发布正式更新。

## 使用与更新

Pocket 正式构建默认进入工作界面，聚焦主聊天、智能体、手机操控、模型与语音等生产力功能。酒馆、创意工坊、伙伴小屋、宠物和鲸屿娱乐已移除；蜂巢跨设备 Agent 与房间界面保留。已有数据目录与备份保留，但不再提供已移除功能的入口。

可在支持的主机上使用 Claude Code、Codex 和 ACP 后端，也可以通过 SSH 连接[独立 Agent Host](runtime/agent-host/README.md)。各后端分别管理安装、登录和计费，跨后端交接前请核对发出的上下文。默认 DSH 会话不要求安装外部后端。

子代理与智能体团队用于在同一台主机或已配对的多台设备上协作。请按成员设置权限；群内发送的文字与附件可能交给其他设备上的模型处理。跨设备功能要求对端支持新版 Agent Host。外部 Agent 的自定义渠道与 DSH 的 Unified Router 插件分开设置，不自动导入插件密钥。

在「管理 Agent」里选择 OpenCode 或 Qwen Code，点「在终端运行」后确认命令并按回车。安装完成后返回，应用会重新检测；也可点「重新检测」。点「登录」后，OpenCode 会在终端提供服务商选择。Qwen Code 按启动提示登录，已进入命令行对话时可输入 `/auth`。请勿把密钥发到聊天里。

本机登录可直接启动 Qwen Subscription 或 OpenCode 的终端流程。检测到支持的授权链接时，可打开或复制。新建模型渠道时可点「从 DSH 导入」，选择凭据标识、匹配服务地址、勾选 Agent 并确认。请核对目标域名。导入会创建副本，原凭据更改后需要重新配置。

Codex 可直接在「管理 Agent」中安装。Pocket 会先通过 npm 安装，再检测命令是否可用。若 npm 安装成功但检测失败，会显式补装对应平台的原生包并重新检测。在 Pocket 终端通过 `npm install -g @openai/codex` 安装或升级后，也可以点「重新检测」接入。确认卸载时会移除本机默认全局目录中的 Codex 程序，保留登录凭据、配置与会话。

应用包名为 `io.github.kouzakiumi.dsh_pocket`，与 DSH Go 分开安装，使用独立的数据目录。请保留原应用和数据，直到确认迁移完成。

普通模式首次创建 web 配置时，离线安装 Unified Router、Subusage 和 Prompt ZH。升级 APK 后，下次正常启动本机引擎会离线更新仍为原装的内置插件组，保留设置和启用状态。移除、手动升级或修改过文件的插件组不会被自动覆盖。安全模式不安装或更新插件。

如果在本机通过插件管理器安装过其他插件，配置可能已由 pnpm 管理。请打开「插件 → 已安装」查看单个插件详情。可核对为原装旧版时，会显示「更新至随包版本」。点「在终端运行」，核对后按回车，由 DSH 联网更新对应版本并同步锁文件。成功后等任务结束再重启引擎。

默认使用 PRoot。Android 10 及以上可以在引擎停止时选择 tawcroot，Root 模式和安全模式均不使用它。内置 Git、GitHub CLI、C/C++、Python 和 Node.js。

使用 KernelSU 时，可在「设置 → 诊断 → 开发者选项」导出 Root 看护模块。首次安装时先保持 Root 启动开关关闭，使用 KernelSU 安装导出的 ZIP，重启手机并给 DSH Pocket 授权后再开启。导出操作仅保存 ZIP。

正式版从本仓库读取最新 Release，按版本、构建号、文件大小、SHA-256 和 Android 签名检查更新。进入安装前请保存工作。覆盖安装会关闭当前应用。

## 用同一个账号连接 Git 和 gh

在「设置 → GitHub · 本机 Git 和 gh」完成设备授权。本机工具使用 DSH Pocket 自己的 GitHub OAuth 应用。普通引擎启动后，终端和本机智能体可以直接使用 `gh`，以及 `github.com`、`gist.github.com` 的 HTTPS Git 操作。绑定期间，Pocket 账号优先于终端保存的 GitHub.com 登录。用 `gh auth status -h github.com` 查看当前账号。在应用内切换、退出或重新检测账号，后续命令会使用最新授权。无需在终端再次登录。SSH、提交作者信息和其他主机保持原配置。

授权范围为 `repo`、`read:org` 和 `workflow`。本机任务将有权读写你能访问的私有仓库和工作流，只在信任这些任务时绑定。应用通过 Android 安全存储保存授权，按调用提供给工具，不把令牌写入 rootfs 的 Git 或 gh 配置。显式设置的 `GH_TOKEN`、`GITHUB_TOKEN` 优先。自定义的 gh 程序和已有的系统 Git 配置会保留，可能需要自行接入。

在同一入口退出后，后续调用将无法从应用取得该授权。已启动的进程不受影响。终端原来保存的账号没有被删除，解绑后可能重新生效。恢复模式不提供此授权。若需要撤销已签发的授权，请在 GitHub 的 [OAuth 应用设置](https://github.com/settings/applications) 中操作。

## 从源码构建

在 Linux x86_64 环境准备 JDK 17、Python 3.11 或更高版本、Node.js 和 npm、curl、Android SDK 36、Build Tools 36.0.0 与 NDK 28.2.13676358。设置 `ANDROID_HOME` 并接受 Android SDK 许可。使用下列命令构建。

```bash
python3 -I tooling/test_pocket_release.py
python3 -I tooling/test_pocket_github_cli.py
bash tooling/build-pocket.sh
```

脚本读取 [首包版本和摘要](tooling/pocket-bootstrap.json)，从本仓库下载基准 APK，或读取环境变量 `POCKET_BOOTSTRAP_APK` 指向的同一文件。校验整包后复用 r26 的 Ubuntu、Node.js 和四个 arm64 原生库。构建机需安装 npm 和 xz。脚本按 [Core 锁文件](runtime/locks/dsh-0.4.0-rc.2/package-lock.json) 安装依赖，应用 Android 补丁，从当前源码重建桥接组件和 r31 引擎层，并用 `tooling/check_runtime_bundle.py` 校验两层运行时和四个库。

本地构建默认使用[插件基线锁](tooling/pocket-plugins/package-lock.json)。CI 每次构建都从 npm 官方注册表查询三个插件的 `latest`，只选择比基线更新且符合随包 DSH 和 Node.js 要求的稳定版本。预发布、弃用或不兼容版本回退到兼容基线；来源、摘要、依赖范围或许可异常时中止。CI 在构建摘要列出选用版本，将本次精确锁保存为 `plugin-lock-<run_id>`，不回写分支。要在本地采用相同的上游解析流程，把 `POCKET_PLUGIN_SNAPSHOT` 指向一个尚不存在的输出目录。

产物为 `app/build/app/outputs/apk/arm64/release/app-arm64-release.apk`。本地默认使用一次性签名，仅供测试。要在自己的构建之间覆盖升级，请在仓库外妥善保存自己的密钥和 Android `key.properties`，将 `DSH_ROOT_KEY_PROPERTIES` 指向该配置的绝对路径。自签版和发布版的签名不同，无法互相覆盖。

## 发布

[Android 工作流](.github/workflows/pocket.yml) 的手动运行只生成测试包。首次发布由维护者上传经过验证的基准 APK，锁定其 tag 和 SHA-256。后续推送到本仓库的 `main` 会分开执行构建、签名、发布三个作业。仅签名步骤读取 Actions Secrets 中的 `POCKET_SIGNING_KEY`（Base64 编码的 PKCS12，别名 `pocket`）和 `POCKET_SIGNING_PASSWORD`（库和密钥的共同密码）。签名私钥不进入源码或构建作业。

正式 tag 格式为 `v版本号+构建号`。每次 Release 只附一个签名 APK，文件名为 `dsh-pocket-<版本号>-arm64.apk`。发布步骤核实该提交仍是 main 最新提交，并在上传后比对 GitHub 返回的摘要。
