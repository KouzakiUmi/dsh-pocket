# AGENTS.md

## 发布硬性规定

- 每次发布前必须更新根目录 `RELEASE_NOTES.md`，写明当前版本的新增、修复、破坏性变化和升级注意。
- 禁止发布空 release notes，或只保留通用环境信息、源码链接而没有实际变更说明。
- 提交前必须核对 release notes 与本次 diff、版本号和用户可见行为一致；不得把未完成事项写成已完成。
- CI 发布作业必须从 `RELEASE_NOTES.md` 读取说明，并在文件缺失或为空时失败。
- 如果发布后才发现 release notes 缺失，必须立即补写 `RELEASE_NOTES.md` 并同步更新对应 GitHub Release 正文。

## 参考分支

本分支保留 2.2.1 的 Flutter 架构，仅同步通用修复与适用的上游变动。不要在该分支签名、发布、推送更新或改变固定基线。正式开发和发布在 main 完成。首次同步对应 14ebc9f 的 Agent 登录与检测、会话和蜂群修复、Root 重试与 Flutter 绘制优化。独立原生模块、原生凭据导入和原生视图仅在主线维护。
