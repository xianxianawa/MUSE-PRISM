# 网易云 / QQ 候选包（netease 2.1.10 / qq 2.1.1）

审计报告：`../REPORT-netease-qq.md`；离线/联网验证：`../tools/verify-offline.cjs`、`../tools/verify-qq-port.cjs`、`../probes/`。

| 包 | 基线 | 候选 | 大小 | SHA-256 | entry |
|---|---|---|---:|---|---|
| `netease-2.1.10.museplugin` | 2.1.9 | 2.1.10 | 3,198,253 | `e7a9cedf0db2caded5f538e9ede3408e82f4aa4bfb524d93a5aac2eef63df277` | `dbac9c4127def8127e0434f6b8e65cafb52e9e5bdd5a4dcfc119f08a62405365`（12,576,558 B） |
| `qq-2.1.1.museplugin` | 2.1.0 | 2.1.1 | 715,349 | `365faad8f2d095a7445e2d3a3e1757f91703a151e9ac5f03c5cc8b213687b881` | `e1f933e7ccc40e68733d22b32d68bba6ba6c65a2cb1f0ad43d895b81da10b7f4`（3,761,426 B） |

补丁：`netease-2.1.10-plugin.patch`、`netease-2.1.10-manifest.patch`、`qq-2.1.1-plugin.patch`、`qq-2.1.1-manifest.patch`。

## 修改摘要
- **netease 2.1.10**
  1. `login_qr_check` catch 的 `cookie: result.cookie`（ReferenceError）→ `(error && error.cookie) || []`。原包网络抖动时轮询直接报 `503 result is not defined` 并中断登录页轮询。
  2. `request.js` 保留 HTTP 状态/响应体与 `Retry-After`：HTTP 429/401/403 不再一律变 502。
  3. `API.request`：301/401 标记 `authExpired`；429/405/-352/-460/-462 归为 `code=429`（compat 会映射 RATE_LIMITED；消息保留原始码）。
  4. `detail`：网易云 `/playlist/detail` 只返回前 1000 首 tracks 时，用 `trackIds` 差额按 200 首/批调 `/song/detail` 补齐，上限 2000 首。实测 1162 首歌单 p21/p23/p24 可正常加载（此前为空且 more=false），244 首歌单行为不变（0 额外请求）。
- **qq 2.1.1**
  1. 禁用内嵌 qq-music-api 在 `0.0.0.0:3200` 的 `app.listen`（transport 自带 `127.0.0.1:临时端口`）。修复占端口时 uncaught EADDRINUSE 杀共享 Node worker，以及局域网暴露 API。
  2. `playlist.cjs` 的 `readPublicPlaylistDetail`（实际生效实现；`QQAPI.detail` 里的公开分支是死代码）带回 `dissname/nickname/logo`；`QQAPI.detail` 专辑带回 `name/singername/封面`。直接 `getPlaylist` 不再显示“未知歌单”。
  3. manifest：`media.hosts` 增 `*.tc.qq.com`（实测游客 URL 主机 `aqqmusic.tc.qq.com`），`coverHosts` 增 `music-file.y.qq.com`、`*.y.qq.com`（实测 QQ 歌单封面域）。MUSE 当前不校验 mediaHosts，属预防性白名单对齐。

## 离线验证
`node tools/verify-offline.cjs` → **22/22 PASS**（不访问外网）：
- 原包 QR 异常 → `503：result is not defined`；候选 → `expired`。
- HTTP 429/401/403：原包全 502；候选 429(+retryAfterMs)/401(authExpired)/403。
- 业务码：301/401→authExpired；-460/429/-352/405/-462→429。
- 244/1100/2500 首：244 不变；1100→1100（1 批 100）；2500→2000（5 批×200）。
- QQ 歌单/专辑标题、manifest/entry/域名检查。
- `node tools/verify-qq-port.cjs`：占用 3200 时原包 exit=1 + EADDRINUSE/unhandled；候选 exit=0、无 3200 监听（PASS）。

## 集成（Lead）
1. 复制两个 `.museplugin` 到 `market-overrides/`。
2. 跑 `node scripts/build-muse-market.mjs`；确认 `[MUSE 修复] netease 2.1.10` / `[MUSE 修复] qq 2.1.1`，并核对 `market/index-v3.json`（或 v4）、`market/plugins/{netease,qq}/manifest.json` 的 version/sha256/size。
3. 建议 `INDEX_VERSION` 3→4 并同步 `PluginMarket.DEFAULT_INDEX_URL`/`MIRROR_INDEX_URLS`（防 jsDelivr 旧缓存）；旧 index 保留。
4. 真机回归：未登录网易云搜索/播放/歌词、登录后 liked/playlists、>1000 首歌单翻到第 21 页；QQ 搜索/歌单/播放、杀进程与重装后仍登录。
