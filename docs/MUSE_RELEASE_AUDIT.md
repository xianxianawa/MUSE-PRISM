# MUSE · PRISM 发布前完整审计

> 审计日期：2026-12-30
> 审计基线：`master` @ `0beef43`（29 个提交，565 个跟踪文件，无远程仓库）
> 方式：只读审计。三路并行（架构与 Provider / 第三方许可证 / 安全与隐私）+ 构建配置、Git 历史、数据层人工复核。**本次未修改任何业务代码。**
> 原则：只记录实际核实的内容；无法在代码或设备上确认的标「待确认」。

---

## 0. 一页结论

| 维度 | 结论 | 等级 |
|---|---|---|
| 架构 | 9 个 Gradle 模块，Hilt 多绑定，Provider/插件/Node 运行时分层清晰；**没有一个音源是 Kotlin 原生实现**，五个源全部是 JS 插件经内嵌 Node 18 运行 | ✅ 良好 |
| 构建 | debug / release 均可构建；`gradlew test` 全过；**release 用 debug 签名、未开混淆** | 🟡 发布前必改 |
| 五大音源 | 网易云最完整；QQ / 酷狗缺歌手页、收藏写入，且**歌曲详情 op 名错配**；**哔哩哔哩 / 波点在本仓库无源码**，是运行时从 Rhine 市场安装的第三方插件 | 🟡 功能缺口 |
| PRISM 播放 | Media3 音频焦点 / 通知 / 锁屏齐全；**无 `onPlayerError`，播放错误对 UI 不可见**；**音质档位硬编码 null**；Node 崩溃无自动恢复 | 🔴 体验缺陷 |
| 隐私安全 | 凭据 EncryptedSharedPreferences 加密、日志脱敏、权限克制；**但 QQ 音乐会话明文落盘**；**docs 文本与 ~25 张真机截图含真实账号昵称/UID/头像，已进入 Git 历史** | 🔴 发布阻断 |
| 许可证 | **仓库无 LICENSE**；`.museplugin` 包**未附带上游 MIT / LGPL 文本**；网易云插件静态链接 LGPL-3.0 代码；README「代码均为原创」失实 | 🔴 发布阻断 |
| 供应链 | bilibili / bodian 代码不在仓库，信任链仅靠市场 manifest 自洽 SHA-256；网易云 API 上游已归档 | 🟠 需文档化 |

**发布阻断项（必须在首次 push 前解决）**：B1 Git 历史含真实账号信息 · B2 添加 LICENSE + THIRD_PARTY_NOTICES + 插件包内附带许可证 · B3 作废并删除磁盘上的 `.test-credentials.json` · B4 QQ 音乐 session 改为加密落盘 · B5 release 正式签名 + 混淆。

---

## 1. 项目基本信息（实测）

| 项 | 值 | 来源 |
|---|---|---|
| applicationId / 版本 | `com.muse.android` · versionCode 1 · versionName 0.1.0 | `app/build.gradle.kts:17-20` |
| SDK | compileSdk 34 · minSdk 26 · targetSdk 34 | 同上 |
| ABI | `arm64-v8a`（`-Pmuse.emulator` 时加 x86_64） | `app/build.gradle.kts:25-28` |
| 工具链 | AGP 8.5.2 · Kotlin 2.0.21 · KSP 2.0.21-1.0.28 · Hilt 2.51.1 · Compose BOM 2024.09.00 · Media3 1.4.1 · Room 2.7.2 · Gradle 8.7 | `gradle/libs.versions.toml` |
| 代码规模 | Kotlin 主代码 87 文件 / 14,976 行（app 7,646 / design 2,512 / player 1,432 / provider 822 / plugin 665 / lyrics 697 / noderuntime 414 / database 469 / model 309）；单测 6 个文件 | `Get-ChildItem` 统计 |
| TODO / FIXME / NotImplementedError | **0** | grep |
| Git | 单分支 `master`，**无 remote**，无 stash，工作区干净 | `git branch -a` / `git remote -v` |
| 产物 | debug ≈ 76 MB（x86_64 含 libnode 65 MB）；release arm64 64.4 MB | `app/build/outputs/apk/` |

---

## 2. 架构与模块

```
app ───────────► core:design（BA 设计系统，Compose 组件）
  │             core:model（@Serializable 领域模型）
  │             core:database（Room：songs/albums/artists/playlists/lyrics_cache/play_history/liked_songs/play_queue/search_history）
  │             core:player（Media3 ExoPlayer + MediaSessionService，PRISM 内核）
  │             core:lyrics（LyricsRepository + LrcParser + LyricsRenderer）
  │             core:provider（MusicProvider 接口、ProviderRegistry、CredentialStore、NodeProvider）
  │             core:noderuntime（JNI → worker.cjs，JSON-line 协议，凭据注入与日志脱敏）
  │             core:plugin（manifest 解析、ZIP 校验原子安装、Rhine 市场索引 + 镜像回退）
  └─ JNI libnode.so（nodejs-mobile，Node 18，≈62 MB/ABI）
        └─ worker.cjs ─┬─ v1 插件（本仓库 plugins/：netease / qqmusic / kugou / msr / echo）
                        └─ v2 插件（Rhine 市场第三方：bilibili / bodian）经 rhine-compat.cjs 翻译
```

| 模块 | 职责 | 评价 |
|---|---|---|
| `:app` | UI、`PlatformSession` 平台切换、`OnlinePlaybackController`、JNI C++ 桥接 | ✅ 分层清晰；⚠️ 声明了 Retrofit/OkHttp 但 Kotlin 侧未见使用（待确认是否残留） |
| `:core:provider` | `ProviderRegistry` 并发初始化 / 40 s 超时 / 聚合搜索（Semaphore 4，12 s）/ 统一错误映射 | ✅ |
| `:core:noderuntime` | `NodeBridge` 注入 `CredentialStore` 凭据、回写 `cookieUpdates`；`NodeBridge.kt:76-81` 日志脱敏 | ✅ |
| `:core:plugin` | ZIP ≤200 条目 / ≤64 MB / 路径安全 / SHA-256 逐文件 / 原子替换 | ✅ |
| `plugins/` | 不是 Gradle 模块；esbuild 打包的 `.museplugin` 源码。**`plugins/kugou/upstream/` 内嵌上游 295 个文件**（MIT） | 🟡 见 §7 |

---

## 3. 五大音乐源接入状态

**共同事实**：五个源都通过 `NodeProvider`（`core/provider/.../node/NodeProvider.kt:42`）接入，`ProviderModule.kt:17-18` 只有 `@Multibinds` 声明，**没有任何 Kotlin 原生 Provider**。

### 3.1 能力矩阵（代码核实，非设备验证）

| 能力 | 网易云 (v1 自研) | QQ 音乐 (v1 自研) | 酷狗 (v1 自研) | 哔哩哔哩 (Rhine v2 第三方) | 波点 (Rhine v2 第三方) |
|---|---|---|---|---|---|
| 源码位置 | `plugins/netease/plugin.js` | `plugins/qqmusic/plugin.js` | `plugins/kugou/plugin.js` | **不在仓库**，市场安装 bilibili 1.9.1 | **不在仓库**，市场安装 bodian 0.1.8 |
| 上游 API 库 | `@neteasecloudmusicapienhanced/api` 4.41.1（MIT）+ UnblockNeteaseMusic（LGPL-3.0） | `@yakult-green-tea/qq-music-api` 3.4.0（MIT） | `MakcRe/KuGouMusicApi` 1.6.3（MIT，源码内嵌） | 待确认 | 待确认 |
| 搜索 | ✅ 歌曲/专辑/歌手/歌单 | ✅ | ✅ | ✅ | ✅ |
| 歌曲详情 | ✅ | 🔴 **op 名错配**：插件实现 `songDetail`（`plugin.js:600`），宿主调 `getSong`（`NodeProvider.kt:93`）→ UNSUPPORTED | 🔴 同左（`plugin.js:667`） | ✅ | ✅ |
| 专辑 | ✅ | ✅ | ✅ | ⚠️ 无专辑概念 | ⚠️ |
| 歌手 | ✅ | 🔴 无 `getArtist/artistSongs/artistAlbums` case（`plugin.js:685`） | 🔴 同左（shim 已 require 但未接线） | ⚠️ 仅 UP 主 | ⚠️ |
| 歌单 | ✅ | ✅ 含 `top:` 榜单伪歌单 | ✅ 含 `rank:` 伪歌单 | ✅ | ✅ |
| 推荐/发现 | ✅ 4 分区 + 5 分类 | ✅ 4 分区 + 动态分类 | ✅ 4 分区 + 56 榜 | ✅ | ✅ |
| 收藏列表 | ✅ | ✅（需登录） | ✅（需登录） | ✅ | ✅ |
| 收藏/取消收藏 | ✅ `likeSong` + `addToPlaylist` | ❌ 无 case，manifest `favoriteWrite:false` | ❌ 同左 | ✅（`mutate /like`） | ✅ |
| 播放 URL | ✅ 真实 CDN URL，6 档音质 | ✅ 匿名 128k / 登录态 4 档 | ✅ 真实 URL + fallbackUrls，4 档 | ✅ 经插件内 `127.0.0.1` 本地代理加 Referer/UA | ✅（文档记录） |
| 替代音源 | ✅ 唯一有（UnblockNeteaseMusic 回退 + `isAlternative` 标记） | ❌ | ❌ | ❌ | ❌ |
| 歌词 | ✅ yrc 逐字 + 翻译 | ✅ 含翻译 | ✅ 双步流程 | ✅ | ✅ |
| 登录方式 | QR ✅ UI；SMS / Cookie ✅ 协议层**无 UI 入口** | QR ✅ | QR ✅ | QR（兼容层） | QR（兼容层） |
| 登录态存储 | EncryptedSharedPreferences | ⚠️ token 加密，**session 本体明文** `state/auth-sessions.json` | 加密 + 设备指纹明文 `state/device.json` | 加密 | 加密 |

### 3.2 账号 / 收藏 / 歌单 / 历史的数据隔离

| 表 | 隔离键 | 跨平台 | 同平台换账号 |
|---|---|---|---|
| 凭据 `muse_credentials` | `providerId:field`，AES256-GCM + Keystore，排除备份 | ✅ 无覆盖风险 | 单槽位，重登即覆盖（设计如此） |
| `songs` / `albums` / `artists` / `playlists` / `lyrics_cache` | `provider:kind:id` | ✅ | 共享（合理） |
| `liked_songs` / `play_history` / `play_queue` | `songKey`（含 provider 前缀）**不含 userId** | ✅ | ⚠️ 不隔离；但 UI「我喜欢的音乐」读远端 `likedSongs()`，本地 `liked_songs` 表写入方未找到（待确认是否残留） |
| `search_history` | `query` 唯一，全局共享 | ❌ 不分平台 | ❌ |

**结论**：跨平台不会相互覆盖；同平台多账号数据会混合，但当前为单账号设计，可接受，需在 README「已知限制」写明。

---

## 4. PRISM 播放系统

| 检查项 | 状态 | 证据 |
|---|---|---|
| 播放/暂停/上一首/下一首/seek/循环/随机 | ✅ | `PlayerController.kt` / `QueueManager.kt` |
| 播放队列 | ✅ `setQueue` / `playNext` / `enqueue` / `remove`；快照 `persistSnapshot()` 每次切歌写入 | `QueueManager.kt:118-126` |
| 后台播放 / 通知栏 / 锁屏 | ✅ `MediaSessionService` + `DefaultMediaNotificationProvider`，`foregroundServiceType=mediaPlayback` | `PlaybackService.kt:28-48` |
| 音频焦点 / 中断 / 拔耳机 | ✅ `handleAudioFocus=true` + `setHandleAudioBecomingNoisy(true)` | `PlaybackService.kt` |
| 耳机/蓝牙控制 | ✅ Media3 MediaSession 默认处理 | — |
| 歌词同步 | ✅ Room 缓存 + 负缓存 + LRC 解析 + 手动校准 | `LyricsRepository.kt` |
| **播放错误恢复** | 🔴 **无 `onPlayerError`**：`controllerListener`（`PlayerController.kt:84-94`）和 `PlayerListener.kt` 都没监听，CDN 403 / 网络断 / 解码失败时 UI 只看到 `isPlaying=false` | 🔴 |
| **切平台释放旧会话** | 🟡 `PlatformSession.switchTo()` 停播 + 清队列 + generation 隔离 ✅；但旧 `NodeProvider` 仍驻留 `NodeProviderManager.registered`，内存缓存不释放；`ProviderRegistry.shutdown()` 无调用方 | `PlatformSession.kt:190-213` |
| **音质选择** | 🔴 `resolveItem()` 硬编码 `qualityId = null`（`OnlinePlaybackController.kt:144`），插件声明的 4–6 档音质与 `plugin.json` 形同虚设；无设置项 | 🔴 |
| **Node 进程崩溃** | 🟡 无自动重启（`NodeRuntimeHolder.kt:17` 注释明示），崩溃后全部在线源失效，只在插件页显示文案 | 🟡 |
| 在线 MediaItem 请求头 | 🟡 `Uri.parse(streamUrl)` 不带 Referer/UA/Cookie（`QueueManager.kt:81-86`），依赖各平台 CDN 不校验 | 🟡 |
| `playAll()` 并发解析 | 🟡 一首失败整组取消（`OnlinePlaybackController.kt:107` 自述），`playAllSkippingUnavailable` 已有但未收敛 | 🟡 |
| 队列重启恢复 | 🟡 `loadSnapshot()` 存在但无调用方 | `QueueManager.kt:126` |
| 播放历史记录 | 🟡 元数据无时长的歌曲永不记历史（`PlayHistoryRecorder.kt:23`） | 🟡 |

**不得虚报**：本审计未在任何设备上实测无损 / Hi-Res 实际码率；`plugin.json` 的 `tier: lossless/hires/master` 只是档位声明，且宿主当前永远不传档位（实际一律默认档：网易云 exhigh、QQ/酷狗 128k）。**没有「独占输出」能力**（未设 `AudioAttributes` 之外的任何独占标志）。

---

## 5. 构建与运行

| 项 | 结果 |
|---|---|
| `gradlew test` | ✅ 全过（6 个测试类：LrcParser / NodeProtocol / PluginMarket / PluginPackageInstaller / NodeProviderLogin / ProviderRegistry） |
| `assembleDebug` / `assembleRelease -Pmuse.arch=arm64` | ✅ 均成功（2026-12-30 当日多次构建） |
| 真机 vivo PD2339（Android 14） | ✅ release 安装、冷启动 ≈420 ms、首页/发现/搜索/来源/插件/播放/歌词均可用 |
| 模拟器 1080×2400 | ✅ debug（x86_64）冷启动 ≈4.2 s |
| release 签名 | 🔴 `signingConfig = signingConfigs.getByName("debug")`（`app/build.gradle.kts:50`），注释「发布前换正式签名」 |
| 混淆 / 资源收缩 | 🔴 `isMinifyEnabled = false`，`isShrinkResources` 未设；`proguard-rules.pro` 仅有 Media3 / kotlinx-serialization 规则 |
| 集成测试 | ⚠️ 无 `androidTest` 目录；设备验收靠人工 + `.build-logs` 脚本 |

---

## 6. 安全与隐私

### 6.1 代码层（良好）

- 凭据：`EncryptedSharedPreferences`（AES256-GCM，MasterKey 在 Keystore），`fullBackupContent` 排除 `muse_credentials.xml`。
- 日志：`NodeBridge.kt:76-81` 对 `cookie/token/authorization/password/secret/music_u/csrf` 正则脱敏；Kotlin 无 `Log.*` 输出凭据。
- Manifest：`debuggable` 未设；仅 `MainActivity` exported（Launcher 必需），`PlaybackService` `exported=false`；权限 8 项均为播放器必需，无过度权限。
- 网络：`base-config cleartextTrafficPermitted=false`，仅对音源 CDN 域名 + `127.0.0.1` 放行（范围偏宽，见 6.3）。
- Git 历史：**无密钥 / Cookie / 签名文件 / `.test-credentials.json` / `local.properties` 入库**（`git log --all -S` 逐项核实 0 命中）。

### 6.2 🔴 发布阻断：真实账号信息已进入 Git 历史

| 位置 | 内容 |
|---|---|
| `docs/MUSE_DEVELOPMENT_PLAN.md:151,168,203,359` | 网易云 UID（10 位）、QQ 昵称、酷狗昵称 |
| `docs/MUSE_IMPLEMENTATION_DECISIONS.md:297` | 同一行列出三个平台昵称 / UID |
| `docs/screenshots/m8_login_all_phone.png` | 三个平台**真实头像（含真人照片）**+ 昵称 + UID |
| `docs/screenshots/m94_plugin_detail_phone.png` | 插件详情弹窗「账号 用户…」 |
| 另约 23 张 `*_phone.png` / `*login*` / `*profile*` | 高度疑似含昵称 / UID / 头像，需逐张确认 |
| `docs/MUSE_ENVIRONMENT_AUDIT.md:11` | Windows 本地绝对路径（含系统用户名） |
| `docs/MUSE_DEVELOPMENT_PLAN.md` 多处 | 真机型号 `vivo PD2339`（低危） |

这些自 `1bdba8f` 起存在于 29 个提交中。**当前无 remote，是改写历史的唯一最佳时机**；一旦 push 再清理需 force-push 且可能已被缓存。

### 6.3 🔴 代码缺陷

| # | 问题 | 位置 | 严重度 |
|---|---|---|---|
| S1 | **QQ 音乐完整会话（含 musickey）明文写入 `<pluginDir>/state/auth-sessions.json`**。MUSE 自建 `makeAuthSessionRepository()` 绕过了上游 `fileAuthSessionRepository` 的 `sealJson`（AES-256-GCM），注释「token 是 opaque 查找键不泄露凭据」与事实不符 | `plugins/qqmusic/plugin.js:56-76` vs `node_modules/.../fileAuthSessionRepository.js:53` | 🔴 |
| S2 | 磁盘上存在**当前有效**的真实凭据：`plugins/netease/.test-credentials.json`（`MUSIC_U` 有效期至 2027-06）、`plugins/kugou/.test-credentials.json`（`kugou_token` + `userid`）。已 gitignore、未入库，但留在工作区 | 两文件 | 🔴（需作废 + 删除） |
| S3 | `loginWithCookie` 把任意输入直接当 `MUSIC_U` 写入，无校验 | `plugins/netease/plugin.js:511` | 🟡 |
| S4 | QQ `resolvePlayback` 库返回 null 即清 token 抛 `AUTH_EXPIRED`——单曲无权限会被误判为登录失效 | `plugins/qqmusic/plugin.js:563-565` | 🟡 |
| S5 | 酷狗 `resolvePlayback` 无 URL 且 `status!==1` 一律 `AUTH_EXPIRED`，网络抖动被误判 | `plugins/kugou/plugin.js:629-631` | 🟡 |
| S6 | 酷狗上游硬编码微信/QQ OAuth `appsecret`（`upstream/util/config.json`），随 bundle 分发 | 上游固有内容 | 🟡 合规提示 |
| S7 | `worker.cjs:108-114` 为兼容 Rhine 放开 `child_process` / `vm` / `worker_threads` | 第三方插件可访问 | 🟠 需文档化 |
| S8 | `network_security_config.xml` 放行 `qq.com` / `126.net` / `kugou.com` 等含子域名的宽范围明文，及 `127.0.0.1` 本地代理 | 建议收窄到具体 CDN 主机 | 🟡 |
| S9 | `.gitignore` 缺 `*.keystore` / `*.jks` / `google-services.json` / `.env` / `**/.test-credentials.json` | 预防性 | 🟡 |
| S10 | Manifest `file` scheme（Android 7+ 已禁止对外暴露） | `AndroidManifest.xml:48` | 低 |

### 6.4 本地工作树残留（已忽略，不入库，但不该留在发布工程）

`.build-logs/`（400+ 文件，含嵌套 `.git` 的 Rhine 浅克隆 ≈60 MB、市场镜像、二维码 PNG、`cred-*.txt` 日志）· `app/build/outputs/apk/*.apk` · `build-plugins/` · `market/` · `.kotlin/`。

### 6.5 阶段七复核（2026-12-30）

| 项 | 结果 |
|---|---|
| Git 历史凭据 | `git log --all --diff-filter=A` 核实：**从未有**凭据文件（`.test-credentials.json` / `.env` / keystore / `auth-sessions.json`）入库。§6.1 结论维持 |
| 历史里的账号信息 | 用户 UID / 昵称只出现在 `1bdba8f`、`91abacf` 两个提交的 docs 文本中；commit message 干净。**工作树已脱敏**（5 处 → `<昵称>` / `****`），历史仍含 → 待用户确认 §10.1 |
| 备份 / 迁移规则 | **发现并修复**：`backup_rules.xml` 原只排除 `muse_credentials.xml`，漏了 `muse_playback_session.xml`（播放历史 key 列表）和 `files/plugins/*/state/auth-sessions.json`（S1 的明文 session）；且未配 `data_extraction_rules`，Android 12+ 换机迁移（D2D）会绕过 `full-backup-content` 全量迁移。两份规则文件现已对齐排除三项 |
| 硬编码密钥 | `git grep` 扫 `api_key/secret/password` 模式：0 命中（S6 上游 OAuth appsecret 除外，属 KuGouMusicApi 固有） |
| Manifest | `exported` 仅 Launcher Activity；权限 8 项均为必需；`debuggable` 未设。维持（阶段九新增 2 项，见 §12） |
| 日志脱敏 | `NodeBridge.redact` 覆盖 cookie / token / music_u / csrf；Kotlin 侧无 `Log.*` 输出凭据。维持 |
| 仍待用户操作 | S1 QQ session 加密（改上游库行为）、S2 作废测试凭据、§10.1 历史改写、S8 cleartext 收窄 |

---

## 7. 第三方来源与许可证（详见 `MUSE_THIRD_PARTY_AUDIT.md`）

| 分类 | 对象 | 许可 | 当前义务履行 |
|---|---|---|---|
| **A 直接使用/修改** | KuGouMusicApi 1.6.3（源码内嵌 295 文件） | MIT | ✅ bundle 内 MIT notice（`legalComments:'inline'`）+ 仓库 `upstream/LICENSE` + `THIRD_PARTY_NOTICES.md` |
| | @yakult-green-tea/qq-music-api 3.4.0 | MIT（原作者 Rain120） | ✅ bundle 内 notice + banner + `THIRD_PARTY_NOTICES.md` |
| | @neteasecloudmusicapienhanced/api 4.41.1（两处 MUSE 补丁） | MIT（Binaryify） | ✅ 同上；上游归档风险仍在（P2） |
| | @unblockneteasemusic/server 0.28.0（esbuild 静态链接进 `netease` bundle） | **LGPL-3.0-only** | 🟠 独立 `.museplugin` 可替换 + 源码 / lockfile / build 脚本齐全 = 满足重新链接要求；`THIRD_PARTY_NOTICES.md` 已写合规说明。**处理方案待用户确认 §10.3** |
| | qrcode 1.5.4（打进 APK 内 `rhine-compat.cjs`） | MIT（Ryan Day） | ✅ `THIRD_PARTY_NOTICES.md` 已列 |
| | nodejs-mobile `libnode.so` | Node.js License（BSD-2 + MIT，80 KB 聚合 LICENSE） | ✅ `THIRD_PARTY_NOTICES.md` 附 BSD-2 全文 + 指向 Node 仓库 LICENSE |
| | halo.png / cross.png → `muse_logo.png` | MIT（nulla 2023） | ✅ README 已致谢 |
| **B 依赖** | AndroidX / Compose / Media3 / Room / Hilt / Kotlin / Retrofit / OkHttp / Coil | Apache-2.0 | ✅ AGP 自动写入 `META-INF` |
| **C 仅参考** | ba-frontend-style v3.4.0、Rhine 架构 / SDK、bluearchive-logo 算法 | MIT | ✅ README 致谢 |
| **D 未采用** | ba-click-fx-desktop SDK（**GPL-2.0**，本次点击光效用 Compose Canvas 原创重写，未接触其代码）、LyricsKit（MPL）、Rhine 主仓库代码、字体 | — | — |

**许可证选择结论**：无 GPL/AGPL 传染，MUSE 主项目可用 Apache-2.0 或 MIT。**已定：MIT**（2026-12-30 用户确认，版权人 MUSE·PRISM Contributors，`LICENSE` 已入库）。LGPL 组件在独立插件内、不以 MUSE 主许可证分发，与 MIT 不冲突；仍需补齐 LGPL 合规（附全文 + 版权声明 + 声明独立可替换包形式链接）。

**README 失实处**：第 74-76 行「代码、UI 和品牌资产均为原创，不包含任何来自 Rhine…的内容」「所有第三方依赖的许可证随 APK 的 META-INF 保留」——实际三个第三方 API 库被直接打包进 `.museplugin`，且 libnode / qrcode / LGPL 的许可**不会**自动进 META-INF；App 运行时还从 Rhine 市场下载并安装第三方插件，README 未说明。

---

## 8. 功能完成度清单

### ✅ 已完成
模块化架构 · ProviderRegistry · 加密凭据保险箱 · Node 运行时（协议 / 路由 / 超时 / 脱敏）· 插件系统（校验 / 原子安装 / 市场 / 兼容预筛）· Rhine v2 兼容层 · 本地音乐扫描播放 · Media3 音频焦点 / 通知 / 锁屏 · 二维码登录（五源）· 平台切换 · 歌词系统 · 替代音源（仅网易云）· 网易云全能力 · BA 设计系统 + 开屏 + 点击光效

### 🟡 部分完成
QQ / 酷狗歌手页 · QQ / 酷狗歌曲详情（op 名错配）· QQ / 酷狗收藏写入 · 音质选择 · 短信 / Cookie 登录 UI · 搜索建议（插件实现、宿主无调用）· 替代音源开关 · 队列重启恢复 · bilibili / bodian 专辑与歌手 · QQ 会话加密落盘

### ❌ 未完成或桩
哔哩哔哩 / 波点本仓库实现 · 任何 Kotlin 原生 Provider · `onPlayerError` · Node 崩溃自动重启 · 其他源替代音源 · 酷狗概念版 · `ProviderRegistry.shutdown()` 调用 · `host.request()` in rhine-compat（固定 503）· `addToPlaylist` in rhine-compat（UNSUPPORTED）· release 签名 / 混淆 · 应用内「开源许可」页

### ❓ 未验证（需设备实测，阶段二/四执行）
五源当前是否真能播 · 各源接口超时与错误恢复 · 网络断开恢复 · 登录失效后的 UI 表现 · 长时间播放 · 不同分辨率 · 大列表 · 后台与进程恢复 · bilibili / bodian 插件内部（登录方式 / API 域名 / 许可证 / 硬编码密钥）

---

## 9. 风险汇总与优化顺序（建议）

| 优先级 | 项 | 对应任务书章节 |
|---|---|---|
| **P0 发布阻断** | B1 改写 Git 历史，清除 docs 文本与截图中的真实账号信息（需用户确认处置方式） | 七 |
| | B2 添加 `LICENSE`（Apache-2.0 / MIT，需用户选择）+ `THIRD_PARTY_NOTICES.md`；`build-plugin.mjs` 把 LICENSE / NOTICE / LGPL 全文打进 `.museplugin`；libnode LICENSE 入 `assets/licenses/` | 五、六 |
| | B3 作废并在网易云 / 酷狗踢除测试设备登录态，删除两个 `.test-credentials.json` | 七 |
| | B4 QQ 音乐 `auth-sessions.json` 改用上游加密仓库或自行加密 | 三、七 |
| | B5 release 正式签名（keystore 放仓库外，密码经 `~/.gradle/gradle.properties`）+ 开启混淆并补 ProGuard 规则 | 八 |
| **P1 体验缺陷** | `PlayerController` 增加 `onPlayerError` → UI 提示 + 自动跳过下一首 | 三 |
| | 修 QQ / 酷狗 `getSong` ↔ `songDetail` op 名错配 | 二 |
| | 音质选择：`SettingsRepository` 加偏好项，`resolveItem()` 传 `qualityId`，播放页/设置页加选择器 | 三 |
| | QQ / 酷狗歌手页 `getArtist/artistSongs/artistAlbums` 接线 | 二 |
| | README 失实段落改写；`.gitignore` 补齐；`network_security_config` 收窄 | 五、七 |
| **P2 可维护性** | Node 崩溃自动重启 · 队列重启恢复接线 · `playAll` 收敛到 `playAllSkippingUnavailable` · 在线 MediaItem 带 Referer/UA · `api-enhanced` 归档风险：vendor 到 `plugins/netease/upstream/` 并记录 tarball SHA-512 | 三、四 |
| **P3 文档化** | bilibili / bodian 供应链信任说明 · `worker.cjs` 放开模块说明 · 同平台多账号数据不隔离写入「已知限制」· 市场插件许可证在详情弹窗可见 | 五 |

---

## 10. 需要用户确认的事项

1. **Git 历史改写**：是否同意在首次 push 前用 `git filter-repo` 清除昵称 / UID / 截图（会改写全部 29 个提交的哈希；当前无 remote，无协作影响）。
2. ~~**项目许可证**：Apache-2.0 还是 MIT？版权人行写什么名字 / 组织？~~ ✅ 已定 MIT / MUSE·PRISM Contributors（`LICENSE` 入库）
3. **替代音源（UnblockNeteaseMusic，LGPL-3.0）**：保留并补齐 LGPL 合规，还是移除以简化许可？早先 `docs/RHINE_LICENSE_AUDIT.md` 曾判「禁止使用」，与现状冲突。
4. **哔哩哔哩 / 波点**：继续依赖 Rhine 市场第三方插件（当前方式），还是后续自研纳入 `plugins/`？影响 README 对「五大音乐源」的描述口径。
5. **`.test-credentials.json` 作废**需要你在网易云 / 酷狗账号的登录设备管理中操作，我无法代做。
6. **release 签名**：是否现在生成正式 keystore（我可生成到 `%USERPROFILE%\.android\`，密码由你保管）。

---

## 11. 阶段八 Release APK 验收记录（2026-12-30，`0c08acc`）

| 项 | 值 |
|---|---|
| 产物 | `app/build/outputs/apk/release/app-release.apk` |
| 大小 | **52.2 MB**（R8 前 64.5 MB，-12.3 MB） |
| SHA-256 | `5864E633F0A31F53…` |
| ABI | `arm64-v8a`（默认；`-Pmuse.emulator` 追加 `x86_64`） |
| versionName / versionCode | 0.1.0 / 1 |
| minSdk / targetSdk | 26 / 34 |
| 混淆 | ✅ R8 `isMinifyEnabled + isShrinkResources`；dex 6.3 MB |
| 签名 | ⚠️ **debug**（`CN=Android Debug`）——正式 keystore 待 §10.6 |
| `mapping.txt` | 48 MB，崩溃堆栈反混淆必需；发布时随 APK 保留，不进仓库 |

**R8 踩坑记录**：第一轮开启混淆后 `NodeJniBridge.ensureLoaded` 被重命名为 `a`，C++ 侧 `GetStaticMethodID("onMessageFromNode")` 失败 → Node 起不来 → 所有插件全挂。修复：`proguard-rules.pro` 加 `-keep class com.muse.core.noderuntime.NodeJniBridge { *; }`，Kotlin 侧三个 JNI 入口加 `@androidx.annotation.Keep`。**教训**：任何被 `FindClass` / `GetMethodID` 按名字查找的类，R8 规则必须显式 keep。

**验证矩阵**：

| 设备 | 构建 | 结果 |
|---|---|---|
| vivo PD2339（真机） | R8 release arm64 | 启动 368 ms · Node 18.20.4 worker ready · 6 插件加载 · 发现页加载（登录态有效）· 0 FATAL |
| emulator-5554 | R8 release x86_64 | 7 插件 ready · 点歌 → `resolvePlayback` → ExoPlayer → AudioTrack → 播放页 0:16 · 0 FATAL |
| JVM | `gradlew test` | 全过 |
| 桌面 | `test-worker-errors.mjs` | 18/18 |

**发布前仍需用户操作**（§10）：正式签名 · Git 历史改写 · LGPL 方案 · 作废测试凭据。

---

## 12. 阶段九 用户反馈迭代与桌面歌词复核（2026-12-30，`16a8caa`）

阶段八后用户试用反馈 7 项，全部落地并经模拟器验证。因新增 `SYSTEM_ALERT_WINDOW` 敏感权限与前台 Service，安全项重新复核。

> 注：桌面歌词随后按用户要求**整体移除**，以下 12.2 记录的是移除前的实现与复核，供审计留痕；当前代码不含该功能与相关权限（见 §13）。

### 12.1 变更清单

| 反馈 | 处理 | 验证 |
|---|---|---|
| 搜索边输边搜体验差 | 改手动触发（回车 / 搜索键才请求），未提交时有提示态 | 模拟器 |
| 搜索页翻深了回不去 | 右下角回顶按钮 | 模拟器 |
| 二级页没有返回 | 顶栏 ← `popBackStack()` | 模拟器 |
| 曲库和我的歌单混在一起 | 拆成 `Routes.PLAYLISTS` 独立入口 | 模拟器 |
| 歌词页校准 / 来源条多余 | 删 ±0.5s 行与来源条（含导入 .lrc）；`onImportLrc` 保留签名兼容 | 模拟器 |
| 桌面歌词要透明玻璃 | 重建整套（见 12.2） | 模拟器：挂窗 / 拖动 / 关闭 |
| 顶栏中间文字不要 | 删 `BaBrandLogo` 调用，中间 `Spacer` 留空 | 模拟器 |
| UI「有点怪」 | BA 风格对齐：`BaIconChrome`（纸片阴影 + 高光 + 描边）+ `BaGlyph`（上半 45% 白色副本亮面）；`BaIconButton` / 菜单 `IconBlock` / 播放页控制行换 chrome；音量钮改弹出面板 | 模拟器 |

### 12.2 桌面歌词安全复核

| 项 | 结果 |
|---|---|
| 新增权限 | `SYSTEM_ALERT_WINDOW`（悬浮窗必需，用户在菜单页显式开关）；`FOREGROUND_SERVICE_SPECIAL_USE`（API 34 前台 Service 类型要求）。Manifest 权限 8 → 10，均为必需 |
| 悬浮窗权限申请 | 不走 `ACTION_MANAGE_OVERLAY_PERMISSION` 自动授予；开关时无权限 → 跳系统设置页让用户手动开，回 app `onResume` 补启。无静默授权路径 |
| Service 暴露面 | `DesktopLyricsService` `exported=false`，`android:startForegroundService` 仅 app 自身可启；adb `am start-foreground-service` 被拒（`Permission Denial ... not exported`，实测） |
| 前台类型 | `specialUse` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE=desktop_lyrics_overlay`；API < 34 走两参 `startForeground`，无类型常量崩 |
| 数据面 | Service 只读 `PlayerController.state` 与 `LyricsRepository.observe()`，不写任何持久化、不触网、不碰凭据。通知不含曲目 / 账号信息 |
| 进程 / 生命周期 | 与 UI 同进程；`START_NOT_STICKY`，被杀不自动拉起；通知「关闭」→ `ACTION_STOP` → `stopSelf`；面板 × 同路径 |
| 日志 | 调试期 `Log.d(DesktopLyrics)` 已在提交前移除，`git grep` 0 命中 |
| 备份 / 迁移 | 开关存 `muse_settings.preferences_pb`（非敏感），不在排除名单内，符合预期 |

### 12.3 回归

| 项 | 结果 |
|---|---|
| `gradlew test` | 全过 |
| `test-worker-errors.mjs` | 18/18 |
| 模拟器 `assembleDebug -Pmuse.emulator` | 0 error / 0 warning（新文件） |
| 真机 release | **未重跑**（本轮只装了模拟器 debug）→ 发布前需重走 §11 矩阵 |

### 12.4 提交

`67cdc0e` MIT · `3e6ea19` UI 反馈 · `7327da6` 桌面歌词 · `301b138` BA 风格 · `16a8caa` 音量弹窗 + 顶栏。工作树干净，未推送。

---

## 13. 阶段十 用户反馈（二）：全页斜切卡片统一 · 竖向音量 · 移除桌面歌词（2026-12-30）

### 13.1 变更清单

| 反馈 | 处理 | 验证 |
|---|---|---|
| 只有播放页封面大方块的 UI 对，其他页面不行 | 把 `BaCard` 从圆角矩形改成与封面 `BaSlantCard` 同款的斜切平行四边形（左青粗斜边 + 左下浅蓝三角 + 右侧渐淡拼片 + 4dp 纸片投影），全 app 卡片一次统一：菜单 / 歌单 / 最近播放 / 发现 / 音乐来源 / 搜索 / 曲库 / 插件管理 / 登录；来源页选中平台卡 `CurrentPlatformCard` 同步改斜切；各页图标块统一青蓝 chrome + 深色字形（菜单、歌单、空态） | 模拟器逐页截图 |
| 音量调节从横的改竖的 | 播放页音量钮改为竖向滑动条面板：百分比在上、竖向轨道自下而上青蓝渐变、白色圆钮；点按 / 上下拖动跟手（33% → 86% 拖动实测）；弹窗定位到按钮上方 8dp | 模拟器 |
| 桌面歌词删了为什么偏好里还有；减少动效是什么 | 删除桌面歌词整套（`desktoplyrics/` 三文件、`SYSTEM_ALERT_WINDOW` 与 `FOREGROUND_SERVICE_SPECIAL_USE` 权限、Service 声明、DataStore 键、`AppViewModel` / `MainActivity` 接线）；菜单页移除「02 偏好」区（减少动效 + 桌面歌词两行），仅留「01 找歌」「02 关于」。减少动效原为无障碍选项（关闭背景呼吸 / 按压缩放 / 点击光效），底层 `LocalReduceMotion` 与 DataStore 键保留、默认关闭，不再暴露开关 | 模拟器：菜单页只剩找歌与关于；权限回落到 8 项（`git grep` 确认无残留） |

### 13.2 页面统一范围（模拟器逐页截图核对）

播放页（封面 BaSlantCard + 底部斜切控制坞）· 菜单（4 个斜切入口 + 关于卡）· 我的歌单（登录前引导 + 登录后可以）· 最近播放（斜切歌曲行）· 发现（概览斜切卡 + 列表）· 音乐来源（7 个斜切平台卡，选中态斜切）· 搜索（空态 chrome 图标）· 曲库（空态 chrome 图标）· 插件管理（市场地址卡 + 已安装卡 + 嵌套详情卡）。

### 13.3 回归

| 项 | 结果 |
|---|---|
| `gradlew test` | 全过 |
| `test-worker-errors.mjs` | 18/18 |
| 模拟器 debug | 逐页截图无裁切 / 无文字挤出（来源页两列卡片内边距已调回 22/18dp 避免换行） |
| Release APK | 52.2 MB，`B11F368795F7AB78…`（真机安装复验见 §14） |

### 13.4 安全

桌面歌词移除后 Manifest 权限回落到 8 项（`READ_EXTERNAL_STORAGE` / `READ_MEDIA_AUDIO` / `INTERNET` / `ACCESS_NETWORK_STATE` / `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PLAYBACK` / `WAKE_LOCK` / `POST_NOTIFICATIONS`），无 `SYSTEM_ALERT_WINDOW`、无 `specialUse` Service。

---

## 14. 阶段十一 本地音乐导入 + 歌词逐字扫光（2026-12-30）

### 14.1 本地音乐导入（用户反馈「没有导入键」）

| 项 | 结果 |
|---|---|
| 入口 | 曲库页顶栏「导入」按钮 + 空态「导入歌曲」按钮；点击打开系统文件选择器（SAF `OpenMultipleDocuments`，`audio/*`，可多选） |
| 存储 | 复制到 `Android/data/com.muse.android/files/Music/muse_imported/`（app 自有外部目录：**不需存储权限**、不写 MediaStore、卸载随 app 清理） |
| 元数据 | `MediaMetadataRetriever` 读标题 / 歌手 / 专辑 / 时长 / 内嵌封面（封面缓存到 `cacheDir/imported_covers`）；读不到按文件名兜底 |
| 入库 | `LocalLibraryScanner.scan()` 在 MediaStore 之外合并扫描导入目录；key = `local:imported:<文件名>`；播放走 `file://` URI（app 自有目录可读） |
| 去重 | ① 导入时同名同大小、或 MediaStore 已索引同名同大小 → 跳过；② 扫描时 MediaStore 已收录同名同大小（系统事后补扫原文件）→ 跳过导入副本 |
| 新增 / 改动 | 新增 `core/player/.../local/LocalMusicStore.kt`、`LocalMusicImporter.kt`；改 `LocalLibraryScanner` / `LibraryViewModel` / `LibraryScreen` |
| 验证（模拟器） | push WAV 到 Documents（MediaStore 未索引）→ 导入 → 导入目录出现 352,844 B 文件 → 曲库「新增 1」出现「MUSE文档测试」→ 播放到 0:04 自然结束；授权 `READ_MEDIA_AUDIO` 重扫后与 Downloads 曲目合计 2 首、无重复 |

### 14.2 歌词优化（参考 LyricsX / Lyrimuse）

| 项 | 结果 |
|---|---|
| 逐行扫光 | 普通 LRC：当前行按本行时长自左向右扫亮（未唱 28% 透明，已唱藏青实色）；最后一行按字数估 1.5–4.5s |
| 逐词点亮 | Enhanced LRC（`<mm:ss.xx>`）：按词 `startMs` 逐词点亮 |
| 帧级平滑 | `PlayerController` 每 500ms 上报一次进度 → 播放中用 `withFrameNanos` 外推（最多 600ms），暂停 / 新位置立即对齐；「减少动效」开启时关闭扫光与插值 |
| 许可核对 | LyricsX = **MPL-2.0**、Lyrimuse = **GPL-3.0**；均为 macOS Swift/Go 项目，无 Android Kotlin 可复用代码；GPL-3.0 与项目 MIT 不兼容 → **零代码拷贝**，仅借鉴交互设计并原创实现（详见 `MUSE_THIRD_PARTY_AUDIT.md` §6.1） |
| 验证（模拟器，DB 注入测试 LRC） | 普通 LRC：第 4 行截到「第」已亮其余浅色；Enhanced LRC：截到「Word by」亮 /「word test」浅 / 上一行整行暗；进度 0:01 → 0:02 平滑推进 |

### 14.3 构建与真机复验

| 项 | 结果 |
|---|---|
| `gradlew test` | 全过（exit 0） |
| `test-worker-errors.mjs` | 18/18 |
| Release APK | 52.2 MB，SHA-256 `A69507826D03A8099F94F68959102826B38957EF8A7EC7FD33F628CF5E13090`（`assembleRelease` arm64） |
| 真机 vivo PD2339 | 冷启动 454 ms；Node 18.20.4 + 6 插件（bilibili / bodian / kugou / netease / qq / qqmusic）ready；0 FATAL |

---

## 15. 阶段十二 公开发布准备（2026-12-30）

用户决定：GitHub 公开仓库 **MUSE-PRISM**，发布「源码 + 签名 APK」，采用**干净新历史**（旧历史不公开，保留在本地 `master`）。

### 15.1 正式签名（解决 §10.6 / §11 待办）

| 项 | 结果 |
|---|---|
| keystore | `...\default-workspace\muse-signing\muse-release.jks`（仓库外；PKCS12 / RSA 4096 / 有效期 10000 天） |
| 证书 | `CN=MUSE-PRISM, OU=Personal, O=MUSE-PRISM, C=CN`；SHA-256 `fd7963ac5a228e4eaa398edd408a4a80b0eb29e8b248c5d0b584d988b7144ba2` |
| 密码管理 | 仓库根目录 `keystore.properties`（已 `.gitignore`，`git check-ignore` 确认）；`muse-signing\README-请备份.txt` 有备份说明 |
| Gradle | `app/build.gradle.kts`：根目录 `keystore.properties` 存在时用 release 签名，否则回退 debug（他人 clone 可直接构建） |
| 产物 | `app-release.apk` 52.2 MB，`apksigner verify` 通过；SHA-256 `12057C3B05E6086024395CB21C8D6EEE812D12A6A92E3FEC3535ABEB6F59B7C4` |
| 注意 | 旧真机装的是 debug 签名包，安装新签名包前需先卸载旧版（会清空应用数据） |

### 15.2 干净新历史

| 项 | 结果 |
|---|---|
| 公开分支 | 孤儿分支 `main`，单个干净提交（最终代码树）；本地 `master` 保留完整 59 提交历史作备份，不推送 |
| 移除 | `docs/screenshots/`（86 张 / 40.4 MB，含账号昵称、头像、UID 等个人信息）与 `docs/MUSE_ENVIRONMENT_AUDIT.md`（含本机路径与工作区信息） |
| 保留 | 源码、`plugins/`、`scripts/`、`market/`、`docs/` 其余文档、`README` / `CHANGELOG` / `CONTRIBUTING` / `LICENSE` / `THIRD_PARTY_NOTICES` |
| 敏感项复核 | 已跟踪文件无 `.test-credentials.json` / keystore / `.env` / `auth-sessions` / `node_modules`；`git grep` 无 token / 私钥 / 序列号；`keystore.properties` 与 `local.properties` 均被忽略 |
| 体积 | 仓库工作树约 2.8 MB（移除截图后） |

### 15.3 许可与声明

- 主许可证 MIT；`THIRD_PARTY_NOTICES.md` 保留各组件声明与 LGPL-3.0 合规说明；公开仓库即提供网易云插件源码、lockfile 与构建脚本，满足 LGPL「可重新链接」的源码可得性。
- README 更新：个人项目「不分发、不上架」→「不上架应用商店；源码以 MIT 公开，Releases APK 为作者自签名供自行安装体验」。
- 发布前仍建议：作废旧测试凭据（`plugins/netease/.test-credentials.json` 等，已被 gitignore 不会入库）；LGPL 方案按公开源码 + 独立 `.museplugin` 执行。

### 15.4 发布结果（2026-12-30）

| 项 | 结果 |
|---|---|
| 仓库 | https://github.com/xianxianawa/MUSE-PRISM（Public，默认分支 `main`，500 文件） |
| Release | https://github.com/xianxianawa/MUSE-PRISM/releases/tag/v0.1.0 |
| 附件 | `MUSE-PRISM-v0.1.0.apk`（54,755,859 B）+ `SHA256SUMS.txt`；GitHub 计算的 sha256 与本地一致（`12057c3b…`） |
| 校验 | 远端文件树复核：无 screenshots、无环境审计、无凭据 / keystore / node_modules；`git ls-remote` 仅 `main` + `v0.1.0`（`master` 未推送） |
| 标签 | topics: android / blue-archive / jetpack-compose / kotlin / media3 / music-player |
| 本地 | `main` 追踪 `origin/main`；`master`（59 提交完整历史）仅本地保留作备份 |
| 仍建议用户自查 | 作废测试凭据（`plugins/netease/.test-credentials.json` 等，已被 gitignore 不入库）；真机旧 debug 签名包需卸载后重装签名版；LGPL 依赖已通过公开仓库源码 + 独立 `.museplugin` 可替换形态满足要求 |

### 15.5 发布后收尾（2026-12-30）

| 项 | 结果 |
|---|---|
| 全量备份 | `MUSE-PRISM-全部备份-20261230.zip`（64.8 MB，SHA-256 `13B27E1E7EA9E7CC…`）三份：桌面、`OneDrive\文档\MUSE-PRISM-备份\`、`D:\MUSE-PRISM-备份\`；内容：签名证书 + 密码说明、APK + mapping + Release notes、git bundle（main + master 完整旧历史含旧截图）、文档许可、备份说明；三份哈希一致，zip 可读（14 条目） |
| 测试凭据清理 | 删除工作区 `plugins/netease/.test-credentials.json`、`plugins/kugou/.test-credentials.json`（均为 gitignore 文件，未入库）；仍建议用户在平台侧退出测试设备登录 |
| 真机切换签名 | 卸载旧 debug 签名版 → 安装 GitHub Release 的正式签名 APK（`firstInstallTime` 16:25:37；签名 `82421ad8…`，旧签名 `ff8a0453…`）；Android 16 启动正常，插件市场可加载；旧版已装插件与登录态随卸载清空，需重新安装插件、重新扫码登录 |
| 手机权限 | 已通过 adb 授予 `READ_MEDIA_AUDIO` / `POST_NOTIFICATIONS` |

---

## 16. 阶段十三 v0.1.1：内置音源 + 自建市场 + 红心收藏（2026-12-30）

### 16.1 插件分发：拿 Rhine 现成的 + 我们自己的塞壬

原则（用户确认）：Rhine 仓库里好用的插件直接拿来用，MUSE 只保留自己额外做的塞壬唱片；同名旧插件全部去掉。

| 项 | 结果 |
|---|---|
| 随 APK 内置（`app/src/main/assets/bundled-plugins/`） | `msr 1.0.0`（塞壬，我们自己的）+ Rhine 的 `netease 2.1.9` / `qq 2.1.0` / `kugou 2.1.1` / `bodian 0.1.8` / `bilibili 1.9.1`，共 6 个；首次启动 `BundledPluginInstaller` 自动安装（仅未装或版本更高时，保留禁用状态） |
| 移除 | MUSE 旧版 `qqmusic 1.1.0`（造成两个「QQ 音乐」）、MUSE 旧版 `netease 2.0.0` / `kugou 1.1.1`（被 Rhine 较新版本替代）不再内置/上架；源码保留在 `plugins/` 作参考 |
| 自建市场（`market/`，随仓库公开） | `scripts/build-muse-market.mjs` 生成：索引 7 条（msr + Rhine 6 个 MIT 插件，逐个文件按 manifest sha256/size 校验后重打包，包内 LICENSE / THIRD-PARTY-NOTICES / sbom / COPYING 保留）；Android 上自动隐藏仅桌面平台的 rymusic → 市场显示 6 个 |
| 默认市场 | 改为本仓库 `market/index.json`：`gcore.jsdelivr.net`（默认）→ testingcf / fastly → GitHub raw → 最后兜底 Rhine 官方市场；市场地址仍可自定义 |
| 去重 | 删除 1 个已装包不会自动清理旧插件的问题：旧 `qqmusic` 已不在内置/市场，新装不会出现两个 QQ 音乐；老设备可手动卸载 `qqmusic` |
| 验证（模拟器干净安装） | 自动安装 6 个：bilibili 1.9.1 / bodian 0.1.8 / kugou 2.1.1 / msr 1.0.0 / netease 2.1.9 / qq 2.1.0；worker 加载 6 个；来源页 PLATFORMS / 7（6 插件 + 本地）；市场「默认 MUSE 市场」加载 6 个（rymusic 隐藏），只有 1 个「QQ 音乐 2.1.0」 |
| 验证（自建市场装插件） | 模拟器从市场安装波点 0.1.8 成功（INSTALLED / 5、Node loaded bodian）；手机从市场装回波点 0.1.8 / 哔哩哔哩 1.9.1 / Rhine QQ 2.1.0 |
| 验证（手机覆盖升级） | 手机安装 v0.1.1 后自动把 MUSE netease 2.0.0 → Rhine 2.1.9、kugou 1.1.1 → 2.1.1；worker ready = 6 插件（bilibili / bodian / kugou / msr / netease / qq），无重复 |

### 16.2 VIP / SVIP 曲目：不再静默跳过

| 项 | 结果 |
|---|---|
| 问题 | `playAllSkippingUnavailable` 对解析失败（含会员曲）一律跳过，仅提示「N 首无法播放，已跳过」；点到 VIP 歌会偷偷播下一首 |
| 修复 | 点的那首解析失败 → **直接提示原因，不跳歌**：`《歌名》需要 VIP / SVIP 会员（或登录会员账号后播放）。<原始错误>`；队列里其他被跳过的歌 → 提示列出歌名（≤3 个）与原因（会员 / 无音源），如「已跳过《A》《B》（需要 VIP / SVIP 会员或登录会员账号）」；起播下标按原始下标对齐，不再错位 |
| 识别方式 | 各插件无统一 VIP 字段（仅波点在 `extensions.vip` 给），改为按失败文案关键词归类：vip / svip / 会员 / 付费 / 购买 / 数字专辑 / 试听 / 仅限 / membership / privilege / premium / paid / restriction |
| 说明 | 未加「所有渠道的 VIP/SVIP 角标」：Rhine 插件里只有波点提供逐曲 VIP 字段，其他插件结果无稳定标记，硬加会半准半错；先以明确提示替代（用户可接受「或别的提醒提示」） |
| 验证 | 编译通过、单测全过；VIP 提示文案逻辑无单测覆盖；**未做真实会员曲端到端复现**（模拟器无登录态、插件会员限制环境不稳定）→ 待实测 |

### 16.3 点歌自动跳播放页 + 红心收藏 + 塞壬「我的歌单」

| 项 | 结果 |
|---|---|
| 自动跳播放页 | `PlayerController.playQueue` 新增 `playRequested` SharedFlow（仅用户主动点歌触发；自动切歌 / 会话恢复不触发）；`MuseApp` 收集后 `navigate(PLAYER){launchSingleTop; popUpTo(PLAYER)}`；本地曲库 / 在线解析 / 我的收藏点歌统一生效 |
| 红心收藏 | `FavoritesRepository`（DataStore `muse_favorites`，JSON 存歌曲快照，最多 500 首，所有平台通用）；播放页标题旁 ♥ 按钮（`BaIconButton` 白色圆钮，已收藏 = 实心蓝心）；`AppViewModel.toggleFavorite` 必写本机收藏，平台支持 `favoriteWrite` 时再尽力 `likeSong` 同步平台「我喜欢的音乐」（失败不影响本机收藏，Toast 提示）；未登录也可本机收藏 |
| 塞壬「我的歌单」 | 新增 `FavoritesPlaylistsScreen`：无平台歌单能力的平台（塞壬唱片、本地音乐）展示「免登录 · 红心收藏 · 本机保存」说明卡 + 「我的收藏」列表 + 播放全部 + 去发现页听歌 / 切换平台；不再显示无用的「暂不支持我的歌单」空态；支持平台在 `OnlineLibraryScreen` 顶部也显示「我的收藏」区块 |
| 收藏播放 | `AppViewModel.playFavorites`：本地歌走 `SongDao` + `LocalLibraryScanner.toMediaItem`，在线歌走 `OnlinePlaybackController.buildMediaItem` 逐首解析（失败跳过），然后 `playQueue` → 自动跳播放页 |
| 验证（模拟器） | ① 曲库点歌 → 自动进入播放页（MUSE文档测试播放中）；② 点 ♥ → `content-desc` 变「取消收藏」，我的歌单出现「00 我的收藏 · 红心 · 1 首」；③ 切塞壬唱片 → 我的歌单显示新界面（免登录/红心收藏说明 + 去发现页听歌/切换平台 + 我的收藏 1 首）；④ 点收藏歌曲 → 起播并自动跳播放页，♥ 为实心 |

### 16.4 构建与发布

| 项 | 结果 |
|---|---|
| `gradlew test` | 全过（exit 0） |
| Release APK | **56.29 MB**，SHA-256 `E1CAC3D09CCAC5C1B3B23025853253FA73F3E4BA84E8007156466C69BEFD1C53`；证书 `CN=MUSE-PRISM`（SHA-256 `fd7963ac…`）`apksigner verify` 通过 |
| 手机 | vivo PD2339 覆盖安装成功（versionCode 2 / 0.1.1），启动正常、6 插件加载、0 FATAL |
| GitHub | Release `v0.1.1` 发布（替代有缺陷的 v0.1.0）；v0.1.0 Release 与 tag 撤回 |
| 签名/备份 | keystore 未变；备份包更新为含 v0.1.1 发布物与最新完整历史，三处（桌面 / OneDrive 文档 / D 盘）同步 |

---

## 17. 阶段十四 v0.1.2：默认只保留本地音乐，在线音源按需安装（2026-12-30）

用户要求：APP 下载安装后不应自动安装音乐模块；只保留本地音乐，其余在线音源按需安装。

### 17.1 改动

| 项 | 结果 |
|---|---|
| 移除自动安装 | 删除 `BundledPluginInstaller`、`MuseApplication` 调用、`app/src/main/assets/bundled-plugins/`（6 个包约 4.2 MB）；APK 56.29 MB → **52.23 MB** |
| 按需安装入口 | 插件市场指向 MUSE 自建市场（本仓库 `market/`），Android 可见 6 个：塞壬唱片 `msr 1.0.0`、网易云 `netease 2.1.9`、QQ 音乐 `qq 2.1.0`、酷狗 `kugou 2.1.1`、波点 `bodian 0.1.8`、哔哩哔哩 `bilibili 1.9.1`（rymusic 仅桌面平台自动隐藏）；点「安装」才下载安装到应用私有目录 |
| 市场索引版本化 | 发现 jsDelivr 对 `@main/market/index.json` 有旧缓存（gcore/testingcf/fastly 仍返回含旧 `qqmusic` 的 8 条）；新增 `market/index-v2.json` 并让 App 默认读它（gcore → testingcf/fastly → raw → Rhine 兜底）；`scripts/build-muse-market.mjs` 同时输出 `index.json` + `index-v2.json`（`INDEX_VERSION = 2`，以后市场变动递增） |
| 版本 | 0.1.2（versionCode 3） |
| 文档 | README / CHANGELOG / THIRD_PARTY_NOTICES / 第三方审计：把「随 APK 内置 / 首次启动自动安装」全部改为「不随 APK 内置，插件市场按需安装」 |

### 17.2 验证

| 项 | 结果 |
|---|---|
| 模拟器全新安装（debug） | 启动日志 `worker ready: plugins:[]`，**无任何自动安装**；音乐来源 `PLATFORMS / 1` 仅本地音乐；插件管理 `INSTALLED / 0` |
| 市场加载 | 默认地址 `gcore .../market/index-v2.json` → 「已载 6 个插件」，首条塞壬唱片 1.0.0（安装），网易云 2.1.9 / QQ 音乐 2.1.0 / 酷狗 2.1.1 / 波点 0.1.8 / 哔哩哔哩 1.9.1 均可安装；无旧 qqmusic 重复项 |
| 按需安装 | 点塞壬唱片「安装」→ 显示「已安装 1.0.0 / 重新安装」，日志 `MUSE-NODE loaded msr 1.0.0` |
| 构建 | `gradlew test` 全过；v0.1.2 Release **52.23 MB**（54,772,243 B），SHA-256 `084A1E49EFE49C544EBAFC2134A8E10FD72962D1A878DF6E320515761BB8E261`，`CN=MUSE-PRISM` 签名校验通过 |

### 17.3 发布

GitHub Release `v0.1.2`（替代 v0.1.1 并撤回 v0.1.1）；手机覆盖升级 v0.1.2（已有插件与设置保留）；三处备份同步更新为 v0.1.2 发布物 + 最新 git bundle。

---

## 18. 阶段十五 v0.1.3：B 站收藏夹 412/403、点歌请求风暴、重装掉登录、切源后菜单空白（2026-12-30）

### 18.1 用户反馈与现场

- 新手机（`FMBUDIXSHIPVEU95`）上，从插件市场装好并登录哔哩哔哩音乐后，打开收藏夹（默认收藏夹 244 首，滑到 #188–197）**点歌打不开/播放不了**；有的歌能放、有的放不了。
- 现场 `logcat`：`[muse-worker] dispatch failed bilibili resolvePlayback Error: 请求过于频繁，已被 B 站拦截，请稍后重试`（HTTP 412 / 风控）；一次点击出现 3 个并发解析全部失败。
- 追加反馈：**切完音乐源后按返回、再点左上角 ≡，整个页面只剩蓝色背景（像卡死）**；以及「我的歌单」里仍有切换平台按钮。

### 18.2 根因（全部定位）

| # | 问题 | 根因 |
|---|---|---|
| 1 | 点歌 412 / 请求风暴 | 旧 `CollectionDetailViewModel.play()` 把已加载的 `ui.songs` 整个交给 `OnlinePlaybackController.playAll()`，对全部曲目并发 `resolveItem`（每首 view + playurl）。收藏夹首屏 50 首 ≈ 100 个请求，加载全部 244 首后接近 400 个；打开收藏夹 `favoriteDetail` 又连发 10–13 次列表请求；启动恢复会把整个在线队列全部重新解析；喜欢的音乐「播放全部」一次解析 100 首。300ms 间隔连续请求，直接触发 B 站风控 412。 |
| 2 | playurl 风控参数缺失 | 插件 bilibili 1.9.1 的 `playurl` 只发 `bvid/cid/fnval/fnver/fourk/qn/platform`，缺 2026 年网关要求的 `dm_img_list/dm_img_str/dm_cover_img_str/dm_img_inter`、`web_location`、`avid`（yt-dlp #14830、BiliNote #397/#410 等实测缺参数即 412）。 |
| 3 | Cookie 重复 | 插件 `requestCookie()` / `zoneRequest()` 等把游客 `buvid3/buvid4/b_nut` 无条件追加在宿主（登录后）Cookie 后，形成同名重复 Cookie（downkyicore 同类现场：view 200 → playurl 412）。 |
| 4 | 有的歌 403 | B 站把部分音频地址分到新 PCDN 节点 `b-xxxx.edge.mountaintoys.cn:端口`；插件本机音频代理 `allowedCdn()` 只认 bilivideo / akamaized / szbdyd，直接以 403 拒绝。现场抓到该域名；同 URL 用插件相同 UA/Referer 在电脑上请求为 200。 |
| 5 | 重装插件掉登录 | `ProviderRegistry.unregister()` 与 `shutdown()` 调用了 `Provider.logout()`；插件重装/禁用/升级时 `NodeProviderManager.sync()` 会先 unregister。Rhine 兼容层的 `logout` 把 `ctx.credentials` 所有键写成空串并回写保险箱 → `SESSDATA/bili_jct/...` 全变空字符串（`host.cookies()` 仍有键、值为空），之后 `nav` 返回 -101，必须重新扫码。诊断插件重装后实测复现。 |
| 6 | 切源后菜单空白 | 不是 ANR（`lastanr` 无记录、背景动画仍 120fps）。切源后按返回，音乐来源页还在退场动画中仍接收点击；紧接着点左上角 ≡，实际落在退场页的返回按钮上，第二次 `popBackStack()` 把起始页 `PLAYER` 也弹出，NavHost 空栈只剩根背景。录屏与真机均可按 `切源 → 返回 → 0.35s 后点左上角` 稳定复现。 |
| 7 | 我的歌单多余入口 | v0.1.1 在无平台歌单的音源收藏页加了「切换平台」按钮，在不支持歌单的平台加了「去音乐来源切换」按钮，与「切换平台入口只在设置」的设计不一致。 |

### 18.3 v0.1.3 改动

- **插件 bilibili 1.9.2（MUSE 修复版，`market-overrides/`）**，基于上游 1.9.1 + 上游 PR #22（CDN 302 跟随）：
  - `playurlPayload()` 补 `dm_img_list` / 随机 base64 `dm_img_str` / `dm_cover_img_str` / `dm_img_inter` / `avid` / `web_location=1315873` / `gaia_source` / `isGaiaAvoided` / `try_look`，全部参与 WBI 签名；
  - WBI playurl 返回 `bilibili.rate-limited` 时单次回退旧 `/x/player/playurl`；
  - Cookie 按名合并去重（宿主优先、缺省才用游客 buvid），统一 `requestCookie()` 四处拼接；
  - `allowedCdn()` 增补 `*.mountaintoys.cn` / `*.bilivideo.net` / `*.acgvideo.com` / `*.hdslb.com`；`chooseStreamUrl()` 优先使用白名单内非 PCDN 的 `backupUrl`（bilivideo 标准 CDN），主地址兜底。
- **自建市场**：新增 `market/index-v3.json`（gcore / testingcf / fastly / raw 均指向 v3；保留 `index-v2.json` 和旧包给旧客户端）；App `/plugin` 默认地址改为 `index-v3.json`；`scripts/build-muse-market.mjs` 支持 `market-overrides/` 覆盖包并保留旧版本文件。
- **App 懒解析队列**：
  - 新增 `OnlinePlaybackController.playProgressive()`：只先解析点击曲目立即起播，随后后台逐首补队列（先之后曲目 append，再之前曲目倒序 prepend 保持原列表顺序）；单曲失败跳过提示；限流仅退避 3s 重试一次，仍失败则停止补队列并提示（当前播放不受影响）。
  - 收藏夹/专辑/歌单（`CollectionDetailViewModel.play`）、喜欢的音乐「播放全部」与预览点歌（`OnlineLibraryViewModel.playLiked`、`OnlineLibraryScreen`）全部改走懒解析。
  - `PlaybackSessionRestorer`：在线曲目只恢复当前曲之后 5 首、之前 2 首（本地曲目全部保留）；`PlatformSession.switchTo` 调 `cancelPending()` 取消后台补队列。
- **登录保留**：`ProviderRegistry.unregister()` / `shutdown()` 不再 `logout()`；仅显式「退出登录」和 `PluginViewModel.uninstall()`（清凭据）会清除。`rhine-compat` 忽略 `Set-Cookie` 空值，避免异常响应清空本地登录态；`.museplugin` 安装器本身不碰凭据。
- **导航守卫**：`MuseApp` 所有页面的 `onBack` 改为 `popFrom(entry)`：只有该 `NavBackStackEntry` 仍是当前 entry 才 `popBackStack()`；退场动画中的旧页面点击无效，不再把 PLAYER 弹出。
- **我的歌单**：移除 `FavoritesPlaylistsScreen` 的「切换平台」按钮与 `onOpenSettings`；移除 `OnlineLibraryScreen` 不支持分支的「去音乐来源切换」按钮；删除未使用的 `PlaylistsNeedOnlineScreen`。
- 限流文案：「音源请求过于频繁（触发风控限流），请等待约 2 分钟后再试，期间不要连续切歌」。

### 18.4 验证

| 项 | 结果 |
|---|---|
| 插件离线 mock（`final-mock.cjs`，无外网） | 通过：签名含全部风控参数且 `w_rid` 覆盖；412 → 旧端点回退成功；Cookie 无重复、宿主 buvid 优先；`mountaintoys.cn` 被接受、主地址为 PCDN 时优先选 `bilivideo` 备用地址 |
| `gradlew test` + `:app:assembleRelease` | 全过（exit 0）；新增 `unregister/register/shutdown 不触发 logout` 单测 |
| 模拟器 v0.1.3 debug：导航 | 切源后 0.5s 返回、0.35s 后点菜单位置 → 留在播放页（第二次点击被丢弃）；再点一次正常打开菜单 |
| 模拟器：我的歌单 | 塞壬唱片收藏页只剩「去发现页听歌」，无「切换平台」 |
| 模拟器：市场 + bilibili 1.9.2 | 加载 `index-v3.json` → 6 个插件；安装 bilibili 1.9.2 → `loaded bilibili 1.9.2`；切到 B 站发现页点歌 → 正常播放（PLAYING，进度 0:08/0:14），无 412/403 |
| 模拟器：懒解析队列 | 塞壬 2 首专辑点第 1 首 → 只发 2 次 `resolvePlayback`（点击曲 + 后台第 2 首，约 0.6s 后串行）；点下一首 → 正常播到第 2 首 |
| 真机（`FMBUDIXSHIPVEU95`）v0.1.2 复现 | 切源后快速返回+点菜单位置 → 只剩背景、UI 无节点、背景 120fps、无 ANR（录屏与现场一致） |
| 真机 v0.1.3：导航/我的歌单 | 快速返回+点菜单位置 → 留在播放页不空白，再次点菜单正常打开；本地音乐收藏页无切换按钮 |
| 真机 v0.1.3：bilibili 1.9.2 + 登录 | 卸载 1.9.4 诊断包 → 市场安装 1.9.2（`loaded bilibili 1.9.2`）→ 扫码登录「已登录 · 羨顔」→「我喜欢的音乐」244 首 → 打开默认收藏夹点歌 → 正常播放（截图 0:09/5:15、`media_session` PLAYING）；无 `dispatch failed` / 412 / 403 / Playback error |
| 真机 v0.1.3：重装不掉登录 | 市场「重新安装」bilibili 1.9.2 → `loaded bilibili 1.9.2`；设置页与「我的歌单」仍为「已登录 · 羨颜」，正在播放的歌曲继续播放、未掉登录 |
| Release APK | **52.23 MB**（54,772,247 B），SHA-256 `3A13ABB1C2F21F9EF2686D23A47BFE4D73A5B351570A0D95AD87AA90AD426C4C`；`CN=MUSE-PRISM` 签名校验通过；`versionCode 4 / 0.1.3` |

> 说明：真机已匿名验证插件播放 + 登录后收藏夹播放成功；P0 风控参数与 P1 旧接口回退由离线 mock 精确断言，真机 412 是否彻底消失以登录态下连续点歌不再报错为准（本次验证未再出现 412）。

### 18.5 发布与备份

- GitHub Release `v0.1.3`（v0.1.2 撤回）；附件 `MUSE-PRISM-v0.1.3.apk`、`SHA256SUMS.txt`。
- 三处备份（桌面 / OneDrive 文档 / D 盘）更新为 v0.1.3 发布物 + 最新 git bundle（含 main 与本地旧历史）。
  - 过程材料：`.build-logs/upstream/REPORT.md`（412 上游调研）、`.build-logs/cookie-flow.md`（Cookie/掉登录/请求链分析）、`market-overrides/README.md`（插件修复说明与补丁）、录屏抽帧与真机截图。

## 19. 阶段十六 v0.2.0：会话恢复、整张歌单播放列表、收藏夹收藏、最近播放闪退、App 内更新与 PRISM 品牌（2026-12-30）

### 19.1 用户反馈与根因

| 反馈 | 根因 | 修复 |
|---|---|---|
| 关闭 App 再打开不能接着播放、要重新挑歌 | 恢复逻辑在启动约 0.5s 就执行，而 Node 插件要 10~20s 才加载完；解析当前在线曲抛 `ProviderError.InvalidArgument: 未知 Provider: bilibili`，被 `runCatching` 静默吞掉，整个会话放弃 → 播放页只剩「未知曲目」。模拟器 logcat 已复现（19:23:46 恢复失败、19:23:55 worker ready；快照 `queueKeys/currentKey/positionMs` 实际保存正常） | 恢复前等音源 READY（最长 60s，插件被卸载/禁用则提前退出等待）；当前曲对网络 / 限流 / 超时 / 5xx 最多重试 3 次；期间显示「正在恢复上次播放…」；当前曲确实不可解析时向附近 5 首 / 前 2 首找可播曲兜底；恢复期间用户新点歌（queueEpoch 变化）立即放弃旧恢复；来源歌单完整 key 顺序 + sourceKind 持久化，恢复后重建窗口并继续前瞻补队列；暂停 / 划掉任务 / 服务销毁时 `SharedPreferences.commit()` 同步落盘 |
| B 站模块点最近播放闪退 | `PlayHistoryRecorder` 现在在暂停 / 播完 / 切歌都会写历史，同一首歌多次出现；`RecentViewModel` 未去重，`RecentScreen` 用 `song.key` 作为 LazyColumn key → `IllegalArgumentException: Key "bilibili:song:447946807" was already used`（真机 crash buffer 已取证） | 最近播放按歌去重（保留最近一次）+ `distinctBy { it.key }`；同时保留历史补记（单曲 / 暂停 / 播完 / 切平台），塞壬等无时长元数据用实际播放时长兜底 |
| 选中歌单后播放列表只有几首 | v0.2.0 的懒解析只在播放器队列放前瞻窗口（点歌时 1 首，恢复时 8 首）；播放列表面板读的是播放器实际队列 | 新增「显示计划」`plan`（整张歌单的 `QueueEntry` 列表，含未解析曲目）+ `planIndex` + `resolvedKeys`：播放列表显示整张歌单；未解析曲目显示「待加载」；点已解析直接跳转，点未解析由 `AppViewModel.onQueuePlayAt` 按来源类型（在线歌单 / 我的收藏）从该位置重新起播并继续懒解析；移除已解析曲目同步更新显示计划与来源歌单；恢复后同样构建完整显示计划 |
| 底栏不对称、太紧凑，随机 / 循环 / 单曲循环为何不放在一起 | 播放列表入口在右上角时底部为「随机、上一首 | 播放、下一首、循环、音量」（左 2 右 3）；挪到底部后 7 个按钮又太挤 | 底栏改为 5 键：「播放列表 · 上一首 | 播放 | 下一首 · 播放模式」（左右各 2）；音量挪到顶栏左侧（顶栏「菜单 · 音量 | 搜索 · 设置」左右各 2）；随机 / 列表循环 / 单曲循环 / 顺序播放合并为一个「播放模式」弹出菜单（`PlayerController.setPlayMode`） |
| 收藏只能点红心，不能选 / 新建收藏夹 | `rhine-compat` 的 `addToPlaylist` 直接抛 UNSUPPORTED；Provider 没有新建歌单接口；插件本身已实现 `/playlist/tracks`、`/playlist/create` 等 mutate 路由 | compat 实现 `addToPlaylist` → `/playlist/tracks`(op=add)、`createPlaylist` → `/playlist/create`（兼容各插件返回形态，必要时回读 userPlaylists 定位）；`MusicProvider.createPlaylist` + `NodeProvider`；播放页新增「收藏到收藏夹」入口，`CollectSheet` 列出当前平台收藏夹，点一个即收藏；独立短弹窗「新建收藏夹」输入名称并同时收藏，避免软键盘遮挡按钮 |
| 平台里点过喜欢的歌回这边红心不亮 | 红心状态只读本机 `FavoritesRepository`；没有读取平台 likedState | compat 新增 `likedState` 适配（`likedState([ids])`）；`MusicProvider.likedState` + `NodeProvider`；`AppViewModel` 在切歌 / 回到前台 / 收藏后查询平台状态并维护 `platformLiked`；`isFavorite = 本机收藏 || 平台已喜欢`；`toggleFavorite` 同时写本机 + 平台 `likeSong` 并按结果提示同步成功 / 失败；B 站任一收藏夹包含即视为已收藏（与插件 likedState 一致） |
| 歌词折成两行后上下两行一起扫 | 卡拉 OK 覆盖层用整块 `clipRect(left=0..cut, height=整行高)` 裁剪，两行同时被揭开 | `KaraokeLine` 使用 `TextLayoutResult` 逐行计算矩形：按行宽分配进度，先扫完第一行再扫第二行；`progress >= 1` 时直接完整绘制 |
| 长句歌词两行 | 同上 | 放大系统字体 1.5 后模拟器实测截图：第一行部分点亮时第二行「遇」仍全灰；随后第一行将扫完而第二行尚未开始（`lyricsE1.png` / `lyricsE3.png`） |
| 需要 App 内检查更新 / 直接更新 | 无更新功能 | 新增 `AppUpdater` + `UpdateViewModel` + `AppUpdateCard`（设置 → 音乐来源底部「应用更新」）：GitHub `/releases/latest` → 版本比较 → 下载 APK 并校验大小与 SHA-256 → FileProvider + 系统安装界面；缺 `REQUEST_INSTALL_PACKAGES` 授权时跳系统授权页，返回后自动继续；GitHub API 不可达回退仓库 `update.json`（jsDelivr / raw） |

### 19.2 主要代码改动

- `app/.../playback/PlaybackSessionRestorer.kt`：重写恢复流程（等插件 READY、重试、邻近兜底、恢复中状态、来源歌单 plan、恢复后前瞻循环、与用户新点歌的 epoch 竞争保护）。
- `core/player/.../PlaybackSessionStore.kt`：新增 `sourceKeys/sourceIndex/sourceKind` 与 `flush()`（commit）；`QueueManager` 新增来源上下文接口、`appendSourceKey/removeSourceKey`、`fromSource` 快照；`PlaybackService.onTaskRemoved/onDestroy`、`PlayerListener` 暂停时落盘。
- `core/player/.../PlayerController.kt`：`PlayerUiState` 新增 `plan/planIndex/resolvedKeys/restoring`；`setQueuePlan/appendPlanEntry/planKeyAt/findQueueIndexByKey`；`onTimelineChanged` 同步队列/索引；`setPlayMode`；`removeQueueItem` 同步 plan 与 source。
- `core/player/.../ui/FullPlayer.kt`、`PlayQueueSheet.kt`：底栏 5 键 + 顶栏音量 + 播放模式弹窗；播放列表按 `plan` 显示整张歌单、待加载标签、未加载不可移除。
- `app/.../ui/AppViewModel.kt`：`playFavorites/playProgressive` 写入完整来源与显示计划；`onQueuePlayAt/onQueueRemoveAt`；平台 liked 状态 `platformLiked/refreshPlatformLiked`；`toggleFavorite` 双向同步与失败提示；`supportsFolderCollect`。
- `app/.../ui/collect/CollectViewModel.kt`、`CollectSheet.kt`：收藏夹列表 / 收藏 / 新建两步弹窗。
- `app/.../update/AppUpdater.kt`、`UpdateViewModel.kt`、`ui/update/AppUpdateCard.kt`：检查 / 下载 / 校验 / 安装 / 权限；版本比较单测 `VersionCompareTest`。
- `app/.../ui/recent/RecentViewModel.kt`、`RecentScreen.kt`：按当前平台过滤 + 去重；最近播放副标题显示当前平台。
- `core/player/.../PlayHistoryRecorder.kt`、`PlayerListener.kt`：历史补记 + 时长兜底（`currentDurationMs`）。
- `core/lyrics/.../LyricsRenderer.kt`：逐行扫光裁剪。
- `scripts/rhine-compat.src.cjs` + 重建 `rhine-compat.cjs`：`addToPlaylist`、`createPlaylist`、`likedState`；上一轮凭据映射保留。
- 图标 / 品牌：`ic_launcher_foreground.xml` 重绘为 PRISM 棱镜分光图标；`app_name` = PRISM；`MenuScreen` 关于卡、插件市场默认文案、权限文案、更新提示同步；`MuseBrand.NAME = "PRISM"`。开屏动画与过渡保持原样。

### 19.3 模拟器验证（`emulator-5554`，v0.2.0 Release）

| 项 | 结果 |
|---|---|
| 会话恢复（原缺陷复现与修复） | 修复前：强杀重开显示「未知曲目」，logcat `restore session failed: 未知 Provider: bilibili`、插件 9s 后才 ready；修复后：6s 时显示「正在恢复上次播放…」，`provider bilibili ready after 13598ms` → `restored 1 items, pos=14887ms` → 回到上次歌曲暂停态 0:14 |
| 来源歌单恢复（塞壬 2 首专辑） | `restored 2 items from playlist(2), index=0, pos=22964ms`；播放列表 2 首、进度与当前曲保持 |
| 来源歌单恢复（网易云 28 首歌单） | 原队列 5 首（前瞻窗口）→ 重启 `restored 8 items from playlist(28), anchor=5, pos=117025ms`；播放列表显示「共 28 首」，未解析项「待加载」；点第 15 首「雨夜曼彻斯特」→ 正常起播并保持 28 首上下文；恢复后连点 5 次下一首，队列从 6 首补到 10 首（`sourceIndex=5`） |
| 播放列表全量 + 底部对称 | `共 28 首`；底栏节点依次为 播放列表 / 上一首 / 播放 / 下一首 / 播放模式；顶栏为 菜单 / 音量 / 搜索 / 设置；播放模式弹窗列出 顺序播放（当前）/ 列表循环 / 单曲循环 / 随机播放 |
| 最近播放（按平台过滤 + 无闪退） | 模拟器塞壬 1 条（`RECENT · 塞壬唱片 · 1`）；真机 B 站 `RECENT · 哔哩哔哩音乐 · 3`，无 crash / 重复 key |
| 播放历史 | 塞壬歌曲（元数据无时长）播放 15.5s 后暂停 → `play_history` 写入 `msr:song:048752 playedMs=15542` |
| 歌词两行逐行扫光 | 系统字体 1.5、网易云《回不去的夏天》「在遥远的之后我们会在哪里相遇」折两行：`lyricsE1.png` 第一行部分点亮、第二行全灰；`lyricsE3.png` 第一行接近扫完、第二行仍未开始 |
| 收藏夹弹层（未登录路径） | 网易云未登录 → 弹层显示「请先登录「网易云音乐」后再收藏」；点「新建收藏夹」打开短弹窗，软键盘弹出时输入框与「新建并收藏 / 取消」仍在可见区域；点新建 → 显示「请先登录「网易云音乐」后再收藏」，不崩溃 |
| 新图标 / 应用名 | 桌面截图出现新 PRISM 棱镜分光图标；`aapt2 dump badging` → `application-label:'PRISM'`、`versionCode='5' versionName='0.2.0'` |

### 19.4 真机验证（`FMBUDIXSHIPVEU95`，v0.1.3 → 覆盖安装 v0.2.0）

| 项 | 结果 |
|---|---|
| 覆盖安装 & 数据保留 | `install -r` 成功；`versionName=0.2.0`；B 站仍「已登录 · 羨顔」；网易云 / B 站插件通过市场从 2.1.9 → 2.1.10、1.9.2 → 1.9.3，登录保持 |
| 会话恢复 | v0.2.0 真机日志：`provider bilibili ready after 466ms` → `restored 3 items from playlist(3), pos=107350ms`，播放页直接显示上次歌曲/歌单（不再未知曲目）；后续多次重启均恢复成功 |
| 最近播放闪退 | 修复前 crash buffer：`IllegalArgumentException: Key "bilibili:song:447946807" was already used`（20:19:59）；修复后 B 站菜单 → 最近播放正常打开，`RECENT · 哔哩哔哩音乐 · 3`，无崩溃日志 |
| 收藏到收藏夹（写入 E2E） | 打开「收藏到收藏夹」列出默认收藏夹 244 首 / 攻略 1 首 / 区 4 首 / 1 3 首；点「默认收藏夹」→ 弹层关闭；重开弹层显示默认收藏夹 **245 首**（新增成功）；随后继续测试新建弹窗时手机锁屏，未再操作 |
| 播放其它收藏夹歌曲 | 收藏夹「区」第一首（Supuber / 枪声音乐）点击后正常起播；此前 v0.2.0 恢复的收藏夹「1」歌曲也能正常播放；未再出现整列卡住（单首失败会跳过并提示；具体受限视频需在未锁屏时继续逐首确认） |

### 19.5 构建、插件与发布

- 六个修复版插件与 `market/index-v4.json` 校验一致：msr 1.0.1（`3be53059…`）、netease 2.1.10（`e7a9cedf…`）、qq 2.1.1（`365faad8…`）、kugou 2.1.2（`1228ea1f…`）、bodian 0.1.9（`6990ea7d…`）、bilibili 1.9.3（`38267e45…`）、rymusic 0.5.4（`17db6e4b…`）。
- 离线验证：`test-compat-playlist.cjs`（`addToPlaylist` 逐首映射 `/playlist/tracks` add、`createPlaylist` 映射 `/playlist/create` 并回传 Playlist）、`test-compat-likedstate.cjs`（`likedState` 映射与返回 map）均 PASS；`VersionCompareTest` 5 组版本比较 PASS；`gradlew test` 全过。
- Release APK：**52.30 MB**（54,839,211 B），SHA-256 `A42C8EDAA95754D166C398A985966697392A83CE2B0EBC09B577D59E1299072D`；签名证书 `CN=MUSE-PRISM`（SHA-256 `fd7963ac…`，沿用旧证书保证覆盖升级）；`versionCode 5 / versionName 0.2.0`；仅 arm64-v8a。
- 发布资产：`PRISM-v0.2.0.apk`、`SHA256SUMS.txt`；`update.json` 写入版本 / 下载地址 / 大小 / SHA-256，App 内更新可读取。旧 Release v0.1.3 撤回，仅保留最新版。

### 19.6 未验证 / 已知限制

- 真机锁屏（PIN）后未继续操作：① 新建收藏夹成功路径的端到端（B 站 `/x/v3/fav/folder/add` 已由离线 mock + 插件代码确认，UI 未登录失败路径已验证，实际建文件夹 + 收藏只验证到「添加收藏夹」成功，未完成真机新建）；② 其余平台（网易云 / QQ / 酷狗 / 波点）登录态下的收藏夹写入 / 新建、平台喜欢状态点亮未逐一真机实测（共用同一 Rhine mutate 契约，离线 mock 已覆盖映射；QQ/酷狗/波点在真机未安装登录）。
- B 站部分收藏夹里个别视频本身可能受限（失效 / 付费 / 地区 / 非音乐稿件）：现在会明确提示或跳过，不会卡住整列；若用户遇到具体歌曲仍失败，需要该歌的报错信息进一步判断是否插件 CDN/风控问题。
- 播放列表的「下一首」标注按显示计划计算；若计划中某首在后台解析失败被跳过，实际下一首可能与标注差一位（当前曲播放不受影响）。
  - App 内更新 E2E（旧版本 → 检查更新 → 下载 → 系统安装）在发布后于模拟器用低版本测试包验证；真机未重复走安装确认（避免干扰手机使用）。
  - 开屏动画与过渡按用户要求保持原样，仍使用原 MUSE PRISM 光环字标；应用名 / 桌面图标 / 界面品牌已改为 PRISM。

---

## 20. 阶段十七 v0.2.1：B 站分 P 视频修复、App 内更新 E2E 与全音源复测（2026-12-30）

> 本节同时补充 / 修正 §19 中当时未完成的项：新建收藏夹真机成功路径（MUSETest3）、App 内更新全流程 E2E、网易云 / 酷狗 / 波点未登录收藏提示、QQ / 酷狗 / 波点 / 塞壬跨音源复测。收藏弹层平台文案与波点空列表提示的补丁见 §21（v0.2.2）。

### 20.1 用户反馈与根因

| 反馈 | 根因 | 修复 |
|---|---|---|
| 「哔哩哔哩有分P的长视频就不行啊，播放不起来，他只会播放第一P」 | `bilibili 1.9.3` 的 `playback()` 固定取 `data.pages[0].cid`；收藏夹 / 我喜欢的音乐又把一个多 P 视频当成一首歌（`trackFromFav` 只生成一个 track），所以多 P 视频永远只播 P1。真机「攻略」收藏夹视频 `aid=490374474 / BV1pN411q7wH`，`view` 返回 30 个 `pages`、总时长 15647s（P1 仅 41s），旧版只播 41s 的 P1 | `bilibili 1.9.4`：收藏夹 / 我喜欢的音乐按收藏接口自带的 `page`（分 P 数，不额外请求 view）展开为 P1..Pn。P1 沿用 `aid`，P2+ 用 `aid_pN`（不含冒号）；播放按 `pages[p-1].cid`；收藏夹详情曲目数按展开后数量；歌词 / 红心 / 收藏 / 加入收藏夹按原视频 aid 处理；上限 100 P |
| 真机收藏夹「新建」弹窗键盘挡住按钮 | 居中固定位置的 BaDialog 不随 IME 上移 | 自绘 `Dialog(decorFitsSystemWindows=false)` + `fillMaxSize().imePadding()`，整张卡随键盘上移、按钮可见；IME 完成键也可提交（`CollectSheet.kt` 的 `CreateFolderDialog`） |

### 20.2 插件、市场与构建

- 新插件包 `market-overrides/bilibili-1.9.4.museplugin`：**35,847 B**，SHA-256 `35205d565df1c211b9ba23abce6d0090454857740710adfcd6813f1215fd458a`；包内 `plugin.cjs` 114,804 B（SHA-256 `879b5ea3…`），`node --check` 通过；入口版本 1.9.4 写入 manifest；补丁 `market-overrides/bilibili-1.9.4-multipart.patch`（9,425 B，相对 1.9.3 的增量）；生成脚本 `.build-logs/apply-bilibili-194.py` 可重建。
- 分 P 实现要点：`PART_SEP='_p'`、`MAX_PARTS=100`、`partBaseId/partNumber/partVideoId/expandPartTracks`；收藏夹 / `likedSongs` 按 `media.page` 展开（P2+ `duration=0`、标题加 ` · Pn`）；`favoriteDetail` 的 `entity.trackCount` 用展开后的曲目数；`playback` 按 `rawPartId` 选 `pages[page-1].cid`；`likedState` / `/like` / `/playlist/tracks` 用 `partBaseId`；`lyrics` 选对应 P 的 cid；`mv/mvVersions/wiki/detail/songs` 容忍 `_pN` 后缀。
- 市场：`scripts/build-muse-market.mjs` `INDEX_VERSION 4 → 5`；`PluginMarket.kt` 默认 / 镜像地址改为 `index-v5.json`。重建后 `market/index-v5.json` 校验全部 MATCH：msr 1.0.1（6,918 B / `3be53059…`）、netease 2.1.10（3,198,253 B / `e7a9cedf…`）、qq 2.1.1（715,349 B / `365faad8…`）、kugou 2.1.2（317,015 B / `1228ea1f…`）、bodian 0.1.9（30,120 B / `6990ea7d…`）、bilibili 1.9.4（35,847 B / `35205d56…`）、rymusic 0.5.4（558,276 B / `17db6e4b…`）。旧 `index-v4.json` 与 bilibili 1.9.3 包保留给旧客户端；旧 `bilibili-1.9.3.museplugin` 已从 `market-overrides/` 移除。
- 线上验证：raw / gcore 的 `index-v5.json` 均可读且为 7 个插件（bilibili@1.9.4）；`update.json` 与 Release 资产对齐。
- 文档：README / CHANGELOG / THIRD_PARTY_NOTICES / `docs/MUSE_THIRD_PARTY_AUDIT.md` / `market-overrides/README.md` 同步到 1.9.4、index-v5、0.2.1。
- 构建：`gradlew test :app:assembleRelease` 全过；v0.2.1 APK **54,839,211 B**，SHA-256 `C036807407896DC25BFC757E2FBE73C0813714656C65E2CDCFC1AE2AF41BB4D2`，`versionCode 6 / versionName 0.2.1`，`CN=MUSE-PRISM` 签名（证书 SHA-256 `fd7963ac…`）。

### 20.3 真机验证（`FMBUDIXSHIPVEU95`，v0.2.1 → v0.2.2）

| 项 | 结果 |
|---|---|
| 攻略收藏夹分 P 展开 | 「我的歌单」里攻略卡片 `B 站收藏夹 · 1 首`（按原视频数）→ 详情显示 **30 首 / TRACKS · 30**，曲目为 `… · P1`、`… · P2`、`… · P3`…；P1 时长显示总时长 `260:47`、P2+ 显示无时长占位（已知限制，见 §20.6） |
| 按所选 P 播放 | 点 P2 → `media_session: state=PLAYING(3), position=9018ms, buffered=61546ms`，`description=【原神宝箱全收集】… · P2`；随后点 P1 → `0:14 / 0:40`（实际按 P1 cid 的 41s），`description=… · P1`，第 2 次恢复后仍可播（日志 `loaded bilibili 1.9.4`，`restored 1 items from playlist(1), index=0, anchor=0, pos=40156ms`） |
| 新建收藏夹（真机成功路径） | 自绘 `imePadding` 弹窗输入 `MUSETest3` 时，软键盘弹出后按钮仍在可见区（y=936–992）；点「新建并收藏」→ 弹层关闭；重开弹层出现 `MUSETest3 / B 站收藏夹 · 1 首`，重开我的歌单也显示 `MUSETest3 · 1 首`，说明 `createPlaylist + addToPlaylist` 真机成功 |
| 收藏夹列表与写入 | 默认收藏夹 244 → 点收藏 → 重开 **245 首**（写入成功）；列表：默认收藏夹 245、MUSETest3 1、攻略 1、区 4、1 3（v0.2.2 复测仍为 245/1/1/4/3） |
| 其它收藏夹播放 | 「1」3 首：恢复播放正常；「区」第 1 首（枪声音乐）正常起播；「攻略」长视频 P1/P2 正常播放；未再出现整列卡住；个别受限视频会提示 / 跳过 |
| 红心与平台喜欢 | 播放《破晓》/《为什么知道我喜欢你后就不跟我说话了》时按钮 content-desc 为「取消收藏」（B 站任一收藏夹包含即 subscribed）；点红心本机 + 平台同步（B 站 `likedState` 语义：取消只删默认收藏夹） |
| 收藏弹层平台文案（v0.2.2） | 播放攻略 P1 时打开：`哔哩哔哩音乐 · 收藏会同步到平台账号（B 站即收藏夹）`，收藏夹列表正常。切换到网易云：`网易云音乐 · 收藏会同步到平台账号（平台自建歌单）`；波点（模拟器）：`波点音乐 · 收藏会同步到平台账号（平台自建歌单）` |
| 登录态保留 | 覆盖安装 v0.2.1 / v0.2.2 后 B 站仍「已登录 · 羨顔」，bilibili 1.9.4；真机账户测试痕迹：默认收藏夹新增《破晓》1 首、新建 `MUSETest3`（1 首，《为什么知道我喜欢你后就不跟我说话了》）——可在 B 站 App 删除 |

### 20.4 模拟器 App 内更新 E2E（`emulator-5554`，v0.2.0 → v0.2.1）

| 步骤 | 结果 |
|---|---|
| 准备 | 模拟器装 v0.2.0（versionCode 5）；直连 GitHub 下载约 10–20 KB/s（2 分钟仅 1 MB）。给模拟器设 `settings put global http_proxy 10.0.2.2:7890`（宿主机代理 127.0.0.1:7890，实测 ~8.8 MB/s），强杀重启 App 让现有连接走代理 |
| 检查更新 | 设置 → 应用更新：「当前 v0.2.0」→ 检查更新 → `发现新版本 v0.2.1` + Release notes |
| 下载与授权 | 点「下载并安装」→ 秒级下载并校验 → 自动跳系统「允许安装未知应用」（页面显示 PRISM 0.2.0）→ 点开关 `Allow from this source`（`appops: REQUEST_INSTALL_PACKAGES: allow`）→ 返回 App → 自动拉起系统安装器 `Do you want to update this app?` |
| 安装结果 | 点「Update」→ `App installed.`；`dumpsys package` → `versionCode=6 / versionName=0.2.1`；「Open」进入 App |
| 数据保留 | 6 个插件加载（bilibili 1.9.3、bodian 0.1.9、kugou 2.1.2、msr 1.0.1、netease 2.1.10、qq 2.1.1）；网易云会话恢复 `restored 3 items from playlist(28), index=2, anchor=27, pos=127585ms`；当前曲《无法拥有的人要好好道别》与进度保留 |
| 更新卡片 | 再点检查更新 → `当前 v0.2.1`、`已是最新 / 当前已是最新版本 v0.2.1` |
| 插件市场更新 | 模拟器市场加载 `index-v5.json`（已载 6 个插件）→ bilibili 卡片出现「更新」（已安装 1.9.3 / 市场 1.9.4）→ 点击更新 → 安装列表显示 `bilibili / 1.9.4`，日志 `loaded bilibili 1.9.4`；市场刷新后为 index-v5 |
| v0.2.2 | 两台设备 v0.2.2 用 `adb install -r` 安装（versionCode 7 / versionName 0.2.2）；v0.2.2 未重复走 App 内更新 E2E（与 v0.2.1 同一机制，Release + raw `update.json` 已核对；v0.2.2 的检查更新在 v0.2.1 上已验证可用） |

### 20.5 跨音源复测（v0.2.1 / v0.2.2）

测试目标：同一套 App 级修复（整张歌单播放列表、红心 / 收藏、最近播放按平台过滤、会话恢复、未登录提示）在其它音源模块对齐。测试账号均未登录（仅 B 站真机已登录），因此登录态写入类仅 B 站 + 离线 mock 验证。

| 模块 | 设备 / 版本 | 结果 |
|---|---|---|
| 网易云音乐 | 模拟器（§19，v0.2.0）+ 真机 v0.2.1/v0.2.2 | 发现页 7 个栏目；推荐歌单《耳机里的乐队…》28 首 → 播放全部 → `PLAYING《世界的理想》` → 自动续播《美好的事可不可以發生在我身上》；播放列表 **共 28 首**；最近播放 `RECENT · 网易云音乐 · 2`（只显示网易云）；未登录部分曲目为 30 秒试听（《永远都会在》总时长显示 0:30，播完自动下一首，属平台限制）；红心点击写本机并提示平台同步失败（平台 likeSong 要求登录）；收藏弹层 v0.2.2 显示「（平台自建歌单）」+「请先登录「网易云音乐」后再收藏」；未登录 likedState 返回 400 仅记录日志不影响播放 |
| QQ 音乐 | 模拟器 v0.2.1 | 搜索 `believer` 返回 50 首（Believer / Imagine Dragons 等）；点播 → 明确报错「QQ 当前未登录，请用 QQ 或微信扫码登录后重试」；QQ 匿名不能播放，故歌单 / 最近 / 红心 / 恢复不适用（平台要求 QQ/微信扫码登录） |
| 酷狗音乐 | 模拟器 v0.2.1 | 搜索 50 首；热门曲目（Believer 前两条等）匿名提示「酷狗未返回可播放地址：可能需要登录账号或开通 VIP 会员，或该歌曲暂无版权」；第 3 首 One Voice Children's Choir《Believer》正常起播（`PLAYING`，3:30）；八音盒歌单《嘘，龙猫睡着了》正常起播；收藏夹歌单《欧美抖腿系列》详情 109 首；八音盒歌单 29 首 → **共 29 首**（已解析 4 + 待加载）；红心：本机收藏点亮，平台 likeSong 401「请先登录酷狗音乐」→ 同步失败提示；收藏弹层显示「请先登录「酷狗音乐」后再收藏」，新建提交返回 401 且弹窗内展示同一提示；发现页每日推荐 401 有错误提示；最近播放 `RECENT · 酷狗音乐 · 1`；重启日志 `restored 1 items from queue(1), index=0, anchor=0, pos=148487ms`，点播放继续 `PLAYING pos=154647ms` |
| 波点音乐 | 模拟器 v0.2.1 → v0.2.2 | 搜索 `believer` 30 首，前两条需 VIP（「这首歌需要登录或开通 VIP 会员后播放」）；改搜 `piano` 第 1 首《Piano》nøave 正常起播（`PLAYING`，3:14）；发现「潮趣日推」30 首 → 播放全部《小半》陈粒起播；播放列表 **共 30 首**；最近播放 `RECENT · 波点音乐 · 1`；重启 `restored 1 items from queue(1), index=0, pos=55048ms`；红心本机收藏 + likeSong「请先登录波点音乐」提示；v0.2.1 发现未登录收藏弹层误显示「还没有收藏夹」→ v0.2.2 修复为「请先登录「波点音乐」后再收藏」 |
| 塞壬唱片 | 模拟器 v0.2.1 | 发现页「最新专辑 / 全部专辑」；专辑《December Will Shine》2 首 → 播放全部起播（`PLAYING`，3:45）；播放列表 **共 2 首**；最近播放 `RECENT · 塞壬唱片 · 1`；重启 `restored 2 items from playlist(2), index=0, anchor=0, pos=31500ms`；无「收藏到收藏夹」入口（该平台不支持收藏夹，符合预期） |
| 哔哩哔哩音乐 | 真机登录态 | 见 §20.3：30 P 展开、P1/P2 播放、播放列表、收藏夹新建 / 加入、红心、恢复均通过 |

### 20.6 已知限制与测试痕迹

- B 站分 P：`P1` 在列表的时长仍是收藏接口给的原视频总时长（攻略显示 260:47），P2+ 显示 `--:--`；播放页按实际音频时长显示（P1 0:41）。搜索结果中的多 P 视频仍以 P1 进入（可收藏后在收藏夹选 P）。上限 100 P。未为分 P 额外请求 view（避免加重风控）。
- B 站 `likedState` 语义：任一收藏夹包含即视为已喜欢；点红心取消时只删默认收藏夹（已知小语义差异）。B 站收藏夹里个别视频可能受限：明确提示或跳过。
- 未登录限制（平台行为，不是 App 缺陷）：QQ 匿名不能播；酷狗匿名仅部分曲目可播（审计约 61%），VIP 曲目提示需登录 / 会员；波点部分曲目要求登录 / VIP；网易云未登录部分曲目仅 30 秒试听；网易云未登录 likedState 400。App 均有提示或正常回退。
- 登录态收藏夹写入 / 新建：仅 B 站真机 E2E 通过（新建 MUSETest3 + 加入默认收藏夹）；网易云 / QQ / 酷狗 / 波点登录态路径共用同一 Rhine mutate 契约，离线 mock 覆盖映射，但未在真机登录态复测。未登录失败路径均已验证（酷狗 401、波点 / 网易云提示、B 站已登录）。
- 酷狗「播放全部」遇到第一首就是 VIP 时按设计不静默跳歌（用户点击的那首播不了会明确提示 VIP / 登录）；可点歌单里其他可播曲目，播放列表仍显示整张。测试的《欧美抖腿系列》第一首及第 12 首均不可匿名播。
- App 内更新 E2E 在模拟器由 v0.2.0 → v0.2.1 走通；v0.2.2 用 `adb install -r` 验证，未再走一次 App 内更新。发布时观察到 gcore/jsDelivr 的 `update.json` 缓存仍指向旧版（0.2.0），raw 与 GitHub API 已经是 0.2.2；App 检查更新优先 GitHub API，失败才回退清单镜像。若遇镜像缓存延迟，稍后重试或手动下载。
- 手机 B 站测试痕迹：默认收藏夹新增《破晓》1 首、新建收藏夹 `MUSETest3`（1 首）；可在 B 站 App 删除。未修改其他收藏夹。
- 开屏动画与过渡保持原样（仍为 MUSE PRISM 光环字标）；应用名 / 图标 / 界面品牌为 PRISM。

## 21. 阶段十八 v0.2.2：收藏弹层平台文案与未登录提示（2026-12-30）

### 21.1 用户反馈

> 「为什么在别的平台的收藏到收藏夹里面会显示 B 站即收藏夹」/「我说的 B 站即收藏夹，指的是为什么每个平台点开收藏后都会有这些字」

根因：`CollectSheet` 副标题是 v0.2.0 写死的固定字符串 `"${platformName} · 收藏会同步到平台账号（B 站即收藏夹）"`，对所有音源都显示「B 站即收藏夹」。同时跨模块复测发现波点未登录时 `userPlaylists` 返回空列表而非报错，弹层落入「还没有收藏夹」分支，误导用户。

### 21.2 修复

- `CollectUiState` 新增 `platformId`；`CollectSheet` 副标题按音源拼接：`platformId == "bilibili"` → 「（B 站即收藏夹）」，其它（网易云 / QQ / 酷狗 / 波点）→ 「（平台自建歌单）」。
- `CollectViewModel.open()`：`userPlaylists()` 返回空且无 notice 时，再调用 `provider.isLoggedIn()`；未登录则 `error = "请先登录「${platformName}」后再收藏"`；登录了确实没有收藏夹才显示「还没有收藏夹」。
- 版本 `0.2.2` / `versionCode 7`；其余代码同 v0.2.1。

### 21.3 验证（v0.2.2，versionCode 7）

| 设备 | 项 | 结果 |
|---|---|---|
| 模拟器 | 波点未登录收藏弹层 | `波点音乐 · 收藏会同步到平台账号（平台自建歌单）`；`请先登录「波点音乐」后再收藏`（`.build-logs/emu-b26.xml`）；此前 v0.2.1 为「还没有收藏夹」 |
| 真机 | 网易云未登录收藏弹层 | `网易云音乐 · 收藏会同步到平台账号（平台自建歌单）`；`请先登录「网易云音乐」后再收藏`（`.build-logs/phone-col4.png`） |
| 真机 | B 站登录态收藏弹层 | `哔哩哔哩音乐 · 收藏会同步到平台账号（B 站即收藏夹）`；收藏夹列表默认 245 / MUSETest3 1 / 攻略 1 / 区 4 / 1 3（`.build-logs/phone-col5.xml`）；同时攻略 P1 正常播放（0:14 / 0:40，`.build-logs/phone-b5.png`） |
| 真机 / 模拟器 | 安装与版本 | `adb install -r` 成功；`versionName=0.2.2 / versionCode 7`；手机 B 站登录保留、插件 bilibili 1.9.4；模拟器 6 插件（bilibili 1.9.4）保留 |

### 21.4 构建、发布与备份

- `gradlew test :app:assembleRelease` 全过；APK **54,839,211 B**，SHA-256 `B81BE304A85C11568BE574A62667B5984EC03B94186429D003C0205DA7E1A8AF`；`CN=MUSE-PRISM`（证书 SHA-256 `fd7963ac…`）；`versionCode 7 / 0.2.2`。
- 发布提交：`839e45b fix: v0.2.2——收藏弹层按平台显示文案；波点/QQ 未登录补登录提示`（代码 + update.json + CHANGELOG）。
- Release：<https://github.com/xianxianawa/MUSE-PRISM/releases/tag/v0.2.2>（Latest）；资产 `PRISM-v0.2.2.apk`（54,839,211 B / digest `sha256:b81be304…`）、`SHA256SUMS.txt`；v0.2.1 已撤回（只保留最新）；`v0.2.1` 的提交与插件仍保留在 git 历史与 `market/index-v5.json`。
- `update.json` 已更新为 0.2.2 / v0.2.2 / `PRISM-v0.2.2.apk` / size 54839211 / sha `b81be304…`；GitHub raw 已核对为 0.2.2；Release 资产 HEAD 200、长度一致。
- 三处备份（桌面 `MUSE-PRISM-全部备份-20261230` + zip、`OneDrive\文档\MUSE-PRISM-备份`、`D:\MUSE-PRISM-备份`）更新为 v0.2.2：APK / mapping / release notes / SHA256SUMS、最新 git bundle（main + master 完整历史）、v0.2.2 文档（含本审计）、六个插件修复包与补丁、关键验证截图；详见各备份内 `备份说明.txt` 与 `SHA256SUMS-备份.txt`。

## 22. 目标收尾复验：v0.2.2 全新安装流程与「加入播放列表」待播队列（2026-12-30）

> 本节为阶段目标（下一版本：审计加固其它在线音源与全新安装流程、播放页待播队列 / 加入队列、真机 / 模拟器 / 市场验证、发布 APK 与文档 / 三处备份）的最终证据。功能在 v0.1.2–v0.2.2 中完成；为确保**最终发布包本身**可用，在模拟器用发布包 APK 补做了全新安装与队列加入复验。

### 22.1 全新安装流程（模拟器 `emulator-5554`，发布包 `PRISM-v0.2.2.apk`）

| 项 | 结果 |
|---|---|
| 卸载后全新安装 | `adb uninstall com.muse.android` → 安装 `MUSE-release/PRISM-v0.2.2.apk`；`versionName=0.2.2 / versionCode=7` |
| 首启权限与空状态 | 依次弹出系统通知权限、音频读取权限；主界面「未知曲目」；日志 `worker ready: {"node":"v18.20.4","hostApi":"2.0","plugins":[]}`、`ready; plugins: (none)`，**无任何自动安装** |
| 音乐来源 | `PLATFORMS / 1`，仅「本地音乐」；应用更新卡片显示「当前 v0.2.2」 |
| 插件市场 | 默认地址 `https://gcore.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/market/index-v5.json`；`已载 6 个插件`；市场版本 msr 1.0.1、netease 2.1.10、qq 2.1.1、kugou 2.1.2、bodian 0.1.9、bilibili 1.9.4；初始 `INSTALLED / 0` |
| 按需安装 msr | 点塞壬唱片「安装」→ 卡片显示 `已安装 1.0.1` / `重新安装`；日志 `loaded msr 1.0.1` |
| 按需安装 bilibili | 滚动到 bilibili 点「安装」→ `重新安装`，列表 `INSTALLED / 2` 且 `bilibili / 1.9.4`；日志 `loaded bilibili 1.9.4`；音乐来源变为 `PLATFORMS / 3`（本地音乐 + 塞壬唱片 + 哔哩哔哩音乐） |
| 结论 | 最终 Release 包首次安装只有本地音乐；从市场按需安装得到的是加固后的当前版本（index-v5 / bilibili 1.9.4），不是旧版；无预装、无自动安装。对应 v0.1.2 的 debug 验证见 §17.2 |

证据：`.build-logs/fresh1.xml`–`fresh13.xml`、`fresh-sources.png`、`fresh-market.png`（保留在构建日志；关键项已同步到备份 06-验证证据）。

### 22.2 「加入播放列表」与播放页待播队列

| 步骤 | 结果 |
|---|---|
| 空队列加入第 1 首 | 全新安装 + msr 环境，专辑《December Will Shine》（2 首）第 1 首行尾「加入播放列表」→ 直接起播：`media_session state=PLAYING(3)`，`metadata December Will Shine, 塞壬唱片-MSR`；自动进入播放页（`.build-logs/qadd1.xml`） |
| 队列非空加入第 2 首 | 返回专辑点第 2 首行尾「加入播放列表」→ 解析后追加成功（无错误日志，原曲继续播放）；返回播放页打开底栏「播放列表」面板：**共 2 首**，第 1 首标「正在播放」、第 2 首《December Will Shine (Instrumental)》标「下一首」并带移除按钮（`.build-logs/qadd11.xml` / `qadd11.png`） |
| 实现 | `OnlinePlaybackController.addToQueue()`：空队列直接 `playQueue` 起播；非空则 `resolveItem → appendToQueue → queueManager.appendSourceKey → appendPlanEntry`；各列表行尾「加入播放列表」入口覆盖搜索结果 / 收藏夹 / 专辑 / 歌单 / 发现 / 我的收藏；播放页底栏播放列表按钮打开 `PlayQueueSheet`（整张显示计划，未解析项「待加载」，点未解析按来源从该位置起播，已解析可移除） |

### 22.3 目标完成核对

| 目标项 | 完成证据 |
|---|---|
| 审计并加固其余在线音源（412/403 请求风暴、掉登录、限流等） | 审计报告 `docs/plugin-audit/REPORT-kugou-bodian-msr.md`、`REPORT-netease-qq.md`；修复版 kugou 2.1.2 / bodian 0.1.9 / msr 1.0.1 / netease 2.1.10 / qq 2.1.1 / bilibili 1.9.4 已进入市场 index-v5；懒解析队列 / 不整列并发（§18）、插件重装不掉登录（§18）、bilibili 风控参数与 CDN 修复（§18）、bilibili 分 P（§20） |
| 全新安装流程 | §17.2（v0.1.2 debug）+ 本节 22.1（最终 v0.2.2 Release 包，index-v5 按需安装） |
| 导航问题 | §18（切源后返回 + 菜单空白：导航 pop 守卫）；v0.2.x 复测未见回归 |
| 播放页 / 歌词界面的简洁播放列表（待播队列）与加入队列 | 本节 22.2；§20 跨模块复测中网易云 / 酷狗 / 波点 / 塞壬均验证了「共 N 首」整张歌单的播放列表面板 |
| 真机 / 模拟器 / 市场验证 | §20.3 真机、§20.4 模拟器 App 内更新、§20.5 六音源、§21.3 v0.2.2 弹层文案；本节市场全新安装验证 |
| 发布 APK、更新文档与三处备份 | Release v0.2.2（Latest）、update.json 0.2.2、README / CHANGELOG / THIRD_PARTY / 审计 §20–§22、market-overrides README；桌面 / OneDrive / D 盘备份（§21.4，含本节后的文档与证据同步） |

结论：该阶段目标已达成，最终对外版本为 **PRISM v0.2.2**；后续新反馈另开版本处理。

## 23. 阶段十九 v0.2.3：修复 QQ 音乐市场安装「安装包大小不符」（CDN 旧缓存）（2026-12-30）

### 23.1 用户反馈与现场

用户发来手机截图：「朋友 QQ 音乐下载不了」。插件市场 QQ 音乐卡片（市场版本 2.1.1）报：

> 安装包大小不符（期望 715349，实际 715307）

底部 toast 同样显示「安装失败：安装包大小不符（期望 715349，实际 715307）」。用户截图保存在 `.build-logs/qq-before-error.jpg`。

### 23.2 根因定位

- 本地 `index-v4.json` / `index-v5.json` / `index-v6` 中 QQ 2.1.1 的 `package` 都是 `size=715349`、`sha256=365faad8…`；本地 `market/packages/qq-2.1.1.museplugin` 也是 715349 B。
- git 历史：`f1b9111` 的 `qq-2.1.1.museplugin` 为 **715,307 B**；`f8d15ff`（v0.2.0）改成 **715,349 B**，但文件名仍是 `qq-2.1.1.museplugin`。旧字节被 jsDelivr gcore 节点长期缓存。
- 四镜像实测（`index-v5` 7 个包逐一比对 size/sha256）：

| 插件 | raw | gcore | testingcf | fastly |
|---|---|---|---|---|
| qq 2.1.1 | OK | **BAD（715307 / `0f552689…`）** | OK | OK |
| 其余 6 个 | OK | OK | OK | OK |

  即：索引（715349）来自任一镜像都是新的，但安装包从 gcore 下载会拿到旧字节 715307 → `downloadToFile` 尺寸校验失败；这正是截图中的 42 字节差值来源。旧版 v0.2.2 App 默认市场走 gcore，因此中招。
- 尝试 `https://purge.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/market/packages/qq-2.1.1.museplugin` 与 `index-v5/v4.json`：purge 返回 finished（CF/FY 为 true），但稍后 gcore / testingcf / fastly 仍返回旧包 / 旧索引，**不能依赖 purge**。

### 23.3 修复

1. **包文件名带内容哈希（根治 CDN 同名旧缓存）**：`scripts/build-muse-market.mjs` 新增 `pkgFileName(id, version, buf) = <id>-<version>-<sha8>.museplugin`；`INDEX_VERSION = 6`。新索引 `index-v6.json` 的 7 个包均为全新 URL：
   - msr 1.0.1 `msr-1.0.1-3be53059.museplugin`
   - netease 2.1.10 `netease-2.1.10-e7a9cedf.museplugin`
   - qq 2.1.1 `qq-2.1.1-365faad8.museplugin`
   - kugou 2.1.2 `kugou-2.1.2-1228ea1f.museplugin`
   - bodian 0.1.9 `bodian-0.1.9-6990ea7d.museplugin`
   - bilibili 1.9.4 `bilibili-1.9.4-35205d56.museplugin`
   - rymusic 0.5.4 `rymusic-0.5.4-17db6e4b.museplugin`
   旧无后缀包全部保留（旧 index-v2..v5 仍可读）；脚本结束时自动清理「被覆盖的上游版本」留下、当前索引不引用的哈希包（bilibili 1.9.1 / bodian 0.1.8 / kugou 2.1.1 / netease 2.1.9 / qq 2.1.0 的哈希副本）。
2. **修补旧索引**：`index-v4.json` 与 `index-v5.json` 里 QQ 的 `package.url` 从 `packages/qq-2.1.1.museplugin` 改为 `packages/qq-2.1.1-365faad8.museplugin`（size/sha 不变）；旧版 App 刷新市场后能拿到新 URL（但 CDN 对旧索引本身的缓存可能滞后，见 §23.6）。
3. **App 下载自动换镜像**：`PluginMarket`：
   - `DEFAULT_INDEX_URL` / `MIRROR_INDEX_URLS` 改为 `index-v6.json`。
   - 新增 `packageBaseCandidates(currentBase, customMarket)`：默认市场按「当前镜像 → 其余 jsDelivr 节点 / GitHub raw」给出候选基址；自定义市场与 `file://` 只按给定基址。
   - `installFromPackage()` 对候选 URL 依次下载；size 不符、sha256 不符或网络失败时换下一个镜像重试；一旦字节通过校验、安装器拒绝则不再换源（避免重复下载同样的坏包）。
   - `PluginMarketTest` 新增 4 项：默认 gcore 基址候选顺序、当前 raw 基址优先 raw、自定义市场不回落默认镜像、`file://` 不换源；`PluginMarketTest` 共 7 项全过。
4. 版本 `0.2.3` / `versionCode 8`；README / CHANGELOG / 第三方审计 / `market-overrides/README.md` / 市场 README 同步到 index-v6 与哈希包名。

### 23.4 验证

| 项 | 结果 |
|---|---|
| 单元测试 | `gradlew test` 退出 0；`PluginMarketTest` 7 tests / 0 failures / 0 errors（新增 4 项镜像候选测试全部通过） |
| 线上 index-v6 | raw / gcore / testingcf / fastly 四镜像均返回 7 个插件，QQ 地址为 `packages/qq-2.1.1-365faad8.museplugin`、size 715349、sha `365faad8…` |
| 线上哈希 QQ 包（gcore） | 实测 715,349 B / `365faad8f2d0…`（新 URL 不受旧缓存影响） |
| 旧索引 index-v5 | raw 已更新为哈希 URL；gcore / testingcf / fastly 仍返回缓存中的旧 `qq-2.1.1.museplugin` URL（purge 未刷新）；故旧版 App 需更新或改市场地址 |
| 模拟器（v0.2.3） | 由 v0.2.2（已装 msr 1.0.1 + bilibili 1.9.4）覆盖安装 v0.2.3，`versionCode=8 / 0.2.3`；打开市场显示实际地址 `https://gcore.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/market/index-v6.json`、已载 6 个插件；QQ 音乐点「安装」→ 成功，日志 `loaded qq 2.1.1`，卡片显示「市场版本 2.1.1 / 已安装 2.1.1 / 重新安装」；INSTALLED 数由 2 → 3。证据：`.build-logs/qqfix1..8.xml`、`qqfix-installed.png` |
| 回退路径测试 | 镜像候选逻辑由 4 项单元测试覆盖；模拟器走的是默认 index-v6 新 URL（未触发回退，gcore 哈希包一次成功），回退链路未在设备上强制触发 |
| 真机 | 修复验证时 `adb devices` 只有 `emulator-5554`，手机未连接（用户确认「没连真机」）；v0.2.3 未在真机安装，真机仍是 v0.2.2（登录/数据保留），连上后 `adb install -r` 或 App 内更新即可 |

### 23.5 构建、发布与备份

- `gradlew test :app:assembleRelease` 通过；APK **54,839,211 B**，SHA-256 `53CF66388AFC41F4E4B8C97FC47FE15F69B58B7FFFCB3CCC594AC99B7DD5938C`；签名 `CN=MUSE-PRISM`（证书 SHA-256 `fd7963ac…`）；`versionCode 8 / 0.2.3`。
- Release：<https://github.com/xianxianawa/MUSE-PRISM/releases/tag/v0.2.3>（Latest）；资产 `PRISM-v0.2.3.apk` + `SHA256SUMS.txt`；v0.2.2 撤回（只保留最新）；`update.json` 同步为 0.2.3 / 新 SHA。
- 三处备份（桌面 `MUSE-PRISM-全部备份-20261230` + zip、OneDrive、D 盘）更新为 v0.2.3：APK / mapping / release notes / SHA256SUMS、最新 git bundle、文档（含本节）、index-v6 + 哈希 QQ 包、QQ 报错与修复截图；详见备份内 `备份说明.txt`。

### 23.6 给用户与旧版用户的说明

- 直接升级到 **v0.2.3**（App 内「检查更新」或 Release APK 覆盖安装）后，市场默认读 index-v6，QQ 音乐可正常安装；已装插件与登录保留。
- 暂时不更新 App（≤v0.2.2）：进入 ⚙ → 插件市场 →「市场地址」改为 raw 的 `https://raw.githubusercontent.com/xianxianawa/MUSE-PRISM/main/market/index-v6.json`（或 testingcf / fastly 的 index-v6）→ 刷新 → 安装 QQ。旧默认 `index-v5` 的 CDN 缓存可能仍指向旧 URL，等缓存过期或更新 App 最稳。
- 今后任何插件包内容变化都会得到新的哈希文件名，不会再次因 CDN 同名旧缓存导致 size/sha 不符；App 的镜像回退也会在单个节点缓存异常时兜底。

## 24. 阶段二十 v0.2.4：大歌单播放列表补页 + App 内更新国内下载加速（2026-12-31）

### 24.1 用户反馈

1. 网易云音乐：「上限是只显示 50 首吗？划了不加载，第 50 首就不往下加载了，点那个下一首它没有反应。但我点进我的歌单往下滑，从中间挑了一首，现在变成 150 首了。」截图：播放列表面板「共 50 首」，除当前曲外全部「待加载」。截图保存于 `.build-logs/qq-before-error.jpg` 同目录的会话记录。
2. 「应用里更新检查下载后下载速度很慢，得挂 VPN 下载速度才能快，是不是没有挂国内镜像源之类的？」

### 24.2 根因一：播放列表只含「已加载页」

- 所有音源的歌单详情都走 `CollectionDetailViewModel`：`PAGE_SIZE = 50`，列表滑到底才 `loadMore`。
- `play()` 直接把 `ui.songs`（点歌时已加载的那几页）传给 `OnlinePlaybackController.playProgressive`，`setQueuePlan` / `queueManager.setSource` 就只有这些 → 面板「共 50 首」。
- 「下一首」没反应：`PlayerController.next()` 只调 `seekToNextMediaItem()`，懒解析队列在播放器里只放「点的那首 + 后 4 + 前 2」的前瞻窗口；手动跳到窗口最后一首时播放器没有下一项可跳，`hasNext`（只看 `p.hasNextMediaItem()`）为 false，按钮直接置灰。懒解析循环按 800 ms 轮询补队列，但 `next()` 本身不等待。
- 「从中间挑一首变 150 首」：用户先在歌单页滑到底触发翻页（已加载 3 页 = 150 首），再点歌 → 这 150 首成了 plan。这恰好印证了「plan = 点歌时已加载页」。

### 24.3 修复一

- `OnlinePlaybackController.playProgressive(songs, startIndex, resolvingKey, loadRemaining)`：新增补页回调。起播 + 前瞻窗口（后 4 前 2）补好后，后台调用 `loadRemaining(已知全部)` 把剩余页拉完，去重后并入 `allSongs`，同步 `setQueuePlan` / `setSource`；新曲目继续由原懒解析循环逐首解析入队。回调 60 s 超时、失败只提示「后续曲目未加入播放列表…（当前播放不受影响）」。
- `CollectionDetailViewModel`：`fetchedPages` 记录已拉过的页（列表翻页与补页共用，不重复请求）；`loadAllRemaining(loaded, knownPages)` 从已知页之后拉到平台报告无更多或该页无新曲目为止，单次上限 200 页（防 `more` 永远为 true）。拉到的曲目顺带并入页面列表，用户回到歌单页滑到底不用再等。
- `OnlineLibraryViewModel.playLiked`：「我喜欢的音乐」以前只播前 100 首（`LIKED_PLAY`），现在同样传入补页回调（每页 100）。
- `PlayerController`：新增 `setPlanJumpHandler`，`hasNext / hasPrevious` 在 plan 模式下额外看 plan 中当前曲之后 / 之前是否还有曲目；`next()` / `previous()` 在播放器窗口边缘时走 handler 从 plan 对应位置重新起播（`AppViewModel.playFromPlan` → `playProgressive`，只解析那一首，1~2 个请求即出声；并继承 `loadRemainingForPlan()`，plan 不退回已加载页）。面板点选与播放页上下首共用这条路径。
- 单测：`PluginMarketTest` 等既有 52 项 + `VersionCompareTest` 新增 6 项（见 24.6）共 63 项全过。

### 24.4 根因二：更新下载只有 GitHub 官方直链

- `AppUpdater.download()` 只请求 `info.apkUrl`（`github.com/.../releases/download/...`），`readTimeout(90 s)`，没有任何镜像。国内直连 GitHub Release 实测（本机不走代理，52 MB APK 首兆 1 MB）：

| 源 | 结果 |
|---|---|
| **gh-proxy.org** | **200，首字节 1.3 s，≈ 204 KB/s** |
| ghproxy.net | 200，首字节 5.5–7.3 s，≈ 9–12 KB/s |
| github.com 官方直链 | 200，首字节 7.8 s，≈ 17 KB/s |
| ghfast.top / gh-proxy.com / moeyy / llkk / mirror.ghproxy | 握手或读取超时 |
| ghproxy.cn / ghproxy.cc / kkgithub / ghp.ci / hub.gitmirror | 403 / 证书错误 / 域名不存在 |

  公益镜像站时好时坏，且本机网络不能代表用户手机；所以代码做成「镜像优先 + 失败自动换源 + 官方兜底」而不是硬绑一个。
- `check()` 串行先问 `api.github.com`（国内直连常超时），失败才读 jsDelivr 清单；而清单对 `@main` 有缓存滞后。

### 24.5 修复二

- `AppUpdater.downloadCandidates(apkUrl)`：只对 `github.com/<owner>/<repo>/releases/download/<tag>/<file>.apk` 形式套镜像（前缀拼接），顺序 `gh-proxy.org → gh-proxy.com → ghfast.top → ghproxy.net → 官方直链`；清单里给的自定义地址原样使用。
- `download()`：逐个候选下载 + `verify()`（大小 + SHA-256 必须与 GitHub 发布信息一致），任一失败删半截文件换下一个；起连超时 8 s、停滞超时 20 s（连续无字节即判该源太慢）；`Content-Type` 为 `text/*` 或 `*json`（限流 / 防护页）立刻换源；全部失败才报「下载失败（已尝试 N 个下载源）」。`onSourceChanged` 回调让 UI 显示「下载源较慢，正在切换第 N 个下载源」，进度归零不突兀。
- `check()`：GitHub API 与 `update.json` 清单并发（`coroutineScope + async`），`pickLatest()` 取版本更高的；同版本优先带 sha256 的（API 的 Release digest）。两边都失败才报错。
- 日志 tag `PRISM-Update`：记录每次尝试的源主机名与结果（不写完整签名 URL）。

### 24.6 验证

- 单元测试 63 项全过（`gradlew test`）：`VersionCompareTest` 11 项（新增 `downloadCandidates` 镜像顺序 / 非 GitHub 地址不套镜像；`pickLatest` 清单滞后取高版本 / 数字段比较 / 同版本优先 sha256 / 空列表）；其余 `PluginMarketTest 7`、`PluginPackageInstallerTest 12`、`LrcParserTest 10`、`NodeProtocolTest 8`、`NodeProviderLoginTest 5`、`ProviderRegistryTest 10`。
- `gradlew test :app:assembleRelease` 退出 0；APK 54,855,595 B，SHA-256 `9DF9B4CE536F4B8A8EC63D69BD79B832A83E37B6CFD36F1463FB5AD213EC3D39`，`versionCode 9 / versionName 0.2.4`，签名沿用 `CN=MUSE-PRISM`。
- 模拟器 `emulator-5554`（v0.2.4，装 `netease 2.1.10`，未登录）：网易云发现页 → 「2025爆火的网络金曲」歌单（**222 首**）→ 点第 1 首 → 播放列表面板显示「**共 222 首**」（修复前 50）。证据：`.build-logs/queue222.png`、`pq39.xml`、`pq40.xml`。
- 面板点第 6 首（待加载位置）→ 「到时说爱我」从该位置起播成功；连按「下一首」5 次：6 → 7「左转灯」→ 8「第57次取消发送」→ 9「把回忆拼好给你」→ 10「在加纳共和国离婚」→ **11「最渣男主角」**（第 5 次越过解析窗口边界，修复前无反应）；再按「上一首」3 次回到第 8 首正常。面板保持「共 222 首」。证据：`pq42.xml` ~ `pq45.xml`。无 FATAL。
- **App 内更新 E2E（v0.2.3 → v0.2.4，模拟器国内直连、不走代理）**：⚙ → 应用更新 → 检查更新 → 15 s 内「发现新版本 v0.2.4」（版本说明正常显示）→ 下载并安装 → 52.3 MB 下载 **约 12 分钟（≈ 75 KB/s，v0.2.3 旧逻辑走 GitHub 官方直链——正是用户反馈的速度，作为对照基线）** → 大小 54,855,595 B 与 SHA-256 校验通过 → 首次跳系统「Install unknown apps」授权 → 返回后自动拉起安装器「Do you want to update this app?」→ Update →「App installed.」→ `versionCode 9 / versionName 0.2.4`。
  升级后：4 个插件全部保留并加载（bilibili 1.9.4 / msr 1.0.1 / netease 2.1.10 / qq 2.1.1），会话恢复成功 `restored 8 items from playlist(222), index=2, anchor=14`——升级前 222 首歌单的上下文完整保留，暂停态待播放。证据：`.build-logs/upd4.xml`（发现新版本）、`upd-installer.xml`（系统安装器）、`upd21.xml`（App installed）、`upd24.xml`（恢复后播放页）、`after-update-v024.png`。
  说明：此次 E2E 跑在 v0.2.3 旧下载逻辑上（无镜像），验证的是发布链路 / 校验 / 覆盖安装 / 数据保留；v0.2.4 的镜像优先 + 自动换源由单测（候选顺序 / 非 GitHub 地址 / pickLatest）与国内直连 HEAD 200（gh-proxy.org 与官方直链均返回 54,855,595 B）覆盖。**v0.2.4 → 下一版的真实下载速度对比需等下次发版**；装着 v0.2.4 的设备下次检查更新时，logcat `PRISM-Update` 会打出实际命中的源。
- 真机未连接（与 §23 相同），未在真机复测。

### 24.7 已知限制

- 补页是元数据请求：平台歌单分页接口慢 / 限流时，面板总数会晚几秒才变成真实值（当前播放不受影响）；补页失败会提示且 plan 保持已加载页数。
- 加速镜像都是第三方公益站，随时可能下线或限速；任何情况下 SHA-256 校验不通过的包都不会被安装。

## 25. 阶段二十一 v0.2.5：歌词跳播改为行尾 ▶ 按钮（2026-12-31）

### 25.1 用户反馈

「点歌词任意一行会直接跳到那一句，容易误触；希望像主流平台那样边上有个播放键，点它才从该位置播放。」

### 25.2 方案（用户确认）

- 方案 A：按住某一行时行尾淡入圆形 ▶，点 ▶ 才跳播；当前正在唱的行不显示 ▶；整行点按不再跳播。
- 不加一次性 toast 提示（用户表示不懂 toast，界面保持干净）。

### 25.3 实现（`core/lyrics/.../LyricsRenderer.kt`，唯一改动文件）

- `LyricRow` 由 `Column` 改为 `Row`（文字 `Column(weight 1f)` + 行尾 ▶ `Box`），参数 `onClick` 改名 `onPlayFromHere`。
- 非当前行：整行仍 `clickable(interactionSource = rowInteraction, indication = null, role = Button, onClick = {})`——只为提供 pressed 态；`collectIsPressedAsState()` 驱动 `playButtonAlpha`（140 ms 淡入淡出）。
- 关键交互：松手后 ▶ 停留 `PLAY_BUTTON_LINGER_MS = 1200 ms` 再淡出（`linger` state + `LaunchedEffect(rowPressed)` + `delay`）。否则「按下才出现、抬起就没了」永远点不到。
- ▶ 按钮：`Box 38dp` 圆形浅蓝底（`Cyan α0.18`）+ `Canvas` 藏青三角；`clickable(enabled = playButtonAlpha > 0.5f)`，alpha 为 0 时不拦截触摸。
- 当前行（`isCurrent`）根本不加 clickable、不渲染 ▶，和白卡高亮不打架。
- 与 `FullPlayer` 的关系：歌词模式外层 `Box` 的 `clickable { showLyrics = false }`（点空白切回封面）不受影响——歌词行是子元素优先消费事件。

### 25.4 验证（模拟器 `emulator-5554`，网易云播放中）

| 验证项 | 结果 | 证据（`.build-logs/`） |
|---|---|---|
| 平时界面无 ▶ 残留 | ✓ | `lyr-mode.png`、`lyr-cur.png` |
| 长按非当前行 → ▶ 淡入（圆形浅蓝底 + 藏青三角，行尾） | ✓ | `lyr-hold.png` |
| 松手 0.3 s 后 ▶ 仍停留（linger 生效） | ✓ | `lyr-linger.png` |
| 停留期内点 ▶ → 跳播（进度 0:5x → 0:26，歌词滚到对应行并高亮） | ✓ | `lyr8.xml`、`lyr-after.png` |
| 直接点歌词文字 → 不跳播（进度 1:39 → 1:46 → 1:53 连续） | ✓ | 命令输出 |
| 长按当前行 → 不出 ▶ | ✓ | `lyr-hold-current.png` |

说明：模拟器未登录网易云，部分曲目只有 30 秒试听、播完自动切歌（不是 bug），导致自动化读取进度偶尔落在切歌过程中，最终以截图与稳定曲目上的连续进度为准。
- **Release 包复验**（通过 App 内更新装上的 v0.2.5 正式包，《嗜好》4:44 完整曲目）：按住「街道上人来人往」行 → ▶ 出现（`rel-hold.png`）；松手 250 ms 后点 ▶ → 进度 1:04 → **0:51**、目标行变白卡高亮（`rel-after.png`）。注意自动化要「松手后立刻点」：uiautomator dump 一次约 5 s，读完再点已超出 1.2 s 停留期，第一次这样测时 ▶ 已淡出、点了文字不跳——这是脚本时序问题，不是 bug。

### 25.5 构建与 App 内更新 E2E（v0.2.4 → v0.2.5，镜像加速首次真实测速）

- `gradlew test :app:assembleRelease` 退出 0。单元测试 63 项全过（本次重跑受影响模块：`LrcParserTest 10`、`VersionCompareTest 11`；`PluginMarketTest 7`、`PluginPackageInstallerTest 12`、`NodeProtocolTest 8`、`NodeProviderLoginTest 5`、`ProviderRegistryTest 10` 无改动 up-to-date 沿用）。
- APK 54,855,595 B（52.31 MB），SHA-256 `27DD02FE382B23C9B000402E60EE6845C506A6C43EAF25501C2E9A77B8947BF8`，`versionCode 10 / versionName 0.2.5`，仅 arm64-v8a，签名沿用 `CN=MUSE-PRISM`。
- 大小与 v0.2.4 字节数相同（54,855,595）属巧合：zip 条目对比 `classes.dex` 6,771,580 → **6,773,256 B（+1,676）**、`baseline.prof` 5,105 → 5,123 B、Manifest versionCode 变化，zipalign 后总字节数恰好一致；SHA-256 不同，App 内更新以 SHA-256 校验为准。
- **App 内更新 E2E**（模拟器装着 v0.2.4，国内直连不走代理）：⚙ → 应用更新 → 检查更新 → **7 s** 发现 v0.2.5 并显示版本说明 → 下载并安装 → logcat `PRISM-Update: update download attempt 1/5: gh-proxy.org` → **47.5 s 下完 54,855,595 B（≈ 1.1 MB/s），第一个源就成功、未换源** → SHA-256 校验通过 → 系统安装器「Do you want to update this app?」→ Update →「App installed.」→ `versionCode 10 / versionName 0.2.5`。
  对比 §24.6 的 v0.2.3 旧直链基线（≈ 75 KB/s、12 分钟）：**快约 15 倍**，整包不到 1 分钟。这是 v0.2.4 镜像逻辑在真实设备上的首次速度验证（当时留的尾巴）。
  升级后 4 个插件全部保留并加载（bilibili 1.9.4 / msr 1.0.1 / netease 2.1.10 / qq 2.1.1），会话恢复 `restored 8 items from playlist(222), index=2, anchor=136`，无 FATAL。证据：`.build-logs/upd5-c.xml`（发现新版）、`upd5-installer.png`、`upd5-installed.png`、`upd5-after.png`。

### 25.6 已知限制

- ▶ 停留 1.2 秒是按住松手后的时间窗；手指抬起后超过 1.2 秒再点需要重新按住该行。
- 没有一次性提示，首次使用的用户需要自己发现「按住出 ▶」。
