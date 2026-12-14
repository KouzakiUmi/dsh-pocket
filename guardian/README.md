# DSH Pocket 可选 Root 看护

默认 PRoot 模式不需要这个模块。启用 Root 直启时，由应用启动看护，看护进入独立挂载空间后降至应用 UID 再执行引擎。开机脚本只在主用户解锁后处理遗留标记、空鉴权锁和临时目录，不会自动启动引擎。

## 构建

需要 Python 3.9 或更新版本以及 Linux x86_64 或 Windows x86_64 的 Android NDK。使用 NDK 28.2.13676358，从仓库根目录运行以下命令。

```sh
python3 -I guardian/build.py --ndk "$ANDROID_NDK_ROOT" --output "$GUARDIAN_ZIP"
```

也可以设置 `ANDROID_NDK_HOME`，缺省输出为 `guardian/out/DSH-Pocket-Guardian-arm64-ksu.zip`。传入 `--check` 只编译并在内存中校验归档。构建脚本编译 ARM64 看护，将其 SHA-256 写入 ZIP 内的安装脚本，再检查压缩包及二进制摘要。源文件不包含预编译看护。

## 运行范围

- 只针对 Android 主用户的 `io.github.kouzakiumi.dsh_pocket`。KernelSU 模块 ID 为 `dsh-pocket-guardian`，固定程序和引擎锁在 `/data/adb/dsh-pocket/`。
- 仅接受核实过的 KernelSU UAPI 5–7，内核版本码至少 32680。看护会定期查询当前应用 UID 的授权、全局 SU 开关和安全模式。未验证 APatch 和其他 Root 框架。
- 受管命令的 cgroup 使用 `DSHPocketTool`，需要 cgroup v2 生命周期控制和 `/dev/memcg/apps` 内存控制。每个受管命令上限 4 GiB，四个槽合计 8 GiB。设备内存不足时建议保留 PRoot。
- 从 KernelSU 管理器安装构建出的模块，并单独为 DSH Pocket 授权。请在引擎停止时切换启动方式。模块卡片的「执行」可检查残留标记和空鉴权锁，已有内容的锁交给引擎处理。请不要手动删除 `engine.lock` 或鉴权文件。
- 同一次手机开机期间，重启引擎会保留 guest 的 `/tmp`。手机重启并首次解锁后，上一轮的临时文件会被回收。要保留的工程请放在 `/root/workspace`。
