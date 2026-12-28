# 账号头像与插件图标对照

以 Flutter `147aa2cb0` 的 `app/lib` 为参照。下表按入口记录 F 批接线，合入主线与实机结果以迁移清单为准。

| 旧版入口 | 原生入口与处理 | 待核验 |
| --- | --- | --- |
| `ui/account/account_widgets.dart`、`state/account_api.dart` | `AccountSettingsLogic.kt` 保留资料中的 avatarUrl。账号详情与 `SettingsHome.kt` 本机已登录入口显示圆头像。头像不可用时优先昵称首字，缺昵称沿用人形图标。 | 真实账号切换、过期、离线、重新登录及远程主机隔离 |
| `ui/plugins/plugin_widgets.dart`、安装列表、详情及配置 | `PluginSettings.kt` 接入清单元数据，经 `PluginAvatar` 识别原生声明图标、内联图片和 HTTPS 图片，缺失则用主题身份色与首字。 | 长标题、深色和切角主题、插件清单详情各入口 |
| `ui/plugins/market_tab.dart` | `MarketCatalog.kt` 按实际市场索引地址解析相对图片地址，`PluginMarket.kt` 和 `MarketDetails.kt` 渲染图标。 | 镜像及线上图标可用性 |
| `ui/session/conversation_panes.dart` | `ConversationPluginsLogic.kt` 和 `ConversationPluginsPane.kt` 传递原生面板、网页、来源及标签页图标。面板声明优先，缺省时读取插件图标。 | 主树宿主卡片与清单分工的接线及联合验证 |
| `plugins/native/native_icons.dart`、`ui/theme/app_icons.dart`、`ui/theme/dsh_glyphs.dart` | 沿用现有 `hostUiIcon` 及 `PluginImages.kt` 的声明式图片能力。插件图标名另补 118 个映射，权限标识保持独立。 | 其他聊天动作图标未逐个做视觉对照 |

账号图片只保留在对应登录的界面生命周期内。插件公开图片共用最多 3 MiB 的内存缓存。网络图片使用独立匿名连接，仅允许公共地址的 HTTPS 默认端口，禁用重定向，最多读取 512 KiB，校验编码、像素和尺寸后缩放。内联图标上限 32 KiB。SVG、非默认端口、需要凭据或重定向的图片使用本地占位。

回归加入 `AccountSettingsLogicTest`、`ConversationPluginsLogicTest`、`PluginSettingsLogicTest`、`AccountSettingsTest` 和 `ConversationPluginsTest`。测试图片及模拟账号只覆盖本地输入，待 CI 验证。
