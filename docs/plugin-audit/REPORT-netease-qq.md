# 网易云 2.1.9 / QQ 2.1.0 插件审计与加固报告

- 审计时间：2026-12-30 18:45–19:15（Asia/Shanghai）
- 审计对象：`market/packages/netease-2.1.9.museplugin`、`market/packages/qq-2.1.0.museplugin`（解包到 `.build-logs/plugin-audit/{netease,qq}`；原始 hash 与包内 manifest 一致）。
- 参考修复：`market-overrides/`（审计期间 Lead 已把 bilibili 推进到 1.9.3）、`.build-logs/upstream/REPORT.md`、`.build-logs/cookie-flow.md`。
- 写入边界：仅写 `.build-logs/plugin-audit/`；未修改 `market/`、`market-overrides/`、`app/`、`core/`、`scripts/`、`plugins/`，未运行 gradle、未动手机/模拟器。
- 注意：审计期间 Lead 并行修改了 `rhine-compat.cjs`（+11 行）与 `OnlinePlaybackController.kt`（前瞻窗口）。本报告 App 侧行号以 19:10 左右工作区为准；对“点一首解析整张列表”的结论已注明该并行改动。
- 说明：探测中发现并更正了两次**测试假象**：用被截断的 CDN URL 测试得到 403，用完整 URL 重测均 200/206。下文的 403 结论以完整 URL 为准，未把测试假象当作 bug。

---

## 0. 一句话结论

**没有发现网易云/QQ 像 B 站 412 / PCDN 403 那样会让普通用户“点歌即失败”的插件缺陷；但两边各有 2 类明确的插件 bug，且网易云还有 1 类明确的错误码映射 bug，已产出候选包。** 原生播放 URL 与 CDN 无固定白名单/本机代理/Referer 强依赖（实测完整 URL 直接 200/206）；登录凭据不会被插件清空；MUSE 侧 `applyCookies` 已忽略空 Set-Cookie；请求量方面没有“点一首并发上百请求”的插件循环，但**网易云 >1000 首歌单会被截断**、**错误码 429/401 被吞成 502**、**QQ 内嵌 3200 固定端口监听**是本次确认的真问题。

| 类别 | 网易云 2.1.9 | QQ 2.1.0 | 处理 |
|---|---|---|---|
| 请求风暴/逐首循环 | 无逐首循环；详情 1 次拉全列表（上限 1000 首，见下） | 无逐首循环；公开歌单 1 次拉全（实测 1654 首）；自有歌单/榜单每 100 首 1 次 | App 侧前瞻窗口已由 Lead 并行修掉；插件无需为此改 |
| 风控/限流 | **真问题**：HTTP 429/401/403 全部被 `request.js` catch 成 502；业务码 -352/-460/-462/405 未分类；无重试/退避（不会放大） | 健壮：token bucket 10/s burst 50；只读错误最多重试 2 次（200/400ms+jitter）；429 不重试；登录有独立退避 | 网易云候选包修复；QQ 无需改 |
| 登录失效/掉登录 | 插件不清凭据；空 Set-Cookie 被 compat 忽略；**真问题**：二维码轮询异常分支 `result.cookie` 未定义 → 503 “result is not defined” | 插件不清凭据；401 映射 AUTH_EXPIRED；显式登出后 transport 内存旧 sessions 会被再次写回 `__qqSessions`（旧 session 残留，但不恢复登录，低风险） | 网易云候选包修复；QQ 仅记录 |
| 403/CDN/播放 | 无本机代理/白名单；URL 走 `*.music.126.net`；实测完整 URL 200/206，无 Referer/UA 也可；免费账号有 45s 试听但未标 isPreview | 无本机代理/白名单；实际 CDN 含 `aqqmusic.tc.qq.com`，manifest `media.hosts` 未包含（MUSE 暂不校验）；完整 URL 200/206；无 Referer 也可 | QQ 候选包补 manifest 域名 + 元数据；试听标记为 App 后续建议 |
| 大歌单 | **真问题**：`/playlist/detail` 最多返回 1000 首 tracks，1162/1027 首歌单尾部 162/27 首不可达 | 公开 1654 首完整；自有歌单/榜单分页拉全 | 网易云候选包补齐到 2000 首上限；>2000 或播客 >100 见建议 |
| 其他 | 播客详情固定只取 100 期（未修） | **真问题**：内嵌 app 固定 listen `0.0.0.0:3200`（占端口崩溃 + 局域网暴露）；公开歌单/专辑 detail 直接调用丢标题/作者/封面 | QQ 候选包修复 |

候选包（SHA-256 见 §7）：
- `.build-logs/plugin-audit/overrides/netease-2.1.10.museplugin`
- `.build-logs/plugin-audit/overrides/qq-2.1.1.museplugin`

---

## 1. 请求量：按 op 与真实场景

### 1.1 插件 op 实现要点（原始包行号）

**网易云**（`netease/plugin.cjs`）：
- `detail`（244304–244331）：playlist/album 只发 1 次 `/playlist/detail`（`n=100000`，`214784–214794`）或 `/album`，一次返回全部 tracks；artist 用 `/artists` 的 hotSongs。**无逐首循环**。
- `likedSongs`（244505–244516）：`account`（`/user/account`）→ `likedIDs`（`/user/playlist` + `/playlist/detail`）→ `songs(≤100)`（`/song/detail`），每页 4 个请求，无逐首。
- `userPlaylists`（244402–244420）：1 次 `/user/playlist?limit=2000`。
- `search`（244099–244156）：1 次 `/search` + 1 次批量 `/song/detail`（≤30 首），即 2 个请求/插件页。
- `playback`（244063–244098）：1 次 `/song/url/v1`（xeapi）；返回 URL `expi=1200`（20 分钟）；不重试。
- `lyrics`（244561–244604）：`/lyric/new`，失败再 `/lyric`（冷启动另加 `getTrack` 1 次 `/song/detail`）。
- 首次播放（工作区无 `xeapi_public_key` 时）额外 1 次 `/api/bsr/sk/get` 获取 xeapi 公钥（`243533–243581`、`44176–44235`），成功后写 `files/nodejs/tmp/xeapi_public_key`；实测首次 3 请求、之后 2 请求（rawTrackCache 未命中）/1 请求（命中）。
- 播客（`264086–264108`）：固定 `limit:100, offset:0`，>100 期只返回前 100 期，`trackCount` 仍是总数，`more=false`。

**QQ**（`qq/plugin.cjs`）：
- 公开歌单：`index.mjs` 用原型覆盖把 `Api.prototype.detail` 换成 `playlist.cjs` 的 `readPublicPlaylistDetail`（`109–126`，1 次 `/getSongListDetail`）或 `readOwnedPlaylistDetail`（`73–108`，每 100 首 1 次 `/user/playlist-detail`）；`QQAPI.detail` 里的公开歌单分支（`80303–80323`）实际是死代码——候选包已改到 `playlist.cjs`。
- 自有歌单/榜单：`detail` 内 `do/while` 分页（`80271–80301`、`80211–80245`），244 首 = 3 次；无每首请求。
- `search`（80088–80115）：1 次 `/search`（limit 20），1 个请求/插件页。
- `likedSongs`（80542–80559）：1 次 `/user/liked-songs`，每页 100 首。
- `userPlaylists`（80496–80541）：1 次 `/user/playlist`（收藏歌单多时按 `nextFavoriteOffset` 继续）。
- `playback`（80581–80642）：先 `songs([id], forPlayback=true)`（`80116–80186`，`/song/batch`，失败逐首 `/getSongInfo` 兜底）→ `/getMusicPlay`；若所选音质无 URL 再回退 `/getMusicPlay(128)`。所以**一首歌 2 个请求（standard/320 直接成功）到 3 个（exhigh 回退 128）**，冷启动另多 1 次 `/song/batch`（实测 2–3，失败重试/hint 可到 4–5）。
- `lyrics`（80743–80786）：`/getLyric`（冷启动另加 getTrack），温度实测 2 个 HTTP。
- 底层保护：musicu 客户端 `maxRetries=2`（`47980`），仅只读 + 可重试错误重试，退避 `200·2^attempt + jitter`（`48029–48033`）；HTTP 429 可重试标志为 false（`47403–47406`）；全局限流 10 req/s、burst 50（`47884–47885`）。**不会出现无限重试或循环放大**。

### 1.2 实测/推导场景表

| 场景 | 网易云 | QQ | 备注 |
|---|---|---|---|
| 打开 121 首歌单（App 元数据+第 1 页并发） | 1 请求（`/playlist/detail`） | 公开 1；自有 99 首=1，244 首=3 | 顺序 harness 单跑因首次响应写 cookie 触发 compat 清缓存会多 1 次 detail；App 并发共享 in-flight promise，实际 1 次 |
| 翻页/加载更多（detail 缓存 5 分钟内） | 0 | 0 | 超 5 分钟或凭据变化后重新 detail：网易云 1（>1000 为 2）、QQ 自有 3 |
| 搜索第 1 页（App `PAGE_SIZE=50`，SearchViewModel:156） | 4 HTTP（插件固定 30 首/页，2 次插件 search ×（search+song/detail）） | 3 HTTP（插件固定 20 首/页，3 次插件 search） | 实测 pageSize 20：网易云 2、QQ 1；Netease 下一页变为 2 次插件 search（4 HTTP），缓存后 0 |
| 点一首（已加载列表/热缓存） | 1（`/song/url/v1`） | 2（`/song/batch` + `/getMusicPlay`） | 网易云另加歌词 1（冷 2）；QQ 歌词 2 |
| 点一首（冷进程） | 2（首启 +1 xeapi key） | 2–3（失败/回退更多） | 实测 cold：网易云 2、QQ standard 2 / exhigh 3 |
| 点“播放全部”/列表点播（50/100/244 首） | 首曲 + 前瞻窗口：立即约 7 首（后 4+前 2），随后每接近队尾再补 4 首 | 同左，每个解析 2–3 请求 | **旧代码会后台解析完整个列表（N 首=50–244 请求/100–732 请求）**；Lead 已在工作区 `OnlinePlaybackController.kt:207–307` 加前瞻窗口（`LOOKAHEAD_AHEAD=4`、`LOOKAHEAD_BEFORE=2`，422–423）。本报告以新逻辑为准；`playAll()` 仍是无界并发，但目前只被 `play(single)` 调用（`112`、`155–195`），不要给大列表复用 |
| 打开“在线曲库” | 7 请求（account 1 + liked 4 + userPlaylists 2；3 次 `/user/account`、2 次 `/user/playlist`） | 约 4 请求（account + liked + account + userPlaylists） | 游客态实测：网易云 account 1 后直接 AUTH_EXPIRED；QQ currentAccount 返回 null。登录态数字按代码推导 |
| 启动恢复会话 | 最多 8 首在线（当前+后 5+前 2，`PlaybackSessionRestorer.kt:128–134`）≈ 16 请求（首次播放 +1 xeapi key） | 8 首 ≈ 16–32 请求 | 串行；无旧实现的整队列恢复。可接受，但冷启动同时加载发现页会叠加 |
| 歌词 | 1（热）/2（冷）；`/lyric/new` 失败再 `/lyric` 多 1 | 2 HTTP | 无逐首循环 |
| 播客合集 | 1（前 100 期）；>100 期缺失 | — | 未修，见 §6 |

结论：**网易云/QQ 没有“单曲点播导致上百请求”的放大**；单曲最多 1–4 请求。列表点播在 Lead 前瞻窗口修复后也是常数窗口。仍存在的是：打开曲库的重复 account、搜索 50 条需要 2–3 个插件页、以及大歌单/播客截断。

---

## 2. 风控/限流处理

### 2.1 网易云：真问题（已修）
- `request.js` 的 axios `.catch` 把所有 HTTP 错误改为 `answer.status = 502; answer.body = { code: 502, msg: err.message }`（`203626–203631`）。离线本地 429/401/403 mock 实测：原包全部返回 `code=502`，消息 “网易云音乐返回 502：Request failed with status code 429/401/403”。
- 业务码：`API.request` 只原样抛出 `body.code`（`244037–244049`）；`toMuseError` 只把数字 429 映射 RATE_LIMITED、401 或 `authExpired` 映射 AUTH_EXPIRED。因此网易云实际的风控码 `-460/-462/405` 与 HTTP 429 都不会被 App 识别为限流，HTTP 401 也不会被识别为登录失效。后果：App 的 `playProgressive` 只对 `ProviderError.RateLimited` 退避一次、只对 `AuthExpired` 停止补队列（`OnlinePlaybackController.kt:316–...`）；错误码被吞时会继续逐首请求剩余曲目（串行，不是并发风暴，但会持续撞限流），UI 也只是普通失败文案。
- 插件本身**没有重试/退避**，不会循环放大；但也无任何退避。
- 候选包修复（`2.1.10`）：
  1. `request.js` catch 保留 HTTP 状态与响应体（含 `Retry-After` → `retryAfterMs`），429/401/403 不再变 502。
  2. `API.request`：`301/401` 置 `authExpired=true`；`429/405/-352/-460/-462` 归为 `code=429`（消息保留原始码）。
  3. 二维码轮询 `login_qr_check` 的 catch 笔误：`cookie: result.cookie` → `cookie: (error && error.cookie) || []`（`214709`）。实测 stub 上游 ECONNRESET：原包 `code=503, "result is not defined"`；候选包返回 `{status:"expired"}`。原 bug 会让一次网络抖动/非 800–803 响应中断登录轮询并显示莫名报错。

### 2.2 QQ：无需改
- token bucket + 只读重试 2 次（200/400ms+jitter）+ 429 不重试 + 5xx/网络才重试；登录 QR 有本地冷却与 429 退避（`51486–51743`）；401 → transport `failureMessage` 返回 `QQ 登录已失效，请重新登录`，`code=401` 被 compat 映射 AUTH_EXPIRED（实测游客 `/user/daily-songs` → AUTH_EXPIRED）。
- 写操作 `maxRetries=0`，不重试；未发现循环放大。风险仅在于只读 5xx 时最坏 3 倍请求，但严格限流+串行，可接受。

---

## 3. 登录/凭据（掉登录）

- compat `applyCookies` 忽略空值（当前 `rhine-compat.cjs:4712`），网易云/QQ 的 Set-Cookie 清空不会被写回；`logout` 清空全部凭据（`5325` 附近），只有用户显式操作/卸载会触发；`ProviderRegistry.unregister` 不调用 logout（`ProviderRegistry.kt:112–122`）；重装/升级保留凭据。
- 网易云插件：`API.request` 错误路径仍会 `acceptCookies`（空值被 compat 忽略）；`loginPoll` 传 `noCookie:true`（虽 `createOption` 未消费该字段，但实测不影响正常登录：`loginBegin` 1 请求、`loginPoll` 正常返回 waiting/expired）。插件不主动清 cookie。
- QQ transport：`x-qq-session` 取 `qqmusic_session`（`79713`）；非 2xx 响应返回 `cookies: []`（`79752–79762`），不写空 cookie；`qqSessions` 通过 `secretState` 持久化（`80796/80802`）。**低风险注意**：显式登出后凭据被清空，但 transport 进程内 `sessions` 数组仍保留，下一次 QQ 调用会把旧 `qqSessions` 再次写回 `__qqSessions`；由于 `qqmusic_session` 已清空，不会恢复登录，但“退出登录”后仍留旧 session 记录。非阻塞，建议后续在 App 显式登出时调用 QQ `/logout` 或重置 transport；本次未打补丁。
- 网易云 `authExpired` 映射缺口已由候选包修复（见 §2.1）。QQ 无此缺口。

---

## 4. 播放 URL / CDN / 403（重点核查）

- **无本机代理、无音频域名白名单**：网易云/QQ 插件都不像 B 站 `handleProxy` 那样代理/筛选音频流；播放 URL 直接交给 ExoPlayer。因此 B 站“新 PCDN 域名被插件 403”的模式在这两个插件不存在。
- **实测（完整 URL，非截断）**：
  - 网易云 `resolvePlayback(509781655, standard)` → `https://m702.music.126.net/...mp3?vuutv=...`（320 字符 URL），无 Referer/UA/Cookie：`200`（720,813 B）；Range：`206`；带 Referer 也 200。`expi=1200`。免费账号部分歌曲 `fee=1`、`freeTrialInfo={start:0,end:45}`，返回 45 秒试听 URL，但插件没置 `isPreview/trial`，compat 的 `mapPlayback` 只看 `isPreview/preview/trial/isTrial`（当前 `4946`），App 也未消费 `PlaybackSource.isPreview` → 用户听到 45 秒会困惑。属 App/兼容层 UX 建议，不是 403。
  - QQ 游客 `getMusicPlay` → `https://aqqmusic.tc.qq.com/M500....mp3?guid=...&vkey=...`（完整 213 字符）：HTTP/HTTPS 均 200（4,294,730 B），Range 206，无 Referer 或带 `https://y.qq.com/` 均 200。游客部分歌曲返回空 URL → 插件给出 `QQ 当前未登录，请用 QQ 或微信扫码登录后重试`（清楚）。因此 **未发现 CDN 固定 403**。
- **manifest 域名白名单不一致（QQ，已修）**：实际 CDN 主机 `aqqmusic.tc.qq.com` 不在 `media.hosts`（只有 `qqmusic.qq.com`/`*.qqmusic.qq.com`）。MUSE 目前只在 `NodeProvider.kt:346` 解析 `mediaHosts`，全仓无执行点，所以当前不影响播放；但一旦未来启用校验就会重演 B 站白名单问题。候选包 `2.1.1` 加入 `*.tc.qq.com`，并把实际封面域 `music-file.y.qq.com`（来自真实 `toplist` 歌单封面）与 `*.y.qq.com` 加入 `coverHosts`。网易云 `media.hosts`（`*.music.126.net` 等）覆盖实际 URL，无需改。
- **URL 过期/回退**：网易云 `expi=1200`；QQ 未在返回中暴露 TTL（vkey 短时效）。插件层面：网易云直接抛“暂无可用音源”，无多源回退；QQ 有 quality 回退（exhigh→128）但不重取 vkey。Lead 的前瞻窗口已把预解析 URL 从整队列缩到约 6 首，大幅降低过期概率；残余风险：暂停 >20 分钟后继续播，当前/后续 URL 可能过期，`PlaybackService.onPlayerError`（`PlaybackService.kt:73–86`）只自动跳下一首（连续 3 首失败即停），不会重新 resolve 当前曲。建议后续在 `ERROR_CODE_IO_BAD_HTTP_STATUS` 时调用一次 `resolvePlayback` 后替换 MediaItem（App 侧，非本次插件范围）。
- **UNM / alternativeSource**：网易云 manifest 声明 `capabilities.alternativeSource: true`，但 compat `resolvePlayback` 永远传第三参 `false`（当前 `rhine-compat.cjs:5227`）；插件 `song_url_v1` 只有 `unblock === "true"` 才走 UNM（`237326–237357`），所以该分支对 MUSE 不可达。直接以 `alternative=true` 调插件测 `186016`：UNM 各第三方源返回 `{code:500,message:'No available source found',data:null}`，仍失败。建议 Lead：要么在 compat 对“官方无 URL”的网易云歌曲可选重试一次 `alternative=true`（会访问第三方 byfuns/ddyr/gdstudio 等，注意隐私/延迟），要么在 manifest/文档中不承诺替代源。QQ `alternativeSource:false`，无此问题。

---

## 5. 全新安装（未登录、首次从市场装）行为

- 市场现版本：`market/index.json` = `index-v3.json`，网易云 2.1.9（`7c2a7475…`，3,169,332 B），QQ 2.1.0（`6e109cd0…`，710,268 B）；`market/plugins/{netease,qq}/manifest.json` 与包内 manifest 逐字节一致。**fresh install 拿到的就是未加固版**，需要 Lead 集成候选包才会覆盖。
- 网易云为默认平台，未登录即可：发现（实测 `daily` 1 请求返回 20 首）、搜索（2 请求/30 首）、打开公开歌单、播放非 VIP 歌曲；免费账号 VIP 歌返回 `此歌曲暂无可用音源，请登录或在网易云打开`（`UPSTREAM`，不是 AUTH_EXPIRED；文案含“请登录”，App 的会员关键词不含单独“登录”，显示为普通失败但可理解）。`likedSongs`/`userPlaylists` 返回 `AUTH_EXPIRED 请登录网易云`，App 显示登录引导。二维码登录流程正常（1 请求/次轮询）。
- QQ 未登录：搜索/推荐歌单/公开歌单可用（1 请求/页）；`currentAccount` 返回 null、日常推荐/个人库返回 AUTH_EXPIRED → 登录引导；播放多数歌提示“QQ 当前未登录，请用 QQ 或微信扫码登录后重试”，个别免费歌可播（完整 URL 200）。`loginBegin` 走 `/login/qr/key`+`/login/qr/create` 2 次（代码）。
- 无“必须登录才能装/搜索/打开列表”的阻断；两插件 `login.required=false` 与行为一致。
- 错误提示清晰度：QQ 较好（登录/限流/设备上限有专门文案）；网易云 VIP 空 URL 文案可更明确写“需要 VIP/会员或登录”（并可让 App 的 `isMembershipError` 命中），这是后续文案建议，未改插件。

---

## 6. 其他确认的问题与残余风险

1. **网易云 >1000 首歌单截断（真问题，已修到 2000 首）**
   - 证据：`/playlist/detail` 端点 `n=1e5`（`214790`），但上游最多只返回 1000 首 tracks；`API.detail` 直接返回该 tracks（`244304–244331`）。
   - 实测：`881548337`（`trackCount=1162`）p1=50、p20=50、**p21=0、more=false**；`5330833977`（1027 首）p20=50、**p21=0**。原包用户只能看到前 1000 首。
   - 候选包：`detail` 发现 `trackIds.length > tracks.length` 时按 200 首/批调 `/song/detail` 补齐（上限 2000 首）。实测 patched `881548337`：getPlaylist 2 请求（detail + 100 首 `/song/detail`），p20=50、p21=50、p23=50、p24=12、more=false → 1162 首完整；244 首/≤1000 首行为不变（0 额外请求）。2500 首 mock：截到 2000 首、5 个批次。
   - 残余：>2000 首仍截断；播客固定 100 期（`264095`）未修。建议 App 侧在 `collectionPage` 利用 tuple[2] 的 trackIds 按需补齐（任意规模、只在用户翻到 >1000 时取），或在播客支持 `trackPage`；插件 2000 上限是防打开风暴的折中。
2. **QQ 内嵌 3200 固定监听（真问题，已修）**
   - 证据：`app.js` 在非 test 环境 `app.listen(config.serverConfig.port)`（`73679–73682`），端口来自 `process.env.PORT||3200`；transport 虽在 `require_app()` 前后把 `NODE_ENV` 设为 `test`（`79645–79663`），但 `loggerState.isTestEnv` 在更早模块初始化时已固定（`207`），实际仍监听。`app.listen` 无 host 参数 → 绑定 `0.0.0.0:3200`；端口被占时 uncaught `EADDRINUSE` 直接杀掉整个共享 Node worker（所有音源受影响）；同时把完整 qq-music-api 暴露到局域网。
   - 实测：占住 3200 后跑原包 `currentAccount`：exit=1、`EADDRINUSE`、unhandled error；候选包：exit=0、无 EADDRINUSE、无 “server running @ 3200”，账号返回 null。候选包直接令该内嵌 `exports.server = null`（transport 自己的 `127.0.0.1:0` 随机端口服务不受影响，实测搜索/歌单/播放正常）。
3. **QQ 公开歌单/专辑 detail 元数据丢失（真问题，已修）**
   - 证据：`readPublicPlaylistDetail2`（`playlist.cjs 109–126`，被 index.mjs 原型覆盖后实际生效）返回 `{...value, description, trackCount}`，不读 `dissname/nickname/logo`；直接 `getPlaylist`（无 entityCache，如插件检测/进程重建后的导航恢复）→ `未知歌单`。`QQAPI.detail` 的公开歌单分支是死代码；`album` 分支（`80246–80270`）同样不读 `d2.name`。离线 mock：原包 title=undefined（compat 映射为“未知歌单/未知专辑”）；候选包 title=“测试歌单”/“测试专辑”，作者/封面也带回。实测候选包直接 `getPlaylist(7039749142)` 标题=“百听不厌的周杰伦”。
4. **QQ 显式登出后的旧 `__qqSessions` 回写**（低风险，未改）：见 §3。
5. **App 侧剩余建议（不阻塞 v0.2.0）**
   - 试听标记：插件 `playback` 可增加 `isPreview: !!freeTrialInfo?.end`；compat `mapPlayback` 读它；App 在播放页/列表用 `PlaybackSource.isPreview`/Song.isPreview 标“试听”。当前 45 秒试听无提示。
   - `PlaybackService` 遇 403/410 可重解析一次当前曲（防暂停后 URL 过期），而非直接跳过。
   - compat 细项：`applyCookies`/`dispatchNative` 首次响应写 `NMTID`、QQ `__qqSessions=[]` 会触发一次 `clearDataCaches()`，导致后续一次 detail/search 重取（实测顺序 harness getPlaylist 1 + p1 1；App 并发 meta+page 通常只 1 次）。可忽略易变 cookie（`NMTID`/`__csrf`/`__qqSessions`）做签名，或仅对登录态 cookie 失效缓存。
   - 在线曲库重复 `account`（网易云 3 次、QQ 2 次）：compat 可短缓存 account 30s，并将 Netease `likedSongs` 的 account/playlist/trackIds 拆开缓存；当前量级不构成风暴。
   - `NodeProvider.kt:346` 解析的 `mediaHosts` 从未被使用：要么启用并确保 manifest 补全（QQ 候选包已补），要么删除该字段避免误导。
   - manifest `cache.ttlByOperation` 等配置在 MUSE 完全不生效（compat 只有 5min detail/page cache）；文档/字段应注明或实现。

---

## 7. 候选包、补丁与验证

候选包位于 `.build-logs/plugin-audit/overrides/`：

| 包 | 版本 | entry SHA-256 / 字节 | 包 SHA-256 / 字节 | 补丁 |
|---|---|---|---|---|
| `netease-2.1.10.museplugin` | 2.1.9→2.1.10 | `dbac9c4127def8127e0434f6b8e65cafb52e9e5bdd5a4dcfc119f08a62405365` / 12,576,558 | `e7a9cedf0db2caded5f538e9ede3408e82f4aa4bfb524d93a5aac2eef63df277` / 3,198,253 | `netease-2.1.10-plugin.patch`（107 行）、`netease-2.1.10-manifest.patch`（39 行） |
| `qq-2.1.1.museplugin` | 2.1.0→2.1.1 | `e1f933e7ccc40e68733d22b32d68bba6ba6c65a2cb1f0ad43d895b81da10b7f4` / 3,761,426 | `365faad8f2d095a7445e2d3a3e1757f91703a151e9ac5f03c5cc8b213687b881` / 715,349 | `qq-2.1.1-plugin.patch`（48 行）、`qq-2.1.1-manifest.patch`（60 行） |

- manifest 同步：`version`、`entry.sha256/size`、`cache.version`（`2.1.10-muse-1` / `2.1.1-muse-1`）、`display.detail` 标注 “MUSE 加固”；QQ 另补 `media.hosts`/`coverHosts`。其他 `files[]` 未改动（构建脚本逐项复核通过）。
- 修改内容：
  - 网易云（4 处，均在 `plugin.cjs`）：`login_qr_check` catch；`request.js` HTTP 错误保留状态/Retry-After；`API.request` 错误分类；`API.detail` 千首以上补全（≤2000 首、200/批）。
  - QQ（3 处，均在 `plugin.cjs`）：关闭内嵌 3200 监听；`playlist.cjs` 公开歌单元数据；`QQAPI.detail` 专辑元数据；manifest 域名。
- 离线验证（`tools/verify-offline.cjs`，日志 `probes/verify-offline.log`、`probes/verify-offline.json`，不访问外网）：**22/22 PASS**，覆盖二维码异常路径、HTTP 429/401/403、业务码 301/401/-460/429/-352/405/-462、244/1100/2500 首歌单、QQ 歌单/专辑标题、包 manifest/hash/域名。另 `tools/verify-qq-port.cjs`（日志 `probes/verify-qq-port.log`）：原包占端口崩溃、候选包正常通过（PASS）。
- 联网回归（`probes/live-patched-*.log`）：网易云 1162 首 p21/p23/p24 恢复；QQ 直接 getPlaylist 标题恢复、搜索 1 请求、游客播放 2 请求返回 URL。
- 补丁生成脚本：`tools/build-candidates.py`（从原始解包副本重建 `patched/`、diff、zip，可重复运行）。

### 集成建议（由 Lead 执行）
1. 将两个 `.museplugin` 复制到 `market-overrides/`（不要覆盖 `bilibili-1.9.3` 或 task-8 的 kugou/bodian/msr）。
2. 运行 `node scripts/build-muse-market.mjs`（按脚本注释设置网络/代理）。期望看到 `[MUSE 修复] netease 2.1.10`、`[MUSE 修复] qq 2.1.1`；检查 `market/packages/`、`market/plugins/{netease,qq}/manifest.json`、`market/index-v3.json` 的 version/sha256/size 与上表一致（或按你的发布流程先生成 index-v4）。
3. 如本轮同时发布 v0.2.0：建议 `INDEX_VERSION` 3→4，并同步 `PluginMarket.DEFAULT_INDEX_URL`/`MIRROR_INDEX_URLS`（当前 `PluginMarket.kt:196–201` 仍指 `index-v3.json`），否则 jsDelivr 旧缓存可能继续给新安装用户 2.1.9/2.1.0；旧 index 保留兼容。
4. 更新 `market-overrides/README.md` 与 `CHANGELOG.md`（本次未改，避免与 Lead/其他 agent 冲突）。
5. 真机建议回归：未登录网易云搜索→播放→歌词；登录后“我喜欢的音乐/我的歌单”；>1000 首歌单翻到第 21 页；QQ 搜索→公开歌单→播放；QQ 杀进程/重装后仍登录；3200 被占（adb 上一般不会）时 QQ 仍可用。

---

## 8. 未验证风险（明确声明）

- **无登录凭据**：网易云 `likedSongs`/`userPlaylists`/在线曲库 7 请求、QQ 自有歌单/榜单分页（每 100 首 1 次）/登录后 `getMusicPlay` 的 mediaId 与 320 回退路径均来自代码阅读，未在真实登录账号上联网验证；QQ 登录后播放 URL 是否与游客一样稳定未实测。
- **真实 429/-460/-352 响应未触发**：错误码分类由离线 mock 验证；真实网易云在何种场景返回 HTTP 429 还是业务码 -460 未复现。`-352` 归为限流是保守假设（可能实际是风控验证），消息保留原码便于排查。
- **Node 24 桌面 harness vs Android Node 18**：探测用 Node v24.22.3；Android 端 Node 18（worker 已 patch TextDecoder/Headers/crypto）。补丁只用现有语法（`?.`/`??`/spread 已在包内广泛使用），未在真机运行；`app.listen` 禁用后的 QQ transport 仅在桌面实测。
- **QQ 3200 修复语义**：`app.listen` 仅服务于独立 API explorer/外部进程；transport 使用 `qq.default.callback()` 自建 `127.0.0.1:临时端口`。若上游未来有代码依赖 `require_app().server`，需重新评估；当前 bundle 内无此依赖（实测搜索/歌单/播放通过）。
- **网络差异**：本机出口为中国移动（上海），网易云/QQ 完整 CDN URL 均 200/206；未验证海外/弱网/限速下 CDN 行为。
- **2000 首以上歌单、>100 期播客**：候选包未覆盖（见 §6）。
- **QQ 登出后的旧 `__qqSessions`**：代码推导，未做真机登出/重登验证。
- 审计期间为释放 3200 端口，结束了一个 2026-12-30 10:10 遗留的本地 QQ probe 进程（PID 38368，非 `app/`/模拟器进程）；不影响仓库与用户数据。

---

## 9. 证据索引（关键日志/脚本）

- 离线与端口测试：`tools/verify-offline.cjs`、`tools/verify-qq-port.cjs`、`probes/verify-offline.log`、`probes/verify-offline.json`、`probes/verify-qq-port.log`
- 联网请求量：`probes/netease-*.log`、`probes/qq-*.log`、`probes/live-patched-netease-big.log`、`probes/live-patched-qq.log`
- 原始包完整解包：`netease/`、`qq/`；候选解包：`patched/netease/`、`patched/qq/`
- 构建与定位辅助脚本：`tools/build-candidates.py`、`tools/_locate.py`、`tools/_locate2.py`、`tools/_verify-qr-child.cjs`
- 候选包与补丁：`overrides/netease-2.1.10.*`、`overrides/qq-2.1.1.*`、`overrides/README-netease-qq.md`、`candidates.json`
