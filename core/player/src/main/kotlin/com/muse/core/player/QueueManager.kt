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

    /** 上次会话：队列 key 顺序 + 当前曲下标 + 进度 */
    data class Snapshot(val keys: List<String>, val index: Int, val positionMs: Long, val currentKey: String?)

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

    /** 读回上次会话；队列空或从没播过返回 null。优先读 session 里的队列（切平台不清），Room 兜底 */
    suspend fun loadSnapshot(): Snapshot? {
        val keys = sessionStore.queueKeys.ifEmpty { runCatching { userDataDao.getQueue() }.getOrDefault(emptyList()) }
        if (keys.isEmpty()) return null
        val idx = sessionStore.currentIndex.takeIf { it in keys.indices } ?: 0
        return Snapshot(keys, idx, sessionStore.positionMs, sessionStore.currentKey)
    }

    /**
     * 清掉 Room 里的队列快照（切换平台时用）。session 里的队列 + 位置**保留**：
     * 切平台不该打断「一键续播」，重启后 Restorer 按 key 前缀逐首解析，跨平台也能恢复。
     */
    fun clearQueue() {
        scope.launch { runCatching { userDataDao.clearQueue() } }
    }
}
