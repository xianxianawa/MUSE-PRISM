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
import com.muse.core.player.QueueEntry
import com.muse.core.provider.ProviderRegistry
import com.muse.android.prefs.SettingsRepository
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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

    /**
     * 播放代次：每次新的点歌 / 停止 / 切平台都会递增。懒解析队列的后台协程在每次补队列前检查代次，
     * 发现已被新操作取代就立即退出，避免旧任务往新队列里塞歌。
     */
    private val playGeneration = AtomicLong(0)

    fun clearError() = _state.update { it.copy(error = null) }
    fun clearNotice() = _state.update { it.copy(notice = null) }

    /**
     * 当前来源歌单的「补齐剩余页」回调：播放页「上一首 / 下一首」从 plan 位置重新起播时，
     * 新一轮 [playProgressive] 要继续继承它，否则重新起播后 plan 又会退回已加载的那几页。
     */
    @Volatile
    private var currentLoadRemaining: (suspend (loaded: List<Song>) -> List<Song>)? = null

    /** 上一首 / 下一首从 plan 位置重新起播时要继承的补页回调；非来源歌单（单曲 / 搜索结果）时为 null */
    fun loadRemainingForPlan(): (suspend (loaded: List<Song>) -> List<Song>)? = currentLoadRemaining

    /**
     * 把 Provider 在「解析播放地址」阶段抛的错误映射成用户能据以行动的一句话。
     * 「不可见 / 已失效」（上游 404）多数不是视频真没了，而是平台对未登录 / 非粉丝 / 非会员账号的限制——
     * 提示「去登录」比「已失效」有用。阶段二验收时 B 站收藏夹已复现。
     */
    private fun describeProviderError(e: Throwable, title: String? = null): String {
        val prefix = title?.takeIf { it.isNotBlank() }?.let { "《$it》" } ?: ""
        val detail = e.message?.takeIf { it.isNotBlank() } ?: "播放失败"
        return when {
            isMembershipError(e) ->
                "${prefix}需要 VIP / SVIP 会员（或登录会员账号后播放）。${detail}"
            e is ProviderError.AuthExpired ->
                "${prefix}${detail}。请到「音乐来源」登录后重试"
            e is ProviderError.Upstream && e.code == 404 ->
                "${prefix}${detail}。可能是平台限制（需登录 / 会员 / 地区），可登录后重试或换一首"
            e is ProviderError.Unsupported -> "${prefix}${detail}。该平台不提供此内容的播放"
            e is ProviderError.RateLimited ->
                "${prefix}音源请求过于频繁（触发风控限流），请等待约 2 分钟后再试，期间不要连续切歌"
            else -> "${prefix}${detail}"
        }
    }

    /**
     * 判断解析失败是否属于「会员 / 付费」限制。
     * 各音源插件没有统一的 vip 字段（只有波点在 extensions 里给），失败文案却是稳定的：
     * QQ「may need a VIP membership」、波点「restriction: vip」、网易云/酷狗「会员 / 付费 / 数字专辑」等。
     */
    private fun isMembershipError(e: Throwable): Boolean {
        val msg = e.message ?: return false
        return MEMBERSHIP_KEYWORDS.any { msg.contains(it, ignoreCase = true) }
    }

    /** 跳过不可播歌曲时的说明：列出歌名 + 原因，≥4 首只列前 3 首 */
    private fun skippedNotice(skipped: List<Pair<Song, Throwable>>): String {
        val names = skipped.take(3).joinToString("、") { "《${it.first.title}》" }
        val more = if (skipped.size > 3) " 等 ${skipped.size} 首" else ""
        val vipCount = skipped.count { isMembershipError(it.second) }
        val reason = when {
            vipCount == skipped.size -> "需要 VIP / SVIP 会员或登录会员账号"
            vipCount > 0 -> "其中 $vipCount 首需要 VIP / SVIP 会员或登录"
            else -> "暂无可播放音源"
        }
        return "已跳过 $names$more（$reason）"
    }

    /** 播放单曲（替换队列） */
    fun play(song: Song) = playAll(listOf(song), startIndex = 0, resolvingKey = song.ref.key)

    /** 切平台 / 停止队列时调用：取消还在后台逐首补队列的任务（不再继续发出解析请求） */
    fun cancelPending() {
        playGeneration.incrementAndGet()
    }

    /**
     * 供「我的收藏」这类混合队列（本地文件 + 在线歌曲）的懒解析队列使用：
     * 开始新一轮外部播放，并作废其它仍在后台补队列的旧任务（切换平台/重新点歌时也会让旧任务失效）。
     */
    fun beginExternalPlay(): Long = playGeneration.incrementAndGet()

    /** 某轮播放是否仍是最新（旧播放的后台补队列应停止） */
    fun isCurrentPlay(generation: Long): Boolean = playGeneration.get() == generation

    /**
     * 把一首歌加入当前播放队列末尾（列表行上的「加入播放列表」入口）。
     * 只解析这一首；当前队列为空时直接开始播放它，避免加入后没有任何反馈。
     */
    fun addToQueue(song: Song, onResult: (String) -> Unit) {
        scope.launch {
            try {
                val epoch = playerController.queueEpoch.value
                val item = resolveItem(song)
                if (playerController.queueEpoch.value != epoch) {
                    onResult("播放列表已切换，未加入，请重试")
                    return@launch
                }
                if (playerController.state.value.queueSize == 0) {
                    playerController.playQueue(listOf(item), startIndex = 0)
                    queueManager.setSource(listOf(song.ref.key), 0, QueueManager.SOURCE_QUEUE)
                    onResult("已开始播放：${song.title}")
                } else {
                    playerController.appendToQueue(item)
                    queueManager.appendSourceKey(song.ref.key)
                    playerController.appendPlanEntry(
                        QueueEntry(
                            key = song.ref.key,
                            title = song.title,
                            artist = song.artist,
                            coverUrl = song.coverUrl,
                        ),
                    )
                    onResult("已加入播放列表：${song.title}")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                onResult("加入播放列表失败：${describeProviderError(e, song.title)}")
            }
        }
    }

    /**
     * 播放一组在线歌曲（专辑曲目 / 歌单曲目 / 搜索结果单曲），替换队列并从 [startIndex] 开始。
     * 全部解析完才 playQueue：任何一首解析失败则整体失败并提示（不留下半截队列）。
     */
    fun playAll(songs: List<Song>, startIndex: Int, resolvingKey: String? = null) {
        if (songs.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, songs.lastIndex)
        val generation = playGeneration.incrementAndGet()
        val epoch = playerController.queueEpoch.value
        _state.value = OnlinePlaybackState(resolving = resolvingKey ?: songs[safeIndex].ref.key)
        scope.launch {
            try {
                val items: List<MediaItem> = coroutineScope {
                    songs.map { song -> async { resolveItem(song) } }.awaitAll()
                }
                if (playGeneration.get() != generation || playerController.queueEpoch.value != epoch) return@launch
                playerController.playQueue(items, startIndex = safeIndex)
                _state.value = OnlinePlaybackState(
                    notice = if (items[safeIndex].mediaMetadata.extras?.getBoolean(EXTRA_ALTERNATIVE_SOURCE) == true) {
                        "正在使用替代音源播放"
                    } else null,
                )
            } catch (e: ProviderError) {
                if (playGeneration.get() != generation) return@launch
                _state.value = OnlinePlaybackState(error = describeProviderError(e, if (songs.size == 1) songs[0].title else null))
            } catch (e: Exception) {
                if (playGeneration.get() != generation) return@launch
                _state.value = OnlinePlaybackState(error = describeProviderError(e, if (songs.size == 1) songs[0].title else null))
            }
        }
    }

    /**
     * 懒解析队列（收藏夹 / 专辑 / 歌单 / 喜欢的音乐）：
     * 先只解析用户点的那一首，起播后后台逐首解析其余曲目并补进队列。
     *
     * 旧实现点一首歌会并发解析整张已加载列表（收藏夹 50 首 ≈ 100 个请求；B 站点一首歌要 view + playurl），
     * 加上打开收藏夹的列表翻页、启动时恢复队列的全量解析，很容易在几秒内发出上百个请求而触发 B 站 412 风控。
     * 现在：点歌只需 1~2 个请求即可出声；后续曲目串行补队列（每首解析完才发下一首），
     * 顺序上先补点的那首之后的、再补之前的（插到队首，保持原列表顺序）。
     * 单曲解析失败只跳过并提示；遇到限流只退避重试一次，仍失败就停止补队列（当前播放不受影响）。
     */
    fun playProgressive(
        songs: List<Song>,
        startIndex: Int,
        resolvingKey: String? = null,
        loadRemaining: (suspend (loaded: List<Song>) -> List<Song>)? = null,
    ) {
        if (songs.isEmpty()) return
        currentLoadRemaining = loadRemaining
        val safeIndex = startIndex.coerceIn(0, songs.lastIndex)
        val generation = playGeneration.incrementAndGet()
        val epochBefore = playerController.queueEpoch.value
        _state.value = OnlinePlaybackState(resolving = resolvingKey ?: songs[safeIndex].ref.key)
        scope.launch {
            val skipped = mutableListOf<Pair<Song, Throwable>>()
            // 来源歌单可能分页且只加载了前几页：后台把剩余页补齐后并入 plan / source，新曲目继续懒解析入队
            val allSongs = mutableListOf<Song>().apply { addAll(songs) }
            var remainingLoaded = false
            // 先把整张歌单的元数据入库：播放器里只保留前瞻窗口，重启恢复时要按 key 反查完整歌单的歌曲信息
            runCatching { songDao.upsertAll(songs.map { it.toEntity() }) }
            // 1) 先解析用户点的那一首；失败就直接报错，不静默跳歌
            val firstSong = songs[safeIndex]
            val firstItem: MediaItem = try {
                resolveItem(firstSong)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (playGeneration.get() == generation) {
                    _state.value = OnlinePlaybackState(error = describeProviderError(e, firstSong.title))
                }
                return@launch
            }
            if (playGeneration.get() != generation || playerController.queueEpoch.value != epochBefore) return@launch
            playerController.playQueue(listOf(firstItem), startIndex = 0)
            val epoch = playerController.queueEpoch.value
            // 记住完整来源歌单：播放器里只有前瞻窗口，重启恢复时靠它重建整张歌单的上下文
            queueManager.setSource(songs.map { it.ref.key }, safeIndex, QueueManager.SOURCE_ONLINE)
            // 播放列表面板展示整张歌单（未解析的曲目也列出；点它们会从该位置重新起播）
            playerController.setQueuePlan(
                allSongs.map { QueueEntry(key = it.ref.key, title = it.title, artist = it.artist, coverUrl = it.coverUrl) },
            )
            var afterCursor = safeIndex + 1
            var beforeCursor = safeIndex - 1
            _state.value = OnlinePlaybackState(
                notice = if (firstItem.mediaMetadata.extras?.getBoolean(EXTRA_ALTERNATIVE_SOURCE) == true) {
                    "正在使用替代音源播放"
                } else null,
            )

            suspend fun appendAhead(limit: Int): Boolean {
                var count = 0
                while (count < limit && afterCursor < allSongs.size) {
                    val index = afterCursor
                    when (val r = appendOne(allSongs[index], generation, epoch, prepend = false)) {
                        is AppendResult.Appended -> { afterCursor = index + 1; count += 1 }
                        is AppendResult.Skipped -> {
                            skipped += allSongs[index] to r.error
                            afterCursor = index + 1
                            count += 1
                        }
                        is AppendResult.Stopped -> {
                            if (playGeneration.get() == generation && playerController.queueEpoch.value == epoch) {
                                _state.update { it.copy(notice = appendStoppedNotice(r.error)) }
                            }
                            return false
                        }
                        AppendResult.Cancelled -> return false
                    }
                }
                return playGeneration.get() == generation && playerController.queueEpoch.value == epoch
            }

            suspend fun prependBehind(limit: Int): Boolean {
                var count = 0
                while (count < limit && beforeCursor >= 0) {
                    val index = beforeCursor
                    when (val r = appendOne(allSongs[index], generation, epoch, prepend = true)) {
                        is AppendResult.Appended -> { beforeCursor = index - 1; count += 1 }
                        is AppendResult.Skipped -> {
                            skipped += allSongs[index] to r.error
                            beforeCursor = index - 1
                            count += 1
                        }
                        is AppendResult.Stopped -> {
                            if (playGeneration.get() == generation && playerController.queueEpoch.value == epoch) {
                                _state.update { it.copy(notice = appendStoppedNotice(r.error)) }
                            }
                            return false
                        }
                        AppendResult.Cancelled -> return false
                    }
                }
                return playGeneration.get() == generation && playerController.queueEpoch.value == epoch
            }

            /** 把后台补齐的剩余页并入 plan / source（去重后按原顺序追加），返回新增数 */
            suspend fun mergeRemaining(): Int {
                if (loadRemaining == null || remainingLoaded) return 0
                return try {
                    remainingLoaded = true
                    // 回调拿到当前已知的全部曲目（含前几轮补页的），返回完整列表；以「新列表减去已知」决定新增
                    val known = allSongs.toList()
                    val merged = withTimeout(REMAINING_TIMEOUT_MS) { loadRemaining(known) }
                    val existing = allSongs.mapTo(HashSet()) { it.ref.key }
                    val fresh = merged.filter { it.ref.key !in existing }
                    if (fresh.isEmpty()) return 0
                    runCatching { songDao.upsertAll(fresh.map { it.toEntity() }) }
                    allSongs += fresh
                    playerController.setQueuePlan(
                        allSongs.map { QueueEntry(key = it.ref.key, title = it.title, artist = it.artist, coverUrl = it.coverUrl) },
                    )
                    queueManager.setSource(allSongs.map { it.ref.key }, playerController.state.value.planIndex, QueueManager.SOURCE_ONLINE)
                    fresh.size
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (playGeneration.get() == generation) {
                        _state.update { it.copy(notice = "后续曲目未加入播放列表：${e.message ?: "读取失败"}（当前播放不受影响）") }
                    }
                    0
                }
            }

            // 2) 前瞻窗口：先只解析点的那首附近少量曲目（后 4 首、前 2 首），不再点一首就解析整张列表；
            //    之后随播放推进（或用户按上一首/下一首）再逐批补队列，保证「播放全部」能连续播完。
            if (!appendAhead(LOOKAHEAD_AHEAD)) return@launch
            if (!prependBehind(LOOKAHEAD_BEFORE)) return@launch
            if (skipped.isNotEmpty()) _state.update { it.copy(notice = skippedNotice(skipped)) }

            // 3) 补齐来源歌单剩余页（若有）：每页 1 个元数据请求，不解析音频；并入 plan 后播放列表显示真实总数，
            //    新曲目继续由下面的循环懒解析入队
            mergeRemaining()
            if (playGeneration.get() != generation || playerController.queueEpoch.value != epoch) return@launch

            while (true) {
                if (playGeneration.get() != generation || playerController.queueEpoch.value != epoch) return@launch
                val st = playerController.state.value
                if (afterCursor >= allSongs.size && beforeCursor < 0) {
                    if (skipped.isNotEmpty()) _state.update { it.copy(notice = skippedNotice(skipped)) }
                    return@launch
                }
                if (afterCursor < allSongs.size && st.queueIndex >= st.queueSize - REFILL_WHEN_LEFT) {
                    if (!appendAhead(LOOKAHEAD_AHEAD)) return@launch
                    if (skipped.isNotEmpty()) _state.update { it.copy(notice = skippedNotice(skipped)) }
                } else if (beforeCursor >= 0 && st.queueIndex <= BACKFILL_WHEN_INDEX) {
                    if (!prependBehind(LOOKAHEAD_BEFORE)) return@launch
                    if (skipped.isNotEmpty()) _state.update { it.copy(notice = skippedNotice(skipped)) }
                }
                delay(QUEUE_POLL_MS)
            }
        }
    }

    private sealed interface AppendResult {
        data object Appended : AppendResult
        data class Skipped(val error: Throwable) : AppendResult
        data class Stopped(val error: Throwable) : AppendResult
        data object Cancelled : AppendResult
    }

    /** 解析一首歌并补进当前队列；限流时只受控重试一次 */
    private suspend fun appendOne(song: Song, generation: Long, epoch: Long, prepend: Boolean): AppendResult {
        var rateLimitRetried = false
        while (true) {
            if (playGeneration.get() != generation || playerController.queueEpoch.value != epoch) return AppendResult.Cancelled
            try {
                val item = resolveItem(song)
                if (playGeneration.get() != generation || playerController.queueEpoch.value != epoch) return AppendResult.Cancelled
                if (prepend) playerController.prependToQueue(item) else playerController.appendToQueue(item)
                return AppendResult.Appended
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                when (e) {
                    is ProviderError.RateLimited -> {
                        if (!rateLimitRetried) {
                            rateLimitRetried = true
                            delay(RATE_LIMIT_BACKOFF_MS)
                            continue
                        }
                        return AppendResult.Stopped(e)
                    }
                    is ProviderError.AuthExpired -> return AppendResult.Stopped(e)
                    else -> return AppendResult.Skipped(e)
                }
            }
        }
    }

    private fun appendStoppedNotice(error: Throwable): String = when (error) {
        is ProviderError.RateLimited -> "后续曲目暂未加入队列：音源限流，请稍后再试（当前播放不受影响）"
        is ProviderError.AuthExpired -> "后续曲目暂未加入队列：${error.message}，请到「音乐来源」重新登录"
        else -> "后续曲目暂未加入队列：${error.message ?: "解析失败"}"
    }

    /**
     * 容错版 [playAll]：「喜欢的音乐」这类歌单难免混有 VIP / 无音源曲目，其余照播。
     * - 用户点的那首（[startIndex]）播不了 → 明确提示原因（VIP/SVIP/登录/无音源），**不静默跳到下一首**
     * - 队列里其他曲目播不了 → 跳过，提示里列出歌名与原因
     */
    fun playAllSkippingUnavailable(songs: List<Song>, startIndex: Int) {
        if (songs.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, songs.lastIndex)
        val generation = playGeneration.incrementAndGet()
        val epoch = playerController.queueEpoch.value
        _state.value = OnlinePlaybackState(resolving = songs[safeIndex].ref.key)
        scope.launch {
            runCatching { songDao.upsertAll(songs.map { it.toEntity() }) }
            val resolved = mutableListOf<Pair<Int, MediaItem>>()
            val skippedSongs = mutableListOf<Pair<Song, Throwable>>()
            // 逐首串行解析：失败的立即跳过，不会像 awaitAll 那样一首失败把其余响应丢成 unrouted
            for ((index, song) in songs.withIndex()) {
                try {
                    resolved += index to resolveItem(song)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    skippedSongs += song to e
                }
            }
            // 用户点的那首播不了（VIP / 会员 / 无音源）：明确提示，不静默跳到下一首
            val clickedFailure = skippedSongs.firstOrNull { it.first.ref.key == songs[safeIndex].ref.key }
            if (playGeneration.get() != generation || playerController.queueEpoch.value != epoch) return@launch
            if (clickedFailure != null) {
                _state.value = OnlinePlaybackState(
                    error = describeProviderError(clickedFailure.second, clickedFailure.first.title),
                )
                return@launch
            }
            if (resolved.isEmpty()) {
                val (song, err) = skippedSongs.firstOrNull() ?: return@launch
                _state.value = OnlinePlaybackState(
                    error = describeProviderError(err, song.title),
                )
                return@launch
            }
            // 起播位置：按原始下标对齐（前面若有被跳过的歌也不会错位）
            val start = resolved.indexOfFirst { it.first == safeIndex }.coerceAtLeast(0)
            playerController.playQueue(resolved.map { it.second }, startIndex = start)
            queueManager.setSource(songs.map { it.ref.key }, safeIndex, QueueManager.SOURCE_ONLINE)
            playerController.setQueuePlan(
                songs.map { QueueEntry(key = it.ref.key, title = it.title, artist = it.artist, coverUrl = it.coverUrl) },
            )
            _state.value = OnlinePlaybackState(
                notice = when {
                    skippedSongs.isNotEmpty() -> skippedNotice(skippedSongs)
                    resolved[start].second.mediaMetadata.extras?.getBoolean(EXTRA_ALTERNATIVE_SOURCE) == true -> "正在使用替代音源播放"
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
        /** 后台补队列遇到限流时的单次退避（只重试一次，避免加重风控） */
        const val RATE_LIMIT_BACKOFF_MS = 3_000L
        /** 懒解析前瞻窗口：点歌后只预解析后面几首、前面几首，其余随播放推进逐批补 */
        const val LOOKAHEAD_AHEAD = 4
        const val LOOKAHEAD_BEFORE = 2
        /** 距离队尾还剩几首时补下一批；当前位置到队首 1 首以内时补前面的曲目 */
        const val REFILL_WHEN_LEFT = 2
        const val BACKFILL_WHEN_INDEX = 1
        const val QUEUE_POLL_MS = 800L
        /** 「下一首」请求后的短轮询间隔 */
        const val NEXT_RESPONSE_DELAY_MS = 150L
        /** 补齐来源歌单剩余页的总超时 */
        const val REMAINING_TIMEOUT_MS = 60_000L
        /** 会员 / 付费限制常见关键词（插件原始错误文案） */
        val MEMBERSHIP_KEYWORDS = listOf(
            "vip", "svip", "会员", "付费", "购买", "数字专辑", "试听", "仅限",
            "membership", "privilege", "premium", "paid", "restriction",
        )
    }
}
