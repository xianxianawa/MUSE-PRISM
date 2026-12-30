package com.muse.android.playback

import android.util.Log
import com.muse.core.database.dao.SongDao
import com.muse.core.model.EntityKind
import com.muse.core.model.EntityRef
import com.muse.core.model.ProviderError
import com.muse.core.model.Song
import com.muse.core.player.PlayerController
import com.muse.core.player.QueueManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * 启动时恢复上次会话（用户决策：「打开就是播放页，显示上次内容，暂停，点播放才出声」）。
 *
 * 流程：[QueueManager.loadSnapshot] 拿到 key 顺序 + 下标 + 进度 → `songs` 表反查 [Song] →
 * 本地歌直接构造 MediaItem，在线歌逐首 `resolvePlayback`（URL 带时效签名，不能存）→
 * [PlayerController.restoreQueue] 摆好队列，**playWhenReady = false**。
 *
 * 容错：任何一步失败都静默放弃（恢复只是便利功能），只恢复能解析出来的歌；解析失败的那首
 * 被跳过时下标相应前移。在线歌解析可能要几秒（等 Node 起来），所以只在后台跑，不阻塞 UI。
 */
@Singleton
class PlaybackSessionRestorer @Inject constructor(
    private val playerController: PlayerController,
    private val queueManager: QueueManager,
    private val songDao: SongDao,
    private val online: OnlinePlaybackController,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false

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
        val snap = queueManager.loadSnapshot() ?: return
        val entities = songDao.getByKeys(snap.keys)
        val byKey = entities.associateBy { it.key }
        val wantIdx = snap.index.coerceIn(0, snap.keys.lastIndex)
        val wantKey = snap.keys.getOrNull(wantIdx)

        // 先解析当前曲：它必须有，否则进度没意义，整段恢复放弃
        val currentEntity = wantKey?.let { byKey[it] } ?: return
        val currentItem = buildItem(currentEntity)

        // 其余曲目逐首解析，失败的跳过（在线歌 URL 可能过期 / 下架）。
        // 只恢复当前曲附近少量在线曲目：旧实现重启时把整个队列（可能 50~100 首）全部重新解析，
        // 每首 view + playurl 两次请求，会在启动瞬间打满音源风控（B 站 412）。本地曲目零成本，全部保留。
        val before = ArrayList<androidx.media3.common.MediaItem>()
        val after = ArrayList<androidx.media3.common.MediaItem>()
        var onlineBefore = 0
        var onlineAfter = 0
        for ((i, key) in snap.keys.withIndex()) {
            if (i == wantIdx || key == wantKey) continue
            val entity = byKey[key] ?: continue
            if (!entity.isLocal) {
                if (i > wantIdx && onlineAfter >= MAX_ONLINE_AFTER) continue
                if (i < wantIdx && onlineBefore >= MAX_ONLINE_BEFORE) continue
            }
            val item = try {
                buildItem(entity)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i(TAG, "skip ${entity.key}: ${e.message}")
                null
            } ?: continue
            if (i < wantIdx) {
                before += item
                if (!entity.isLocal) onlineBefore += 1
            } else {
                after += item
                if (!entity.isLocal) onlineAfter += 1
            }
        }
        val items = before + currentItem + after
        val idx = before.size
        playerController.restoreQueue(items, idx, snap.positionMs)
        Log.i(TAG, "restored ${items.size} items, index=$idx, pos=${snap.positionMs}ms")
    }

    /** 本地歌直接用文件 Uri；在线歌要重新 resolvePlayback（URL 带时效签名） */
    private suspend fun buildItem(e: com.muse.core.database.entity.SongEntity): androidx.media3.common.MediaItem =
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

    private fun toSong(e: com.muse.core.database.entity.SongEntity): Song = Song(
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

    private companion object {
        const val TAG = "MUSE-Session"
        /** 启动恢复时最多重新解析的“当前曲之后”在线曲目数 */
        const val MAX_ONLINE_AFTER = 5
        /** 启动恢复时最多重新解析的“当前曲之前”在线曲目数 */
        const val MAX_ONLINE_BEFORE = 2
    }
}
