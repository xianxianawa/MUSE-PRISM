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
