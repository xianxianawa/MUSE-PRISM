# MUSE 插件修复版（market-overrides）

此目录里的 `.museplugin` 会被 `scripts/build-muse-market.mjs` 优先打包进 `market/`（版本 ≥ 上游时覆盖上游包）。
App 端默认市场读取 `market/index-v4.json`。

## 当前：bilibili 1.9.3（MUSE 修复版）

- 基础：Rhine 插件市场 [Rhine-Music-Database/Rhine-Plugin-Market](https://github.com/Rhine-Music-Database/Rhine-Plugin-Market) 的 `bilibili 1.9.1`（MIT，`plugin.cjs` SHA-256 `24d6334ff809383d197abee12b46bb4c09006c7386353c9c0d5bd2ac90a1c4aa`）。
- 额外合并了上游当时尚未合并的 **PR #22**（本地代理跟随 CDN 301/302/303/307/308；只改 `handleProxy`）。
- 包：`bilibili-1.9.3.museplugin`，SHA-256 `38267e45b0c5f78fbd560ada802080062a0c88dda72a6e894af92162a1fce7c0`；
  入口 `plugin.cjs` 112,803 B，SHA-256 `be8abf2ac90a17d434e3218d42cb61176814a2f24b770b19174761443a26ae4a`。
- 完整差异见同目录 `bilibili-1.9.3-plugin.patch`（相对上游 1.9.1 `plugins/bilibili/plugin.cjs`）。

### 为什么打这些补丁

1. **补 2026 年 `playurl` 浏览器风控参数（修 B 站 412「请求过于频繁」）**
   - `playurlPayload()` 现在把 `avid`、`web_location=1315873`、`gaia_source=pre-load`、`isGaiaAvoided=true`、`try_look=1`、
     `dm_img_list=[]`、随机 base64 的 `dm_img_str` / `dm_cover_img_str`、`dm_img_inter={"ds":[],"wh":[0,0,0],"of":[0,0,0]}`
     一起交给 `api()` → `signedQuery()` 参与 WBI 签名。
   - 依据：BiliNote #397/#410、yt-dlp `bilibili.py` 的 `_dm_params`、yt-dlp #14830（缺 `avid` 亦 412）、PiliPlus `video.dart`。
2. **412 时回退一次旧 playurl 端点**
   - WBI `/x/player/wbi/playurl` 返回 `bilibili.rate-limited` 时，用同一组参数改请求 `/x/player/playurl`（不过 WBI 风控网关）一次；不循环重试。
3. **Cookie 去重**
   - 原实现 `requestCookie()` / `zoneRequest()` / `spaceVideoPage()` / `playerSubtitleEntries()` 把游客
     `buvid3/buvid4/b_nut` 无条件追加在宿主 Cookie 后，登录后形成同名重复 Cookie。现统一走 `requestCookie()`：
     按名合并、宿主优先、只在缺省时用游客值，不再重复（`downkyicore` 同类现场：view 200 → playurl 412）。
4. **修音频本机代理 403（B 站新 PCDN 域名）**
   - B 站会把部分音频地址分到 `b-xxxx.edge.mountaintoys.cn:端口`，旧白名单（bilivideo / akamaized / szbdyd）不认，
     插件本机代理直接 403，表现为“有的歌能放、有的歌 403”。
   - `allowedCdn()` 增补 `*.mountaintoys.cn`、`*.bilivideo.net`、`*.acgvideo.com`、`*.hdslb.com`；
     `chooseStreamUrl()` 优先选白名单内**非 PCDN** 的 `backupUrl`（通常是 `bilivideo.com` 标准节点），主地址兜底；
     PR #22 的 302 跟随同样受该白名单约束。
5. **发现页去掉重复的「音乐分区」，换成「最新音乐」**
   - 原 manifest 有 `playlists`（音乐热门）与 `categories`（音乐分区）两个 tab。MUSE 的发现页是多栏平铺，没有二级分区选择器，
     `categories` 拿不到分区 id → 插件按 `rid=3` 返回与音乐热门**同一份总榜**，两个栏目一模一样。
   - 1.9.3 在 `discover()` 增加 `latest` tab：取 B 站音乐区最新投稿（`/x/web-interface/newlist?rid=3`，按发布时间，分页），
     MUSE 市场清单的发现页改为：`音乐热门` / `最新音乐` / `我的音乐UP主` / `UP主更新`。两个榜单内容不同。
6. **元数据**：`version` 1.9.3，`cache.version` `1.9.3-muse-1`，`display.detail` 标注 MUSE 修复版。

### 验证

- 离线 mock（`node --check` + `.build-logs/final-mock.cjs`）通过：签名参数包含全部 `dm_*` / `avid` / `web_location` / `try_look`；
  412 → 旧端点回退成功；只有 `w_rid` 覆盖全部参数；Cookie 无重复且宿主 buvid 优先；
  `mountaintoys.cn` 被白名单接受、主地址为 PCDN 时优先选 `bilivideo` 备用地址。
- 真机/模拟器验证记录见 `docs/MUSE_RELEASE_AUDIT.md` §19。

### 维护

- `scripts/build-muse-market.mjs` 会保留旧的 `index-v2.json`、`index-v3.json` 与旧包（旧客户端不 404），
  同时产出 `index-v4.json`。
- 上游若发布更高版本（> 1.9.3），构建脚本会改用上游版本；升级前请对照本补丁确认
  风控参数 / 412 回退 / Cookie 去重 / PCDN 白名单 / 发现页最新音乐是否仍然需要，必要时在新版本上重做补丁。
- 升级插件后记得递增 `scripts/build-muse-market.mjs` 里的 `INDEX_VERSION` 并同步修改
  `core/plugin/src/main/kotlin/com/muse/core/plugin/PluginMarket.kt` 的 `DEFAULT_INDEX_URL` / `MIRROR_INDEX_URLS`。
