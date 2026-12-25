# app

DSH Go 的 Flutter 应用：共享 Dart 界面与 Riverpod 状态（`lib/`），以及 Android（`android/` Kotlin）、iOS（`ios/` Swift/WidgetKit）、HarmonyOS（`ohos/` ArkTS）三端原生宿主。

- 全局架构与按功能找文件矩阵：[docs/architecture.md](../docs/architecture.md)
- 构建、验证与贡献契约：[README.md](../README.md)、[CONTRIBUTING.md](../CONTRIBUTING.md)
- iOS / HarmonyOS 工程说明：[ios/README.md](ios/README.md)、[ohos/README.md](ohos/README.md)

## 常用检查

优先复用已有用例，验证操作结果。相同入口、条件和预期只测一次，不重复验证模拟对象自身的行为。不同平台、权限边界和并发失败需要分别判断。

能复现测试自身的问题，且另有证据确认功能正常时，优先修正或合并误报用例；确需临时降为告警时，只处理该用例，注明证据和恢复条件，不忽略整组失败。

以下命令仅用于开发机或 CI，手机宿主不运行重型检查：

```sh
(cd app && flutter pub get && flutter analyze && flutter test)
python3 app/tool/l10n_merge.py --check
python3 app/tool/guide_sync.py --check
```
