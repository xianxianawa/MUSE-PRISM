# Rhine Provider / 插件系统研究

> 主要依据：`MusicBridge/plugins/sdk/port.d.ts`（767 行，插件 Port v2 契约）、`docs/插件系统.md`、`docs/ARCHITECTURE.md`、`Rhine-Plugin-Market/README.md`。
> 本文只描述 Rhine 的事实，MUSE 的对应方案见 `MUSE_IMPLEMENTATION_DECISIONS.md`。

## 1. 分层架构

```text
Qt/QML UI  →  MusicApi  →  Host（权威：账号、缓存、播放器、请求代数）
                              ↓
                         MusicProviders
                              ↓
              ProviderRegistry = local + siren（core 内置） + 验证通过的第三方
                              ↓
              ThirdPartyPlugins → BridgeProcess → Node Worker → 平台适配器 → 上游 API
```

| 层 | 职责 | 关键约束 |
| --- | --- | --- |
| Qt 业务层 | 只调用统一 operation，不接触平台字段 | 依赖 `port.d.ts` 定义的模型 |
| Host | 请求合并、缓存、账号切片、请求代数（epoch）、凭据注入与剥离 | 返回 UI 前剥离私有字段 |
| ProviderRegistry | 组合内置来源与已验证插件 | 保留 ID（`local`、`siren`） |
| Node Worker | 路由、operation 白名单、模型校验、加载失败隔离 | 受控 `require`，拦截 `child_process` 等高危模块 |
| 平台适配器 | 持有上游协议、依赖、平台规则 | 每请求新实例，账号状态放请求上下文 |

**移动端差异**：iOS/Android 的 GUI、Host、播放器在**同一进程**，NodeMobile 在独立线程；桌面端是独立 PlaybackService 进程通过 IPC 通信。

## 2. Provider 如何注册

1. 用户从市场下载 `.rhineplugin`（ZIP32）或本地导入。
2. `PluginInstallSession` 复制到私有暂存 → 创建候选目录 → 静态校验（schema、ID、SemVer、`requiresHost`/`requiresClient`、平台、运行时、宿主能力）。
3. 用户确认后，在**一次性进程/Worker** 内用游客 Host 调用真实入口 `create()` 做初始化验证（注入临时数据目录，不可访问业务请求入口）。
4. 通过后 `PluginInstaller::commit` 持 `.install.lock` → 复核版本 → 同卷改名，旧版本移到 `.backup-<id>` → 记录 `.install-transaction.json`。
5. 启动时检查事务记录，异常则恢复备份。
6. `plugins-state.json` 的 `disabled` 数组保存禁用意图。启用需重新初始化验证。

**安装目录只存代码**，数据在 `plugin-data/<id>`，凭据由平台接口（钥匙串/DPAPI）维护。

## 3. 统一数据模型（`port.d.ts`）

### 3.1 实体

```ts
EntityRef { provider: ProviderId; kind: 'song'|'album'|'artist'|'playlist'|'mv'; id: string }
Track extends EntityRef {
  key: string; title: string; translatedTitle?: string;
  artist: string; artists: ArtistRef[];
  albumID?: string; album?: string; albumAudioID?: string;
  cover?: string; duration?: number; mvID?: string; wiki?: string; date?: string;
  // 扩展字段（owned, dirId, listid, chart, playCount ...）
  extensions?: Record<string, unknown>;  // key 必须带插件前缀
}
Album / Artist / Playlist  // 结构类似，kind 不同
Page<T> { items: T[]; rawCount: number; total?: number; more: boolean; notice?: string; incomplete?: boolean }
```
**设计约束**：
- 所有字段是 core 语义，平台差异放 `extensions` 且 key 带插件前缀。
- `Page.rawCount` 是过滤前的上游条目数，用于推进 offset。
- `incomplete` 标记"无法可靠续页"。

### 3.2 播放源

```ts
PlaybackSource {
  url: string; format?: string; bitrate?: number; sampleRate?: number; bitDepth?: number;
  tier: QualityTier; providerTier?: string; qualityId?: string;
  trial?: boolean;            // 试听片段
  rehearsalAnalysis?: boolean; // 是否允许拆谱分析
  restriction?: string; qualityFallback?: string;
}
QualityTier = 'auto'|'standard'|'hq'|'lossless'|'hires'|'master'|'original'
```
### 3.3 歌词

```ts
LyricLine { startMs; endMs?; text; translation?; words?: LyricWord[] }
LyricWord { startMs; endMs?; text }  // 逐字
LyricsDocument {
  version: 1; source: string; language?: string;
  timing: 'none'|'line'|'word'; plainText?: string;
  offsetMs: number; lines: LyricLine[];
  romanization?: { scheme?: string; line?: LyricTimeline; word?: LyricTimeline }
}
```
**这是 MUSE LyricsEngine 应直接借鉴的模型**：行级 + 逐字 + 翻译 + 罗马音四层，`timing` 显式声明。

### 3.4 能力声明（`ProviderCapabilities`）

```ts
{
  search, suggest, resolveLink, detail, playback, preview, lyrics, comments,
  account, login, vip, discover, categories, userPlaylists, likedSongs, likedAlbums,
  mv, officialPlayback, alternativeSource,
  mutations?: Record<string, boolean>, playlistManagement?: Record<string, boolean>
}
```
**三种播放能力的区分**是 MUSE 规范 6.5 节的直接对应：

| Rhine 能力 | 含义 | MUSE 对应 |
| --- | --- | --- |
| `playback` | 插件提供可播放的音频 URL | A 类：MUSE 内部播放 |
| `officialPlayback` | 插件声明官方客户端 URL Scheme，宿主跳转 | B 类：官方客户端控制 |
| `preview` | 只能提供试听片段 | C 类：受限播放，UI 必须标注"试听" |
| 都没有 | 只能搜索/展示 | C 类：仅信息获取 |

`ProviderAdapter` 的所有 operation 都是可选的，未实现时 host 返回 400/501，**不静默回退到其他 provider**。

### 3.5 登录（`ProviderLogin`）

```ts
ProviderLoginMethod { id; type: 'qr'|'sms'|'password'|'token'; label; channel?; phonePattern?; countryCode?; flow? }
ProviderAdapter {
  loginBegin?(method?): NativeLoginSession;   // 返回 token + qrText/qrImage + pollIntervalMs
  loginPoll?(token): NativeLoginPoll;         // waiting/scanned/confirmed/expired
  loginSms?(phone); loginSubmit?(phone, code); loginCancel?(token)
}
```
宿主统一轮询，UI 不需要知道是扫码还是短信。

### 3.6 错误模型（`ProviderErrorShape`）

```ts
{ code; message; authExpired?; retryAfterMs?; failureStage?; failureReason?;
  errorKey?; upstreamErrorKey?; upstreamHttpStatus?; upstreamCode?;
  retryable?; writeAttempted?; verification?: 'unconfirmed' }
```
`authExpired` + `retryable` 让宿主可以统一处理登录过期和重试。

## 4. 账号隔离机制

| 机制 | 实现 |
| --- | --- |
| 凭据存储 | macOS 钥匙串 / Windows DPAPI / Linux 文件 `0600`；Android 对应 EncryptedSharedPreferences 或 Keystore |
| 命名空间 | `credentials.namespace` 每插件独立；`shape: 'opaque'` 表示宿主不解析内容 |
| 变体 | `credentials.variants[]`：同一平台可有多个账号变体（如网易云"标准版/概念版"） |
| 注入 | `credentials.inject` 声明把 secret 注入到请求的哪个字段；`$variant`/`$dataDir` 环境变量替换 |
| 请求时代码 | Host 在**请求发出前重新获取账号切片**，不缓存 |
| 响应剥离 | 响应中的声明字段按来源更新凭据，返回 UI 前**剥离私有字段**并检查 epoch |
| 日志 | 保留安全错误码，**不记录 Cookie/token/完整签名 URL** |
| 验证规则 | `AuthPredicate`：`{ cookie: 'MUSIC_U', nonEmpty: true }` 或 `anyOf/allOf` 组合 |
| 失败隔离 | 不兼容条目在发现阶段跳过；加载失败的插件后续请求不再重复加载 |

## 5. 缓存隔离机制

| 维度 | 实现 |
| --- | --- |
| 缓存键 | `provider + 策略版本 + 变体 + 账号作用域 + 规范化路由/参数` |
| 请求合并 | 相同键的并发请求合并为一个 |
| TTL | 插件 manifest `cache.ttlByOperation` / `ttlByRoute` 声明 |
| 落盘策略 | `cache.disk: 'none'|'guest'|'account'`；含凭据或敏感 URL 的响应**不落盘** |
| 失效时机 | `cache.invalidateOn: ['login','logout','mutation','variant']` |
| 代数（epoch） | 插件更换/重载推进代数，**防止旧请求写回当前缓存** |
| 存储 | 内存 + SQLite 持久化；歌词和封面各有独立策略 |
| 用户数据 | `plugin-data/<id>` 按插件隔离 |

## 6. 插件运行时安全边界

| 边界 | 实现 |
| --- | --- |
| 模块加载 | 受控 `require`：允许 Node 内置模块和插件目录内相对依赖；拦截 `child_process`、`worker_threads`、`cluster`、`inspector`、`puppeteer`、`.node` 原生扩展、目录外路径 |
| 归档边界 | 单文件 64 MiB、总解压 256 MiB、条目 512 个、manifest 256 KiB、路径 16 层；拒绝路径穿越/符号链接/绝对路径/ZIP64/加密 |
| 初始化 | 一次性进程内用游客 Host 验证 |
| **已承认的局限** | 文档明确："进程内执行的适配器共享 Node 资源，单个插件的死循环或原生崩溃仍可能影响所在 Worker 或进程"；`network`、`limits`、`routes.rawRoutes` **目前是声明字段，运行时不实施通用网络隔离和资源配额** |

## 7. 插件市场（`Rhine-Plugin-Market`）

- 索引：`index.json`，每条目声明 `id/name/version/publisher/license/path/entry/files`。
- 分发：GitHub Release 附件 `<id>-<version>.rhineplugin` + 5 个镜像 + `plugin.mikequ.top`，并发竞速选最快源。
- 官方标识：只有 `publisher === "Rhine Lab"` 显示【官方】并写入收据；其余一律【第三方】需确认风险。
- 当前插件：网易云（含 `@unblockneteasemusic/server` LGPL-3.0）、QQ 音乐、酷狗、波点音乐。
- 上游：全部是非官方逆向 API 项目（见 `RHINE_LICENSE_AUDIT.md`）。

## 8. MUSE 可借鉴 / 不可借鉴

### 可借鉴（A）

1. **契约先行**：`port.d.ts` 是 core 与插件的唯一边界，Qt 层不依赖任何平台字段。
2. **能力驱动 UI** + 三种播放能力区分 + 不静默回退。
3. **歌词四层模型**（行/逐字/翻译/罗马音）+ `timing` 显式声明。
4. **音质 `qualityId + tier`** 双层。
5. **统一登录轮询**（`loginBegin/loginPoll`）。
6. **结构化错误**（`authExpired`、`retryable`、`retryAfterMs`）。
7. **账号隔离**：命名空间、请求时切片、响应剥离、epoch。
8. **缓存隔离**：键含账号作用域、`disk: guest|account`、失效时机、代数。
9. **安装事务**：暂存→校验→确认→持锁复验→同卷改名→备份→事务日志→启动恢复。
10. **初始化隔离**：游客 Host + 临时目录。
11. **归档边界**数值可直接参考。

### 不可直接移植（C）

- Node.js 运行时 + NodeMobile：Android 上嵌入 Node 运行第三方 JS 插件，与 MUSE "原生 Kotlin"路线冲突，且规范第十四章第 10 条禁止"未经审查的远程代码执行"。
- Qt ProviderRegistry 投影、BridgeProcess IPC。

### MUSE 的对应决策（详见 `MUSE_IMPLEMENTATION_DECISIONS.md`）

- MUSE **第一版不做运行时插件系统**。Provider 以 Kotlin 接口 + 编译期实现类的形式存在，通过 `ProviderRegistry` 注册和启用/禁用。
- 保留 `.rhineplugin` 式的 manifest 思想用于 Provider 的**能力声明**（Kotlin 数据类而非 JSON）。
- 若未来需要热插拔，优先评估 **WSM（WebAssembly Module）或 JVM 字节码沙箱**，而不是 Node.js；且必须先过许可证和安全审查。
