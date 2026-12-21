# AGENTS.md

## 发布硬性规定

- 每次发布前必须更新根目录 `RELEASE_NOTES.md`，写明当前版本的新增、修复、破坏性变化和升级注意。
- 禁止发布空 release notes，或只保留通用环境信息、源码链接而没有实际变更说明。
- 提交前必须核对 release notes 与本次 diff、版本号和用户可见行为一致；不得把未完成事项写成已完成。
- CI 发布作业必须从 `RELEASE_NOTES.md` 读取说明，并在文件缺失或为空时失败。
- 如果发布后才发现 release notes 缺失，必须立即补写 `RELEASE_NOTES.md` 并同步更新对应 GitHub Release 正文。

## 开发分支

- `main` 是 Android 原生重构后的开发与发布主线。新增页面优先复用 `native/` 中的 Kotlin 组件和现有会话、审批及设置。
- Android 功能迁移后，所有入口直接使用原生实现。去掉为了兼容旧页面保留的开关和失败回退，原生加载失败时提供明确提示与重试。其他平台的独立实现和主聊天读取资格规则不受影响。
- `reference/flutter` 保留原架构，单独同步上游通用改动和兼容性修复，不发布。切换时的固定参考点为 `reference/flutter-2.2.1`。
- 多人协作使用独立 worktree，按文件分工。集成前核对真实接线、回归测试和发布说明，构建优先使用 GitHub Actions。

## 主聊天读取路径

- [本机引擎与合格转发连接](app/lib/state/connection_state.dart)声明 `supportsNativeSession`。普通连接、脚本客户端和 HTTP 回环默认不提供原生读取；测试保留实际主机身份与版本探测。
- [ChatController](app/lib/state/chat_state.dart) 选择唯一主订阅。`DSH_NATIVE_SESSION` 只提供默认值，正式构建默认关闭。「设置 → 诊断」的显式选择在下次完整启动后优先；远程读取有独立开关，默认关闭。仅限 Android 本机引擎、SSH 和有 DSH 的已配对电脑，须校验主机、转发地址与登录凭据。中继、子代理和仅有 Agent 的电脑不启用。原生只接管读取，发送、审批及宿主请求仍走 Dart。
- [自动检查](.github/workflows/pocket.yml) 共用 `session_tests` 双态清单。新增会话回归放入这份清单；当前真机验收见[同应用验收](docs/design/native-session-in-app.md)，历史发布状态见 [2.3.6 交接](docs/design/native-release-2.3.6-handoff.md)。

## 蜂群协作

- 拆单前参考[成员默认模型、适合工作与验收方式](docs/design/agent-routing.md)，以用户最新指示和当前主机配置为准。
