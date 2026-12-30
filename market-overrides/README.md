# PRISM 插件修复版（market-overrides）

此目录里的 `.museplugin` 会被 `scripts/build-muse-market.mjs` 优先打包进 `market/`（版本 ≥ 上游时覆盖上游包）。
App 端默认市场读取 `market/index-v6.json`；**新装用户从市场装到的就是下面这些修复版**（安装时仍按 manifest 校验 sha256/size）。

## 全部修复包（2026-12-30，v0.2.3 市场）

| 插件 | 基线 → MUSE 修复版 | 包大小 | 包 SHA-256 | 修复要点 |
|---|---|---:|---|---|
| `bilibili` | 1.9.1 → **1.9.4** | 35,847 | `35205d565df1c211b9ba23abce6d0090454857740710adfcd6813f1215fd458a` | 在 1.9.3（2026 `playurl` 风控参数、412 回退旧 endpoint、Cookie 去重、放行 `*.mountaintoys.cn` 等新 CDN 并优先 `bilivideo`、PR #22 重定向跟随、发现页「最新音乐」）之上支持**分 P 视频**：收藏夹 / 我喜欢的音乐把一个视频展开为 P1..Pn 多首（`aid`、`aid_p2`…）；播放 / 歌词 / 收藏 / 喜欢状态按所选 P 的 cid 处理；收藏夹详情曲目数按展开后显示 |
| `kugou` | 2.1.1 → **2.1.2** | 317,015 | `1228ea1f5c22bc1fe86a7eb17c2a9aba2bc5e57aa9dcca72d751a0e5cd10998a` | 多 CDN 候选主备切换（主 403/404/5xx/断网自动切备）；代理 token 30min/64 条 → 2h/512 条；匿名默认直接 128 少一次请求；20028/429 映射 `RATE_LIMITED`；`/register/dev` 无 dfid 不再硬 503（软失败+冷却）；错误文案含登录/VIP |
| `bodian` | 0.1.8 → **0.1.9** | 30,120 | `6990ea7df260d4ec61a414e04ad2d3fae9ff238ba23eb2f8086f5dbe9089cabe` | VIP/无权限高音质不再放大重试（登录态 master 13→2 次、未登录 6→1 次）；登录态默认播放少一次 `audioCatalog`；HTTP/业务 429 映射限流；去掉不存在的「试听」提示，改为明确 VIP/登录提示 |
| `msr` | 1.0.0 → **1.0.1** | 6,918 | `3be53059b4c40c1851b629cfdbc77992ce6a21010e43180ab34d339114042b70` | 同步仓库源码（市场 1.0.0 落后）：`全部专辑` 正确分页（不再一次返回 307 张）；专辑/单曲详情 60s 缓存 + 并发去重；专辑元数据（artist/归属）修正；429→限流 |
| `netease` | 2.1.9 → **2.1.10** | 3,198,253 | `e7a9cedf0db2caded5f538e9ede3408e82f4aa4bfb524d93a5aac2eef63df277` | 二维码轮询 catch 里 `result is not defined` 修复（网络抖动不再中断登录）；HTTP 429/401/403 不再一律吞成 502，保留状态/Retry-After；301/401→`authExpired`、429/405/-352/-460/-462→限流；>1000 首歌单按 trackIds 差额补齐（上限 2000，244 首行为不变） |
| `qq` | 2.1.0 → **2.1.1** | 715,349 | `365faad8f2d095a7445e2d3a3e1757f91703a151e9ac5f03c5cc8b213687b881` | 停掉内嵌 API 固定 `listen(0.0.0.0:3200)`（端口占用会 EADDRINUSE 杀掉共享 Node worker，且暴露局域网）；公开歌单/专辑补标题、作者、封面（不再“未知歌单”）；manifest 补实际音频/封面域名 |

> `rymusic 0.5.4` 仅桌面平台，保持上游原样（Android 自动隐藏）。`bilibili` 的补丁见
> `bilibili-1.9.3-plugin.patch`（相对上游 1.9.1 的基础修复）与 `bilibili-1.9.4-multipart.patch`（分 P 增量）；其余修复包由审计任务产出并在 `docs/plugin-audit/` 的报告与 `docs/MUSE_RELEASE_AUDIT.md` §19/§20 中记录。

## 应用层同时修复（`scripts/rhine-compat.src.cjs` → 重新生成 `app/src/main/assets/nodejs/rhine-compat.cjs`）

- **实现 Rhine `credentials.inject` / `responseSecrets` 映射**：酷狗 manifest 要求 `inject.__kugou ← responseSecrets.kugouCredentials`，
  兼容层之前只把 secretState 存成 `__kugouCredentials` 并原样返回 `cookies()`，导致酷狗读 `cookies.__kugou` 恒空：
  登录看似成功、下一请求就丢 token/userid/dfid，每次搜索/播放都重复 `/register/dev`，最终 503。
  该映射同时覆盖 QQ 的 `__qqSessions`（同名映射 no-op）。
  - 忽略 `Set-Cookie` 空值（避免瞬时异常响应清空登录）；`ProviderRegistry.unregister/shutdown` 不再 `logout()`（重装/禁用/升级插件不掉登录）。
  - **收藏夹写入 / 新建 / 喜欢状态**：新增 `addToPlaylist` → `/playlist/tracks`(op=add)、`createPlaylist` → `/playlist/create`（兼容各插件返回形态，必要时回读用户歌单定位）、`likedState` → `likedState([ids])`；播放页红心与平台「我喜欢的音乐」双向对齐、收藏到任意收藏夹 / 新建收藏夹由这一层统一支持。

## 构建 / 维护

  - `scripts/build-muse-market.mjs` 会保留旧 `index-v2.json` ~ `index-v5.json` 与旧包（旧客户端不 404），并产出 `index-v6.json`。
  - 新包文件名带 8 位内容哈希（`<id>-<version>-<sha8>.museplugin`）：jsDelivr/gcore 曾长期缓存旧 `qq-2.1.1.museplugin`（715,307 B），而索引已指向新包（715,349 B）导致「安装包大小不符」；带哈希的新文件名是全新 URL，不会再命中旧缓存。旧索引 v4/v5 里的 QQ 包地址也已修补到哈希文件（旧客户端刷新市场后即可安装）。App 端下载包时会校验 size/sha256，不符则自动换下一个镜像重试。
- **不再兜底回 Rhine 官方市场**：否则我们市场不可达时，新装用户会被回退到上游旧版（含 B 站 1.9.1 的 412/403 问题）；
  若所有 MUSE 镜像都不可达，App 会提示市场读取失败，可重试或在「市场地址」里手动改回 Rhine 官方市场。
- 上游若发布更高版本，构建脚本会自动改用上游包；升级前请对照本目录与审计报告确认修复是否仍需要。
- 每次市场变动：递增 `scripts/build-muse-market.mjs` 的 `INDEX_VERSION`，同步修改
  `core/plugin/src/main/kotlin/com/muse/core/plugin/PluginMarket.kt` 的 `DEFAULT_INDEX_URL` / `MIRROR_INDEX_URLS`，并保留旧索引。
  - 全新安装验证：卸载 App → 安装最新 Release → 首次只有本地音乐 → 市场安装所需插件（得到上表修复版）→ 播放/重装/更新不掉登录；
    验证记录见 `docs/MUSE_RELEASE_AUDIT.md` §19 / §20 / §22。
