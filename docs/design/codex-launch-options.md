# Codex 启动设置

在「Agent 设置」或已安装的「Codex」详情中打开「Codex 启动设置」。选择预设会填入数值，点「保存」后才提交。点「跟随 CLI」可单独取消该项覆盖。两个选项默认都跟随 CLI。旧宿主未提供此能力时不会显示入口。

| 选项 | Pocket 接受的范围 | 使用建议 |
| --- | --- | --- |
| 项目说明上限 `project_doc_max_bytes` | 1,024–1,048,576 字节 | 128 KiB 为 131,072 字节。可选 256 KiB 或直接输入字节数 |
| 单次工具输出上限 `tool_output_token_limit` | 512–65,536 tokens | 8,192 或 16,384 tokens。只在需要保留较长工具结果时调整 |

上述范围是 Pocket 的输入限制。两项占用的是同一个会话上下文。提高上限可能增加历史长度、输入开销及触发压缩的频率。从 2.3.49 起，Pocket 移除「扩展上下文」开关，忽略旧设置，不再传入 `model_context_window`。用量和容量按 Codex 报告的数值显示。调整这两个上限不会更改模型、权限或审批策略。

## 如何理解项目说明告警

[Codex 项目说明指南](https://developers.openai.com/codex/guides/agents-md/)说明，沿项目路径发现的 `AGENTS.md`、覆盖文件等共享字节预算，通常默认为 32 KiB。按实际编码后的字节数计算。若项目文件共 68,960 字节，64 KiB 只有 65,536 字节，仍差 3,424 字节，可以先选 128 KiB，然后在新进程里检查效果。

另有一种提示汇总全局、线程和项目说明的字节数。全局与线程说明会计入总量，只有项目文件受该上限限制。看到汇总提示不代表所有超出部分都被剪掉。具体逻辑见 Pocket 安装版本对应的 [Codex 0.179.0 文件读取](https://github.com/openai/codex/blob/rust-v0.179.0/codex-rs/core/src/agents_md.rs#L74-L125)和[汇总提示](https://github.com/openai/codex/blob/rust-v0.179.0/codex-rs/core/src/agents_md_manager.rs#L138-L153)。

工具输出设置影响写入历史的单次工具结果。部分模型会将 token 上限近似换算成字节。工具自身先行截断的内容无法由此恢复。可参见[官方配置参考](https://developers.openai.com/codex/config-reference/)与[模型截断策略](https://github.com/openai/codex/blob/rust-v0.179.0/codex-rs/models-manager/src/model_info.rs#L33-L44)。

## 生效时机与存储

- 设置保存在 Agent 宿主自身的 `session-settings.json`。同一宿主的后续 Codex 进程共享这些值。Pocket 不写入用户或项目的 `config.toml`。
- 已运行的会话继续使用创建进程时的设置。仅退出页面再进入可能重新连到现有进程。请在当前任务完成后新建会话，或结束旧进程后恢复。其他终端独立启动的 Codex 不受 Pocket 设置影响。
- 两端 Host 仅传递两项白名单内的正整数。界面一次提交一个字段，随后读取宿主设置确认结果。取消覆盖会删除该字段，下一次启动不会将其传给 CLI。如果 CLI 自己有自定义值，跟随 CLI 后采用其配置。
- [可重建补丁](../../runtime/lib/pocket-codex-launch.mjs)沿 [app-server](https://developers.openai.com/codex/app-server/) 的 `thread/start` 和 `thread/resume` 请求传入 `config`。[官方线程处理源码](https://github.com/openai/codex/blob/rust-v0.179.0/codex-rs/app-server/src/request_processors/thread_processor.rs)会合并这些覆盖值。进程内重连沿用该会话的原始设置。

## 验证范围

- `runtime/tests/agent-host-settings.test.mjs` 覆盖双端保存、并发部分更新、非法字段拒绝、重启和清除。`runtime/tests/pocket-codex-context.test.mjs` 读取两份实际工件、核对 manifest，并检查启动和恢复时保留推理强度与 MCP 配置。`runtime/tests/pocket-codex-fork.test.mjs` 检查新建、恢复和复制请求均不指定窗口，并核对用量通知中缺省和明确报告的容量。
- 在 Windows 的 Codex CLI 0.180.0-alpha.5.1 上，使用临时空用户目录、独立 `CODEX_HOME`、不含凭据的环境和 68,960 字节的测试 `AGENTS.md`，把实际内置工件构造的配置传给 app-server。四次临时 `thread/start` 均成功。跟随默认值和改用 64 KiB 时出现字节上限告警，改用 128 KiB 并设置 8,192 tokens 后该告警消失，恢复跟随 CLI 后重新出现 32 KiB 告警。临时目录未生成 `config.toml`。
- 本次没有发起模型回合或真实工具调用。该冒烟测试验证项目文件上限及配置传入，未验证付费账号、工具输出的实际截断长度或手机端 CLI。内置安装版本 0.179.0 的行为按上游源码核对。
