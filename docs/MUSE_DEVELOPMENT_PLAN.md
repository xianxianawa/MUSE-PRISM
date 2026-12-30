# MUSE 项目开发实施计划

> 状态：**提案，待用户确认**。基于规范第十五、十七章和本次审计结果。
> **修订 2026-12-29**：用户确认接入逆向 API + 内嵌 Node.js，M8 扩展为 M8.0–M8.5，新增 NDK 前置和 Node 运行时风险。
> 原则：一次只推进一个里程碑；每个阶段先检查现状再制定具体计划；每完成一个稳定阶段建立 Git 提交；优先完成能编译、能运行、能测试的真实功能。

## 0. 当前状态

- **已完成**：M0–M9 全部里程碑（含 M8.0–M8.5 Node 运行时与五大音源、M9.x 合集 / 插件市场 / BA 风格 UI 重做 / 开屏动画）；发布前审计 `MUSE_RELEASE_AUDIT.md`；阶段三 PRISM 播放体验（`onPlayerError` → `BaSnackbar`、音质档位、QQ/酷狗 `songDetail`/`getArtist`/`artistSongs`/`artistAlbums` op 对齐并重新打包 v1.1.0）；平台切换入口收口到「我的」页（ADR-026）。
- **进行中**：发布前八阶段——阶段二五大音源设备验收、阶段四稳定性测试。
- **已知限制**：Node 运行时同进程不可重启，崩溃后需重启 App（ADR-027）。
- **待用户确认**：审计 6 项（Git 历史改写 / 许可证 / 替代音源 LGPL / B 站波点口径 / `.test-credentials.json` / 正式 keystore），见 `MUSE_RELEASE_AUDIT.md`。

## 1. 里程碑总览

| 里程碑 | 名称 | 预计工作量 | 产出 | 验收标准 |
| --- | --- | --- | --- | --- |
| M0 | 环境与现状审计 | 已完成 | `MUSE_ENVIRONMENT_AUDIT.md` | 本报告 |
| M1 | Rhine 深度研究 | 已完成 | `RHINE_*.md` × 6 + `MUSE_PROVIDER_TECH_DESIGN.md` | 本文档 |
| **M2** | 项目初始化 | 1 天 | 可编译的空壳 APP 装上真机 | `gradlew assembleDebug` 成功；ADB 安装；Git 首次提交 |
| M3 | 设计系统 | 2 天 | `core/design` 模块 | 颜色/字体/间距/圆角/组件；深浅主题；基础导航 |
| M4 | 数据模型与 Provider 核心 | 3 天 | `core/model` `core/database` `core/provider` | Room 迁移测试；Provider 隔离单元测试（单 Provider 抛异常不影响其他） |
| M5 | PRISM 播放器核心 | 3 天 | `core/playback` + `feature/player` | 本地播放；后台；通知栏；锁屏；耳机；MiniPlayer；FullPlayer |
| M6 | 音乐库与统一搜索 | 4 天 | `provider/local` + `feature/library` + `feature/search` | 扫描/重扫；分组浏览；聚合搜索；收藏；歌单；播放记录 |
| M7 | 歌词系统 | 3 天 | `core/lyrics` + `feature/lyrics` | LRC/增强 LRC；同步滚动；校准；本地导入；缓存 |
| M8 | 多音源接入 | 见下方拆分 | `core/noderuntime` + `provider/*` | 每个 Provider 独立审计→实现→测试→真机 |
| M9 | ARCHIVE | 4 天 | `feature/archive` | List → 2D Gallery → 详情 → 俯瞰；3D 可选 |
| M10 | 完善与发布 | 3 天 | Release APK | 真机兼容；稳定性；内存；隐私；签名 |

**总计约 6–8 周**（单人、兼职节奏可能更长）。M8 因引入 Node 运行时和 3 个逆向 Provider，工作量约 2–3 周。

## 2. 各里程碑详细计划

### M2：项目初始化

**前置检查**：Git 已安装；`MUSE-Android/` 目录干净。

| 步骤 | 内容 | 验证 |
| --- | --- | --- |
| 2.1 | `git init`；`.gitignore`（`.gradle/`、`build/`、`local.properties`、`*.iml`、`.idea/`） | `git status` 干净 |
| 2.2 | Gradle Kotlin DSL：AGP 8.5.2、Kotlin 2.0.20、KSP、Hilt、Compose、Media3 1.4.1、Room 2.6.1、Retrofit 2.11、OkHttp 4.12、Coil 3.0、kotlinx-serialization | **先核对各依赖当前稳定版本和兼容性**（规范第四章） |
| 2.3 | 模块结构（**按需创建，不预建空目录**）：首版只建 `app` + `core/design` + `core/model` + `core/provider` + `core/database` + `core/playback` | `settings.gradle.kts` |
| 2.4 | `AndroidManifest.xml`：权限、Application、MainActivity、PlaybackService（`foregroundServiceType="mediaPlayback"`） | — |
| 2.5 | 最小 MainActivity：显示 "MUSE · PRISM" + 版本号 | 编译通过 |
| 2.6 | 包装 `gradlew assembleDebug` | 生成 `app-debug.apk` |
| 2.7 | `adb install` 到真机 | APP 启动 |
| 2.8 | Git 提交 `chore: M2 project skeleton` | — |

**回滚**：删除 `MUSE-Android/` 目录（Git 历史在 `.git/` 内一并删除）。

### M3：设计系统

依据 `MUSE_BRAND_GUIDELINES.md`。

| 步骤 | 内容 |
| --- | --- |
| 3.1 | `core/design`：`MuseTheme`（黑白灰基础色 + 光谱渐变点缀）、`PrismColors`、`MuseTypography`、`MuseShapes`、间距常量 |
| 3.2 | 深色 / 浅色 / 跟随系统；`reduceMotion` 偏好 |
| 3.3 | 基础组件：`MuseTopBar`、`MuseBottomNav`、`SongRow`、`AlbumCard`、`GlassPanel`（Android 12+ blur，低版本降级） |
| 3.4 | 导航骨架：Home / Discover / Library / Search / Profile 五 Tab（空页面占位） |
| 3.5 | 验收：真机切换深浅主题；无障碍对比度检查 |
| 3.6 | Git 提交 `feat: M3 design system` |

### M4：数据模型与 Provider 核心

依据 `MUSE_PROVIDER_TECH_DESIGN.md`。

| 步骤 | 内容 | 验证 |
| --- | --- | --- |
| 4.1 | `core/model`：`Song` `Album` `Artist` `Playlist` `EntityRef` `Page` `PlaybackSource` `LyricsDocument` `ProviderCapabilities` `ProviderError` | 纯 Kotlin 模块单元测试 |
| 4.2 | `core/provider`：`MusicProvider` 接口、`ProviderRegistry`（Hilt Multibinding + supervisorScope）、`CredentialStore`（EncryptedSharedPreferences） | **隔离测试**：FakeProviderA 抛异常，FakeProviderB 正常返回 |
| 4.3 | `core/database`：Room `MuseDatabase` v1 + 全部表 + `TypeConverter` + 索引 | 迁移测试（`MigrationTestHelper`）；缓存键含 `provider_id + account_scope` |
| 4.4 | `ProviderStateDao`：启用/禁用持久化 | 禁用后 Registry 不返回 |
| 4.5 | Git 提交 `feat: M4 data model and provider core` | — |

### M5：PRISM 播放器核心

| 步骤 | 内容 | 验证 |
| --- | --- | --- |
| 5.1 | `core/playback/PlaybackService`：`MediaSessionService` + `ExoPlayer` + `AudioAttributes` + `setHandleAudioBecomingNoisy` | 后台播放；拔耳机暂停 |
| 5.2 | 播放队列：`PlayerQueue`（List<Song> + index）；替换/追加/移除/清空 | 单元测试队列操作 |
| 5.3 | 播放模式：顺序/列表循环/单曲/随机；**边界用例**：单曲循环手动切歌、随机播完最后一首、队列只剩一首（Rhine v2.1.0 修复过的 bug） | 单元测试覆盖 |
| 5.4 | `PlayerConnection`：`MediaController` → `StateFlow<PlaybackState>`；进度 ticker | — |
| 5.5 | `feature/player/MiniPlayer`：封面、歌名、歌手、播放/暂停、下一首、点击展开 | 真机 |
| 5.6 | `feature/player/FullPlayer`：封面、信息、进度、控制、模式、收藏、队列入口、歌词入口、**音源标识**、**播放模式标识** | 真机 |
| 5.7 | 通知栏 / 锁屏 / 耳机按钮 | 真机 |
| 5.8 | 网络重连策略（为 M8 准备）：自定义 `LoadErrorHandlingPolicy` | 单元测试 |
| 5.9 | Git 提交 `feat: M5 PRISM playback core` | — |

### M6：音乐库与统一搜索

| 步骤 | 内容 | 验证 |
| --- | --- | --- |
| 6.1 | `provider/local/LocalMusicProvider`：MediaStore 扫描（`READ_MEDIA_AUDIO` / `READ_EXTERNAL_STORAGE`）；SAF 导入文件夹；重扫/取消 | 真机：扫描数量与文件管理器一致 |
| 6.2 | 元数据：`MediaMetadataRetriever` 读标题/歌手/专辑/时长/采样率/码率；无标签时从文件名推断 | 单元测试 |
| 6.3 | 封面：同目录 `cover/folder/front` > 内嵌；缓存到应用目录 | 真机 |
| 6.4 | `song/album/artist/local_track` 表写入；分组浏览（歌曲/歌手/专辑/文件夹） | — |
| 6.5 | `.museignore` 排除规则（glob） | 单元测试 |
| 6.6 | `feature/search`：聚合搜索 UI（Tabs 按 Provider 分组 + 来源标识 + 播放模式标识） | 真机 |
| 6.7 | 收藏 / 本地歌单（`playlist` `playlist_song` `favorite`）/ 播放记录（`play_history`） | — |
| 6.8 | 搜索历史（`search_history`）+ 搜索缓存（`search_cache`，TTL） | — |
| 6.9 | `ProviderMapping` 表 + 匹配逻辑（ISRC / 标题+歌手+时长，不自动合并） | 单元测试 |
| 6.10 | Git 提交 `feat: M6 library and unified search` | — |

### M7：歌词系统

| 步骤 | 内容 | 验证 |
| --- | --- | --- |
| 7.1 | `core/lyrics/LyricsParser`：LRC / 增强 LRC（`<mm:ss.xx>` 逐字）/ 翻译标签 / 多时间标签一行 | **单元测试用例集**：标准 LRC、一行多标签、逐字、无时间戳、BOM、GBK |
| 7.2 | `LyricsRepository`：来源优先级（本地 `.lrc` > 内嵌 > Provider）；缓存 `lyrics_cache` | — |
| 7.3 | 内嵌歌词解析：ID3v2 USLT/SYLT + FLAC VorbisComment LYRICS（**可参考言音乐已有实现**） | 单元测试用真实文件 fixture |
| 7.4 | `feature/lyrics/LyricsScreen`：同步滚动、当前行高亮、非当前行模糊（Android 12+）、点击跳转、来源标识 | 真机 |
| 7.5 | 手动校准：偏移 ±，单曲 / 全局应用，持久化 | — |
| 7.6 | 本地歌词导入（SAF 选 `.lrc`） | 真机 |
| 7.7 | 翻译行显示开关 | — |
| 7.8 | Git 提交 `feat: M7 lyrics system` | — |
| 7.9 | （后期）罗马音 / 假名 / 粤语注音：先评估自行实现成本 | — |

### M8：多音源接入

**严格按顺序**：接口审计 → Provider 实现 → 登录流程（如需）→ 搜索测试 → 元数据测试 → 播放能力测试 → 异常处理 → 真机测试。每个 Provider 完成后独立 Git 提交。

#### M8.0：Node 运行时基础设施（3 天）

| 步骤 | 内容 | 验证 |
| --- | --- | --- |
| 8.0.1 | **安装 NDK**（`sdkmanager "ndk;26.1.10909125"`）+ CMake 3.22+；核实与 nodejs-mobile 预编译库的 NDK 版本兼容 | `sdkmanager --list_installed` |
| 8.0.2 | 从 `nodejs-mobile/nodejs-mobile` Releases 下载 `libnode.so`（arm64-v8a，可选 x86_64）放入 `app/src/main/jniLibs/` | 文件 SHA-256 核对 |
| 8.0.3 | `app/src/main/cpp/`：CMakeLists 链接 libnode；JNI 桥接 `startNode(projectDir, entry)` / `send(json)` / `onMessage` | 最小 demo：Node 返回 `process.version` |
| 8.0.4 | `core/noderuntime`：`NodeBridge` 接口、JSON 协议、`withTimeout`、Logcat 过滤 | 单元测试（Mock bridge）+ 真机 demo |
| 8.0.5 | `NodeProvider` 通用类：实现 `MusicProvider`，按 operation 分派 | 用 echo 插件验证 search/lyrics 返回 |
| 8.0.6 | **插件安装框架**（ADR-014）：`core/plugin` 模块——`PluginManifest` 解析、`.museplugin` ZIP 校验（路径穿越/体积/SHA-256/`requiresHost`）、原子安装到 `filesDir/plugins/<id>/`、`plugins-state.json` 启停；设置页「音源插件」列表 + SAF 导入 | 单元测试（坏包/篡改/不兼容版本）+ 真机导入 echo 插件 |
| 8.0.6b | 插件打包：`scripts/build-plugin.mjs`（esbuild bundle → 生成 manifest + SHA-256 → ZIP） | 本地跑通产出 echo `.museplugin` |
| 8.0.7 | Git 提交 `feat: M8.0 node runtime bridge` | — |

**回滚**：移除 `core/noderuntime` 模块和 `jniLibs/libnode.so`，`NodeProvider` 不注册即可；其他 Provider 不受影响。

#### M8.1–M8.3：逆向 API Provider（每个 2–3 天）

| 顺序 | Provider | 上游项目 | 登录 | 特殊项 |
| --- | --- | --- | --- | --- |
| 8.1 | 网易云 | `NeteaseCloudMusicApiEnhanced/api-enhanced` | 扫码 + 短信 | 集成 `@unblockneteasemusic/server`（LGPL-3.0）作为替代音源；UI 显示"替代音源" |
| 8.2 | QQ 音乐 | `yakult-green-tea/qq-music-api` | 扫码（QQ 快速登录） | — |
| 8.3 | 酷狗 | `MakcRe/KuGouMusicApi` | 扫码（已做）/ Token（未做） | 标准版已做；概念版（lite）未做 |

每个的检查清单：

**M8.1 网易云**（2026-12-29，详见 ADR-015）：
- [x] 核实上游项目当前版本和可用性 → 仓库已归档，npm 包可用，锁定 4.41.1
- [x] esbuild 打包后体积 ≤ 5 MB → 589 KB
- [x] 登录流程走通（扫码 → 轮询 → 确认 → 凭据写入 `CredentialStore`）→ **M8.1.5**：`ProviderLoginScreen` 二维码 + 2 秒轮询；模拟器验证 `loginBegin → 等待扫码 → 刷新换 key → BACK 停轮询`（`docs/screenshots/m815_qr_login_emulator.png`）。最终"扫码确认 → 803"一步需真人扫码，真机不在时无法自动化
- [x] **真机扫码验证通过**（2026-12-29，vivo PD2339）→ 真人扫码 → 803 → 显示「用户 ****」→ force-stop 重启保持登录。真机上暴露了 release 包 Coil `AsyncImage` 渲染 `data:` URL 空白的 bug（debug 包正常），改成直接解码 Bitmap，详见 ADR-020
- [x] 搜索 / 歌词 / 播放 URL 解析真实用例 → 桌面 `test-desktop.cjs` + 模拟器 UI 端到端（`docs/screenshots/m81_*.png`）
- [x] **凭据不出现在 Logcat / 缓存 / 崩溃日志** → `DefaultNodeBridge.redact()` 脱敏 MUSE_U / cookie；`traceWire` 仅 DEBUG
- [ ] `authExpired` → UI 引导重新登录（`ProviderError.AuthExpired` 已从插件 `AUTH_EXPIRED` 映射；UI 入口待做）
- [x] Git 提交

**M8.1 已知问题**（不阻塞，M8.1.5 登录 UI 时一并处理）：
- ~~`PluginRegistry.refresh()` 在主线程做 `File.listFiles()` + SHA-256，打开「我的」页会 ANR~~ → 已修（M8.1.5）：`refresh/install/uninstall/setEnabled` 全部 `withContext(Dispatchers.IO)`。用 `adb root` + `cat /data/anr/*` 抓到的栈
- ~~搜索后键盘在 vivo 输入法上不自动收起~~ → 已修：`LaunchedEffect(ui.results)` 在结果到达时 `clearFocus()`，不依赖 IME 的 `onSearch` 回调（物理回车 / 400ms 防抖自动搜索 / vivo 输入法都不触发它）。注意 `adb shell input keyevent KEYCODE_ENTER` 是物理按键，不走 `ImeAction.Search`，测试时要靠防抖自动搜索触发。
- `getLyrics` 返回 `timing: LINE` 而非 `WORD`：`lyric_new` 的 yrc 解析未命中，需检查 `body.yrc.lyric` 格式。
- 搜索结果 `coverUrl: null`：`/api/search/get` 不返回 `al.picUrl`，需 `songDetail` 补全（低优先级）。

**M8.2 QQ 音乐**（2026-12-29，详见 ADR-016）：
- [x] 核实上游项目当前版本和可用性 → GitHub 被 reset，npm 包可用，锁定 3.4.0；`engines.node >= 20` 是软要求（扫描无硬特性，Node 18 上已验证）
- [x] esbuild 打包后体积 ≤ 5 MB → 2.01 MB（`.museplugin` 330 KB）。`onResolve` 绕过上游 `exports` 限制直取 `dist/src/*`；koa 全家桶 + `bufferutil` / `utf-8-validate` stub；`TextDecoder` 无 ICU 补丁同 ADR-015
- [x] **不起服务器**，直接 require 库的 service/handler 层（纯函数 `(req) => {status, body}`），用 `makeReq()` 构造 `req`，所有请求从手机 Node 直发 QQ 接口
- [x] 登录流程走通 → `createNodeQrLoginService` 的 `qq` 通道（MQTT over WebSocket 监听扫码），`checkQr` 状态码 800–803 和网易云一致，**复用 M8.1.5 的 `ProviderLoginScreen` 零改动**。session 通过 `AuthSessionRepository` 接口持久化到 `<pluginDir>/state/auth-sessions.json`。
- [x] **真机扫码验证通过**（2026-12-29，vivo PD2339）→ 真人扫码 → 803 → 显示昵称「<昵称>」→ force-stop 重启保持登录。但真机暴露了三个模拟器没测到的问题（详见 ADR-020）：Node 18 无 `globalThis.crypto` 导致 QIMEI 签名 TypeError；`ws` 的 `bufferutil` stub 成空对象导致 MQTT 监听 `bu.mask is not a function`；`sessionRepository` key 写错导致重启会话丢。三处都修了
- [x] 搜索 / 歌词 / 播放 URL 解析真实用例 → 桌面 `test-bundle.cjs`（`search` / `searchAlbums` / `searchArtists` / `searchPlaylists` / `lyric` / `play` / `vip→AUTH_EXPIRED` / `qr` 全通）+ 模拟器端到端：
  - 双音源聚合：搜 "jay" → "来自 2 个音源"，`netease` + `qqmusic` 分组（`docs/screenshots/m82_search_emulator.png`）
  - VIP 歌匿名播放 → Snackbar "这首歌需要登录 QQ 音乐后播放"（`docs/screenshots/m82_snackbar_emulator.png`）
  - 免费歌 `001kYGVY02sarY` → `resolvePlayback` 返回 `http://aqqmusic.tc.qq.com/M500...mp3?vkey=...` → ExoPlayer `state=PLAYING`（`docs/screenshots/m82_playing_emulator.png`）
  - 歌词页：`001BmjHl2sy7n3`（Counting Stars 翻唱）→ 标准 LRC，`timing: LINE`，`LyricsRenderer` 正常渲染（`docs/screenshots/m82_lyrics_emulator.png`）
- [x] **凭据不出现在 Logcat / 缓存 / 崩溃日志** → 同 M8.1：`redact()` 脱敏，凭据走 `ctx.credentials` 不经日志
- [ ] `authExpired` → UI 引导重新登录（同 M8.1，Snackbar 已能显示具体文案，UI 入口待做）
- [x] 单元测试 42 个全过；模拟器版 + arm64 版编译通过
- [x] Git 提交

**M8.2.1 QQ 音乐发现页**（2026-12-29，v1.1.0，详见 ADR-016b）：
- [x] 核实上游发现接口匿名可用 → `services/recommend/catalog.js` 注释「公开内容，一律匿名读」；`recommendPlaylists` 匿名按热度、登录按账号
- [x] `discover` 四分区：推荐歌单 / 新歌（内地）/ 新碟 / 排行榜；`discoverPage` 对应四个上游；`categories` 16 个分类 + `categorySongs` 翻页
- [x] 排行榜映射成 Playlist 卡（`ref.id = "top:<榜id>"`），`playlistSongs` 识别 `top:` 前缀取榜内歌曲（`toplistSongsResult`，可翻页）
- [x] `mapAlbum` 兼容新碟形状：`singers[]` 复数 / `publishDate` / `cover`；`plugin.json` 打开 `discover` / `categories`
- [x] 桌面 `test-bundle.cjs discover|categories` 全通（556 ms）：推荐歌单 4 / 新歌 97 / 新碟 4+翻页 / 排行榜 30 榜 / 飙升榜榜内 3 首 more
- [x] 模拟器 `loaded qqmusic 1.1.0`，发现页渲染正常（推荐歌单 3 卡 / 新歌 5 首预览 / 新碟）。截图 `m9_discover_qq_emulator.png`
- [ ] 真实歌单曲目（`getSongListDetail`）→ 9.3 合集详情页接入；排行榜卡片点开 → 同 9.3

**M8.2 顺手修的**：
- `ProviderError.AuthExpired` 改为接受 `message`（默认 "登录已过期"）。原来是无参固定文案，插件的具体提示在 `NodeProtocol.toProviderError` 被丢掉。
- 搜索页播放错误从列表顶部固定 `Text` 改为 **Snackbar 浮层**（`Box { Column; SnackbarHost(BottomCenter) }`）：用户滚动后顶部的提示看不见。注意 `Box` 必须包住 `Column` 而不是做兄弟节点——`fillMaxSize` 的兄弟 `Box` 会挡住 bottomBar 和列表的全部触摸（第一版踩过）。

**M8.2 已知问题**：
- `searchSuggest` 返回 `[]`：上游 `searchSuggestionsResult` 的 items 结构和预期不同，待看（低优先级）。
- `mapAlbum` 的 `artists[].id` 为空字符串：QQ 搜索结果 `singer_id` 为空，只能拿 `singer` 名字。
- 冷门歌 `getLyric` 返回 `code: -1901`（如 DE DE MOUSE 的 Japanese 电子），插件正确映射为 `timing: NONE, lines: []`，UI 显示"暂无歌词"——这是上游数据缺失，不是 bug。
- **模拟器测试陷阱**：`adb shell input text` 后如果 `LaunchedEffect(ui.results)` 没来得及收键盘（如 `force-stop` 重启后恢复的旧查询），**软键盘会挡住 bottomBar**（MiniPlayer / Tab 全部不响应点击），而 `uiautomator dump` 看不到键盘。用 `dumpsys input_method | grep mInputShown` 确认，`KEYCODE_BACK` 收起后再操作。

**M8.3 酷狗**（2026-12-29，详见 ADR-017）：
- [x] 核实上游项目当前版本和可用性 → GitHub 页面被 reset，`package.json` 里的 `kugoumusicapi` 从未发到 npm（404），只有 `codeload.github.com` tarball 可达 → 源码内嵌 `plugins/kugou/upstream/`（1.6.3，MIT），运行时依赖走 pnpm
- [x] esbuild 打包后体积 ≤ 5 MB → 1.75 MB（`.museplugin` 325 KB）。模块签名和网易云一致 `(params, useAxios)`，用 ADR-015 的 shim 模式（`kugou-shim.js` 字面量 require 13 个模块），**不需要 ICU 补丁**（上游 `TextDecoder` 有 `typeof` 守卫），只 stub `dotenv`
- [x] **设备指纹稳定化**：`/v5/url` 对 `mid`/`dfid` 敏感，随机 dfid 触发 SSA 验证码（`errcode 20028`）。先 `register_dev` 拿真 dfid，和 `mid`/`webgl` 一起持久化到 `<pluginDir>/state/device.json`
- [x] 登录流程走通 → `login_qr_key` 直接返回 `qrcode_img`（不用 `qrcode` 包）；状态码 **0/1/2/4** 映射成 `expired/waiting/scanned`，`ProviderLoginScreen` 零改动；成功时 `kugou_token` + `kugou_userid` 写凭据。模拟器 + 真机均验证到"等待扫码"（`docs/screenshots/m83_qr_login_device.png`）
- [x] **真机扫码验证通过**（2026-12-29，vivo PD2339）→ 真人扫码 → status 4 → 显示昵称「<昵称>」→ force-stop 重启保持登录。真机暴露了凭据白名单漏 `kugou_userid` 的问题（`NodeBridge` 只传 `anyOf` 里声明的字段，`userDetail` 拿不到 userid 判 20018 失效 → 清凭据 → 掉登录），详见 ADR-020
- [x] 搜索 / 歌词 / 播放 URL 解析真实用例 → 桌面 `test-bundle.cjs all`（`search / lyrics / play / vip→AUTH_EXPIRED / suggest / albums / singers / playlists / qr` 全通）+ 模拟器端到端：
  - 三音源聚合：搜 "counting stars" → "来自 3 个音源"，`kugou` + `netease` + `qqmusic`（`docs/screenshots/m83_search_emulator.png`）
  - 免费歌 `F4EE695D…`（黑斌 Counting Stars）→ `resolvePlayback` 返回 `http://fsandroid.kugou.com/...mp3` → ExoPlayer `state=PLAYING`
  - 歌词页：标准 LRC，`timing: LINE`，`LyricsRenderer` 正常渲染（`docs/screenshots/m83_lyrics_emulator.png`）
  - VIP 歌 → Snackbar "这首歌需要登录酷狗音乐后播放"（`docs/screenshots/m83_vip_snackbar_emulator.png`）
  - 真机 PD2339：三插件加载"就绪"，三音源聚合正常，设备注册正常；匿名播放返回 `AUTH_EXPIRED`（酷狗按 IP/设备风险判定，桌面确认同一首歌 `Privilege=8` 可播——不是插件 bug，待扫码登录后复测）
- [x] **歌词走 `lyrics.kugou.com/search`**：上游 `search.js` 的 `type=lyric` 走错路由返回歌曲列表（没有 `accesskey`），插件自己发第一个请求拿 `candidates[].{id, accesskey}`，再用上游 `lyric.js` 下载
- [x] **凭据不出现在 Logcat / 缓存 / 崩溃日志** → `kugou_token` 走 `ctx.setCredential` → `CredentialStore`，`DefaultNodeBridge.redact()` 脱敏；设备指纹 `device.json` 只有 `mid/dfid/guid`，无用户信息
- [ ] 概念版变体（`process.env.platform = 'lite'`）：开发计划表里列的"标准版 / 概念版"，目前只做标准版。`build.mjs` 不 define `process.env.platform`，留给运行时
- [ ] `playlist_track_all`（歌单内歌曲列表）：匿名返回 `error_code 20010 "get other list file fail"`，可能需要登录或 `global_collection_id` 格式不对；`album_songs` / `artist_audios` 结构已摸清（嵌套 `base/audio_info` / 扁平小写）但 `getAlbumSongs` 等 op 还没接到插件
- [x] Git 提交

**M8.3 已知问题**：
- **真机匿名播放被拦**：同一首 `Privilege=8` 的歌，模拟器可播、真机返回 `AUTH_EXPIRED`。桌面探针确认上游对桌面 IP 返回 URL，是酷狗的风控差异。登录后应可解。
- `search type=special`（歌单）返回 `specialid`，但 `playlist_track_all` 用它当 `global_collection_id` 失败；可能要用 `gid`（`collection_3_xxx`）。
- `song_url_new.js`（`/v6/priv_url`）上游实现有 bug：`resource` 嵌套对象被 `createRequest` 当 GET 参数序列化成 `[object Object]`，返回 `20010`。不影响我们（用 `/v5/url`）。

**M8.3.1 酷狗发现页**（2026-12-29，v1.1.0，详见 ADR-017b）：
- [x] 从 280+ 个上游模块中选定 5 个公开目录接口（`top_playlist` / `top_song` / `top_album` / `rank_list` / `rank_audio`），桌面探针确认全部匿名可读
- [x] `discover` 四分区：推荐歌单 / 新歌 / 新碟 / 排行榜；`categories` 30 个（三级分类每组前 5）+ `categorySongs` 翻页
- [x] 排行榜映射成 Playlist 卡（`ref.id = "rank:<rankid>"`），`playlistSongs` 识别 `rank:` 前缀 → `rank_audio` 整榜分页
- [x] `buildSong` 补三种字段形态（`audio_info.hash_128` / `trans_param.ogg_128_hash` / `album_info.sizable_cover`），`mapAlbum` 补 `singername` / `imgurl` / `publishtime`
- [x] 新碟按地区分组（chn/eur/jpn/kor）拼页；上游 `page` 不生效 → 不分页
- [x] 桌面 `test-bundle.cjs discover|categories` 全通（1052 ms）+ `all` 回归全通
- [x] 模拟器 + **真机 vivo PD2339**（SAF 导入 + force-stop 重启）发现页渲染正常。截图 `m9_discover_kugou_emulator.png`、`m9_discover_kugou_phone.png`
- [ ] 真实歌单曲目（`playlist_detail`）→ 9.3 合集详情页接入

#### M8.4–M8.5：开放 / 官方 Provider（每个 1–2 天）

| 顺序 | Provider | 前置条件 |
| --- | --- | --- |
| 8.4 | Jamendo | 用户注册免费 client_id；核实 API 条款（**暂缓**：用户当时在外注册不了；官方测试 id `709fa152` 仅限测试 read API，免费层 35,000 请求/月、非商业） |
| 8.5 | 塞壬唱片 | ✅ 官方接口**完全公开、无鉴权**，无前置条件（先于 M8.4 完成） |

**M8.5 塞壬唱片**（2026-12-29，详见 ADR-018）：
- [x] 核实接口 → `monster-siren.hypergryph.com/api/*` 无 key / 签名 / 登录；音频 `.wav` 无损直链（`res01.hycdn.cn`，不校验 Referer / UA，支持 Range）；歌词标准 LRC
- [x] `plugins/msr`：**零第三方依赖**（只用 `node:https`），`bundle: false` 直接复制 → `.museplugin` **6.1 KB**
- [x] 歌曲搜索 = `/api/songs`（946 首，74 KB）本地 token 过滤 + 评分排序；专辑搜索走上游 `/api/search`
- [x] 目录缓存：内存 10 分钟 + 磁盘 24 小时，上游不可用退回磁盘缓存
- [x] 桌面 `test-bundle.cjs all` 全通（357 ms）：`ping / search / lyrics / play / albums / artists / getAlbum / albumSongs / suggest / discover / currentAccount`
- [x] 模拟器端到端：
  - 四插件全部就绪（`kugou, msr, netease, qqmusic`），开关默认全开
  - 搜 "December" / "Requiem" → **"来自 4 个音源"**，msr 分组在 netease 之后（`docs/screenshots/m85_search_emulator.png`）
  - 点 msr 的 Requiem（`125018`）→ `resolvePlayback` 返回 `.wav` 直链 → ExoPlayer `PLAYING`，MiniPlayer "Requiem / 塞壬唱片-MSR"（`m85_playing_emulator.png`）
  - 歌词页：制作人员名单 + 俄语歌词，`timing: LINE`，高亮跟随（`m85_lyrics_emulator.png`）
- [x] 顺手修：`SearchScreen` 分组标题显示插件 `display.name`（之前直接显示 `kugou` / `msr` 这种 id）
- [x] 文档：ADR-018、`plugins/README.md` 加 msr 说明
- [x] 单元测试（42 个全通过）+ 模拟器版编译 + Git 提交；arm64 版同步编译（真机验证时用）
- [ ] 真机 PD2339 验证（用户在外，暂缓）

**M8.5 已知边界**：`discover` / `albumSongs` / `getAlbum` / `getPlaylist` 在 app 层已接入（M9.0 发现页 + M9.3 合集详情页）；Instrumental 版 `lyricUrl` 为 null，歌词页正确显示"暂无歌词"。

#### M8.6：平台独立模型（ADR-019，2026-12-29）

用户方向性调整：按 Rhine 的"平台独立"模型重构，**搜索不再聚合**，每个音源是一个独立平台，切换平台停止播放，账号/收藏/队列互相隔离。

- [x] `PlatformSession`（app 层）：`current` / `platforms` / `generation`；`switchTo()` = stop → 清队列 → generation+1 → 切平台 → 写 DataStore → 刷新账号态
- [x] `PlayerController.stopAndClearQueue()` + `QueueManager.clearQueue()`
- [x] 搜索页只搜当前平台；顶栏 subtitle = 平台名 + 切换按钮；本地平台禁用搜索
- [x] 「我的」页顶部「当前平台」行 + `PlatformSwitcherDialog`（5 个平台，含本地音乐）
- [x] MiniPlayer / FullPlayer 显示来源平台
- [x] `ProviderDescriptor.order` ← `display.order`；默认平台 = 上次选的 → order 最小的在线平台 → 本地
- [x] `discoverPage` / `categorySongs` → `Page<Any>` 多态解码（修 netease 歌单/专辑被静默过滤的 bug）
- [x] 模拟器端到端：切平台停播放（`media_session` PLAYING→NONE）、搜索只打当前 provider、凭据独立（QQ 仍 `AUTH_EXPIRED`）、重启恢复平台、本地平台曲库
- [ ] 真机 PD2339 验证（用户在外，暂缓）
- [ ] **第二步（M9 内）**：各平台独立页面——发现页按 `currentPlatform.discover`（塞壬=最新专辑墙，网易云=推荐歌单/新专辑）、曲库页按平台显示 likedSongs/歌单/专辑、唱片墙只属于塞壬平台
- [ ] `liked_songs` 等表加 `providerId` 维度（Room 迁移），否则"我喜欢的音乐"会混平台
- [ ] `ProviderError.AuthExpired` → snackbar 加「去登录」动作

#### M8.7（可选）：官方 SDK Provider

| Provider | 前置条件 |
| --- | --- |
| Spotify（仅官方 App 控制） | 用户决定是否接受该边界；注册 Spotify Developer App |
| Apple Music | 核实 Android 侧 MusicKit 可行性 |

### M9：ARCHIVE

> **ADR-019 调整**：ARCHIVE 不再是全局视图，而是**按当前平台渲染**——唱片墙（9.2）属于塞壬平台；网易云/QQ/酷狗平台的曲库页显示各自的歌单/专辑/收藏。所有列表数据按 `providerId = currentPlatform.id` 过滤。

#### M9.0：发现页（按当前平台，2026-12-29）

对齐 Rhine `MusicDiscover.loadSections`：竖屏单页一次加载当前平台所有发现栏目，每个栏目独立状态。

- [x] `DiscoverViewModel`：`platformSession.discoverCurrent()` 拉分区列表 → 并发加载每个分区首页；`generation` 丢弃切平台前的在途响应；`distinctUntilChangedBy { id }` 防止 Registry 状态刷新时重复加载
- [x] `DiscoverScreen`：顶栏「发现」+ 平台名 + 切换/刷新；歌曲分区竖排预览 5 首（点播）；专辑/歌单分区横向封面卡（`AlbumCard`，点开 → `onOpenCollection`，详情页是 9.3）
- [x] 不支持发现的平台（本地）→「X 暂无发现页」+ 引导到搜索/曲库。QQ 音乐 1.1.0（M8.2.1）、酷狗 1.1.0（M8.3.1）已补发现页——三个在线平台全部支持
- [x] **修了两个潜伏 bug**（发现页第一次调 `discover()` 才暴露）：
  - `NodeBridge.call` 返回 `JsonObject`，插件返回**数组**的 op（`discover` / `categories`）被 `as? JsonObject` 丢成空对象 → 改返回 `JsonElement`，`NodeProvider.callList` 处理数组
  - `NamedId` 没有 `@Serializable`，`decodeList<NamedId>` 的 `runCatching` 静默吞掉异常返回空 → 加注解 + 单元测试 `discover_decodesTopLevelArray`
- [x] 模拟器：网易云（推荐歌单 3 卡 / 每日推荐 5 首 / 新专辑 / 排行榜）、塞壬（最新专辑 / 全部专辑各 3 卡）、QQ（推荐歌单 / 新歌 / 新碟 / 排行榜）、酷狗（推荐歌单 / 新歌 / 新碟 / 排行榜）。截图 `m9_discover_netease_sections_emulator.png`、`m9_discover_msr_albums_emulator.png`、`m9_discover_qq_emulator.png`、`m9_discover_kugou_emulator.png`
- [x] **真机 PD2339 首次验证发现页**：酷狗平台正常渲染。截图 `m9_discover_kugou_phone.png`。插件部署走 SAF（见 ADR-017b）
- [x] 点击专辑/歌单卡片 → 合集详情页（9.3 已接入 `onOpenCollection`，见下）
- [ ] 分区「加载更多」/ 下拉刷新（Rhine `load(tab, append)`）；目前每个分区只取首页 20 条
- [ ] 需要登录的分区（网易云登录后的「每日推荐」个性化）显示「登录后查看」而不是报错——插件层现在匿名也能返回，暂不处理

#### M9.1：曲库页按当前平台渲染（2026-12-29）

对齐 Rhine `MusicLibrary`：本地平台保持原 `LibraryScreen`（扫描的本地歌曲）；在线平台走 `OnlineLibraryScreen`——顶栏「曲库」+ 平台名 + 切换 / 刷新 → 账号卡 →「我喜欢的音乐」封面 + 预览（最多 3 首）+「查看全部」→「我的歌单」横向封面卡 → 合集详情。

- [x] `PlatformSession` 新增 `accountCurrent()` / `userPlaylistsCurrent()` / `likedSongsCurrent()`；按 capabilities 兜底（未声明 / 本地返回空）
- [x] 网易云：`userPlaylists` + `likedSongs`（`likelist` 取喜欢 id → 分页取歌）；实测 26 首喜欢 + 10 个歌单；歌单卡 → 合集详情 ✅
- [x] 酷狗：「我喜欢」不是普通歌单——是 `userPlaylists` 里 `type=0 && is_def=2` 的官方歌单，曲目走 `playlist_track_all_new`（对齐 Rhine `library.mjs`），`userPlaylists` 列表过滤掉这条避免和喜欢重复。实测 3 首喜欢 +「默认收藏」
- [x] QQ：`service.getUserPlaylists` / `service.getUserLikedSongs`（登录后才有数据）；真机账号触发上游 **code 20279「登录设备数已达上限」**，需在 QQ 音乐 App → 设置 → 登录设备管理清理后才能实测登录态内容；未登录引导已验 ✅
- [x] **播放降级**：`OnlinePlaybackController.playAllSkippingUnavailable()`——逐首串行解析，失败的跳过，全部失败才报错；曲库页（喜欢预览 / 歌单列表）用它（喜欢混 VIP 曲很常见），搜索 / 合集详情保持 `playAll` 全有或全无
- [x] 已知边界（数据侧非代码问题）：网易云账号非 VIP，「最后一页」「精卫」等 `No available source found`（unblock 替代音源也为 null）；酷狗 VIP 曲 `AUTH_EXPIRED`，非 VIP 曲可播
- [x] 真机 PD2339（release）：网易云 26 首喜欢 + 10 歌单、酷狗 3 首喜欢 + 默认收藏、QQ 未登录引导。截图 `m91_library_netease_phone.png`

#### M9.3：合集详情页（专辑 / 歌单 / 榜单，三平台，2026-12-29）

对齐 Rhine `SongSheetDetail` / `AlbumDetail`：路由 `collection/{providerId}/{kind}/{id}?title&subtitle`，一个页面按 `ref.kind` 分流（专辑 / 歌单 / 榜单），`title` / `subtitle` 是发现页卡片带过来的占位文案（元数据到达前头部不空白）。

- [x] 模型：`Album` / `Playlist` 加 `description`（详情页显示简介）
- [x] `CollectionDetailViewModel`：并发拉元数据 + 第 1 页曲目（`PAGE_SIZE = 50`，超时 15 s）；`loadMore()` 追加；监听 `platformSession.generation`——切平台时 `platformGone = true` 页面自动关闭（对齐 ADR-019），在途响应按 generation 丢弃；`play(songs, index)` → `OnlinePlaybackController.playAll`
- [x] `CollectionDetailScreen`：`MuseTopBar`（按 kind 显示「专辑」/「歌单」+ 返回 / 刷新）→ 封面头图 + 标题 + 副标题（歌手 / 创建者，primary 色）+「N 首 · 日期」+ 简介折叠 3 行可展开 + 「播放全部」→ 曲目列表（`SongRow`，当前在播高亮，trailing 序号或解析转圈）→ 底部自动加载下一页；空 / 失败 / 加载中各有分支
- [x] `PlatformSession.collectionCurrent(ref)` / `collectionSongsCurrent(ref, page, pageSize)`：按 `ref.kind` 分流到 `getAlbum` / `getPlaylist` / `getAlbumSongs` / `getPlaylistSongs`，本地平台返回 null / 空页
- [x] **QQ 插件 1.1.0 补四个 op**：`getPlaylist` 直调 `songListDetail` service（`body.response.cdlist[0]`，`songlist[]` 一次到齐本地分页；算法歌单匿名回 code 10 时带 `readWithCredential` 重读）；`getAlbum` / `albumSongs` 直调 `getAlbumInfo`（`response.data.list[]`，`mapSong` 兼容 `songmid` / `albummid` 平铺格式）；`mapAlbum` 补 `aDate` / `total_song_num` / `desc` / `company` / `genre`。**`setLegacyHttpTransport` 挪到 `create()` 入口**——之前只在 `ensureService` 里注册，匿名 op 不触发登录服务就报 `transport is not registered`
- [x] **酷狗插件 1.1.0 补四个 op**：歌单 id 用 `global_collection_id`（形如 `collection_3_509004757_37_0`，`playlist/track/all` 只认它——ADR-017 的猜测确认）；`playlistTrackAll` pagesize ≤ 100，`albumSongs` pagesize **≤ 50**（实测 100 → 20010 invalid param）；`buildSong` 兼容 `playlist_track_all` 格式（`name` 是「歌手 - 歌名」且无 `songname` 时按 `" - "` 拆，歌手优先 `singerinfo[]`）；`getAlbum` 的 `album_detail` 不带曲目数 → 多调一次 `albumSongs pagesize:1` 取 `total`
- [x] **网易云插件修分页 bug**：上游 `playlist_detail` 写死 `n: 100000` 一次返回全部（`limit` / `offset` 不生效），之前第 2 页返回和第 1 页一样、`more` 错 → 改本地切片；`mapAlbum` / `mapPlaylist` 补 `description`
- [x] 桌面回归：`qqmusic collection`（歌单 263 首分页 ✅ / 专辑 20 首 ✅）、`kugou collection`（歌单 22 首分页 ✅ / 专辑 6 首 ✅）、`netease collection`（歌单 41 首 5+5 ✅ / 专辑 4 首 ✅）；`kugou all` / `qqmusic search·playlists·discover` 回归全过
- [x] 模拟器：网易云「那些宿命感拉满的纯音乐」（41 首 + 简介）、QQ「包好听的呀」（263 首，`<br>` 换行，韩文曲目）、酷狗歌单「摆脱无聊」（16 首 · 2019-08-04）、酷狗专辑 SHEN（周深，6 首 · 2026-12-29）、**「播放全部」→ MiniPlayer「Enough / 周深 · 酷狗音乐」**。截图 `m93_collection_netease_emulator.png`、`m93_collection_qq_emulator.png`、`m93_collection_kugou_emulator.png`、`m93_album_kugou_emulator.png`
- [x] **真机 PD2339 三平台全部验证**（release 包 + SAF 导入插件）：网易云「今天从《精卫》听起|私人雷达」（34 首）、QQ「幽棂拾色」（92 首）、酷狗「经典老歌」（212 首 · 2026-05-29 + 简介）。截图 `m93_collection_netease_phone.png`、`m93_collection_qq_phone.png`、`m93_collection_kugou_phone.png`
- [x] **修酷狗发现页推荐歌单封面空白**：插件 `coverUrl` 返回的是 `http://c1.kgimg.com/...`（明文），App 的 `network_security_config.xml` 白名单只有 `kugou.com` 没有 `kgimg.com`，Coil 被拦。两处都修：插件 `coverUrl()` 把 `http://` 升级成 `https://`（CDN 支持），白名单补 `kgimg.com` 兜底。截图对比 `m93_kugou_discover_cover_before_phone.png` → `m93_kugou_discover_cover_phone.png`
- [x] **榜单从发现页「排行榜」点进去**：QQ / 酷狗的 `getPlaylist` 之前不认 `top:` / `rank:` 前缀（`playlistSongs` 认），合集页第一步就 `NOT_FOUND`。QQ 加 `top:` 分支读 `toplistSongsResult().body.toplist`，酷狗加 `rank:` 分支从 `rank/list` 按 `rankid` 找；网易云榜单 id 本身就是歌单 id，不用改。QQ 顺手加 `coverUrl()` 把 `http://y.gtimg.cn` 升级 https。桌面 `rank` 命令三平台全通（QQ 飙升榜 100 首 / 酷狗 TOP500 500 首 / 网易云飙升榜 99 首 + 简介）
- [ ] 合集内搜索 / 排序 / 收藏到曲库

#### M9.4：音乐来源 + 插件市场（2026-12-30）

对齐 Rhine 设置里的「音乐平台」和「插件管理」两页（用户提供截图）：**音乐来源**是 2 列平台卡网格（当前平台左侧竖条 + 右上「当前平台」，卡底登录态）→ 末尾「+ 第三方平台插件」入口 → 两行说明；**插件管理**是单页两段（01 插件市场 / 02 已安装），不是 tab。

- [x] **数据层** `core/plugin/PluginMarket.kt`：`MarketEntry` 对齐 Rhine `index.json`（`id/name/description/version/publisher/license/path/entry/files/package{url,size,sha256}`）；`refresh()` 拉索引（`HttpURLConnection` 15 s 超时，支持 `file://` 本地联调）；`install()` 优先 `package` 附件（临时文件 → size / SHA-256 校验 → `PluginPackageInstaller.install(InputStream)` 走既有全部安全校验），无 `package` 时按 `path + files` 拼 ZIP 兜底；`MarketInstallState`（Idle / Downloading(进度) / Done / Failed）
- [x] **ViewModel** `PluginViewModel` 扩展市场状态：`marketIndex` / `marketLoading` / `marketInstalling` / `editingMarketUrl` / `refreshMarket()` / `installFromMarket()` / `marketState()`（NotInstalled / Installed / Update）/ `setMarketUrl()` + 版本比较
- [x] **音乐来源页** `MusicSourcesScreen`（路由 `sources`）：2 列平台卡——publisher 小字 / 当前平台边框 + 左竖条 + 右上标签 / 名称 / 一句话描述 / 分隔线 /「未登录 / 可选择后扫码」或「无需登录」；未就绪（初始化中 / 出错）整卡降透明度 + 状态文案；「+ 第三方平台插件 →」入口；底部「切换平台会停止当前播放…」「支持歌单编辑：…」（从 capabilities 计算）
- [x] **插件管理页** `PluginMarketScreen`（路由 `plugins`）：「01 插件市场 MARKETPLACE」→ 导入插件包 / 刷新 / 市场地址（点击弹窗改 URL）→「已载 N 个插件」→ 每条 `id / 市场版本 X / 已安装 Y` + 右侧竖排「重新安装」「账号登录」+ 下载进度 / 失败原因；「02 已安装 INSTALLED /N」→ 名称 + 已启用状态点、`id / 版本 / 发布者`、横排「详情 | 卸载 | 禁用」；底部「插件下载到应用数据目录；禁用后不会加载。」
- [x] **入口**：「我的」页改为「音乐来源 · 当前平台 →」「第三方平台插件 · 插件市场 / 安装与管理 →」两行；搜索 / 发现页的 `PlatformSwitcherDialog` 加「音乐来源…」按钮，未就绪项禁用并显示状态；`Routes.SOURCES` / `Routes.PLUGINS`
- [x] **平台列表改成已启用插件全集**：`PlatformSession.platforms = combine(providerRegistry.status, pluginRegistry.plugins)`——显示所有已启用插件（不再只显示 READY），`PlatformEntry.ready / statusLabel` 决定能否切换；`ProviderDescriptor` 加 `detail / publisher`，`NodeProvider` 从 manifest 填充
- [x] **市场索引脚本** `scripts/build-market.mjs`：扫 `build-plugins/*.museplugin`，每 id 取最高版本（排除 echo 测试插件），读 `plugins/<id>/plugin.json` 展示字段，生成 `market/index.json` + 复制包到 `market/packages/`；`market/` 可 `file://` 联调或整目录推送 GitHub 当市场仓库
- [x] **修 UI 重叠**（模拟器实测发现三处）：① `LazyVerticalGrid` / `LazyColumn` 的 `item {}` 是 Box 语义，多个子元素直接平铺会叠在一起——音乐来源页底部说明、插件管理页 4 处 item 全部包进 `Column`；② 平台卡「当前平台」竖条从 `Box` 叠加改成 `Row[竖条 | Column]`；③ publisher 与「当前平台」用 `SpaceBetween + weight(1f, fill=false) + Ellipsis`，不再和标签重叠
- [x] **市场地址显示**：标签与 URL 拆两行（URL 是超长不可折行 token，放同一行会被整体挤到第二行再被 `maxLines=1` 裁掉，只剩「市场地址：」）
- [x] **模拟器验证**：`file://` 需放应用私有目录（`/sdcard/` 分区存储 EACCES）——`run-as` 复制到 `files/market/` 后用 `file:///data/data/com.muse.android/files/market/index.json`；市场加载「已载 4 个插件」（kugou 1.1.0 / msr 1.0.0 / netease 2.0.0 / qqmusic 1.1.0），点「重新安装」→ 下载 → SHA-256 校验 → 替换 → snackbar「已安装 塞壬唱片 v1.0.0（替换旧版）」→ `files/plugins/msr` 时间戳更新 ✅。截图 `m94_sources_emulator.png`、`m94_plugins_emulator.png`、`m94_market_loaded_emulator.png`、`m94_market_installed_emulator.png`
- [x] **直接读 Rhine 插件市场**（用户要求；市场仓库 `MikeQu223/Rhine-Plugin-Market` → 重定向到 `Rhine-Music-Database/Rhine-Plugin-Market`）：`DEFAULT_INDEX_URL = https://raw.githubusercontent.com/Rhine-Music-Database/Rhine-Plugin-Market/main/index.json`；索引 6 个插件（netease 2.1.9 / qq 2.1.0 / kugou 2.1.1 / bodian 0.1.8 / bilibili 1.9.1 / rymusic 0.5.4），条目只有 `files` 清单没有 `package` 附件 → 走 `installFromFiles` 逐个下载拼 ZIP。**网络回退**：真机直连 raw.githubusercontent 被 reset，`refresh()` 在默认地址失败时自动依次试 jsDelivr 镜像（`gcore → testingcf → fastly`，实测直连可用；成功后把实际可用地址记为基址，UI「市场地址」会显示它）；自定义 / `file://` 地址不自动改写
- [x] **Rhine v2 插件兼容层** `scripts/rhine-compat.src.cjs` → esbuild 打包成 `app/src/main/assets/nodejs/rhine-compat.cjs`（`scripts/build-rhine-compat.mjs`，含 `qrcode` 依赖，175 KB）：Rhine 插件导出 `{ create(host) }`、位置参数 `dispatchNative(op, args[])`、统一 Entity/Track/Page 模型；兼容层提供 `host` 适配（`cookies()/acceptCookies()/env()/delay()/diagnostics/secretState()/authenticated()/resolveSystemProxy()`）、MUSE op ↔ Rhine op 翻译、模型映射（Track→Song、Entity→Album/Artist/Playlist、PlaybackSource 枚举大写、LyricsDocument、Account）、**自适应 offset 分页**（按返回的 `rawCount` 推进、按 MUSE 请求的 page×pageSize 切片，兼容 netease search 30 / likedSongs 100、qq 20、kugou 30、bilibili 20 等不同页大小；合集曲目用 `detail()` 返回的完整曲目本地分页——netease/qq 的 `trackPage` 只支持 artist，bilibili 的 `trackPage` 只支持 UP 主）、`loginBegin` 只有 `qrText` 时用 `qrcode` 生成 PNG data URL、错误归一（401/authExpired→AUTH_EXPIRED、429→RATE_LIMITED、400/404 等）
- [x] **Rhine v2 运行时契约**：`create(host)` **每次请求重新调用**（酷狗/QQ 会在 create 时快照 cookies）；`secretState.X` ↔ cookies `__X` 持久化（QQ `__qqSessions`、酷狗 `__kugou`、rymusic `__ytOAuth`，JSON 字符串存进 CredentialStore，`host.cookies()` 取用时还原对象）；Rhine v2 插件透传该 Provider **全部凭据**（`DefaultNodeBridge` credentialFields=null）——bilibili 需要 `bili_jct`/`DedeUserID`、bodian 需要 `bodian_uid`、netease 需要 `__csrf` 等
- [x] **宿主 API 2.0**：`PluginPackageInstaller.HOST_API` / `NodeJniBridge.HOST_API_VERSION` 从 1.0 → 2.0（Rhine 要求 `>=2.0 <3.0`；MUSE 老插件 `>=1.0` 仍兼容）；`PluginManifest` 补 `runtime / operations / library / requiresClient`，`isRhineV2()`；`NodeProvider` 的 `login.methods` 兼容数组与单对象两种写法（kugou/bodian/bilibili 是单对象）；安装器校验 `runtime.platforms`：不含 `android` 的插件直接拒绝（rymusic 仅 windows/macos/linux，且需要 Node≥20 API / `\p{}` / 被禁内置模块 → Android 上不支持）
- [x] **worker 适配**：允许 Rhine 插件需要的 `vm / module / child_process / worker_threads / fs-promises / stream-web / util-types / diagnostics_channel / perf_hooks` 等内置模块；无 ICU 的 Node18 上给 `TextDecoder` 加兜底（`fatal`/gb18030 不可用时降级，避免 netease 模块加载 `ERR_NO_ICU`）、补 `Headers.getSetCookie`；`ping` 在 worker 统一应答（Rhine 插件没有 ping op）；失败响应也把 `cookieUpdates` 提到顶层；新增 `__reload` 热重载（`NodeProviderManager` 在安装/升级/重新安装（目录 mtime 变化）/启停后自动 reload + 重新注册 Provider，无需重启 App）
- [x] **启动竞态修复**：`NodeProvider.initialize()` 等 `bridge.isReady`（≤35s）再 ping、`ProviderRegistry.INIT_TIMEOUT_MS` 15s→40s、`NodeProviderManager.waitForReady` 10s→30s、`PlatformSession` 启动时等保存的平台进入 READY/ERROR（≤25s）再 resolve（以前会被初始化中的平台误判回退「本地音乐」并覆盖保存值）；未注册的已启用插件卡片显示「初始化中」
- [x] **平台列表口径（用户要求）**：「音乐来源」只显示**已安装且已启用**的插件平台；未安装的插件不出现，从市场安装后才出现，卸载/禁用即消失；同名平台按显示名去重保留版本更高者（Rhine `qq` 2.1.0 与旧内置 `qqmusic` 1.1.0 都叫「QQ 音乐」，只显示 Rhine 版；旧插件仍可在插件管理里停用/卸载，`resolve()` 也不会再默认落到被隐藏的旧插件）；底部「支持歌单编辑」/登录态只统计已启用插件，并识别 Rhine 的 `capabilities.mutations.{likeSong,updatePlaylistTracks}`（真机安装 bilibili/bodian 后显示「网易云音乐、哔哩哔哩音乐、波点音乐」）
- [x] **市场稳健性**：`refresh()` 加请求序号，旧请求（默认 GitHub 超时）不再覆盖新地址的成功结果；`install()` 一进入就置 Downloading（挡并发 & 显示进度），`installFromFiles` 每下完一个文件更新进度
- [x] **真机 PD2339（release 2.0 arm64）验证**：默认市场回退到 `gcore.jsdelivr.net` → 「已载 6 个插件」；从市场安装 `bilibili 1.9.1`、`bodian 0.1.8` → snackbar「已安装 波点音乐 v0.1.8」→ worker 自动热加载（`loaded bilibili 1.9.1` / `loaded bodian 0.1.8`）；`音乐来源` 页安装前只有 3 个已安装平台 + 本地，安装后出现哔哩哔哩/波点（共 6 卡）；切到哔哩哔哩 → 搜索「Jay」→ 50 首 → 点播 → `dumpsys media_session` 显示 `state=PLAYING(3)`、position 20.9s、metadata 为 B 站歌曲（经插件内 127.0.0.1 本地代理，`network_security_config` 放行 localhost 明文）。截图 `m94_sources_phone.png`、`m94_bili_search_phone.png`、`m94_bili_playing_phone.png`
- [x] **模拟器验证（Rhine 全 6 插件）**：`file://` LF 镜像（`.build-logs/rhine-market-mirror`，逐文件 SHA-256 校验；Windows checkout 的 CRLF 会使 plugin.cjs 大小不符，必须先规范成 LF）安装 netease 2.1.9 / qq 2.1.0 / kugou 2.1.1 / bodian 0.1.8 / bilibili 1.9.1，全部在 Node worker 加载成功；发现页（netease/qq/kugou/bodian/bilibili）、搜索、歌单合集（netease 41 首 / qq 99 首 / kugou 195 首 / bodian 177 首分页正确）、B 站播放（本地代理 `state=PLAYING`）均验证；`rymusic` 安装被「不支持 Android」拦截。QQ 大歌单（1647 首）在模拟器偶发 `getSongListDetail` 上游 500（PC 同歌单 1 秒成功，属模拟器到 QQ qzone 接口线路问题）；QQ/酷狗每日推荐等需要登录的分区正确显示「401 请先登录」；`china_ip_ranges.txt` 有一条无害的 fallback ENOENT 告警
- [x] **市场列表屏蔽不适用 Android 的插件**：索引本身不带平台信息，`refresh()` 解析索引后并行预取各条目 `manifest.json`（10~20 KB，8 s 超时）解析 `runtime.platforms` / `requiresHost`，得出 `MarketCompat`（Ok / Incompatible(原因) / Unknown）；**`filterCompatible` 把 Incompatible 条目（如 rymusic）直接从市场列表移除**（不是置灰显示），`_index` 只发布可见条目；预取失败保持 Unknown（保留条目，安装器仍兜底拒绝）。`compat` 仍保留全部条目的判定结果便于排查；`UI` 侧 `marketCompat` 仅作兜底提示
- [x] **插件「详情」弹窗**：`PluginDetailDialog` 一行一字段（ID / 版本 / 状态 / 发布者 / 许可 / 宿主要求 / 支持平台 / 入口 / 能力列表 / 账号 / 目录），取代原来挤成一行的行内展开
- [x] **自定义市场地址持久化**：`SettingsRepository.marketIndexUrl`（DataStore）保存用户手改的地址，`PluginViewModel` 启动回填（`CompletableDeferred` 保证第一次 `refreshMarket` 在回填之后）；默认地址 / 镜像回退不持久化，每次启动重新探测（raw 优先，上次成功的镜像提到候选最前）；对话框加「恢复默认地址」，页面标签区分「默认 Rhine 市场」/「自定义」
- [x] `marketLoading` 并发序号：多次快速刷新只有最后一次落下 `loading=false`；`indexUrl` / `customIndexUrl` 改为 `StateFlow`，镜像回退后 UI 地址即时更新
- [x] 音乐来源卡登录态允许 2 行 + 省略（长昵称不再被截成「已登录 · 用户」）
- [x] **验证**：模拟器（debug）——市场回退 gcore 后 rymusic 显示不兼容且安装按钮禁用；详情弹窗（塞壬唱片 20 项能力/账号/目录）；自定义地址写入 DataStore、杀进程重启仍保留、点「恢复默认地址」后清除并回到默认标签。真机 PD2339（release 2.0 arm64）——市场回退 gcore「已载 6 个插件」、rymusic 不兼容禁用、网易云详情弹窗（ID/版本 2.0.0/就绪/发布者/许可/宿主要求/入口/20 项能力/账号 用户 ****/目录）。截图 `m94_market_prescreen_emulator.png`、`m94_plugin_detail_emulator.png`、`m94_market_prescreen_phone.png`、`m94_plugin_detail_phone.png`
- [ ] `likeSong` / `addToPlaylist` 目前没有 UI 调用；`likeSong` 已映射到 Rhine `mutate('/like')`，`addToPlaylist` 返回 UNSUPPORTED（Rhine 各插件歌单编辑路由不统一）
- rymusic（B站 & YouTube 聚合）Android 不可用（manifest 仅桌面平台 + Node≥20 API + `\p{}` 正则 + 被禁内置模块）：市场列表预筛显示不兼容并禁用安装，安装器也会拒绝

| 步骤 | 内容 |
| --- | --- |
| 9.1 | List 模式（默认，始终保留） |
| 9.2 | 2D Gallery 唱片墙（`LazyVerticalGrid`，封面 + 唱片脊标题） |
| 9.3 | ~~唱片详情 → 专辑详情页~~ → 合集详情页（专辑 / 歌单 / 榜单，三平台）✅ |
| 9.4 | 专辑俯瞰视图（2D 网格 + 缩放） |
| 9.5 | 按歌手 / 年份筛选；搜索定位（"音源筛选"已被平台切换取代） |
| 9.6 | **评估** 3D：Filament（Apache-2.0）可行性 vs 成本；低性能设备降级路径；异常回退 2D |
| 9.7 | Git 提交 |

### M9.5：蔚蓝档案（Blue Archive）风格 UI 重做（2026-12-30）

> 用户要求：把之前所有 UI 推倒重来，还原蔚蓝档案风格，参考 `https://github.com/Tommhy0/ba-frontend-style`（v3.4.0，BA-inspired 设计规范，非官方）。
> 落地规范见 [MUSE_BA_DESIGN_SYSTEM.md](MUSE_BA_DESIGN_SYSTEM.md)；本文只记实施与验证。

- [x] **设计系统（`core/design` 全部重写）**：`BaColors`（Navy #2D4C72 / Ink #2D4664 / Cyan #72DAFF / Pale #EAF4FF / YellowFill #FFD340 / Sky #EAF4FB / Paper …）；`MuseTheme` 固定 BA 浅色主题（不再跟随系统深色；`themeMode` 仅兼容保留），Material 色板、圆体粗字重 + 负字距 Typography、纸片感圆角；`BaMotion`（按下 0.95 / 167ms、背景呼吸 1.25s）；`PlayModeStyle` / `PrismColors` 映射到 BA 色板
- [x] **BA 组件**：`BaBackground`（浅蓝渐变 + 网格 + 交点十字 + 细点 + 宽斜向亮带 + 两层 0.2↔0.5 呼吸，尊重减少动效）、`MuseTopBar`（白底 + 左侧三角拼片 + 藏青粗标题 + 短黄线 + 浅蓝圆角返回键）、`MuseBottomNav`（半透明白底 + 顶部青线 + 藏青标签 + 黄色选中下划线 + 系统导航栏安全区）、`BaCard`（白底圆角 + 连续青蓝斜边 + 左下浅蓝三角 + 右侧渐淡拼片）、`BaSlantCard`（斜切强调卡）、`BaButton`（青蓝/浅蓝/白/黄/文字五种；斜切底 + 斜向高光 + 按下缩放；禁用去高光）、`BaIconButton`、`BaTag`、`BaChip`、`BaTextField`、`BaSwitch`、`BaNotice`、`BaSectionHeader`（藏青斜切章节牌 + 青边）、`BaDialog`（黑遮罩 + 浅灰面 + 标题带 + 黄线 + 关闭叉 + 可滚动内容 + 右下按钮）、`BaEmptyState`、`BaLoading`；`SongRow` / `AlbumCard` / `SourceBadge` / `GlassPanel` / `NowPlayingIndicator` 全部 BA 化（保留旧签名，新增 `index` / `durationText` 等可选参数）
- [x] **品牌标题标志**：按 `ba-frontend-style` 所附 `bluearchive-logo` 生成器算法（蓝字 / 光环 / 深字 / 交叉 / 透明挖空）用 Python PIL 离线导出 `core/design/.../drawable-nodpi/muse_logo.png`（635×397，`MU` 品牌蓝 + `SE` 深色 + 光环 + 交叉）；`BaBrandLogo` 只在首页顶栏出现一次；launcher 图标重绘为 BA 风（白斜切卡 + 青边 + 浅蓝三角 + 黄线 + 藏青 M + 蓝光环）
- [x] **根壳层**：`MuseApp` 以 `BaBackground` 铺底（全程序只画一次）、透明 Scaffold、底部 `MiniPlayer + MuseBottomNav`；`MainActivity` 用浅色系统栏（深色状态栏/导航栏图标）、启动窗口底色 `#EAF4FB`
- [x] **首页（新增，原为占位页）**：`HomeScreen` + `HomeViewModel` + 首页专用顶栏（`BaBrandLogo` + slogan + 音乐来源入口）→ `BaSlantCard` hero（「把喜欢的歌，装进自己的空间。」+ 当前平台 + 开始探索 / 搜索歌曲）→ 继续播放（当前曲目卡，播放/暂停/下一首/点卡进全屏；无曲目引导去发现）→ 2×2 快捷入口（发现 / 曲库 / 搜索 / 音乐来源）→ 最近播放（`play_history` → `songs` 回表，序号 / 时长 / 平台标签 / 当前曲目指示；本地直接播、在线先 `PlatformSession.switchTo` 再走共享 `OnlinePlaybackController`，错误/提示用 `BaNotice`）
- [x] **页面重做**（业务逻辑 / ViewModel / 回调 / 文案语义保持不变）：
  - 发现页：固定顶栏（切换 / 刷新）→ 概览斜切卡 → 章节牌分区（01..）→ 歌曲 `SongRow` / 专辑歌单 `AlbumCard` → 真实可用的「更多/收起」展开本区已加载歌曲（不伪造分页；`section.more` 用 tag 提示）→ 加载 / 失败重试 / 空态 / 不支持发现
  - 搜索页：固定搜索栏（`BaTextField` + 青蓝「搜索」+ IME 提交 + 清除 X）→ 结果计数行（loading spinner / 取消）→ `SongRow`（序号 / 平台标签 / 时长 / 解析 spinner）→ 最近搜索本地 chips（rememberSaveable，内存级）→ 平台切换 `BaDialog`（当前高亮 / 未就绪禁用 / 状态 / 音乐来源… / 取消）
  - 曲库（本地）：概览斜切卡（歌曲数 / 扫描结果 / 黄色播放全部）→ 歌曲行（序号 / 本地标签 / 时长 / 当前播放）→ 扫描中 / 空态 / 权限错误引导；新增只读 `@EntryPoint` 取 `PlayerController` 显示当前曲目并支持播放全部
  - 曲库（在线）：已登录账号卡 / 未登录引导卡（去登录）→ 喜欢的音乐（数量 + 播放全部 + 预览 + 还有 N 首）→ 我的歌单（`AlbumCard`）→ 不支持 / 加载 / 错误 / 空态
  - 合集详情（专辑 / 歌单 / 榜单）：`BaSlantCard` 头部（封面 / 类型 tag / 标题 / 元数据 / 折叠简介 / 黄色播放全部）→ 曲目列表（序号 / 时长 / 来源或试听 tag / 当前播放 / 解析 spinner）→ 自动翻页 + 「加载更多」兜底 + 已显示全部 → 加载 / 错误重试 / 空态
  - 我的：当前平台 / 账号 hero（`BaSlantCard`）→ 音乐来源、第三方平台插件入口 → 外观：静态「蔚蓝档案 · 浅色」（色卡条，移除深色 / 跟随系统选项）+ `BaSwitch`「减少动效」→ 保留 `onLogin` 账号与登录入口
  - 音乐来源：2 列网格；当前平台浅蓝底 + 深青边 + Cyan「当前平台」tag；其余 `BaCard`；未就绪降透明显示状态；登录态 2 行；第三方插件入口 `BaSlantCard`；只统计已启用插件逻辑与页脚说明原样
  - 插件管理：`BaSectionHeader` 01 市场 / 02 已安装；市场地址卡（默认/自定义 tag + URL，点开 `BaDialog`：恢复默认 / 保存并刷新）；条目（名称 / id / 市场版本 / 已安装版本 / 描述 / 自绘进度 / 失败与不兼容提示 / 更新·安装·重新安装·账号登录）；已安装条目（状态点 + 详情 / 卸载 / 禁用·启用）；详情 `BaDialog`（ID / 版本 / 状态 / 发布者 / 许可 / 宿主要求 / 支持平台 / 入口 / 能力 / 账号 / 目录）
  - 登录：`BaSlantCard` hero + 白卡二维码 + 状态标签 + 等待/有效期/刷新/取消/返回 + 错误提示 + 账号卡；解码与轮询逻辑未动
  - 迷你播放条：64dp 白色上圆角卡 + 左青边 + 顶部青蓝进度线 + 圆角封面 + 藏青标题 + 青蓝渐变圆播放钮 + 下一首；全屏播放页：`BaBackground` 底 + 顶栏（关闭 / 正在播放 / 封面↔歌词）+ `BaSlantCard` 封面 + 大标题 + 来源 tag + 自绘可拖动进度条（青蓝已播 + 白钮青环）+ 控制坞（随机 / 上一首 / 64dp 青蓝播放钮 / 下一首 / 循环，选中态品牌蓝 + 黄点）+ 替代音源 `BaNotice`
  - 歌词：当前行白卡 + 青条 + 藏青 ExtraBold，其他蓝灰；自动滚动 / 点行 seek / 偏移校准（−0.5s / 偏移胶囊 / +0.5s / 重置）/ 导入 .lrc / 空态 / 错误 / 加载全部保留
- [x] **市场直接屏蔽不适用 Android 的插件**（用户要求「直接屏蔽掉」）：`refresh()` 解析索引后并行预取各条目 manifest 判定 `MarketCompat`，`filterCompatible` 把 `Incompatible`（如 rymusic：仅 windows/macos/linux）从市场列表移除（`_index` 只发布可见条目；`已载 N 个插件` 由 6 → 5）；`Unknown`（manifest 拿不到）保留条目、安装器仍兜底拒绝；`compat` 全量保留供排查，UI 侧兜底提示保留；单测断言 `filterCompatible` 过滤结果
- [x] **验证**：`:app:compileDebugKotlin` 0 error；`gradlew test` 全过；debug 装模拟器逐页验收：首页 / 发现（QQ 401 提示 + 重试）/ 曲库在线未登录引导 / 曲库本地空态 / 搜索与结果 / 平台切换弹窗 / 哔哩哔哩搜索「Jay」50 首点播 `state=PLAYING(3)` / 迷你播放条 / 全屏播放页 / 歌词空态 / 我的 / 音乐来源 7 卡 + 当前平台高亮 / 插件管理「已载 5 个插件」（rymusic 已隐藏）/ 插件详情弹窗 / 登录二维码页 / 网易云歌单合集 403 首 / 首页最近播放跨平台点播（切到酷狗 `state=PLAYING(3)`）；release arm64 装真机 PD2339：首页、插件管理「已载 5 个插件」（网易云/酷狗显示可更新、QQ 显示安装）。截图 `docs/screenshots/m95_*`（模拟器 15 张 + 真机 4 张）
- [x] **真机大字体截断优化**（用户追问「截断是不是可以优化一下」）：按 BA「长标题允许换行、高度随内容增长，不剪掉标题去保住固定高度」原则放宽关键文本：`SongRow` 标题/副标题 2 行、`AlbumCard` 标题/副标题 2 行、合集头标题 3 行/副标题 2 行/元数据 3 行、全屏播放页标题 3 行/歌手 2 行、音乐来源卡 publisher 2 行（QODER LOCAL 不再截成「QODER L…」）/描述 3 行（「…替代音源」完整）、市场 URL 3 行、在线曲库账号昵称 2 行、平台切换弹窗平台名 2 行、首页继续播放标题/歌手 2 行、快捷入口副标题 2 行；另外首页 hero 去掉重复 slogan、快捷入口文案缩短为「切换平台 / 插件」。行高随内容增长（`heightIn(min)`）。真机 PD2339 复验：来源页 `QODER LOCAL` 两行完整 + 网易云描述三行完整；搜索「jay」（哔哩哔哩）长标题两行展示；发现页两行标题正常；模拟器全屏播放页 3 行标题不挤压控制坞（封面区自适应）。截图 `m95_sources_phone.png`、`m95_search_results_phone.png`、`m95_discover_phone.png`、`m95_player_emulator.png`
- [x] **BA 开屏动画 + 全局点击光效**（参考用户提供的 SoraTune 演示 HTML，只取效果不取品牌）：
  - **点击光效 `BaClickFxBox`**（`core/design`）：包在应用根节点（`MuseApp`）与 `BaDialog` 内部（弹窗是独立窗口，主窗口覆盖不到）。在 `PointerEventPass.Initial` 观察按下沿生成粒子、不消费事件，所以不影响任何点击；粒子为青蓝外环（r 4→46dp，α0.9）+ 白内环（r 2→30dp，α0.75）+ 6 枚粒子（偶数三角、奇数十字；角度均匀±抖动，速度每帧 ×0.92，寿命 24–38 帧；颜色 i%3==0 黄 #FFD340、i%2==0 青蓝 #72DAFF、否则深蓝 #128AFA）。帧循环用 `withFrameNanos`，无粒子时挂起不耗帧；`LocalReduceMotion` 时整体禁用。
  - **开屏 `BaSplashScreen`**（`core/design`，总 1.4s，可点按跳过）：① 0–460ms 24 枚三角碎片从四周聚向中心，斜向幕布由 #EAF4FB（与系统启动底同色）淡入到青蓝渐变并画斜向白色网格线；② 160–960ms 光环徽标（椭圆光环 + 旋转虚线外环 + 斜向十字光 + `muse_logo` 位图 + 黄色菱形 + 7 根均衡器小柱 + 副标 + 黄色加载条）；③ 960–1400ms 幕布纵向压扁到中线（easeInOutQuart）露出 App，中线白色闪光。动画值只在 `graphicsLayer` / `Canvas` 绘制阶段读取（不触发重组），副标用 `rememberTextMeasurer` 只测一次；`rememberSaveable` 保证配置变化不重播；`LocalReduceMotion` 时直接跳过。
  - **启动衔接**：Android 12+ 系统开屏改为同色底 `#EAF4FB` + 透明图标（`values-v31/themes.xml` + `drawable/splash_icon_empty.xml`），不再出现独立的静态「M」图标页；`MuseApp` 首帧只画开屏，`LaunchedEffect` 等两帧后再挂载应用内容（`appReady`），开屏期间 `BaBackground(animate = false)` 暂停背景呼吸把帧预算让给动画。模拟器冷启动 `am start -W` TotalTime 5659ms → **4238ms**；真机 PD2339 约 420ms。
  - **Profile 文案**：「外观与交互」副标去掉「深色 / 跟随系统」字样，改为「固定浅色主题，界面始终是浅蓝白卡风格」。
  - **验证**：`:core:design` / `:app` 编译通过；模拟器抓到碎片帧与首页帧；徽标阶段用临时放慢版（4.4s）抓帧确认布局（均衡器柱原压在字标上 → 已下移到字标下方），抓完恢复 1.4s 正式值重编；真机 release 验收：冷启动首帧即 #EAF4FB 纯底无静态图标页、进入 Compose 动画后到首页；主页空白处点击出现双环 + 黄/青粒子（`m95_click_fx_phone.png`）；平台切换弹窗内点击同样有光效且弹窗功能正常（`m95_click_fx_dialog_phone.png`）；「我的」页新文案已显示。截图 `m95_splash_start_phone.png`（真机开屏起始帧）、`m95_splash_emblem_emulator.png`（放慢抓帧，徽标阶段）。
- 说明 / 限制：BA 风格固定浅色（不再提供深色 / 跟随系统；`ThemeMode` 与 DataStore 字段保留兼容、Profile 不再展示）；「最近搜索」为内存级 `rememberSaveable`（不落盘）；发现页「更多」只展开本区已加载歌曲（不新增翻页请求）；歌词底栏新增「导入 .lrc」快捷入口；暂停时拖动进度条 UI 本地保留目标位置直到重新播放（`PlayerController.seekTo` 未乐观更新）；`SearchViewModel` 仍会吞 `CancellationException`，搜索页 UI 层按关键词过滤避免旧请求错误闪现（根因待改 VM）；极长标题在放宽后的行数上限（2~3 行）之外仍会省略号收尾；歌单卡高度随标题行数略有差异

### M10：完善与发布

| 步骤 | 内容 |
| --- | --- |
| 10.1 | 真机兼容性（至少 2 台不同厂商/版本） |
| 10.2 | 后台播放稳定性（锁屏 1 小时、来电、蓝牙切换） |
| 10.3 | 内存：大曲库（10k 首）扫描和滚动 |
| 10.4 | 异常处理：Provider 全部失败、无网络、权限拒绝 |
| 10.5 | 隐私：权限最小化；无遥测；凭据加密 |
| 10.6 | Room 迁移策略文档 |
| 10.7 | 定时停止、播放控制预设、文本缩放 |
| 10.8 | Release 签名 APK；`apksigner verify` |
| 10.9 | 发布前检查清单 |
| 10.10 | Git tag `v1.0.0` |

## 3. 风险登记

| 风险 | 影响 | 概率 | 缓解 |
| --- | --- | --- | --- |
| GitHub 网络不稳定 | Gradle 依赖下载慢/失败 | 中 | 已验证 google/mavenCentral 可达；raw.githubusercontent 需重试 |
| 真机未连接 | M2 起无法真机验证 | 高（当前） | 用户连接手机；或安装模拟器 |
| Git 未安装 | 无法版本控制 | 高（当前） | M2 前安装 |
| Hilt/KSP 与 Kotlin 版本不兼容 | 编译失败 | 中 | M2 时核对官方兼容性表 |
| **逆向 API 失效**（平台风控 / 上游停更） | 对应 Provider 不可用 | **高**（长期必然） | Provider 隔离，单个失效不影响其他；UI 明确提示"该音源暂不可用"；脚本可随 APK 更新 |
| **Node 运行时崩溃 / 死循环** | 整个 APP 可能被杀 | 中 | Node 在独立线程 + 超时；**同进程不可重启**（`node::Start` 不可重入，ADR-027），崩溃后需重启 App；彻底解法是独立进程 + AIDL，暂不做 |
| **APK 体积**（libnode 30–40 MB/ABI + 脚本） | 60–90 MB | 确定 | 只打 arm64；脚本 esbuild 压缩；可选"精简版"不含 Node |
| **NDK / libnode 兼容性** | M8.0 受阻 | 中 | 核实预编译库的 NDK 版本；16KB page size 已在官方 PR #154 修复 |
| **登录风控**（账号被平台限制） | 用户账号风险 | 中 | 文档明确告知；不自动重试登录；凭据本地加密 |
| **法律 / 分发** | 不能上架商店 | 确定 | 用户已确认个人使用；README 明确声明 |
| minSdk 26 与 Compose blur 等新 API | 低版本降级 | 确定 | `Build.VERSION.SDK_INT >= 31` 判断 + 降级样式 |
| 大曲库性能 | 卡顿 | 中 | M6 用 Paging 3 + 索引 |
| Android 后台限制（厂商杀后台） | 播放中断 | 中 | 前台服务 + 电池优化白名单引导（M10） |

## 4. 工程纪律检查清单（每个里程碑结束前）

- [ ] 所有新增/修改的文件都有实际用途，没有空目录
- [ ] `gradlew assembleDebug` 成功
- [ ] 相关单元测试通过
- [ ] 真机验证（M2 起）
- [ ] Git 提交，信息说明"修改了什么、为什么、如何测试、如何回滚"
- [ ] 没有覆盖用户未提交的修改
- [ ] 没有虚构 API 能力、音源接入、构建结果
