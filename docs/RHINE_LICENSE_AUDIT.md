# Rhine 许可证审计

> 研究日期：2026-12-29。基于远程仓库当前 `main` 分支的 LICENSE / NOTICE / README / Plugin Market README。
> 原则：开源代码许可 ≠ 音乐版权授权。可以研究技术思想并重新实现，不得复制未经授权的源码、模型、图片、音频和品牌资产。

## 1. 主仓库

| 项目 | 结果 |
| --- | --- |
| 文件 | `LICENSE`（1119 字节） |
| 许可证 | **标准 MIT License** |
| 版权人 | `Copyright (c) 2026 LBEILC` + `Copyright (c) 2026 MikeQu223, Aibeto and tangjiewei0336` |
| GitHub 识别 | `spdx_id: MIT` |
| **MITNC-1.0** | **主仓库 LICENSE 中未出现**。规范提到的 MITNC-1.0 可能源于对第三方内容条款的概括，或历史版本。当前主仓库为纯 MIT。 |

README §声明与许可明确："本项目的 MIT 许可不代替第三方内容的授权"；"《明日方舟》、莱茵生命及其名称、标志与原作视觉设计的相关权利归各自权利人所有"。

## 2. Android（Flutter）仓库

| 项目 | 结果 |
| --- | --- |
| LICENSE | 与主仓库**逐字相同**的标准 MIT |
| NOTICE | 存在，列出第三方资源（见 §5） |
| GitHub 识别 | `NOASSERTION`（GitHub 无法自动识别，但文件内容是 MIT） |

## 3. 插件市场仓库（`Rhine-Plugin-Market`）

| 项目 | 结果 |
| --- | --- |
| LICENSE | 仓库自维护代码与文档 MIT |
| NOTICES.md | 汇总第三方组件、许可边界与免责声明 |
| GitHub 识别 | `NOASSERTION` |
| 每个插件目录 | 独立 `LICENSE`、`THIRD-PARTY-NOTICES.md`、`sbom.cdx.json`（CycloneDX SBOM） |

**值得借鉴的做法**：每插件独立 SBOM + 第三方声明，这是供应链合规的良好实践。

## 4. 第三方依赖许可证（按风险分级）

### 4.1 低风险（宽松许可，可参考实现思路）

| 组件 | 许可 | 用途 | MUSE 处理 |
| --- | --- | --- | --- |
| Qt 6 | LGPLv3 | 主框架 | 不使用 |
| Three.js（锁定 0.183.2） | MIT | 着色器公式参考（ACES/GGX 等） | 不使用 |
| `@kitlangton/rolling-number` 0.4.1 | MIT | 运动曲线算法 | 可参考思想 |
| `NeteaseCloudMusicApiEnhanced/api-enhanced` | MIT（代码） | 网易云接入 | **代码 MIT 不代表调用合法**，见 §6 |
| `qier222/YesPlayMusic` | MIT（代码） | 网易云登录/用户请求脚本 | 同上 |
| `yakult-green-tea/qq-music-api` | MIT（代码） | QQ 音乐接入 | 同上 |
| `MakcRe/KuGouMusicApi` | MIT（代码） | 酷狗接入 | 同上 |
| `amqsy/mygo-music-bodian` | MIT（代码） | 波点音乐接入参考 | 同上 |
| `LengxiQwQ/playlistout` | — | iOS 歌单链接解析服务 | 不使用 |

### 4.2 中风险（弱著佐设，需单独审查）

| 组件 | 许可 | 用途 | MUSE 处理 |
| --- | --- | --- | --- |
| `LyricsKit` 改编 `lyrics-format.cjs` | **MPL-2.0** | LRC/YRC/KRC 格式解析 | MPL-2.0 是文件级著佐设：若 MUSE 复制该文件需以 MPL-2.0 开源该文件。**建议自行实现 LRC 解析**（逻辑简单），YRC/KRC 如需则单独评估 |
| `@unblockneteasemusic/server` | **LGPL-3.0-only** | 网易云插件"可选替代音源匹配" | **禁止使用**：功能本身是绕过限制，违反规范第十四章第 3 条 |

### 4.3 高风险（资源与品牌）

| 资源 | 来源 | 许可状况 | MUSE 处理 |
| --- | --- | --- | --- |
| **MiSans 字体** | 小米 | NOTICE 指出需核对 `licenses/MiSans-license.pdf` | **不随 MUSE 分发**；Android 系统字体即可 |
| **Novecento 字体** | 商业 Webfont | NOTICE 明确："网页字体授权不能被视为桌面应用分发授权" | **不使用** |
| 明日方舟 / 莱茵生命 美术、模型、UI 设计 | 鹰角 | **非官方衍生作品，MIT 不覆盖** | **禁止复制**（规范第二章第 7 条、第十四章第 14 条） |
| `LBEILC/RhineLabUI` 界面、模型、场景 | LBEILC | "版权声明随项目保留" | **禁止复制** |
| 3D 唱片盒模型 | 仓库内 | 不明 | 不使用 |

## 5. 插件 SDK 许可证

`MusicBridge/plugins/sdk/`（`port.d.ts`、`manifest.schema.json`、校验器）位于主仓库内，**随主仓库 MIT**。

**MUSE 可以**：研究接口设计思想（`ProviderAdapter` 的 operation 划分、`Capabilities` 字段、`LyricsDocument` 结构）并在 Kotlin 中重新设计。
**MUSE 不可以**：逐字翻译 `port.d.ts` 为 Kotlin 并保留 MIT 版权声明以外的内容 —— 实际上 MIT 允许这样做，只需保留声明；但 MUSE 规范要求"原创设计"，因此应**借鉴思想而非翻译**。

## 6. 代码许可 ≠ 行为合规（核心风险）

这是本次审计最重要的结论：

> 网易云 / QQ 音乐 / 酷狗 / 波点 的接入代码本身是 MIT 的，**但它们调用的 API 是对官方客户端的逆向**，未经平台授权。代码的开源许可与"使用这些代码去调用平台接口是否合法"是两个独立问题。

对照 MUSE 规范第十四章：

| 规范条款 | Rhine 现状 | MUSE 结论 |
| --- | --- | --- |
| 2. 不得未经授权中转、转码、缓存和分发商业音乐 | v2.0.0 新增"音频本地缓存"，缓存的是第三方平台商业音乐 | **D** |
| 3. 不得绕过第三方平台会员、地区和播放限制 | 网易云插件集成 `@unblockneteasemusic/server` | **D，禁止** |
| 4. 不得将非官方接口返回的音频 URL 直接认定为合法播放授权 | 全部第三方插件的 `PlaybackSource.url` 来自逆向 API | **D** |
| 8. 开放授权音乐逐首确认许可 | 塞壬唱片是鹰角官方公开内容 | **B**，可参考其接入方式 |
| 9. 第三方平台接口按官方政策和授权范围使用 | 未遵守 | **D** |

## 7. 对 MUSE 的许可决策建议

> **修订 2026-12-29**：用户决定接入逆向 API（ADR-008）。以下建议区分"仍然适用"和"因用户决定而改变"。

### 7.1 仍然适用

1. **MUSE 代码许可**：建议 MIT 或 Apache-2.0。
2. **字体**：使用 Android 系统字体（思源黑体/Roboto），不随包分发商业字体。
3. **图标**：使用 Material Symbols（Apache-2.0）或自绘。
4. **LRC 解析**：自行实现，不复制 MPL-2.0 的 `lyrics-format.cjs`。
5. **Provider 接口**：参考 `port.d.ts` 的**思想**，用 Kotlin 重新设计，不逐字翻译。
6. **品牌资产**：MUSE · PRISM 全部原创，不使用任何明日方舟/莱茵生命元素。
7. **`nodejs-mobile`**：MIT，可嵌入。

### 7.2 因用户决定而改变的合规状态（必须如实记录）

| 项目 | Rhine 现状 | MUSE 现状（ADR-008 后） | 合规含义 |
| --- | --- | --- | --- |
| 网易云 / QQ / 酷狗接入 | 逆向 API（代码 MIT） | **同样使用逆向 API** | 代码 MIT 允许使用；**调用行为**未经平台授权，用户已知情接受 |
| `@unblockneteasemusic/server` | LGPL-3.0，解除灰色限制 | **集成**（用户要求） | LGPL-3.0 要求：以库形式引用并保留许可声明即可，**不要求**整个 APP 开源；但功能本身是绕过限制 |
| 音频本地缓存（v2.0.0） | 缓存第三方商业音乐 | MUSE 规范第十二章第 4 条仍写"不允许缓存未经授权的商业音频流" | **建议**：对逆向 Provider 的播放**禁用**磁盘缓存，只对 Local / Jamendo / 塞壬 启用 |
| 分发 | GitHub Releases | **仅个人使用，不分发** | 避免传播侵权内容 |

### 7.3 MUSE 的合规底线（建议写进 README）

1. 不将 MUSE APK 上传到任何应用商店或公开下载站。
2. 不内置任何人的 Cookie / Token；登录凭据只存用户本机。
3. 不缓存逆向 Provider 的商业音频流（见上表）。
4. 对 UnblockNeteaseMusic 命中的曲目，UI 明确显示"替代音源"，让用户知道播放的不是原平台资源。
5. 保留所有第三方依赖的 LICENSE / NOTICE（`nodejs-mobile` MIT、各逆向 API 项目的 MIT、`@unblockneteasemusic/server` LGPL-3.0、esbuild MIT）。
