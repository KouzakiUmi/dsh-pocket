# 账号头像、插件图标和常用入口审计

以 Flutter `147aa2cb0` 的 `app/lib` 为参照。按入口记录这次原生改动与仍需核验的体验。合入和设备验证记录见[主清单](agent-and-settings-ux.md)。

| 旧版入口 | 原生入口与处理 | 待核验 |
| --- | --- | --- |
| `ui/account/account_widgets.dart`、`state/account_api.dart` | `AccountSettingsLogic.kt` 保留资料中的 avatarUrl。账号详情与 `SettingsHome.kt` 本机已登录入口显示圆头像。头像不可用时优先昵称首字，缺昵称沿用人形图标。 | 真实账号切换、过期、离线、重新登录及远程主机隔离 |
| `ui/plugins/plugin_widgets.dart`、安装列表、详情及配置 | `PluginSettings.kt` 接入清单元数据，经 `PluginAvatar` 识别原生声明图标、内联图片和 HTTPS 图片，缺失则用主题身份色与首字。 | 长标题、深色和切角主题、插件清单详情各入口 |
| `ui/plugins/market_tab.dart` | `MarketCatalog.kt` 按实际市场索引地址解析相对图片地址，`PluginMarket.kt` 和 `MarketDetails.kt` 渲染图标。 | 镜像及线上图标可用性 |
| `ui/session/conversation_panes.dart` | `ConversationPluginsLogic.kt`、`ConversationPluginsPane.kt` 和 `PluginHostTiles.kt` 传递原生面板、网页、来源及标签页图标。面板声明优先，缺省时读取插件图标。能力目录、设置插槽和独立表单均接入。 | 真实 Web 插槽与原生插件同时声明同一入口时的显示与跳转 |
| `plugins/native/native_icons.dart`、`ui/theme/app_icons.dart`、`ui/theme/dsh_glyphs.dart` | 复用 `hostUiIcon` 的 43 个名字和 `PluginImages.kt` 的像素检查。插件清单另补 118 个映射。原生模块清单 `PluginInventory.kt` 优先取模块图片，再取包图片。 | 权限、信任图标不开放给声明的名称。其他消息、会话菜单动作图标未逐个做视觉对照 |
| `ui/plugins/native/composer_strip.dart`、`composer_capsules.dart` | `ea0248e1bd` 让 `ConversationExtensions.Strip` 从固定拼图改为实时字形、动作字形、插件字形、包图片、首字逐级选择。输入框动作和工具也能识别插件声明的名字。 | 状态更新只接收已知字形。换登录或会话时按当前扩展实例重建订阅，需再用真实插件验证实时变化 |

## 图标格式与身份边界

- **SVG**。抽查本地上游 `deepseek-harness` 的 `5badb15009`，`packages/experimental` 下的 `agent-team-profile`、`auto-review`、`inspector-profile`、`inspector`、`voice-input-bundle` 均声明 `./icon.svg`。`apps/web/tests/plugin-manager.e2e.ts` 第 504 行起用浏览器解码 SVG 数据地址。这证明 Web 端有此能力。Flutter 的 `packages/dsh_client/lib/src/plugins_api.dart` 可读 SVG 字段，但 `ui/plugins/plugin_widgets.dart` 的 `PluginAvatar._bytes` 只解码 PNG、JPEG、WebP，源码明确将 SVG 归入首字占位。原生也未接入 SVG 解码器。上述包仅用作格式样本，未逐包安装。
- **资源名**。原生插件协议中的 `copy`、`workflow` 等由受限字形表解析。包路径、Android 资源名、任意十六进制字形和插件发来的动态图片地址均不当作可加载的本地资源。市场索引相对路径按实际索引地址解析，安装清单依赖宿主给出可显示的图片数据。
- **登录与网络**。Flutter 的插件和账号组件用了 `NetworkImage`，未显式传入引擎凭据。原生 `IdentityAvatar.kt` 使用无 Cookie、无引擎和平台密钥的独立连接，要求公共 HTTPS 默认端口并禁止重定向。需要登录头、跳转、私网、非默认端口的图片可能回退。未发现 Flutter 头像组件承诺支持上述所有来源。账号图片仅保留在对应登录界面内，插件公开图片按来源和目标尺寸共用最多 3 MiB 的内存缓存，未缓存失败结果。
- **解码限制**。插件内联图标解码后上限 32 KiB，网络响应上限 512 KiB。校验实际位图格式、单边不超过 4096 像素、总计不超过 400 万像素，再按显示尺寸采样。超过限制的资源会显示本地占位。

## 从用户入口检查

| 入口 | 发现与修正 | 仍需注意 |
| --- | --- | --- |
| Agent 首页与历史 | 对照 `ui/remote/agents_page.dart` 和 `ui/chat/agent/agent_history_sheet.dart`。`5f3ffaee84` 把大块平铺分成会话、可用、未安装，待处理会话和异常探测保持可见。历史按目录筛选，长列表支持搜索。`a6f63a6cf0` 将不支持历史与暂时失败分开，前者不显示无效的重试。 | 操作仍需当前目录和页面有效。重复或空 ID 不能安全恢复，历史页要求重新读取。安装、隐藏与后端管理另见[设置审计](agent-credentials-and-inventory-audit.md)。 |
| 抽屉与登录 | 对照 `ui/shell/drawer/agent_session_list.dart`。旧抽屉把需要处理的会话也显示为运行中。现在与首页和历史共用重名编号，保留原始会话标识，当前会话区分等审批、等回答，其他会话沿用宿主的通用等待信号。 | `ui/chat/agent_chat_screen.dart` 中 `loginInSession` 是会话内登录能力。初次从外部选择进入时仍核实同一登录的明确选择。抽屉保留会话内缓存，未新增跨登录的历史落盘。 |
| 设置首页与账号 | 对照 `ui/account/account_page.dart` 和 `account_widgets.dart`。原生本机账号从资料中恢复头像、昵称和已脱敏联系方式。账号页保留登录重开、取消、余额、用量、充值和退出入口。`0fcf03e834` 将头像对齐 32 dp 槽。 | 远程入口显示主机。Flutter 的 API Key 行直接进入密钥操作，原生 `account-providers` 转到提供方页面。需要真实账号验证登录与充值返回、资料过期下的变化。 |
| 设置「能力」和插件详情 | 原先回滚到能力分组或从子页返回会重读目录，内容变矮导致列表回弹。`1bb2c0a1d3` 仅复用同一登录、主机、语言、Web 对象、页面和修订的成功快照，打开表单仍重新读取。`b0703dd80b` 在同一连接更换授权或凭据时撤销旧目录、旧页与 Web 包装，刷新只保留上次测得的高度。`6991f492a4` 将插件和模块逐行按需加载，修复只读页重复标题。 | 返回时保留原列表位置。若新授权实际减少了可见入口，列表最终高度仍按新内容调整。 |
| 会话详情与主题 | 对照 `ui/session/session_detail_page.dart`、`workspace_files.dart` 和 `ui/files/workspace_browser.dart`。`334582b982` 的嵌入文件页只用外层返回键，保留目录导航、搜索和更多操作，独立入口仍有标题栏。聊天和 Agent 详情使用同套标签。`0fcf03e834`、`ffbe0497c8` 补齐设置搜索、插件提示、子标签、聊天搜索、历史错误和欢迎页细节的主题形状。 | 还需实机对照长文件名、超大字体、深色与切角主题。不能据此宣称所有页面都已完成视觉对照。 |

## 回归范围

自动化接入 `.github/workflows/pocket.yml` 现有单测和 Android 用例。账号与图标见 `AccountSettingsLogicTest`、`AccountSettingsTest`、`ConversationPluginsLogicTest`、`ConversationPluginsTest`、`PluginSettingsLogicTest`、`PluginExtensionsTest`。目录与滚动见 `PluginSettingsTest` 和 `ChatConnectionTest`。Agent 见 `AgentListPageTest`、`AgentControllerTest`、`AgentInitialSessionTest`、`ChatHomeShellModelTest`、`ChatHomeShellTest`。嵌入文件与返回见 `WorkspaceBrowserTest`、`NativeChatDeviceTest`。

图片与账号测试使用本地样本和模拟接口，未验证真实线上镜像、授权图片、登录头像或 SVG 渲染。新增用例的实际运行状态以主清单对应批次为准。手机只做轻量检查，重型验证交给 CI。
