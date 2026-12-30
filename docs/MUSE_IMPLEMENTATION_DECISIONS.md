# MUSE 实现决策记录

> 基于 Rhine 研究（`RHINE_*.md`）和 MUSE 规范做出的技术决策。每条决策记录：背景、决策、理由、替代方案。
> 状态：ADR-001 ~ 013 已确认（2026-12-29 用户确认逆向 API 接入与 Node.js 运行时），其余待确认项见文末。

## ADR-001：Android 技术路线 — Kotlin + Compose + Media3

- **背景**：Rhine Android 是 Flutter + 残留 Qt/Node 的混合仓库。MUSE 规范要求原生 Kotlin。
- **决策**：Kotlin 2.0 + Jetpack Compose（Material 3）+ AndroidX Media3。minSdk 26（Android 8.0），targetSdk 34。
- **理由**：Media3 `MediaSessionService` 原生提供后台播放、通知栏、锁屏、耳机、音频焦点，无需自建。Compose 声明式 UI 与 Rhine QML 的状态驱动思想对应。
- **替代**：Flutter（一套代码多端，但 MUSE 只做 Android，且规范排除）；React Native（性能与媒体能力弱）。

## ADR-002：运行时插件系统 — 两阶段（用户已确认 2026-12-29）

- **背景**：用户明确要求接入网易云 / QQ 音乐 / 酷狗的**非官方逆向 API**（含 UnblockNeteaseMusic），并选择**APP 内嵌 Node.js 运行时**、支持扫码 + 短信登录。这与 Rhine 架构一致。**此决定由用户作为项目所有者做出，覆盖了规范第十四章第 2/3/4/9/10 条**，相关风险已登记在 `MUSE_DEVELOPMENT_PLAN.md` §3。
- **决策**：
  - **阶段一（M4–M7）**：Provider 为编译期 Kotlin 类（`LocalMusicProvider` 等），`MusicProvider` 接口和 `ProviderRegistry` 按可插拔设计。
  - **阶段二（M8）**：引入 `core/noderuntime` 模块，嵌入 Node.js（见 ADR-013），逆向 API 的 Provider 以 **Node 脚本 + Kotlin 桥接**的形式实现。
  - ~~**不做**：面向用户的第三方插件市场 / 热插拔~~ → **被 ADR-014 覆盖（2026-12-29）**：音源改为可安装插件包，不随 APK 打包。
- **理由**：用户需求优先；逆向 API 生态（NeteaseCloudMusicApi / qq-music-api / KuGouMusicApi）全是 Node.js 项目，Kotlin 重实现签名算法成本高且易失效。
- **保留**：Rhine 的 manifest 思想用于 `ProviderDescriptor`；Rhine 的账号隔离 / 缓存代数 / 受控 require 思想在 `core/noderuntime` 中重新实现。

## ADR-003：本地数据库 — Room

- **背景**：规范第十二章要求 Room。
- **决策**：Room 2.6，`MuseDatabase`，首版表：`song`、`album`、`artist`、`playlist`、`playlist_song`、`provider_mapping`、`favorite`、`play_history`、`local_track`、`lyrics_cache`、`cover_cache`、`search_history`、`provider_state`。
- **理由**：官方推荐，Flow 支持，迁移策略清晰。
- **约束**：所有缓存表带 `provider_id` + `account_scope` 列（Rhine 账号隔离思想）。

## ADR-004：依赖注入 — Hilt

- **背景**：规范建议 Hilt。
- **决策**：Hilt 2.51+。
- **理由**：`MediaSessionService` 需要 `@AndroidEntryPoint`；`PlaybackService` 持有 `ProviderRegistry`、`LyricsRepository`、`MuseDatabase`，Hilt 让依赖链清晰。
- **风险**：KSP 与 Kotlin 版本兼容性需在 M2 核对。

## ADR-005：网络 — Retrofit + OkHttp

- **背景**：规范建议 Retrofit。
- **决策**：Retrofit 2.11 + OkHttp 4.12 + kotlinx-serialization。每个 Provider 持有独立 OkHttpClient（独立超时、拦截器、CookieJar），**不共享**。
- **理由**：Rhine 的账号隔离原则：不同音源的请求状态必须隔离。
- **备注**：之前"言音乐"用的 Ktor 放弃，统一为规范推荐的 Retrofit。Node 脚本内部使用自己的 `fetch`/`axios`，与 Kotlin 层网络隔离。

## ADR-006：图片 — Coil

- **决策**：Coil 3.0（Compose 原生）。
- **理由**：规范推荐；封面缓存走 Coil 的磁盘缓存，`cover_cache` 表只存索引和来源。

## ADR-007：遥测 — 不接入

- **背景**：Rhine 接入 Sentry。
- **决策**：MUSE **不接入任何遥测**。
- **理由**：单用户个人项目；规范强调隐私；减少依赖和体积。
- **替代**：本地日志 + 用户主动导出诊断信息（后期可选）。
- **状态**：待用户确认。

## ADR-008：第三方平台接入策略（用户已确认 2026-12-29）

- **决策**：接入**全部**用户要求的音源，包括基于非官方逆向 API 的平台。用户明确接受以下风险：
  - 接口随时可能失效（平台风控 / 版本更新）
  - 账号存在被平台风控的可能
  - 不能上架 Google Play / 国内应用商店
  - MUSE 定位为**个人使用**，不分发

| 平台 | 接入方式 | 运行位置 | 登录 | 里程碑 |
| --- | --- | --- | --- | --- |
| Local | Kotlin 直接实现 | — | — | M6 |
| 网易云 | Node 脚本（NeteaseCloudMusicApiEnhanced）+ UnblockNeteaseMusic 替代音源 | 内嵌 Node | 扫码 + 短信 | M8.1 |
| QQ 音乐 | Node 脚本（qq-music-api） | 内嵌 Node | 扫码（QQ 快速登录） | M8.2 |
| 酷狗 | Node 脚本（KuGouMusicApi） | 内嵌 Node | 扫码 / Token | M8.3 |
| Jamendo | Kotlin 直接实现（官方 REST） | — | 无 | M8.4 |
| 塞壬唱片 | Kotlin 直接实现（官方公开接口） | — | 无 | M8.5 |
| Spotify / Apple Music | 官方 SDK（仅控制官方 App） | — | OAuth | M8 评估，可选 |

- **UI 如实性原则不变**：每个 Provider 的 `ProviderCapabilities` 必须真实反映脚本能力；`unblock` 替代音源命中时 UI 显示"替代音源"标识；试听片段显示"试听"。
- **凭据**：Cookie/Token 存 `EncryptedSharedPreferences`，每 Provider 独立命名空间；**不**写入日志、不随缓存落盘。

## ADR-009：歌词引擎 — 自行实现 LRC，不复制 MPL 代码

- **决策**：`LyricsParser` 自行实现 LRC / 增强 LRC（逐字）/ 翻译标签。罗马音/假名/粤语注音后期评估，若需要则自行实现或单独审查 LyricsKit MPL-2.0。
- **歌词模型**（借鉴 Rhine 思想）：

```kotlin
data class LyricsDocument(
    val source: String,
    val language: String?,
    val timing: LyricsTiming,          // NONE / LINE / WORD
    val offsetMs: Long,
    val lines: List<LyricLine>,
    val plainText: String?,
)
enum class LyricsTiming { NONE, LINE, WORD }
data class LyricLine(val startMs: Long, val endMs: Long?, val text: String, val translation: String?, val words: List<LyricWord>?)
data class LyricWord(val startMs: Long, val endMs: Long?, val text: String)
```

## ADR-010：3D Archive — 先 2D，3D 不引入游戏引擎

- **决策**：M9 先做 List + 2D Gallery（LazyVerticalGrid + 封面）。3D 若做，用 Compose `Canvas` + 简单透视变换或 Filament（Google 官方，Apache-2.0）评估，**不引入 Unity/Unreal**。

## ADR-011：液态玻璃 — Android 12+ 限定

- **决策**：`Modifier.blur` + 半透明仅用于播放控件和浮层（规范第二章第 5 条）。Android 8–11 降级为实色半透明。

## ADR-012：关于"言音乐"代码

- **背景**：之前已写了一个 `MusicPlayer` 项目（言音乐），包含 Media3 播放服务、MediaStore 扫描、ID3/FLAC 歌词解析、Compose 页面骨架。
- **决策**：用户选择"放弃言音乐，直接开始 MUSE"。`MusicPlayer` 目录保留在工作区但不再维护，MUSE 在 `MUSE-Android/` 全新建立。
- **可复用**：ID3v2 USLT / FLAC LYRICS 解析逻辑、LRC 解析器思路可作为 M6/M7 的起点（需按 MUSE 架构重写）。
- **不可复用**：品牌、包名、Ktor 网络层、无 Room 的内存状态管理。

## ADR-013：Node.js 运行时选型

- **调研结论**（2026-12-29）：
  - `nodejs-mobile/nodejs-mobile` 官方仓库**仍在维护**：2025-11 已合并 16KB page size 支持（PR #154），Node 18.x。
  - 活跃 fork：`digidem/nodejs-mobile`（2026-10 活跃）、`@flun/nodejs-mobile-react-native`（已编译 Node 18.20.4 / 22.23.2，但面向 React Native）。
  - 替代思路 `LinMiZe/NodeJsBox`：Termux 构建的 Node 24，双 ABI 约 73 MB，minSdk 26。
  - **许可证警示**：fork Termux 会触发 **GPLv3**；`nodejs-mobile` 本身是 **MIT**。MUSE 走 nodejs-mobile。
- **决策**：MUSE 是纯 Kotlin 原生项目（非 React Native），采用 **Kotlin + JNI 直接链接 `libnode.so`**：
  - 从 `nodejs-mobile/nodejs-mobile` Releases 获取预编译 `libnode.so`（arm64-v8a 为主，x86_64 供模拟器）。
  - `app/src/main/cpp/CMakeLists.txt` 链接 libnode；JNI 桥接层实现 `startNode(projectDir, entryScript)` / `sendMessage(json)` / `onMessage(callback)`。
  - ~~Node 脚本放在 `assets/nodejs-project/`，首次启动复制到 `filesDir/nodejs/`~~ → **见 ADR-014**：APK 只带 Node 运行时 + `worker.cjs`，音源脚本作为插件安装到 `filesDir/plugins/<id>/`。
- **前置依赖**：**NDK**（当前 SDK 未安装，M8 前需 `sdkmanager "ndk;26.1.10909125"`，约 1 GB）+ CMake 3.22+。
- **体积预估**：libnode.so 约 30–40 MB/ABI；打包后的 API 脚本约 5–10 MB。APK 预计 60–90 MB（仅 arm64）。
- **替代**：Kotlin 重实现协议（APK 小但签名算法易变）；QuickJS（轻量但不兼容 npm 生态）。

## ADR-014：音源以可安装插件包分发（覆盖 ADR-013 的脚本打包方式）

- **背景**（2026-12-29 用户确认）：用户希望像 Rhine 那样"每个音源模块可单独安装"。核实 `Rhine-Music-Database/Rhine-Plugin-Market`（MIT）后确认其机制：默认 core-only 构建，音源插件为 `.rhineplugin` ZIP 包（`manifest.json` + `plugin.cjs` + 带 SHA-256 的 `files[]`），用户安装到 `<data>/plugins/<id>/`，`plugins-state.json` 控制启停。
- **决策**：采用同样的模型。
  - **APK 内**：播放器、本地音乐、Node 运行时（`libnode.so`）、`worker.cjs`（路由/凭据注入/JSON-line 协议）。**不含任何第三方音源脚本**。
  - **插件包**：`.museplugin` = ZIP，根目录 `manifest.json`（schema 参照 Rhine：`id/version/requiresHost/entry{file,sha256,size}/files[]/capabilities/login/credentials/quality/lyrics`）+ `plugin.cjs`（esbuild 单文件 CJS，target node18）+ 许可证/SBOM 文件。
  - **安装**：M8.0 只做**本地导入**（SAF 选 `.museplugin`）。安装前校验：manifest 结构、`requiresHost` 与宿主 `apiVersion` 兼容、ZIP 无路径穿越、总解压体积上限、每个文件 SHA-256 与 size。安装到 `filesDir/plugins/<id>/`，原子替换（先解压到 `tmp/` 再 rename）。
  - **启停**：`filesDir/plugins-state.json` 的 `{ "disabled": ["id"] }`。禁用的插件不注册到 `ProviderRegistry`。
  - **分发**：M8.0 不做网络索引。后续若需，加 `index.json`（带 `package: {url, size, sha256}`）从用户自有仓库拉取。
- **与 ADR-008 的关系**：网易云/QQ/酷狗仍全部接入，只是**载体从 APK 内 assets 变为插件包**。合规收益：逆向脚本不进 APK。
- **对 M8.0 的影响**：
  - 新增 `core/plugin` 模块：`PluginManifest` / `PluginPackageInstaller` / `PluginRegistry`（扫描 + 校验 + 启停）。
  - `core/noderuntime` 的 `worker.cjs` 在运行时 `require()` 用户目录下的 `plugin.cjs`，不再从 assets 复制。
  - 8.0.6 的 `build-providers.mjs` 改为输出 `.museplugin` 包而非 assets。
- **替代方案（已否决）**：
  - 保持 ADR-013（脚本随 APK）：实现最简单，但逆向脚本进 APK、更新需发版、APK 体积大。
  - 网络索引市场：M8.0 暂不需要，留扩展点。
- **风险**：插件包没有发布者签名（Rhine 同样），依赖 SHA-256 完整性 + 用户确认来源。

## ADR-015：网易云 Provider 锁定 `@neteasecloudmusicapienhanced/api@4.41.1` 并打两个补丁

- **背景**（2026-12-29，M8.1）：`NeteaseCloudMusicApiEnhanced/api-enhanced` 仓库已归档（2026-12-11），但 npm 包仍可用。模拟器端到端验证（搜索 → `resolvePlayback` → ExoPlayer → 歌词）暴露出三个在桌面 Node 上不会出现的问题。
- **决策**：
  1. **版本锁定 4.41.1**，不用 4.42.0。4.42.0 声明 `engines.node >= 22`，而 nodejs-mobile 内嵌的是 Node 18.20.4；4.41.1 是 `>= 12`。`pnpm-lock.yaml` 随插件提交。
  2. **xeapi 公钥格式补丁**（`netease-shim.js` 的 `fetchXeapiPublicKey`）：上游 `register_xeapikey.js` 校验 `publicKey.sk`，而服务端 4.41.1 时期已改为返回 `{publicKey, version, nextUpdateTime}`；上游 4.42.0 才修。我们复刻该函数并同时接受两种格式。失败时跳过 neapi 注册（非致命：搜索 / 歌词 / 播放 URL 都不走 neapi）。
  3. **无 ICU 补丁**（`build.mjs` esbuild `onLoad`）：nodejs-mobile 的 Node 以 `--without-intl` 编译，`util/crypto.js` 的 `new TextDecoder('utf-8', { fatal: true })` 抛 `ERR_NO_ICU`。打包时改写为 `new TextDecoder('utf-8')`——`fatal` 只是严格模式（无效字节抛错而非替换为 U+FFFD），解密结果随后都经 `JSON.parse` 校验，语义不变。
- **打包约束**：esbuild 入口 `netease-shim.js` 必须用**字面量 `require`** 列出每个用到的 `module/*.js`（上游 `main.js` 用 `fs.readdirSync` 动态 require，无法打包；模板字符串拼路径 esbuild 也不分析，运行时会触发 worker 的外部模块白名单拦截）。`jsdom / pac-proxy-agent / tunnel / music-metadata` 全部 stub 掉。产物 589 KB（≤ 5 MB 目标）。
- **运行时约束**：`china_ip_ranges.txt` 读不到只记日志（`generateRandomChineseIP` 已 try/catch）；`os.tmpdir()` 由 worker 重定向到 `filesDir/nodejs/tmp`（上游启动时读 `tmp/anonymous_token`，Android `/tmp` 不可写）。
- **替代方案（已否决）**：
  - 直接用 4.42.0：`engines` 不符，且无法验证 Node 18 下的行为。
  - 不打补丁、fork 上游：归档仓库，fork 维护成本高于两处 `onLoad` 改写；补丁点都在打包期，升级时若上游已修可通过 `[patch] ... 未找到 ... 跳过` 日志立即发现。
  - 把 `china_ip_ranges.txt` 内联进 bundle：约 2 MB 纯文本只服务于随机 IP，不值得。
- **对 M8.2 / M8.3 的影响**：QQ / 酷狗插件沿用同一套 `build.mjs`（stub + ICU 补丁）和 shim 模式（静态 require + 懒 `ensureConfig`）。

## ADR-016：QQ 音乐 Provider 锁定 `@yakult-green-tea/qq-music-api@3.4.0`，绕过 Koa 直调 handler 层

- **背景**（2026-12-29，M8.2）：用户指定参考 `yakult-green-tea/qq-music-api`（npm 可装，GitHub 被 reset）。该库是 Koa 应用形态，但**没有服务器**是硬约束（用户已明确"尽量都是本地直连或者是直接调用"）。
- **决策**：
  1. **版本锁定 3.4.0**。`engines.node >= 20` 是软要求：`scan-compat.cjs` 扫描无 `node:test` / `node:sqlite` / `crypto.hash()` / `using` 等硬特性，模拟器 Node 18.20.4 上已验证全链路可运行。
  2. **不起 Koa，直接 require 库的 service/handler 层**。所有 handler 都是纯函数 `(req) => {status, headers, body}`，Koa 只是薄转接。插件用 `makeReq()` 构造 `req`（`runtime:'node'`, `service()`, `token`, `query()`, `params`, `body()`, `method`, `contentType`），直接调用 `searchResult` / `createGetMusicPlay` / `getLyric` 等，所有请求从手机 Node 直发 QQ 接口。
  3. **esbuild `onResolve` 绕过上游 `exports` 限制**。上游 `exports` 只开放 `.`/`./node`/`./serverless`/`./mqtt`，但我们要 import `dist/src/<path>` 下的内部模块。用 `onResolve` 把 `@yakult-green-tea/qq-music-api/dist/src/<path>` 重定向到 `node_modules` 下的符号链接路径（**不能 realpath**：pnpm 把 axios/ws 放在 `.pnpm/<pkg>/node_modules/`，realpath 后 esbuild 会把 `@yakult-green-tea/qq-music-api` 当成外部包解析失败）。
  4. **`TextDecoder` 无 ICU 补丁**（`build.mjs` `onLoad`）：和 ADR-015 同一策略，`auth/bytes.js` 的 `new TextDecoder(label, {options})` 改写为 `new TextDecoder()`。
  5. **登录复用网易云的 `QrLoginSession` 契约**（M8.1.5）：`createNodeQrLoginService({deviceStatePath, authSessionRepository})` → `createSession('qq')` / `createQr(key)` 返回 data URL PNG / `checkQr(key)` 返回 `{code: 800|801|802|803}`——状态码和网易云完全一致，Kotlin 侧零改动。`qq` 通道用 MQTT over WebSocket（`ws@7.5.16`）监听扫码事件。803 时凭据为 `qqmusic_session=<token>`，token 是 opaque 查找键，session 本体由库通过 `authSessionRepository.save()` 持久化到 `<pluginDir>/state/auth-sessions.json`。
  6. **匿名播放走 `createGetMusicPlay(() => ({uin, guid}))` 的匿名分支**（`CgiGetVkey`）；登录播放走 `service.getMusicPlay(token, songmid, quality)`。VIP 歌匿名返回 `{url:'', restriction:{key:'url_unavailable', codes:{result:104003}}}` → 插件抛 `AUTH_EXPIRED("这首歌需要登录 QQ 音乐后播放")`。
- **打包约束**：koa 全家桶（`koa` / `koa-router` / `koa-bodyparser` / `koa-static`）和 `bufferutil` / `utf-8-validate`（ws 可选原生 addon）全部 stub。产物 2.01 MB，`.museplugin` 330 KB。
- **`ProviderError.AuthExpired` 改为接受 message**（M8.2 顺手修）：原来是无参 `data class` 固定文案"登录已过期"，插件的具体提示（"这首歌需要登录 QQ 音乐后播放"）在 `NodeProtocol.toProviderError` 被丢掉。现在 `AuthExpired(message: String = "登录已过期")`，现有调用点全部兼容。
- **替代方案（已否决）**：
  - 起 Koa 监听 localhost：违反"没有服务器"约束，且 `child_process` 不在 worker 白名单。
  - 用 `./serverless` 导出：它仍是 Koa 中间件形态，没有比直调 handler 更简洁。
  - 等真机扫码验证：模拟器也能扫（二维码是 data URL，PC 浏览器打开后手机 QQ 扫即可），但"真人扫码→803"这一步和网易云一样无法自动化，留待真机回来后补验。
- **对 M8.3 的影响**：酷狗（`MakcRe/KuGouMusicApi`）同样是 Koa 形态，沿用 ADR-016 的"直调 handler + `makeReq()`"模式。

## ADR-016b：QQ 音乐发现页走 `recommendCatalog` 公开目录（2026-12-29，v1.1.0）

- **背景**：M9.0 发现页上线时 QQ 插件没有 `discover` op，显示"暂无发现页"。核实 `@yakult-green-tea/qq-music-api@3.4.0` 的 `services/recommend/catalog.js`，注释原话：**「歌单分类、分类歌单、新歌、新碟、排行榜：公开内容，一律匿名读，没设会话密钥也能用」**。`recommendPlaylists` 是 `optionalSession`（"有会话就按账号推荐，没有就匿名读"）；`getGuessYouLike` / `getPersonalFm` / `getRecommendRadar` 则要登录，暂不接。
- **决策**：四个分区，全部匿名可读——
  1. `personalized` 推荐歌单 → `recommendPlaylistsResult(undefined, limit)`，`body.playlists[]` 形状和搜索歌单一致，`mapPlaylist` 直接用
  2. `new-songs` 新歌 → `newSongsResult('1')`（内地；上游按地区一次给全部 ~97 首不分页，发现页只预览 5 首）
  3. `new-albums` 新碟 → `newAlbumsResult({area, offset, limit})`，`body.albums[] {mid, singers[], publishDate}`——`mapAlbum` 加了对 `singers`（复数）/ `publishDate` / `cover` 的兼容
  4. `toplist` 排行榜 → `toplistsResult()` 把每个榜映射成 **Playlist 卡**（`ref.id = "top:<榜id>"`，`owner` = 前三名预览），点开走 `playlistSongs` 识别 `top:` 前缀 → `toplistSongsResult({id, offset, limit})`
  - `categories` / `categorySongs` 顺手做了（16 个分类，`all` = 推荐歌单），`plugin.json` 打开 `discover` / `categories`
  - 真实歌单的 `playlistSongs` 仍 `UNSUPPORTED`，等 M9.3 合集详情页接 `getSongListDetail`
- **验证**：桌面 `test-bundle.cjs discover` 四分区 + 新碟翻页 + 榜内歌曲全通（556ms）；模拟器 `loaded qqmusic 1.1.0`，发现页渲染正常。截图 `m9_discover_qq_emulator.png`。

## ADR-017：酷狗 Provider 内嵌 `KuGouMusicApi@1.6.3` 源码，先注册设备再取播放链接

- **背景**（2026-12-29，M8.3）：用户指定参考 `MakcRe/KuGouMusicApi`。它的 `package.json` 写的包名 `kugoumusicapi` **从未发布到 npm**（registry 404），GitHub 页面被 reset；只有 `codeload.github.com` 的 tarball 可达。
- **决策**：
  1. **源码内嵌到 `plugins/kugou/upstream/`**（MIT）：从 tarball 只取 `module/`（279 个）、`util/`（12 个）、`main.js`、`package.json`、`LICENSE`、`interface.d.ts`，约 1.5 MB，随 Git 提交。运行时依赖（`axios / crypto-js / big-integer / node-forge / pako / qrcode`）走 pnpm 正常安装。升级 = 重新下载 tarball 覆盖 `upstream/`。
  2. **模块形态和网易云一致**，用 ADR-015 的 shim 模式而不是 ADR-016 的 handler 模式：每个 `module/*.js` 都是 `(params, useAxios) => Promise<{status, body, cookie[], headers}>`，`main.js` 用 `fs.readdirSync` 动态 require（esbuild 打不了），`kugou-shim.js` 用字面量 `require` 逐个列出用到的 13 个模块。`createRequest` 对 `status===0 / error_code!==0` 的响应会 **reject**，和网易云的 resolve 不同——`plugin.js` 用 `callMod()` 统一成永远 resolve 的 `{status, body}`，调用方只看 `body`。
  3. **不需要 ICU 补丁**：`crypto.js` 的 `TextDecoder` 用 `typeof` 守卫 + 无参构造；`toLocaleLowerCase` 无 ICU 时退化为 `toLowerCase`。只 stub `dotenv`（`util/runtime.js` 顶层 `require('dotenv').config()`）。
  4. **设备指纹必须稳定**：`/v5/url` 对 `mid`/`dfid` 敏感。`song_url.js` 每次用 `randomString(24)` 随机 dfid，新 `mid` 配随机 dfid 会触发 SSA 验证码（`errcode 20028 "本次请求需要验证"`，上游只把 `edt`/`sid` 附在响应里让客户端自己过验证）。解法：首次 `register_dev`（`userservice.kugou.com/risk/v3/r_register_dev`）拿真 `dfid`，和 `calculateMid(getGuid())` / `generateWebGLHash()` 一起持久化到 `<pluginDir>/state/device.json`，之后所有请求带同一组 `{KUGOU_API_MID, dfid}`。桌面 / 模拟器 / 真机三处各自注册后均直接通过。
  5. **歌曲 id = `FileHash`**：`song_url` 只要 `hash`（`album_id` / `album_audio_id` 可选）。`NodeProvider.resolvePlayback / getLyrics` 只传 `EntityRef.id`，所以 `mapSong()` 时把 `album_audio_id` / `duration` / `title` / `artist` 记进进程内 LRU（500 条），`resolvePlayback` / `getLyrics` 再从缓存取；缓存 miss 时仍能用 hash 单独工作。
  6. **歌词绕过上游 `search.js` 的 `type=lyric`**：它走 `complexsearch` 路由，返回的是歌曲列表（`LyricID` 但无 `accesskey`）。真实流程是 `lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword&hash&duration`（无需签名）→ `candidates[0].{id, accesskey}` → `lyric({id, accesskey, fmt:'lrc', decode:true})` → `decodeContent` 是标准 LRC。插件自己发第一个请求，后两步用上游模块。
  7. **VIP 两种拒绝形态都映射 `AUTH_EXPIRED`**：a) `error_code 35104 / 35164`（`quality_degradable`）；b) `status: 3 + priv_status: 0 + fail_process: []`，没有任何 `url`。判断依据改为"没有 url 且不是 SSA/网络错误"，不再依赖 `error_code` 范围。
  8. **登录**：`login_qr_key` 直接返回 `qrcode_img`（data URL PNG），不用 `login_qr_create` + `qrcode` 包；`login_qr_check` 的 `data.status` **0 过期 / 1 待扫码 / 2 待确认 / 4 成功**，和网易云 800–803 不同，插件映射成 `pending: expired|waiting|scanned` 或 `ProviderAccount`。成功时 `data.token` + `data.userid` 写入 `kugou_token` / `kugou_userid` 凭据。`login_qr_authorize` 是"用已登录账号给新设备授权"，不是我们要的。
- **真机与模拟器差异**（待观察）：同一首 `Privilege=8` 的歌，模拟器匿名可播，真机（vivo PD2339，移动网络）匿名返回 `AUTH_EXPIRED`。桌面探针确认为 `Privilege=8` 可播，所以是酷狗按 IP/设备风险判定，不是插件 bug；登录后可解。
- **替代方案（已否决）**：
  - `song_url_new.js`（`/v6/priv_url`，`need_xcdn`）：上游声明 `method: 'POST'` 但 `resource` 是嵌套对象，`createRequest` 对 GET 参数序列化成 `[object Object]`，返回 `20010 param error`。
  - `song_url_auth_merge.js`（SSA `edt` → `/tracker/v5/url`）：需要客户端先过滑块验证，自动化不了。
  - 概念版（`process.env.platform = 'lite'`）：开发计划提到的"标准版 / 概念版两个变体"，上游通过 `isLite` 切 `appid` / `clientver` / `page_id`；目前只做标准版，`define` 不替换 `process.env.platform` 让上游运行时读取。
- **打包**：bundle 1.75 MB，`.museplugin` 325 KB。

## ADR-017b：酷狗发现页走 `top_playlist` / `top_song` / `top_album` / `rank_*` 公开目录（2026-12-29，v1.1.0）

- **背景**：QQ 音乐发现页（ADR-016b）上线后，酷狗插件仍显示"暂无发现页"。`KuGouMusicApi@1.6.3` 内嵌源码里有 280+ 个模块，发现相关候选很多；用桌面探针逐个核实返回形状后选定 5 个，全部匿名可读（设备 `dfid` 注册后即可，不需要 `token`）。
- **决策**：四个分区，对应上游 5 个模块——
  1. `personalized` 推荐歌单 → `top_playlist`（`/v2/special_recommend`，`categoryid 0` = 推荐），`data.special_list[]` + `has_next` 控翻页。注意上游 `retrun_min: 5` 会多给几条（`pagesize 4` 实际返回 9），以 `has_next` 为准
  2. `new-songs` 新歌 → `top_song`（`newsong_publish`，`tab: 'all'` = 全部），`data[]` 小写命名（`songname` / `authors[]` / `hash` / `timelength` ms），分页正常
  3. `new-albums` 新碟 → `top_album`（`mobile_newalbum_sp`），**按地区分组返回** `{chn, eur, jpn, kor}`，每组 `pagesize` 条。四组按 chn→eur→jpn→kor 拼成一页。**实测 `page` 参数不生效**（第 N 页都返回同一批），所以 `more=false` 一次给够
  4. `toplist` 排行榜 → `rank_list`（`/ocean/v6/rank/list`，`withsong: 1`），56 个榜 `data.info[] {rankid, rankname, imgurl, songinfo[3]}`，一次性返回。每个榜映射成 Playlist 卡（`ref.id = "rank:<rankid>"`，`owner` = 前三首歌名）
  - `categories` → `playlist_tags`（三级分类，每组取前 5 个子标签，共 30 个）；`categorySongs` → `top_playlist` 带 `category_id`（`all` 走推荐）
  - `playlistSongs` 识别 `rank:` 前缀 → `rank_audio`（`/openapi/kmr/v2/rank/audio`，`data.songlist[]` + `data.total`，分页正常）
- **`buildSong` 补了三种字段形态**：`rank_audio` 的 `audio_info` 只有 `hash_128/320/flac` 没有裸 `hash`；`rank_list` 的 `songinfo[]` 更简，只有 `trans_param.ogg_128_hash`；封面多在 `album_info.sizable_cover` / `album_sizable_cover`。`rank_info` 看起来像整榜接口但只给 3 首预览 + 元信息，整榜要用 `rank_audio`。
- **验证**：桌面 `test-bundle.cjs discover|categories` 全通（1052ms）：推荐歌单 9 / 新歌 4+more / 新碟 12（四地区×3）/ 排行榜 56 榜 / 飙升榜榜内 5 首 more。回归 `all`（搜索/歌词/播放/VIP 拦截/二维码）全通。模拟器 `loaded kugou 1.1.0`；真机 vivo PD2339 通过 SAF 导入后 `loaded kugou 1.1.0`，发现页渲染正常。截图 `m9_discover_kugou_emulator.png` / `m9_discover_kugou_phone.png`。
- **真机插件部署路径**：release 包 `run-as` 不可用，走「我的」→「导入 .museplugin」SAF 选择器（`adb push` 到 `/sdcard/Download/` 后在 vivo 文件管理器里选）。**导入后必须 `am force-stop` 重启 App**，否则 Node worker 仍跑旧代码（这次踩了：导入成功显示 v1.1.0 就绪，但发现页仍"暂无"，重启后才正常）。

## ADR-018：塞壬唱片 Provider 直接调官方公开接口，零依赖不打 bundle

- **背景**（2026-12-29，M8.5）：开发计划把塞壬唱片（Monster Siren，鹰角网络官方唱片站）列在 M8.4 Jamendo 之后，前置条件只有"核实官方接口使用条款"。Jamendo 需要用户注册 `client_id`（用户当时在外，注册不了），而塞壬唱片的 `monster-siren.hypergryph.com/api/*` 是**完全公开、无鉴权**的接口，所以先做 M8.5。
- **接口核实**（2026-12-29，桌面探针）：
  - `GET /api/songs`：全量 **946 首**（74 KB），`[{cid, name, albumCid, artists[]}]`，**无分页、无搜索参数**。
  - `GET /api/song/{cid}`：`{sourceUrl, lyricUrl?, mvUrl?, artists[]}`。`lyricUrl` 对 Instrumental 版为 `null`。
  - `GET /api/albums`：全量 **307 张**，`[{cid, name, belong, coverUrl, artistes[]}]`。
  - `GET /api/album/{cid}/detail`：`{name, intro, belong, coverUrl, coverDeUrl, songs[{cid, name, artistes}]}`。
  - `GET /api/search?keyword=`：`{albums:{list[], end}, news:{list[], end}}`，**只搜专辑名**，不搜歌名。
  - 响应统一包 `{code: 0, msg: "", data: ...}`。
  - 音频：`res01.hycdn.cn` 上的 **`.wav` 无损直链**（单首约 65 MB），路径无签名 / 过期参数，**不校验 Referer / UA**（三种组合都 200），`Accept-Ranges: bytes`。歌词是标准 LRC（`[mm:ss.xx]`）。
  - HEAD 请求会被 CDN `socket hang up`，用 GET + 立即 destroy 探测。
- **决策**：
  1. **零第三方依赖、不走 esbuild**：`plugin.js` 只 `require('node:https')` + `node:fs` + `node:path`。`plugin.json` 声明 `"bundle": false`，`build-plugin.mjs` 直接把源文件复制成 `plugin.cjs`，`.museplugin` 只有 **6.1 KB**（其他三个 3.2 MB）。
  2. **歌曲搜索 = 本地过滤**：上游没有歌曲搜索，`/api/songs` 全量拉一次后在内存按 token 匹配歌名 / 歌手（每个 token 都要命中，带评分：前缀 > 包含 > 跨字段）。专辑搜索走上游 `/api/search`，两者合并进 `search` op（专辑作为 `EntityKind.ALBUM` 返回）。
  3. **目录双级缓存**：内存 10 分钟 + 磁盘 `<pluginDir>/state/{songs,albums}.json` 24 小时；上游不可用时退回磁盘缓存（哪怕过期），只有连磁盘缓存都没有才报错。首次冷启动 357 ms（桌面）。
  4. **`kind: official` + `officialPlayback: true`**：这是唯一一个官方直链的 provider，不走逆向、不走替代音源。`quality` 只有 `wav`（tier `lossless`），`audioQuality: false`。
  5. **无账号体系**：`login.methods: []`、`capabilities.account/login: false`，`currentAccount` 返回 `null`。
  6. **歌手是虚拟实体**：上游 `artists[]` 只是字符串数组（绝大多数是 `"塞壬唱片-MSR"`，少数有合作歌手名）。`searchArtists` / `getArtist` / `artistSongs` / `artistAlbums` 用本地目录按歌手名聚合，`ArtistRef.id` = 歌手名（空 id 时 `NodeProvider` 无法寻址）。
  7. **`discover` = 最新专辑**：`discover` 返回 `[{id: 'latest', name: '最新专辑'}, {id: 'all', name: '全部专辑'}]`，`discoverPage` 按专辑在 `/api/albums` 里的顺序分页（上游数组本身就是新 → 旧）。`categories` 不支持（`capabilities.categories: false`）。
  8. **`searchPlaylists` 返回空页**：上游没有歌单概念。
- **UI 侧顺手修的**：`SearchScreen` 分组标题原来直接显示 `providerId`（`kugou` / `msr`），改为插件 `display.name`（`descriptor.displayName`）；失败提示同样。`SearchViewModel.providers` 从 `List<String>` 变成 `Map<String, String>`。
- **已知边界**：
  - `discover` / `albumSongs` / `getAlbum` 在 app 层还没有入口（和 M8.3 时的 `getPlaylist` 一样，等 M9 ARCHIVE / 发现页接）。
  - 酷狗也分销了 MSR 的部分曲库（搜 "Requiem" 酷狗分组也有塞壬的），两边 `Song.ref.id` 不同，`ProviderRegistry` 聚合时是两条独立结果。
  - 真机 PD2339 未验证（用户在外）。

## ADR-019：平台独立模型 — 每个音源是一个独立平台，切换即隔离（用户已确认 2026-12-29）

- **背景**（2026-12-29）：M8.3/M8.5 做的搜索页是「四音源聚合」——一次搜索并发问四个插件，结果按来源分组显示，队列也可以混平台。用户看完 Rhine Music Database 后定方向：**「统一整合，但仅限于音乐模块不互通，其他的全都一样就是单独的独立平台，所以切换平台的话会停止当前播放，各平台账号和个人音乐独立保存」**。聚合搜索和这个模型是反的，改成单平台视角。
- **Rhine 核实要点**（源码 `Qt/src/MusicAccount.cpp` L288-414，缓存 `%TEMP%\rhine-ref\`）：
  - `MusicLibrary` 是单例，`provider` / `providerVariant` / `uid` 是成员字段。
  - `switchProvider()` 注释原话：**「换来源先隔离旧请求并停止播放，再恢复目标来源的独立凭据和显示状态」**。顺序：`cancelPersonalRefresh/cancelLogin/discover->cancel()` → 五个 generation 计数器 +1 → `player.stop()` → 清空所有列表/队列/当前歌/likedIDs/搜索词/订阅 → `host->setProvider(source)` → `restoreCachedAccount()`。
  - 凭据按 `(provider, edition)` 隔离（`AccountService::credentialCookies`）；会话按 `(provider, variant, uid)` 绑定，`restoreSessionState` 不匹配直接 `return false`。
  - 本地音乐 = 一个 provider（`isLocal()`），切到它只显示本地歌曲。
  - `Registry` 注释：「Registry 是唯一知道 provider ID 的基础设施；Qt 业务层不得比较 provider 字符串」。
- **决策**：
  1. **`PlatformSession`（app 层单例）**持有 `current: StateFlow<Platform?>`、`platforms: StateFlow<List<PlatformEntry>>`、`generation: StateFlow<Long>`。`Platform` 是密封接口：`Local`（固定 id `local`，和 `LocalLibraryScanner` 的 `local:song:<id>` key 前缀一致）| `Online(provider: MusicProvider)`。
  2. **`switchTo(id)` 对齐 Rhine 顺序**：`playerController.stopAndClearQueue()` → `generation` +1 → 切 `current` → 写 DataStore → 在线平台调 `currentAccount()` 刷新登录态。各 ViewModel 用 `generation` 丢弃切换前发出的在途请求。
  3. **搜索只搜当前平台**。`SearchViewModel` 改成调 `platformSession.searchCurrent()`；`SearchScreen` 去掉分组，顶栏 subtitle 显示平台名 + 右侧切换按钮。本地平台下搜索框禁用并提示「本地音乐请在「曲库」里浏览」。
  4. **本地音乐是第五个平台**。曲库 tab 按平台分流：`Local` → `LibraryScreen()`（扫描列表），`Online` → 占位「X · 曲库（M9）」。
  5. **默认平台**：上次保存的（DataStore `current_platform`）→ 第一个就绪且支持搜索的在线平台（`display.order` 最小；netease=1）→ 本地。
  6. **播放器显示来源平台**。`PlayerUiState.providerId` 从 mediaId `provider:kind:id` 解析；`MiniPlayer` 副标题追加 ` · 平台名`，`FullPlayer` 用 `SourceBadge`。
  7. **`ProviderDescriptor` 加 `order: Int = 100`**，从 `plugin.json` 的 `display.order` 读，切换器按它排序（本地固定 1000 排最后）。
  8. **`discoverPage` / `categorySongs` 改返回 `Page<Any>`**。之前 `decodeList<Song>` 会把 netease 返回的 Playlist / Album 静默过滤成空页；现在按 `ref.kind` 多态解码，为 M9 发现页铺路。
  9. **发现页按平台渲染（M9.0）**。对齐 Rhine `MusicDiscover.loadSections`：`DiscoverViewModel` 调当前平台 `discover()` 拿分区列表，并发加载每个分区首页，每分区独立 loading / failed / status，`generation` 丢弃切平台前的在途响应。歌曲分区竖排预览（点播），专辑/歌单分区横向封面卡（点开 → 合集详情，M9.3）。不支持 `capabilities.discover` 的平台显示「暂无发现页」。
     - 顺手修了两个只有真正调 `discover()` 才会暴露的 bug：`NodeBridge.call` 把插件返回的**顶层数组**丢成空对象（`as? JsonObject ?: {}`），改为返回 `JsonElement`、`NodeProvider.callList` 处理数组；`NamedId` 缺 `@Serializable`，`runCatching` 静默吞掉异常返回空列表。单元测试 `discover_decodesTopLevelArray` 覆盖。
- **为什么放弃聚合搜索**：聚合 = 四个插件同时发请求、结果去重困难（酷狗也分销 MSR 曲库，`Song.ref.id` 不同就是两条）、队列混平台和「切换停播放」语义冲突、用户心智是「我在用哪个 App」而不是「我在搜全宇宙」。替代音源（`isAlternative`）仍然保留——那是播放层的兜底，不是搜索层的聚合。
- **已验证**（模拟器 emulator-5554）：
  - 网易云搜 "Requiem" → 只请求 `netease`，50 首；播放后 `dumpsys media_session` = `PLAYING`，MiniPlayer 显示 `Requiem / keshi · 网易云音乐`。
  - 播放中切到塞壬 → `media_session` = `NONE`，MiniPlayer 消失；搜 "Requiem" → 只请求 `msr`，2 首，副标题「塞壬唱片」，输入框已清空。
  - 切到 QQ 音乐搜 "Jay Chou" → 20 首，点播「晴天」→ 插件返回 `AUTH_EXPIRED: 这首歌需要登录 QQ 音乐后播放`。**凭据独立**：QQ 从未登录，不受网易云影响。
  - force-stop 重启 → 「我的」页仍显示上次的平台（DataStore 持久化）。
  - 切到本地音乐 → 搜索页提示「搜索 本地音乐」禁用；曲库显示扫描结果（模拟器无文件 → 「没有找到本地音乐」）。
  - 截图：`docs/screenshots/m9_platform_switcher_emulator.png`、`m9_search_msr_only_emulator.png`、`m9_switched_to_msr_emulator.png`、`m9_local_platform_library_emulator.png`。
  - 发现页（M9.0）：网易云「推荐歌单」3 张卡 / 「每日推荐」5 首 / 「新专辑」；塞壬「最新专辑」「全部专辑」各 3 张卡；QQ「暂无发现页」。截图 `m9_discover_netease_sections_emulator.png`、`m9_discover_msr_albums_emulator.png`。
- **已知边界**：
  - `liked_songs` / `play_queue` / `search_history` 表无 `providerId` 列（`songKey` 含前缀所以不冲突，但「我喜欢的音乐」列表会混平台）—— M9 做 likedSongs 时加 `WHERE providerId = ?` 或加列（Room 迁移）。
  - `ProviderError.AuthExpired` 只显示 snackbar，没有「去登录」入口 —— M9。
  - 各平台独立页面（发现页按平台 `discover`、曲库按平台显示收藏/歌单/专辑、唱片墙只属于塞壬）是**第二步**，M9。
  - `stopAndClearQueue()` 在 `PlayerController` 未连接时静默返回（切换前没在播，可接受）。
  - 真机 PD2339 未验证（用户在外，扫码登录回家再弄）。

## ADR-020：扫码登录真机验证 — 四处修复让三平台「登录后重启不掉」（2026-12-29）

- **背景**：用户回家（vivo PD2339，Android 16），按 M8.1/M8.2/M8.3 的「真机回来后补验」项验证扫码登录。发现三个平台在真机上**全部**有问题，且模拟器之前只验证到「二维码生成」没验证「扫码→803→重启」。
- **修复 1：二维码空白（三平台共用）**。`ProviderLoginScreen` 用 Coil `AsyncImage` 加载 `data:image/png;base64,…`，release 包（R8）下渲染空白，debug 包正常。改为 `Base64.decode` + `BitmapFactory.decodeByteArray` + `Image(bitmap.asImageBitmap())`，不依赖 Coil。
- **修复 2：Node 18 没有 `globalThis.crypto`（QQ）**。`@yakult-green-tea/qq-music-api` 的 QIMEI 签名 / 会话加密全部用 `globalThis.crypto.subtle`（Web Crypto，Node ≥20 才默认挂全局），NodeJS Mobile 自带 18.x → `createSession` 在 `device-bootstrap` 阶段抛 `TypeError`，所有上游 code 都是 `undefined`。`worker.cjs` 在加载插件前补 `globalThis.crypto = require('crypto').webcrypto`。
- **修复 3：`ws` 的 `bufferutil` stub 写法（QQ）**。`build.mjs` 把 `ws` 的可选原生 addon stub 成 `module.exports = {}`，但 `ws@7.5` 的加载逻辑是 `try { bufferUtil = require('bufferutil') } catch {}` 然后 `bufferUtil != null` 分支——空对象让 `ws` 以为有 addon，`Sender.frame` 调 `bu.mask` 时 `TypeError: bu.mask is not a function`（MQTT 监听建立不了，`loginBegin` 失败）。改成 stub 成 `throw`，走 `ws` 自己的 JS fallback。
- **修复 4：凭据字段白名单漏了配套字段（酷狗）**。`NodeBridge.call()` 只把 `plugin.json` `credentials.auth.anyOf[].{cookie|token}` 声明的字段传给 worker。酷狗只声明了 `kugou_token`，但 `userDetail` 要 `token` + `userid` 一起带，`userid` 没传 → 上游 20018 → `currentAccount` 判「已失效」→ **主动清凭据** → 重启掉登录。`extractCredentialFields` 改为同时收 `anyOf[]` 里其他字符串值和顶层 `credentials.fields`，酷狗 `plugin.json` 加 `"userid": "kugou_userid"`。
- **修复 5：QQ 会话仓库 key 写错**。`createNodeQrLoginService` 读 `options.sessionRepository`，我们传的是 `authSessionRepository` → 上游一直用内存仓库，重启会话全丢。改 key 后日志 `qq-auth.auth-session.ready { kind: 'muse-file', restoredCount: 1 }`。
- **修复 6：QQ `mapAccount` 少兜一层**。`getLoginStatus` 实际返回 `{ data: { profile: { musicid, str_musicid, info: { nick, logo } } } }`，昵称在 `profile.info.nick`，`mapAccount` 只取 `d.profile.nick` → null → 误清凭据 + 登录页只显示「已登录」没有昵称。补上 `profile.info` 和 `profile.musicid`。
- **UX：「我的」页登录按钮反映登录态**。之前按钮固定文字「登录」，看不出哪些已登录。`PluginViewModel` 加 `accounts: StateFlow<Map<id, ProviderAccount?>>` + `refreshAccounts()`，`PluginSection` 在 `ON_RESUME` 时刷新，按钮显示「已登录 · 昵称」（primary 色）。
- **已验证**（真机 vivo PD2339）：三平台扫码 → 803 → 显示真实昵称 → **force-stop 重启 → 三个都保持登录**。网易云「用户 ****」/ QQ「<昵称>」/ 酷狗「<昵称>」。截图 `docs/screenshots/m8_login_all_phone.png`、`m9_login_netease_phone.png`、`m9_login_qq_phone.png`、`m9_login_kugou_phone.png`。
- **排障经验**：`currentAccount` 失败时上游 code 全 `undefined` 说明是本地 JS 抛错，不是上游拒绝；`onLoginFailure` 回调里把 `f.error.stack` 前 4 帧打出来才能定位（这次靠它抓到 `bu.mask`）。诊断用的 `logWarn` 验证完删掉，不留 token 前缀。
- **真机 SAF 部署**：release 包 `run-as` 不可用，插件走「我的」→「导入 .museplugin」→ vivo 文件管理器选 `/sdcard/Download/` 下的文件；**导入后必须 `am force-stop`**，否则 Node worker 仍跑旧代码。

## ADR-021：合集详情页 — 一个页面按 `ref.kind` 分流，三平台上游接口选型（2026-12-29，M9.3）

- **决策**：不做「专辑页」「歌单页」「榜单页」三个页面，做一个 `CollectionDetailScreen`，路由 `collection/{providerId}/{kind}/{id}?title&subtitle`，按 `ref.kind` 分流到 `getAlbum` / `getPlaylist` + `getAlbumSongs` / `getPlaylistSongs`。发现页卡片把标题 / 副标题带过去做占位，元数据到达前头部不空白。对齐 Rhine `SongSheetDetail` / `AlbumDetail` 的「头部 + 曲目列表」结构。
- **切平台即关闭**：ViewModel 监听 `platformSession.generation`，变化时置 `platformGone`，Screen 用 `LaunchedEffect` 调 `onPlatformGone()`（`popBackStack`）；在途响应按 generation 丢弃。这是 ADR-019 的自然推论——合集属于某个平台，平台切走后这个页面没有意义。
- **QQ：直调 service 层，不经 Koa handler**（延续 ADR-016）。`songListDetail({ params: { disstid } })` → `response.cdlist[0]`，`songlist[]` 一次到齐（263 首实测），本地分页；算法歌单匿名只回 code 10、隐私歌单 subcode 4000 → 有 token 时带 `readWithCredential: svc.getAuthenticatedSongListDetail(token, id)` 重读。`getAlbumInfo({ params: { albummid } })` → `response.data.{ mid, name, aDate, desc, total_song_num, list[] }`，`list[]` 是 `songmid` / `albummid` 平铺格式，`mapSong` 加兼容分支。**`setLegacyHttpTransport(createAxiosLegacyTransport())` 从 `ensureService` 挪到 `create()` 入口**——匿名 op（合集页不需要登录）不触发登录服务，之前会报 `transport is not registered`。
- **酷狗：歌单 id 必须是 `global_collection_id`**（ADR-017 遗留确认）。`top_playlist` 条目同时有 `specialid` 和 `global_collection_id`，`playlist/track/all` 只认后者（形如 `collection_3_509004757_37_0`），用 `specialid` 回 20003。`mapPlaylist` 的 `ref.id` 改成 `global_collection_id || gid || listid || specialid || id`。`playlist_track_all` 的歌曲 `name` 是「歌手 - 歌名」且 `songname` 为空 → 按 `" - "` 拆，歌手优先 `singerinfo[]`。`album_songs` **pagesize 上限 50**（实测 100 → 20010 invalid param），`playlist_track_all` 上限 100。`album_detail` 的 `data[0]` 无曲目数 → `getAlbum` 多调一次 `albumSongs pagesize:1` 取 `total`。
- **网易云：`playlist_detail` 上游写死 `n: 100000`**，`limit` / `offset` 不生效，一次返回全部曲目。之前 `playlistSongs` 传 `limit` 给上游 → 第 2 页返回和第 1 页一样、`more` 永远 true。改成本地切片（和 `albumSongs` 一样），`total = trackCount`。超大卫歌单（>1000 首）每次翻页都重拉全部——可接受，M9.3 范围内不做缓存。
- **模型**：`Album` / `Playlist` 加 `description: String?`，三插件 `mapAlbum` / `mapPlaylist` 填（QQ `desc` 去 `<br>`、酷狗 `intro`、网易云 `description`）。
- **已验证**：桌面三平台 `collection` 命令 + 模拟器三平台歌单 + 酷狗专辑 + 「播放全部」+ **真机 PD2339 三平台歌单**（网易云 34 首 / QQ 92 首 / 酷狗 212 首）。详见开发计划 M9.3。
- **明文 HTTP 与封面 CDN**：App 默认禁明文（`network_security_config.xml`），只对白名单域名放行。酷狗歌单封面走 `c1.kgimg.com`（不在 `kugou.com` 下），release 包里整块空白。**插件侧优先把 `http://` 升级成 `https://`**（酷狗图片 CDN 都支持 https），白名单补 `kgimg.com` 只做兜底——这样以后别的 CDN 域名也不用改 App。QQ / 网易云的封面本来就是 https，不受影响。
- **不做**：合集内搜索 / 排序 / 收藏到曲库（M9.4+）；超大卫歌单分页缓存；`collection` 路由的 `providerId` 参数目前只做校验（`load()` 时和当前平台比对），不支持从别的平台入口直接打开——ADR-019 单平台视角。

## ADR-022：曲库页按当前平台渲染 + 播放降级（2026-12-29，M9.1）

- **决策**：曲库页不做一个全局库，按当前平台分流——本地平台继续 `LibraryScreen`（扫描的本机歌曲）；在线平台 `OnlineLibraryScreen` 显示账号 /「我喜欢的音乐」/「我的歌单」。接 `PlatformSession.accountCurrent()` / `userPlaylistsCurrent()` / `likedSongsCurrent()`，按 capabilities 兜底。
- **上游接口选型**：网易云 `userPlaylists` + `likedSongs`（`likelist` 取喜欢 id 再分页取歌）；酷狗「我喜欢」= `userPlaylists` 里 `type=0 && is_def=2` 的官方歌单，曲目走 `playlist_track_all_new`（对齐 Rhine `library.mjs`），列表里过滤掉这条避免和喜欢重复；QQ 走 `service.getUserPlaylists` / `service.getUserLikedSongs`（登录后可用）。
- **播放降级**：新增 `OnlinePlaybackController.playAllSkippingUnavailable()`，逐首串行解析、失败的跳过、全部失败才报错；只给曲库页（喜欢 / 歌单）用，因为喜欢列表混 VIP 曲很常见；搜索 / 合集详情保持 `playAll` 全有或全无，避免用户点「播放全部」时静默漏歌。
- **已知边界**：网易云非 VIP 曲 `No available source found`（unblock 替代音源也为 null）、酷狗 VIP 曲 `AUTH_EXPIRED` 属账号 / 版权限制，不是代码问题；QQ 真机登录遇上游 code 20279「登录设备数已达上限」，需用户在 QQ 音乐 App 清理设备后再验。
- **验证**：模拟器 + 真机 PD2339（release）：网易云 26 首喜欢 + 10 歌单、酷狗 3 首喜欢 + 默认收藏、QQ 未登录引导。

## ADR-023：音乐来源 + 插件市场（2026-12-30，M9.4）

- **决策**：按 Rhine 布局做两个独立页——「音乐来源」（`sources`，2 列平台卡网格 + 当前平台高亮 + 登录态 + 第三方插件入口 + 两行说明）和「插件管理」（`plugins`，单页两段：01 插件市场 / 02 已安装，不是 tab）。「我的」页改成两行入口；`PlatformSwitcherDialog` 保留给搜索 / 发现页顶栏，加「音乐来源…」按钮。
- **平台列表口径**：`PlatformSession.platforms` 从「只列 READY 的 provider」改为 `combine(providerRegistry.status, pluginRegistry.plugins)` 列出**所有已启用插件**（+ 本地音乐），`PlatformEntry.ready / statusLabel` 标记能否切换；这样未登录 / 初始化中 / 出错的平台也会像 Rhine 一样出现在来源页，只是变暗不可切。`ProviderDescriptor` 加 `detail / publisher` 供卡片展示。
- **市场数据层**：`core/plugin/PluginMarket`——`MarketEntry` 对齐 Rhine `index.json`（`package{url,size,sha256}` 为可选附件）；`refresh()` 用 `HttpURLConnection`（15 s 超时，支持 `file://`）拉索引；`install(entry)` 优先整体下载 `package`（写临时文件 → size / SHA-256 校验 → 交给 `PluginPackageInstaller.install(InputStream)` 走既有全部校验：条目数 / 体积 / 路径穿越 / manifest / requiresHost / entry+files 哈希），无 `package` 时按 `path + files` 拼 ZIP 兜底。**不新开 HTTP 服务器，也不绕过安装器**——保持 ADR-014 的安全边界。
- **市场索引**：`scripts/build-market.mjs` 从 `build-plugins/` 生成 `market/index.json` + `market/packages/`（MUSE 自研插件的本地/离线市场，可 `file://` 联调或推送 GitHub）。默认地址后来改为 Rhine 插件市场（见 ADR-024），muse 本地市场仅作备用；市场地址可在页面上点按修改（本地联调入 `file://`）。
- **联调注意**：Android 10+ 分区存储下 `file:///sdcard/...` 会 EACCES；模拟器 debug 包用 `run-as` 把 `market/` 放进 `files/market/`，地址填 `file:///data/data/com.muse.android/files/market/index.json`。release 包无法 `run-as`，远程安装依赖 GitHub 市场仓库。
- **Scroll 容器 item 的 UI 陷阱**（本次踩坑）：`LazyVerticalGrid` / `LazyColumn` 的 `item {}` 内容是 **Box 语义**，多个子元素直接平铺会叠着画（表现为文字互相重叠），必须包 `Column`；卡片里的「当前平台」竖条应从 `Box` 叠加改成 `Row[竖条 | Column]`；`Row` 左右两段文字用 `SpaceBetween + weight(1f, fill = false) + Ellipsis`，避免 publisher 撑满整行压到标签；`maxLines = 1` 的单行文本遇到超长不可折行 token（URL）会被整体挤到第二行后裁掉，只剩前缀——拆成标签 + URL 两行显示。
- **验证**：模拟器 file:// 市场加载 4 个插件、重新安装 msr 提交后 snackbar「已安装 塞壬唱片 v1.0.0（替换旧版）」、插件目录更新；真机 release 待建仓后验远程安装。

## ADR-024：直接接入 Rhine 插件市场 + Rhine v2 插件兼容层（2026-12-30）

- **决策**：不再自建/自托管 MUSE 市场，默认市场直接指向 Rhine 插件市场 `Rhine-Music-Database/Rhine-Plugin-Market`（用户给的 `github.com/MikeQu223/Rhine-Plugin-Market` 重定向到同一仓库；raw 索引与参考库一致，6 个插件）。`DEFAULT_INDEX_URL` 失败时自动回退 jsDelivr 镜像 `gcore → testingcf → fastly`（真机直连 raw.githubusercontent 报 Connection reset；PC 直连测试 raw/cdn.jsdelivr 被重置、三个 jsDelivr 节点 200，gcore 下载最快；镜像上 bilibili plugin.cjs 与 manifest SHA-256 一致）。成功地址作为后续相对路径下载基址；自定义 / `file://` 地址不改写。索引条目只有 `files` 没有 `package`，所以 `install()` 走既有的 `installFromFiles` 拼 ZIP 再交给 `PluginPackageInstaller`（全部哈希校验），不绕过 ADR-014 的安全边界。
- **Why 兼容层**：Rhine 插件是 v2 契约（`module.exports = { create(host) }`、位置参数 `dispatchNative(op, args[])`、统一 Entity/Track/Page 模型、`requiresHost >=2.0 <3.0`），与 MUSE 自研插件（函数导出、命名参数对象、MUSE 模型、host API 1.0）不同。新加 `rhine-compat.cjs`（源 `scripts/rhine-compat.src.cjs`，esbuild 打包，含 `qrcode`）在不改任何市场插件的前提下做适配：host 适配、op/模型翻译、`loginBegin` 只有 `qrText` 时生成二维码 data URL、错误归一、自适应分页（按 `rawCount` 推进并切 MUSE 页大小；合集曲目用 `detail()` 返回的完整曲目本地分页，因为 netease/qq 的 `trackPage` 只支持 artist、bilibili 的只支持 UP 主）、Rhine v2 插件透传全部凭据（bilibili 需要 bili_jct/DedeUserID 等）。**唯一发现的插件问题**：`china_ip_ranges.txt` 第二处 fallback 读取会打一条无害 ENOENT 日志（第一处已成功读取）。
- **每请求 create(host)**：Rhine 契约规定 create 每请求调用；酷狗/QQ 在 create 里快照 `host.cookies()`，共享一次 create 会导致登录态永远读不到。兼容层改为每次 dispatch 重新 `factory.create(makeHost())`，跨请求状态放 `secretState` 与模块级缓存。
- **secretState 持久化**：Rhine `secretState.X` 在 host 侧持久化成 cookies 的 `__X`（QQ `__qqSessions`、酷狗 `__kugou`、rymusic `__ytOAuth`）。兼容层用 Proxy 把 `secretState.X = ...` 写透成凭据字段 `__X`（JSON 字符串），下一请求 `host.cookies()` 里以对象还原；这是 QQ/酷狗重启后保持登录的关键（QQ 只把 `qqmusic_session` 放 cookie，会话在 `__qqSessions`；酷狗没有普通登录 cookie，全在 `__kugou`）。
- **宿主 API 2.0**：`HOST_API` 两处（安装器 / JNI 握手）升到 `2.0`，老 MUSE 插件 `>=1.0` 仍兼容；`PluginManifest` 增加 `runtime / operations / library / requiresClient`（`runtime.env` 展开 `$dataDir` 到 `filesDir/plugin-data/<id>`、`$variant` 默认 standard，供 host.env() 使用）；`login.methods` 兼容数组与单对象（kugou/bodian/bilibili 是单对象，之前会被解析成空登录方式）。
- **worker 放行面与 Node18 兜底**：Rhine 插件需要 `vm` / `module`（netease 用 vm 载入 upstream/auth.js、user.js 与动态模块）、`child_process`（netease 的 jsdom/Unblock、QQ 的 app.js 顶层 require），以及 `worker_threads`/`fs/promises`/`stream/web`/`util/types`/`diagnostics_channel`/`perf_hooks` 等；这放松了原先「禁止逃逸」的白名单，安全模型退回与桌面 Rhine 相同的「用户主动安装的第三方插件」信任模型，记此权衡。nodejs-mobile 的 libnode 没带 ICU：`new TextDecoder(..., {fatal:true})` 抛 `ERR_NO_ICU`（netease 直接加载失败），worker 包一层 `TextDecoder` 兜底（去 fatal / 不支持编码降级 utf-8），并补 `Headers.getSetCookie`；`ping` 由 worker 统一应答（Rhine 无此 op），失败响应也把 `cookieUpdates` 提到顶层，补齐 `__reload` 热重载（`NodeProviderManager` 监听 revision，安装/升级/重装（目录 mtime）/启停后自动 reload + 重新注册，无需杀 App）。
- **rymusic 明确不支持 Android**：manifest `runtime.platforms` 只有 windows/macos/linux，且 bundle 用 `\p{}` 正则、Node≥20 API、被禁内置模块——安装器按 `runtime.platforms` 直接拒绝（「插件不支持 Android（仅支持：windows / macos / linux）」），不在列表出现（市场列表里仍可见，点安装会提示）。
- **平台列表口径（用户要求）**：音乐来源只显示**已安装且已启用**的插件；未安装不显示、安装后出现、卸载/禁用消失。同名去重保留高版本（Rhine `qq` 2.1.0 盖过旧 `qqmusic` 1.1.0 的「QQ 音乐」卡片；旧插件仍可在插件管理停用/卸载），`resolve()` 只在可见平台里选默认，避免落到被隐藏的旧插件。「支持歌单编辑」/登录态也只统计已启用插件，并识别 Rhine `capabilities.mutations.{likeSong,updatePlaylistTracks}`，使底栏与 Rhine 截图一致。
- **启动竞态**：多个 Rhine 插件使 worker 启动达十几秒——`NodeProvider.initialize()` 等 `bridge.isReady`（≤35s）再 ping，`INIT_TIMEOUT_MS` 15s→40s、`waitForReady` 10s→30s；`PlatformSession` 启动时等保存的平台进入 READY/ERROR（≤25s）再 resolve，避免把保存的平台误回退成本地并覆盖保存值。未注册的已启用插件卡片显示「初始化中」。
- **市场稳健性**：`refresh()` 加请求序号（旧请求不覆盖新地址结果——曾出现默认 GitHub 超时把已载 6 个插件的成功结果覆盖成失败）；`install()` 提前置 Downloading 挡并发、files 模式按文件进度更新。
- **验证**：真机 PD2339 release：默认市场回退 gcore 镜像加载 6 插件 → 装 bilibili/bodian → 自动热加载 → 来源页只多出这两个已安装平台 → 切哔哩哔哩搜索「Jay」50 首 → 点播 `state=PLAYING(3)` position 20.9s（经插件 127.0.0.1 本地音频代理；`network_security_config` 放行 localhost 明文）。模拟器：6 插件全部加载；发现/搜索/歌单合集分页/B 站播放通过；QQ 大歌单在模拟器偶发上游 500（PC 同歌单成功，线路问题）；每日推荐等登录分区正确提示 401。截图 `m94_sources_phone.png`、`m94_bili_search_phone.png`、`m94_bili_playing_phone.png`。

- **后续收紧（同日）**：(1) 市场列表预筛——索引条目没有平台信息，`refresh()` 后并行预取各条目 manifest（小文件、带超时）得出 `MarketCompat`，不兼容条目按钮禁用并显示原因，预取失败保持 Unknown 不阻塞列表；判定逻辑 `PluginMarket.compatOf` 与安装器的拒绝逻辑同源，但安装器仍是最终防线。(2) 自定义市场地址持久化到 DataStore，镜像回退地址不持久化（每次启动从 raw 重新探测、上次成功的镜像优先作为候选），`setIndexUrl("")` / 等于默认即清除。(3) `indexUrl` / `customIndexUrl` 改为 `StateFlow`，`marketLoading` 加请求序号——镜像回退、换地址后 UI 即时刷新，并发刷新不会提前清 loading。

## ADR-025：蔚蓝档案（Blue Archive）风格 UI 重做 + 市场屏蔽不兼容插件（2026-12-30）

- **决策**：用户要求「之前所有的 UI 推倒重来，还原蔚蓝档案风格」，引用 `https://github.com/Tommhy0/ba-frontend-style`（v3.4.0，BA-inspired 设计规范，非官方）。以该规范为参考，在 `core/design` 重新实现一整套 Compose 主题与组件（详见 `docs/MUSE_BA_DESIGN_SYSTEM.md`），并重写全部页面与播放器 UI；同时按用户要求把不适用 Android 的插件从市场列表**直接屏蔽**（而非置灰）。**不改业务逻辑**：所有 ViewModel / 数据流 / 路由 / 回调 / 文案语义 / 能力判断保持原样，只重写 `@Composable` 视觉层；`PrismColors` 旧名保留为 BA 色板映射、旧组件签名兼容。
- **色板与形状**：藏青/深蓝结构 + 青蓝操作面 + 浅蓝背景 + 白卡 + 少量黄色强调；**按钮填充只用四种**：青蓝 `#72DAFF`、浅蓝 `#EAF4FF`、白、黄 `#FFD340`；不用紫色；错误/警告只用文字色/细边（`ErrorText #913333` 等）；斜切按部件选择（10° 按钮 / 斜切章节牌 / 斜切强调卡），重复列表用平直圆角青边内容条。
- **固定浅色主题**：BA 官方 UI 是浅色识别体系，因此 `MuseTheme` 固定浅色（`themeMode` 参数与 DataStore 字段保留兼容但不再生效），系统状态栏/导航栏改为深色图标（`enableEdgeToEdge(SystemBarStyle.light(...))` + `windowLightStatusBar=true`），启动窗口底色 `#EAF4FB`；Profile 的「外观」改为静态「蔚蓝档案 · 浅色」+ 色卡条，只保留「减少动效」开关。
- **组件化**：`BaColors` / `BaTypography` / `BaMotion`；`BaBackground`（浅蓝渐变 + 网格 + 交点十字 + 细点 + 宽斜向亮带 + 两层 0.2↔0.5 反向呼吸，减少动效时静止；根容器 `MuseApp` 只画一次）、`BaCard`、`BaSlantCard`、`BaButton`、`BaIconButton`、`BaTag`、`BaChip`、`BaTextField`、`BaSwitch`、`BaNotice`、`BaSectionHeader`、`BaDialog`、`BaEmptyState`、`BaLoading`、`BaBrandLogo`；重写 `MuseTopBar` / `MuseBottomNav` / `SongRow` / `AlbumCard` / `SourceBadge` / `GlassPanel` / `NowPlayingIndicator`。按下缩放 0.95 / 167ms；背景呼吸 1.25s。**不再使用 Material 默认皮肤的 Button / OutlinedButton / TextButton / OutlinedTextField / AlertDialog / Switch / Slider**（扫描 0 残留）。
- **品牌标题标志**：按 `ba-frontend-style` 的 `bluearchive-logo` 生成器算法（`#128AFA` 蓝字 / `#2B2B2B` 深字 / 光环 / 交叉 / 透明挖空 / 负 0.4 倾斜）用 Python PIL + 本地 Arial Rounded 离线生成 `muse_logo.png`（635×397，光环/交叉素材取自上游 MIT 副本，README 已注明）；`BaBrandLogo` 只在首页顶栏出现一次，其他页面用 `MuseTopBar` 标题。launcher 图标同风格重绘。
- **首页**：原来只是 `PlaceholderScreen` 占位。新增 `HomeScreen` + `HomeViewModel`：品牌顶栏（logo + slogan + 音乐来源入口）→ `BaSlantCard` hero（品牌标语 + 当前平台 + 开始探索/搜索歌曲）→ 继续播放（当前曲目卡，播放/暂停/下一首/点开全屏）→ 2×2 快捷入口 → 最近播放（`play_history` → `songs` 回表；本地直接 `LocalLibraryScanner.toMediaItem` 入队，在线先 `PlatformSession.switchTo(providerId)` 再走共享 `OnlinePlaybackController.play`，错误/提示用 `BaNotice` + 清理）。离开首页清空过期提示。
- **页面重做**：发现（概览卡 + 章节牌 + AlbumCard/SongRow + 可展开「更多」只为本地已有曲目，不伪造分页）、搜索（BaTextField + 最近搜索 chips 仅 `rememberSaveable` 内存级 + 结果行 + 平台切换 `BaDialog`；UI 层按关键词过滤旧请求错误，根因 VM 吞 CancellationException 未改）、曲库本地（新增 `@EntryPoint` 只读取 `PlayerController` 显示当前曲目、支持播放全部）、曲库在线（账号卡/未登录引导/喜欢/歌单）、合集详情（头部斜切卡 + 三类元数据 + 自动翻页 + 加载更多兜底）、我的（当前平台 hero + 入口 + 外观 + 减少动效；复用原先未用到的 `onLogin`）、音乐来源（2 列卡片，当前平台浅蓝底+青边+tag）、插件管理（地址卡 + 条目 + 详情 `BaDialog` + 地址编辑 `BaDialog`）、登录（二维码白卡 + 状态 + 刷新/取消）、迷你播放条（白色上圆角卡 + 青边 + 自绘进度线 + 青蓝圆钮）、全屏播放页（`BaBackground` + `BaSlantCard` 封面 + 自绘可拖动进度条 + 控制坞 + 替代音源提示）、歌词（当前行白卡青条 + 其余蓝灰 + 校准/导入/空态/错误）。
- **市场屏蔽不兼容插件**：原「预筛置灰」改为**直接隐藏**——`PluginMarket.refresh()` 拉完索引后并行预取各条目 `manifest.json`（8s 超时）得出 `Map<id, MarketCompat>`（Ok / Incompatible(reason) / Unknown），`filterCompatible()` 过滤掉 `Incompatible` 后再发布 `_index`，所以 UI 的「已载 N 个插件」只数可见条目（Rhine 市场 6 → **5**，rymusic 消失）；`Unknown` 保留条目（安装器仍兜底拒绝）；`compat` 全量保留供排查，`PluginMarketScreen` 的兜底不兼容提示保留。单测覆盖 `filterCompatible`。
- **取舍 / 已知**：固定浅色无深色模式；「最近搜索」不落盘；发现页不新增分页请求；歌词底栏新增导入 .lrc 入口；暂停时拖动进度条 UI 本地保留目标位置直到重新播放（`PlayerController.seekTo` 不乐观更新，未改）；`SearchViewModel` 的 `CancellationException` 吞掉问题仍在（UI 层缓解）；**截断优化**：真机大字体下关键文本按 BA「允许换行、高度随内容增长」放宽（SongRow/AlbumCard 2 行、合集头与播放页标题 3 行、来源卡 publisher 2 行/描述 3 行、市场 URL 3 行、账号昵称 2 行、弹窗平台名 2 行、首页继续播放/快捷入口 2 行），首页 hero 去重复 slogan、快捷入口文案缩短；极长文本在放宽后的行数上限外仍省略，歌单卡高度随标题行数略有差异。
- **BA 开屏动画 + 全局点击光效**（参考 SoraTune 演示，仅取效果）：
  - **点击光效**：`BaClickFxBox` 用 `pointerInput` 在 `PointerEventPass.Initial` 只观察按下沿、不消费事件，因此对任何按钮 / 滚动 / 手势零干扰；粒子用 `withFrameNanos` 帧循环推进，队列为空时不调度帧。根节点与 `BaDialog` 各包一层——`Dialog` 是独立窗口，主窗口的图层覆盖不到弹窗。`LocalReduceMotion` 为 true 时整个效果关闭（与 Profile「减少动效」开关联动）。
  - **开屏三段式（1.4s）**：碎片汇聚 460ms → 徽标 500ms → 幕布压扁退场 440ms。动画值（`MutableFloatState`）只在 `graphicsLayer` 与 `Canvas` 绘制阶段读取，避免每帧重组整棵树；副标文本只测量一次、每帧仅改 alpha；点按可跳过（把起点前移到退场段）。参考演示为 1.83s，按用户「要快」的反馈压缩；再短（0.9s）则用户反馈「动态加载又很短」，故定 1.4s。
  - **系统开屏只能透明化、无法移除**：Android 12+ 的 `SplashScreen` 由系统绘制，应用侧只能改 `windowSplashScreenBackground` 与 `windowSplashScreenAnimatedIcon`。这里用同色底 `#EAF4FB` + 1dp 透明 drawable，使静态页退化为「一块与动画起始帧同色的底」，视觉上无缝；`appReady` 延迟两帧挂载内容，使首帧只需绘制开屏，缩短静态底停留时间（模拟器 5.7s → 4.2s，真机约 0.42s）。
  - **取舍**：开屏用 `rememberSaveable` 存 `showSplash`，进程存活期间不重播（旋转 / 回后台再回来不再播），只有冷启动播一次；徽标用现有 `muse_logo` 位图而非重绘字标，与 BA 品牌 logo 保持单一来源；放慢抓帧用的 4.4s 常量只用于本地验证，不进仓库。
  - **Profile 文案**：副标改为「固定浅色主题，界面始终是浅蓝白卡风格」，不再出现用不到的「深色 / 跟随系统」。
- **验证**：`gradlew test` 全过（含 `filterCompatible` 新断言）；`:app:compileDebugKotlin` 0 error；模拟器 debug 逐页验收（首页/发现/曲库在线与本地/搜索/平台切换/播放/歌词/我的/来源/插件/详情/登录二维码/合集/首页跨平台点播，`dumpsys media_session` 见 `state=PLAYING(3)`）；release arm64 装真机 PD2339 验收首页、我的、音乐来源、插件管理「已载 5 个插件」，并复验截断修复（来源页 QODER LOCAL 两行完整、网易云描述三行完整、搜索「jay」B 站长标题两行、发现页两行标题）；真机验收开屏（首帧 #EAF4FB 纯底、无静态图标页）、主页点击光效、弹窗内点击光效、「我的」页新文案。截图 `docs/screenshots/m95_*`（模拟器 18 张 + 真机 9 张）。

## ADR-026：平台切换入口收口到「我的」页（2026-12-30）

- **决策**：用户要求「其他所有地方都不要有音乐来源切换，音乐来源切换和音乐模块切换只能在设置里切」。**「我的」→「音乐来源」页（`Routes.SOURCES`）成为切换平台与插件管理的唯一入口**；首页 / 搜索 / 发现 / 在线曲库四页顶栏的「切换平台」按钮、全局 `PlatformSwitcherDialog`、以及 `AppViewModel.switcherOpen / openSwitcher / closeSwitcher` 全部移除。`AppViewModel.switchPlatform(id)` 保留（`MusicSourcesScreen` 在用）。
- **替代引导**：首页顶栏右侧改为「设置」齿轮（`Icons.Rounded.Settings`），快捷入口第四格由「音乐来源 / 切换平台 / 插件」改为「设置 / 平台切换 / 音乐来源」，两者都跳「我的」tab；首页 hero 卡的「当前平台」`BaTag` 是只读信息，保留。搜索 / 发现 / 在线曲库在**本地平台**或**平台不支持**的空态里，主按钮改为「去「我的」切换平台」（`Icons.Rounded.Tune`，跳 `Routes.PROFILE`），文案指向设置页，不直接切换。
- **删除的代码**：`SearchScreen.kt` 里 143 行的 `PlatformSwitcherDialog` + `PlatformOption`；`DiscoverScreen` / `OnlineLibraryScreen` / `SearchScreen` 的 `onSwitchPlatform` 参数改为 `onOpenSettings`；`HomeScreen` 的 `onOpenSources` 改为 `onOpenSettings`。全仓库 `onSwitchPlatform|openSwitcher|switcherOpen|PlatformSwitcherDialog|"切换平台"` 零残留。
- **验证**：单测全过；模拟器 debug 逐页 dump——搜索 / 发现 / 曲库顶栏均无 `content-desc="切换平台"`；「我的」页仍有「音乐来源」；进来源页点「网易云音乐」后「当前平台」tag 从右列（QQ）移到左列，首页 hero 卡显示「当前平台 网易云音乐」；切回 QQ 同样即时生效、无确认弹窗。

## ADR-027：Node 运行时不可重启——记为已知限制（2026-12-30）

- **背景**：阶段三原计划做「Node 线程崩溃后自动重启」。调研后确认**在当前架构下不可行**：`native-lib.cpp` 通过 `node::Start(argc, argv)` 启动 nodejs-mobile 的 libnode，Node 的 `InitializeOncePerProcess` 在同一进程内不可重入，二次调用会 abort。且 `@Singleton NodeRuntime` 被 `NodeProviderManager` 与 `PluginViewModel` 直接注入，替换实例需要改 DI 图。
- **决策**：回退 `NodeRuntimeHolder` 的自动重启改动（已 `git checkout`），**不做崩溃自动重启**。`exitCode` 保留给上层展示；崩溃后用户需重启 App。风险登记表「Node 运行时崩溃」一项补充此结论。
- **后续可选方向**（不在本次范围）：把 Node 放到独立进程（`android:process=":node"` + AIDL），崩溃后可杀进程重建；代价是每次调用跨进程、插件 `ctx` 要序列化，重构量大，且与 Rhine 的宿主契约不兼容。

## ADR-028：安装同名插件时自动停用旧的同名插件（2026-12-30）

- **背景**：用户反馈「插件市场装了 QQ 音乐后，原本的版本不会更新」。排查确认**不是安装/更新逻辑 bug**：App 默认连 Rhine 官方市场，其 `qq` 插件（v2.1.0）与 MUSE 自打的 `qqmusic`（v1.1.0）是**两个不同 id 的插件**，安装器按 id 覆盖，所以装 `qq` 不会动 `qqmusic`。而 `PlatformSession.toEntries()` 按显示名去重只展示版本高的，用户看到「QQ 音乐」还是旧版本号，于是以为没更新。实际两个插件同时启用、同时加载进 Node。酷狗同理（Rhine `kugou` 版本更高，市场卡显示「可更新」）。
- **决策**：在 `PluginViewModel` 新增 `installMessage(r)`，市场安装与本地导入两个入口统一使用：安装成功后扫描已启用插件，若有**显示名相同但 id 不同**的，自动调用 `PluginRegistry.setEnabled(id, false)` **禁用**（不卸载，用户可在列表里重新启用），提示文案改为「已安装 X vN，已自动停用同名的 Y vM（publisher），避免两个插件同时加载」。无论是否替换了同 id 旧版（`replaced`）都执行此检查。
- **不做的事**：不卸载旧插件（保留用户可回退）；不把 MUSE 插件推到 Rhine 市场（审核不可控，且不解决根本问题）；不抬版本号骗去重（治标）。
- **验证**：模拟器上 `qq`(Rhine 2.1.0) 与 `qqmusic`(MUSE 1.1.0) 同时启用、`plugins-state.json` 为 `{}`；从市场重装 `qq` 后状态文件变为 `{"disabled":["qqmusic"]}`，logcat 可见 `__reload`。

## ADR-029：debug 构建内置「音乐源验收面板」（2026-12-30）

- **背景**：阶段二要验收 5 个平台 × 12 项功能。手工 UI 操作慢且不可靠（模拟器 uiautomator 坐标漂移、市场加载时机），也无法覆盖 `getArtistAlbums` / `likedSongs` 这类没有直接 UI 入口的接口。
- **决策**：新增 `ProviderAudit`（`@Singleton`）对单个 Provider 顺序调用 `MusicProvider` 公开接口：搜索（歌/专辑/歌手/歌单）→ 详情 → 专辑/歌手 → 歌单 → 推荐 → 收藏列表 → 收藏操作 → 播放资源 → 歌词 → 登录态/登录方式，每项记 PASS / FAIL / UNSUPPORTED 与耗时。UI 面板 `ProviderAuditPanel` 挂在插件页「03 音乐源验收」区，**仅 `BuildConfig.DEBUG` 时进入 Compose 树**，release 不渲染。结果同时写 logcat（tag `MUSE-AUDIT`），`adb logcat -d | grep MUSE-AUDIT` 即可导出。
- **边界**：只调 Provider 公开接口，不绕过 Provider 直打上游——所以 PASS 即 App 内该功能可用。「需登录」的项在未登录时记 FAIL（AuthExpired），面板说明文字已注明不代表功能缺失。`likeSong` 只做 `likeSong(false)`（净效果「未收藏」），不动用户数据。
- **附带修复**：Rhine 插件用 HTTP 400 + `errorKey: '*.unsupported'` 表示「功能不存在」，兼容层原来一律映射成 `INVALID_ARGUMENT`，UI 会把「没有这个功能」当参数错误提示。`scripts/rhine-compat.src.cjs` 的 `toMuseError` 新增 UNSUPPORTED 分支（`errorKey` 含 unsupported，或 message 匹配「暂不支持的操作 / 不支持的操作 / 插件不支持」）；措辞刻意收紧，不把「这首歌不支持播放」之类内容限制误判。产物由 `scripts/build-rhine-compat.mjs` 重新生成。
- **产出**：`docs/MUSE_PROVIDER_ACCEPTANCE.md` + `docs/acceptance-logs/`（原始数据）。

## ADR-030：删除首页（2026-12-30）

- **背景**：用户反馈首页臃肿——「快捷入口」四格（发现 / 曲库 / 搜索 / 音乐来源）与底栏 tab 完全重复，hero 卡的营销文案（「把喜欢的歌装进自己的空间」）没有信息量。
- **决策**：整个首页删除。底栏改为 4 个 tab（发现 / 曲库 / 搜索 / 我的），启动直接进「发现」。`HomeScreen.kt` 删除；`Routes.HOME` / `tab_home` / `Icons.Home` 清理。
- **影响**：「继续播放」「最近播放」两个区块随首页消失（MiniPlayer 仍在）。ADR-031 把「最近播放」作为二级页面带回来。

## ADR-031：「播放器优先」——启动即播放页，一键续播（2026-12-30）

- **背景**：用户原话——「一个播放器是拿来放歌的，放歌才是主要功能……从点开 App 到实现我想要的功能要几步？我在 B 站听歌要点开我的→收藏夹→找音乐→全部播放→随机播放，卡两三分钟」。要求：打开就是播放页，自动记住上次位置，点播放即续播；播放页只留下一曲 / 上一曲 / 音量 / 播放顺序等基础控件，其余全部收进二级页面；**不要底栏**；搜索只留一个放大镜。
- **决策（三项均经用户确认）**：
  1. **启动行为**：打开显示上次曲目 + 进度，**暂停态**，点播放才出声（不出声是用户选的，避免公共场合突然外放）。
  2. **搜索入口**：播放页顶栏 🔍 → 搜索页，搜到点歌替换队列播放。
  3. **二级页面**：播放页顶栏 ≡ → 统一「菜单」列表（曲库 / 我的歌单 / 最近播放 / 发现 / 音乐来源 / 插件 / 设置），不再有底栏。
- **实现**：
  - `PlaybackSessionStore`（`core:player`，SharedPreferences）：存 `currentKey / index / positionMs`。队列 key 列表仍在 Room `play_queue`（不改 schema）。
  - `QueueManager.persistSnapshot()` 同时写会话位置；新增 `persistPosition()` 由 `PlayerController` 进度轮询**每 10 秒**调一次——force-stop / 系统杀进程不走暂停流程，没有这条进度就是 0。
  - `PlayerController.restoreQueue(items, index, positionMs)`：`setMediaItems + prepare + playWhenReady=false`；`whenConnected{}` 让恢复等 MediaController 连上 Service 再跑。
  - `PlaybackSessionRestorer`（`app`）：启动后读快照 → `songs` 表反查 → 本地歌直接构造 / 在线歌重新 `resolvePlayback`（URL 有时效）→ 当前曲必须解析成功否则放弃，其余失败的跳过。
  - `FullPlayer` 顶栏：≡ 菜单 / 🔍 搜索 / ⚙ 设置；新增音量条（`AudioManager.STREAM_MUSIC`）；歌词改为点封面切换（原顶栏按钮位让给搜索）。
  - `MuseApp`：`startDestination = PLAYER`，删底栏 / MiniPlayer / `navigateTab`；新增 `MENU` / `RECENT` 路由。`HomeViewModel` 改为 `RecentViewModel`（`ui/recent/`）。
- **验证（模拟器）**：播到 0:16 → force-stop → 重启恢复到 0:10（10 秒粒度）且暂停态；菜单 → 最近播放（5 条）→ 返回 → 搜索，导航全通。
- **修订（阶段四稳定性测试发现）**：原实现 `switchTo()` 切平台时连会话位置一起清，用户切到别的平台搜首歌再重启就「未知曲目」。改为队列 key 列表也存进 `PlaybackSessionStore`（`queueKeys`），`clearQueue()` 只清 Room 不清 session，`loadSnapshot()` 优先读 session。验证：酷狗播到 1:57 → 切网易云（播放页空态）→ force-stop → 重启恢复「慢性病 · 酷狗音乐 1:57」。同时修了 `stopAndClearQueue()` cancel 进度轮询导致切平台后再播进度条不走的 bug。
- **修订（用户反馈「音乐来源」入口重复）**：原「我的 / PROFILE」页里 hero 卡按钮 + 01 区入口卡两处「音乐来源」，加上菜单页「音乐来源」共三处；「设置」项副标题承诺「音质 · 关于」但页面里没有。决定**整个删除 `ProfileScreen` 和 `Routes.PROFILE`**：菜单页成为唯一配置入口（音乐来源 / 插件 / 减少动效开关 / 关于卡），播放页 ⚙ 改为直达「音乐来源」。每个功能只有一个入口。
- **已知限制**：在线歌恢复要逐首 `resolvePlayback`，队列长时首屏可能先显示「未知曲目」几百毫秒再刷出来；当前曲解析失败（下架 / 需登录）则整个会话不恢复。

## 待用户确认事项汇总

已确认（2026-12-29）：
- ~~ADR-008 网易云 / QQ / 酷狗是否不做~~ → **全部接入，含 UnblockNeteaseMusic**
- ~~插件系统~~ → **APP 内嵌 Node.js（nodejs-mobile fork）**
- ~~登录~~ → **扫码 + 短信**
- ~~音源分发方式~~ → **可安装插件包 + 本地导入（ADR-014）**
- ~~聚合搜索 vs 平台独立~~ → **平台独立，切换停播放（ADR-019）**

仍需确认：
1. **ADR-007 遥测**：是否同意不接入任何崩溃上报？（建议：同意）
2. **minSdk 26** 是否符合你的手机？
3. **Git**：是否同意通过 winget 安装 Git（约 300 MB）？
4. **Android Studio**：安装（约 3 GB），还是继续命令行 + ADB？
5. **NDK**：M8 前需安装（约 1 GB），M2–M7 不需要。是否同意在 M8 前再装？
6. **ABI 范围**：只打 arm64-v8a（APK 小，覆盖绝大多数手机），还是也加 armeabi-v7a？建议只 arm64。
