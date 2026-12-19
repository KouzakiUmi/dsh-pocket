# DSH Pocket 2.3.6 · 原生会话契约与主聊天接线（默认关闭）+ Pi/ACP 修复

## 新增

- 原生会话 sync 契约（S1b）：原生跟随把已校验的持久事件按原始线格式无损转交 Dart（seq/time/type/data），按会话缓冲事件并有 2048 条 / 4MiB 上限，溢出、序号缺口或游标超前时转全量基线重同步；快照重建记录并清除过期 activeAttempt；草稿尾部由原生行投影原子返回，分清历史裁窗、草稿缺行与字段截断。sync 调用在传输队列一次取值，经终身/代次/订阅/注册双层门控，结果恰回一次（attach/detach/引擎销毁三路径统一回错）。
- 原生会话错误处理（S1c）：握手遇非 401/403 的 4xx（如 400/404）停止重连并报 REFUSED，不再无限重试；stopped 携带远端错误码（如 session/not-found）；follow 支持 quiet 静默订阅（可关 assistantStream）；帧/路径白名单只放行 $events、session/follow、cancel、api/remote.mux、api/session/page，其余拒绝。终态拒绝时有序 flush cancel 帧后再关闭连接。
- 主聊天原生接线（S2）：ChatController 以源令牌互斥切换 Dart watch 与原生适配器，原生输出与 Dart watch 同事件契约（持久事件转交 Dart 复用现有处理），界面行改为 Dart 持久行 + 原生草稿尾部拼接；资格仅本机引擎（HostKind.local + DshHttpCarrier + 非子代理 + 非静默）；stopped/auth/草稿不完整可回退 Dart，单有效读源、不双发送/双审批，重建不重复 open。
- 以上原生路径均由编译期开关 `DSH_NATIVE_SESSION` 控制，**默认关闭**：正式聊天、发送、审批、模型面板与蜂群行为不变，主会话仍由 Dart 订阅。待隔离真机验收（S3，22 项清单）通过后逐步启用；本版本不改变正式包默认行为。

## 修复与优化

- 修复 Pi 经 UI 安装完成后仍报「Could not start pi: executable not found (command: pi)」：direct 运行时把 `direct/bin` 从子进程 PATH 过滤，pi-acp 内部 spawn `pi` 时找不到只装在 `direct/bin` 的 pi（引擎本身探测得到 Pi）。现按绝对路径向 pi-acp 传 `PI_ACP_PI_COMMAND`（chroot 下做 rootfs→guest 路径映射，尊重用户显式覆盖），已有安装无需重装。
- 修复 ACP 代理（如 OpenCode）bash 执行中收到新指令会中断/卡住：`Peers.halt()` 要求丢弃后续队列却错用 user cancel（保留 ACP 队列），改为 interrupt cancel，使 halt 后排队的指令不再执行；真实 ACP 后端处理 session/cancel 正常，问题在 wrapper。
- 修复蜂群/智能体团队消息回流：成员先回复「收到」后再发完成报告时，因原询问已结束而被拒收、退化为不唤醒的通知，导致发起方收不到完成回报；现允许原接收方对已结束的询问继续发送后续报告并按回复唤醒发起方（普通通知仍不唤醒）。并修复返回的成员会话丢失房间资格的问题。

## 破坏性变化与升级注意

- 无已知数据格式破坏性变化，无需迁移会话记录。支持 Android arm64，覆盖安装前请保存当前工作。
- 远端宿主无需配套更新；本版本不改变客户端与宿主之间的协议。
- Pi、ACP 与蜂群消息修复随本包内置运行时更新，覆盖安装并重启引擎后生效。