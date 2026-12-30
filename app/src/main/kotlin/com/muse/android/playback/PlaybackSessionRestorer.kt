package com.muse.android.playback

import android.util.Log
import androidx.media3.common.MediaItem
import com.muse.core.database.dao.SongDao
import com.muse.core.database.entity.SongEntity
import com.muse.core.model.EntityKind
import com.muse.core.model.EntityRef
import com.muse.core.model.ProviderError
import com.muse.core.model.Song
import com.muse.core.player.PlayerController
import com.muse.core.player.QueueManager
import com.muse.core.player.QueueEntry
import com.muse.core.plugin.PluginRegistry
import com.muse.core.provider.ProviderRegistry
import com.muse.core.provider.ProviderState
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 启动时恢复上次会话（用户决策：打开就是播放页，显示上次内容，**暂停态**，点播放才出声）。
 *
 * 流程：[QueueManager.loadSnapshot] 拿到来源歌单（或队列）key 顺序 + 下标 + 进度 → `songs` 表反查 [Song] →
 * 本地歌直接构造 MediaItem，在线歌重新 `resolvePlayback`（URL 带时效签名，不能存）→
 * [PlayerController.restoreQueue] 摆好队列，**playWhenReady = false**。
 *
 * 关键修复（v0.2.0，用户反馈「关掉再打开还是得重新挑歌」）：
 * - 冷启动时 Node 插件要十几秒才加载完，旧实现恢复跑得太早，当前在线曲解析直接抛
 *   `未知 Provider: bilibili`，异常被静默吞掉 → 整个会话丢失，页面只剩「未知曲目」。
 *   现在先等对应音源 READY（带超时），失败再重试；期间播放页显示「正在恢复上次播放…」。
 * - 播放器里只有前瞻窗口的几首；来源歌单的完整 key 顺序存在会话里，恢复时重建窗口，
 *   并在后台随播放继续补队列（和点歌时的前瞻逻辑一致），所以**上次播放的整张歌单都能接着播**。
 * - 当前曲确实无法解析（下架 / 会员 / 限流）时不再放弃整个会话：尝试附近能播的曲目，
 *   至少把歌单和队列恢复出来；实在不行保留快照，下次启动再试。
 * - 任何一步都不影响用户新点的歌：恢复期间用户若已开始播放（queueEpoch 变化），立即放弃恢复。
 */
@Singleton
class PlaybackSessionRestorer @Inject constructor(
    private val playerController: PlayerController,
    private val queueManager: QueueManager,
    private val songDao: SongDao,
    private val online: OnlinePlaybackController,
    private val providerRegistry: ProviderRegistry,
    private val pluginRegistry: PluginRegistry,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false
    private var lookaheadJob: Job? = null
    /** 本次恢复期间的 songs 表缓存（来源歌单可能上千首，按需查，避免一次 IN 查询超 SQLite 变量上限） */
    private val entities = HashMap<String, SongEntity?>()

    /** 每个进程只跑一次 */
    fun restoreOnce() {
        synchronized(this) {
            if (started) return
            started = true
        }
        // 等 MediaController 连上 Service 再摆队列，否则 restoreQueue 里 controller 还是 null
        playerController.whenConnected {
            scope.launch { runCatching { restore() }.onFailure { Log.w(TAG, "restore session failed", it) } }
        }
    }

    private suspend fun restore() {
        entities.clear()
        val snap = queueManager.loadSnapshot() ?: return
        val startEpoch = playerController.queueEpoch.value
        playerController.setRestoring(true)
        try {
            val restored = restoreSnapshot(snap, startEpoch)
            if (!restored) Log.w(TAG, "restore session failed: no playable item")
        } finally {
            playerController.setRestoring(false)
        }
    }

    private suspend fun restoreSnapshot(snap: QueueManager.Snapshot, startEpoch: Long): Boolean {
        val keys = snap.keys
        if (keys.isEmpty()) return false
        val wantIdx = snap.index.coerceIn(0, keys.lastIndex)

        // 1) 当前曲必须可解析；解析失败时退而求其次找附近能播的曲目，至少别丢掉整个歌单
        val (anchorIdx, anchorItem) = resolveAnchor(keys, wantIdx, startEpoch) ?: return false
        if (playerController.queueEpoch.value != startEpoch) {
            Log.i(TAG, "skip restore: user started playback")
            return false
        }

        // 2) 只解析当前曲附近的少量在线曲目（后 5 / 前 2），本地曲目零成本保留；
        //    来源歌单的其余曲目由后台前瞻循环随播放逐批补，避免启动瞬间打满音源风控。
        val before = ArrayList<MediaItem>()
        val after = ArrayList<MediaItem>()
        var onlineBefore = 0
        var onlineAfter = 0
        var beforeCursor = anchorIdx
        var afterCursor = anchorIdx

        var i = anchorIdx + 1
        while (i < keys.size) {
            if (playerController.queueEpoch.value != startEpoch) return false
            val entity = entityAt(keys[i])
            if (entity != null) {
                if (!entity.isLocal && onlineAfter >= MAX_ONLINE_AFTER) break
                buildCatching(entity)?.let { after += it }
                if (!entity.isLocal) onlineAfter += 1
            }
            afterCursor = i
            i += 1
        }

        var j = anchorIdx - 1
        while (j >= 0) {
            if (playerController.queueEpoch.value != startEpoch) return false
            val entity = entityAt(keys[j])
            if (entity != null) {
                if (!entity.isLocal && onlineBefore >= MAX_ONLINE_BEFORE) break
                buildCatching(entity)?.let { before.add(0, it) }
                if (!entity.isLocal) onlineBefore += 1
            }
            beforeCursor = j
            j -= 1
        }

        if (playerController.queueEpoch.value != startEpoch) return false
        val items = before + anchorItem + after
        val startPos = if (anchorIdx == wantIdx) snap.positionMs.coerceAtLeast(0L) else 0L
        if (snap.fromSource) {
            // 先写回来源歌单上下文，restoreQueue 触发的快照持久化会按当前曲更新 sourceIndex
            queueManager.setSource(keys, anchorIdx, snap.sourceKind)
        }
        playerController.restoreQueue(items, before.size, startPos)
        if (snap.fromSource) {
            // 播放列表面板展示整张歌单：未解析的曲目也保留歌名/歌手/封面，点它时再从该位置起播
            playerController.setQueuePlan(buildPlanEntries(keys))
        }
        val epoch = playerController.queueEpoch.value
        Log.i(
            TAG,
            "restored ${items.size} items from ${if (snap.fromSource) "playlist(${keys.size})" else "queue(${keys.size})"}," +
                " index=${before.size}, anchor=$anchorIdx, pos=${startPos}ms",
        )

        if (snap.fromSource) {
            // 3) 后台继续前瞻补队列：用户点播放后，整张歌单会像正常点歌一样一直播下去
            lookaheadJob?.cancel()
            lookaheadJob = scope.launch {
                try {
                    runLookahead(keys, afterCursor + 1, beforeCursor - 1, epoch)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "lookahead failed", e)
                }
            }
        }
        return true
    }

    /**
     * 选恢复起点：优先保存的当前曲（等插件就绪 + 重试）；实在不行依次试后面几首 / 前面几首，
     * 用能播的那首作为恢复后的当前曲（进度归零）。
     */
    private suspend fun resolveAnchor(
        keys: List<String>,
        wantIdx: Int,
        startEpoch: Long,
    ): Pair<Int, MediaItem>? {
        val candidates = ArrayList<Pair<Int, Int>>()
        candidates += wantIdx to MAX_RESOLVE_ATTEMPTS
        for (d in 1..FALLBACK_AHEAD) if (wantIdx + d in keys.indices) candidates += (wantIdx + d) to 1
        for (d in 1..FALLBACK_BEHIND) if (wantIdx - d in keys.indices) candidates += (wantIdx - d) to 1
        for ((idx, attempts) in candidates) {
            if (playerController.queueEpoch.value != startEpoch) return null
            val entity = entityAt(keys[idx]) ?: continue
            val item = resolveWithRetry(entity, startEpoch, attempts) ?: continue
            if (idx != wantIdx) Log.w(TAG, "saved current ${keys[wantIdx]} unavailable, fallback to ${keys[idx]}")
            return idx to item
        }
        return null
    }

    /**
     * 等对应音源插件真正就绪。
     * 冷启动顺序：Application.onCreate → ProviderRegistry.initialize()（内置）→ NodeProviderManager.start()
     * → Node worker 加载全部插件（几秒~二十几秒）→ 注册 NodeProvider READY。旧实现在这之前就解析，必然失败。
     */
    private suspend fun awaitProviderReady(providerId: String) {
        if (providerRegistry.statusOf(providerId).state == ProviderState.READY) return
        val startedAt = System.currentTimeMillis()
        val done = withTimeoutOrNull(PROVIDER_WAIT_MS) {
            providerRegistry.status.first { st ->
                val s = st[providerId]
                when {
                    s?.state == ProviderState.READY -> true
                    s?.state == ProviderState.ERROR -> true
                    // 插件已被卸载 / 禁用：不必白等，交给后面的解析去报错并走兜底
                    pluginRegistry.revision.value > 0 &&
                        pluginRegistry.enabled.none { it.manifest.id == providerId } -> true
                    else -> false
                }
            }
        }
        val state = providerRegistry.statusOf(providerId).state
        when {
            done == null -> Log.w(TAG, "provider $providerId not ready after ${PROVIDER_WAIT_MS}ms, try anyway")
            state == ProviderState.READY -> Log.i(TAG, "provider $providerId ready after ${System.currentTimeMillis() - startedAt}ms")
            else -> Log.w(TAG, "provider $providerId state=$state after ${System.currentTimeMillis() - startedAt}ms")
        }
    }

    private suspend fun resolveWithRetry(entity: SongEntity, startEpoch: Long, attempts: Int): MediaItem? {
        if (playerController.queueEpoch.value != startEpoch) return null
        if (!entity.isLocal) awaitProviderReady(entity.providerId)
        if (playerController.queueEpoch.value != startEpoch) return null
        val maxAttempts = attempts.coerceAtLeast(1)
        var lastError: Throwable? = null
        for (attempt in 1..maxAttempts) {
            if (playerController.queueEpoch.value != startEpoch) return null
            try {
                return buildItem(entity)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "resolve ${entity.key} attempt $attempt/$maxAttempts failed: ${e.message}")
                if (attempt >= maxAttempts || !isRetryable(e)) break
                delay(if (e is ProviderError.RateLimited) RATE_LIMIT_BACKOFF_MS else RETRY_BACKOFF_MS * attempt)
                if (!entity.isLocal) awaitProviderReady(entity.providerId)
            }
        }
        lastError?.let { Log.w(TAG, "resolve ${entity.key} failed: ${it.message}") }
        return null
    }

    /** 网络 / 限流 / 超时 / 风控类 5xx 值得重试；下架、无音源、未登录这类重试也没用 */
    private fun isRetryable(e: Throwable): Boolean = when (e) {
        is ProviderError.Network, is ProviderError.RateLimited, is ProviderError.Timeout -> true
        is ProviderError.Upstream -> e.code == 412 || e.code == 429 || e.code >= 500
        else -> false
    }

    private suspend fun buildCatching(entity: SongEntity): MediaItem? = try {
        buildItem(entity)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.i(TAG, "skip ${entity.key}: ${e.message}")
        null
    }

    private suspend fun entityAt(key: String): SongEntity? {
        if (entities.containsKey(key)) return entities[key]
        val e = runCatching { songDao.getByKey(key) }.getOrNull()
        entities[key] = e
        return e
    }

    /** 给播放列表面板用的完整歌单条目（分块查表，避免一次 IN 查询超过 SQLite 变量上限） */
    private suspend fun buildPlanEntries(keys: List<String>): List<QueueEntry> {
        val map = HashMap<String, SongEntity>()
        keys.chunked(300).forEach { chunk ->
            runCatching { songDao.getByKeys(chunk) }.getOrNull()?.forEach { map[it.key] = it }
        }
        return keys.mapNotNull { k ->
            map[k]?.let { QueueEntry(key = k, title = it.title, artist = it.artist, coverUrl = it.coverUrl) }
        }
    }

    /** 本地歌直接用文件 Uri；在线歌要重新 resolvePlayback（URL 带时效签名） */
    private suspend fun buildItem(e: SongEntity): MediaItem =
        if (e.isLocal) {
            queueManager.toMediaItem(
                key = e.key,
                title = e.title,
                artist = e.artist,
                album = e.album,
                coverUrl = e.coverUrl,
                durationMs = e.durationMs,
                localPath = e.localPath,
                contentUri = e.contentUri,
            )
        } else {
            online.buildMediaItem(toSong(e))
        }

    private fun toSong(e: SongEntity): Song = Song(
        ref = EntityRef(e.providerId, EntityKind.SONG, e.remoteId),
        title = e.title,
        translatedTitle = e.translatedTitle,
        artist = e.artist,
        album = e.album,
        coverUrl = e.coverUrl,
        durationMs = e.durationMs,
        releaseDate = e.releaseDate,
        wiki = e.wiki,
        isPreview = e.isPreview,
    )

    /**
     * 恢复后的前瞻补队列：只补当前曲之后 4 首 / 之前 2 首，随播放推进逐批补，逻辑与点歌时一致。
     * 遇到限流 / 登录失效就停止（保留当前播放），单首失败跳过；队列被用户换掉（epoch 变化）立即退出。
     */
    private suspend fun runLookahead(sourceKeys: List<String>, afterStart: Int, beforeStart: Int, epoch: Long) {
        var after = afterStart
        var before = beforeStart

        fun active(): Boolean = playerController.queueEpoch.value == epoch

        suspend fun fillOne(index: Int, prepend: Boolean): Boolean {
            val key = sourceKeys.getOrNull(index) ?: return true
            val entity = entityAt(key) ?: return true
            var rateLimitRetried = false
            while (true) {
                if (!active()) return false
                try {
                    val item = buildItem(entity)
                    if (!active()) return false
                    if (prepend) playerController.prependToQueue(item) else playerController.appendToQueue(item)
                    return true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    when (e) {
                        is ProviderError.RateLimited -> {
                            if (!rateLimitRetried) {
                                rateLimitRetried = true
                                delay(RATE_LIMIT_BACKOFF_MS)
                                continue
                            }
                            Log.w(TAG, "lookahead stopped: rate limited")
                            return false
                        }
                        is ProviderError.AuthExpired -> {
                            Log.w(TAG, "lookahead stopped: ${e.message}")
                            return false
                        }
                        else -> {
                            Log.i(TAG, "skip lookahead $key: ${e.message}")
                            return true
                        }
                    }
                }
            }
        }

        suspend fun fillAhead(limit: Int): Boolean {
            var n = 0
            while (n < limit && after < sourceKeys.size) {
                val idx = after
                if (!fillOne(idx, prepend = false)) return false
                after = idx + 1
                n += 1
            }
            return active()
        }

        suspend fun fillBehind(limit: Int): Boolean {
            var n = 0
            while (n < limit && before >= 0) {
                val idx = before
                if (!fillOne(idx, prepend = true)) return false
                before = idx - 1
                n += 1
            }
            return active()
        }

        while (active()) {
            val st = playerController.state.value
            if (after >= sourceKeys.size && before < 0) return
            if (after < sourceKeys.size && st.queueIndex >= st.queueSize - REFILL_WHEN_LEFT) {
                if (!fillAhead(LOOKAHEAD_AHEAD)) return
            } else if (before >= 0 && st.queueIndex <= BACKFILL_WHEN_INDEX) {
                if (!fillBehind(LOOKAHEAD_BEFORE)) return
            }
            delay(QUEUE_POLL_MS)
        }
    }

    private companion object {
        const val TAG = "MUSE-Session"
        /** 等待音源插件加载 / 注册的上限：6 个插件在低端机冷启动可能要 20~40 秒 */
        const val PROVIDER_WAIT_MS = 60_000L
        /** 当前曲解析最多尝试次数（仅对网络 / 限流 / 超时 / 5xx 生效） */
        const val MAX_RESOLVE_ATTEMPTS = 3
        const val RETRY_BACKOFF_MS = 1_500L
        const val RATE_LIMIT_BACKOFF_MS = 5_000L
        /** 当前曲解析不了时，向后 / 向前最多找几首能播的曲目兜底 */
        const val FALLBACK_AHEAD = 5
        const val FALLBACK_BEHIND = 2
        /** 启动恢复时最多重新解析的「当前曲之后」在线曲目数 */
        const val MAX_ONLINE_AFTER = 5
        /** 启动恢复时最多重新解析的「当前曲之前」在线曲目数 */
        const val MAX_ONLINE_BEFORE = 2
        /** 与 OnlinePlaybackController 一致的前瞻补队列参数 */
        const val LOOKAHEAD_AHEAD = 4
        const val LOOKAHEAD_BEFORE = 2
        const val REFILL_WHEN_LEFT = 2
        const val BACKFILL_WHEN_INDEX = 1
        const val QUEUE_POLL_MS = 800L
    }
}
