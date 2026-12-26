# Android 全面原生化 · Phase 0 集成记录

2026-12-26，房间 `ukffv`。本轮从 `c41218e7` 起步，已核对远端全部分支头。当时 `main`、`origin/main` 与远端标签 `v2.3.22+12260103` 指向同一提交。原方案中“待推送”的状态已过期。本轮没有推送、安装或发布，根目录发布说明仍对应 2.3.22。

> 本文保留底座集成当时的分支、入口和验收状态。Android 应用已在 `3c968588` 切到 Kotlin 主壳，当前入口和实测结果见[原生应用集成](android-native-handoff-2026-12-26.md#原生应用集成)。

## 范围与入口

- [独立 Android 工程](../../native/settings.gradle.kts) 和 [Pocket Android 工程](../../app/android/settings.gradle.kts) 共用三个核心库、`:feature-shell` 与同一份[版本目录](../../native/gradle/libs.versions.toml)。[独立冒烟应用](../../native/smoke/src/main/AndroidManifest.xml) 只属于前者，使用独立包名和数据目录，目标 SDK 为 28。Pocket 仅在调试变体注册非导出的 [NativeMainActivity](../../native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/NativeMainActivity.kt)。正式启动、分享、深链、聊天订阅及读写资格保持原样。
- [core-design](../../native/core-design) 集成 `ukffv/agy` 的 `335d9257`。内置主题包、颜色、字体与通用确认、长按确认、密钥、多行输入、底部弹层和设置列表可直接供 Compose 使用。Pocket 调试版复用宿主字体路径。测试壳读取内置主题和显式字体选择，支持跟随系统、浅色和深色预览。预览跨界面重建保留，退出后不改写偏好。导入主题目录和壁纸取色尚未接到壳上。
- [文案生成器](../../tooling/pocket-l10n) 集成 `ukffv/kiro` 的 `d2a42bb1`。六语种合并词库由原有 `app/tool/l10n_merge.py` 维护。Gradle 在编译前运行 Python 3，将 Kotlin 扩展属性、占位符函数和分片数据写入各自的构建目录。系统语言按顺序匹配，均不支持时显示英语，系统列表为空时沿用原应用的中文默认值。生成结果不提交。
- [core-protocol](../../native/core-protocol) 原包名保留。原 `native/src/{main,test}/kotlin/…/nativeclient` 迁至 `native/core-protocol/src/{main,test}/kotlin/…/nativeclient`，同步回放迁至 [protocol-replay](../../tooling/protocol-replay)。已对照历史 `15ca76c8` 的转发 Host 和 `0e0ef53e` 的取消语义，保留主线演进后的传输、订阅和回归。旧宿主插件继续调用 `SessionOwner`。旧只读传输绑定会话修复和重连，无法直接提供通用 RPC，因此 `ukffv/dsh` 的 `76c88a73` 增加了通用载体，与现有读取共用主机、转发及 Cookie 校验。当前覆盖 JSON RPC 与 WebSocket 链路。二进制响应和真实 Dart 隧道接入留给后续阶段，`LegacyDartCarrierBridge` 目前由测试网关验证。
- [core-platform](../../native/core-platform) 在 `7ebdf69a` 合入 `ukffv/devin` 的 `fa1d48e2`。原生壳用 `AppearancePrefs` 从 `FlutterSharedPreferences` 的 `flutter.*` 键读取语言、主题和字体。独立壳设备用例在启动前写入中文和浅色偏好，检查显示、预览、重建与偏好不变，仅操作冒烟应用的数据目录。
- `SecretStore` 的 Android 实现面向 `flutter_secure_storage` 11 的默认非生物识别格式。集成修正 `eb91d573` 保护进程内并发初始化，在已有密文而包装密钥或必要算法标记缺失时拒绝读写。隔离设备回归覆盖这些情况与按默认格式独立解密，旧列表样本和偏好监听另有回归。正式应用的凭据读写仍归现有宿主，真实升级兼容性待验。

## 验收状态

手机只做轻量检查，重型验证交给 CI。[Pocket 工作流](../../.github/workflows/pocket.yml) 的 `verify` 包括目录合并一致性、生成器、模块 JVM、Compose Robolectric、协议回放和旧跨端用例。Android 11 模拟器按 `legacy` 和 `compose` 分开运行，旧类名筛选器仅作用于原根项目。[结果检查](../../tooling/check_native_results.py) 分别核对独立工程根项目的 `NativeSessionPluginTest` 与 `:core-protocol` 的会话、鉴权、历史和通信测试。各模块的关键测试类须至少有一条成功记录。

- **待 CI 验证**。两个 Gradle 根的依赖解析、编译、打包、生成文案一致性、JVM、跨端回放和 Android 11 设备回归均未在本轮主线运行。
- **待真机验证**。独立壳冷启动、深浅色切换、系统语言和字体、旋转重建、返回行为及后续覆盖安装的数据兼容性。
- Phase 0 尚未通过退出验收。Phase 1A 才开始迁移写操作与宿主请求，须验证代次隔离、单读源和断线不重发。生产入口反转属于 Phase 1C，剥离 Flutter 运行时属于 Phase 5。
