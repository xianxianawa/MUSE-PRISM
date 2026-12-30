# MUSE 音源插件（`.museplugin`）

ADR-014 决定的可安装插件格式。APK 本身只带播放器、本地音乐和 Node 运行时；网易云 / QQ / 酷狗等在线音源都做成插件，用户在「我的 → 音源插件」里导入 `.museplugin` 文件安装。

## 包结构

`.museplugin` = ZIP，根目录平铺：

```
manifest.json      # 自动生成（见下）
plugin.cjs         # 入口，CommonJS 单文件（esbuild target node18）
LICENSE / THIRD-PARTY-NOTICES.md / sbom.cdx.json   # 可选，原样打包
```

`manifest.json` 由 `scripts/build-plugin.mjs` 从 `plugin.json` + 文件 SHA-256 生成：

| 字段 | 说明 |
|---|---|
| `id` | `^[a-z0-9-]{1,40}$`，与安装目录名一致 |
| `version` | semver |
| `requiresHost` | 如 `>=1.0 <2.0`，与宿主 `NodeJniBridge.HOST_API_VERSION` 比较 |
| `entry` / `files[]` | 每个 `{ file/path, sha256, size }`，安装时逐一校验 |
| `capabilities` | 与 `core:model.ProviderCapabilities` 同名布尔字段（`search` / `playback` / `lyrics` / `login` …） |
| `login.methods[]` | `{ id, type: "qr"|"sms"|"password", label }` |
| `credentials.auth.anyOf[]` | `[{ cookie: "MUSIC_U" }]` —— 需要随请求注入的凭据字段 |
| `quality.options[]` | `{ id, label, tier: "standard"|"hq"|"lossless"|"hires"|"master" }` |
| `media.hosts[]` | 封面/音频域名白名单 |

字段名对齐 Rhine `manifest.json` v2 的子集，便于直接移植 [Rhine-Plugin-Market](https://github.com/Rhine-Music-Database/Rhine-Plugin-Market) 的适配层。

## 插件契约

```js
// plugin.js
module.exports = function create(host) {
    // host = { pluginDir, manifest, hostApiVersion, log, credentials, getCredential(k), setCredential(k, v) }
    return {
        async dispatchNative(op, args, ctx) {
            switch (op) {
                case 'ping':       return { pong: true };
                case 'search':     return { items: [Song...], total, more };   // Song 与 core:model.Song 同形
                case 'getLyrics':  return LyricsDocument;
                case 'resolvePlayback': return PlaybackSource | null;
                default: throw { code: 'UNSUPPORTED', message: op };
            }
        },
    };
};
```

- 返回的 JSON 与 `core/model` 的 `@Serializable` 类型同形，`NodeProvider` 直接解码
- 错误用 `throw { code, message, authExpired?, retryAfterMs? }`，`code` 为大写常量（`AUTH_EXPIRED` / `RATE_LIMITED` / `NETWORK` / `UNSUPPORTED` / `INVALID_ARGUMENT` / `UPSTREAM`）
- 凭据：`ctx.credentials` 是本次请求的快照；调 `ctx.setCredential(k, v)` 后 Kotlin 侧会回写到 `CredentialStore`
- **不得** `require()` 外部 npm 包（esbuild 打成单文件）和 `child_process` / `fs` 写入插件目录外（worker 用 `Module._load` 拦截）
- **不得**直接写 `stdout`（会破坏 JSON-line 协议）；用 `host.log()` 或 `console.error`

## 操作名（`NodeProvider` → `dispatchNative`）

| op | args | 返回 |
|---|---|---|
| `ping` | `{}` | `{ pong: true }` |
| `search` / `searchAlbums` / `searchArtists` / `searchPlaylists` | `{ keyword, page, pageSize }` | `Page<Song/Album/Artist/Playlist>` |
| `getSong` / `getAlbum` / `getArtist` / `getPlaylist` | `{ id }` | 实体或 `null` |
| `albumSongs` / `playlistSongs` / `artistSongs` / `artistAlbums` | `{ id, page, pageSize }` | `Page<…>` |
| `resolvePlayback` | `{ id, qualityId? }` | `PlaybackSource` 或 `null` |
| `getLyrics` | `{ id }` | `LyricsDocument` |
| `discover` / `categories` | `{}` | `NamedId[]` |
| `discoverPage` / `categorySongs` | `{ id, page, pageSize }` | `Page<Song \| Album \| Playlist>`（多态：按每项 `ref.kind` 解码。发现页返回歌单/专辑墙是正常的，宿主不再要求全是 Song） |
| 排行榜伪歌单 | — | 把每个榜单映射成 `Playlist`（`ref.id` 带前缀：QQ 音乐 `top:<榜id>`、酷狗 `rank:<rankid>`，`owner` = 前三名预览）。宿主拿到 `PLAYLIST` 类型的 `ref.id` 后原样传 `playlistSongs`，插件按前缀分流到各自的榜内接口。别的平台做榜单可以直接复用这个约定 |
| `currentAccount` | `{}` | `ProviderAccount` 或 `null` |
| `loginBegin` / `loginPoll` | `{ method? }` / `{ key }` | `{ qrUrl, qrImage, key, expiresInMs }` / `{ pending: "waiting"\|"scanned"\|"expired" }` 或 `ProviderAccount`（扫码确认后凭据经 `ctx.setCredential` 回写）。网易云官方状态码：**800 过期 / 801 待扫码 / 802 已扫码待确认 / 803 成功**（别照抄上游注释，是反的） |
| `sendSmsCode` / `loginWithSmsCode` / `loginWithCookie` | `{ phone, code? }` / `{ cookie }` | `ProviderAccount` |
| `logout` | `{}` | — |
| `userPlaylists` / `likedSongs` | `{ page?, pageSize? }` | `Page<…>` |
| `likeSong` / `addToPlaylist` | `{ id, like }` / `{ playlistId, songIds[] }` | — |

## 打包

```bash
node scripts/build-plugin.mjs plugins/echo            # → build-plugins/echo-0.1.0.museplugin
node scripts/build-plugin.mjs plugins/netease          # 有 package.json 的插件自动走 esbuild
```

`build-plugins/` 已 gitignore。带 npm 依赖的插件先在自己的目录装依赖（仓库根没有 npm，用 pnpm）：

```bash
node <pnpm>/pnpm.mjs install --ignore-scripts     # 在 plugins/netease/ 下，产出 pnpm-lock.yaml 随插件提交
```

### 网易云（`plugins/netease`）

- 上游 `@neteasecloudmusicapienhanced/api` **锁定 4.41.1**（4.42.0 要求 Node ≥ 22，内嵌运行时是 18）——理由与补丁见 ADR-015。
- `netease-shim.js` 是 esbuild 入口：用**字面量 `require`** 列出用到的 `module/*.js`（上游 `main.js` 动态 require 不可打包），带懒初始化 `ensureConfig()`（xeapi 公钥 → 匿名 token → neapi 注册；任一步失败只跳过 neapi，不影响搜索/歌词/播放）。
- `build.mjs` stub 掉 `jsdom / pac-proxy-agent / tunnel / music-metadata`，并在打包期改写 `crypto.js` 的 `TextDecoder('utf-8', { fatal: true })` → `TextDecoder('utf-8')`（nodejs-mobile 无 ICU）。升级上游版本时留意 `[patch] ... 未找到 ... 跳过` 警告，说明补丁点已变动。
- 产物 `netease-2.0.0.museplugin` ≈ 589 KB。
- 桌面验证（不走 Android）：`node test-desktop.cjs <search|lyrics|resolve|qr|unblock|match> [arg]`，例如 `node test-desktop.cjs resolve 186016` 看 VIP 歌曲走替代音源（`isAlternative: true`）。
- 模拟器调试时可直接解压到 `files/plugins/netease/`（`adb shell run-as com.muse.android ...`），正式路径仍是「我的 → 音源插件 → 导入」。

### QQ 音乐（`plugins/qqmusic`）

- 上游 `@yakult-green-tea/qq-music-api` **锁定 3.4.0**。它是 Koa 应用形态，但**不起服务器**：所有 handler 都是纯函数 `(req) => {status, headers, body}`，`plugin.js` 用 `makeReq()` 构造 `req` 直接调 `searchResult` / `createGetMusicPlay` / `getLyric` 等 service 层——理由见 ADR-016。
- **`build.mjs` 的 `onResolve` 绕过上游 `exports` 限制**：上游只开放 `.`/`./node`/`./serverless`/`./mqtt`，我们要 import `dist/src/*` 下的内部模块。把 `@yakult-green-tea/qq-music-api/dist/src/<path>` 重定向到 `node_modules` 下的符号链接路径——**不要 `realpath`**：pnpm 把 axios/ws 放在 `.pnpm/<pkg>/node_modules/`，realpath 后 esbuild 会把上游包当成外部包解析失败。
- `package.json` **不能有 `type: module`**，否则 esbuild 把 `plugin.js` 当 ESM，`module.exports` 失效。
- stub 掉 koa 全家桶（`koa` / `koa-router` / `koa-bodyparser` / `koa-static`）和 `bufferutil` / `utf-8-validate`（ws 的可选原生 addon，ws 自己有 try/catch 兜底）。`TextDecoder` 无 ICU 补丁同网易云（`auth/bytes.js`）。
- 登录：`createNodeQrLoginService({deviceStatePath, authSessionRepository})` 的 `qq` 通道，MQTT over WebSocket 监听扫码事件。`checkQr` 返回 `{code: 800|801|802|803, cookie?}`——**状态码和网易云完全一致**，所以 `ProviderLoginScreen` 零改动。803 时 `cookie = "qqmusic_session=<token>"`，token 是 opaque 查找键；session 本体由库通过我们实现的 `AuthSessionRepository` 接口写 `<pluginDir>/state/auth-sessions.json`（`host.pluginDir` 由 worker 提供）。
- 匿名播放：`createGetMusicPlay(() => ({uin, guid}))` 的匿名分支（`CgiGetVkey`）。VIP 歌返回 `{url:'', restriction:{key:'url_unavailable'}}` → 插件抛 `AUTH_EXPIRED("这首歌需要登录 QQ 音乐后播放")`。
- 产物 `qqmusic-1.0.0.museplugin` ≈ 330 KB（esbuild bundle 2.01 MB）。
- 桌面验证：`node probe.cjs <search|lyric|play|qr> [arg]` 直接调库 service 层看**原始返回**（排查字段名用）；`node test-bundle.cjs <search|lyric|play|vip|albums|singers|playlists|qr> [arg]` 走打包产物，模拟 worker 的 `create(host)` + `dispatchNative`。
- `node scan-compat.cjs` 扫描产物里的 Node 20 特性 / ICU 敏感调用（上游 `engines >= 20` 是软要求，需确认没有硬特性）。

### 酷狗（`plugins/kugou`）

- **上游源码内嵌在 `upstream/`**（`MakcRe/KuGouMusicApi` 1.6.3，MIT）：`package.json` 里的 `kugoumusicapi` 从未发到 npm，GitHub 页面被 reset，只有 `codeload.github.com` tarball 可达。只保留 `module/`（279 个）、`util/`、`main.js`、`package.json`、`LICENSE`、`interface.d.ts`；运行时依赖走 pnpm。升级 = 重新下载 tarball 覆盖。
- 模块签名和网易云一致 `(params, useAxios)`，用 ADR-015 的 **shim 模式**：`kugou-shim.js` 字面量 `require` 13 个模块，替代 `main.js` 的 `fs.readdirSync` 动态加载。`createRequest` 对错误响应 **reject**（网易云是 resolve），`plugin.js` 的 `callMod()` 统一成永远 resolve。
- **不需要 ICU 补丁**（上游 `crypto.js` 的 `TextDecoder` 有 `typeof` 守卫）；`build.mjs` 只 stub `dotenv`。不要 `define` `process.env.platform`——上游 `runtime.js` 运行时赋值。
- **设备指纹必须稳定**：`/v5/url` 对 `mid`/`dfid` 敏感，随机 dfid 触发 SSA 验证码（`errcode 20028`）。首次 `register_dev` 拿真 dfid，和 `mid`（`calculateMid(getGuid())`）/ `webgl` 一起持久化到 `<pluginDir>/state/device.json`。
- 歌曲 id = `FileHash`。`NodeProvider` 的 `resolvePlayback` / `getLyrics` 只传 hash，所以 `mapSong()` 时把 `album_audio_id` / `duration` / `title` / `artist` 记进进程内 LRU（`songMetaCache`，500 条）。
- **歌词绕过上游 `search.js` 的 `type=lyric`**（走错路由，没有 `accesskey`）：插件自己请求 `lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword&hash&duration` → `candidates[0].{id, accesskey}` → 上游 `lyric({fmt:'lrc', decode:true})`。
- VIP 两种拒绝形态都映射 `AUTH_EXPIRED`：`error_code 35104`（`quality_degradable`）和 `status: 3 + priv_status: 0`（没有 url）。判断依据是"没有 url 且不是 SSA/网络错误"。
- 登录：`login_qr_key` 直接返回 `qrcode_img`（data URL），不用 `qrcode` 包；`login_qr_check` 的 `data.status` **0/1/2/4** 映射成 `expired/waiting/scanned`，成功时 `kugou_token` + `kugou_userid` 写凭据。`login_qr_authorize` 是"用已登录账号给新设备授权"，不是登录。
- 产物 `kugou-1.0.0.museplugin` ≈ 325 KB（esbuild bundle 1.75 MB）。
- 桌面验证：`node probe.cjs <search|url|lyric|qr|qrcheck|album|playlist|artist> [args]` 直接 require `upstream/module/*.js` 看原始返回；`node test-bundle.cjs <search|lyric|play|vip|qr|suggest|albums|singers|playlists|all> [arg]` 走打包产物。`all` 一次跑完。
- 已知：`playlist_track_all`（歌单内歌曲）匿名失败 `20010`；概念版（`process.env.platform = 'lite'`）未做。

### 塞壬唱片（`plugins/msr`）

- **零第三方依赖、不打 bundle**：`plugin.js` 只用 `node:https` / `node:fs` / `node:path`，`plugin.json` 声明 `"bundle": false`，`build-plugin.mjs` 直接把源文件复制成 `plugin.cjs`。`.museplugin` **6.1 KB**。
- 上游 `monster-siren.hypergryph.com/api/*` 完全公开、无鉴权；音频是 `res01.hycdn.cn` 的 `.wav` 直链（不校验 Referer / UA）。详见 ADR-018。
- **没有歌曲搜索接口**：`/api/songs` 全量（946 首，74 KB）一次拉下来本地按 token 过滤；专辑搜索走 `/api/search`（只搜专辑名）。
- 目录缓存：内存 10 分钟 + `<pluginDir>/state/{songs,albums}.json` 24 小时；上游不可用时退回磁盘缓存。
- 歌曲 id = `cid`（如 `"048752"`，**保留前导零**），专辑 id = `albumCid`。歌手是虚拟实体（`ArtistRef.id` = 歌手名）。
- `quality` 只有 `wav`（tier `lossless`），`audioQuality: false`；Instrumental 版 `lyricUrl` 为 null → `timing: NONE`。
- 桌面验证：`node test-bundle.cjs [all|search|lyric|play|albums|artists|album|albumsongs|discover|suggest] [arg]`，直接 require `plugin.js`。

调试辅助：`node scripts/find-provider-group.cjs <providerId> [maxScrolls]` 在模拟器搜索结果里慢滚找某个 provider 的分组标题（列表很长：4 provider × 20 首）。

## 安装校验（`PluginPackageInstaller`）

任一失败即拒绝，不留残留：
1. ZIP 条目 ≤ 200、总解压 ≤ 64 MB、路径无 `..`/绝对路径/反斜杠
2. `manifest.json` 可解析、`id`/`version` 合法、`requiresHost` 兼容
3. `entry` 与 `files[]` 的 SHA-256 / size 逐一比对
4. ZIP 里不得有 manifest 未声明的 `.js/.cjs/.mjs/.so`
5. 解压到 `plugins/.staging/tmp-*/` → `rename` 到 `plugins/<id>/`（原子替换）
