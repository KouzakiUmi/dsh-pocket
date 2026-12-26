# Android SSH 主机

原生壳通过 `SshSettings` 打开已保存主机和编辑器。页面在主线程调用 `onConnected`。返回 `true` 后，壳持有这次登录的 `SshForward`，监听 `lost`，切换主机时先停止该登录的读写，再调用 `close()`。测试连接或壳拒收时由页面关闭。壳用 `http://127.0.0.1:<localPort>/` 拨号，传入完整 Cookie 和 `127.0.0.1:<remotePort>` 的 Host 头。未配置工作目录时，`workingDirectory` 为 null，创建会话时省略目录字段。

## 兼容边界

- 对照 `13f1f9e0` 的 Dart 主机管理和引导逻辑。独立 Android 壳无法直接运行 dartssh2 和 Riverpod。复用现有原生 `FlutterSharedPrefsStore` 的 `remote_ssh_hosts`、`FlutterSecureSecretStore` 的 `remote.ssh.<id>.*`、六语 ARB 及 DSH 登录处理。保留密码、私钥、私钥口令和只连接令牌的原键名。编辑时留空沿用同一地址和账号的凭据，变更地址或账号需要重新输入。
- 首次连接必须核对 OpenSSH SHA256 指纹。已知指纹变化直接拒绝，重新信任需要单独确认重置。只连接模式只打开到指定远端回环端口的 SSH 通道，不申请命令执行。
- 托管模式复用 `~/.dsh-app-remote` 的进程记录、启动命令和 DSH 启动信息。按原有客户端互通要求，远端 DSH 的启动 URL 仍在该主机私有的 `web.log`，新建目录权限 0700，启动文件权限 0600。手机端不输出服务日志或登录凭据。支持 `dsh web`、带参数的 `dsh --profile name web` 和 dsh 可执行文件路径。任意 shell 片段和重写监听地址、端口的参数会被拒绝。使用自定义包装命令的主机可改为只连接。
- 沿用 `dc8547f2`、`463a57aa`、`3a86db21` 的连接身份约束。只有首次 DSH 登录成功后才交给壳。短时断线期间保留原监听端口，仅对相同指纹、端口和启动令牌恢复转发。进程更换、凭据修改、删除或重置指纹会让旧登录失效。断线恢复不会重发登录、重新启动进程或重放业务请求。

## 依赖及验证

[维护版 JSch 2.28.10](https://github.com/mwiede/jsch/releases/tag/jsch-2.28.10) 的 [Maven POM](https://repo.maven.apache.org/maven2/com/github/mwiede/jsch/2.28.10/jsch-2.28.10.pom) 无传递依赖。JSch、JZlib 的修订版 BSD 许可及 jBCrypt 的 ISC 许可随模块保存在 [assets/licenses/jsch](src/main/assets/licenses/jsch/)。复用生产依赖 `org.bouncycastle:bcprov-jdk15to18:1.81`，许可见[仓库第三方声明](../../THIRD_PARTY_NOTICES.md)。不更换 Android 全局加密提供方，不加载 jdk18on。测试专用的 [Apache MINA SSHD 2.21.0](https://mina.apache.org/sshd-project/downloads.html) 使用 Apache 2.0 许可。

手机只做轻量检查，重型验证交给 CI。核心协议的 `SshForwardedLoginTest` 检查转发登录与代理，`SshBookTest`、`ManagedDshTest`、`SshForwardTest` 分别检查兼容数据、启动和重连。JVM 的 `SshLocalFixtureTest` 只使用本机临时端口和临时密钥，限制服务端仅转发到夹具内的 DSH HTTP 端口。设备端 `SshSettingsTest` 检查掩码、编辑操作、信任确认、壳接管和 Android 库加载。编译、设备执行、Windows Git Bash 互通、生产包与真机覆盖安装均待 CI 或经授权的真机验证。
