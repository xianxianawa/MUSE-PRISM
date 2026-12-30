package com.muse.android.playback

import androidx.media3.common.MediaItem
import com.muse.core.database.dao.SongDao
import com.muse.core.database.entity.toEntity
import com.muse.core.model.PlaybackSource
import com.muse.core.model.ProviderError
import com.muse.core.model.Song
import com.muse.core.model.key
import com.muse.core.player.EXTRA_ALTERNATIVE_SOURCE
import com.muse.core.player.PlayerController
import com.muse.core.player.QueueManager
import com.muse.core.provider.ProviderRegistry
import com.muse.android.prefs.SettingsRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

/** 在线解析播放的 UI 状态（搜索单曲 / 专辑整张共用） */
data class OnlinePlaybackState(
    /** 正在解析的 key：单曲是 song.ref.key，整专辑是专辑 ref.key */
    val resolving: String? = null,
    /** 最近一次失败提示；UI 显示后调 [OnlinePlaybackController.clearError] */
    val error: String? = null,
    /** 最近一次成功播放的提示（如"正在使用替代音源播放"） */
    val notice: String? = null,
)

/**
 * 在线歌曲播放：解析 URL → 入库 → 入队 → 播放。
 *
 * 从 SearchViewModel.play() 抽出来，M9 专辑详情页"播放整张"也走这里。
 * - 在线歌曲先 upsert 到 songs 表：歌词 / 播放历史都通过 songs 表查元数据
 * - 整专辑入队时并发解析所有曲目，用 [resolveSemaphore] 限流（专辑通常 ≤ 20 首；
 *   wav / flac 直链带时效签名，不能提前缓存太久，所以入队时一次性解析）
 */
@Singleton
class OnlinePlaybackController @Inject constructor(
    private val providerRegistry: ProviderRegistry,
    private val playerController: PlayerController,
    private val queueManager: QueueManager,
    private val songDao: SongDao,
    private val settings: SettingsRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow(OnlinePlaybackState())
    val state: StateFlow<OnlinePlaybackState> = _state.asStateFlow()

    private val resolveSemaphore = Semaphore(permits = 3)

    fun clearError() = _state.update { it.copy(error = null) }
    fun clearNotice() = _state.update { it.copy(notice = null) }

    /**
     * 把 Provider 在「解析播放地址」阶段抛的错误映射成用户能据以行动的一句话。
     * 「不可见 / 已失效」（上游 404）多数不是视频真没了，而是平台对未登录 / 非粉丝 / 非会员账号的限制——
     * 提示「去登录」比「已失效」有用。阶段二验收时 B 站收藏夹已复现。
     */
    private fun describeProviderError(e: ProviderError): String = when {
        e is ProviderError.AuthExpired -> "${e.message}。请到「我的 → 音乐来源」登录后重试"
        e is ProviderError.Upstream && e.code == 404 -> "${e.message}。可能是平台限制（需登录 / 会员 / 地区），可登录后重试或换一首"
        e is ProviderError.Unsupported -> "${e.message}。该平台不提供此内容的播放"
        e is ProviderError.RateLimited -> "${e.message}，请稍后再试"
        else -> e.message ?: "播放失败"
    }

    /** 播放单曲（替换队列） */
    fun play(song: Song) = playAll(listOf(song), startIndex = 0, resolvingKey = song.ref.key)

    /**
     * 播放一组在线歌曲（专辑曲目 / 歌单曲目 / 搜索结果单曲），替换队列并从 [startIndex] 开始。
     * 全部解析完才 playQueue：任何一首解析失败则整体失败并提示（不留下半截队列）。
     */
    fun playAll(songs: List<Song>, startIndex: Int, resolvingKey: String? = null) {
        if (songs.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, songs.lastIndex)
        _state.value = OnlinePlaybackState(resolving = resolvingKey ?: songs[safeIndex].ref.key)
        scope.launch {
            try {
                val items: List<MediaItem> = coroutineScope {
                    songs.map { song -> async { resolveItem(song) } }.awaitAll()
                }
                playerController.playQueue(items, startIndex = safeIndex)
                _state.value = OnlinePlaybackState(
                    notice = if (items[safeIndex].mediaMetadata.extras?.getBoolean(EXTRA_ALTERNATIVE_SOURCE) == true) {
                        "正在使用替代音源播放"
                    } else null,
                )
            } catch (e: ProviderError) {
                _state.value = OnlinePlaybackState(error = describeProviderError(e))
            } catch (e: Exception) {
                _state.value = OnlinePlaybackState(error = e.message ?: "播放失败")
            }
        }
    }

    /**
     * 容错版 [playAll]：解析失败（VIP / 无音源）的曲目跳过，其余照播；全部失败才报错。
     * 「喜欢的音乐」这类用户歌单难免混有 VIP 曲，不能因为一首播不了就整组放弃。
     */
    fun playAllSkippingUnavailable(songs: List<Song>, startIndex: Int) {
        if (songs.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, songs.lastIndex)
        _state.value = OnlinePlaybackState(resolving = songs[safeIndex].ref.key)
        scope.launch {
            val resolved = mutableListOf<MediaItem>()
            var skipped = 0
            var lastError: Throwable? = null
            // 逐首串行解析：失败的立即跳过，不会像 awaitAll 那样一首失败把其余响应丢成 unrouted
            for (song in songs) {
                try {
                    resolved += resolveItem(song)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: ProviderError) {
                    skipped++
                    lastError = e
                } catch (e: Exception) {
                    skipped++
                    lastError = e
                }
            }
            if (resolved.isEmpty()) {
                _state.value = OnlinePlaybackState(
                    error = (lastError as? ProviderError)?.let(::describeProviderError) ?: lastError?.message ?: "播放失败",
                )
                return@launch
            }
            // 起播位置：原 startIndex 那首被跳过时，退到第一首可播的
            val start = if (safeIndex < songs.size && resolved.size == songs.size) safeIndex else 0
            playerController.playQueue(resolved, startIndex = start)
            _state.value = OnlinePlaybackState(
                notice = when {
                    skipped > 0 -> "$skipped 首无法播放，已跳过"
                    resolved[start].mediaMetadata.extras?.getBoolean(EXTRA_ALTERNATIVE_SOURCE) == true -> "正在使用替代音源播放"
                    else -> null
                },
            )
        }
    }

    /**
     * 入库 + resolvePlayback + 构造 MediaItem。本地歌不走这里（由 QueueManager.toMediaItem 直接构造）。
     * 公开给 [PlaybackSessionRestorer] 在启动时重建队列用。
     */
    suspend fun buildMediaItem(song: Song): MediaItem = resolveItem(song)

    private suspend fun resolveItem(song: Song): MediaItem {
        songDao.upsert(song.toEntity())
        // 音质档位：用户在播放页选的（按平台存）；没选就传 null 让插件用默认档。
        // 所选档位若不在该插件 quality.options 里（换插件 / 版本变化），同样回退默认档。
        val qualityId = settings.playbackQualityNow(song.ref.providerId)
            ?.takeIf { q ->
                providerRegistry.get(song.ref.providerId)
                    ?.descriptor?.qualityOptions?.none { it.id == q } != true
            }
        val source: PlaybackSource = resolveSemaphore.withPermit {
            withTimeout(RESOLVE_TIMEOUT_MS) {
                providerRegistry.call(song.ref.providerId) {
                    resolvePlayback(song.ref, qualityId = qualityId)
                } ?: throw ProviderError.Unsupported("该歌曲暂无可播放的音源")
            }
        }
        return queueManager.toStreamMediaItem(
            key = song.ref.key,
            title = song.title,
            artist = song.artist,
            album = song.album,
            coverUrl = song.coverUrl,
            durationMs = song.durationMs,
            streamUrl = source.url,
            mimeType = mimeTypeOf(source.format),
            isAlternative = source.isAlternative,
        )
    }

    private fun mimeTypeOf(format: String?): String = when (format?.lowercase()) {
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "m4a", "aac" -> "audio/mp4"
        "ogg" -> "audio/ogg"
        else -> "audio/mpeg"
    }

    private companion object {
        const val RESOLVE_TIMEOUT_MS = 15_000L
    }
}
