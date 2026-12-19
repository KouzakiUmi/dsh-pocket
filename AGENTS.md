# AGENTS.md

## 发布硬性规定

- 每次发布前必须更新根目录 `RELEASE_NOTES.md`，写明当前版本的新增、修复、破坏性变化和升级注意。
- 禁止发布空 release notes，或只保留通用环境信息、源码链接而没有实际变更说明。
- 提交前必须核对 release notes 与本次 diff、版本号和用户可见行为一致；不得把未完成事项写成已完成。
- CI 发布作业必须从 `RELEASE_NOTES.md` 读取说明，并在文件缺失或为空时失败。
- 如果发布后才发现 release notes 缺失，必须立即补写 `RELEASE_NOTES.md` 并同步更新对应 GitHub Release 正文。

## 开发分支

- `main` 是 Android 原生重构后的开发与发布主线。新增页面优先复用 `native/` 中的 Kotlin 组件和现有会话、审批及设置。
- `reference/flutter` 保留原架构，单独同步上游通用改动和兼容性修复，不发布。切换时的固定参考点为 `reference/flutter-2.2.1`。
- 多人协作使用独立 worktree，按文件分工。集成前核对真实接线、回归测试和发布说明，构建优先使用 GitHub Actions。

## 蜂群协作

- 拆单前参考[成员默认模型、适合工作与验收方式](docs/design/agent-routing.md)，以用户最新指示和当前主机配置为准。
