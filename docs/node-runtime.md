# Pocket 的 Node 运行时与 Bun AOT 兼容性

**排期（2026-12-21）**　优先迁移 Android 前端。保留现有 Node、glibc、启动方式和设备策略。待前端迁移完成后，再面向现代 ARM64 手机评估持续运行期间的 CPU、内存与耗电。候选方向包括减少 PRoot 路径开销、调整原生内存分配器、优化 V8 回收策略及 ARM64 构建。Bionic 和 16 KB 页兼容性需连同全部原生扩展评估。上述选项均未启用，未更改最低 Android 版本。

2026-12-21，基线 `a568cfd9`（2.3.11）。**保留 Android 主引擎的 Node 26。独立 Agent Host 可以继续试验 AOT，但暂不随包分发。** 当前 DSH 的启动过程依赖 Node 内部模块加载器。实测 Bun 能生成可执行文件，运行到 Web 宿主初始化就失败。

## 保留 Node 后的运行期优化空间

本机安装的 Ubuntu 24.04.5 ARM64 版本中，`/opt/node/bin/node` 的 ELF 解释器是 `/lib/ld-linux-aarch64.so.1`。运行时动态链接 **glibc 2.39**，Node 报告的构建环境 glibc 为 2.28。**libuv 1.52.1** 编入 Node，`node_shared_libuv=false`。单独更新系统的 `libuv.so` 不会改变这个二进制。主程序直接引用 glibc 的 `malloc`、`calloc`、`realloc` 和 `free`。

以下是架构判断，尚无整机性能收益结论。建议保留现有应用协议、运行时选择和恢复路径。

| 层次 | 已有机制与取舍 |
| --- | --- |
| 原生内存 | 如果长期运行中 JS 堆已回落而 RSS 持续偏高，可以考虑给引擎进程单独限制 glibc 的分配区数量（`MALLOC_ARENA_MAX`）。这可能缓解多线程堆碎片，也可能增加锁竞争。它不限制 V8 的 JS 堆和所有原生映射。更换为 jemalloc 或 mimalloc 涉及打包、原生扩展与子进程隔离。[Direct 启动](../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/DirectLaunch.kt#L300)会清理 `LD_PRELOAD`，应保留这条保护。 |
| Android 执行环境 | [DshProcess](../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/DshProcess.kt#L102) 支持 PRoot、tawcroot、Direct 和个人 Root 的 direct-chroot。文件密集型工作会持续经过路径处理。若常用环境回退到 PRoot，优先处理回退原因。tawcroot 使用 seccomp 和 SIGSYS，Direct 有自己的路径和模块规则，均须保留原有挂载、权限和兼容约束。纯 JS 运算受此层影响较小。 |
| V8 执行与 GC | 当前 ARM64 Node 26.15.0 使用 V8 14.6，默认开启 Sparkplug、Maglev 和 TurboFan。[设备策略](../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/performance/PerformanceRules.kt#L93) 已将老生代上限限制在 512 到 2048 MiB。短命对象多时，年轻代容量影响回收频率、停顿和内存占用。老生代上限无法约束进程 RSS。没有依据全局提高上限或关闭 JIT。 |
| libuv | 现有策略把线程池上限设为普通模式 4、轻量模式 2。增加线程只可能缓解部分文件、DNS、压缩等后台任务的排队，无法并行执行主线程 JavaScript。 |
| Node 二进制 | 延续官方兼容版本是维护成本最低的路线。自建 ARM64 Node 可考虑基于实际负载的编译器 PGO 和链接期优化，收益限于受影响的本机代码。需要维护 Node 安全更新、V8 内部符号、原生扩展和可复现构建，当前不建议另建发行分支。 |

### 区分引擎成本和上层工作量

以下是协作审查中发现的上层行为，仅作后续定位参考。未修改这些路径，也未量化它们对整机性能的影响。

- 持续推送时，[AgentHub](../runtime/agent-host/lib/agents/hub.js#L1936)逐批复制费用快照并序列化状态做比较。[WebSocket 连接](../runtime/agent-host/lib/agents/routes.js#L107)与[观察者队列](../runtime/agent-host/lib/agents/watch.js#L32)会分别序列化同一批消息。若将来共享序列化结果，需要保留消息顺序、不可变快照和 UTF-8 字节上限，并同步核对应用内的桥接副本。
- [用量计时器](../app/lib/usage/usage_stats.dart#L218)在启用统计的构建中可能每分钟唤醒后因停用收集或缺少客户端而直接返回。[Pocket 正式打包](../tooling/build-pocket.sh#L52)设置了 `DSH_ROOT_RELEASE=true`，[统计开关](../app/lib/usage/usage_net.dart#L44)已排除此路径。
- [侧栏打开请求](../runtime/bridge/dsh-go-bridge/lib/client.js#L293)在页面清理后仍可能继续每 200 毫秒重试，直到成功或超时。它有明确期限。连接保活和终端空闲回收另有生命周期约束，不能一并停用。

## Bun 1.5 的兼容边界

使用 Android 上的 Ubuntu 24.04.5 ARM64 用户空间、Node 26.15.0、已安装的 DSH 0.3.0-rc.4，以及 npm 的 [Bun 1.5.0 Linux ARM64](https://registry.npmjs.org/@oven/bun-linux-aarch64/1.5.0)（按 npm 元数据校验完整性）。`bun build --help` 将 `--aot` 标为实验性机器码编译。下表中 AOT 均使用 `bun build --compile --aot`。每个 Web 对照使用独立临时 HOME，无个人配置或模型请求。

| 检查 | 结果 |
| --- | --- |
| Node 执行已安装的 DSH CLI | `--version` 和 `web --help` 均退出 0。带 Pocket 的 `--import=/opt/dsh-go/local-web.mjs` 也能打印 Web 帮助 |
| Bun 直接执行同一入口 | 版本号正确。`web --help` 退出 1，`node-addon-require-builtin` 报 `required V8 current-context symbols were not found`。增加本地预加载后仍失败 |
| DSH CLI 编译为 AOT | 构建通过，产物 82,759,344 字节，版本号正确。`web --help` 退出 1，无法加载 `node-addon-require-builtin-linux-arm64-gnu`。分别加入 `--aot-allow-code-from-disk` 和 `--compile-in-place` 仍失败 |
| 导入仓库的 [Direct 模块](../runtime/direct/modules.mjs#L5) | Node 成功，Bun 报 `node:module` 未导出 `registerHooks`，与 [Bun 兼容性说明](https://bun.com/docs/runtime/nodejs-compat)一致 |
| [独立 Agent Host](../runtime/agent-host/bin/dsh-go-agents.js) 编译为 AOT | 产物 84,201,136 字节，`--version` 返回 0.1.0。临时目录启动 `serve`，回环 HTTP 鉴权和 SIGTERM 退出通过。直接传入 Node 的 `-e` 参数被拒绝 |

普通 `--compile` 和 `--compile --bytecode --format=esm` 也试过。两个入口在读取 `/$bunfs/package.json` 时均失败。上表的机器码编译通过了这一步。

## 替换前必须解决的依赖

1. **插件加载。** [锁文件](../runtime/locks/dsh-0.3.0-rc.4/package-lock.json#L10008)固定了 `node-addon-require-builtin`。已安装的 `@deepseek-ai/dsh-app-boot/lib/index.js` 中，`internalModules()` 通过该扩展取得 Node 内部的 ESM 和 CommonJS 加载器。允许从磁盘读取插件也无法提供这些 V8 接口。需要上游提供可移植的解析实现，并复测插件安装、热重载、隔离和故障恢复。
2. **Android 启动与升级。** [Pocket 构建](../tooling/build-pocket.sh#L20)使用 [r26 引导包](../runtime/build-root-from-r20.py#L326)，检查 Node 版本与路径。[DirectLaunch](../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/DirectLaunch.kt#L321)通过 glibc 加载器运行 Node 并预加载模块。新入口需要保留模块边界、DNS、进程归属和清理机制，验证 Direct、PRoot 和 tawcroot 下的安装、重启与回退。还需逐个验证 PTY、图像和语音原生扩展。
3. **子进程。** [MCP](../runtime/agent-host/lib/agents/peer-server.js#L43)、[npm 和 pnpm](../runtime/agent-host/lib/agents/package-install.js#L16)及[服务管理](../runtime/agent-host/lib/service/run.mjs#L22)使用 `process.execPath` 执行脚本或表达式。试验独立宿主时应把脚本解释器与宿主可执行文件分开，明确分发脚本资源。验证安装、登录、MCP、重启和卸载后，再衡量是否值得增加第二套运行时。
