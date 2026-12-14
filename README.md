# DSH Pocket

[English](README.en.md)

DSH Pocket 是基于 [DSH Go 1.9.2](https://github.com/ccch1mneyyy/dsh-Go/tree/v1.9.2) 的非官方 Android arm64 修改版，由 KouzakiUmi 维护。2026-12-15 的版本使用 Core 0.3.0-rc.2 和 Node.js 26.15.0。改动包括独立的应用标识和图标、可选的 KernelSU 看护、会话恢复、Flutter 界面及更新通道。感谢原作者 [ccch1mneyyy](https://github.com/ccch1mneyyy) 和上游贡献者。上游官网为 [go.chimneys.ai](https://go.chimneys.ai)。

[下载最新版 APK](https://github.com/KouzakiUmi/dsh-pocket/releases/latest) · [查看源码](https://github.com/KouzakiUmi/dsh-pocket) · [第三方声明](THIRD_PARTY_NOTICES.md) · [AGPL-3.0](LICENSE)

## 使用与更新

应用包名为 `io.github.kouzakiumi.dsh_pocket`，与 DSH Go 分开安装，使用独立的数据目录。请保留原应用和数据，直到确认迁移完成。普通模式首次创建全新的 web 配置时，离线安装 Unified Router、Subusage 和 Prompt ZH。已有配置目录及安全模式跳过初始化。插件可在能力设置中停用或移除。

默认使用 PRoot。Android 10 及以上可以在引擎停止时选择 tawcroot，Root 模式和安全模式均不使用它。内置 Git、GitHub CLI、C/C++、Python 和 Node.js。设置页中的 GitHub 设备授权用于应用账号，不会把令牌交给终端。

使用 KernelSU 时，可在「设置 → 诊断 → 开发者选项」导出 Root 看护模块。首次安装时先保持 Root 启动开关关闭，使用 KernelSU 安装导出的 ZIP，重启手机并给 DSH Pocket 授权后再开启。导出操作仅保存 ZIP。

正式版从本仓库读取最新 Release，按版本、构建号、文件大小、SHA-256 和 Android 签名检查更新。进入安装前请保存工作。覆盖安装会关闭当前应用。

## 从源码构建

在 Linux x86_64 环境准备 Flutter 3.47.7、JDK 17、Python 3.11 或更高版本、Node.js 和 npm、curl、Android SDK 36、Build Tools 36.0.0 与 NDK 28.2.13676358。设置 `ANDROID_HOME` 并接受 Android SDK 许可。使用下列命令构建。

```bash
python3 -I tooling/test_pocket_release.py
bash tooling/build-pocket.sh
```

脚本读取 [首包版本和摘要](tooling/pocket-bootstrap.json)，从本仓库下载基准 APK，或读取环境变量 `POCKET_BOOTSTRAP_APK` 指向的同一文件。校验整包后仅提取 r26 的运行时资源和清单内的四个 arm64 原生库，随后用 `tooling/check_runtime_bundle.py` 校验两层运行时和四个库。该路线复用已构建的引擎，不会重新编译 Ubuntu、Node.js 或 PRoot。tawcroot、看护、插件包和 Flutter 宿主均从本次检出的源码或锁定依赖构建。

产物为 `app/build/app/outputs/flutter-apk/app-arm64-release.apk`。本地默认使用一次性签名，仅供测试。要在自己的构建之间覆盖升级，请在仓库外妥善保存自己的密钥和 Android `key.properties`，将 `DSH_ROOT_KEY_PROPERTIES` 指向该配置的绝对路径。自签版和发布版的签名不同，无法互相覆盖。

## 发布

[Android 工作流](.github/workflows/pocket.yml) 的手动运行只生成测试包。首次发布由维护者上传经过验证的基准 APK，锁定其 tag 和 SHA-256。后续推送到本仓库的 `main` 会分开执行构建、签名、发布三个作业。仅签名步骤读取 Actions Secrets 中的 `POCKET_SIGNING_KEY`（Base64 编码的 PKCS12，别名 `pocket`）和 `POCKET_SIGNING_PASSWORD`（库和密钥的共同密码）。签名私钥不进入源码或构建作业。

正式 tag 格式为 `v1.9.2+构建号`。每次 Release 只附一个签名 APK，文件名为 `dsh-pocket-1.9.2-arm64.apk`。发布步骤核实该提交仍是 main 最新提交，并在上传后比对 GitHub 返回的摘要。
