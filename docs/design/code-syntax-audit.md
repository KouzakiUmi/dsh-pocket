# 代码着色核对

## 旧版与原生入口

- Flutter `147aa2cb0` 的 `app/lib/ui/theme/highlight_theme.dart` 定义 Mist 和六种可覆盖语法色，`app/lib/themes/theme_pack.dart` 随内置主题包提供浅色、深色两套覆盖。`app/lib/ui/chat/render/code_block.dart` 注册 re_highlight 语言并处理分块和流式刷新。检查该版本及全分支相关符号后，未发现独立于主题包的代码配色预设选择器。
- 已核对 `git log --all` 和主线祖先关系。`09345b92ca` 的 Kotlin 着色器、`80205e6f74` 的工具结果接线、`4c6c99a562` 的主题工作室均在本地主线。保留原有入口，使用 Kotlin 词法规则补充缺失语法。
- 主题工作室的调色板可分别设置关键字、字符串、数字、注释、函数名和类型。五套内置主题包通过 `DshThemeStyle.build` 投影到 `style.syntax`。默认色样曾借用主题色、成功色等，类型色还会显示代码正文色。现在编辑器和渲染器共享 `MistSyntaxPalette`，自定义值仍优先。

## 失色原因与处理范围

- 原分块仅按行数判断，少于 200 行也可能超过 20,000 字符，导致整块跳过着色。现在分块同时考虑字符数，单行独自超限时仅该行按纯文本显示。保留原文和换行，不截断复制内容。
- 未闭合围栏成长时保持已着色前缀，250 毫秒内新增尾部暂用纯文本，同一截止时间复用一个刷新任务。首帧延迟超过截止时间也会刷新，围栏闭合立即着色。
- YAML、INI/TOML、XML/HTML、CSS、Dockerfile、PowerShell、C#、Lua 和 Swift 补上基础规则。文件读写工具按路径推断，识别不到时沿用语言提示。已验证的差异内容仍用差异视图。未知语言、任意命令文本保持原样。
- Kotlin 规则是有限的词法扫描，尚未覆盖 Flutter 所有语言及嵌套语法。跨硬分块边界的超长注释、字符串仍可能局部失色。

## 验证

`tooling/check_native_results.py` 已列出 `ChatMarkdownHighlightTest` 和 `ChatTimelineModelTest`。新增用例覆盖五套预设两种亮度的六种色值、脚本与配置文件、超长单行相邻内容、密集多行、流式复用和工具读写预览。手机只做轻量检查，重型验证交给 CI。
