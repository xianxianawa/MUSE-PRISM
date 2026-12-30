# MUSE 插件审计候选包（kugou / bodian / msr / netease / qq）

审计与验证记录见 `../REPORT-kugou-bodian-msr.md`、`../REPORT-netease-qq.md`；补丁见 `../patches/` 与本目录；离线与联网验证见 `../tests/`、`../tools/`、`../probes/`。

## 网易云 / QQ 候选（详见 `README-netease-qq.md` 与 `../REPORT-netease-qq.md`）

| 包 | 基线 | 候选 | 大小 | SHA-256 |
|---|---|---|---:|---|
| `netease-2.1.10.museplugin` | 2.1.9 | 2.1.10 | 3,198,253 | `e7a9cedf0db2caded5f538e9ede3408e82f4aa4bfb524d93a5aac2eef63df277` |
| `qq-2.1.1.museplugin` | 2.1.0 | 2.1.1 | 715,349 | `365faad8f2d095a7445e2d3a3e1757f91703a151e9ac5f03c5cc8b213687b881` |

- 网易云 2.1.10：QR 轮询 `result.cookie` ReferenceError；HTTP 429/401/403 不再吞成 502；301/401→AUTH_EXPIRED、429/405/-352/-460/-462→RATE_LIMITED；`/playlist/detail` 1000 首上限按 trackIds 补齐到 2000 首（实测 1162 首歌单恢复尾部 162 首）。
- QQ 2.1.1：关闭内嵌 `0.0.0.0:3200` 固定监听（占端口崩溃 + 局域网暴露）；公开歌单/专辑 detail 标题/作者/封面；manifest 补 `*.tc.qq.com` 与封面域 `music-file.y.qq.com`/`*.y.qq.com`。
- 离线：`node ../tools/verify-offline.cjs` → 22/22 PASS；端口回归 `node ../tools/verify-qq-port.cjs` → PASS。补丁：`netease-2.1.10-*.patch`、`qq-2.1.1-*.patch`。
- 集成：把本目录两个 `.museplugin` 一起复制到 `market-overrides/` 后跑 `build-muse-market.mjs`；详情与真机回归见 `README-netease-qq.md`。

| 包 | 基线 | 候选 | 大小 | SHA-256 |
|---|---|---|---:|---|
| `kugou-2.1.2.museplugin` | 2.1.1 | 2.1.2 | 317,015 | `1228ea1f5c22bc1fe86a7eb17c2a9aba2bc5e57aa9dcca72d751a0e5cd10998a` |
| `bodian-0.1.9.museplugin` | 0.1.8 | 0.1.9 | 30,120 | `6990ea7df260d4ec61a414e04ad2d3fae9ff238ba23eb2f8086f5dbe9089cabe` |
| `msr-1.0.1.museplugin` | 1.0.0（市场包） | 1.0.1 | 6,918 | `3be53059b4c40c1851b629cfdbc77992ce6a21010e43180ab34d339114042b70` |

入口与全部 files[] 的校验值见 `SHA256SUMS.txt`；包内 manifest 的 `entry.sha256/size`、`files[].sha256/size` 已同步，
并用 `../_work/verify-candidates.py` 按 `PluginPackageInstaller` 的规则做过离线校验（`../tests/results/verify-candidates.log`）。

## 集成（由 Lead 在仓库中执行；本任务未修改 market/、market-overrides/、app/、core/、scripts/）

1. 把三个 `.museplugin` 复制到 `market-overrides/`。
2. 应用 `../patches/rhine-compat-kugou-credentials.patch` 到 `scripts/rhine-compat.src.cjs`（根目录 `git apply`），
   然后运行 `node scripts/build-rhine-compat.mjs` 重新生成 `app/src/main/assets/nodejs/rhine-compat.cjs`。
   - 这是酷狗凭据键错位的根因修复；即使不集成插件候选，也必须打这个补丁。
   - 插件候选 2.1.2 自带向后兼容读取（`__kugouCredentials` / `secretState().kugouCredentials`），
     两者都上更稳（应对未来上游刷新包）。
3. 运行 `node scripts/build-muse-market.mjs`（国内网络按脚本注释设代理）。构建日志应出现：
   `[MUSE 修复] kugou 2.1.2 …`、`[MUSE 修复] bodian 0.1.9 …`、`[MUSE 修复] msr 1.0.1 …`
   （`msr` 会覆盖 `build-plugins/msr-1.0.0.museplugin`，因为版本 1.0.1 > 1.0.0）。
4. 建议同时把 `scripts/build-muse-market.mjs` 的 `INDEX_VERSION` 3 → 4，并同步改
   `core/plugin/src/main/kotlin/com/muse/core/plugin/PluginMarket.kt` 的 `DEFAULT_INDEX_URL` / `MIRROR_INDEX_URLS`
   （否则 jsDelivr 上的 `index-v3.json` 旧缓存可能让市场短时间仍展示旧版本）。
5. 校验：`market/index-v3.json` 中 kugou=2.1.2 / bodian=0.1.9 / msr=1.0.1，且对应 `package.sha256/size` 与上表一致；
   `market/plugins/<id>/manifest.json` 与包内 manifest 一致。
6. 真机回归：酷狗扫码登录一次 → 杀进程重启 / 重装 / 禁用再启用后仍显示已登录，且 VIP 歌可播；
   波点 VIP 歌提示「VIP 会员」且不再出现“可改用试听”；塞壬发现页「全部专辑」分页加载。

注意：`PluginMarket.MIRROR_INDEX_URLS` 最后一个候选是 Rhine 官方市场索引；若主市场全部不可达而回退到它，
**新安装**用户会拿到 Rhine 上游的旧版本（已安装的 2.1.2/0.1.9/1.0.1 不会降级）。这是可用性 vs 修复覆盖的取舍，需 Lead 决策。
