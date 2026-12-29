# DSH 运行时补丁

每个引擎包在所属目录中只有一个同名 `.diff`。顶层保存公共修补，`ohos/` 保存鸿蒙与 iOS 特化，`android/` 保存个人 Root 版专用补丁。`series` 每个文件一行，按顶层、`ohos/`、`android/` 排列。平台只应用公共前缀和各自的专用补丁。目录决定目标，`pins.json` 的 `targetSets` 是记录时生成的元数据。

`pins.json` 保留 `0.3.0-rc.1` 和 `0.3.0-rc.2` 各自的 before/after SHA256，另为 Android 保留 rc.3 的历史摘要并记录 `0.3.0-rc.4`。rc.3 的工作目录补丁保留上游作用域，浏览器补丁只替换独立片段以保留 `watchTimeout`、`holdTimeout` 和对应源映射。每个补丁头部用 `#` 说明功能、上游仍缺什么及对应测试。补丁器保留严格唯一上下文匹配和精确字节摘要，支持无末尾换行的标准 unified diff。已知链中间状态可以继续，完整状态可重复运行；Android 不接受带 OHOS 修改的输入，也不自动回退平台覆盖。JSONL 包的删除接缝与 `runtime/session-deletion/core.mjs` 一起安装，模块内容进入构建指纹。

当前补丁同时支持 `0.4.0-rc.1` 和 `0.4.0-rc.2`。两个平台先应用 95 个公共补丁，Android 再应用 5 个 Root 补丁，OHOS 再应用 32 个专用补丁。更早的 `0.3.0` 系列摘要用于追溯，重建时须使用当时提交的补丁和锁文件。

两个版本的聊天与输入框浏览器包共用相同的修改点。`dsh-client-ui-chat.diff` 与 `dsh-client-ui-conversation.diff` 中的压缩脚本使用无末尾换行的精确片段，每段必须只匹配一次，整个文件仍按版本校验修改前后的 SHA256。这样既保留移动端回车换行和空答复提示，也保留 rc.2 的会话分叉判断与标题栏布局。文件操作库与独立执行进程均沿用 rc.2 的 POSIX 新建文本权限规则，按 `0644` 和进程的 umask 决定最终权限。硬链接受限时，Pocket 的排他创建回退仍以 `0600` 新建文件。

在未打补丁的完整 npm 前缀上，用 `python3 -I runtime/lib/rtbuild.py patch-dsh --prefix <prefix> --dsh-version 0.4.0-rc.2 --target android --record` 记录 Android 链。用独立原始前缀和 `--target ohos` 记录完整平台链。正常应用省略 `--record`。两者都必须显式指定目标。`--out` 输出已应用名字，`--target-report` 输出选择结果和输入指纹。三线合并后需在完整应用顺序上重新记录，单片的原像摘要不能替代合并后的链。
