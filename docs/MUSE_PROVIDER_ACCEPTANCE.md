# MUSE·PRISM 五大音乐源验收报告

> 阶段二产出（2026-12-30）。方法：debug 构建内的「音乐源验收面板」（ADR-029）对每个 Provider 逐项调用公开接口，记录 PASS / FAIL / UNSUPPORTED 与耗时；辅以桌面 Node 直连验证与模拟器 UI 操作。
> 环境：模拟器 `emulator-5554`（Android 14 x86_64，debug 包），网络为本机出口。**模拟器 DNS 无法解析 `qzone.fcg-bin.dissinfo.qq.com`**，QQ 歌单旧 CGI 在此环境不可达（桌面直连同一接口正常），相关结论已标注。

## 1. 结论摘要

| 平台 | Provider id | 来源 | 搜索 | 详情 | 专辑/歌手 | 歌单 | 推荐 | 收藏 | 播放资源 | 歌词 | 登录 | 可用性结论 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 网易云音乐 | `netease` | Rhine 市场 v2.1.9 | ✓ | ✓ | ✓ | ✓ | ✓ 7 分区 | 需登录 | ✓ 匿名可播 | ✓ 33 行 | 扫码 / 手机号 | **完全可用**（匿名即可播） |
| QQ 音乐 | `qq` | Rhine 市场 v2.1.0 | ✓ | ✓ | ✓ | ✓* | ✓ 7 分区 | 需登录 | **需登录** | ✓ 115 行 | 手机 QQ / 微信扫码 | **可用，播放需登录** |
| QQ 音乐（内置） | `qqmusic` | MUSE v1.1.0 | ✓ | ✓ | ✓ | ✓* | ✓ 4 分区 | 需登录 | **需登录** | ✓ 121 行 | QQ 扫码 | 可用；`likeSong` 不支持 |
| 酷狗音乐 | `kugou` | MUSE v1.1.0 | ✓ | ✓ | ✓ | ✓ | ✓ 4 分区 | 需登录 | **需登录** | ✓ 121 行 | 酷狗扫码 | **可用，播放需登录** |
| 哔哩哔哩音乐 | `bilibili` | Rhine 市场 v1.9.1 | ✓ | ✓ | 歌手 ✓ / 专辑 — | — | ✓ 4 分区 | 需登录 | ✓ 匿名可播（本地代理） | ✓ 0 行（B 站视频无 LRC） | B 站 App 扫码 | **可用（视频音源）** |
| 波点音乐 | `bodian` | Rhine 市场 v0.1.8 | ✓ | ✓ | ✓ | ✓ | ✓ 5 分区 | 需登录 | **需登录 / 会员** | ✓ 115 行 | 扫码 | 可用，播放受限 |
| 塞壬唱片 | `msr` | MUSE v1.0.0 | ✓ | ✓ | ✓ | —（无歌单概念） | ✓ 2 分区 | — | ✓ WAV 无损 | —（无歌词） | 无需登录 | **完全可用**（无需登录） |

\* QQ 歌单：桌面 Node 直连 `songListDetail` 对同一 `disstid` 返回 200 + 完整曲目；模拟器因 DNS 无法解析旧 CGI 域名而失败。**真机国内网络预期正常**，阶段四真机验收时复核。

## 2. 逐项明细（模拟器实测，2026-12-30 10:07 / 10:14 两轮）

### 2.1 网易云音乐 `netease`（PASS 19 / FAIL 1）
- 搜索歌曲 743ms 5 首 · 专辑 364ms · 歌手 314ms · 歌单 366ms
- 歌曲详情 / 专辑详情+曲目 / 歌手详情+歌曲+专辑 / 歌单详情+曲目 全部 PASS
- 推荐 7 个分区，分页 279ms
- ✗ 收藏列表：`AuthExpired: 请登录网易云` ——**未登录，预期**
- ✓ 取消收藏 `likeSong(false)`：匿名返回 ok（上游对匿名静默）
- ✓ 播放资源：匿名拿到 `m802.music.126.net` 的 URL，**可直接播放**
- ✓ 歌词 33 行 · 登录方式：扫码 / 手机号

### 2.2 QQ 音乐 `qq`（Rhine，PASS 15 / FAIL 5）
- 搜索 / 详情 / 专辑 / 歌手 全 PASS
- ✗ 歌单详情 / 曲目：`QQ 音乐返回 500` ——模拟器 DNS 问题，见 §1 脚注
- ✓ 推荐 7 分区
- ✗ 收藏 / 收藏操作：401 未登录 ——预期
- ✗ 播放资源：`QQ 当前未登录，请用 QQ 或微信扫码登录后重试` ——**QQ 音乐匿名不能播**
- ✓ 歌词 115 行 · 登录方式：手机 QQ 扫码 / 微信扫码

### 2.3 QQ 音乐 `qqmusic`（MUSE 内置，PASS 15 / FAIL 4 / UNSUPPORTED 1）
- 与 `qq` 基本一致；`likeSong` 明确 UNSUPPORTED（插件未实现）
- 播放资源：`AuthExpired: 这首歌需要登录 QQ 音乐后播放` ——同样需登录
- 登录方式：QQ 扫码（无微信）

### 2.4 酷狗音乐 `kugou`（PASS 17 / FAIL 2 / UNSUPPORTED 1）
- 搜索 / 详情 / 专辑 / 歌手 / **歌单全部 PASS**（歌单「周杰伦必听热歌」读取成功）
- ✓ 推荐 4 分区，分页 328ms 8 条
- ✗ 收藏列表：需登录 ——预期 · — `likeSong` UNSUPPORTED
- ✗ 播放资源：需登录 ——**酷狗匿名不能播**
- ✓ 歌词 121 行 · 登录方式：酷狗扫码

### 2.5 哔哩哔哩音乐 `bilibili`（PASS 14 / FAIL 1 / UNSUPPORTED 1）
- 搜索歌曲 ✓ 5 首（视频标题，如「【4K Hi-Res】周杰伦无损音质动态歌词合集」）
- 搜索专辑 / 歌单：0 条（B 站无此概念，返回空而非报错）
- 歌手（UP 主）详情 ✓ · 歌手视频 ✓（耗时抖动大：3.2s / 11s）
- — 歌手专辑：UNSUPPORTED（本轮修复了错误分类，见 §4）
- ✓ 推荐 4 分区 · 分页 ✓
- ✓ 收藏列表：匿名返回 0 首（不报错）
- ✗ 收藏操作：`请先扫码登录 B 站后再收藏` ——预期
- ✓ 播放资源：通过本地代理 `http://127.0.0.1:xxxxx/stream/...` 拿到 URL，**匿名可播**
- ✓ 歌词：0 行（B 站视频无 LRC，3.7s 是在等接口超时） · 登录方式：B 站 App 扫码

### 2.6 波点音乐 `bodian`（PASS 18 / FAIL 2）
- 搜索 / 详情 / 专辑 / 歌手 / 歌单 全 PASS
- ✓ 推荐 5 分区
- ✗ 收藏操作：需登录 ——预期
- ✗ 播放资源：`这首歌需要登录或开通会员，可改用试听` ——**波点匿名不能播完整版，可试听**
- ✓ 歌词 115 行 · 登录方式：扫码

### 2.7 塞壬唱片 `msr`（PASS 8 / FAIL 0 / UNSUPPORTED 1）
- 模拟器上搜「周杰伦」0 条——**预期**（只有明日方舟 / 少女前线 OST）
- 桌面 Node 验证「December」：搜索 2 条 · 歌词 · WAV 无损播放 URL · 专辑 / 歌手 / 推荐全部通过
- 收藏 UNSUPPORTED（无需登录，公开资源） · 无歌词（接口无 timing）

## 3. 数据隔离

| 维度 | 隔离方式 | 验证 |
|---|---|---|
| 登录凭据 | `EncryptedCredentialStore` 按 `(providerId, field)` 存取；`NodeProviderManager` 注入 `CredentialSource(providerId, field)` | 日志可见每个请求带 `"credentials":{"<provider>_session":""}`，互不串 |
| 元数据缓存 | Room `MetadataEntities` 主键 `key = provider:kind:id`，索引 `providerId` | 结构性保证，无串键可能 |
| 歌词缓存 | `LyricsCacheEntity` 主键 `songKey`（含 provider 前缀） | 同上 |
| 收藏 / 歌单 | 全部为在线操作，App 不落本地「收藏表」；按 providerId 调各自接口 | 验收面板逐家调 `likedSongs`，各自返回各自的登录态 |
| 播放历史 | `play_history` 以 `songKey` 记录 | 含 provider 前缀 |

**已知风险**：`qq`（Rhine）与 `qqmusic`（MUSE）是两个 providerId，登录态 / 收藏 / 历史互不相通。ADR-028 已让安装同名插件时自动停用旧的，正常使用不会同时启用。

## 4. 本轮修复

| 问题 | 根因 | 修复 | 提交 |
|---|---|---|---|
| bilibili `artistAlbums` 报 `InvalidArgument` 而非 `Unsupported` | Rhine 插件用 HTTP 400 + `errorKey: '*.unsupported'` 表示「功能不存在」，兼容层 `toMuseError` 把所有 400 映射成 `INVALID_ARGUMENT` | `scripts/rhine-compat.src.cjs`：`errorKey` 匹配 `unsupported` 或 message 匹配「暂不支持的操作 / 不支持的操作 / 插件不支持」→ `UNSUPPORTED`；只认明确指「功能」的措辞，不误伤「这首歌不支持播放」 | 本提交 |

## 5. 尚存问题与建议

1. **QQ 音乐 / 酷狗 / 波点匿名不能播完整版**——这是上游版权策略，非 App 问题。README 应明确「QQ / 酷狗 / 波点需登录后播放；网易云 / B 站 / 塞壬匿名可播」。
2. **波点会员限制**：登录后仍可能遇到「需要会员」，插件已返回「可改用试听」提示，UI 层需确认 `isPreview` 能正确展示「试听」标签。
3. **bilibili 接口耗时抖动**（同一 op 3s↔11s）：阶段四稳定性测试压测，确认超时阈值（25s）足够。
4. **QQ 歌单在模拟器不可达**：真机验收时复核；若真机正常，不修。
5. **`qqmusic` vs `qq` 重复**：两者功能几乎一致，`qq` 多一个微信登录。建议真机验收后决定是否**下架内置 `qqmusic`**，统一用 Rhine `qq`——但这会让阶段三修的歌手页 op 对齐失效（Rhine `qq` 走兼容层，`artistSongs` 已验证 PASS，所以其实没影响）。

## 6. 验收工具

- `app/.../ui/plugins/ProviderAudit.kt`：12 项检查逻辑，只调 Provider 公开接口
- `ProviderAuditPanel.kt`：debug 构建在「我的 → 第三方平台插件」底部「03 音乐源验收」
- 结果同时写 logcat（tag `MUSE-AUDIT`）：`adb logcat -d | grep MUSE-AUDIT > audit.txt`
- release 构建 `BuildConfig.DEBUG = false`，面板不编译进 UI 树
