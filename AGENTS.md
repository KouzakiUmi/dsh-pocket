# AGENTS.md

## 发布硬性规定

- 每次发布前必须更新根目录 `RELEASE_NOTES.md`，写明当前版本的新增、修复、破坏性变化和升级注意。
- 禁止发布空 release notes，或只保留通用环境信息、源码链接而没有实际变更说明。
- 提交前必须核对 release notes 与本次 diff、版本号和用户可见行为一致；不得把未完成事项写成已完成。
- CI 发布作业必须从 `RELEASE_NOTES.md` 读取说明，并在文件缺失或为空时失败。
- 如果发布后才发现 release notes 缺失，必须立即补写 `RELEASE_NOTES.md` 并同步更新对应 GitHub Release 正文。
