# Third-Party Notices

PRISM（原 MUSE·PRISM）包含以下第三方组件。版权归各自作者所有，按其原始许可证使用。本文件按许可证类型分组列出；完整许可证文本见各组件上游仓库。

> 本文件由 `docs/MUSE_THIRD_PARTY_AUDIT.md` 驱动。修改依赖时请同步更新两处。

---

## Apache License 2.0

以下组件按 Apache License 2.0 提供。许可证全文：https://www.apache.org/licenses/LICENSE-2.0

APK 的 `META-INF/` 内保留了各 AndroidX 组件的 `LICENSE.txt`。

- **AndroidX Jetpack**（Android Open Source Project）
  - `androidx.compose.*` 1.7.2（ui / foundation / animation / material3 1.3.0 / material-icons）
  - `androidx.lifecycle.*` 2.8.6、`androidx.navigation.*` 2.8.1、`androidx.activity.*` 1.9.2
  - `androidx.room.*` 2.7.2、`androidx.datastore.*` 1.1.1、`androidx.core.*` 1.13.1
  - `androidx.media3.*` 1.4.1（exoplayer / session / common）
  - `androidx.security.crypto` 1.1.0-alpha06、`androidx.hilt.navigation.compose` 1.2.0
  - 其他 AndroidX 传递依赖（appcompat / fragment / customview / profileinstaller / sqlite / startup / tracing / vectordrawable / exifinterface / emoji2 / interpolator / loader / media / savedstate / viewpager / graphics-path / autofill / arch.core / annotation）
- **Dagger / Hilt** 2.51.1 — Google LLC
- **Kotlin Standard Library** 2.0.21、**kotlinx.coroutines** 1.8.1、**kotlinx.serialization** 1.7.3 — JetBrains s.r.o.
- **OkHttp** 4.12.0、**Retrofit** 2.11.0 — Square, Inc.
- **Coil** 2.7.0 — Coil Contributors

---

## MIT License

以下组件按 MIT License 提供。许可证全文：https://opensource.org/licenses/MIT

```
Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
associated documentation files (the "Software"), to deal in the Software without restriction,
including without limitation the rights to use, copy, modify, merge, publish, distribute,
sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or
substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT
NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
```

### 网易云音乐插件 `netease`（2.0.0）

- **@neteasecloudmusicapienhanced/api** 4.41.1 — NeteaseCloudMusicApiEnhanced（原作者 Binaryify）。`plugin.cjs` 内保留各 MIT notice。
- **axios** 1.23.0 — Matt Zabriskie

### QQ 音乐插件 `qqmusic`（1.1.0，旧版：源码保留，不再随 APK 内置/上架；QQ 音乐统一使用 Rhine 的 `qq` 2.1.0，声明见包内 LICENSE）

- **@yakult-green-tea/qq-music-api** 3.4.0 — Rain120 / yakult-green-tea（原作者 jsososo）
- **axios** 1.23.0、**ws** 7.5.x、**zod** — MIT

### 酷狗音乐插件 `kugou`（1.1.1）

- **KuGouMusicApi** 1.6.3 — Copyright (c) 2023 MakcRe。源码内嵌于 `plugins/kugou/upstream/`，`LICENSE` 随附。
- **axios** 1.23.0、**crypto-js** 4.2.0（Jeff Mott）、**qrcode** 1.5.4（Ryan Day）— MIT
- **pako** 2.2.0 — Copyright (c) 2014-2017 Vitaly Puzrin, Andrey Tupitsin. **MIT AND Zlib**（双重许可）
- **big-integer** 1.6.52 — Peter Olson. **Unlicense**（公共领域）
- **node-forge** 1.5.0 — Digital Bazaar, Inc. **BSD-3-Clause OR GPL-2.0**，本项目按 BSD-3-Clause 使用：

  ```
  Copyright (c) 2010 Digital Bazaar, Inc.  All rights reserved.

  Redistribution and use in source and binary forms, with or without modification, are permitted
  provided that the following conditions are met:

  1. Redistributions of source code must retain the above copyright notice, this list of conditions
     and the following disclaimer.
  2. Redistributions in binary form must reproduce the above copyright notice, this list of
     conditions and the following disclaimer in the documentation and/or other materials provided
     with the distribution.
  3. Neither the name of Digital Bazaar, Inc. nor the names of its contributors may be used to
     endorse or promote products derived from this software without specific prior written permission.

  THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND ANY EXPRESS OR
  IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND
  FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR
  CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
  DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE,
  DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY,
  WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY
  WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
  ```

### 设计参考（未引入运行时代码）

- **ba-frontend-style** v3.4.0 — Tommhy0。蔚蓝档案风格设计规范，按规范用 Jetpack Compose 重新实现。
- **bluearchive-logo** — nulla2011。「MUSE」光环标题生成器算法，离线导出 PNG。

---

## LGPL-3.0-only

### 网易云音乐插件 `netease`：「替代音源」功能

- **@unblockneteasemusic/server** 0.28.0 — UnblockNeteaseMusic Contributors
- 经 `@neteasecloudmusicapienhanced/unblockmusic-utils` 0.4.6 传递引入，由 `@neteasecloudmusicapienhanced/api` 4.41.1 内置

**LGPL-3.0 合规说明**：
- 本组件以**独立 `.museplugin` 插件**形式分发与按需安装：插件不随 APK 内置，用户通过插件市场（本仓库 `market/`）或本地导入安装到应用私有插件目录，可随时替换 / 卸载，无需修改 APK；市场里的 `netease 2.1.10` 包内保留 `UnblockNeteaseMusic-COPYING*` 等声明，PRISM 旧版 `plugins/netease` 源码与构建脚本也在本仓库可自行打包
- 插件完整源码、`pnpm-lock.yaml` 与 `build.mjs` 均在本仓库 `plugins/netease/`，任何人可执行 `pnpm install && node scripts/build-plugin.mjs plugins/netease` 重新打包，以满足 LGPL 对「允许重新链接修改后版本」的要求
- `plugin.cjs` 内保留了 LGPL banner 与版权声明
- 许可证全文：https://www.gnu.org/licenses/lgpl-3.0.html

---

## Rhine 插件市场镜像（`market/packages/`，MIT）

App 默认插件市场（本仓库 `market/`）镜像了 [Rhine-Music-Database/Rhine-Plugin-Market](https://github.com/Rhine-Music-Database/Rhine-Plugin-Market) 的以下 MIT 插件（`scripts/build-muse-market.mjs` 按 manifest 的 sha256/size 逐文件校验后重新打包，包内原始 `LICENSE` / `THIRD-PARTY-NOTICES.md` / `sbom.cdx.json` / `COPYING*` 声明文件均保留，版权归各作者）。**插件不随 APK 内置**，由用户在插件市场按需安装：

| 插件包 | 版本 | 发布者（manifest） | 许可证 |
|---|---|---|---|
| `msr` | 1.0.1（PRISM 官方） | PRISM | MIT |
| `netease` | 2.1.10（PRISM 修复版） | Rhine Lab | MIT（含 LGPL-3.0 的 UnblockNeteaseMusic 声明，随包保留） |
| `qq` | 2.1.1（PRISM 修复版） | Qoder local | MIT |
| `kugou` | 2.1.2（PRISM 修复版） | Rhine Lab | MIT（含 KuGouMusicApi 声明，随包保留） |
| `bodian` | 0.1.9（PRISM 修复版） | Rhine Lab | MIT |
| `bilibili` | 1.9.4（PRISM 修复版） | Qoder local | MIT |
| `rymusic` | 0.5.4 | Rhine Lab | MIT |

MIT 许可证全文：https://opensource.org/licenses/MIT

PRISM 修复版插件（独立 `.museplugin`，源码补丁与说明见 `market-overrides/` 与 `docs/plugin-audit/`，均保留原 `LICENSE` 且仍以 MIT 分发）：

| 包 | 大小 | SHA-256 |
|---|---:|---|
| `bilibili-1.9.4.museplugin` | 35,847 | `35205d565df1c211b9ba23abce6d0090454857740710adfcd6813f1215fd458a` |
| `kugou-2.1.2.museplugin` | 317,015 | `1228ea1f5c22bc1fe86a7eb17c2a9aba2bc5e57aa9dcca72d751a0e5cd10998a` |
| `bodian-0.1.9.museplugin` | 30,120 | `6990ea7df260d4ec61a414e04ad2d3fae9ff238ba23eb2f8086f5dbe9089cabe` |
| `msr-1.0.1.museplugin` | 6,918 | `3be53059b4c40c1851b629cfdbc77992ce6a21010e43180ab34d339114042b70` |
| `netease-2.1.10.museplugin` | 3,198,253 | `e7a9cedf0db2caded5f538e9ede3408e82f4aa4bfb524d93a5aac2eef63df277` |
| `qq-2.1.1.museplugin` | 715,349 | `365faad8f2d095a7445e2d3a3e1757f91703a151e9ac5f03c5cc8b213687b881` |

`bilibili 1.9.4` 基于上游 `bilibili 1.9.1`（MIT，版权归原作者），合并上游 PR #22（本地代理跟随 CDN 重定向），并补齐 2026 `playurl` 风控参数、412 回退旧接口、Cookie 去重、放行新 CDN 域名并优先使用备用地址、发现页「最新音乐」，以及**分 P 视频**（收藏夹 / 我喜欢的音乐把多 P 视频展开为 P1..Pn 并按所选 P 的 cid 播放）；`kugou 2.1.2` 修多 CDN 主备 / 代理 token / 限流映射；`bodian 0.1.9` 修 VIP 无权限重试放大；`msr 1.0.1` 同步源码分页/缓存；`netease 2.1.10` 修二维码轮询与 429/401 错误映射、超大歌单补齐；`qq 2.1.1` 停用内嵌 3200 监听并修歌单元数据。另 `rhine-compat` 补齐 `credentials.inject`/`responseSecrets` 映射与 `addToPlaylist`/`createPlaylist`/`likedState` 等适配（PRISM 自身代码，MIT）。

---

## Node.js License（BSD-2-Clause + MIT 聚合）

- **Node.js** 18.20.4，以 nodejs-mobile 预编译 `libnode.so` 形式内嵌 — Node.js Contributors

  ```
  Copyright Node.js contributors. All rights reserved.

  Redistribution and use in source and binary forms, with or without modification, are permitted
  provided that the following conditions are met:

  1. Redistributions of source code must retain the above copyright notice, this list of conditions
     and the following disclaimer.
  2. Redistributions in binary form must reproduce the above copyright notice, this list of
     conditions and the following disclaimer in the documentation and/or other materials provided
     with the distribution.

  THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND ANY EXPRESS OR
  IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND
  FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR
  CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
  DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE,
  DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY,
  WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY
  WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
  ```

  Node.js 还包含若干第三方组件（V8、libuv、OpenSSL、zlib、c-ares 等），完整清单见 Node.js 发行版 `LICENSE` 文件：https://github.com/nodejs/node/blob/v18.20.4/LICENSE

---

## 不随本仓库分发的第三方组件

- **Rhine 插件市场的插件**（哔哩哔哩音乐、波点音乐等）：由各作者维护，运行时从市场下载安装，许可证以插件 `manifest.json` 的 `license` 字段为准。
- **各音乐平台**（网易云音乐、QQ 音乐、酷狗音乐、塞壬唱片）：MUSE 通过其公开或非官方接口访问，不含平台方代码。各平台名称与商标归其所有者。
- **Blue Archive**：蔚蓝档案风格视觉的灵感来源，商标与版权归 Nexon Games / Nat Games。MUSE 为个人学习项目，与其无关联。
