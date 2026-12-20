# Pocket 正式版增量更新

Pocket 正式版仍以 GitHub 稳定 Release 为唯一的版本来源。稳定 Release 保留**一个**官方签名的 ARM64 APK，不混入清单或补丁；旧版客户端、首次安装和手动下载都继续走这条通道。不要把增量附件加到稳定 Release，否则现有正式版会因附件不止一个而拒绝该版本。

## 发布约定

1. CI 构建、签名并发布稳定 Release，校对完整 APK 的 SHA-256。
2. 用近期官方稳定版 APK 与同一份已签名目标生成 DSHDLT01 差分。只保留能逐字节还原、且小于目标 APK 60% 的包。
3. 单独在同仓库的预发布 `delta-<稳定版 tag>` 上传 `pocket-release.json`；有合适差分时同时上传 `pocket-delta.json` 和补丁。例如稳定版 `v2.1.2+12181200` 对应 `delta-v2.1.2+12181200`。预发布不替代稳定版的 latest。即使没有合适的差分或基准包校验未通过，只要 latest 与签名 APK 校验通过也会生成 `pocket-release.json`，稳定整包照常可用。
4. 新客户端先获取并验证稳定版信息，再查找同一版本的差分清单并绑定目标 APK 摘要。补丁文件名为 `dsh-pocket-from-<旧 APK SHA-256>-arm64.dshdelta`，补丁只用于指纹完全一致的已安装 APK；不按版本名猜基线，也不串联多个差分。清单和补丁只能从该版本的增量发布取得，不使用任意外部地址。

## API 限流与网络故障降级

- **触发条件**：仅公开正式通道（`publicRootUpdates && sources.githubApkOnly`）在 GitHub REST `releases/latest` 失败且出现 `rateLimited` 或 `network` 时触发（整体预算 8 秒）；不会用来替代畸形 API 响应或私有渠道。
- **canonical 302 探测**：请求 `https://github.com/KouzakiUmi/dsh-pocket/releases/latest`，要求 `302 Found` 且 `Location` 严格以 `https://github.com/KouzakiUmi/dsh-pocket/releases/tag/` 开头；将 `%2B` 还原为 `+` 后校验合法、非预发布且带正 build 号的 `v<version>`。
- **已装版本确认与边界**：302 目标等于当前已装版本时直接确认已是最新，但不授权下载；低于已装版本时按 `badResponse` 处理。
- **`pocket-release.json` 校验**：302 目标高于已装版本时，从同 tag 伴随预发布 `delta-<稳定版 tag>` 读取 `pocket-release.json`（上限 512 KiB，保留白名单字段 `draft/prerelease/tag_name/name/body/published_at` 及单 APK 的 `name/size/digest/browser_download_url`，生成时校验 URL 属于同 repo/tag 且允许 `+` 或 `%2B`）。客户端按 `parseGithubRelease(json, apkOnly: true)` 校验且要求 `release.tag == tag` 后才接受；快照缺失、非 200、超限、超时或 tag 不一致均不授权下载并按失败返回（此前已有 `rateLimited` 时汇总错误仍优先保留 `rateLimited`）。
- **当前发布状态**：现有已发布的 **2.3.7** 伴随预发布不包含 `pocket-release.json`；本降级路径当前仅在开发分支完成实现，尚未发布。

差分仍然要先还原出完整 APK，验证大小和 SHA-256，再走原有系统安装流程。不更换包名或签名，也不跳过 Android 安装确认。找不到基线、清单或差分不可用、下载或还原校验失败时使用整包。流量能减少，但手机仍需容纳完整 APK 与安装临时空间。

## 首次迁移和验收

- 尚不识别增量通道的旧版，会整包升级到首个支持增量的版本；之后才会尝试差分。
- 检查新旧客户端都能识别仅含一个 APK 的稳定 Release；缺少增量预发布不影响更新。
- 用真实签名 APK 测量大小，并对照发布摘要校验还原结果。手机侧验收同一份 APK 的安装确认、更新后版本和数据保留；再测试无匹配基线及损坏补丁回退整包。
- 此仓库合并到 `main` 会触发 Android 发布流程。未获发布授权时，应停在 PR 或分支上的非发布构建；不要为验证增量而合并。
