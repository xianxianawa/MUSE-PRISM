# MUSE·PRISM 第三方组件与许可证审计（阶段六）

- 审计对象：`a6ce991` 工作树 + `app-release.apk`（64.5 MB）
- 日期：2026-12-30
- 结论：**MIT / Apache-2.0 / BSD 组件的署名义务已满足**；**1 项 LGPL-3.0 静态链接需用户决策**；**1 项流程缺陷已修**（兜底 esbuild 剥 license 注释）。

## 1. 结论摘要

| 类别 | 组件数 | 许可证 | 状态 |
|---|---|---|---|
| Gradle 依赖（APK 内） | 76 个 artifact | Apache-2.0 为主，少量 BSD-2 / MIT | ✅ APK `META-INF/` 自带 LICENSE.txt；`.version` 文件齐全 |
| 内嵌运行时 | nodejs-mobile `libnode.so` 18.20.4 | Node.js License（BSD-2 + MIT 聚合） | ✅ 待在 `THIRD_PARTY_NOTICES.md` 列出 |
| netease 插件 bundle | @neteasecloudmusicapienhanced/api 4.41.1 + axios | MIT | ✅ `legalComments: 'inline'`，bundle 内 52 处 MIT notice |
| netease 插件 bundle | **unblockmusic-utils 0.4.x** | **LGPL-3.0-only** | ⚠️ 静态链接进 plugin.cjs，需决策（§4） |
| qqmusic 插件 bundle | qq-music-api 3.4.0 / ws 7.5 / axios 1.23 / zod | MIT | ✅ |
| kugou 插件 bundle | KuGouMusicApi 1.6.3 源码（`upstream/`）+ axios / crypto-js / qrcode（MIT）、pako（MIT AND Zlib）、node-forge（BSD-3-Clause OR GPL-2.0，取 BSD）、big-integer（Unlicense） | MIT / BSD-3 / Zlib | ✅ `upstream/LICENSE` 随源码；bundle 内 MIT notice；`plugin.json` 声明需按实际 SPDX 修正 |
| msr 插件 | 无依赖，直连 Monster Siren 公开 API | 接口本身非开源 | ✅ 仅调用，不含代码 |
| 运行时下载的第三方插件（bilibili / bodian 等） | 由 Rhine 市场 / 各作者维护 | 各自声明 | ⚠️ 不随本仓库分发；需在 README 与 App 内声明（已有） |
| 设计参考 | ba-frontend-style v3.4.0、bluearchive-logo 生成器 | MIT | ✅ 仅参考规范 / 离线导出，未引入运行时代码 |

## 2. Gradle 依赖（APK 内 76 artifact）

来源：`app-release.apk` 的 `META-INF/*.version` 文件 + `gradle/libs.versions.toml`。

| Group | 组件 | 版本 | 许可证 |
|---|---|---|---|
| androidx.* | compose 1.7.2 / material3 1.3.0 / lifecycle 2.8.6 / navigation 2.8.1 / activity 1.9.2 / room 2.7.2 / datastore 1.1.1 / core 1.13.1 / hilt-navigation 1.2.0 / security-crypto 1.1.0-alpha06 / media 1.7.0 / 其他 | — | Apache-2.0 |
| androidx.media3 | media3-exoplayer / -session / -common | 1.4.1 | Apache-2.0 |
| com.google.dagger | dagger / hilt-android / hilt-core | 2.51.1 | Apache-2.0 |
| org.jetbrains.kotlinx | coroutines-core / -android | 1.8.1 | Apache-2.0 |
| org.jetbrains.kotlinx | kotlinx-serialization-json | 1.7.3 | Apache-2.0 |
| com.squareup.okhttp3 | okhttp / logging-interceptor | 4.12.0 | Apache-2.0 |
| com.squareup.retrofit2 | retrofit / converter-kotlinx-serialization | 2.11.0 | Apache-2.0 |
| io.coil-kt | coil-compose | 2.7.0 | Apache-2.0 |
| org.jetbrains.kotlin | kotlin-stdlib | 2.0.21 | Apache-2.0 |
| com.google.android.material（传递） | material | — | Apache-2.0 |

> Media3 / Coil / OkHttp / Retrofit 的 `.version` 文件未出现在 APK（各库打包方式不同），版本以 `libs.versions.toml` 为准。全部 Apache-2.0，APK `META-INF/` 已保留 `LICENSE.txt`。

## 3. Node 侧组件（随 `.museplugin` 分发）

### 3.1 打包方式与许可证保留

三个有依赖的插件都有 `build.mjs`，esbuild 配置统一为：

```js
legalComments: 'inline',   // 保留 /** @license */ 和 /*! ... */ 注释
banner: { js: '// MUSE <id> plugin — bundles <依赖 + 许可证> ...' },
```

产物 `plugins/<id>/.build/plugin.cjs` 内实测：

| 插件 | bundle 内 MIT notice | LGPL 提及 | Copyright 行 |
|---|---|---|---|
| netease | 52 | 1（banner） | 1 |
| qqmusic | 2 | 0 | 1 |
| kugou | 2 | 0 | 1 |

`scripts/build-plugin.mjs` 的兜底 esbuild（插件无 `buildScript` 时）原为 `legalComments: 'none'`——**已改为 `'inline'`**（`a6ce991` 后续提交）。当前 msr / echo 无依赖不受影响，但市场里的第三方插件若走这条路径会受益。

### 3.2 `plugin.json` 的 `upstream` 声明

各插件 `plugin.json` 的 `upstream[]` 列出直接打包的组件 + 许可证，打包时写进 `manifest.json`。MUSE 的 `build-plugin.mjs` **不生成 sbom**，只在插件目录有 `sbom.cdx.json` 时原样打包（`plugins/README.md` 标为可选）。

**澄清**：模拟器上 kugou 插件目录里的 `sbom.cdx.json`（9 个组件、`licenses` 全空、含 `@rhine/plugin-kugou@2.0.10` / `LyricsKit`）是**早期装过 Rhine 原版 kugou 插件留下的残留**，不是 MUSE 打包产物——MUSE 1.1.1 的 `.museplugin` 里没有这个文件。重新安装会清除。

**现状判断**：没有 sbom 不影响合规（许可证声明靠 bundle 内 notice + `THIRD_PARTY_NOTICES.md` + `plugin.json.upstream`），但若将来要发布到需要 SBOM 的渠道，可用 `pnpm sbom` 或 CycloneDX 工具从 `pnpm-lock.yaml` 生成并回填 `licenses`。

## 4. LGPL-3.0：unblockmusic-utils

**事实**：
- 依赖链：`plugins/netease/package.json` 只直接依赖 `@neteasecloudmusicapienhanced/api@4.41.1`；该包内置替代音源，传递依赖 `@neteasecloudmusicapienhanced/unblockmusic-utils@0.4.6` → `@unblockneteasemusic/server@0.28.0`（**LGPL-3.0**）。`pnpm-lock.yaml` L217 / L234 可查
- bundle 内实测：`plugin.cjs` 含 `unblockmusic` 15 处，确为静态链接
- `plugins/netease/build.mjs` 用 esbuild `bundle: true` 把它**静态链接**进 `plugin.cjs`
- 用途：网易云「替代音源」功能（VIP / 灰色歌曲从其他平台匹配，`plugin.js` L374–399），UI 明确标注「替代音源」（ADR-008）
- **不是 MUSE 直接引入的**：api 4.41.1 把它作为内置功能打包；api 4.42.0 起要求 Node ≥22，与 libnode 18 不兼容，暂无法升级看是否已剥离

**LGPL-3.0 对静态链接的要求**：
1. 提供 library 的源码（或书面获取方式）
2. 允许用户重新链接修改后的 library——静态链接需随附目标文件或提供重新打包手段
3. 保留版权声明、许可证副本

**当前满足情况**：
- ✅ 3：bundle 内保留 LGPL banner；`plugin.json` 声明
- ⚠️ 1：仓库 `plugins/netease/` 有完整源码 + `pnpm-lock.yaml` + `build.mjs`，任何人可 `pnpm install && node scripts/build-plugin.mjs plugins/netease` 重新打包——**这实际上满足了「允许重新链接」**（插件是独立 `.museplugin` 文件，不是 APK 的一部分，用户可自行替换）
- ❌ 2 的严格解读：没有提供 `.o` 目标文件。但因为是独立插件而非链接进 APK，这一条通常不适用

**这是审计待确认项之一（替代音源 LGPL）**。三个选项：

| 选项 | 做法 | 代价 |
|---|---|---|
| A. 保留，补充声明（推荐） | 在 `THIRD_PARTY_NOTICES.md` 和 App「关于」里明确：netease 插件含 LGPL-3.0 组件；源码在仓库 `plugins/netease/`；可用 `build-plugin.mjs` 重新打包替换 | 零功能损失；需用户确认接受 LGPL 解释 |
| B. 拆成独立插件 | 把替代音源拆成 `unblock.museplugin`，用户按需安装 | 功能不变但多一步；LGPL 边界更清晰 |
| C. 移除替代音源 | esbuild `alias` 把 `unblockmusic-utils` 指向空 stub（参考 `kugou/build.mjs` 对 dotenv 的做法），bundle 不含 LGPL 代码 | 灰色歌曲无法播放；ADR-008 功能回退；但**零 LGPL 包袱** |

## 5. 第三方插件分发（2026-12-30 更新：自建市场，在线音源按需安装）

- **Rhine 插件市场镜像 / 修复版（`market/packages/`，全部 MIT）**：v0.2.1 起为 msr 1.0.1 / netease 2.1.10 / qq 2.1.1 / kugou 2.1.2 / bodian 0.1.9 / bilibili 1.9.4 / rymusic 0.5.4。来源 [Rhine-Music-Database/Rhine-Plugin-Market](https://github.com/Rhine-Music-Database/Rhine-Plugin-Market)（MIT）及各插件上游源码，由 `scripts/build-muse-market.mjs` 逐个文件按 manifest 的 sha256/size 校验后重新打包；包内 `LICENSE` / `THIRD-PARTY-NOTICES.md` / `sbom.cdx.json` / `COPYING*` 保留，版权归各作者。App 默认市场指向本仓库 `market/index-v6.json`（gcore/testingcf/fastly jsDelivr 为主、GitHub raw 为备；不再自动兜底 Rhine 官方旧版市场）；v0.2.3 起包文件名带内容哈希避免 CDN 旧缓存；市场里也保留插件 `license` 字段展示。
- **PRISM 修改版插件（`market-overrides/`，六个，全部仍以 MIT 分发并保留原 LICENSE）**：msr 1.0.1、netease 2.1.10、qq 2.1.1、kugou 2.1.2、bodian 0.1.9、bilibili 1.9.4；包 SHA-256 与逐项改动见 `THIRD_PARTY_NOTICES.md`、`market-overrides/README.md`、`docs/plugin-audit/REPORT-kugou-bodian-msr.md`、`REPORT-netease-qq.md`。`bilibili 1.9.4` 另含 2026 playurl 风控参数、412 回退旧端点、Cookie 去重、新 CDN 放行并优先 bilivideo、发现页「最新音乐」以及分 P 视频展开 / 按 P 播放；`rhine-compat` 适配层（PRISM 自身代码）补齐凭据映射与 `addToPlaylist`/`createPlaylist`/`likedState`。
- **不随 APK 内置，全部按需安装**（v0.1.2 起）：App 首次安装只有本地音乐；用户在「音乐设置 → 音乐来源 → 第三方平台插件 / 插件市场」里选择安装才会下载 `.museplugin` 到应用私有目录（Android 市场可见 6 个：bilibili / bodian / qq / netease / kugou / msr；rymusic 仅桌面平台自动隐藏）。
- **PRISM 自身插件**：塞壬唱片 `plugins/msr` 1.0.1 由 `scripts/build-muse-market.mjs` 打进 `market/packages/` 上架；旧版 `plugins/netease`（2.0.0）、`plugins/kugou`（1.1.1）、`plugins/qqmusic`（1.1.0）源码保留在仓库作参考，**不再随包内置、也不再上架市场**（网易云 / 酷狗 / QQ 音乐统一使用修复版 2.1.10 / 2.1.2 / 2.1.1）。
- **Monster Siren API**：公开无鉴权接口，msr 插件只调用不含代码。
- **各音乐平台**：通过非官方接口访问，README「关于第三方音源」已声明风险与 ToS 提示。

## 6. 品牌与视觉参考

| 参考 | 用途 | 许可证 | 合规 |
|---|---|---|---|
| [Tommhy0/ba-frontend-style](https://github.com/Tommhy0/ba-frontend-style) v3.4.0 | 蔚蓝档案风格设计规范（色板 / 间距 / 组件形态） | MIT | ✅ 按规范用 Compose 重新实现，未引入 CSS/JS |
| [nulla2011/bluearchive-logo](https://github.com/nulla2011/bluearchive-logo) | 「MUSE」光环标题生成器算法，离线导出 PNG | MIT | ✅ 生成物使用，算法未进仓库 |
| Blue Archive（Nexon / Nat Games） | 视觉灵感来源 | 商标 / 版权归原方 | ⚠️ README 已声明「无关联、个人学习用途」；**不分发、不上架**是关键前提。若将来公开发布仓库，建议在 README 顶部加更醒目的免责声明 |

### 6.1 歌词体验参考（用户指定，2026-12-30）

| 参考 | 许可证 | 用途 | 合规 |
|---|---|---|---|
| [ddddxxx/LyricsX](https://github.com/ddddxxx/LyricsX) | **MPL-2.0**（文件级 copyleft） | 逐字时间标签、点行跳转、歌词自动匹配 / 偏移的交互参考 | ✅ macOS Swift 项目，与 Android Kotlin 无可直接复用的源码；**仅参考交互与格式思路**，本仓库未拷贝其代码 |
| [Yudaotor/lyrimuse](https://github.com/Yudaotor/lyrimuse) | **GPL-3.0** | 逐词高亮、当前行 / 下一行、翻译、逐字扫光的交互参考 | ✅ **GPL-3.0 与本项目 MIT 不兼容，未拷贝任何源码**（否则整个项目须改为 GPL-3.0）。只参考「逐词高亮 + 逐行扫光」交互，自写 `KaraokeLine` / `rememberSmoothPosition`（`core/lyrics/.../LyricsRenderer.kt`） |

> 说明：两库均为 macOS 应用（Swift / Go），不存在可直接搬进 Android 工程的 Kotlin 代码；用户授权「能用的源码可以直接拿来用」后复核了许可证——Lyrimuse 为 GPL-3.0（强传染，直接拷贝会迫使 MUSE·PRISM 整体改为 GPL-3.0，与已定的 MIT 冲突），LyricsX 为 MPL-2.0（文件级 copyleft，需对复用文件保留 MPL 声明）。因此最终**零代码拷贝**，仅借鉴功能设计并用 Kotlin 重新实现。

## 7. 待办

- [ ] **用户决策**：unblockmusic-utils LGPL 处理方案（§4 A/B/C）
- [x] **用户决策**：项目主许可证 → **MIT**（2026-12-30 确认），`LICENSE` 已添加，版权人 MUSE·PRISM Contributors
- [ ] 设备上旧版插件残留文件（`KuGouMusicApi-LICENSE` / `LyricsKit-LICENSE` / `sbom.cdx.json`）——重新安装 1.1.1 完整包即可清除，不影响发布物
- [x] `build-plugin.mjs` 兜底 esbuild `legalComments: 'none'` → `'inline'`（本次已改）
- [x] `kugou/plugin.json` 的 node-forge / pako 许可证改为精确 SPDX（本次已改）
- [ ] 插件详情弹窗：确认 `license` 字段对市场插件可见
