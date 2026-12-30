package com.muse.core.player

import androidx.media3.common.C
import androidx.media3.common.Player

/**
 * 监听播放器事件：记录播放历史、持久化队列快照。
 *
 * 播放历史以前只在「切到下一首」时记录上一首——单独点一首播完 / 听一会儿就暂停或切平台都不会留下记录，
 * 导致「最近播放」缺歌。现在切歌、自然播完（STATE_ENDED）、暂停 / 停止时都按「≥30% 或 ≥10 秒」的阈值
 * 补记一次；同一首只记一次（防止暂停多次重复刷记录）。
 */
class PlayerListener(
    private val player: Player,
    private val queueManager: QueueManager,
    private val historyRecorder: PlayHistoryRecorder,
) : Player.Listener {

    private var currentIndex = C.INDEX_UNSET
    private var startedAtMs = 0L
    private var recordedForCurrent = false
    /** 当前曲的真实时长：部分插件（塞壬唱片等）不返回时长，metadata 里为 null，播放时从 ExoPlayer 记下来 */
    private var currentDurationMs = 0L

    override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
        // 每切到一首新歌就保存一次队列快照，重启后能恢复
        queueManager.persistSnapshot(player)
        // 切歌 = 上一首播放结束（completed 由时长判断）；记录历史
        val newIndex = if (mediaItem == null) C.INDEX_UNSET else player.currentMediaItemIndex
        if (newIndex != currentIndex) {
            recordCurrentIfLongEnough()
            currentIndex = newIndex
            startedAtMs = System.currentTimeMillis()
            recordedForCurrent = false
            currentDurationMs = mediaItem?.mediaMetadata?.durationMs?.takeIf { it > 0 } ?: 0L
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        ensureTracking()
        updateKnownDuration()
        if (playbackState == Player.STATE_ENDED) {
            queueManager.persistSnapshot(player)
            // 单曲 / 队列最后一首自然播完不会再切歌，这里补记历史
            recordCurrentIfLongEnough()
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        ensureTracking()
        updateKnownDuration()
        if (!isPlaying) {
            if (player.playbackState == Player.STATE_READY) {
                queueManager.persistSnapshot(player)
                // 暂停后用户很可能直接划掉 App / 强杀：同步落盘，保证下次打开回到暂停的同一位置
                queueManager.flushSession()
            }
            // 暂停 / 停止 / 缓冲时：听够阈值就补记历史（同一首只记一次）
            recordCurrentIfLongEnough()
        }
    }

    private fun recordCurrentIfLongEnough() {
        if (recordedForCurrent) return
        val idx = currentIndex
        if (idx == C.INDEX_UNSET) return
        val playedMs = System.currentTimeMillis() - startedAtMs
        if (historyRecorder.recordCompletedIfLongEnough(player, idx, playedMs, currentDurationMs)) {
            recordedForCurrent = true
        }
    }

    /** 某些机型 / 首次 setMediaItems 不一定先发 onMediaItemTransition：在状态变化时补一次起点记录 */
    private fun ensureTracking() {
        if (currentIndex != C.INDEX_UNSET) return
        if (player.mediaItemCount == 0 || player.currentMediaItem == null) return
        currentIndex = player.currentMediaItemIndex
        startedAtMs = System.currentTimeMillis()
        recordedForCurrent = false
        currentDurationMs = player.currentMediaItem?.mediaMetadata?.durationMs?.takeIf { it > 0 } ?: 0L
    }

    private fun updateKnownDuration() {
        val d = player.duration
        if (d > 0 && currentIndex == player.currentMediaItemIndex) currentDurationMs = d
    }
}
