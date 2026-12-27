# 2.3.25 网页版启动核对

## 核对范围

基线取 `147aa2cb0` 的 `app/lib/ui/web`、`app/lib/ui/remote/remote_web` 和 `app/assets/web`。`afce41808` 已迁移主页与读者交接，`2d3d796e4` 已接入中继浏览器，`a89b4fe77` 的主线程修正仅在聊天阅读器和应用卡片。查过全分支实现、相关工作树及未合入的网页文件，保留现有原生入口。默认引擎和 2.3.25 都锁在 `0.3.0-rc.4`。原来的六份适配脚本和样式与 `147aa2cb0` 无差异。

| 对照项 | 原生接线 | 本地 main |
| --- | --- | --- |
| `mode_home`、`web_home`、`web_handle` | `NativeConversations → WebHomeRoute → WebHome`。切换时 `WebHomeTransfer` 先关闭原生主读取，网页上报须通过主机目录复核。主页按钮继续提供切回原生、设置、切换主机。 | 保留 `afce41808` |
| `local_web_screen`、`web_view_page` | `PluginWebFrame → PluginWebHost.prepareBrowser → open`。主页、会话、Cordis 和插件共用有认证的页面。 | `854c62b03 → 256319af6` |
| `dsh_web_launcher` 的 SSH 分支 | `RemoteHosts → ChatConnection → SshForward.webCookie`。在已登录的 SSH 转发上给浏览器领取对应地址的 Cookie。 | `9386901fa → c66cec83a` |
| `web_back`、`web_view_guard`、`web_navigation`、`remote_web_page` | `WebHomeBridge` 和 `RelayWebPage` 使用 Android 主线程。保留页面优先返回、目录验证、隔离、文件选择与中继无脚本约束。 | `f34e79f34 → d8757cd26` |

## 白屏证据

按 `runtime/locks/dsh-0.3.0-rc.4/package-lock.json` 的 URL 和 SHA-512 核对 `@deepseek-ai/dsh-web-frontend` 与 `@deepseek-ai/dsh-client-modules`。`dist/index.html` 引用 `assets/index-DhwETCdw.js`，文件 SHA-256 为 `fa5e7c3de1ce21db37cc95ab88214e12127ddd3f1a25dec898c1fa81a58df504`。源码映射中 `vendor/loader/lib/index.js` 在导入时直接构造 `new Function("ctx","expr", …)`。原生内容安全策略禁止字符串编译，入口在 `AppWebEntry` 创建启动画面前即会终止。配置路径中 `ClientEntries.create` 只向加载器传 `{name: id}`，`applyConfig` 独立同步主机处理后的配置。

`WebBootModule.kt` 按内置路径读取同一登录下的入口，只在哈希匹配且目标构造器唯一时延迟构造。六份引擎锁文件对应三份不同的入口。外部地址、带参数的地址和其他脚本没有签名预读资格。保持 CSP，普通同步配置照常使用。若第三方客户端另行请求直接动态执行 `!!js`，原生策略依然会拒绝。升级引擎时应重新核对锁文件、入口哈希、加载器行为与挂载节点。

官方前端在实例化 `AppWebEntry` 时同步把 `BootPage` 挂进 `#root`。首屏会检查挂载，在空白时复查一次。加载超时、渲染器退出或启动失败均可重试。缺少隔离配置或消息监听支持时提示更新 Android System WebView，不使用系统默认配置代替。

## 动态引导与附件

仅取 `dist/index.html` 能绘制 HARNESS，但缺少 `window.__ModuleLoader__`。真实的 `dsh-client-modules` 在 `webserver/index-inject` 阶段提供注册队列、预载批次、脚本 URL 和 `__DSH_BOOT__`，`dsh-host-webserver` 最后注入启动信号。完整验收须通过临时隔离的 `dsh web` 页面和实际本机登录流程。启动时由 `--patch` 插入仓库内 `runtime/bridge/dsh-go-bridge/lib/index.js`，以便同时检查匿名拒绝和签名守卫。测试使用独立空目录并关闭遥测，令牌不写入仓库。

`dsh-client-ui-conversation` 在附件选择后传入 Blob。`dsh-client-file-upload` 默认创建 Blob Worker，失败后直接报告错误。只有 `Uint8Array` 才走另外的 RPC。原生保留 `worker-src 'none'`，针对核过哈希的 0.3.0 入口预置官方 `__DSH_FILE_UPLOAD__.fetch`。只接受相同来源的 `POST /api/session/uploadFileBinary`，校验会话参数，拒绝重定向，并透传取消信号。该官方传输不回报 Worker 的逐块进度。

使用实际 0.3.0-rc.4 `dsh-client-file-upload/lib/client.js`、临时模拟的网络响应和禁止 Worker 的离线环境，复现原实现失败，并核对修复后的文件与图片回执、来源和路径、请求方法、取消信号及重定向限制。`WebHomePageTest` 增加在禁网 WebView 中执行同一传输脚本的用例。设备上还应检查选择文件和图片、取消、上传成功与失败。

## SSH 授权域

`dsh-host-authentication-token` 按请求的 Host 选择并验证 Cookie。原生 RPC 通过转发连接时保留远端端口，WebView 的浏览器请求和 WebSocket 使用本机转发端口。两种登录必须分别取得。附加模式仅重读原配置的令牌，托管模式用 `RESUME` 检查已有进程。核对连接、进程和端口后，才允许在转发端口登录。前后都要核对所有权，转发关闭时等正在进行的登录结束才释放端口。中继仍走 `dsh.web.open` 的一次性表单和 `dsh.web.close`，不引入本机 Cookie 或 JavaScript 入口。

## 验收路线

1. 进入本机已有会话，切换网页版，确认启动进度、原会话恢复、侧栏选择另一会话和逐层返回。切回原生后检查当前会话及草稿。冷启动、没有会话时和后台超过一分钟后各再打开一次。
2. 在独立会话入口打开网页、Cordis 或插件，确认同一页面能启动。失效登录、断网、错误脚本和缺少隔离能力时检查错误与重试按钮不被悬浮控件遮挡。
3. 以测试 SSH 主机分别检查附加和托管。两端端口应不同，网页能继续取得静态资源、WebSocket 和会话。退出重进应另领 Cookie。删除主机或更换进程时，旧网页登录响应不能生效。
4. 已配对且支持 `dsh.web.v1` 的中继只打开首页。确认进入、刷新、返回、重试和失效连接，不能重复提交授权表单。

本工作树已做 `git diff --check`、锁文件校验和入口脚本语法检查。在 Node 的受限上下文核实原构造器抛出 `EvalError`，修订后可创建入口函数，受限执行仍被拒绝，允许动态执行的隔离测试上下文中样例表达式返回预期值。没有在本工作树操作设备或运行 Gradle。

`WebHomeTest`、`WebHomePageTest`、`WebHomeTransferTest`、`RelayWebPageTest`、`SshForwardTest` 和 `SshLocalFixtureTest` 均由 `tooling/check_native_results.py` 现有清单覆盖。Android 离线回归用真 WebView 执行精简的入口脚本验证 CSP 和挂载判定，SSH 测试使用本地临时服务。完整应用、真实账户和设备操作须另行记录。手机只做轻量检查，重型验证交给 CI。这里未运行的回归待 CI 验证。
