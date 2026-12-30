# MUSE 与 Rhine 功能对照表

> 分类：**A** 借鉴设计思想 / **B** Kotlin 原生重新实现 / **C** 不适合 MUSE 或 Android / **D** 许可证或政策待确认。
> **修订 2026-12-29**：用户确认接入逆向 API + 内嵌 Node.js，原 D 类条目按新决策更新。
> MUSE 里程碑列对应规范第十五章 M0–M10。

## 1. 多音源与 Provider

| Rhine 功能 | Rhine 实现 | MUSE 决策 | 里程碑 | 备注 |
| --- | --- | --- | --- | --- |
| 统一 Provider 接口 | `port.d.ts` Port v2 | **A+B** Kotlin `MusicProvider` | M4 | 借鉴思想，重新设计 |
| 能力声明驱动 UI | `ProviderCapabilities` | **B** `ProviderCapabilities` 数据类 | M4 | 没有实现的能力不得伪装 |
| 三种播放能力区分 | `playback`/`officialPlayback`/`preview` | **B** | M4 | 对应规范 6.5 节 A/B/C 类 |
| 音质 `qualityId + tier` | 双层模型 | **B** | M4 | |
| 统一登录轮询 | `loginBegin/loginPoll` | **B** | M8 | 仅对需要登录的官方 SDK |
| 结构化错误 | `ProviderErrorShape` | **B** `ProviderException` | M4 | `authExpired`/`retryable` |
| 运行时 JS 插件（`.rhineplugin`） | Node Worker + NodeMobile | **B** | M8.0 | **采用**（ADR-014）：`.museplugin` 本地导入 + 校验 + 启停；不做网络市场 |
| 插件市场 | GitHub Release + 镜像 | **C** | — | 不做 |
| 安装事务/回滚 | 持锁复验 + 同卷改名 | **A**（思想） | — | 若未来做插件再用 |
| 本地来源 `local` | TagLib 索引 | **B** MediaStore + 自解析 | M6 | |
| 塞壬唱片 `siren` | core 内置，官方 API | **B** 作为 OpenMusic 候选 | M8 | 鹰角官方公开内容 |
| Apple Music | MusicKit（iOS appstore 渠道） | **D** | — | Android 有 official Media3 支持需核实授权 |
| 网易云 / QQ / 酷狗 | 逆向 API 插件 | **B**（Node 脚本） | M8.1–8.3 | 用户决定接入（ADR-008） |
| 波点音乐 | 逆向 API 插件 | **C** | — | 用户未要求 |
| UnblockNeteaseMusic | LGPL-3.0，解除灰色限制 | **B**（集成） | M8.1 | 用户要求；UI 显示"替代音源" |
| 歌曲评论 | 插件 comments operation | **B**（网易云） | M8.1 后期 | 数据来自逆向 API |
| 关联 MV | 插件 mv + 视频播放器 | **C** | — | 移动端优先级低 |

## 2. 播放器（PRISM）

| Rhine 功能 | MUSE 决策 | 里程碑 | 备注 |
| --- | --- | --- | --- |
| 独立后台播放服务 | **B** `MediaSessionService` | M5 | 系统提供通知栏/锁屏/耳机 |
| 音频焦点 / 来电暂停 | **B** Media3 自动处理 | M5 | |
| 播放队列（增删、替换为当前列表） | **B** | M5 | v1.2.0 功能 |
| 循环 / 随机 / 单曲 | **B** | M5 | v2.1.0 修复的边界用例需测试 |
| 音质选择 | **B** | M8 | 依赖 Provider 能力 |
| 跨平台网络自动重连 | **B** `DefaultLoadErrorHandlingPolicy` | M5 | v2.1.0 |
| 音频本地缓存（边播边缓存） | **B** `SimpleCache` + `CacheDataSource` | M6 | 仅缓存开放授权音源 |
| 自动过渡（调性/拍速分析） | **C**（后期评估） | — | 高成本 |
| 定时停止播放 | **B** | M10 | 低成本 |
| 播放控制预设 | **B** | M10 | |
| FFmpeg / AVPlayer 后端 | **C** | — | Media3 已覆盖 |
| Windows 任务栏 / MPRIS / 菜单栏 | **C** | — | Android 对应 MediaSession |

## 3. 歌词系统

| Rhine 功能 | MUSE 决策 | 里程碑 | 备注 |
| --- | --- | --- | --- |
| LRC 解析 | **B** 自行实现 | M7 | 不复制 MPL 文件 |
| 增强 LRC（逐字） | **B** | M7 | `LyricWord` 模型 |
| 翻译歌词 | **B** | M7 | `LyricLine.translation` |
| 罗马音 / 日语假名 / 粤语注音 | **B**（后期） | M7+ | LyricsKit 是 MPL-2.0，需自行实现或单独审查 |
| 歌词同步滚动 + 当前行高亮 | **B** | M7 | |
| 非当前行模糊 | **B** Compose `blur`（Android 12+） | M7 | 低版本降级为降低透明度 |
| 手动校准（偏移）+ 全局应用 | **B** | M7 | v1.3.0 |
| 本地 `.lrc` 优先 > 内嵌 | **B** | M6/M7 | |
| 歌词来源标识 | **B** | M7 | |
| 离线歌词缓存 | **B** Room | M7 | |
| 桌面悬浮歌词 | **C** | — | 移动端无此需求 |
| 跨平台歌词匹配补充 | **A**（思想） | M7 后期 | 本地歌曲缺歌词时，用标题+歌手去已启用的 Provider 查 |

## 4. 音乐资料库与 ARCHIVE

| Rhine 功能 | MUSE 决策 | 里程碑 | 备注 |
| --- | --- | --- | --- |
| 本地导入文件/文件夹 + 索引 | **B** | M6 | 规范要求用 SAF |
| 支持 12 种音频格式 | **B** Media3 支持 MP3/FLAC/M4A/AAC/OGG/Opus/WAV；APE/WV/MPC 需 FFmpeg 扩展 | M6 | 按需评估 |
| 无标签时从文件名推断 | **B** | M6 | |
| 封面：目录图 > 内嵌 | **B** | M6 | |
| `.rhineignore` 排除规则 | **A** | M6 | 可简化为 glob |
| 重新扫描/取消，只删索引 | **B** | M6 | 规范：不删用户文件 |
| 离线可用 | **B** | M6 | |
| 按歌曲/歌手/专辑/文件夹分组 | **B** | M6 | |
| 3D 资料库 / 唱片脊 / 俯瞰视图 | **A（思想）/ C（Qt 实现）** | M9 | 先 2D 唱片墙，3D 可选评估 |
| 按歌手/专辑分组浏览 | **B** | M9 | |
| 歌曲详情（档案/评论/专辑分区） | **B**（档案+专辑）/ **D**（评论） | M6 | |
| 歌曲百科 / 中文译名 | **B**（若 Provider 提供） | M8 | `Track.wiki`/`translatedTitle` |

## 5. 页面与交互

| Rhine 功能 | MUSE 决策 | 里程碑 | 备注 |
| --- | --- | --- | --- |
| 竖屏聚合搜索（歌单/专辑载入资料库） | **B** | M6 | |
| 搜索历史 / 播放历史 | **B** | M6 | |
| 发现页（每日推荐/推荐歌单/排行榜） | **B**（仅 Provider 真实提供时） | M6 | 规范：不允许虚构推荐 |
| 每日推荐"播放全部" | **B** | M6 | |
| 透明主题 + 液态玻璃 | **A**（限定播放控件/浮层） | M3 | Android 12+ |
| 亮/暗/跟随系统/减少动效 | **B** | M3 | |
| 文本缩放 | **B** | M10 | |
| 设置项搜索 | **B**（后期） | M10 | |
| 滚动列表可拖动滚动条 | **B** | M10 | |
| 封面查看双指缩放 | **B** | M8 | |
| 桌面宠物 / MV 壁纸 / 音乐工作室 | **C** | — | |

## 6. 数据与隐私

| Rhine 功能 | MUSE 决策 | 里程碑 | 备注 |
| --- | --- | --- | --- | --- |
| SQLite 持久化缓存 | **B** Room | M4 | |
| 缓存键含账号作用域 + 代数 | **A+B** | M4 | |
| 含凭据响应不落盘 | **A+B** | M4 | |
| 凭据系统安全存储 | **B** EncryptedSharedPreferences | M4 | |
| 不读取浏览器/官方客户端登录信息 | **A** | M4 | |
| Sentry 遥测 | **C** 不接入 | — | 个人项目，隐私优先（待用户确认 ADR-007） |
| 听歌时长同步 | **C** | — | 无云无多设备 |
| 应用内更新检查 | **B**（可选，后期） | M10 | |
