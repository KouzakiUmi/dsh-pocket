# DSH Pocket 可选 Root 看护

默认 PRoot 模式不需要这个模块。启用 Root 直启时，由应用启动看护，看护进入独立挂载空间后降至应用 UID 再执行引擎。开机脚本只在主用户解锁后处理遗留标记和无写入者的空鉴权锁，不会自动启动引擎。

## 构建

需要 Python 3.9 或更新版本以及 Linux x86_64 或 Windows x86_64 的 Android NDK。使用 NDK 28.2.13676358，从仓库根目录运行以下命令。

```sh
python3 -I guardian/build.py --ndk "$ANDROID_NDK_ROOT" --output "$GUARDIAN_ZIP"
```

也可以设置 `ANDROID_NDK_HOME`，缺省输出为 `guardian/out/DSH-Pocket-Guardian-arm64-ksu.zip`。传入 `--check` 只编译并在内存中校验归档。构建脚本编译 ARM64 看护，将其 SHA-256 写入 ZIP 内的安装脚本，再检查压缩包及二进制摘要。源文件不包含预编译看护。

## 运行范围

- 只针对 Android 主用户的 `io.github.kouzakiumi.dsh_pocket`。KernelSU 模块 ID 为 `dsh-pocket-guardian`，固定程序和引擎锁在 `/data/adb/dsh-pocket/`。
- 仅接受核实过的 KernelSU UAPI 5–7，内核版本码至少 32680。看护会定期查询当前应用 UID 的授权、全局 SU 开关和安全模式。未验证 APatch 和其他 Root 框架。
- 引擎退出时清理当前会话进程组。对于已脱离进程组的进程，清理助手降权后还要核对应用 UID 和本次会话私有的 `/dev` 挂载。未能确认清理时保留会话标记。
- 从 KernelSU 管理器安装构建出的模块，并单独为 DSH Pocket 授权。请在引擎停止时切换启动方式。模块卡片的「执行」可检查残留标记和空鉴权锁，已有内容的锁交给引擎处理。请不要手动删除 `engine.lock` 或鉴权文件。

## 从旧版升级

release14 移除了后台 Bash 任务槽位和内存配额，也不再切换或清理 guest 的 `/tmp`。应用启动和浏览文件时也会沿用现有临时目录和链接。新安装的运行环境使用普通 `/tmp` 目录。临时文件可能积累，更新或重置运行环境时也可能丢失，请把要保留的文件放在 `/root/workspace`。Android 自身的进程和内存管理仍然有效。

更新应用不会替换已安装的看护。请先保存工作，停止引擎，从「设置 → 诊断 → 开发者选项」重新导出 ZIP，在 KernelSU 中安装并重启手机。安装脚本保留对旧版程序的摘要和权限检查，遇到无法确认的程序时中止更新。
