# MUSE · PRISM

**Your Music. Your Space.**

MUSE 是一款以多音源整合为核心、采用蔚蓝档案（Blue Archive）风格视觉语言、统一音乐资料库和沉浸式播放器的 Android 音乐平台。
核心播放器名为 **PRISM（棱镜）**——棱镜将一束光分解为光谱，象征音乐经由不同音源呈现出的丰富层次。

> 项目仍处于早期开发阶段。当前里程碑进度见 `docs/MUSE_DEVELOPMENT_PLAN.md`。
> 视觉规范见 `docs/MUSE_BA_DESIGN_SYSTEM.md`（浅蓝网格底 + 白卡青边 + 藏青文字 + 青蓝/黄操作面 + MUSE 光环标题标志）。
> 可直接安装的 APK 见本仓库的 **Releases** 页面（签名证书自签名，仅供自行安装体验）。

## 功能

- **打开就是播放器**：启动直接进播放页，恢复上次曲目和进度（暂停态），点一下播放即续播。在任意列表点歌起播后也会自动跳回播放页；所有其他功能从顶栏 ≡ 菜单 / 🔍 搜索 / ⚙ 设置 进。
- **红心收藏**：播放页标题旁点 ♥ 即可收藏到本机「我的收藏」（所有平台通用，塞壬唱片 / 本地音乐也能收藏）；网易云 / QQ / 酷狗 / 波点 / 哔哩哔哩还会尽力同步到平台「我喜欢的音乐」。
- **在线音源按需安装**：首次安装**只保留本地音乐**，不自动装任何在线音源插件。需要哪个音源，在「设置（播放页右上角 ⚙）→ 音乐来源 → 第三方平台插件 / 插件市场」里按需安装：塞壬唱片（MUSE 自己的官方插件）+ Rhine 插件市场的网易云音乐 2.1.9 / QQ 音乐 2.1.0 / 酷狗音乐 2.1.1 / 波点音乐 0.1.8 / 哔哩哔哩音乐 1.9.2（MUSE 修复版；另 B站&YouTube 仅桌面平台，Android 自动隐藏）。插件市场默认指向 **MUSE 自建市场**（本仓库 `market/`），镜像 Rhine 全部 6 个 MIT 插件；旧版 MUSE 网易云 / 酷狗 / QQ 音乐插件不再上架，避免同名重复。每个平台独立的账号、歌单、发现页，切换互不干扰。
- **在线播放更稳、更省请求**：在收藏夹 / 专辑 / 歌单点一首歌，只先解析你点的那一首并立即起播，其余曲目在后台逐首补进队列；启动恢复只重建当前曲附近少量在线曲目（本地曲目全部保留）。哔哩哔哩 1.9.2 插件补齐 2026 年 `playurl` 风控参数、412 时回退旧接口、Cookie 去重，并放行 `mountaintoys.cn` 等新 CDN / 优先使用 `bilivideo` 备用地址。
- **登录会被保留**：重装、禁用、升级插件不再清空登录 Cookie；只有用户显式「退出登录」或卸载插件才清除。切换平台的入口统一只在「⚙ → 音乐来源」，「我的歌单」里不再重复放切换按钮。
- **PRISM 播放内核**：Media3 + MediaSessionService，后台播放 / 通知栏 / 锁屏控制，随机 / 循环 / 竖向音量面板，逐字扫光歌词。
- **本地曲库**：扫描本地音频，支持系统文件选择器「导入」多选音频（复制进应用目录、读取标签与内嵌封面、自动去重），按专辑 / 歌手浏览，最近播放。
- **蔚蓝档案风格视觉**：开屏动画、全局点击特效、BA 风格卡片与配色，Compose 原生实现。
- **插件架构**：`.museplugin` 包（ZIP + SHA-256 清单）安装，兼容 Rhine v2 插件市场；Node.js 运行时内嵌，插件逻辑不进 APK 主进程。

详细验收结论见 `docs/MUSE_PROVIDER_ACCEPTANCE.md`，稳定性测试见 `docs/MUSE_STABILITY_TEST_REPORT.md`，版本变化见 [CHANGELOG.md](CHANGELOG.md)。

## 项目结构

```
MUSE-Android/
├── app/                 # 主模块：Compose UI（播放页 / 菜单 / 发现 / 曲库 / 搜索 / 来源 / 插件 / 设置）、平台会话、在线播放控制、JNI 桥接
├── core/
│   ├── design/          # 蔚蓝档案风格设计系统（色板、主题、背景、按钮/卡片/弹窗等组件）
│   ├── model/           # 统一数据模型（Song/Album/Artist/Playlist/Provider/Lyrics）
│   ├── database/        # Room：曲目/合集元数据、歌词缓存、播放历史、队列快照
│   ├── player/          # PRISM 播放内核（Media3 ExoPlayer + MediaSessionService + 全屏播放页 + 会话恢复）
│   ├── lyrics/          # 歌词仓库、LRC 解析、歌词渲染
│   ├── provider/        # MusicProvider 接口、ProviderRegistry、加密凭据保险箱、NodeProvider
│   ├── noderuntime/     # 内嵌 Node.js 运行时（JNI → worker.cjs，JSON-line 协议）
│   └── plugin/          # .museplugin 清单解析、ZIP 校验安装、插件市场
├── plugins/             # 音源插件源码（msr 为 MUSE 自己的插件；netease / kugou / qqmusic 为旧版参考；echo 测试），esbuild 打包成 plugin.cjs
├── market/              # MUSE 自建插件市场（index.json / index-v3.json + packages + plugins 清单；build-muse-market.mjs 生成）
├── market-overrides/    # 本地修复版插件（如 bilibili 1.9.2：风控参数 / 412 回退 / 新 CDN 白名单）与补丁说明
├── scripts/             # 插件打包 / 解包、市场索引、Node 运行时拉取、稳定性测试脚本
├── docs/                # 审计报告、技术方案、实施计划、ADR、品牌规范、截图
└── gradle/libs.versions.toml
```

Gradle 模块按开发进度逐步加入，不预建空模块；`plugins/` 与 `scripts/` 不是 Gradle 模块。
架构决策记录（ADR-001 ~ ADR-031）见 `docs/MUSE_IMPLEMENTATION_DECISIONS.md`。

## 技术栈

| 层 | 选型 |
| --- | --- |
| 语言 / UI | Kotlin 2.0 · Jetpack Compose · Material 3 |
| 播放 | AndroidX Media3（ExoPlayer + MediaSessionService） |
| 数据 | Room · DataStore |
| 依赖注入 | Hilt（KSP） |
| 网络 | Retrofit · OkHttp · kotlinx-serialization |
| 图片 | Coil |
| 构建 | Gradle Kotlin DSL · AGP 8.5 · version catalog · esbuild（插件打包） |
| 插件运行时 | nodejs-mobile（`libnode.so`，Node 18） |

`minSdk 26`（Android 8.0）· `targetSdk 34` · 默认仅 `arm64-v8a`（`-Pmuse.emulator` 追加 `x86_64`）。

## 构建

### 环境

- JDK 17
- Android SDK：platform 34 + build-tools 34.0.0 + NDK
- Node.js ≥ 18（仅打包插件 / 跑脚本用，App 运行时用的是内嵌 `libnode.so`）
- `libnode.so` **不在仓库内**：首次构建前先下载 nodejs-mobile 预编译包（约 50 MB）：
  ```powershell
  powershell -ExecutionPolicy Bypass -File scripts\fetch-nodejs-mobile.ps1
  # 默认放到 %ANDROID_HOME%\..\nodejs-mobile-headers，可用 -SdkRoot 指定
  ```
  macOS / Linux 手动从 [nodejs-mobile releases](https://github.com/nodejs-mobile/nodejs-mobile/releases) 下载 `nodejs-mobile-v18.20.4-android.zip`，解压后把头文件放到 `$ANDROID_HOME/../nodejs-mobile-headers/node`，或设置 `MUSE_NODE_HEADERS` 指向头文件目录。

```bash
export ANDROID_HOME=/path/to/android-sdk      # 或编辑 local.properties 的 sdk.dir
./gradlew assembleDebug

# 产物：app/build/outputs/apk/debug/app-debug.apk（约 60 MB，含 arm64 + x86_64 libnode）
./gradlew test                               # JVM 单元测试
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 修改插件后

插件源码在 `plugins/<id>/`，改完要重新打包成 `.museplugin` 再装到设备：

```bash
node scripts/build-plugin.mjs plugins/kugou          # 产物 build-plugins/kugou-1.1.1.museplugin
adb push build-plugins/kugou-1.1.1.museplugin /sdcard/Download/
# App 内：菜单 → 插件 → 导入 .museplugin
```

**插件不随 APK 内置**：App 首次安装只有本地音乐，所有在线音源通过「插件市场」按需安装。`scripts/build-muse-market.mjs` 会从 Rhine 市场拉取较新的 MIT 插件（网易云 / QQ 音乐 / 酷狗 / 波点 / 哔哩哔哩 / B站&YouTube）与本地的 `msr`（塞壬唱片）一起校验、打包生成 `market/`——这些插件不用改 MUSE 源码，重新跑脚本即可：

```bash
# 重新拉取 Rhine 插件 → 重新生成 market/（index.json + packages + plugins）
node scripts/build-muse-market.mjs
```

MUSE 自己的 `msr` 改源码后重新打包、覆盖 `build-plugins/` 里旧包，再跑一次市场脚本即可：

```bash
node scripts/build-plugin.mjs plugins/msr
```

用户装过的插件保存在应用私有目录，后续升级 App 不会自动安装、也不会覆盖用户在市场里选装的版本；已禁用状态保留。

模拟器调试包可以直接覆盖（debug 包才能 `run-as`）：

```bash
node scripts/unpack-plugin.mjs build-plugins/kugou-1.1.1.museplugin --out /tmp/kg
adb push /tmp/kg/plugin.cjs /data/local/tmp/kg-plugin.cjs
adb push /tmp/kg/manifest.json /data/local/tmp/kg-manifest.json
adb shell run-as com.muse.android cp /data/local/tmp/kg-plugin.cjs files/plugins/kugou/plugin.cjs
adb shell run-as com.muse.android cp /data/local/tmp/kg-manifest.json files/plugins/kugou/manifest.json
```

### 模拟器

```bash
./gradlew assembleDebug -Pmuse.emulator             # 追加 x86_64 ABI（APK +60 MB）
```

### Release

`assembleRelease` 默认开启 **R8 混淆 + 资源压缩**（52 MB，不混淆 64.5 MB），产物旁的 `mapping.txt` 要和 APK 一起保留（崩溃堆栈反混淆用）。
Release 签名读取仓库根目录的 `keystore.properties`（**不在仓库内**，格式如下）；文件不存在时回退 debug 签名，方便他人直接构建：

```properties
storeFile=../muse-signing/muse-release.jks
storePassword=<你的 keystore 密码>
keyAlias=muse-release
keyPassword=<你的 key 密码>
```

装到 vivo / OPPO 等厂商 ROM 时会弹「外部来源应用」拦截确认，需手动点「继续安装」。

### 测试脚本

| 脚本 | 用途 |
| --- | --- |
| `scripts/test-worker-errors.mjs` | Node worker 错误映射（不需设备） |
| `scripts/stress-nav.ps1` | 导航压力 + 内存采样（PowerShell 5.1 需 `-ExecutionPolicy Bypass`） |
| `scripts/build-rhine-compat.mjs` | 重新生成 `app/src/main/assets/nodejs/rhine-compat.cjs`（**勿手改产物**） |

## 贡献

见 [CONTRIBUTING.md](CONTRIBUTING.md)。提交前请跑 `./gradlew test` 和 `node scripts/test-worker-errors.mjs`。

## 重要声明

### 个人项目与分发

MUSE 是个人开发的非商业项目：**不上架应用商店**，不提供 MUSE 自有账号或后端服务。
源码以 MIT 许可在本仓库公开；Releases 中的 APK 由作者自签名，供自行安装体验，使用即表示自行承担相关风险与责任。

### 关于第三方音源

MUSE 的部分音源通过**非官方接口**访问网易云音乐、QQ 音乐、酷狗音乐等平台。
这些接口未经平台授权，可能随时失效，使用它们可能违反对应平台的服务条款，
账号存在被平台风控的可能。使用者需自行承担相关风险与责任。

本项目**不缓存**来自这些接口的商业音频流（仅本地音乐和开放授权音源允许磁盘缓存）。
当播放来自替代音源（如 UnblockNeteaseMusic）时，界面会明确标注。

### 登录凭据

登录凭据仅以加密形式存储在用户本机，不上传、不写入日志、不随缓存落盘。
本项目不会读取浏览器或官方客户端的登录信息。

### 开源许可

本项目代码以 [MIT License](LICENSE) 发布（版权人：MUSE·PRISM Contributors）。
MIT 只覆盖 MUSE 自身代码，**不代替**第三方组件与各音乐平台内容的授权，后者见下节。
参考项目 Rhine Music Database 的研究成果见 `docs/`，但 Rhine 主仓库代码**未被复制**，
MUSE 的代码、UI 和品牌资产均为原创，不包含任何来自 Rhine、明日方舟或莱茵生命的内容。

### 第三方组件与许可证

MUSE 构建产物包含以下第三方组件（版本以各插件 `package.json` 为准）：

| 组件 | 版本 | 许可证 | 用途 |
| --- | --- | --- | --- |
| [@neteasecloudmusicapienhanced/api](https://github.com/NeteaseCloudMusicApiEnhanced/api) | 4.41.1 | MIT | 网易云音乐插件（`plugins/netease`）直接打包的 API 库，原作者 Binaryify |
| [@yakult-green-tea/qq-music-api](https://github.com/yakult-green-tea/qq-music-api) | 3.4.0 | MIT | QQ 音乐插件（`plugins/qqmusic`）直接打包的 API 库，原作者 Rain120 |
| [MakcRe/KuGouMusicApi](https://github.com/MakcRe/KuGouMusicApi) | 1.6.3 | MIT | 酷狗音乐插件（`plugins/kugou`）打包的 API 库，源码内嵌于 `plugins/kugou/upstream/` |
| [@unblockneteasemusic/server](https://github.com/UnblockNeteaseMusic/server) | 0.28.0 | **LGPL-3.0-only** | 经 `@neteasecloudmusicapienhanced/api` 内置的 `unblockmusic-utils` 传递引入，静态链接进网易云插件 bundle，提供「替代音源」功能。插件为独立 `.museplugin` 文件可替换，源码与构建脚本在 `plugins/netease/`（见 `THIRD_PARTY_NOTICES.md` 的 LGPL 合规说明） |
| Node.js（`libnode.so`） | — | Node.js License（BSD-2 + MIT 聚合） | APK 内置 Node.js 运行时 |
| [qrcode](https://github.com/soldair/node-qrcode) | 1.5.4 | MIT | 二维码生成，作者 Ryan Day |

Gradle 依赖的许可证随 APK 的 `META-INF` 保留；上述 Node 组件与 `libnode.so` **不会**自动进入 `META-INF`，
其完整许可证清单与版权声明见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)，逐项审计过程见 `docs/MUSE_THIRD_PARTY_AUDIT.md`。

**自建插件市场**：App 的插件市场默认地址是本仓库 `market/index-v3.json`（gcore jsDelivr 为主、testingcf / fastly / GitHub raw 为备，最后兜底回 Rhine 官方市场）。`market/` 由 `scripts/build-muse-market.mjs` 生成：

- MUSE 官方插件：塞壬唱片（`msr` 1.0.0）
- Rhine 插件市场（MIT）镜像：netease 2.1.9 / qq 2.1.0 / kugou 2.1.1 / bodian 0.1.8 / rymusic 0.5.4（逐个文件按 manifest sha256/size 校验；包内 LICENSE / THIRD-PARTY-NOTICES / sbom 原样保留）
- MUSE 修复版（`market-overrides/`）：bilibili 1.9.2（基于上游 1.9.1 + 上游 PR #22 重定向修复；补齐 `playurl` 风控参数、412 回退旧端点、Cookie 去重、放行 `*.mountaintoys.cn` 新 CDN 并优先 `bilivideo` 备用地址）。补丁全文与说明见 `market-overrides/`。
- 不随 APK 内置：上述 6 个插件都在市场里按需安装（`rymusic` 仅声明桌面平台，Android 市场自动隐藏）

也可以在「插件管理 → 市场地址 → 点按修改」里改回 Rhine 官方市场地址。镜像插件版权归各作者所有，许可证见各插件包内 `LICENSE`。

**蔚蓝档案风格视觉**：界面视觉参考第三方公开仓库
[Tommhy0/ba-frontend-style](https://github.com/Tommhy0/ba-frontend-style) v3.4.0（BA-inspired 设计规范，非官方），
按该规范用 Jetpack Compose 重新实现（未直接引入其 CSS/JS 运行时代码）。
首页主标题标志「MUSE」使用 [nulla2011/bluearchive-logo](https://github.com/nulla2011/bluearchive-logo)（MIT）的生成器算法离线导出，
光环 / 交叉图形素材取自 ba-frontend-style 所附的上游 MIT 副本；`MUSE` 名称为本项目自有。
本项目为个人学习用途，与 Blue Archive 版权方及上述仓库无关联。

## 参考

- 《MUSE 音乐平台完整开发总任务》（项目规范）
- [Rhine Music Database](https://github.com/Rhine-Music-Database/Rhine-Music-Database)（研究对象，非代码来源）
- [Tommhy0/ba-frontend-style](https://github.com/Tommhy0/ba-frontend-style)（蔚蓝档案风格设计规范参考）
- [nulla2011/bluearchive-logo](https://github.com/nulla2011/bluearchive-logo)（主标题标志生成器算法，MIT）
- `docs/` 下的审计、研究与设计文档
