# MUSE 多音源整合技术方案

> 状态：ADR-002/008/013 已确认（2026-12-29）。基于 `RHINE_PROVIDER_RESEARCH.md` 的 A 类成果。
> **修订**：用户决定接入逆向 API + 内嵌 Node.js，新增 §10 Node 桥接层。

## 1. 设计原则

1. Provider 不能直接操纵 UI，只能返回统一模型。
2. 一个 Provider 的异常不能导致 APP 崩溃；一个音源不可用时其他音源仍能工作。
3. Provider 之间不共享账号凭据、Cookie、OkHttpClient、缓存。
4. 能力以真实接口为准，没有实现的能力不得伪装成已支持。
5. 播放能力必须如实区分（内部播放 / 官方客户端 / 仅信息）。
6. 本地数据库不依赖任何 Provider，音源下线不丢失资料库。
7. 同名歌曲不自动合并，跨平台匹配需显式记录置信度和方法。

## 2. 统一数据模型（`core/model`）

```kotlin
/** 所有实体共用的来源引用 */
data class EntityRef(val providerId: String, val kind: EntityKind, val id: String)
enum class EntityKind { SONG, ALBUM, ARTIST, PLAYLIST }

data class ArtistRef(val id: String, val name: String)

data class Song(
    val ref: EntityRef,
    val title: String,
    val translatedTitle: String? = null,
    val artist: String,
    val artists: List<ArtistRef>,
    val albumId: String? = null,
    val album: String? = null,
    val coverUrl: String? = null,
    val durationMs: Long? = null,
    val releaseDate: String? = null,
    val wiki: String? = null,
    /** 平台特有字段，key 必须带 provider 前缀，core 不解释 */
    val extensions: Map<String, String> = emptyMap(),
)

data class Album(ref, title, artist, artists, coverUrl, releaseDate, trackCount, extensions)
data class Artist(ref, title, coverUrl, extensions)
data class Playlist(ref, title, owner, coverUrl, trackCount, extensions)

/** 分页：rawCount 为过滤前上游条目数，用于推进 offset */
data class Page<T>(val items: List<T>, val rawCount: Int, val total: Int?, val more: Boolean, val notice: String? = null, val incomplete: Boolean = false)
```

## 3. 能力声明（`core/provider`）

```kotlin
@Immutable
data class ProviderCapabilities(
    val search: Boolean = false,
    val searchSuggest: Boolean = false,
    val detail: Boolean = false,
    /** Provider 提供可播放的音频资源（A 类） */
    val playback: Boolean = false,
    /** 只能提供试听片段（C 类，UI 必须标注"试听"） */
    val preview: Boolean = false,
    /** 只能跳转官方客户端（B 类） */
    val officialPlayback: Boolean = false,
    val lyrics: Boolean = false,
    val lyricsTranslation: Boolean = false,
    val wordLyrics: Boolean = false,
    val account: Boolean = false,
    val login: Boolean = false,
    val discover: Boolean = false,
    val categories: Boolean = false,
    val userPlaylists: Boolean = false,
    val likedSongs: Boolean = false,
    val favoriteWrite: Boolean = false,
    val playlistWrite: Boolean = false,
    val audioQuality: Boolean = false,
)

enum class PlayMode { INTERNAL, OFFICIAL_APP, PREVIEW_ONLY, INFO_ONLY }

fun ProviderCapabilities.playMode(): PlayMode = when {
    playback -> PlayMode.INTERNAL
    officialPlayback -> PlayMode.OFFICIAL_APP
    preview -> PlayMode.PREVIEW_ONLY
    else -> PlayMode.INFO_ONLY
}
```

UI 根据返回的 ProviderDescriptor 中的能力动态展示入口，不显示未支持的操作。

## 4. Provider 接口

```kotlin
interface MusicProvider {
    val descriptor: ProviderDescriptor
    val capabilities: ProviderCapabilities

    // 检索
    suspend fun search(query: String, kind: EntityKind, offset: Int = 0, limit: Int = 30): Page<*>?
    suspend fun songDetail(id: String): SongDetail?          // Song + 同专辑曲目
    suspend fun albumDetail(id: String): AlbumDetail?
    suspend fun artistDetail(id: String): ArtistDetail?
    suspend fun playlistDetail(id: String): PlaylistDetail?

    // 播放
    suspend fun resolvePlayback(song: Song, qualityId: String?): PlaybackSource?

    // 歌词
    suspend fun lyrics(song: Song): LyricsDocument?

    // 账号（可选）
    suspend fun account(): ProviderAccount?
    suspend fun loginBegin(method: LoginMethod): LoginSession?
    suspend fun loginPoll(token: String): LoginPollResult
    suspend fun logout()

    // 发现（可选）
    suspend fun discover(tab: String, offset: Int = 0, category: String? = null): Page<*>?
    suspend fun categories(): List<NamedId>?

    // 健康
    suspend fun health(): Health
}

/** 未支持的方法抛 UnsupportedOperationException，Registry 转为 ProviderError.Unsupported；UI 层根据 capabilities 不会调用未支持的方法 */

data class ProviderDescriptor(
    val id: String,
    val displayName: String,
    val kind: ProviderKind,          // BUILTIN / OFFICIAL_SDK / OPEN_LICENSED
    val version: String,
    val qualityOptions: List<QualityOption>,
    val loginMethods: List<LoginMethod>,
    val mediaHosts: List<String>,    // 封面/音频域名白名单
    val supportsOfficialApp: Boolean,
)

data class QualityOption(val id: String, val label: String, val tier: QualityTier)
enum class QualityTier { STANDARD, HQ, LOSSLESS, HIRES, MASTER, ORIGINAL }

data class PlaybackSource(
    val url: String,
    val format: String?,
    val tier: QualityTier,
    val bitrateKbps: Int?,
    val isPreview: Boolean = false,
    val expiresAtMs: Long? = null,
)

sealed class ProviderError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Network(cause: Throwable) : ProviderError("网络错误", cause)
    class AuthExpired : ProviderError("登录已过期")
    class RateLimited(val retryAfterMs: Long) : ProviderError("请求过于频繁")
    class Unsupported(operation: String) : ProviderError("不支持的操作: $operation")
    class Upstream(val code: Int, message: String) : ProviderError(message)
    class InvalidArgument(message: String) : ProviderError(message)
}
```

## 5. ProviderRegistry 与隔离

```kotlin
@Singleton
class ProviderRegistry @Inject constructor(
    private val providers: Set<@JvmSuppressWildcards MusicProvider>,   // Hilt Multibinding
    private val stateDao: ProviderStateDao,
) {
    suspend fun enabled(): List<MusicProvider>
    suspend fun get(id: String): MusicProvider?
    suspend fun setEnabled(id: String, enabled: Boolean)
    suspend fun health(id: String): Health

    /** 统一搜索：并发查询所有已启用且具备 search 能力的 Provider，单个失败不影响其他 */
    suspend fun searchAll(query: String, kind: EntityKind): Map<String, Result<Page<*>>>
}
```

**隔离规则**：

| 维度 | 规则 |
| --- | --- |
| 异常 | Registry 用 `supervisorScope` 并发；每个 Provider 调用包裹 `runCatching`，异常转为 `ProviderError` 返回 |
| 网络 | 每个 Provider 自建 `OkHttpClient`（独立 CookieJar、超时、拦截器），不注入共享实例 |
| 凭据 | `CredentialStore.get(providerId, namespace)` 按双键隔离；存储在 `EncryptedSharedPreferences`，文件名含 providerId |
| 缓存 | Room 缓存表主键含 `provider_id + account_scope + cache_key`；`ProviderRegistry` 重载时推进 epoch |
| 超时 | 所有 suspend 调用在 Registry 层加 `withTimeout(15_000)` |
| 线程 | Provider 实现必须在 `Dispatchers.IO` 执行网络，返回前切换 |
| 禁用 | `provider_state.enabled=false` 时 Registry 不返回该 Provider；UI 显示为"已禁用" |

## 6. 统一搜索流程

```
UI SearchScreen
  → SearchViewModel.search(query, kind, providerFilter)
    → ProviderRegistry.searchAll / searchOne
      → 并发：Local.search | Jamendo.search | Siren.search | ...
      → 每个结果附带 providerId
    → 合并为 List<SearchResultGroup>（按 Provider 分组，不跨平台合并）
  → UI：Tabs [全部 | 本地 | Jamendo | ...]，每组显示来源标识
  → 点击歌曲：根据 provider.capabilities.playMode() 决定行为
      INTERNAL → PlaybackService.play(queue = 该 Provider 的结果列表, index)
      PREVIEW_ONLY → 播放但显示"试听"角标
      OFFICIAL_APP → 弹出"在 XXX 中打开"确认
      INFO_ONLY → 只能查看详情
```

**搜索缓存**：`search_cache(provider_id, query_hash, kind, result_json, fetched_at)`，TTL 按 Provider 声明（默认 10 分钟）。

## 7. 跨平台匹配（ProviderMapping）

```kotlin
@Entity(tableName = "provider_mapping")
data class ProviderMapping(
    @PrimaryKey val id: Long = 0,
    val songId: Long,              // 本地 song 表的 ID（MUSE 统一歌曲）
    val providerId: String,
    val remoteSongId: String,
    val remoteAlbumId: String?,
    val confidence: Float,         // 0..1
    val method: MatchMethod,       // ISRC / ALBUM_ID / TITLE_ARTIST_DURATION / MANUAL
    val confirmed: Boolean = false,
)
```

- 匹配规则：ISRC 精确 → confidence 1.0；`TITLE_ARTIST_DURATION` 需标题相似度 > 0.9 且时长差 < 2s → confidence ≤ 0.7，**不自动采用**，需用户确认。
- 不允许只凭歌曲名称合并。

## 8. Provider 实现清单与优先级

| 优先级 | Provider | 类型 | 实现 | 运行位置 | 里程碑 | 验收 |
| --- | --- | --- | --- | --- | --- | --- |
| P0 | `LocalMusicProvider` | BUILTIN | Kotlin | — | M6 | 扫描、搜索、播放、歌词、封面全部离线可用 |
| P1 | `NeteaseProvider` | REVERSE_API | Node 脚本 + Kotlin 桥接 | 内嵌 Node | M8.1 | 扫码/短信登录、搜索、播放、歌词、Unblock 替代音源 |
| P2 | `QqMusicProvider` | REVERSE_API | Node 脚本 + Kotlin 桥接 | 内嵌 Node | M8.2 | 扫码登录、搜索、播放、歌词 |
| P3 | `KugouProvider` | REVERSE_API | Node 脚本 + Kotlin 桥接 | 内嵌 Node | M8.3 | 扫码/Token 登录、搜索、播放 |
| P4 | `JamendoProvider` | OPEN_LICENSED | Kotlin（Retrofit） | — | M8.4 | 搜索、播放、歌词（部分）、封面；无账号 |
| P5 | `SirenProvider` | OFFICIAL | Kotlin（Retrofit） | — | M8.5 | 搜索、播放、专辑；无账号 |
| P6 | `SpotifyProvider` / `AppleMusicProvider` | OFFICIAL_SDK | 官方 SDK | — | M8 评估 | 仅 `officialPlayback` |

## 9. 两种 Provider 实现形态

| | Kotlin 直连 Provider | Node 桥接 Provider |
| --- | --- | --- |
| 适用 | 官方 REST / 开放授权 API | 逆向 API（需要签名算法、npm 生态） |
| 网络 | 各自的 `OkHttpClient` | Node 脚本内部 `fetch`/`axios` |
| 凭据 | `CredentialStore` 直接注入 Header | `CredentialStore` → 通过桥接消息传给 Node（请求时注入，不持久化到 Node 侧） |
| 对 `MusicProvider` 接口 | 直接实现 | `NodeProvider(id, scriptEntry)` 通用类实现，按 `operation` 分派到脚本 |
| 缓存 | 共用 Room 缓存表 | 同左（Kotlin 层统一缓存，Node 不缓存） |
| 异常 | `ProviderError` | 脚本返回 `{ ok: false, code, message, authExpired?, retryable? }` → 映射为 `ProviderError` |

## 10. Node 桥接层（`core/noderuntime`）

### 10.1 架构

```
Kotlin                          │ JNI        │ Node.js (libnode.so, 独立线程)
────────────────────────────────│────────────│──────────────────────────────
MusicProvider (NodeProvider)    │            │
  └─ NodeBridge.call(op, args) ─┼─ JSON ───► │ worker.cjs
                                 │            │   ├─ 路由 /native/<provider>/<op>
CredentialStore.get(pid) ───────┼─ 注入 ───► │   ├─ 注入 cookie/token 到请求上下文
                                 │            │   ├─ provider.cjs (esbuild 单文件)
  ◄──────────────────────────────┼─ JSON ─────│   │    └─ 上游逆向 API
ProviderRegistry (缓存/epoch)    │            │   └─ 剥离私有字段后返回
```

### 10.2 桥接契约

```kotlin
interface NodeBridge {
    val isReady: StateFlow<Boolean>
    suspend fun call(providerId: String, operation: String, args: JsonObject): JsonObject
    fun dispose()
}
```

请求：`{ id, provider, op, args, credentials? }`（`credentials` 仅在需要时附带，**不写日志**）
响应：`{ id, ok, data? | error: { code, message, authExpired?, retryAfterMs? }, cookieUpdates? }`

### 10.3 安全边界（从 Rhine 继承的思想，按 Android 重实现）

| 边界 | MUSE 实现 |
| --- | --- |
| 脚本来源 | **只加载 `filesDir/plugins/<id>/` 下已安装且未禁用的插件**（ADR-014）；APK 内不含音源脚本。安装前校验 manifest、`requiresHost`、路径穿越、体积、SHA-256 |
| 受控 require | 插件 `plugin.cjs` 为 esbuild 单文件；`worker.cjs` 以 `Module._load` 拦截，仅放行 Node 内置 `http/https/crypto/url/zlib/util/path`，其余 `require` 抛错 |
| 线程 | Node 在独立线程；`call()` 带 `withTimeout(15s)`；超时后 bridge 标记该 provider 为 degraded |
| 凭据 | 请求时注入，响应中 `cookieUpdates` 由 Kotlin 层写回 `CredentialStore`，Node 侧不落盘 |
| 日志 | Node 侧 stdout 重定向到 Logcat 但**过滤** `cookie`/`token`/`set-cookie` |

### 10.4 插件包格式与打包

`.museplugin` = ZIP（STORE/DEFLATE 均可），根目录平铺：

```
manifest.json        # schemaVersion: 1, apiVersion: "1.0", id, version, requiresHost,
                      # entry: { file, sha256, size }, files: [{ path, sha256, size }],
                      # capabilities, login, credentials, quality, lyrics（可选，UI 读）
plugin.cjs            # entry.file，esbuild 单文件 CJS，target node18
LICENSE / THIRD-PARTY-NOTICES.md / sbom.cdx.json
```

安装流程：SAF 选文件 → 读入内存校验 ZIP 条目（数量 ≤ 200、总 size ≤ 64 MB、无 `..`/绝对路径）→ 解析 manifest → 逐文件 SHA-256 比对 → 解压到 `plugins/.tmp-<id>/` → `rename` 到 `plugins/<id>/` → 更新 `plugins-state.json`。

```bash
# scripts/build-plugin.mjs（M8.0.6）
node scripts/build-plugin.mjs plugins/netease           # → build/netease-2.1.8.museplugin
```

插件契约：`module.exports = function create(host) { return { dispatchNative(op, args, ctx), ... } }`，与 Rhine `plugin.cjs` 的 `create(host) → dispatchNative / dispatchRoute` 对齐，便于直接移植 Rhine-Plugin-Market 的适配层。

## 11. 开放问题

1. Jamendo client_id：需到 https://devportal.jamendo.com 免费注册。
2. 塞壬唱片 API 条款：需核实其公开接口的使用条款。
3. Spotify Android SDK：是否接受"只能控制官方 App"的边界。
4. **NDK 版本**：与 nodejs-mobile 预编译库兼容的 NDK 版本需在 M8 前核实（当前预编译用 NDK r26/r27）。
5. **Node 版本**：nodejs-mobile 官方 18.x，flun fork 有 22.x；MUSE 选 18.x（稳定）还是 22.x（现代特性）？建议 18.x。
