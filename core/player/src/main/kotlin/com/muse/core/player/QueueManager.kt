package com.muse.core.player

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.muse.core.database.dao.UserDataDao
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 播放队列管理：MediaItem 构造 + Room 持久化。
 *
     * MediaItem 的 mediaId 统一用 SongEntity.key（"local:song:<path>" / "netease:song:123" 等），
 * 这样 UI 层和 Room 之间只用 key 通信，不传整个对象。
 */
@Singleton
class QueueManager @Inject constructor(
    private val userDataDao: UserDataDao,
    private val sessionStore: PlaybackSessionStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 上次会话：队列 key 顺序 + 当前曲下标 + 进度。
     * [fromSource] = true 表示 [keys] 是来源歌单的完整顺序（[index] 是歌单内下标），
     * 恢复时由 Restorer 重建前瞻窗口并继续随播放补队列；false 表示就是播放器里的实际队列。
     */
    data class Snapshot(
        val keys: List<String>,
        val index: Int,
        val positionMs: Long,
        val currentKey: String?,
        val fromSource: Boolean = false,
        val sourceKind: String = SOURCE_QUEUE,
    )

    /** 把歌曲转成 Media3 MediaItem；本地文件用 file:// 或 content:// Uri */
    fun toMediaItem(
        key: String,
        title: String,
        artist: String,
        album: String?,
        coverUrl: String?,
        durationMs: Long?,
        localPath: String?,
        contentUri: String?,
    ): MediaItem {
        val uri = when {
            contentUri != null -> Uri.parse(contentUri)
            localPath != null -> Uri.fromFile(java.io.File(localPath))
            else -> throw IllegalArgumentException("歌曲没有可播放的来源: $key")
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setArtworkUri(coverUrl?.let(Uri::parse))
            .setDurationMs(durationMs)
            .build()
        return MediaItem.Builder()
            .setUri(uri)
            .setMediaId(key)
            .setMediaMetadata(metadata)
            .build()
    }

    /**
     * 在线歌曲：url 由 Provider 的 resolvePlayback 解析得到（调用方负责）。
     * 替代音源（UnblockNeteaseMusic）的 URL 也走这里，UI 层据 isAlternative 决定提示。
     */
    fun toStreamMediaItem(
        key: String,
        title: String,
        artist: String,
        album: String?,
        coverUrl: String?,
        durationMs: Long?,
        streamUrl: String,
        mimeType: String?,
        isAlternative: Boolean = false,
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setArtworkUri(coverUrl?.let(Uri::parse))
            .setDurationMs(durationMs)
            .setExtras(Bundle().apply { putBoolean(EXTRA_ALTERNATIVE_SOURCE, isAlternative) })
            .build()
        return MediaItem.Builder()
            .setUri(streamUrl)
            .setMediaId(key)
            .setMediaMetadata(metadata)
            .setMimeType(mimeType)
            .build()
    }

    /** 替换整个队列并从指定位置播放 */
    fun setQueue(player: Player, items: List<MediaItem>, startIndex: Int, play: Boolean) {
        player.setMediaItems(items, startIndex, 0L)
        player.prepare()
        player.playWhenReady = play
        persistSnapshot(player)
    }

    /** 在当前曲目后插入（"下一首播放"） */
    fun playNext(player: Player, item: MediaItem) {
        val idx = player.currentMediaItemIndex
        player.addMediaItem(idx + 1, item)
        persistSnapshot(player)
    }

    /** 追加到队列末尾 */
    fun enqueue(player: Player, item: MediaItem) {
        player.addMediaItem(item)
        persistSnapshot(player)
    }

    /** 从队列移除指定位置（当前播放曲不移除） */
    fun remove(player: Player, index: Int) {
        if (index == player.currentMediaItemIndex) return
        player.removeMediaItem(index)
        persistSnapshot(player)
    }

    /** 快照持久化到 Room（异步，失败静默——队列只是便利功能） */
    fun persistSnapshot(player: Player) {
        val keys = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        if (keys.isEmpty()) return
        persistPosition(player)
        updateSourceIndex(player.currentMediaItem?.mediaId)
        sessionStore.queueKeys = keys
        scope.launch {
            runCatching { userDataDao.saveQueue(keys, System.currentTimeMillis()) }
        }
    }

    /** 只更新会话位置（当前曲 + 下标 + 进度），由进度轮询周期性调用；不碰 Room */
    fun persistPosition(player: Player) {
        sessionStore.currentKey = player.currentMediaItem?.mediaId
        sessionStore.currentIndex = player.currentMediaItemIndex
        sessionStore.positionMs = player.currentPosition
        sessionStore.savedAt = System.currentTimeMillis()
    }

    /** 开始一轮「有来源歌单」的播放：记住整张歌单的 key 顺序、当前下标与来源类型 */
    fun setSource(keys: List<String>, index: Int, kind: String = SOURCE_QUEUE) = sessionStore.setSource(keys, index, kind)

    /** 当前来源歌单上下文（播放列表里点未解析曲目时用） */
    fun sourceKeys(): List<String> = sessionStore.sourceKeys
    fun sourceKind(): String = sessionStore.sourceKind

    /** 「加入播放列表」追加到当前来源歌单末尾（没有来源上下文时忽略），重启恢复时不会丢掉手动加入的歌 */
    fun appendSourceKey(key: String) {
        val keys = sessionStore.sourceKeys
        if (keys.isEmpty() || key in keys) return
        sessionStore.setSource(keys + key, sessionStore.sourceIndex, sessionStore.sourceKind)
    }

    /** 播放列表里移除一首：来源歌单同步移除，重启后不会把用户删掉的歌又恢复回来 */
    fun removeSourceKey(key: String) {
        val keys = sessionStore.sourceKeys
        val idx = keys.indexOf(key)
        if (idx < 0) return
        val remaining = keys.toMutableList().also { it.removeAt(idx) }
        if (remaining.isEmpty()) {
            sessionStore.clearSource()
            return
        }
        var newIndex = sessionStore.sourceIndex
        if (idx < newIndex) newIndex -= 1 else if (idx == newIndex) newIndex = newIndex.coerceAtMost(remaining.lastIndex)
        sessionStore.setSource(remaining, newIndex.coerceAtLeast(0), sessionStore.sourceKind)
    }

    /** 暂停 / 划掉任务 / 服务销毁时把会话同步写入磁盘，保证强杀后仍能续播 */
    fun flushSession() = sessionStore.flush()

    /** 当前曲变了：在来源歌单里找到对应下标（重复曲目取离上次位置最近的那个） */
    private fun updateSourceIndex(currentKey: String?) {
        val keys = sessionStore.sourceKeys
        if (keys.isEmpty() || currentKey == null) return
        val prev = sessionStore.sourceIndex
        var best = -1
        for (i in keys.indices) {
            if (keys[i] == currentKey && (best < 0 || kotlin.math.abs(i - prev) < kotlin.math.abs(best - prev))) best = i
        }
        if (best >= 0 && best != prev) sessionStore.sourceIndex = best
    }

    /**
     * 读回上次会话；队列空或从没播过返回 null。
     * 优先读「来源歌单」上下文（完整歌单 + 当前下标），这样即使播放器里只有前瞻窗口的几首，也能恢复整张歌单；
     * 否则读 session 里的队列（切平台不清），Room 兜底。
     */
    suspend fun loadSnapshot(): Snapshot? {
        val source = sessionStore.sourceKeys
        if (source.isNotEmpty()) {
            val idx = sessionStore.sourceIndex.takeIf { it in source.indices } ?: 0
            return Snapshot(
                source,
                idx,
                sessionStore.positionMs,
                sessionStore.currentKey,
                fromSource = true,
                sourceKind = sessionStore.sourceKind,
            )
        }
        val keys = sessionStore.queueKeys.ifEmpty { runCatching { userDataDao.getQueue() }.getOrDefault(emptyList()) }
        if (keys.isEmpty()) return null
        val idx = sessionStore.currentIndex.takeIf { it in keys.indices } ?: 0
        return Snapshot(keys, idx, sessionStore.positionMs, sessionStore.currentKey, fromSource = false)
    }

    /**
     * 清掉 Room 里的队列快照（切换平台时用）。session 里的队列 + 位置**保留**：
     * 切平台不该打断「一键续播」，重启后 Restorer 按 key 前缀逐首解析，跨平台也能恢复。
     */
    fun clearQueue() {
        scope.launch { runCatching { userDataDao.clearQueue() } }
    }

    companion object {
        /** 在线歌单/专辑/喜欢的音乐（懒解析来源） */
        const val SOURCE_ONLINE = "online"
        /** 我的收藏（可能混合本地与在线） */
        const val SOURCE_FAVORITES = "favorites"
        /** 手动加入播放列表 / 单曲：没有整张来源歌单 */
        const val SOURCE_QUEUE = "queue"
    }
}
