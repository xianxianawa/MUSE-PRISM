package com.muse.core.model

import kotlinx.serialization.Serializable

/**
 * Provider 能力声明（借鉴 Rhine ProviderCapabilities）。
 * 没有实现的能力不得声明为 true；UI 据此决定显示哪些入口。
 */
data class ProviderCapabilities(
    val search: Boolean = false,
    val searchSuggest: Boolean = false,
    val detail: Boolean = false,
    /** Provider 提供可播放的音频资源（规范 6.5 节 A 类） */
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
    /** 是否允许对音源做磁盘缓存（逆向 Provider 应为 false，见许可证审计 §7.2） */
    val diskCacheAllowed: Boolean = true,
) {
    /** 播放模式：UI 必须据此如实区分 */
    val playMode: PlayMode
        get() = when {
            playback -> PlayMode.INTERNAL
            officialPlayback -> PlayMode.OFFICIAL_APP
            preview -> PlayMode.PREVIEW_ONLY
            else -> PlayMode.INFO_ONLY
        }
}

/** 播放模式（规范 6.5 节四类的 Kotlin 表示） */
enum class PlayMode {
    /** A：MUSE 内部播放 */
    INTERNAL,
    /** B：官方客户端控制 */
    OFFICIAL_APP,
    /** C：仅试听 */
    PREVIEW_ONLY,
    /** C：仅信息获取 */
    INFO_ONLY,
}

/** 音质归一化 tier（core 不做平台音质翻译） */
@Serializable
enum class QualityTier { STANDARD, HQ, LOSSLESS, HIRES, MASTER, ORIGINAL }

@Serializable
data class QualityOption(
    val id: String,
    val label: String,
    val tier: QualityTier,
)

@Serializable
enum class LoginMethodType { QR, SMS, PASSWORD, TOKEN }

@Serializable
data class LoginMethod(
    val id: String,
    val type: LoginMethodType,
    val label: String,
)

enum class ProviderKind { BUILTIN, OFFICIAL, OPEN_LICENSED, REVERSE_API, OFFICIAL_SDK }

/** Provider 的静态描述（Kotlin 数据类，对应 Rhine 的 manifest） */
@Serializable
data class ProviderDescriptor(
    val id: String,
    val displayName: String,
    val kind: ProviderKind,
    val version: String,
    val qualityOptions: List<QualityOption> = emptyList(),
    val loginMethods: List<LoginMethod> = emptyList(),
    /** 封面/音频域名白名单（空表示不限制） */
    val mediaHosts: List<String> = emptyList(),
    /** 展示顺序（plugin.json display.order），平台切换器按它排序；越小越靠前 */
    val order: Int = 100,
    /** 一句话能力描述（plugin.json display.detail）；「音乐来源」页卡片用 */
    val detail: String? = null,
    /** 发布者（manifest.publisher） */
    val publisher: String? = null,
)

/** 解析后的播放源 */
@Serializable
data class PlaybackSource(
    val url: String,
    val format: String? = null,
    val tier: QualityTier = QualityTier.STANDARD,
    val qualityId: String? = null,
    val bitrateKbps: Int? = null,
    val isPreview: Boolean = false,
    val expiresAtMs: Long? = null,
    /** 是否来自 UnblockNeteaseMusic 等替代音源（UI 必须显示"替代音源"） */
    val isAlternative: Boolean = false,
)

@Serializable
data class ProviderAccount(
    val uid: String,
    val nickname: String,
    val avatarUrl: String? = null,
    val isVip: Boolean = false,
)

/** 扫码登录会话：[qrImage] 是 data URL（`data:image/png;base64,...`），[key] 用于后续轮询 */
@Serializable
data class QrLoginSession(
    val qrUrl: String,
    val qrImage: String,
    val key: String,
    val expiresInMs: Long = 5 * 60 * 1000,
)

/** 扫码轮询结果 */
sealed class QrPollResult {
    /** 等待扫码 */
    data object Waiting : QrPollResult()
    /** 已扫码，等待用户在手机上确认 */
    data object Scanned : QrPollResult()
    /** 二维码已过期，需重新 begin */
    data object Expired : QrPollResult()
    /** 登录成功，凭据已由 Provider 写入 CredentialStore */
    data class Success(val account: ProviderAccount) : QrPollResult()
}

@Serializable
data class Health(
    val ok: Boolean,
    val latencyMs: Long? = null,
    val message: String? = null,
)

/**
 * Provider 错误（借鉴 Rhine ProviderErrorShape）。
 * 所有 Provider 异常在 Registry 层统一转为此类型，UI 不接触原始异常。
 */
sealed class ProviderError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** 本机没网 / DNS / 连接失败。与 [Upstream] 分开是为了让 UI 提示「检查网络」而不是「读取失败（502）」 */
    class Network(message: String = "网络连接失败，请检查网络后重试", cause: Throwable? = null) : ProviderError(message, cause)
    /** [message] 为空时用通用文案；插件可以给更具体的提示（如"这首歌需要登录"） */
    class AuthExpired(message: String = "登录已过期") : ProviderError(message)
    class RateLimited(val retryAfterMs: Long) : ProviderError("请求过于频繁")
    class Unsupported(val operation: String) : ProviderError("不支持的操作: $operation")
    class Upstream(val code: Int, message: String) : ProviderError(message)
    class InvalidArgument(message: String) : ProviderError(message)
    class Timeout : ProviderError("请求超时")

    val isRetryable: Boolean
        get() = this is Network || this is RateLimited || this is Timeout
}
