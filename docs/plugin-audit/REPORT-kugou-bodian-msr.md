# MUSE 插件审计与加固报告：酷狗 2.1.1 / 波点 0.1.8 / 塞壬 1.0.0

- 审计对象（均解包到 `.build-logs/plugin-audit/{kugou,bodian,msr}`）：`market/packages/kugou-2.1.1.museplugin`、`bodian-0.1.8.museplugin`、`msr-1.0.0.museplugin`。
- 运行时对照：`app/src/main/assets/nodejs/rhine-compat.cjs`（及其源码 `scripts/rhine-compat.src.cjs`）、`worker.cjs`、`core/provider`、`core/plugin`、`app/.../playback`。
- 参照物：B 站 1.9.2 修复（`market-overrides/README.md`、`.build-logs/upstream/REPORT.md`）。
- 方法：解包校验 → 可读源码对照（`.build-logs/rhine-ref/sources/{kugou,bodian}` 与市场包逐字节语义一致，仅换行/编码差异；菜单位置见下）→ 离线 mock（Node，无外网）→ 真实联网探针（2026-12-30，本机经 `127.0.0.1:7890`，匿名、未登录）→ 市场一致性校验。
- 结论分级：**P0 真 bug 且直接影响普通用户**（已产出候选修复）；**P1 风险/放大**（已产出候选修复）；**P2 低危/体验**；**无需改**；**未验证风险**。

> 菜单位置：`.build-logs/plugin-audit/{kugou,bodian,msr}` 是市场包原样解包；`.build-logs/rhine-ref/sources/**` 是上游可读源码（与市场包内容等价，已用 Python `difflib` 验证 `plugin.cjs` 归一化后完全一致）；酷狗市场包 `plugin.cjs` 是单行压缩产物（全部代码在 **L17**，下文用 **offset** 定位）。

---

## 0. 结论速览

| # | 结论 | 级别 | 归属 | 处理 |
|---|---|---|---|---|
| 1 | **酷狗凭据键错位**：插件写 `secretState().kugouCredentials`→兼容层存成 `__kugouCredentials`，下一请求插件读 `cookies.__kugou` 恒为 `undefined`。登录 token/ userid / dfid 每次请求丢失：登录“成功”后下一请求即匿名；每次搜索/播放都重复 `/register/dev`，上游限流后返回 503「设备注册未返回 dfid」——**本机实测 2.1.1 原 compat 6/6 首播放全部 503** | **P0** | **rhine-compat 根因** + 酷狗插件可兼容 | ① Lead 打 `patches/rhine-compat-kugou-credentials.patch` 并重建 compat；② 候选 `kugou-2.1.2` 同时加兼容读取（双保险）；线上对比见 §2.1、§6 |
| 2 | **酷狗 `/register/dev` 拿不到 dfid 时直接 503 拒绝播放**，但实测同一时刻无 dfid 时 `/song/url` 仍能返回可播 URL（36 首样本 22 首有 URL） | **P0/P1** | 酷狗插件 | 候选 2.1.2：软失败 + 5 分钟冷却，继续尝试 `/song/url`（`R7`） |
| 3 | **酷狗主 CDN 失败不回退备用地址**：`/song/url` 每条歌返回 2 个 CDN URL（实测主 `fsandroid.tx.kugou.com` + 备 `fsmobile.kugou.com`），插件只取第一个；主节点 403/404/5xx/断网就整首失败 | P1 | 酷狗插件 | 候选 2.1.2：本地代理保留全部白名单 URL，主失败/重定向到非白名单时自动切换备用（`R1/R2`），离线断言 503/403/302→备用 206 |
| 4 | **酷狗本机代理 token 30 分钟 TTL + 64 条 LRU**：已加载 100 首（「喜欢」一键播 100 首 / 加载 2 页）时前 36 首的本地 URL 被淘汰；暂停 >30 分钟再续播/回跳旧曲 → 404，播放器自动跳 3 首后报“链接可能已过期” | P1 | 酷狗插件 + App 兜底 | 候选 2.1.2：TTL 30min→2h、上限 64→512（`R1`）；另建议 Lead 后续在播放错误时重解析当前曲（见 §7） |
| 5 | **酷狗匿名默认音质 `exhigh`(320) 多数拿不到**：12 首样本里 320 仅 2 首可播、128 有 7 首；旧逻辑每首先 320 再 128 → 匿名用户每首 2 次 `/song/url`（叠加 #1 的 register/dev 放大） | P1 | 酷狗插件 | 候选 2.1.2：匿名且请求 exhigh 时直接走 128，每首 1 次；登录态仍先 320（`R3`）。显式选 lossless/hires 不变 |
| 6 | **酷狗 20028（官方客户端验证）未映射限流**：只抛 `UPSTREAM 502`；App 的 `appendOne` 只对 `RateLimited` 退避/停止，普通错误会继续逐首补队列 → 可能连续放大 | P1 | 酷狗插件 + compat 可兜底 | 候选 2.1.2：20028 / HTTP 429 → `429 + retryAfterMs`→App `RATE_LIMITED` 退避一次后停队列（`R3/R8`） |
| 7 | **波点 VIP 歌曲在高音质下请求放大**：`master` 未登录最多 6 次 `audioUrl`（实测 6 次全 20018），登录态每候选 kpk 失败还回退 signed → 最多 1+6×2=13 次；`lossless` 实测 3 次、`high` 2 次 | P1 | 波点插件 | 候选 0.1.9：20018/20019（明确「没有解锁付费歌曲」）立即停止整条音质回退链，并不再做 kpk→signed 回退；20012 仍保留降级。离线断言：登录态 VIP master 13→2 次、未登录 6→1 次（`B3/B5`） |
| 8 | **波点登录态每首多 1 次 `audioCatalog`**：`playback()` 无条件先 `service/music/info(native)`；实际只有臻品/全景声/母带才需要 catalog 判断档位 | P1 | 波点插件 | 候选 0.1.9：仅 `zhenpin/spatial/master` 才取 catalog；登录态默认/高品/无损播放 2→1 次，后台 50 首补队列 100→50 次（`B4`） |
| 9 | **波点未识别 429**：HTTP 429 变 503、业务码 429 变 502→App 当普通错误；无退避 | P1 | 波点插件 | 候选 0.1.9：HTTP 429（尊重 Retry-After）/业务码 429 → `RATE_LIMITED`（`B1/B2`） |
| 10 | 波点错误文案「可改用试听」但 MUSE 没有试听入口（`capabilities.preview` 仅被 `NodeProvider` 读入，App 从未调用；compat 也没有 `preview` op） | P2 | 波点插件 | 候选 0.1.9：改文案为「需要登录或开通 VIP 会员后播放」/「…没有播放权限（可能需要 VIP 会员）」，App 会员提示关键词可命中（`B6b`） |
| 11 | **市场包 `msr-1.0.0` 落后于仓库源码 `plugins/msr/plugin.js`**：`discoverPage('all')` 忽略分页返回全部 307 张专辑（`more:false`）；`getAlbum` 不合并目录元数据 → 专辑页 artist 为空、缺 `msrIntro` 映射（`belong` 仍从 detail 返回）；`mapAlbum` 未映射 intro | P2 | 市场包/构建 | 候选 `msr-1.0.1`：以仓库源码为基线 + 专辑/单曲 60s 短缓存（并发去重）+ 429 映射。线上：`all,20` 307→20 项；album.artist `""`→`"塞壬唱片-MSR"` |
| 12 | 市场元数据瑕疵：`index.json/index-v3.json` 中 msr `entry.file=plugin.js` 与包内 `plugin.cjs` 不一致；`market/plugins/<id>/` 只有 manifest，没有 fallback entry 文件；`index-v2.json` 仅 bilibili 落后（保留旧客户端） | P2 | 市场/构建脚本 | 当前 App 走 `package` 附件（sha256/size 校验）不受影响；仅在无 `package` 的旧客户端/回退路径会 404。建议构建脚本从 manifest 取 entry 名；本次未改 scripts |
| 13 | **App 侧残余风险（非本次插件 bug）**：`playProgressive` 仍会在点歌后串行补齐**全部已加载曲目**（50 首=50 次 resolve，100 首=100 次），只是把并发改成串行；播放出错不重解析（URL/代理 token 过期→自动跳 3 首后报错）。 | P2（建议） | App | 建议后续加“前瞻窗口”（如只预解析后 5~10 首）与 onPlayerError 重解析；本次不改 app/ |
| — | **无需改 / App 已覆盖**：空 Set-Cookie 忽略、401 不自动清凭据、`unregister` 不 logout、启动恢复限量（最多 8 首在线）、点击只先解析当前首、`RateLimited` 退避一次、波点/塞壬无固定 CDN 白名单或本机代理、塞壬无需登录 | — | — | 依据见 §3/§4/§5 |

**候选包（详见 §6、`overrides/SHA256SUMS.txt`）**

| 候选 | 大小 | SHA-256 |
|---|---:|---|
| `overrides/kugou-2.1.2.museplugin` | 317,015 | `1228ea1f5c22bc1fe86a7eb17c2a9aba2bc5e57aa9dcca72d751a0e5cd10998a` |
| `overrides/bodian-0.1.9.museplugin` | 30,120 | `6990ea7df260d4ec61a414e04ad2d3fae9ff238ba23eb2f8086f5dbe9089cabe` |
| `overrides/msr-1.0.1.museplugin` | 6,918 | `3be53059b4c40c1851b629cfdbc77992ce6a21010e43180ab34d339114042b70` |

> 现有市场包（未加固）：kugou 2.1.1 `314,542 / 215c02f8…`，bodian 0.1.8 `29,849 / 547459a5…`，msr 1.0.0 `6,226 / 319c1f4b…`（均与 `market/index-v3.json` 一致，见 §5）。

---

## 1. 请求量审计

### 1.1 打开合集 / 点歌 / 播放全部 / 启动恢复（MUSE 实际调用路径）

MUSE 调用链（当前 v0.1.3 代码）：
- 合集页 `CollectionDetailViewModel.load()` 并发 `getAlbum/getPlaylist` + `getAlbumSongs/getPlaylistSongs(page=1, pageSize=50)`（`CollectionDetailViewModel.kt:119-174, 209`）。
  - Rhine 插件：`rhine-compat` 的 `detailFor()`（`scripts/rhine-compat.src.cjs:612-635`）5 分钟缓存 + in-flight 合并，元数据与曲目共用**一次** `rhine('detail')`；`collectionPage()`（`647-680`）对曲目直接本地切片，不再发请求。所以“打开合集”= 插件 `detail` 的实际请求数。
  - 旧式插件（msr）：`NodeProvider` 分别调 `getAlbum`、`albumSongs` → `NodeProvider.kt:93-108`。
- 点歌：`CollectionDetailViewModel.play()`→`OnlinePlaybackController.playProgressive()`（`OnlinePlaybackController.kt:207`）：先解析点击的那一首 → 立即起播；`appendOne()`（`:273`）**串行**解析已加载列表其余曲目；`RateLimited` 退避 3s 重试一次后停止，`AuthExpired` 停止，其它错误跳过继续。
- 打开合集页先加载 50 首；`loadMore()` 每次再加 50（`CollectionDetailViewModel.kt:166-199`）。“播放全部”= `play(songs, 0)`，队列只含**当前已加载**的曲目。
- 启动恢复：`PlaybackSessionRestorer.restore()`（`:51-96`）只重新解析当前曲 + 之前最多 2 首 + 之后最多 5 首在线曲目（`:131-133` `MAX_ONLINE_AFTER=5`，`MAX_ONLINE_BEFORE=2`），本地曲目不限但零请求；在线解析串行。
- 歌词：`LyricsRepository` 每首只查一次并落库（`LyricsViewModel.kt:34-43`）。

#### 酷狗（Rhine 2.1.1；`detailFor` 一次拉整张列表）

可读源码：`rhine-ref/sources/kugou/adapter.mjs`、`library.mjs`、`playback-proxy.mjs`、`kugou-transport.cjs`、`index.mjs`；市场包 `kugou/plugin.cjs` L17（offset 见括号）。

| 场景 | 实际请求 | 说明 |
|---|---|---|
| 打开歌单 N 首 | `ceil(N/100)` 次 `/playlist/track/all`（自有/收藏列表走 `/playlist/track/all/new`） | `adapter.mjs:139-226` 循环翻页，**无页数上限**；第一页响应里的 `list_info` 直接当元数据（不再单独请求详情）。50 首=1 次，244 首=3 次，1000 首=10 次 |
| 打开专辑 N 首 | `/album/detail` 1 次 + `ceil(N/30)` 次 `/album/songs` | `readTrackPage` 对专辑 `pagesize=30`（`adapter.mjs:105-134`） |
| 打开歌手 | `/artist/detail` 1 次 + `ceil(N/100)` 次 `/artist/audios/new` | 同上 |
| 搜索一页（UI 50 首） | 2 次 `/search`（每上游页 30） | `slicePage`（`rhine-compat:552-597`）按 offset 补页；下一页再补 2 页 |
| 发现页打开 | ~4-5 次（**5 个分区并发**） | `DiscoverViewModel.kt:113` `tabs.forEach{loadSection}`；`playlists` 与 `categories` 都打 `/top/playlist`（重复一次）；`daily` 需登录（未登录 401）；`charts`→`/rank/list`；`albums`→`/top/album`。`history` 被 compat 过滤（`:814`） |
| 在线曲库页 | ~7 次（10 个歌单时） | 账号 2 次（`/login/token`+`/user/detail`，`kugou-transport.cjs:163-165`）；喜欢：`readPlaylists` 1 页 + `/playlist/track/all/new` 1（一次拉 100 首，仅展示 3 首）；我的歌单：compat 先 `account` 2 次 + 插件 `readPlaylists` 1 页。两处 `readPlaylists` 重复请求 `/user/playlist` |
| 点一首（已加载 50 首） | **打补丁前**：1 首次解析 = `getTrack`（通常缓存命中 0 次）+ `/song/url` **1-2 次**（320→128）+ 若 compat 丢 dfid 每首再 +1 次 `/register/dev`；后台 49 首同样各 1-2 次（+register）→ **约 100~200 次串行**，且 register 被限流后直接 503。<br>**候选 2.1.2**：匿名默认 1 次/首；登录态 1-2 次/首 → 50 首约 **50-75 次串行**（无重复 register） | `adapter.mjs:311-402`、`index.mjs:29-41`、`kugou-transport.cjs:153-158`；`OnlinePlaybackController.kt:207-310` |
| 播放全部（「喜欢」前 100 首） | 补丁前 100~200+；候选约 100~150 次串行 | `OnlineLibraryViewModel.kt:121-140` `LIKED_PLAY=100` |
| 启动恢复（最多 8 首在线） | 补丁前每首 `privilege/lite`+`/song/url`(+register) = 3-4 次 → 24-32；候选 2-3 次 → **16-24 次串行** | `PlaybackSessionRestorer.kt:51-96` |
| 歌词 | 2-3 次（`/search/lyric` + `/lyric` krc [+lrc]） | `lyrics.mjs:1-26`；`getTrack` 通常已缓存 |
| 红心/收藏写入 | ~4-8 次（`readPlaylists` + 全量 `allCloudTracks` + 写 + `songs`） | `library.mjs:164-181, 226-323` |

**结论**：酷狗风险不在“打开合集”本身（1~10 次），而在 **(a) compat 凭据错位导致的 `/register/dev` 放大与 503**、**(b) 匿名默认 320→128 双请求**、**(c) 背景补齐全部 50/100 首时的线性请求量**。候选 2.1.2 修复 a/b；c 属 App 队列策略，建议加前瞻窗口（§7）。

#### 波点（Rhine 0.1.8）

可读源码：`rhine-ref/sources/bodian/adapter.mjs`、`transport.mjs`；市场包 `bodian/plugin.cjs`（未压缩，行号见 §2.3）。

| 场景 | 实际请求 | 说明 |
|---|---|---|
| 打开歌单 N 首（≤1000） | 1~4 次 `/service/playlist/info/{id}`（按 id 内 source 依次试 `source,5,4,13`，`adapter.mjs:552-577`）+ `ceil(min(N,1000)/100)` 次 `/service/playlist/{id}/musicList`（`:579-607`，上限 20 页） | 100 首=2~5 次；1000 首=11~14 次；>1000 首静默截断；某页失败（非首页）直接 `break` 截断 |
| 打开专辑 | 3 次并发（`service/album/{id}`、`service/album/music/{id}?rn=1000`、`collect/multipleState`） | `:435-458`；收藏态失败被吞 |
| 打开歌手 | 3 次并发 | `:460-480` |
| 搜索一页（UI 50） | 2 次（上游 30/页） | `:302-332` |
| 发现页打开 | ~6 次（推荐 3 并发 + 日报 1 + 榜单 1 + 分类 1） | `:1104-1155, 1277-1311`；`guess` 本地 0 次 |
| 在线曲库页 | ~7-8 次 | 账号 1；喜欢 `fond`+`musicList` 2；我的歌单：compat account 1 + `userCreate` 1 + `collect/4` 页 + `collect/6` 页 + `fond` 1（`loadCollections` 最多 10+10 页，`:935-999`） |
| 点一首（已加载 50 首） | **补丁前**：默认 `standard` 未登录 1 次/首、**登录态 2 次/首**（`audioCatalog`+`audioUrl`）→ 登录态 50 首 **100 次**；`high` 未登录 2、`lossless` 3、`master` 6（实测）；登录态 `master` 无版权最多 13 次/首。<br>**候选 0.1.9**：默认/高品/无损不再取 catalog → 未登录 1~3 次/首、登录态默认 **1 次/首**；VIP 歌单次最多 2 次（登录态）/1 次（未登录）后立即报 VIP | `adapter.mjs:675-825`；`OnlinePlaybackController.kt:207-310` |
| 启动恢复（≤8 首） | 每首 `music/info`(getTrack) + playback：补丁前未登录 2、登录态 2-3；候选未登录 2、登录态 2 → **16-24 次串行**（补丁前登录态最多 24） | `PlaybackSessionRestorer.kt:51-96` |
| 歌词 | 1 次（`mlyric.kuwo.cn/mobi.s?f=bodian…`） | `transport.mjs:266-298`；失败返回空串不影响播放 |
| `songs(ids)` 批量 | 每 6 首一组并发 → N 首 = N 次 `service/music/info` | `adapter.mjs:370-396`；但 MUSE compat 只以 `[[单id]]` 调用（`getTrack`），所以不会经 MUSE 批量触发 |

#### 塞壬（旧式 v1 插件，worker 直派）

源码 `plugins/msr/plugin.js`；市场包 `msr/plugin.cjs`（1.0.0 较旧，见 §5）。

| 场景 | 实际请求 | 说明 |
|---|---|---|
| 启动/首次任意目录操作 | 2 次并发 `/api/songs`+`/api/albums`，之后内存缓存 10 分钟、磁盘 24h（`loadCatalog` `:104-135`） | `/api/songs` 946 首 74KB；搜索、歌手、最新专辑全部本地过滤/切片，**0 请求** |
| 打开专辑 | 市场 1.0.0：`getAlbum` 1 次 + `albumSongs` 1 次 = 2 次（同一 `/api/album/{id}/detail` 重复）；候选 1.0.1：并发共享 → **1 次** | `plugin.js:294-307`；候选缓存 60s |
| 点一首 | 1 次 `/api/song/{cid}`；已加载 50 首补队列 = 50 次串行 | `:328-340`；无代理、无目录请求 |
| 播放全部 | 同点一首：1 次/首 | 50 首 → 50 次串行 |
| 启动恢复（≤8 首） | 8 次串行 | 无 getTrack 前置请求 |
| 歌词 | `/api/song/{cid}` 1 次 + `lyricUrl` 1 次 = 2 次；候选 60s 内与播放共享 song 详情 → 播放后立刻看歌词只多 1 次 | `:342-349`；实测样本曲返回 0 行歌词 |
| 发现页 | 2 个分区并发，共享 `inflight` → 仅 2 次目录请求 | `:364-374`；候选按 20/页分页；市场 1.0.0 的 `all` 一次返回 307 张 |

### 1.2 与 B 站“点一首上百请求”对照

| | B 站 1.9.1 旧问题 | 酷狗 2.1.1（补丁前） | 酷狗 2.1.2 候选 | 波点 0.1.9 候选 | 塞壬 1.0.1 候选 |
|---|---|---|---|---|---|
| 点击当前首 | view+playurl=2（整列表并发→100+） | 2 + register（+1~2） | **1** | **1** | 1 |
| 后台是否仍解析整个已加载列表 | 是（50 首 → ~100 请求，并发） | 是（串行；50 首→50~100 + register） | 是（串行；50 首→50~75） | 是（串行；50 首→50，登录态补丁前 100） | 是（串行；50 首→50） |
| 启动恢复 | 全队列重新解析（50~100 首） | 限量 8 首→24~32 | 限量 8 首→16~24 | 限量 8 首→16 | 限量 8 首→8 |
| 打开合集 | 1 次 detail + 分页 | 1~10（随曲目数） | 同左 | 2~14（1000 首上限） | 1（候选） |
| 风控识别 | 412 特判 | 20028/429 未映射（候选已映射） | ✅ RATE_LIMITED | 429 已映射（候选） | 429 已映射（候选） |

结论：**没有出现与 B 站旧实现相同的“点击即并发上百请求”**；MUSE 的懒解析队列已把并发降为串行、点击首只发 1~2 次。但“串行补完整列表”仍是线性 50~100 次，属 App 队列策略残余风险；另酷狗补丁前的 register 放大 + 433/20028 不映射会让放大更严重，候选已收敛。

---

## 2. 限流/风控、登录态与“掉登录”

### 2.1 【P0】酷狗凭据键错位（根因在 rhine-compat）

**证据链**

1. 酷狗 manifest 用 `credentials.inject` / `responseSecrets` 声明凭据映射（`kugou/manifest.json:93-101`）：
   ```json
   "inject": { "__kugou": { "secret": "$variant", "object": true } },
   "responseSecrets": { "kugouCredentials": "$variant" },
   ```
   Rhine 契约见 `rhine-ref/docs/PLUGIN-REQUIREMENTS.md:253`：「需要跨 cookie 保存的私有状态用 manifest `credentials.responseSecrets`；需要注入的用 `credentials.inject`」。
2. 插件把回传凭据写进 `secretState().kugouCredentials`，但读取只认 `host.cookies().__kugou`（`sources/kugou/index.mjs:22-27, 44`；市场包 `kugou/plugin.cjs` L17 offset **1178245**）：
   ```js
   const cookies = host.cookies();
   function saveCredentials(credentials) {
       cookies.__kugou = normalizeCredentials(credentials);
       host.secretState().kugouCredentials = cookies.__kugou;
   }
   // localHost.authenticated(): Boolean(cookies.__kugou?.token && Number(cookies.__kugou?.userid) > 0)
   ```
3. `rhine-compat.cjs` 未实现 `inject` / `responseSecrets`（源码 grep 无 `responseSecrets`；`scripts/rhine-compat.src.cjs:109-136, 175-181`）：
   - `secretState` Proxy（`:120-136`）把 `kugouCredentials` 存成 `ctx.setCredential('__kugouCredentials', json)`；
   - `cookies()`（`:175-181`）只把 ctx 凭据原样返回：`{ __kugouCredentials: {...} }`，**没有 `__kugou`**；
   - `applyCookies`（`:183-226`）只处理 `acceptCookies`，不处理 secretState 回写。
4. 对照实验（`tests/test-kugou-2.1.2.cjs` 与 `tests/test-compat-credentials.cjs`、`tests/results/live-*.log`）：
   - 插件直测：`cookies={__kugouCredentials}` → `account()` 返回 `null` 且 **0 次下游请求**（`host.authenticated()` 直接判未登录）；`cookies={__kugou}` → 正常按 token 请求。
   - 真实 compat 跑一次 `search` 后 `ctx.credentials` 只有 `__kugouCredentials`（含 token/dfid），无 `__kugou`（`probe-cred-keys.cjs` 输出；`tests/results/live-kugou-2.1.1-original-compat.log` 的 `credential keys after search: __kugouCredentials` / `has dfid: true`）。
   - **线上对比（同一路径、同一时间、匿名）**：
     - `kugou 2.1.1 + 原 compat`：6/6 首全部 `503 酷狗设备注册未返回 dfid`（`live-kugou-2.1.1-original-compat.log`）；
     - `kugou 2.1.1 + 打过 compat 补丁`：3/6 首 206 可播，另 3 首为 VIP 正常报错（`live-kugou-2.1.1-patched-compat.log`）；
     - `kugou 2.1.2 候选 + 原 compat`：3/6 可播，3 首 VIP 提示（`live-kugou-2.1.2.log`）；
     - `kugou 2.1.2 + 打过 compat 补丁`：同样 3/6（`live-kugou-2.1.2-patched-compat.log`）。
5. 影响：
   - **登录不生效/“掉登录”**：`loginPoll` 确认的同一轮里 compat 会紧接着调 `rhine('account')`（`scripts/rhine-compat.src.cjs:882-902`），同一 runtime 内插件本地 `cookies.__kugou` 已更新 → 能拿到昵称、UI 显示登录成功；下一次任意请求新建 runtime，`host.cookies()` 只有 `__kugouCredentials` → 插件判匿名。表现：扫码后看似登录成功，返回/重开/点播即“未登录”；`userPlaylists`/`likedSongs` 401；VIP 歌仍不可播。
   - **dfid 不持久**：设备注册拿到的 dfid 存在 `__kugouCredentials`，下一请求读不到 → 每次 `/search`、`/song/url`、`/user/detail` 都先 `/register/dev`（`kugou-transport.cjs:153-158`）。上游对该接口限流后返回空 dfid → 插件硬返回 503（见 #2），**所有播放失败**（本机稳定复现）。
   - 请求放大：每次播放多 1 次 register；搜索/库也各多 1 次。
6. 修复：
   - **compat 补丁（根因，推荐必做）**：`patches/rhine-compat-kugou-credentials.patch` 在 `cookies()` 里按 `manifest.credentials.inject` + `responseSecrets` 把 `out['__'+responseKey]` 映射回 `injectName`（kugou：`__kugou` ← `__kugouCredentials`；QQ `__qqSessions` 同名无变化）。改 `scripts/rhine-compat.src.cjs` 后 `node scripts/build-rhine-compat.mjs`。
   - **插件候选 2.1.2（兼容读取，双保险）**：`R6` 在 `create()` 开头依次回退 `cookies.__kugouCredentials`、`host.secretState().kugouCredentials`，归一化后填入本地 `cookies.__kugou`；仍写回 `secretState().kugouCredentials`。这样即使未来上游发布 2.1.2+ 未带 MUSE 兼容、或 Lead 未打 compat 补丁，酷狗也能用。
   - 注：QQ 插件 manifest 也是同结构（`inject.__qqSessions` ← `responseSecrets.qqSessions`），因 prop 名与 cookie 名恰好同名（`qqSessions`→`__qqSessions`）**侥幸可用**；netease 无此字段。QQ 的验证属 netease/QQ 审计范围，本报告仅提示 compat 通用补丁对 QQ 是 no-op/兼容。

### 2.2 【P0/P1】酷狗无 dfid 即 503（叠加 #1）

- 证据：`kugou-transport.cjs:153-158`（市场包 L17 offset **1135252**）：
  ```js
  if (["/song/url","/search","/user/detail"].includes(route) && !cookie.dfid) {
      await call("/register/dev");
      if (route === "/song/url" && !cookie.dfid) {
          return { body: { code: 503, message: "酷狗设备注册未返回 dfid，无法获取播放地址" } };
      }
  }
  ```
- 实测：`probe-kugou-hosts.cjs` 中 `/register/dev` 返回 `dfid=undefined`，但随后 36 首公开歌单歌曲的 128k `/song/url` 仍有 **22 首返回 status=1 + 双 CDN URL**；`probe-kugou-quality.cjs` 同样在无 dfid 时 12 首中 7 首拿到 128k URL。说明 dfid 缺失只影响稳定性/风控，不应阻断播放。
- 候选 2.1.2 `R7`：`/register/dev` 失败不影响后续；拿不到 dfid 时 5 分钟冷却不再重复注册，直接尝试 `/song/url`（上游 request.js 对空 dfid 使用 `'-'`：`plugins/kugou/upstream/util/request.js:116`）。静态断言见 `tests/test-kugou-2.1.2.cjs`。
- 观察：候选 2.1.2 的干净进程首轮（`live-kugou-2.1.2.log`）在 dfid 未取到时也能把 6 首全部尝试完（3 首 206 / 3 首 VIP 报错），不再出现 503。

### 2.3 各插件限流/重试/凭据清理逐项核对

| 检查项 | 酷狗 2.1.1 | 波点 0.1.8 | 塞壬 1.0.0 / 1.0.1 |
|---|---|---|---|
| 412/429/风控码 | 上游 axios 错误统一成 `body {status:0,msg:e}` → `failure()`（`kugou-transport.cjs:79-91`）只有 20017/20018/51002→401、20028→502；**429 未识别**；`/song/url` 的 `errcode 20028` → 502+upstreamCode；`status=2`（无 URL 的常见返回）不视为错误，走 128 回退后报“未返回可播放地址”。**无自动重试**（除音质 320→128，最多 2 次；代理候选在候选包中改为最多 2 个 URL） | `SIGNED_OUT_CODES{-101,11012}`→401；`NO_STREAM_CODES{20012,20018,20019}`→403(`restriction:vip`)；HTTP 非 2xx→503；业务其他→502。**429 未识别**；`resolvePlaylist` 对 502 会多试最多 4 个 source（`:552-577`）；`guessTracks` 空结果回退最多 3-4 次（`:1165-1274`）；`playback` 音质回退最多 6 候选（见 §1）。无 412 特判。 | 非 2xx 一律 `UPSTREAM`；无重试；**429 未识别**（候选 1.0.1 已映射）。无风控码协议。 |
| 循环/放大 | 认证错误不重试；播放 `jymaster` 会补 `qualityFallback` 但无额外请求；`/song/url` 失败后会再试 128（1 次）；**compat 键错位导致 register 放大**（P0） | `requestAudio` 登录态 kpk 失败→再发 signed 请求（非 401 都回退）→ 与 6 候选叠加最多 13 次/首；`loadLikedIDs` 最多 100 页但 compat 不暴露该 op，不可达；`playlistTracks` cap 20 页；`guessTracks` 有 60s 缓存与 history 去重。 | 无重试/循环；`getAlbum`+`albumSongs` 重复 1 次（候选合并）。 |
| 401/失效时清凭据 | 不清；仅抛 AUTH_EXPIRED。**但 #1 让它表现为每次请求都“未登录”** | `clearSession()` 在 `-101/11012` 与 `logout()` 时发 `bodian_uid=; bodian_token=;`（`transport.mjs:120-124, 250-254`；市场包 L363-372）；**compat 忽略空值**（`rhine-compat.src.cjs:218-221`），所以不会清；`logout` 由 compat 显式清（`:903-919`） | 无账号/凭据 |
| Set-Cookie 空值 | 传输层只接受 `dfid/token/userid/vip_token/t1/t2/t3` 且非空、非 `undefined/null`（`kugou-transport.cjs:128-139`）→ 不会写空；compat 另有一层忽略 | `acceptCookies` 路径由 compat 忽略空值；`finishLogin` 写非空 uid/token | 无 |
| 登录过期行为 | 20017/20018/51002 → code 401 + authExpired；compat→`AUTH_EXPIRED`；App 不清凭据（见 §4） | -101/11012 → 401 authExpired；App 不清凭据 | — |
| 扫码轮询 | manifest `pollIntervalMs:1000`；App 每 2s 轮询（`ProviderLoginViewModel.kt:100-128,158`）；`loginBegin` 2 次请求（key+create）；确认时 compat 追加 `account`（`/login/token`+/`user/detail`） | 1 次/2s；确认时 `loginPoll` 内 `finishLogin`（POST login）1 次，compat 再 `account` 1 次 | 无登录 |

### 2.4 酷狗 20028/429 未映射限流（P1）

- 旧行为：`failure()` 对 20028 给 `code:502, upstreamCode:20028`；compat `toMuseError()`（`rhine-compat.src.cjs:288-313`）只把 `num===429` 映射 `RATE_LIMITED`，所以 502/20028 变成 `UPSTREAM`。`OnlinePlaybackController.appendOne()`（`:273-300`）对 `RateLimited` 才退避+停，`AuthExpired` 才停，其余错误**跳过并继续下一首**——若风控返回 20028，会继续逐首触发。
- 候选 2.1.2：`failure()`（`R8`）把 20028/HTTP 429 统一成 `code:429 + retryAfterMs:5000`；`playback()` 的守卫（`R3/R4`）也把 mock/旧桥的 `upstreamCode===20028` 转 429 并立即抛出（不做 128 回退）。App 收到 `RATE_LIMITED` → 提示“请求过于频繁”并停止补队列（`OnlinePlaybackController.kt:91-93, 286-302`）。
- 离线断言：mock 返回 20028 → `code=429, upstreamCode=20028, retryAfterMs=5000`，`/song/url` 只 1 次（`test-kugou-2.1.2.cjs`）。
- 备注：HTTP 429 的真实触发未在联网探测中出现（无法强制），该分支为代码推导 + mock/静态断言。

---

## 3. 播放 URL / CDN / 403 类失败（用户重点）

### 3.1 总览：谁有“固定 CDN 白名单/本机代理”

| | 本机代理 | 域名白名单 | App 端是否校验 `media.hosts` | 实际音频域名（2026-12-30 实测） |
|---|---|---|---|---|
| 酷狗 | **有**（`playback-proxy.mjs:42-202`，`http://127.0.0.1:<随机端口>/audio/<token>.<ext>`） | **有**：`manifest.media.hosts` 过滤掉 127.0.0.1 后 = `['*.kugou.com','*.kugou.net']`（`playback-proxy.mjs:11-22`；manifest `:341-355`）；重定向每一跳都校验（`:115-149`） | 否（`ProviderDescriptor.mediaHosts` 在 `NodeProvider.kt:346-347` 仅保存；全仓无播放端使用） | 36 首样本中 22 首可播，URL 只出现 **`fsandroid.tx.kugou.com`（主）+ `fsmobile.kugou.com`（备）**，均在白名单；无 302；http/https 都可 206 |
| 波点 | 无（直连） | 无（`playbackSource` 不校验 host；`manifest.media.hosts` 仅 `*.kuwo.cn/kwcdn.kuwo.cn`，App 不使用） | 否 | `bd-er.kuwo.cn`、`bd-bj.kuwo.cn`、`bd-lv.kuwo.cn`（`secureUrl` 统一 https），Range 206 |
| 塞壬 | 无（直连） | 无（`MEDIA_HOSTS` 常量定义了但未使用） | 否 | `res01.hycdn.cn`，https + Range 206（可播 64MB WAV） |

**结论（403 类）**：
- **波点、塞壬没有会“固定 403”的白名单/代理**；只要上游返回音频 URL，播放器直接请求，不会因白名单被拒（与 B 站 mountaintoys 不同）。波点把 http 强制升 https（`secureUrl`），实测 `bd-*.kuwo.cn` 的 https 可用；若未来某音频域名仅支持 http，会失败——本次未观察到（**未验证风险**）。
- **酷狗有硬白名单 + 本机代理**：当前实测域名均在 `*.kugou.com` 内，未出现越界 403；但存在三层脆弱性：
  1. **只取主 URL**（`adapter.mjs:333-352` 的 `array().find`）→ 主节点 403/404/5xx/断网即整首失败，**备用 URL 从未使用**。候选 2.1.2 改为全部白名单候选 + 代理内故障切换（重定向到非白名单也切备用）。离线断言：主 503→备 206、主 403→备 206、主 302 到非白名单→备 206、302 到白名单正常跟随、全失败透传最后状态、HEAD/Range/405、513 个 token 淘汰最早一个而最新可用。
  2. **白名单是硬编码子域**：若酷狗将来把音频分到 `*.kugou.com`/`*.kugou.net` 之外的 TLD（如 B 站 mountaintoys 那样），插件会静默丢弃 URL → 最终只报“未返回可播放地址”。本次 36 首未见；**未放宽白名单**（避免无依据扩大 SSRF 面），保留为未验证风险；出现时建议按实际域名扩 `inject`/白名单或把代理限制改为“仅接受上游 `/song/url` 返回的 URL”（需评估）。
  3. **本机代理 token 30min/64 条**（`playback-proxy.mjs:8-9, 212-224`）：100 首「喜欢」队列的 token 1..36 立刻被淘汰；暂停 30 分钟或回跳旧曲 → 代理 404 `audio source expired`；`PlaybackService.onPlayerError`（`PlaybackService.kt:73-87`）自动跳最多 3 首（`MAX_CONSECUTIVE_ERRORS=3`）后把错误抛给 UI「链接可能已过期」。候选提升到 **2h / 512**（覆盖 ≥244 首队列与常见 2h 签名有效期）；但若暂停超过签名有效期，仍需 App 重解析，见 §7。
- **酷狗代理请求头**：只转发 `range/if-range/if-none-match/if-modified-since/user-agent`，**不转发 Referer/Cookie**（`playback-proxy.mjs:63-68`）。实测 CDN 仅凭 Range+UA 就 206，无 Referer/Cookie 要求；如未来 CDN 加校验需再补。
- 波点 `playbackSource` 只接受 `format === mp3|flac`（`adapter.mjs:772-775`）：高音质返回 `mflac/zp/mgg` 会被跳过并向下降级；这是“选母带得到无损/高品”的原因，不是 403。实测免费歌 `master` 依次请求 6 个候选最终拿到 `flac`（tier LOSSLESS，`qualityFallback` 已标）；VIP 歌全部 20018。该降级链本身合理，候选仅缩短无权限时的循环。
- 塞壬 `resolvePlayback` 每次 `/api/song/{cid}` 取 `sourceUrl`（带时效，`expiresAtMs` 30 分钟）；候选 60s 缓存避免播放+歌词重复请求，仍在安全期内。

### 3.2 URL 失效/多源回退清单

| 插件 | URL 时效 | 失效/失败回退 | 候选后 |
|---|---|---|---|
| 酷狗 | 路径含时间戳（如 `/202612301854/…`，推测 2h 级；未验证精确 TTL）；代理 token 30min | 仅 320→128 音质回退；**CDN 无回退**；URL 过期无刷新 | 多 CDN 候选故障切换；token 2h；20028/429 限流；仍无“过期后自动重新签名” |
| 波点 | 未显式设置；签名由上游决定 | 6 候选音质回退；kpk→signed 回退 | 无权限/限流时及时停止；正常降级保留；**无自动重新取 URL**（App 无重解析） |
| 塞壬 | 官方直链（`expiresAtMs=now+30min` 仅注释性质，无校验） | 无回退；每次播放重新取 URL（App 重新解析时） | 60s 短缓存，避免刚取就过期 |

> 通用的“URL 过期 → 播放器报错 → 自动跳 3 首 → 报错”问题对三家都存在（波点/塞壬的 URL 是外链，过期时长由上游决定；酷狗由代理 30min 放大）。根治应在 App 播放错误处理里对当前曲重新 `resolvePlayback`（§7 建议）。

---

## 4. 全新安装 / 未登录 / 错误提示

### 4.1 酷狗（`login.required=false`，但实际强依赖登录与设备注册）

- 匿名能力：搜索/发现/歌词/榜单可用；**播放可播率**：公开歌单 36 首样本中 128k 有 22 首可播（61%），14 首返回 `status=2` 无 URL；对 12 首搜索样本，320k 仅 2 首、128k 7 首（320 失败不等于全无）。
- **现状（2.1.1 市场包 + 当前 compat）**：由于 §2.1 的键错位 + §2.2 的 dfid 硬门，本机实测 6/6 首全部 503，普通用户第一次点歌就可能全失败；登录后下一请求又变匿名。**不满足“全新安装行为合理”**。
- **候选 2.1.2 后**：匿名点歌约 61% 可直接播；不可播（VIP/版权/登录限制）返回「酷狗未返回可播放地址：可能需要登录账号或开通 VIP 会员，或该歌曲暂无版权」——含“会员/VIP”，App 会映射成“需要 VIP/SVIP 会员…”提示；不再出现设备注册 503。登录凭据可跨请求恢复（mock 验证），真实扫码待真机回归。
- `loginHint` 现文案“个人音乐需要登录，公开搜索也可能受酷狗服务限制”没有说明“部分播放需登录/VIP”，可考虑随兼容修复更新（非必须；候选错误提示已兜底）。
- 市场卡描述 `标准版 / 概念版 · 搜索 · 收藏 · 评论 · 播放`（候选追加 MUSE 修复版说明）。

### 4.2 波点（`login.required=false`）

- 匿名可搜、可播免费歌（实测 `纯音乐`/`白噪音` 等 6 首中 4 首 206）；VIP/受限歌（含部分未标 `vip` 的）返回 403 → 提示清晰。
- 现状文案「这首歌需要登录或开通会员，可改用试听」：**但 App 没有试听功能**（`ProviderCapabilities.preview` 未被使用、`NodeProvider` 无 preview 方法、compat 无 preview op；`preview()` 是波点插件私有能力 `adapter.mjs:801-825`，市场包 `:1444`）。用户按提示找不到试听。
- 候选 0.1.9 文案：未登录「这首歌需要登录或开通 VIP 会员后播放」；已登录无权「当前波点音乐账号没有这首歌的播放权限（可能需要 VIP 会员）」。均命中 App `MEMBERSHIP_KEYWORDS`（`OnlinePlaybackController.kt:408-410`）→ 显示“需要 VIP / SVIP 会员（或登录会员账号后播放）”。
- 播放失败如为网络/429 分别提示“无法连接/请求过于频繁/接口暂时不可用”，较清楚。

### 4.3 塞壬（无登录、官方公开接口）

- 无需登录、无凭据、匿名即可完整使用；目录首次 2 请求后本地搜索；播放 `/api/song` 直链 WAV；错误主要是“HTTP 4xx/接口错误（code=…）”较技术化，但官方接口稳定；候选补 429→限流提示。**全新安装行为合理**。

---

## 5. 市场/版本一致性（实测脚本 `_work/verify-market.py`，日志 `tests/results/verify-candidates.log` 等）

### 5.1 当前市场（未加固）

- `market/index.json` 与 `market/index-v3.json` **完全相同**；`index-v2.json` 仅 bilibili 仍为 1.9.1（旧客户端保留），其余一致。
- 三包全部校验 **OK**：
  - 包 size/sha256 与 index 一致：kugou `314542/215c02f8…`、bodian `29849/547459a5…`、msr `6226/319c1f4b…`。
  - 包内 manifest `version` 与 index 一致；`entry.sha256/size` 与 `plugin.cjs` 一致；`files[]` 全部与 zip 内容一致；`market/plugins/<id>/manifest.json` 与包内 manifest 逐字节一致。
  - **fresh install 路径**：`PluginMarket.install()`（`PluginMarket.kt:229-268`）遇到 `entry.package` 就整体下载 → 校验 `size`+`sha256` → `PluginPackageInstaller` 校验 manifest/entry/files/路径/宿主版本 → 解压到 `plugins/<id>`。三个包都能装且即为当前市场版本。
  - 因此：**当前市场 fresh install 得到的是未加固的 kugou 2.1.1 / bodian 0.1.8 / msr 1.0.0**；需 Lead 合并候选并重建市场后，fresh install 才是加固版。
- 元数据瑕疵：
  - msr：index `entry.file = "plugin.js"`，而包内 manifest/包文件是 `plugin.cjs`（生成脚本：index 取自 `plugins/msr/plugin.json`，包来自 `build-plugins/msr-1.0.0.museplugin`）。当前 App 有 `package` 时忽略 `entry`，**不受影响**；若走 `installFromFiles` 回退会下载不存在的 `plugins/msr/plugin.js` → 404。`market/plugins/<id>/` 下三个插件都只有 manifest 没有 entry 文件，同理仅影响无 `package` 的旧客户端/回退。
  - `market/README.md` 中 kugou/bodian/msr 版本描述与 index 一致（生成文本）。
- 仓库源码 vs 市场包：
  - `plugins/kugou/plugin.js` + `plugin.json` 是 **旧 MUSE v1 插件 1.1.1**（`kugou_token/kugou_userid`），**不是**市场里的 Rhine 2.1.1 包（`plugin.cjs` 1.18MB 压缩包）；不要据此误判版本。
  - `plugins/msr/plugin.js`（17,494B，sha `63900f84…`）**比**市场包 1.0.0（16,543B，sha `9e9915c3…`）新：差异仅 3 处（`mapAlbum` 增加 `msrIntro` 注释/字段、`getAlbum` 合并目录元数据、`discoverPage` 真正分页）。市场包是旧构建；候选 1.0.1 已以源码为基线并加缓存/429。
  - `plugins/kugou/plugin.js` 与 `rhine-ref` 源码/市场包无直接构建对应；本报告以市场包 + `rhine-ref/sources` 为准。

### 5.2 候选包（构建与校验）

- 均已写入 `.build-logs/plugin-audit/overrides/`（版本递增、manifest entry/files 同步、`SHA256SUMS.txt`）：
  - `kugou-2.1.2.museplugin`：entry `plugin.cjs` `1,189,975 B / f069511e…`；`cache.version` `2.1.2-muse-1`；`display.detail` 标注 MUSE 修复版。
  - `bodian-0.1.9.museplugin`：entry `plugin.cjs` `76,276 B / 54ca1a4e…`；`cache.version` `0.1.9-1`；display.detail 标注。
  - `msr-1.0.1.museplugin`：entry `plugin.cjs` `18,722 B / 0842a53d…`；manifest version 1.0.1；display.detail 标注。
- 离线模拟安装器校验通过（`verify-candidates.py`：zip 条目集与原包一致、ID/version/requiresHost 合法、entry/files 哈希与大小匹配、无未声明可执行文件、候选目录 manifest 与包内一致）。
- 集成到市场后：`PluginViewModel` 按 `compareVersions(entry.version, installed)` 显示“可更新”（`PluginViewModel.kt:197-200`；`PluginMarketScreen.kt:412-415, 463`）；通过市场更新走 `PluginPackageInstaller` 原目录替换 + `ProviderRegistry.unregister`（不 logout，`ProviderRegistry.kt:112-122`）→ **已安装用户的凭据保留**。注意：酷狗若之前在 2.1.1 下从未成功保存有效 token（或只存了 `__kugouCredentials`），升级后需要重新扫码一次；候选会读取旧的 `__kugouCredentials`（含 dfid），不会再掉。

---

## 6. 候选包改动与验证

### 6.1 `kugou-2.1.2`（基线 2.1.1；改动 `R1`–`R8`，详见 `patches/kugou-2.1.2.patch.md`、`regions.json`、`kugou-playback-proxy-2.1.2.mjs`）

| 编号 | 位置（市场包 offset） | 改动 | 目的 |
|---|---|---|---|
| R1 | `plugin.cjs` L17 @1146587 | 重写播放代理模块：保留全部白名单候选 URL；上游 403/404/410/5xx/断网/重定向到非白名单时切换下一候选；全失败透传最后状态；TTL 30min→2h、LRU 64→512 | 多源回退 + 长队列/暂停可用性 |
| R2 | @1160117 | `read()` 收集所有白名单 URL（不再 `.find` 只取第一） | 备用 URL 进入代理 |
| R3/R4 | @1159754 | 匿名且请求 `exhigh` 时直接 `128`；`shouldRethrow()` 统一守卫：`upstreamCode===20028`→`code=429,retryAfterMs=5000`；401/429/503 立即抛出不再试 128 | 匿名每首 1 次；限流不再被当普通错误 |
| R5 | @1159754 内 | 最终错误改为“酷狗未返回可播放地址：可能需要登录账号或开通 VIP 会员，或该歌曲暂无版权” | App 会员提示命中；用户可行动 |
| R6 | @1178245 | `create()` 恢复凭据：`cookies.__kugou ?? cookies.__kugouCredentials ?? secretState().kugouCredentials`（字符串/对象均归一化） | **MUSE compat 键错位兼容**（登录/dfid 持久） |
| R7 | @1135252 | `/register/dev` 软失败 + 5min 冷却；无 dfid 仍尝试 `/song/url`；移除 503 硬门 | 修“设备注册未返回 dfid”全失败 |
| R8 | @1133114 | `failure()`：20028 / HTTP 429 → `429 + retryAfterMs`；429 错误消息 | 全链路 RATE_LIMITED |

离线验证：`tests/test-kugou-2.1.2.cjs` **19/19 PASS**（`tests/results/test-kugou-2.1.2.log`）：凭据三路径恢复/写回、匿名/登录音质选择、20028/401 守卫、白名单拒绝+可行动错误、代理 503/403/302/非白名单重定向回退、全失败状态、HEAD、405、512 LRU 淘汰。
联网验证（`tests/results/live-kugou-2.1.2.log`）：`search 晴天` 后 `__kugouCredentials has dfid: true`；6 首中 3 首本地代理 `HTTP 206 audio/mpeg`（ID3 校验通过），3 首 VIP 按新文案报错；无 503。与 2.1.1+原 compat 的 0/6 全 503 对比明确。

### 6.2 `bodian-0.1.9`（基线 0.1.8；改动 `B1`–`B6`，diff `patches/bodian-0.1.9.patch`）

| 编号 | 位置（市场包行号） | 改动 |
|---|---|---|
| B1 | `plugin.cjs:363-376` `raise()` | 保留 `upstreamCode`；envelope `429` → `RATE_LIMITED(retryAfterMs 3000)` |
| B2 | `:346-350` `request()` | HTTP 429 → `RATE_LIMITED`（读取 `Retry-After` 秒数，否则 3s）；其它非 2xx 仍 503 |
| B3 | `:1357-1360` `requestAudio()` | 登录态 kpk 请求遇到 401/403/429 不再回退 signed 请求 |
| B4 | `:1378` `playback()` | 仅 `zhenpin/spatial/master` 取 `audioCatalog`；其余 `catalogOf(null)` → 登录态默认/高品/无损少 1 次请求 |
| B5 | `:1385-1388` `playback()` | 候选循环遇到 401/429 或 403+`upstreamCode∈{20018,20019}` 立即 `break`；`20012` 继续降级；无错误时仍保留音质降级 |
| B6 | `:1402-1408` | 429 原样上抛（不再伪装 VIP）；VIP 文案改为含“VIP 会员”、去掉“可改用试听” |

离线验证：`tests/test-bodian-0.1.9.cjs` **11/11 PASS**（经真实 compat + mock fetch）：未登录默认 1 次、登录默认 1 次（无 catalog）、高品 2 次（无 catalog）、无损 1 次、登录态 master VIP 2 次（原 13）、未登录 master VIP 1 次（原 6）、20012 仍降级、HTTP/ envelope 429→`RATE_LIMITED`、-101→`AUTH_EXPIRED` 且凭据保留、manifest 校验。
联网验证：`live-bodian-0.1.9.log` 免费歌 206；VIP 歌文案含 VIP；凭据仅有 `bodian_devid`（符合设计）。`probe-bodian-codes.cjs` 记录了 20018/20012/200 各档返回码（支撑 B5 的取舍）。

### 6.3 `msr-1.0.1`（基线：仓库源码 `plugins/msr/plugin.js`；diff `patches/msr-1.0.1.patch`）

- 同步源码已含的 3 项：`discoverPage('all')` 分页、`getAlbum` 合并目录元数据（补齐 artist/artistes）、`mapAlbum` 增加 `msrIntro`（intro 映射）。
- 新增：`albumDetailCache`/`songDetailCache`（60s TTL + in-flight 合并 + 失败清除，最多 64 项）；`getAlbum`+`albumSongs` 并发 1 次、`resolvePlayback`+`getLyrics` 并发 1 次（`M1`–`M2`）。
- `request()`：HTTP 429 → `RATE_LIMITED(retryAfterMs 5000)`（`M3`）。
- 离线验证：`tests/test-msr-1.0.1.cjs` **6/6 PASS**（分页/一次目录/并发去重/缓存命中/429/manifest）。
- 联网验证：`live-msr-1.0.1.log`：`discoverPage(all,20)` 20 项 `more=true total=307`；`latest` 20 项；专辑 `artist="塞壬唱片-MSR"`、`belong=arknights`；WAV `HTTP 206 audio/wav`（64.9MB，Range 正常）；`live-msr-1.0.0.log` 对比：`all,20` 返回 307 项、artist 为空。

### 6.4 compat 补丁验证

`patches/rhine-compat-kugou-credentials.patch`（1,566B）修改 `scripts/rhine-compat.src.cjs` 的 `cookies()`。验证：
- `tests/test-compat-credentials.cjs` **4/4 PASS**：原 compat 下酷狗模式写入后下一请求 `cookies.__kugou` 仍为空（anonymous）；打补丁后恢复 `{token,userid,dfid}`；QQ 同构映射仍正确；空 Cookie 仍被忽略。
- 已用 esbuild（`plugins/kugou/node_modules/esbuild`）将补丁源码打成 `_work/rhine-compat-patched.cjs` 做联网对比（`live-kugou-2.1.1-patched-compat.log`），未修改 `app/`、`scripts/`、`core/` 任何文件。
- 注意：根补丁之外仍建议上 `kugou-2.1.2`（否则 dfid 500、主备 CDN、30min/64、320→128、20028/429 都还在）。

---

## 7. 给 Lead 的集成建议（按优先级）

1. **必做（根因）**：`git apply .build-logs/plugin-audit/patches/rhine-compat-kugou-credentials.patch` → `node scripts/build-rhine-compat.mjs`。
   - 若不想动 compat，则**必须**上 `kugou-2.1.2`（其 R6 已兼容）；但推荐两者都上。
2. **必做（酷狗）**：`kugou-2.1.2.museplugin` → `market-overrides/`，重建市场。它同时修 P0 播放失败、403/回退、限流、长队列 token 与匿名请求放大。
3. **强烈建议（波点）**：`bodian-0.1.9.museplugin` → `market-overrides/`；VIP 高音质 13→2 次、登录态默认 2→1 次、429 识别、文案更准确。
4. **建议（塞壬）**：`msr-1.0.1.museplugin` → `market-overrides/`；修市场包落后源码的分页/专辑元数据问题，并加缓存/429。若本次只想最小变更，可推迟（当前播放/请求风暴风险低），但市场包与源码漂移会持续存在。
5. **重建/索引**：`node scripts/build-muse-market.mjs`；按 `overrides/README.md` 校验 `index-v3` 中三版本与 sha；**建议 `INDEX_VERSION` 3→4 + 更新 `PluginMarket.DEFAULT_INDEX_URL`/`MIRROR_INDEX_URLS`**（否则 jsDelivr 旧 `index-v3` 缓存会延迟“可更新”出现）。更新 `market-overrides/README.md` 记录 2.1.2/0.1.9/1.0.1 与 SHA。
6. **App 侧后续建议（本次不改，不阻塞发布）**：
   - 懒解析队列加**前瞻窗口**：例如只预解析当前之后 5~10 首，滚动时再补；把“50/100 首一次点播 → 50~100 次串行请求”降下来。当前 `OnlinePlaybackController.playProgressive` 会补完整个 `songs` 列表。
   - 播放错误重解析：`PlaybackService` 连续失败时（或首次 `ERROR_CODE_IO_BAD_HTTP_STATUS` 且当前是在线曲）调用 `OnlinePlaybackController` 重新 `resolvePlayback` 当前曲一次，再决定跳过；可覆盖酷狗代理 token 过期、外链 URL 过期、CDN 主备都失效后的恢复。
   - 可选：`ProviderDescriptor.mediaHosts` 当前只存不用（`NodeProvider.kt:346`）；如要做 App 级安全校验，注意别把酷狗本机代理 `127.0.0.1` 与动态 CDN 误伤。
   - 可选：调整酷狗登录提示（`loginHint`）说明“部分歌曲需登录/VIP”；`ProviderLoginViewModel` 轮询 2s 与 manifest `pollIntervalMs` 不一致（1s vs 2s，仅影响扫码响应速度，不影响正确性）。
7. **验证清单**：
   - 离线：`node tests/test-kugou-2.1.2.cjs`、`test-bodian-0.1.9.cjs`、`test-msr-1.0.1.cjs`、`test-compat-credentials.cjs`（均 0 失败）。
   - 市场构建后：三包 `package.sha256/size` 与 `overrides/SHA256SUMS.txt` 一致；`market/plugins/*/manifest.json` 同步。
   - 真机（需 Lead）：酷狗扫码 → 杀进程/重装/禁用启用后仍登录；VIP 歌可播；匿名可播歌不再 503。**本次未做真实扫码登录回归（无账号），这是唯一未闭环的验证项。**
   - 波点：VIP 歌只有 1 次（或 2 次）audioUrl；提示“VIP 会员”；免费歌可播。塞壬：发现页分页、专辑头部显示歌手、WAV 可播。

---

## 8. 未验证风险 / 限制

1. **酷狗真实扫码登录**：凭据恢复路径靠 mock + 线上匿名 dfid 持久 + 代码推导；未用真实账号扫码验证“登录→重启→仍登录→VIP 可播”。建议 Lead 在真机做一次。
2. **酷狗登录后的可播率/风控**：匿名样本仅 36 首（可播 22）与 12 首音质样本；登录后上游行为、VIP 权限、地区差异未测。`status=2` 语义（无 URL 的常见返回）未在上游文档确认，仅按“无 URL”处理。
3. **酷狗 CDN 白名单未来变化**：当前仅见 `*.kugou.com`（`fsandroid.tx.kugou.com`、`fsmobile.kugou.com`）；若上游切到 `*.kugou.net` 之外的新 TLD（B 站 mountaintoys 模式），仍会被硬白名单拦截。候选未放宽白名单；出现时按实测域名补 `media.hosts`/候选 extra hosts，并把“被白名单拒绝”的错误显式化。
4. **酷狗代理 token 过期后的恢复**：候选把 TTL 提到 2h，但签名 URL 自身过期（推测 2h）后仍会失败；需要 App 重解析或插件在代理内用 `hash/album_id/quality` 重签（本次未做，改动面大）。
5. **酷狗 20028/429 的真实网络触发**：未能构造真实 20028/HTTP 429；映射逻辑经 mock/静态验证，未线验。`status=2` 是否也会触发 429 类限流未知。
6. **波点**：`20012` 语义未验证，候选对 20012 仍继续降级（最坏 6 次）；`master` 免费歌仍会试 6 个候选（实测）；若上游出现 `audioUrl` 只有 http 且 https 不通的域名、或音频格式不再是 mp3/flac，可能失败（未观察）。非公开接口（KPK/sign）长期稳定性不可保证。
7. **塞壬**：市场包 1.0.0 落后源码已由候选修正；官方接口/`hycdn.cn` 无 Referer 校验（实测），未来若变需更新；`albumSongs` 仍 `more:false`、>100 首专辑会截断（MSR 专辑通常远小于 100）。
8. **大歌单极端场景**：酷狗歌单无页数上限（1000 首=10 次，5000 首=50 次顺序请求），波点上限 1000 首/20 页（>1000 静默截断）；打开超大歌单仍可能触发较多次顺序请求，未改动（截断/限页会丢数据）。
9. **App 侧请求总量**：`playProgressive` 仍线性补齐已加载列表，候选只是把每家压到约 1 次/首；真正压到“点一首只发个位数请求”需要 App 前瞻窗口。
10. **市场回退**：`MIRROR_INDEX_URLS` 最后兜底为 Rhine 官方市场；回退时新安装拿到未加固包（旧包不降级），见 `overrides/README.md`。

---

## 9. 证据索引（文件/函数/行号）

### 9.1 酷狗
- 市场包：`.build-logs/plugin-audit/kugou/plugin.cjs` L17（单行压缩）；manifest `.build-logs/plugin-audit/kugou/manifest.json:77-127`（credentials），`:341-355`（media hosts）。
- 可读等价源码：`.build-logs/rhine-ref/sources/kugou/`
  - `index.mjs:19-41`（saveCredentials/request）、`:22-27`（`cookies.__kugou`/secretState）、`:42-52`（localHost.authenticated/request）、`:87-95`（dispatch）。
  - `kugou-transport.cjs:47-52`（AUTH_ROUTES）、`:79-91`（failure 映射）、`:94-106`（认证检查）、`:108-151`（call/白名单 cookie 更新）、`:153-158`（register/dev 硬门）、`:163-165`（`/user/detail` 前调 `/login/token`）、`:185-191`（错误附带 kugouCredentials）。
  - `adapter.mjs:90-104`（songs→`/privilege/lite` 单次）、`:105-138`（readTrackPage，album 30/playlist 100）、`:139-226`（detail 全量翻页）、`:311-402`（playback：quality levels/read/回退）、`:333-352`（URL `.find` 过滤）。
  - `library.mjs:17-47`（readPlaylists 循环无上限）、`:49-58`（喜欢识别）、`:80-88`（userPlaylists）、`:90-139`（cloudTracks/allCloudTracks/likedSongs）、`:164-181`（updateTracks）、`:226-323`（mutate）。
  - `playback-proxy.mjs:8-11`（TTL 30min/LRU 64/超时）、`:11-41`（白名单）、`:42-202`（代理/重定向/头透传）、`:203-227`（token URL）。
  - `lyrics.mjs:1-26`、`items.mjs:30-194`（kugouItem 字段映射）。
- 市场包关键 offset：凭据 1178245；register 硬门 1135252；代理模块 1146587；`read` 1160117；`failure` 1133114；`playback` 1159754；`readTrackPage` 1154291；`detail` 1155529；`loginPoll` 1159415。
- 上游：`plugins/kugou/upstream/util/request.js:116`（空 dfid 用 `'-'`）、`:242-253`（无重试/错误结构）、`plugins/kugou/upstream/module/song_url.js`（`/v5/url`、`x-router: trackercdn.kugou.com`）。

### 9.2 波点
- 市场包 `.build-logs/plugin-audit/bodian/plugin.cjs`（未压缩）：`160-161`（码表）、`239-244`（clearSession 空 cookie）、`295-376`（request/raise）、`1044-1078`（songs 6 并发）、`1085-1168`（detail/album/artist/playlistDetail）、`1209-1261`（resolvePlaylist 4 源/playlistTracks 20 页）、`1327-1411`（audioCatalog/requestAudio/playback）、`1444-1471`（preview）、`1551-1665`（userPlaylists/loadCollections）、`1677-1715`（likedSongs）、`1719-1900`（discover/guess/recommended）。
- 可读源码 `.build-logs/rhine-ref/sources/bodian/`：`transport.mjs:13-14, 99-124, 126-172, 178-263, 266-298`；`adapter.mjs:21-27, 56-91, 302-332, 370-396, 415-458, 482-500, 552-607, 675-825, 843-916, 918-999, 1059-1074, 1104-1155, 1165-1274, 1277-1311, 1356-1504`。
- 实测返回码：`_work/probe-bodian-codes.cjs`（VIP 20018、免费歌 200/mp3/flac/mflac、`audioUrl` 档位参数与 `kbps` 值）；`_work/probe-bodian-live.cjs`（host/请求数）。

### 9.3 塞壬
- 市场包 `.build-logs/plugin-audit/msr/plugin.cjs`：`43-63`（request）、`105-135`（loadCatalog）、`158-174`（mapAlbum 缺 intro）、`289-292`（getAlbum 未合并）、`293-297`（albumSongs）、`319-331`（resolvePlayback）、`333-340`（getLyrics）、`355-359`（discoverPage 全量）。
- 源码 `plugins/msr/plugin.js`：`104-135`、`158-174`、`294-307`、`328-340`、`342-349`、`364-374`。
- 候选 diff：`patches/msr-1.0.1.patch`。

### 9.4 MUSE 兼容层 / App
- `scripts/rhine-compat.src.cjs`：`109-136`（secretState→`__<prop>`）、`175-181`（cookies）、`183-226`（applyCookies；空值忽略 `218-221`）、`241-272`（makeHost）、`288-313`（toMuseError）、`552-597`（slicePage）、`612-635`（detailFor 5min）、`647-680`（collectionPage 本地切片）、`791-806`（resolvePlayback/getLyrics→getTrack）、`808-831`（discover 过滤 history）、`882-902`（loginPoll→account）、`903-919`（logout 清凭据）、`921-946`（userPlaylists/likedSongs）。
- 构建产物 `app/src/main/assets/nodejs/rhine-compat.cjs` 对应位置：secretState `4604-4629`、cookies `4658-4664`、applyCookies `4665-4706`。
- `core/noderuntime/.../NodeBridge.kt:49-68`（凭据注入/非空回写）；`NodeProtocol.kt:67-86`（AUTH_EXPIRED/RATE_LIMITED 映射）。
- `core/provider/.../ProviderRegistry.kt:112-122`（unregister 不 logout）、`:199-203`（shutdown 不清凭据）；`NodeProviderManager.kt:79-94`（Rhine v2 透传全部凭据、30s 超时）；`NodeProvider.kt:346-347`（mediaHosts 仅保存）、`:273-352`（fromManifest）。
- `app/.../playback/OnlinePlaybackController.kt`：`207-270`（playProgressive）、`273-310`（appendOne/限流退避/停止）、`312-360`（playAllSkippingUnavailable）、`366-384`（resolveItem/15s 超时/3 并发）、`406-410`（常量/会员关键词）。
- `PlaybackSessionRestorer.kt:51-96, 131-133`；`PlaybackService.kt:68-87, 111`；`CollectionDetailViewModel.kt:119-209`；`DiscoverViewModel.kt:113, 134, 174, 220`；`OnlineLibraryViewModel.kt:87-140`；`SearchViewModel.kt:81-161`。
- `PluginViewModel.kt:197-200, 270-277`；`PluginMarket.kt:178-186, 196-203, 229-268, 255-268`；`PluginPackageInstaller.kt:63-145, 164-167`；`scripts/build-muse-market.mjs:192-201, 207-265, 268-306, 308-370`。

### 9.5 本次审计新增文件

- 报告：`.build-logs/plugin-audit/REPORT-kugou-bodian-msr.md`
- 候选包与校验：`.build-logs/plugin-audit/overrides/{kugou-2.1.2,bodian-0.1.9,msr-1.0.1}.museplugin`、同目录解包目录、`README.md`、`SHA256SUMS.txt`
- 补丁：`.build-logs/plugin-audit/patches/`（`bodian-0.1.9.patch`、`msr-1.0.1.patch`、`kugou-2.1.2.patch.md`、`kugou-2.1.2.regions.json`、`kugou-playback-proxy-2.1.2.mjs`、`kugou-2.1.2.manifest.patch`、`rhine-compat-kugou-credentials.patch`）
- 测试：`.build-logs/plugin-audit/tests/`（4 个离线测试 + `results/` 日志：11 个离线/联网/一致性结果）
- 分析脚本：`.build-logs/plugin-audit/_work/`（探针、构建脚本、市场校验、补丁生成；仅审计用）
